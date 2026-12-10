package com.nexus.android.messaging

import android.content.Context
import android.util.Log
import com.nexus.android.data.ContactEntity
import com.nexus.android.data.ConversationEntity
import com.nexus.android.data.MessageEntity
import com.nexus.android.data.NexusDatabase
import com.nexus.android.identity.IdentityRepository
import com.nexus.android.net.ConnectionManager
import com.nexus.android.net.NetworkEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import network.nexus.core.app.DeliveryState
import network.nexus.core.app.RetryPolicy
import network.nexus.core.app.SeenIds
import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.id.Identity
import network.nexus.core.id.Invite
import network.nexus.core.proto.DeliveryStatus
import network.nexus.core.proto.Message
import network.nexus.core.proto.MessageCodec
import network.nexus.core.proto.MessageType
import network.nexus.core.proto.ProtocolException

data class MessageView(
    val idHex: String,
    val type: Int,
    val fromMe: Boolean,
    val timestamp: Long,
    val text: String?,
    val deliveryState: Int,
    val attempts: Int,
)

data class ConversationView(
    val id: ByteArray,
    val peerId: String,
    val username: String?,
    val lastMessagePreview: String?,
    val updatedAt: Long,
    val unreadCount: Int,
)

data class InboundMessage(
    val peerId: String,
    val conversationId: ByteArray,
    val messageIdHex: String,
    val text: String?,
    val timestamp: Long,
)

/**
 * Wires the protocol core to local storage and the network:
 * encryption, signing, outbox, dedup, acks, conversation bookkeeping.
 */
class MessagePipeline(
    context: Context,
    private val identityRepository: IdentityRepository,
    private val connectionManager: ConnectionManager,
    private val database: NexusDatabase,
) {
    companion object {
        private const val TAG = "MessagePipeline"
        private const val MESSAGE_KEY_INFO = "nexus-msg-v1"
    }

    private val contactDao = database.contactDao()
    private val conversationDao = database.conversationDao()
    private val messageDao = database.messageDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seenIds = SeenIds()

    private val _inbound = MutableSharedFlow<InboundMessage>(extraBufferCapacity = 64)
    val inbound = _inbound.asSharedFlow()

    init {
        connectionManager.onSessionAuthenticated = { peerId -> scope.launch { flushPending(peerId) } }
        scope.launch { observeNetwork() }
    }

    private suspend fun observeNetwork() {
        connectionManager.events.collect { event ->
            when (event) {
                is NetworkEvent.MessageReceived -> handleInbound(event.peerId, event.messageBytes)
                is NetworkEvent.AckReceived -> handleAck(event.targetId, event.status)
                is NetworkEvent.SessionEstablished -> {}
                is NetworkEvent.SessionLost -> {}
            }
        }
    }

    private suspend fun handleAck(targetId: ByteArray, status: Int) {
        val state = if (status == DeliveryStatus.ACK_DELIVERED || status == DeliveryStatus.ACK_READ) {
            DeliveryState.DELIVERED
        } else {
            DeliveryState.SENT
        }
        messageDao.updateState(targetId, state)
    }

// ---------- contacts ----------

    /** Adds a contact from a verified invite. */
    suspend fun addContactFromInvite(invite: Invite, endpoint: String? = null): Result<String> {
        val myself = identityRepository.current() ?: return Result.failure(IllegalStateException("no identity"))
        if (invite.peerId == myself.peerId) return Result.failure(IllegalArgumentException("يقبل البريد نداء ذاتي"))
        val contact = ContactEntity(
            peerId = invite.peerId,
            username = invite.username,
            ed25519PublicKey = invite.ed25519PublicKey,
            x25519PublicKey = invite.x25519PublicKey,
            endpoints = endpoint.orEmpty(),
            createdAt = System.currentTimeMillis(),
        )
        contactDao.upsert(contact)
        ensureConversation(myself, invite.peerId)
        return Result.success(invite.peerId)
    }

    suspend fun removeContact(peerId: String) {
        contactDao.deleteById(peerId)
        conversationDao.deleteByPeerId(peerId)
    }

    private suspend fun ensureConversation(identity: network.nexus.core.id.IdentitySecrets, peerId: String): ByteArray {
        val conversationId = MessageCodec.conversationIdFor(identity.peerId, peerId)
        val existing = conversationDao.findByPeerId(peerId)
        if (existing != null) return conversationId
        conversationDao.upsert(
            ConversationEntity(
                id = conversationId,
                peerId = peerId,
                updatedAt = System.currentTimeMillis(),
            )
        )
        return conversationId
    }

    fun conversations(): Flow<List<ConversationView>> =
        combine(conversationDao.observeAll(), contactDao.observeAll()) { conversations, contacts ->
            val contactsById = contacts.associateBy { it.peerId }
            conversations.map { row ->
                ConversationView(
                    id = row.id,
                    peerId = row.peerId,
                    username = contactsById[row.peerId]?.username,
                    lastMessagePreview = row.lastMessagePreview,
                    updatedAt = row.updatedAt,
                    unreadCount = row.unreadCount,
                )
            }
        }

    fun messages(conversationId: ByteArray): Flow<List<MessageView>> =
        messageDao.observeConversation(conversationId).map { rows -> rows.map(::toView) }

    suspend fun conversationIdFor(peerId: String): ByteArray {
        val myself = identityRepository.requirePeerId()
        return MessageCodec.conversationIdFor(myself, peerId)
    }

    suspend fun markRead(peerId: String) {
        conversationDao.clearUnread(peerId)
    }

    // ---------- sending ----------

    suspend fun sendText(peerId: String, text: String): Result<Message> {
        val secrets = identityRepository.current()
            ?: return Result.failure(IllegalStateException("no identity"))
        val contact = contactDao.find(peerId)
            ?: return Result.failure(IllegalStateException("peer $peerId is not a contact"))
        val plaintext = text.toByteArray(Charsets.UTF_8)
        val base = MessageCodec.build(
            type = MessageType.TEXT,
            from = secrets.peerId,
            to = peerId,
            payload = plaintext,
        )
        val signed = encryptAndSign(secrets, contact, base, plaintext)
        val conversationId = signed.conversationId

        messageDao.upsert(
            MessageEntity(
                id = signed.id,
                conversationId = conversationId,
                peerId = peerId,
                type = MessageType.TEXT.id,
                fromMe = true,
                timestamp = signed.timestamp,
                sealedBody = MessageCodec.sealForLocalStorage(plaintext),
                deliveryState = if (connectionManager.isConnected(peerId)) DeliveryState.SENDING
                else DeliveryState.PENDING,
                attempts = 0,
                nextAttemptAt = 0L,
                wirePayload = signed.payload,
            )
        )
        conversationDao.upsert(
            ConversationEntity(
                id = conversationId,
                peerId = peerId,
                lastMessagePreview = text.take(120),
                updatedAt = System.currentTimeMillis(),
                unreadCount = conversationDao.findByPeerId(peerId)?.unreadCount ?: 0,
            )
        )

        val wireBytes = MessageCodec.encode(signed)
        if (connectionManager.sendMessage(peerId, wireBytes)) {
            messageDao.updateState(signed.id, DeliveryState.SENT)
        } else {
            // Direct session failed: before parking the message in the outbox,
            // offer it to a volunteer relay if one is reachable (CGNAT path).
            val relayed = runCatching { connectionManager.relayMessage(peerId, wireBytes) }.getOrDefault(false)
            if (relayed) {
                messageDao.updateState(signed.id, DeliveryState.SENT)
            } else {
                messageDao.markAttempt(signed.id, DeliveryState.PENDING, System.currentTimeMillis() + RetryPolicy.nextDelayMs(0))
                connectionManager.connectNow(peerId)
            }
        }
        return Result.success(signed)
    }

    private fun encryptAndSign(
        secrets: network.nexus.core.id.IdentitySecrets,
        contact: ContactEntity,
        base: Message,
        plaintext: ByteArray,
    ): Message {
        val root = secrets.conversationRootKey(contact.x25519PublicKey)
        val key = NexusCrypto.hkdfSha256(root, base.id, MESSAGE_KEY_INFO.toByteArray(), NexusCrypto.KEY_SIZE)
        val nonce = NexusCrypto.randomBytes(NexusCrypto.NONCE_SIZE)
        val aad = base.conversationId + base.id
        val sealed = NexusCrypto.chachaSeal(key, nonce, aad, plaintext)
        val payload = nonce + sealed
        val withPayload = Message(
            base.version, base.id, base.conversationId, base.type, base.timestamp,
            base.from, base.to, payload, ByteArray(64),
        )
        return MessageCodec.sign(withPayload, secrets)
    }

    private suspend fun flushPending(peerId: String) {
        val secrets = identityRepository.current() ?: return
        val pending = messageDao.pending()
        val now = System.currentTimeMillis()
        for (row in pending) {
            if (row.peerId != peerId || row.wirePayload == null) continue
            if (row.nextAttemptAt > now) continue
            val contact = contactDao.find(row.peerId) ?: continue
            val message = Message(
                MessageCodec.VERSION, row.id, row.conversationId,
                MessageType.from(row.type) ?: MessageType.TEXT,
                row.timestamp, secrets.peerId, row.peerId, row.wirePayload, ByteArray(64),
            )
            val signed = MessageCodec.sign(message, secrets)
            if (connectionManager.sendMessage(row.peerId, MessageCodec.encode(signed))) {
                messageDao.updateState(row.id, DeliveryState.SENT)
            } else {
                val attempts = row.attempts + 1
                messageDao.markAttempt(row.id, DeliveryState.PENDING, now + RetryPolicy.nextDelayMs(attempts))
            }
        }
    }

    // ---------- inbound ----------

    private suspend fun handleInbound(peerId: String, messageBytes: ByteArray) {
        val secrets = identityRepository.current() ?: return
        val contact = contactDao.find(peerId) ?: run {
            Log.w(TAG, "message from unknown peer $peerId")
            return
        }
        val message = try {
            MessageCodec.decode(messageBytes)
        } catch (e: ProtocolException) {
            Log.w(TAG, "bad message frame: ${e.message}")
            return
        }
        if (!seenIds.add(message.id)) return
        if (!message.verify(contact.ed25519PublicKey)) {
            Log.w(TAG, "signature check failed for ${message.id.size}")
            return
        }
        when (message.type) {
            MessageType.ACK -> decryptAck(secrets, contact, message)
            else -> handleContent(secrets, contact, message)
        }
    }

    private suspend fun handleContent(
        secrets: network.nexus.core.id.IdentitySecrets,
        contact: ContactEntity,
        message: Message,
    ) {
        val plaintext = decryptPayload(secrets, contact, message) ?: run {
            Log.w(TAG, "decryption failed for message")
            return
        }
        val inserted = messageDao.insertIgnore(
            MessageEntity(
                id = message.id,
                conversationId = message.conversationId,
                peerId = message.from,
                type = message.type.id,
                fromMe = false,
                timestamp = message.timestamp,
                sealedBody = MessageCodec.sealForLocalStorage(plaintext),
                deliveryState = DeliveryState.DELIVERED,
            )
        )
        if (inserted != -1L) {
            val previous = conversationDao.findByPeerId(message.from)
            val text = plaintext.toString(Charsets.UTF_8)
            conversationDao.upsert(
                ConversationEntity(
                    id = message.conversationId,
                    peerId = message.from,
                    lastMessagePreview = text.take(120),
                    updatedAt = System.currentTimeMillis(),
                    unreadCount = (previous?.unreadCount ?: 0) + 1,
                )
            )
            _inbound.emit(
                InboundMessage(
                    peerId = message.from,
                    conversationId = message.conversationId,
                    messageIdHex = message.id.toHex(),
                    text = text,
                    timestamp = message.timestamp,
                )
            )
        }
        sendAck(message, DeliveryStatus.ACK_DELIVERED)
    }

    private suspend fun decryptAck(
        secrets: network.nexus.core.id.IdentitySecrets,
        contact: ContactEntity,
        message: Message,
    ) {
        val parts = MessageCodec.parseAck(message.payload)
        if (parts == null) {
            Log.w(TAG, "malformed ack payload")
            return
        }
        val (targetId, status, _) = parts
        if (status == DeliveryStatus.ACK_DELIVERED) {
            messageDao.updateState(targetId, DeliveryState.DELIVERED)
        } else {
            messageDao.updateState(targetId, DeliveryState.SENT)
        }
    }

    private suspend fun sendAck(target: Message, status: Int) {
        val secrets = identityRepository.current() ?: return
        val ack = MessageCodec.build(
            type = MessageType.ACK,
            from = secrets.peerId,
            to = target.from,
            payload = MessageCodec.ackPayload(target.id, status),
            conversationId = target.conversationId,
        )
        val signed = MessageCodec.sign(ack, secrets)
        connectionManager.sendMessage(target.from, MessageCodec.encode(signed))
    }

    private fun decryptPayload(
        secrets: network.nexus.core.id.IdentitySecrets,
        contact: ContactEntity,
        message: Message,
    ): ByteArray? {
        if (message.payload.size < NexusCrypto.NONCE_SIZE + 16) return null
        val root = secrets.conversationRootKey(contact.x25519PublicKey)
        val key = NexusCrypto.hkdfSha256(root, message.id, MESSAGE_KEY_INFO.toByteArray(), NexusCrypto.KEY_SIZE)
        val nonce = message.payload.copyOfRange(0, NexusCrypto.NONCE_SIZE)
        val sealed = message.payload.copyOfRange(NexusCrypto.NONCE_SIZE, message.payload.size)
        val aad = message.conversationId + message.id
        return NexusCrypto.chachaOpen(key, nonce, aad, sealed)
    }

    private fun toView(row: MessageEntity): MessageView {
        val text = when (row.type) {
            MessageType.TEXT.id ->
                MessageCodec.openLocalStorage(row.sealedBody)?.toString(Charsets.UTF_8)
            else -> null
        }
        return MessageView(
            idHex = row.id.toHex(),
            type = row.type,
            fromMe = row.fromMe,
            timestamp = row.timestamp,
            text = text,
            deliveryState = row.deliveryState,
            attempts = row.attempts,
        )
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}