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
) {
    init {
        require(ed25519PublicKey.size == 32 && x25519PublicKey.size == 32 && signature.size == 64)
    }

    fun verify(): Boolean =
        NexusCrypto.ed25519Verify(ed25519PublicKey, canonicalSignBytes(), signature) &&
            PeerId.derive(ed25519PublicKey, x25519PublicKey) == peerId

    private fun canonicalSignBytes(): ByteArray = InviteCodec.canonical(
        version, peerId, username, ed25519PublicKey, x25519PublicKey, timestamp
    )
}

class InviteException(message: String) : Exception(message)

object InviteCodec {
    const val URI_PREFIX = "nexus://i/"

    private const val V: Int = 1

    /** Build a signed invite for the given identity. */
    fun fromIdentity(identity: Identity, signer: (ByteArray) -> ByteArray, timestamp: Long = System.currentTimeMillis()): Invite {
        val canonical = canonical(V, identity.peerId, identity.username, identity.ed25519PublicKey, identity.x25519PublicKey, timestamp)
        val signature = signer(canonical)
        return Invite(V, identity.peerId, identity.username, identity.ed25519PublicKey, identity.x25519PublicKey, timestamp, signature)
    }

    fun encodeToString(invite: Invite): String =
        ByteUtils.base64Url(encode(invite))

    fun toUri(invite: Invite): String = URI_PREFIX + encodeToString(invite)

    fun encode(invite: Invite): ByteArray {
        val out = ByteWriter(160)
        out.u8(invite.version)
        out.raw(invite.ed25519PublicKey)
        out.raw(invite.x25519PublicKey)
        ByteUtils.writeString(out, invite.peerId)
        ByteUtils.writeString(out, invite.username)
        out.u64(invite.timestamp)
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
            if (version != V) throw InviteException("unsupported invite version $version")
            val ed = reader.take(32)
            val x = reader.take(32)
            val peerId = ByteUtils.readString(reader) ?: throw InviteException("missing peer id")
            val username = ByteUtils.readString(reader)
            val timestamp = reader.u64()
            val signature = reader.take(64)
            if (!PeerId.isValid(peerId)) throw InviteException("invalid peer id")
            val invite = Invite(version, peerId, username, ed, x, timestamp, signature)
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
    ): ByteArray {
        val out = ByteWriter(140)
        out.u8(version)
        out.raw(ed25519PublicKey)
        out.raw(x25519PublicKey)
        ByteUtils.writeString(out, peerId)
        ByteUtils.writeString(out, username)
        out.u64(timestamp)
        return out.toByteArray()
    }
}