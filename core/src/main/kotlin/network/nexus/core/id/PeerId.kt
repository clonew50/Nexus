package network.nexus.core.id

import network.nexus.core.crypto.NexusCrypto
import java.math.BigInteger

/**
 * Nexus PeerID derivation and formatting.
 * Format: `nexus:peer:` + exactly 50 lowercase base36 characters (256-bit digest).
 */
object PeerId {

    const val PREFIX = "nexus:peer:"
    const val BODY_LENGTH = 50
    const val SHORT_LENGTH = 8
    private val BASE36 = "0123456789abcdefghijklmnopqrstuvwxyz"

    /** Full PeerID string from the two identity public keys. */
    fun derive(ed25519PublicKey: ByteArray, x25519PublicKey: ByteArray): String {
        val material = ByteArray(64).also {
            System.arraycopy(ed25519PublicKey, 0, it, 0, 32)
            System.arraycopy(x25519PublicKey, 0, it, 32, 32)
        }
        val digest = NexusCrypto.sha256(material)
        return PREFIX + encodeBase36Fixed(digest)
    }

    fun isValid(value: String): Boolean {
        if (!value.startsWith(PREFIX)) return false
        val body = value.substring(PREFIX.length)
        if (body.length != BODY_LENGTH) return false
        for (c in body) if (c !in BASE36) return false
        return true
    }

    fun shortOf(peerId: String): String {
        require(isValid(peerId)) { "invalid peer id" }
        return peerId.substring(PREFIX.length).take(SHORT_LENGTH)
    }

    fun requireValid(peerId: String): String {
        check(isValid(peerId)) { "invariant violated: invalid peer id $peerId" }
        return peerId
    }

    /** Raw 32-byte digest encoded in the PeerID (useful for local comparisons). */
    fun rawBytesOf(peerId: String): ByteArray? {
        if (!isValid(peerId)) return null
        val body = peerId.substring(PREFIX.length)
        return BigInteger(body, 36).let { v ->
            var bytes = v.toByteArray()
            // drop BigInteger sign byte(s), then left-pad to 32
            if (bytes.size > 32) bytes = bytes.copyOfRange(bytes.size - 32, bytes.size)
            ByteArray(32).also { out -> System.arraycopy(bytes, 0, out, 32 - bytes.size, bytes.size) }
        }
    }

    /** Human-readable fingerprint of the Ed25519 identity key (8 hex chars). */
    fun ed25519Fingerprint(ed25519PublicKey: ByteArray): String =
        NexusCrypto.sha256(ed25519PublicKey).take(4).let { raw ->
            buildString { for (b in raw) append("%02x".format(b.toInt() and 0xFF)) }
        }

    /** Mutual safety number (16 hex chars, grouped 4-4-4-4) for two peers. */
    fun safetyNumber(peerIdA: String, peerIdB: String): String {
        val list = listOf(peerIdA, peerIdB).sorted()
        val digest = NexusCrypto.sha256(list[0].toByteArray(Charsets.UTF_8) + list[1].toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        return "${hex.subSequence(0, 4)} ${hex.subSequence(4, 8)} ${hex.subSequence(8, 12)} ${hex.subSequence(12, 16)}"
    }

    private fun encodeBase36Fixed(bytes: ByteArray): String {
        val value = BigInteger(1, bytes)
        val sb = StringBuilder()
        var v = value
        while (v > BigInteger.ZERO) {
            val (q, r) = v.divideAndRemainder(BigInteger.valueOf(36))
            sb.append(BASE36[r.toInt()])
            v = q
        }
        // leading '0' for values shorter than the fixed body length
        while (sb.length < BODY_LENGTH) sb.append('0')
        return sb.reverse().toString()
    }
}