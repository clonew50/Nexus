package network.nexus.core.id

import network.nexus.core.crypto.Ed25519KeyPair
import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.crypto.X25519KeyPair
import network.nexus.core.proto.MessageCodec

/**
 * Public identity data. Safe to share; the private half lives in [IdentitySecrets].
 */
class Identity(
    val peerId: String,
    val username: String?,
    val ed25519PublicKey: ByteArray,
    val x25519PublicKey: ByteArray,
    val createdAt: Long,
) {
    val fingerprint: String get() = PeerId.ed25519Fingerprint(ed25519PublicKey)

    fun matches(other: Identity): Boolean =
        peerId == other.peerId &&
            NexusCrypto.constantTimeEquals(ed25519PublicKey, other.ed25519PublicKey) &&
            NexusCrypto.constantTimeEquals(x25519PublicKey, other.x25519PublicKey)

    override fun equals(other: Any?): Boolean = (other as? Identity)?.matches(this) == true
    override fun hashCode(): Int = peerId.hashCode()
}

/**
 * Identity + private key material. Exists only in process memory and inside
 * the OS key store wrapper; never written to the local database or logs.
 */
class IdentitySecrets(
    val identity: Identity,
    val ed25519Seed: ByteArray,
    val x25519PrivateKey: ByteArray,
) {
    val peerId: String get() = identity.peerId

    fun sign(data: ByteArray): ByteArray = NexusCrypto.ed25519Sign(ed25519Seed, data)

    fun conversationRootKey(peerX25519PublicKey: ByteArray): ByteArray =
        NexusCrypto.x25519Agree(x25519PrivateKey, peerX25519PublicKey)

    fun destroy() {
        ed25519Seed.fill(0)
        x25519PrivateKey.fill(0)
    }
}

object IdentityFactory {

    fun create(username: String?, nowMillis: Long = System.currentTimeMillis()): IdentitySecrets {
        val ed = NexusCrypto.ed25519Generate()
        val x = NexusCrypto.x25519Generate()
        val peerId = PeerId.derive(ed.publicKey, x.publicKey)
        val identity = Identity(peerId, username, ed.publicKey, x.publicKey, nowMillis)
        return IdentitySecrets(identity, ed.seed, x.privateKey)
    }

    fun conversationId(peerIdA: String, peerIdB: String): ByteArray = MessageCodec.conversationIdFor(peerIdA, peerIdB)
}