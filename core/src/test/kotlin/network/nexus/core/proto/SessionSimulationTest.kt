package network.nexus.core.proto

import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.crypto.X25519KeyPair
import network.nexus.core.id.IdentityFactory
import network.nexus.core.id.IdentitySecrets
import network.nexus.core.util.ByteWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end simulation of the wire protocol exactly as ConnectionManager runs it:
 * HELLO -> WELCOME -> AUTH(A) -> AUTH(B) -> MSG -> ACK, plus an unknown-peer
 * rejection and per-message key agreement.
 */
class SessionSimulationTest {

    private val ali: IdentitySecrets = IdentityFactory.create("ali2009")
    private val sami: IdentitySecrets = IdentityFactory.create("sami")

    private val ts = 1_700_000_000_000L

    /** One side of a simulated session pair, with its own AeadChannels. */
    private inner class Side(
        val selfIdentity: IdentitySecrets,
        val peerIdentity: network.nexus.core.id.Identity,
        val ownEphemeral: X25519KeyPair,
        peerEphemeralPublic: ByteArray,
        peerStaticPublic: ByteArray,
        initiator: Boolean,
        private val transcript: ByteArray,
    ) {
        val keys: TransportKeys = Handshake.deriveTransportKeys(
            ownEphemeralPrivate = ownEphemeral.privateKey,
            ownStaticPrivate = selfIdentity.x25519PrivateKey,
            peerEphemeralPublic = peerEphemeralPublic,
            peerStaticPublic = peerStaticPublic,
            initiator = initiator,
            transcript = transcript,
        )

        /** my send channel */
        val tx: AeadChannel = AeadChannel(
            if (initiator) keys.initiatorKey else keys.responderKey,
            if (initiator) AeadChannel.DIRECTION_A_TO_B else AeadChannel.DIRECTION_B_TO_A,
        )

        /** peer -> me receive channel */
        val rx: AeadChannel = AeadChannel(
            if (initiator) keys.responderKey else keys.initiatorKey,
            if (initiator) AeadChannel.DIRECTION_B_TO_A else AeadChannel.DIRECTION_A_TO_B,
        )

        fun authRecord(): ByteArray {
            val signature = selfIdentity.sign(
                Records.authSignBytes(transcript, selfIdentity.peerId, selfIdentity.identity.ed25519PublicKey))
            return Records.authPayload(
                selfIdentity.peerId, selfIdentity.identity.ed25519PublicKey, signature, ts)
        }

        fun verifyAuth(payload: ByteArray): Boolean {
            val parsed = Records.parseAuth(payload) ?: return false
            if (parsed.peerId != peerIdentity.peerId) return false
            if (!parsed.ed25519PublicKey.contentEquals(peerIdentity.ed25519PublicKey)) return false
            return NexusCrypto.ed25519Verify(
                peerIdentity.ed25519PublicKey,
                Records.authSignBytes(transcript, parsed.peerId, parsed.ed25519PublicKey),
                parsed.signature)
        }
    }

    private fun sessionPair(): Pair<Side, Side> {
        val ephA = NexusCrypto.x25519Generate()
        val ephB = NexusCrypto.x25519Generate()
        val helloRaw = Handshake.buildHello({ ali.sign(it) }, ephA.publicKey, ali.identity.x25519PublicKey, ts)
        val welcomeRaw = Handshake.buildWelcome(
            { sami.sign(it) }, ephB.publicKey, sami.identity.x25519PublicKey, ephA.publicKey, ts)
        val transcript = Handshake.transcript(helloRaw, welcomeRaw)
        val aliSide = Side(ali, sami.identity, ephA, ephB.publicKey, sami.identity.x25519PublicKey, true, transcript)
        val samiSide = Side(sami, ali.identity, ephB, ephA.publicKey, ali.identity.x25519PublicKey, false, transcript)
        return aliSide to samiSide
    }

    @Test
    fun `full session exchange ali to sami with ack`() {
        val (aliSide, samiSide) = sessionPair()

        // AUTH both directions
        assertTrue("sami must accept ali auth", samiSide.verifyAuth(aliSide.authRecord()))
        assertTrue("ali must accept sami auth", aliSide.verifyAuth(samiSide.authRecord()))

        // MSG: ali -> sami, payload = nonce(12) || ciphertext, key = HKDF(root, salt=messageId)
        val root = ali.conversationRootKey(sami.identity.x25519PublicKey)
        val message = SessionCrypto.buildSignedText(ali, sami.identity.peerId, root, "مرحبا يا سامي", ts + 1)
        assertTrue(message.verify(ali.identity.ed25519PublicKey))

        val header = SessionCrypto.dataHeader(message.payload.size + 4 + AeadChannel.OVERHEAD_BYTES)
        val record = aliSide.tx.seal(header, Records.msgPayload(epoch = null, messageBytes = MessageCodec.encode(message)))
        val opened = samiSide.rx.open(header, record)
        assertNotNull("sami must decrypt ali's message", opened)
        val msgRecord = Records.parseMsg(opened!!)
        assertNotNull(msgRecord)
        val received = MessageCodec.decode(msgRecord!!.messageBytes!!)
        assertTrue(received.verify(ali.identity.ed25519PublicKey))
        assertNull(msgRecord.epoch)
        assertEquals("مرحبا يا سامي", String(SessionCrypto.openText(root, received)!!, Charsets.UTF_8))

        // replay of the same record must be rejected by the receive channel
        assertNull(samiSide.rx.open(header, record))

        // ACK: sami -> ali referencing the message id (payload NOT encrypted)
        val ackMessage = SessionCrypto.buildAck(sami, ali.identity.peerId, message.id)
        val ackHeader = SessionCrypto.dataHeader(
            MessageCodec.encode(ackMessage).size + 4 + AeadChannel.OVERHEAD_BYTES)
        val ackRecord = samiSide.tx.seal(ackHeader, Records.ackPayload(MessageCodec.encode(ackMessage)))
        val ackOpened = aliSide.rx.open(ackHeader, ackRecord)
        assertNotNull("ali must decrypt sami's ack", ackOpened)
        val ackBytes = Records.parseAck(ackOpened!!)
        assertNotNull(ackBytes)
        val ack = MessageCodec.decode(ackBytes!!)
        assertTrue(ack.verify(sami.identity.ed25519PublicKey))
        val ackPayload = MessageCodec.parseAck(ack.payload)
        assertNotNull(ackPayload)
        assertArrayEquals(message.id, ackPayload!!.first)
        assertEquals(DeliveryStatus.ACK_DELIVERED, ackPayload.second)

        // tampering with the ciphertext must fail authentication
        val tampered = record.copyOf().also { it[8] = (it[8] + 1).toByte() }
        assertNull(samiSide.rx.open(header, tampered))
    }

    @Test
    fun `server rejects unknown peer auth`() {
        val stranger = IdentityFactory.create("stranger")
        val (aliSide, _) = sessionPair()
        val auth = Records.authPayload(stranger.peerId, stranger.identity.ed25519PublicKey, ByteArray(64), ts)
        assertFalse(aliSide.verifyAuth(auth))
    }

    @Test
    fun `message key derivation matches on both sides`() {
        val rootA = ali.conversationRootKey(sami.identity.x25519PublicKey)
        val rootB = sami.conversationRootKey(ali.identity.x25519PublicKey)
        assertArrayEquals(rootA, rootB)
        val salt = MessageCodec.newId()
        assertArrayEquals(SessionCrypto.messageKey(rootA, salt), SessionCrypto.messageKey(rootB, salt))
    }

    @Test
    fun `epoch flag survives codec roundtrip`() {
        val epoch = ByteArray(32) { 9 }
        val parsed = Records.parseMsg(Records.msgPayload(epoch, ByteArray(4) { 1 }))
        assertArrayEquals(epoch, parsed!!.epoch)
        assertArrayEquals(ByteArray(4) { 1 }, parsed.messageBytes)
        val parsedNoEpoch = Records.parseMsg(Records.msgPayload(null, ByteArray(4) { 1 }))
        assertNull(parsedNoEpoch!!.epoch)
    }

    @Test
    fun `handshake transcript differs when welcome changes`() {
        val ephA = NexusCrypto.x25519Generate()
        val ephB = NexusCrypto.x25519Generate()
        val ephC = NexusCrypto.x25519Generate()
        val hello = Handshake.buildHello({ ali.sign(it) }, ephA.publicKey, ali.identity.x25519PublicKey, ts)
        val welcomeB = Handshake.buildWelcome({ sami.sign(it) }, ephB.publicKey, sami.identity.x25519PublicKey, ephA.publicKey, ts)
        val welcomeC = Handshake.buildWelcome({ sami.sign(it) }, ephC.publicKey, sami.identity.x25519PublicKey, ephA.publicKey, ts)
        val t1 = Handshake.transcript(hello, welcomeB)
        val t2 = Handshake.transcript(hello, welcomeC)
        assertFalse(t1.contentEquals(t2))
    }

    private object SessionCrypto {

        fun dataHeader(payloadLength: Int): ByteArray {
            val out = ByteWriter(8)
            out.raw(Wire.MAGIC)
            out.u8(Wire.VERSION.toInt())
            out.u8(FrameType.DATA.id)
            out.u32(payloadLength.toLong())
            return out.toByteArray()
        }

        fun messageKey(root: ByteArray, messageId: ByteArray): ByteArray =
            NexusCrypto.hkdfSha256(root, messageId, "nexus-msg-v1".toByteArray(Charsets.UTF_8), 32)

        fun buildSignedText(
            secrets: IdentitySecrets,
            to: String,
            root: ByteArray,
            text: String,
            timestamp: Long,
        ): Message {
            val stub = MessageCodec.build(
                MessageType.TEXT, secrets.peerId, to,
                conversationId = MessageCodec.conversationIdFor(secrets.peerId, to),
                timestamp = timestamp,
                payload = ByteArray(0),
            )
            val plaintext = text.toByteArray(Charsets.UTF_8)
            val nonce = NexusCrypto.randomBytes(12)
            val key = messageKey(root, stub.id)
            val ciphertext = NexusCrypto.chachaSeal(key, nonce, stub.conversationId + stub.id, plaintext)
            val payload = nonce + ciphertext
            return MessageCodec.sign(
                Message(
                    stub.version, stub.id, stub.conversationId, stub.type,
                    stub.timestamp, stub.from, stub.to, payload, ByteArray(64)),
                secrets)
        }

        fun openText(root: ByteArray, message: Message): ByteArray? {
            if (message.payload.size < 12 + 16) return null
            val key = messageKey(root, message.id)
            return NexusCrypto.chachaOpen(
                key,
                message.payload.copyOf(12),
                message.conversationId + message.id,
                message.payload.copyOfRange(12, message.payload.size))
        }

        fun buildAck(secrets: IdentitySecrets, to: String, targetId: ByteArray): Message =
            MessageCodec.sign(
                MessageCodec.build(
                    MessageType.ACK, secrets.peerId, to,
                    payload = MessageCodec.ackPayload(targetId, DeliveryStatus.ACK_DELIVERED)),
                secrets)
    }
}