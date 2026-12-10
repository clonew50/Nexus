package network.nexus.core.id

import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.util.ByteReader
import network.nexus.core.util.ByteUtils
import network.nexus.core.util.ByteWriter

/**
 * Encrypted identity backup ("vault").
 *
 * Format: `nexus-backup-v1\n` + base64url of
 *   magic "NK1\0" | u8 version | u32 iterations | salt(16) | nonce(12) | ct||tag
 * The plaintext is a TLV record of identity secrets.
 */
class BackupException(message: String) : Exception(message)

class RestoredIdentity(
    val peerId: String,
    val username: String?,
    val ed25519Seed: ByteArray,
    val x25519PrivateKey: ByteArray,
    val createdAt: Long,
)

object BackupVault {

    const val ARMOR_HEADER = "nexus-backup-v1"
    const val DEFAULT_ITERATIONS = 210_000

    fun export(
        secrets: IdentitySecrets,
        username: String?,
        password: CharArray,
        label: String? = null,
        iterations: Int = DEFAULT_ITERATIONS,
    ): String {
        require(iterations >= 1_000) { "iteration count too low" }
        val salt = NexusCrypto.randomBytes(16)
        val nonce = NexusCrypto.randomBytes(NexusCrypto.NONCE_SIZE)
        val key = NexusCrypto.pbkdf2Sha256(String(password).toByteArray(Charsets.UTF_8), salt, iterations)
        val plaintext = tlvEncode(secrets, username)
        val aad = "$ARMOR_HEADER|$iterations".toByteArray(Charsets.UTF_8)
        val sealed = NexusCrypto.chachaSeal(key, nonce, aad, plaintext)
        val out = ByteWriter(plaintext.size + 64)
        out.raw(byteArrayOf(0x4E, 0x4B, 0x31, 0x00)) // NK1\0
        out.u8(1)
        out.u32(iterations.toLong())
        out.raw(salt)
        out.raw(nonce)
        out.raw(sealed)
        return "$ARMOR_HEADER\n" + ByteUtils.base64Url(out.toByteArray()).chunked(76).joinToString("\n")
    }

    @Throws(BackupException::class)
    fun import(password: CharArray, armored: String): RestoredIdentity {
        val trimmed = armored.trim()
        if (!trimmed.startsWith(ARMOR_HEADER)) throw BackupException("not a nexus backup")
        val b64 = trimmed.substring(trimmed.indexOf('\n').coerceAtLeast(ARMOR_HEADER.length)).replace("\n", "")
        val blob = ByteUtils.fromBase64Url(b64) ?: throw BackupException("corrupt backup payload")
        val reader = ByteReader(blob)
        if (reader.remaining() < 4) throw BackupException("corrupt backup payload")
        val magic = reader.take(4)
        if (!magic.contentEquals(byteArrayOf(0x4E, 0x4B, 0x31, 0x00))) throw BackupException("unsupported backup format")
        val version = reader.u8()
        if (version != 1) throw BackupException("unsupported backup version $version")
        val iterations = reader.u32().toInt()
        val salt = reader.take(16)
        val nonce = reader.take(NexusCrypto.NONCE_SIZE)
        val sealed = reader.rest()
        val key = NexusCrypto.pbkdf2Sha256(String(password).toByteArray(Charsets.UTF_8), salt, iterations)
        val aad = "$ARMOR_HEADER|$iterations".toByteArray(Charsets.UTF_8)
        val plaintext = NexusCrypto.chachaOpen(key, nonce, aad, sealed)
            ?: throw BackupException("wrong password or corrupted backup")
        return tlvDecode(plaintext)
    }

    private fun tlvEncode(secrets: IdentitySecrets, username: String?): ByteArray {
        val identity = secrets.identity
        val out = ByteWriter(160)
        out.u8(0x01); ByteUtils.writeBytes(out, secrets.ed25519Seed)
        out.u8(0x02); ByteUtils.writeBytes(out, secrets.x25519PrivateKey)
        out.u8(0x04); ByteUtils.writeString(out, identity.peerId)
        out.u8(0x05); ByteUtils.writeString(out, username ?: identity.username)
        out.u8(0x06); out.u64(identity.createdAt)
        return out.toByteArray()
    }

    @Throws(BackupException::class)
    private fun tlvDecode(bytes: ByteArray): RestoredIdentity {
        val reader = ByteReader(bytes)
        var seed: ByteArray? = null
        var xPriv: ByteArray? = null
        var peerId: String? = null
        var username: String? = null
        var createdAt = 0L
        try {
            while (!reader.exhausted()) {
                val tag = reader.u8()
                when (tag) {
                    0x01 -> seed = ByteUtils.readBytes(reader)
                    0x02 -> xPriv = ByteUtils.readBytes(reader)
                    0x04 -> peerId = ByteUtils.readString(reader)
                    0x05 -> username = ByteUtils.readString(reader)
                    0x06 -> createdAt = reader.u64()
                    else -> throw BackupException("unknown tlv tag $tag")
                }
            }
        } catch (e: IllegalArgumentException) {
            throw BackupException("corrupt backup record")
        }
        if (seed == null || xPriv == null || peerId == null || seed.size != 32 || xPriv.size != 32)
            throw BackupException("incomplete backup record")
        if (!PeerId.isValid(peerId)) throw BackupException("invalid peer id in backup")
        return RestoredIdentity(peerId, username, seed, xPriv, createdAt)
    }
}