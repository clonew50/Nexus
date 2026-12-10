package network.nexus.core.id

import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.util.ByteReader
import network.nexus.core.util.ByteUtils
import network.nexus.core.util.ByteWriter

/** Signed invitation used for out-of-band peer introduction (QR or copied text). */
class Invite(
    val version: Int,
    val peerId: String,
    val username: String?,
    val ed25519PublicKey: ByteArray,
    val x25519PublicKey: ByteArray,
    val timestamp: Long,
    val signature: ByteArray,
    /** Optional reachable address hint ("host:port" or "[v6]:port"); v2+. */
    val addressHint: String? = null,
) {
    init {
        require(ed25519PublicKey.size == 32 && x25519PublicKey.size == 32 && signature.size == 64)
        require(addressHint == null || addressHint.length <= 128) { "address hint too long" }
    }

    fun verify(): Boolean =
        NexusCrypto.ed25519Verify(ed25519PublicKey, canonicalSignBytes(), signature) &&
            PeerId.derive(ed25519PublicKey, x25519PublicKey) == peerId

    private fun canonicalSignBytes(): ByteArray = InviteCodec.canonical(
        version, peerId, username, ed25519PublicKey, x25519PublicKey, timestamp, addressHint
    )
}

class InviteException(message: String) : Exception(message)

object InviteCodec {
    const val URI_PREFIX = "nexus://i/"

    const val V1 = 1
    const val V2 = 2
    const val V = V2

    private val SUPPORTED = setOf(V1, V2)

    /** Build a signed invite for the given identity. */
    fun fromIdentity(
        identity: Identity,
        signer: (ByteArray) -> ByteArray,
        timestamp: Long = System.currentTimeMillis(),
        addressHint: String? = null,
    ): Invite {
        val version = if (addressHint.isNullOrBlank()) V1 else V2
        val hint = if (version == V2) addressHint else null
        val canonical = canonical(version, identity.peerId, identity.username, identity.ed25519PublicKey, identity.x25519PublicKey, timestamp, hint)
        val signature = signer(canonical)
        return Invite(version, identity.peerId, identity.username, identity.ed25519PublicKey, identity.x25519PublicKey, timestamp, signature, hint)
    }

    fun encodeToString(invite: Invite): String =
        ByteUtils.base64Url(encode(invite))

    fun toUri(invite: Invite): String = URI_PREFIX + encodeToString(invite)

    fun encode(invite: Invite): ByteArray {
        val out = ByteWriter(200)
        out.u8(invite.version)
        out.raw(invite.ed25519PublicKey)
        out.raw(invite.x25519PublicKey)
        ByteUtils.writeString(out, invite.peerId)
        ByteUtils.writeString(out, invite.username)
        out.u64(invite.timestamp)
        if (invite.version >= V2) ByteUtils.writeString(out, invite.addressHint)
        out.raw(invite.signature)
        return out.toByteArray()
    }

    @Throws(InviteException::class)
    fun decode(text: String): Invite {
        val trimmed = text.trim()
        val body = if (trimmed.startsWith(URI_PREFIX)) trimmed.substring(URI_PREFIX.length) else trimmed
        val bytes = ByteUtils.fromBase64Url(body) ?: throw InviteException("invalid base64")
        return decodeBytes(bytes)
    }

    @Throws(InviteException::class)
    fun decodeBytes(bytes: ByteArray): Invite {
        try {
            val reader = ByteReader(bytes)
            val version = reader.u8()
            if (version !in SUPPORTED) throw InviteException("unsupported invite version $version")
            val ed = reader.take(32)
            val x = reader.take(32)
            val peerId = ByteUtils.readString(reader) ?: throw InviteException("missing peer id")
            val username = ByteUtils.readString(reader)
            val timestamp = reader.u64()
            val addressHint = if (version >= V2) ByteUtils.readString(reader) else null
            val signature = reader.take(64)
            if (!PeerId.isValid(peerId)) throw InviteException("invalid peer id")
            if (addressHint != null && network.nexus.core.util.TcpEndpoint.parse(addressHint) == null)
                throw InviteException("invite carries an unusable address hint")
            val invite = Invite(version, peerId, username, ed, x, timestamp, signature, addressHint)
            if (!invite.verify()) throw InviteException("invite signature check failed")
            return invite
        } catch (e: IllegalArgumentException) {
            throw InviteException("malformed invite: ${e.message}")
        }
    }

    internal fun canonical(
        version: Int,
        peerId: String,
        username: String?,
        ed25519PublicKey: ByteArray,
        x25519PublicKey: ByteArray,
        timestamp: Long,
        addressHint: String? = null,
    ): ByteArray {
        val out = ByteWriter(180)
        out.u8(version)
        out.raw(ed25519PublicKey)
        out.raw(x25519PublicKey)
        ByteUtils.writeString(out, peerId)
        ByteUtils.writeString(out, username)
        out.u64(timestamp)
        if (version >= V2) ByteUtils.writeString(out, addressHint)
        return out.toByteArray()
    }
}