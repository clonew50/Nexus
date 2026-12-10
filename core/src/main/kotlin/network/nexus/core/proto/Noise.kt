package network.nexus.core.proto

import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.util.ByteReader
import network.nexus.core.util.ByteWriter

/** Noise-XX-inspired handshake over plaintext HELLO/WELCOME frames. */
class HandshakeError(message: String) : Exception(message)

class HelloFields(
    val version: Int,
    val ephemeralX25519Public: ByteArray,
    val staticX25519Public: ByteArray,
    val timestamp: Long,
    val signature: ByteArray,
    val raw: ByteArray,
)

class WelcomeFields(
    val version: Int,
    val serverEphemeralX25519Public: ByteArray,
    val serverStaticX25519Public: ByteArray,
    val timestamp: Long,
    val clientEphemeralX25519Public: ByteArray,
    val signature: ByteArray,
    val raw: ByteArray,
)

/**
 * Symmetric transport keys. The connection initiator (side "A", TCP client)
 * sends with [initiatorKey] and receives with [responderKey]; the responder (side "B")
 * sends with [responderKey] and receives with [initiatorKey].
 */
class TransportKeys(val initiatorKey: ByteArray, val responderKey: ByteArray)

object Handshake {

    const val DOMAIN = "nexus-handshake-v1"
    const val HELLO_TAG = 0x10
    const val WELCOME_TAG = 0x11

    // ---------- client side ----------

    fun buildHello(
        sender: (ByteArray) -> ByteArray,
        ephemeralX25519Public: ByteArray,
        staticX25519Public: ByteArray,
        timestamp: Long = System.currentTimeMillis(),
    ): ByteArray {
        val payload = ByteWriter(80)
        payload.u8(Wire.VERSION.toInt())
        payload.raw(ephemeralX25519Public)
        payload.raw(staticX25519Public)
        payload.u64(timestamp)
        payload.raw(sender(helloSignBytes(ephemeralX25519Public, staticX25519Public, timestamp)))
        return payload.toByteArray()
    }

    fun helloSignBytes(ephemeralX25519Public: ByteArray, staticX25519Public: ByteArray, timestamp: Long): ByteArray {
        val signed = ByteWriter(74)
        signed.u8(HELLO_TAG)
        signed.u8(Wire.VERSION.toInt())
        signed.raw(ephemeralX25519Public)
        signed.raw(staticX25519Public)
        signed.u64(timestamp)
        return signed.toByteArray()
    }

    fun verifyHello(fields: HelloFields, clientEd25519PublicKey: ByteArray): Boolean =
        NexusCrypto.ed25519Verify(
            clientEd25519PublicKey,
            helloSignBytes(fields.ephemeralX25519Public, fields.staticX25519Public, fields.timestamp),
            fields.signature,
        )

    // ---------- server side ----------

    fun buildWelcome(
        sender: (ByteArray) -> ByteArray,
        serverEphemeralX25519Public: ByteArray,
        serverStaticX25519Public: ByteArray,
        clientEphemeralX25519Public: ByteArray,
        timestamp: Long = System.currentTimeMillis(),
    ): ByteArray {
        val payload = ByteWriter(112)
        payload.u8(Wire.VERSION.toInt())
        payload.raw(serverEphemeralX25519Public)
        payload.raw(serverStaticX25519Public)
        payload.u64(timestamp)
        payload.raw(clientEphemeralX25519Public)
        payload.raw(sender(welcomeSignBytes(serverEphemeralX25519Public, serverStaticX25519Public, clientEphemeralX25519Public, timestamp)))
        return payload.toByteArray()
    }

    fun welcomeSignBytes(
        serverEphemeralX25519Public: ByteArray,
        serverStaticX25519Public: ByteArray,
        clientEphemeralX25519Public: ByteArray,
        timestamp: Long,
    ): ByteArray {
        val signed = ByteWriter(107)
        signed.u8(WELCOME_TAG)
        signed.u8(Wire.VERSION.toInt())
        signed.raw(serverEphemeralX25519Public)
        signed.raw(serverStaticX25519Public)
        signed.raw(clientEphemeralX25519Public)
        signed.u64(timestamp)
        return signed.toByteArray()
    }

    fun verifyWelcome(fields: WelcomeFields, serverEd25519PublicKey: ByteArray): Boolean =
        NexusCrypto.ed25519Verify(
            serverEd25519PublicKey,
            welcomeSignBytes(fields.serverEphemeralX25519Public, fields.serverStaticX25519Public, fields.clientEphemeralX25519Public, fields.timestamp),
            fields.signature,
        )

    // ---------- shared ----------

    fun transcript(helloRaw: ByteArray, welcomeRaw: ByteArray): ByteArray =
        NexusCrypto.sha256(byteArrayOf(Wire.VERSION) + DOMAIN.toByteArray(Charsets.UTF_8) + byteArrayOf(0) + helloRaw + welcomeRaw)

    /**
     * Derives transport keys. Caller supplies its own private key material, the peer's
     * public key material and whether it is side A (initiator) or side B (responder).
     * Both sides derive the same key pair.
     */
    fun deriveTransportKeys(
        ownEphemeralPrivate: ByteArray,
        ownStaticPrivate: ByteArray,
        peerEphemeralPublic: ByteArray,
        peerStaticPublic: ByteArray,
        initiator: Boolean,
        transcript: ByteArray,
    ): TransportKeys {
        val ee = NexusCrypto.x25519Agree(ownEphemeralPrivate, peerEphemeralPublic)
        val es = if (initiator) NexusCrypto.x25519Agree(ownStaticPrivate, peerEphemeralPublic)
                  else NexusCrypto.x25519Agree(ownEphemeralPrivate, peerStaticPublic)
        val se = if (initiator) NexusCrypto.x25519Agree(ownEphemeralPrivate, peerStaticPublic)
                  else NexusCrypto.x25519Agree(ownStaticPrivate, peerEphemeralPublic)
        val ikm = ee + es + se
        val master = NexusCrypto.hkdfSha256(ikm, transcript, MASTER_INFO, NexusCrypto.KEY_SIZE)
        val stream = NexusCrypto.hkdfSha256(master, transcript, TRANSPORT_INFO, 64)
        return TransportKeys(stream.copyOf(32), stream.copyOfRange(32, 64))
    }

    @Throws(HandshakeError::class)
    fun parseHello(payload: ByteArray): HelloFields {
        try {
            val reader = ByteReader(payload)
            val version = reader.u8()
            if (version != Wire.VERSION.toInt()) throw HandshakeError("hello version mismatch")
            val eph = reader.take(32)
            val static = reader.take(32)
            val timestamp = reader.u64()
            val signature = reader.take(64)
            if (reader.remaining() != 0) throw HandshakeError("hello has trailing bytes")
            return HelloFields(version, eph, static, timestamp, signature, payload.copyOf())
        } catch (e: IllegalArgumentException) {
            throw HandshakeError("malformed hello: ${e.message}")
        }
    }

    @Throws(HandshakeError::class)
    fun parseWelcome(payload: ByteArray): WelcomeFields {
        try {
            val reader = ByteReader(payload)
            val version = reader.u8()
            if (version != Wire.VERSION.toInt()) throw HandshakeError("welcome version mismatch")
            val eph = reader.take(32)
            val static = reader.take(32)
            val timestamp = reader.u64()
            val clientEph = reader.take(32)
            val signature = reader.take(64)
            if (reader.remaining() != 0) throw HandshakeError("welcome has trailing bytes")
            return WelcomeFields(version, eph, static, timestamp, clientEph, signature, payload.copyOf())
        } catch (e: IllegalArgumentException) {
            throw HandshakeError("malformed welcome: ${e.message}")
        }
    }

    internal val MASTER_INFO = "nexus session v1".toByteArray(Charsets.UTF_8)
    internal val TRANSPORT_INFO = "nexus session v1 transport".toByteArray(Charsets.UTF_8)
}