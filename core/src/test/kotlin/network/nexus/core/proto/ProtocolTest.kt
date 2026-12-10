package network.nexus.core.proto

import network.nexus.core.id.IdentityFactory
import network.nexus.core.util.ByteWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    private val alice = IdentityFactory.create("alice")
    private val bob = IdentityFactory.create("bob")

    @Test
    fun `frames encode and decode`() {
        val frame = Frame.data(byteArrayOf(1, 2, 3, 4))
        val bytes = frame.encode()
        assertEquals(Wire.HEADER_SIZE + 4, bytes.size)
        val header = Frame.decodeHeader(bytes.copyOf(Wire.HEADER_SIZE))
        assertEquals(FrameType.DATA, header.type)
        assertEquals(4L, header.payloadLength)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), bytes.copyOfRange(Wire.HEADER_SIZE, bytes.size))
    }

    @Test
    fun `frames reject bad magic and version`() {
        val bytes = Frame.ping().encode().also { it[0] = 0x00 }
        try {
            Frame.decodeHeader(bytes)
            error("must fail")
        } catch (_: ProtocolException) { }
        val good = Frame.ping().encode()
        val badVersion = good.copyOf().also { it[2] = 0x09 }
        try {
            Frame.decodeHeader(badVersion)
            error("must fail")
        } catch (_: ProtocolException) { }
    }

    @Test
    fun `handshake produces matching transport keys`() {
        val ts = 1_700_000_000_000L
        val ephA = network.nexus.core.crypto.NexusCrypto.x25519Generate()
        val ephB = network.nexus.core.crypto.NexusCrypto.x25519Generate()

        val hello = Handshake.buildHello(
            { data -> alice.sign(data) }, ephA.publicKey, alice.identity.x25519PublicKey, ts)
        val helloFields = Handshake.parseHello(hello)
        assertTrue(Handshake.verifyHello(helloFields, alice.identity.ed25519PublicKey))

        val welcome = Handshake.buildWelcome(
            { data -> bob.sign(data) }, ephB.publicKey, bob.identity.x25519PublicKey,
            helloFields.ephemeralX25519Public, ts)
        val welcomeFields = Handshake.parseWelcome(welcome)
        assertTrue(Handshake.verifyWelcome(welcomeFields, bob.identity.ed25519PublicKey))

        val transcript = Handshake.transcript(helloFields.raw, welcomeFields.raw)
        val keysA = Handshake.deriveTransportKeys(
            ephA.privateKey, alice.x25519PrivateKey, ephB.publicKey, bob.identity.x25519PublicKey,
            initiator = true, transcript = transcript)
        val keysB = Handshake.deriveTransportKeys(
            ephB.privateKey, bob.x25519PrivateKey, ephA.publicKey, alice.identity.x25519PublicKey,
            initiator = false, transcript = transcript)

        assertArrayEquals(keysA.initiatorKey, keysB.initiatorKey)
        assertArrayEquals(keysA.responderKey, keysB.responderKey)
    }

    @Test
    fun `aead channel crosses directions and rejects replay`() {
        val key = ByteArray(32) { it.toByte() }
        val aTx = AeadChannel(key, AeadChannel.DIRECTION_A_TO_B)
        val aRx = AeadChannel(key, AeadChannel.DIRECTION_A_TO_B)
        val payload = "encrypted hello".toByteArray()
        val header = headerBytesFor(payload.size)
        val record = aTx.seal(header, payload)
        assertArrayEquals(payload, aRx.open(header, record))
        // replay of the same sequence number must fail
        assertNull(aRx.open(header, record))
        // wrong direction coin must fail
        val wrongDirection = AeadChannel(key, AeadChannel.DIRECTION_B_TO_A)
        assertNull(wrongDirection.open(headerBytesFor(payload.size), aTx.seal(headerBytesFor(payload.size), payload)))
    }

    @Test
    fun `aead channel detects tampering`() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val aTx = AeadChannel(key, AeadChannel.DIRECTION_A_TO_B)
        val aRx = AeadChannel(key, AeadChannel.DIRECTION_A_TO_B)
        val record = aTx.seal(headerBytesFor(3), "abc".toByteArray())
        val tampered = record.copyOf().also { it[10] = (it[10] + 1).toByte() }
        assertNull(aRx.open(headerBytesFor(3), tampered))
    }

    @Test
    fun `messages sign verify and survive codec roundtrip`() {
        val message = MessageCodec.build(MessageType.TEXT, alice.identity.peerId, bob.identity.peerId, "hi bob".toByteArray())
        val signed = MessageCodec.sign(message, alice)
        assertTrue(signed.verify(alice.identity.ed25519PublicKey))
        assertFalse(signed.verify(bob.identity.ed25519PublicKey))

        val decoded = MessageCodec.decode(MessageCodec.encode(signed))
        assertArrayEquals(signed.id, decoded.id)
        assertEquals(MessageType.TEXT, decoded.type)
        assertArrayEquals(signed.payload, decoded.payload)
        assertTrue(decoded.verify(alice.identity.ed25519PublicKey))

        val tampered = decoded.copyPayload("h $bob".toByteArray())
        assertFalse(tampered.verify(alice.identity.ed25519PublicKey))
    }

    private fun Message.copyPayload(newPayload: ByteArray) =
        Message(version, id, conversationId, type, timestamp, from, to, newPayload, signature)

    @Test
    fun `record codec roundtrips auth msg ack close`() {
        val authBytes = NetworkTestHelpers.authRecord(alice.identity.peerId, alice.identity.ed25519PublicKey)
        val parsed = Records.parseAuth(authBytes)
        assertNotNull(parsed)
        assertEquals(alice.identity.peerId, parsed!!.peerId)

        val message = MessageCodec.sign(
            MessageCodec.build(MessageType.TEXT, alice.identity.peerId, bob.identity.peerId, "hi".toByteArray()),
            alice)
        val epoch = ByteArray(32) { 7 }
        val msgRecord = Records.parseMsg(Records.msgPayload(epoch, MessageCodec.encode(message)))
        assertNotNull(msgRecord)
        assertArrayEquals(epoch, msgRecord!!.epoch)
        assertArrayEquals(MessageCodec.encode(message), msgRecord.messageBytes)

        val ackMessage = MessageCodec.sign(
            MessageCodec.build(MessageType.ACK, bob.identity.peerId, alice.identity.peerId,
                MessageCodec.ackPayload(message.id, DeliveryStatus.ACK_DELIVERED)),
            bob)
        val ackBytes = Records.parseAck(Records.ackPayload(MessageCodec.encode(ackMessage)))
        assertNotNull(ackBytes)
        val ack = MessageCodec.decode(ackBytes!!)
        val (target, status) = MessageCodec.parseAck(ack.payload)!!.let { it.first to it.second }
        assertArrayEquals(message.id, target)
        assertEquals(DeliveryStatus.ACK_DELIVERED, status)

        val close = Records.parseClose(Records.closePayload(3, "bye"))
        assertEquals(3, close!!.code)
        assertEquals("bye", close.text)
    }

    @Test
    fun `ratchet chains stay in sync on both sides and rotate`() {
        val root = alice.conversationRootKey(bob.identity.x25519PublicKey)
        val rootOtherSide = bob.conversationRootKey(alice.identity.x25519PublicKey)
        assertArrayEquals(root, rootOtherSide)

        val aKeys = ConversationKeys(root, selfIsInitiator = true)
        val bKeys = ConversationKeys(rootOtherSide, selfIsInitiator = false)

        aKeys.observePeerEpoch(bKeys.establishSendEpoch())
        bKeys.observePeerEpoch(aKeys.establishSendEpoch())

        for (i in 0 until 5) {
            val k1 = aKeys.nextSendKey()
            val k2 = bKeys.nextRecvKey()
            assertArrayEquals("send chain desynced at $i", k1, k2)
        }
        for (i in 0 until 5) {
            val k1 = bKeys.nextSendKey()
            val k2 = aKeys.nextRecvKey()
            assertArrayEquals("recv chain desynced at $i", k1, k2)
        }

        // epoch rotation resets counters on both directions
        val newEpochA = aKeys.establishSendEpoch()
        bKeys.observePeerEpoch(newEpochA)
        assertArrayEquals(aKeys.nextSendKey(), bKeys.nextRecvKey())
    }

    @Test
    fun `seen ids dedupe and bound`() {
        val seen = network.nexus.core.app.SeenIds(capacity = 4)
        val id1 = MessageCodec.newId()
        assertTrue(seen.add(id1))
        assertFalse(seen.add(id1))
        assertTrue(seen.seen(id1))
        repeat(8) { seen.add(MessageCodec.newId()) }
        assertFalse(seen.seen(id1))
    }

    @Test
    fun `local storage seal open roundtrip`() {
        val plaintext = "stored on device".toByteArray()
        val blob = MessageCodec.sealForLocalStorage(plaintext)
        assertArrayEquals(plaintext, MessageCodec.openLocalStorage(blob))
        val corrupt = blob.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertNull(MessageCodec.openLocalStorage(corrupt))
    }

    private fun headerBytesFor(payloadLength: Int): ByteArray {
        val out = ByteWriter(6)
        out.raw(Wire.MAGIC)
        out.u8(Wire.VERSION.toInt())
        out.u8(FrameType.DATA.id)
        out.u32(payloadLength.toLong() + 4 + 16)
        return out.toByteArray()
    }

    private object NetworkTestHelpers {
        fun authRecord(peerId: String, edKey: ByteArray) =
            Records.authPayload(peerId, edKey, ByteArray(64), 1_700_000_000_000L)
    }
}