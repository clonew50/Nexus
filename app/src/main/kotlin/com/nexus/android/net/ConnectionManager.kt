package com.nexus.android.net

import network.nexus.core.util.TcpEndpoint

import android.content.Context
import android.util.Log
import com.nexus.android.data.ContactDao
import com.nexus.android.data.ContactEntity
import com.nexus.android.data.NexusDatabase
import com.nexus.android.net.relay.RelayClient
import com.nexus.android.identity.IdentityRepository
import network.nexus.core.app.ParticipationMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.proto.AeadChannel
import network.nexus.core.proto.Frame
import network.nexus.core.proto.FrameType
import network.nexus.core.proto.Handshake
import network.nexus.core.proto.HandshakeError
import network.nexus.core.proto.MessageCodec
import network.nexus.core.proto.RecordType
import network.nexus.core.proto.RelayCodec
import network.nexus.core.proto.Records
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

data class NetworkStats(
    val listening: Boolean = false,
    val discoveredPeers: Int = 0,
    val connectedPeers: Int = 0,
    val messagesSent: Int = 0,
    val messagesReceived: Int = 0,
    val bytesSent: Long = 0,
    val bytesReceived: Long = 0,
    val lastError: String? = null,
)

sealed class NetworkEvent {
    data class SessionEstablished(val peerId: String) : NetworkEvent()
    data class MessageReceived(val peerId: String, val messageBytes: ByteArray, val epoch: ByteArray?) : NetworkEvent()
    data class AckReceived(val peerId: String, val targetId: ByteArray, val status: Int) : NetworkEvent()
    data class SessionLost(val peerId: String, val reason: String) : NetworkEvent()
}

/**
 * Owns every direct TCP connection: a listening socket (incoming peers proven by
 * identity keys), the active connection map, keepalives, reconnect backoff and
 * network statistics. Relay-free: a peer that cannot be reached directly stays
 * pending.
 */
class ConnectionManager(
    context: Context,
    private val identityRepository: IdentityRepository,
    database: NexusDatabase,
) {
    companion object {
        const val TAG = "ConnectionManager"
        const val PORT = 45678
        const val SERVICE_TYPE = "_nexus._tcp."
        const val SOCKET_TIMEOUT_MS = 45_000
        const val CONNECT_TIMEOUT_MS = 8_000
    }

    private val contactDao: ContactDao = database.contactDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** mDNS/NSD: finds direct addresses of known peers on the same network. */
    private val discovery = NetworkDiscovery(context.applicationContext)

    private val sessions = java.util.concurrent.ConcurrentHashMap<String, PeerSession>()
    private val reconnectAttempts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private var serverSocket: ServerSocket? = null
    private var keepaliveRunning = false

    private val _events = MutableSharedFlow<NetworkEvent>(extraBufferCapacity = 128)
    val events = _events.asSharedFlow()

    private val _stats = MutableStateFlow(NetworkStats())
    val stats: StateFlow<NetworkStats> = _stats.asStateFlow()

    /** Set by the MessagePipeline to flush queued messages on session start. */
    var onSessionAuthenticated: ((String) -> Unit)? = null

    var participationMode: ParticipationMode = ParticipationMode.ACTIVE

    fun isConnected(peerId: String): Boolean = sessions.containsKey(peerId)

    fun connectedPeers(): List<String> = sessions.keys().toList()

    fun session(peerId: String): PeerSession? = sessions[peerId]

    fun peerEndpoints(snapshot: List<ContactEntity>): Map<String, String> =
        snapshot.associate { it.peerId to it.endpoints }

    // ---------- lifecycle ----------

    fun startListening() {
        if (participationMode == ParticipationMode.OFFLINE) return
        if (participationMode == ParticipationMode.BATTERY_SAVER) return
        if (serverSocket != null) return
        scope.launch {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(PORT))
                }
                serverSocket = server
                updateStats { it.copy(listening = true) }
                Log.i(TAG, "listening on $PORT")
                startLocalDiscovery(server.localPort)
                while (isActive) {
                    val socket = try {
                        server.accept()
                    } catch (e: java.net.SocketException) {
                        break
                    }
                    scope.launch { handleServerSide(socket) }
                }
            } catch (e: Exception) {
                updateStats { it.copy(listening = false, lastError = e.message) }
            } finally {
                updateStats { it.copy(listening = false) }
            }
        }
        startKeepalive()
        startReconnectLoop()
    }

    fun stopListening() {
        serverSocket?.let { runCatching { it.close() } }
        serverSocket = null
        discovery.shutdown()
        updateStats { it.copy(listening = false) }
    }

    /**
     * Advertises this device and watches for known peers on the local network.
     * Unknown discovered peers are never followed: connection requires an
     * existing contact whose static keys the handshake will verify.
     */
    private fun startLocalDiscovery(port: Int) {
        val secrets = identityRepository.current() ?: return
        discovery.onPeerFound = { peer ->
            scope.launch {
                val contact = contactDao.find(peer.peerId) ?: return@launch
                contactDao.touch(peer.peerId, System.currentTimeMillis())
                if (contact.endpoints.isEmpty() || contact.endpoints.split(",").none { it.trim() == peer.endpoint }) {
                    val endpoints = (contact.endpoints.split(",").filter { it.isNotBlank() } + peer.endpoint)
                        .joinToString(",")
                    contactDao.updateEndpoints(peer.peerId, endpoints, System.currentTimeMillis())
                    Log.i(TAG, "local endpoint for ${peer.peerId}: ${peer.endpoint}")
                }
                connectNow(peer.peerId)
            }
        }
        discovery.startAdvertising(secrets.peerId, port)
        discovery.startDiscovery()
        scope.launch {
            discovery.discovered.collect { peers ->
                updateStats { it.copy(discoveredPeers = peers.size) }
            }
        }
    }

    /** Connects to every known peer with a stored endpoint (best effort). */
    fun connectToKnownPeers() {
        scope.launch {
            val peers = contactDao.allPeerIds()
            for (peerId in peers) connect(peerId)
        }
    }

    fun connectNow(peerId: String) {
        scope.launch { connect(peerId) }
    }

    private suspend fun connect(peerId: String) {
        if (sessions.containsKey(peerId)) return
        val secrets = identityRepository.current() ?: return
        if (secrets.peerId == peerId) return
        val contact = contactDao.find(peerId)
        if (contact == null || contact.endpoints.isEmpty()) {
            Log.w(TAG, "no endpoint for $peerId — needs local discovery or a manual host:port")
            updateStats {
                it.copy(
                    lastError = "لا يوجد عنوان معروف لهذا الجهاز بعد.\n" +
                        "• الجهازان على نفس الواي-فاي ووضع \"نشط\"؟ (اكتشاف تلقائي)\n" +
                        "• أو أدخل عنوان host:port يدوياً عند إضافة الصديق"
                )
            }
            return
        }
        val candidateEndpoints = contact.endpoints.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        for (endpoint in candidateEndpoints) {
            val parsed = TcpEndpoint.parse(endpoint) ?: continue
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress(parsed.first, parsed.second), CONNECT_TIMEOUT_MS)
                socket.soTimeout = SOCKET_TIMEOUT_MS
                handleClientSide(peerId, contact, socket)
                return
            } catch (e: Exception) {
                Log.w(TAG, "connect to $endpoint failed: ${e.message}")
                updateStats { it.copy(lastError = "connect failed: ${e.message}") }
            }
        }
        val attempt = reconnectAttempts.getOrDefault(peerId, 0) + 1
        reconnectAttempts[peerId] = attempt
    }

    private val relayClient by lazy { RelayClient(context, this, contactDao) }

    /** Federated fallback: ask a known volunteer to carry the ciphertext. */
    suspend fun relayMessage(destPeerId: String, envelope: ByteArray): Boolean {
        val candidates = contactDao.allList()
        for (candidate in candidates) {
            if (candidate.peerId == destPeerId) continue
            if (sessions.containsKey(candidate.peerId)) {
                if (relayClient.sendViaRelay(candidate.peerId, destPeerId, envelope)) return true
            }
        }
        return false
    }

    fun relayVolunteerEnabled(): Boolean = relayClient.isVolunteer()

    fun setRelayVolunteer(on: Boolean) = relayClient.setVolunteer(on)

    fun relayStats(): Pair<Int, Long> = relayClient.relayedMessages to relayClient.relayedBytes

    fun sendMessage(peerId: String, messageBytes: ByteArray): Boolean =
        sendRecord(peerId, RecordType.MSG, Records.msgPayload(null, messageBytes))

    /** Generic sealed-record send (used by direct messages and the relay fallback). */
    fun sendRecord(peerId: String, type: Int, payload: ByteArray): Boolean {
        val session = sessions[peerId] ?: return false
        return try {
            session.sendRecord(payload.copyOf())
            true
        } catch (e: Exception) {
            Log.e(TAG, "send failed", e)
            lose(session, "send failed")
            false
        }
    }

    fun disconnect(peerId: String, reason: String = "user closed") {
        sessions.remove(peerId)?.let { session ->
            runCatching { session.channel.close() }
            scope.launch { _events.emit(NetworkEvent.SessionLost(peerId, reason)) }
        }
        updateStats()
    }

    // ---------- handshake ----------

    private fun handleClientSide(peerId: String, contact: ContactEntity, socket: Socket) {
        val secrets = identityRepository.current() ?: return
        val channel = FrameChannel(socket)
        val ephemeral = NexusCrypto.x25519Generate()
        try {
            val helloBytes = Handshake.buildHello(
                { data -> secrets.sign(data) },
                ephemeral.publicKey,
                secrets.identity.x25519PublicKey,
            )
            channel.sendFrame(Frame.hello(helloBytes))
            val welcomeFrame = channel.receiveFrame()
                ?: throw HandshakeError("connection closed before welcome")
            if (welcomeFrame.type != FrameType.WELCOME) throw HandshakeError("expected WELCOME frame")
            val welcome = Handshake.parseWelcome(welcomeFrame.payload)
            if (welcome.serverStaticX25519Public.contentEquals(contact.x25519PublicKey).not())
                throw HandshakeError("welcome static key does not match known peer")
            if (!Handshake.verifyWelcome(welcome, contact.ed25519PublicKey))
                throw HandshakeError("welcome signature invalid")

            val transcript = Handshake.transcript(helloBytes, welcome.raw)
            val transport = Handshake.deriveTransportKeys(
                ownEphemeralPrivate = ephemeral.privateKey,
                ownStaticPrivate = secrets.x25519PrivateKey,
                peerEphemeralPublic = welcome.serverEphemeralX25519Public,
                peerStaticPublic = contact.x25519PublicKey,
                initiator = true,
                transcript = transcript,
            )
            val session = PeerSession(
                peerId = contact.peerId,
                contact = contact,
                channel = channel,
                tx = AeadChannel(transport.initiatorKey, AeadChannel.DIRECTION_A_TO_B),
                rx = AeadChannel(transport.responderKey, AeadChannel.DIRECTION_A_TO_B),
                transcript = transcript,
                initiator = true,
            )

            if (!exchangeAuth(session, contact)) throw HandshakeError("authentication failed")
            registerSession(session)
        } catch (e: Exception) {
            Log.w(TAG, "client handshake to $peerId failed: ${e.message}")
            runCatching { channel.close() }
            val attempt = reconnectAttempts.getOrDefault(contact.peerId, 0) + 1
            reconnectAttempts[contact.peerId] = attempt
        }
    }

    private suspend fun handleServerSide(socket: Socket) {
        val secrets = identityRepository.current() ?: return
        val channel = FrameChannel(socket)
        val connectStart = System.currentTimeMillis()
        try {
            val helloFrame = channel.receiveFrame()
                ?: throw HandshakeError("connection closed before hello")
            if (helloFrame.type != FrameType.HELLO) throw HandshakeError("expected HELLO frame")
            val hello = Handshake.parseHello(helloFrame.payload)
            val contact = contactDao.findByX25519PublicKey(hello.staticX25519Public)
            if (contact == null) {
                channel.sendFrame(Frame.close("unknown peer"))
                channel.close()
                Log.w(TAG, "rejected hello from unknown static key")
                return
            }
            if (!Handshake.verifyHello(hello, contact.ed25519PublicKey)) {
                channel.sendFrame(Frame.close("bad hello signature"))
                channel.close()
                return
            }
            val ephemeral = NexusCrypto.x25519Generate()
            val welcomeBytes = Handshake.buildWelcome(
                { data -> secrets.sign(data) },
                ephemeral.publicKey,
                secrets.identity.x25519PublicKey,
                hello.ephemeralX25519Public,
            )
            channel.sendFrame(Frame.welcome(welcomeBytes))
            val transcript = Handshake.transcript(hello.raw, welcomeBytes)
            val transport = Handshake.deriveTransportKeys(
                ownEphemeralPrivate = ephemeral.privateKey,
                ownStaticPrivate = secrets.x25519PrivateKey,
                peerEphemeralPublic = hello.ephemeralX25519Public,
                peerStaticPublic = contact.x25519PublicKey,
                initiator = false,
                transcript = transcript,
            )
            val session = PeerSession(
                peerId = contact.peerId,
                contact = contact,
                channel = channel,
                tx = AeadChannel(transport.responderKey, AeadChannel.DIRECTION_B_TO_A),
                rx = AeadChannel(transport.initiatorKey, AeadChannel.DIRECTION_A_TO_B),
                transcript = transcript,
                initiator = false,
            )
            // record advertised port hint on the contact for future outbound connects
            if (!exchangeAuth(session, contact)) throw HandshakeError("authentication failed")
            registerSession(session)
            Log.i(TAG, "session established from ${contact.peerId} in ${System.currentTimeMillis() - connectStart}ms")
        } catch (e: Exception) {
            Log.w(TAG, "server handshake failed: ${e.message}")
            runCatching { channel.close() }
        }
    }

    private fun exchangeAuth(session: PeerSession, contact: ContactEntity): Boolean {
        val secrets = identityRepository.current() ?: return false
        val timestamp = System.currentTimeMillis()
        val authSign = Records.authSignBytes(session.transcript, secrets.peerId, secrets.identity.ed25519PublicKey)
        val signature = secrets.sign(authSign)
        session.channel.sendFrame(
            Frame.data(session.tx.seal(
                session.dataHeader(PeerSession.AUTH_BYTES + AeadChannel.OVERHEAD_BYTES),
                Records.authPayload(secrets.peerId, secrets.identity.ed25519PublicKey, signature, timestamp),
            ))
        )

        val frame = session.channel.receiveFrame() ?: return false
        if (frame.type != FrameType.DATA) return false
        val payload = session.openDataFrame(frame) ?: return false
        val auth = Records.parseAuth(payload) ?: return false
        if (auth.peerId != contact.peerId) return false
        if (!auth.ed25519PublicKey.contentEquals(contact.ed25519PublicKey)) return false
        val expected = Records.authSignBytes(session.transcript, auth.peerId, auth.ed25519PublicKey)
        return NexusCrypto.ed25519Verify(contact.ed25519PublicKey, expected, auth.signature)
    }

    private fun registerSession(session: PeerSession) {
        sessions[session.peerId] = session
        reconnectAttempts.remove(session.peerId)
        scope.launch { readLoop(session) }
        scope.launch {
            _events.emit(NetworkEvent.SessionEstablished(session.peerId))
        }
        scope.launch {
            runCatching { contactDao.touch(session.peerId, System.currentTimeMillis()) }
        }
        onSessionAuthenticated?.invoke(session.peerId)
        updateStats()
    }

    private fun readLoop(session: PeerSession) {
        try {
            while (scope.isActive) {
                val frame = session.channel.receiveFrame() ?: break
                session.lastActivity = System.currentTimeMillis()
                when (frame.type) {
                    FrameType.PING -> session.channel.sendFrame(Frame.pong())
                    FrameType.PONG -> {}
                    FrameType.CLOSE -> {
                        lose(session, "peer closed: ${frame.payload.toString(Charsets.UTF_8)}")
                        return
                    }
                    FrameType.DATA -> {
                        val payload = session.openDataFrame(frame) ?: run {
                            lose(session, "record authentication failed")
                            return
                        }
                        if (!dispatchRecord(session, payload)) return
                    }
                    else -> {
                        lose(session, "unexpected frame ${frame.type}")
                        return
                    }
                }
            }
        } catch (e: Exception) {
            lose(session, "read error: ${e.message}")
            return
        }
        lose(session, "peer closed")
    }

    private fun dispatchRecord(session: PeerSession, payload: ByteArray): Boolean {
        if (payload.isEmpty()) return false
        return when (payload[0].toInt()) {
            RecordType.MSG -> {
                val record = Records.parseMsg(payload)
                val receivedBytes = record?.messageBytes
                if (receivedBytes == null) {
                    lose(session, "missing message body")
                    false
                } else {
                    session.messagesReceived++
                    scope.launch {
                        _events.emit(
                            NetworkEvent.MessageReceived(session.peerId, receivedBytes, record.epoch)
                        )
                    }
                    true
                }
            }
            RecordType.ACK -> {
                val bytes = Records.parseAck(payload)
                val message = bytes?.let { MessageCodec.decode(it) }
                val ackParts = message?.payload?.let { MessageCodec.parseAck(it) }
                if (ackParts == null) {
                    true
                } else {
                    session.messagesReceived++
                    scope.launch { _events.emit(NetworkEvent.AckReceived(session.peerId, ackParts.first, ackParts.second)) }
                    true
                }
            }
            RecordType.CLOSE -> {
                lose(session, "peer closed")
                false
            }
            RecordType.AUTH -> true // duplicate auth ignored
            RecordType.RELAY -> {
                val dest = RelayCodec.parse(payload)?.destPeerId ?: return true
                val myPeerId = runCatching { identityRepository.requirePeerId() }.getOrNull()
                if (dest == myPeerId) return true // addressed to us — should arrive as MSG, never as relay
                scope.launch {
                    if (!sessions.containsKey(dest)) connectNow(dest)
                    val forwarded = sendRecord(dest, RecordType.MSG, RelayCodec.parse(payload)?.inner ?: return@launch)
                    if (forwarded) {
                        relayClient.relayedMessages++
                        relayClient.relayedBytes += payload.size.toLong()
                    }
                }
                true
            }
            else -> true
        }
    }

    private fun lose(session: PeerSession, reason: String) {
        sessions.remove(session.peerId)
        runCatching { session.channel.close() }
        scope.launch { _events.emit(NetworkEvent.SessionLost(session.peerId, reason)) }
        updateStats()
    }

    private fun updateStats(mutator: (NetworkStats) -> NetworkStats = { it }) {
        _stats.value = mutator(_stats.value).let {
            it.copy(
                connectedPeers = sessions.size,
                messagesSent = sessions.values.sumOf { it.messagesSent },
                messagesReceived = sessions.values.sumOf { it.messagesReceived },
                bytesSent = sessions.values.sumOf { it.bytesSent },
                bytesReceived = sessions.values.sumOf { it.bytesReceived },
            )
        }
    }

    fun reportDiscovered(count: Int) {
        updateStats { it.copy(discoveredPeers = count) }
    }

    private fun startKeepalive() {
        if (keepaliveRunning) return
        keepaliveRunning = true
        scope.launch {
            while (isActive) {
                val interval = participationMode.keepaliveIntervalMs()
                if (interval <= 0L) {
                    delay(5_000)
                    continue
                }
                delay(interval)
                if (participationMode == ParticipationMode.OFFLINE) continue
                val now = System.currentTimeMillis()
                for (session in sessions.values) {
                    if (now - session.lastActivity > 3 * participationMode.keepaliveIntervalMs()) {
                        lose(session, "no pong")
                        continue
                    }
                    runCatching { session.channel.sendFrame(Frame.ping()) }
                }
            }
        }
    }

    private fun startReconnectLoop() {
        scope.launch {
            while (isActive) {
                delay(30_000)
                if (participationMode == ParticipationMode.OFFLINE) continue
                for (peerId in contactDao.allPeerIds()) {
                    if (sessions.containsKey(peerId)) continue
                    val attempts = reconnectAttempts.getOrDefault(peerId, 0)
                    if (attempts >= 8) continue
                    connect(peerId)
                }
            }
        }
    }

    fun shutdown() {
        discovery.shutdown()
        stopListening()
        sessions.values.forEach { runCatching { it.channel.close() } }
        sessions.clear()
        scope.coroutineContext.cancelChildren()
    }
}