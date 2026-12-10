package network.nexus.core.proto

import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.id.IdentitySecrets
import network.nexus.core.util.ByteReader
import network.nexus.core.util.ByteUtils
import network.nexus.core.util.ByteWriter

/** Application message types (ids are part of the wire protocol). */
enum class MessageType(val id: Int) {
    TEXT(1),
    IMAGE(2),
    VIDEO(3),
    AUDIO(4),
    FILE(5),
    REACTION(6),
    EDIT(7),
    DELETE(8),
    ACK(9),
    TYPING(10);

    companion object {
        fun from(id: Int): MessageType? = values().firstOrNull { it.id == id }
    }
}

/** Delivery status values. */
object DeliveryStatus {
    const val PENDING = 0
    const val SENDING = 1
    const val SENT = 2
    const val DELIVERED = 3
    const val FAILED = 4
    const val ACK_DELIVERED = 1
    const val ACK_READ = 2
}

/**
 * One application message. [payload] holds the E2E ciphertext once encrypted;
 * [signature] is Ed25519 over [canonicalBytes].
 */
class Message(
    val version: Int,
    val id: ByteArray,
    val conversationId: ByteArray,
    val type: MessageType,
    val timestamp: Long,
    val from: String,
    val to: String,
    val payload: ByteArray,
    val signature: ByteArray,
) {
    fun canonicalBytes(): ByteArray = MessageCodec.canonical(this)

    fun verify(ed25519PublicKey: ByteArray): Boolean =
        NexusCrypto.ed25519Verify(ed25519PublicKey, MessageCodec.canonical(this), signature)
}

object MessageCodec {
    const val VERSION = 1

    /** Deterministic 1:1 conversation id. */
    fun conversationIdFor(peerIdA: String, peerIdB: String): ByteArray {
        val (low, high) = if (peerIdA < peerIdB) peerIdA to peerIdB else peerIdB to peerIdA
        val material = byteArrayOf(0) +
            low.toByteArray(Charsets.UTF_8) + byteArrayOf(0) +
            high.toByteArray(Charsets.UTF_8)
        return NexusCrypto.sha256("nexus-conv-v1".toByteArray(Charsets.UTF_8) + material).copyOf(16)
    }

    fun newId(): ByteArray = NexusCrypto.randomBytes(16)

    fun build(
        type: MessageType,
        from: String,
        to: String,
        payload: ByteArray,
        timestamp: Long = System.currentTimeMillis(),
        conversationId: ByteArray = conversationIdFor(from, to),
        id: ByteArray = newId(),
    ): Message = Message(VERSION, id, conversationId, type, timestamp, from, to, payload, ByteArray(64))

    fun sign(message: Message, secrets: IdentitySecrets): Message =
        Message(VERSION, message.id, message.conversationId, message.type, message.timestamp,
            message.from, message.to, message.payload, secrets.sign(canonical(message)))

    fun canonical(m: Message): ByteArray {
        val out = ByteWriter(m.payload.size + 64)
        out.u8(m.version)
        out.raw(m.id)
        out.raw(m.conversationId)
        out.u8(m.type.id)
        out.u64(m.timestamp)
        ByteUtils.writeString(out, m.from)
        ByteUtils.writeString(out, m.to)
        ByteUtils.writeBytes(out, m.payload)
        return out.toByteArray()
    }

    fun encode(m: Message): ByteArray {
        val out = ByteWriter(m.payload.size + 96)
        out.u8(m.version)
        out.raw(m.id)
        out.raw(m.conversationId)
        out.u8(m.type.id)
        out.u64(m.timestamp)
        ByteUtils.writeString(out, m.from)
        ByteUtils.writeString(out, m.to)
        ByteUtils.writeBytes(out, m.payload)
        out.raw(m.signature)
        return out.toByteArray()
    }

    @Throws(ProtocolException::class)
    fun decode(bytes: ByteArray): Message {
        val reader = ByteReader(bytes)
        val version = reader.u8()
        if (version != VERSION) throw ProtocolException("unsupported message version $version")
        val id = reader.take(16)
        val conversationId = reader.take(16)
        val typeId = reader.u8()
        val type = MessageType.from(typeId) ?: throw ProtocolException("unknown message type $typeId")
        val timestamp = reader.u64()
        val from = ByteUtils.readString(reader) ?: throw ProtocolException("missing sender")
        val to = ByteUtils.readString(reader) ?: throw ProtocolException("missing recipient")
        val payload = ByteUtils.readBytes(reader) ?: ByteArray(0)
        val signature = reader.take(64)
        return Message(version, id, conversationId, type, timestamp, from, to, payload, signature)
    }

    // ---------- payload helpers ----------

    fun ackPayload(targetMessageId: ByteArray, status: Int): ByteArray {
        val out = ByteWriter(32)
        out.raw(targetMessageId)
        out.u8(status)
        return out.toByteArray()
    }

    fun parseAck(payload: ByteArray): Triple<ByteArray, Int, ByteArray>? {
        if (payload.size < 17) return null
        return Triple(payload.copyOf(16), payload[16].toInt() and 0xFF, payload.copyOfRange(17, payload.size))
    }

    fun reactionPayload(targetMessageId: ByteArray, reactionCode: Int): ByteArray {
        val out = ByteWriter(24)
        out.raw(targetMessageId)
        out.u8(reactionCode)
        return out.toByteArray()
    }

    fun editPayload(targetMessageId: ByteArray, newText: String): ByteArray {
        val out = ByteWriter(48)
        out.raw(targetMessageId)
        ByteUtils.writeString(out, newText)
        return out.toByteArray()
    }

    fun deletePayload(targetMessageId: ByteArray): ByteArray = targetMessageId.copyOf()

    // ---------- at-rest local storage protection ----------

    fun sealForLocalStorage(plaintext: ByteArray): ByteArray {
        val key = NexusCrypto.randomBytes(32)
        val nonce = NexusCrypto.randomBytes(12)
        val sealed = NexusCrypto.chachaSeal(key, nonce, LOCAL_AAD, plaintext)
        return key + nonce + sealed
    }

    fun openLocalStorage(blob: ByteArray): ByteArray? {
        if (blob.size < 44 + 16) return null
        val key = blob.copyOf(32)
        val nonce = blob.copyOfRange(32, 44)
        return NexusCrypto.chachaOpen(key, nonce, LOCAL_AAD, blob.copyOfRange(44, blob.size))
    }

    private val LOCAL_AAD = "nexus-local-v1".toByteArray(Charsets.UTF_8)
}