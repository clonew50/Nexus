package network.nexus.core.proto

import network.nexus.core.crypto.NexusCrypto

/**
 * Conversation key schedule v1.
 *
 * - Root key: X25519 between the two long-term identity agreement keys.
 * - Each holding-direction keeps a one-way HKDF chain: keys are consumed in
 *   order and discarded, which gives forward secrecy along the chain.
 * - A new "epoch" secret (random 32 bytes) is mixed into the chains whenever a
 *   side starts a fresh transport session, which gives break-in recovery on
 *   reconnect. A full Double Ratchet is out of scope for v1 (post-MVP).
 */
class ConversationKeys(
    private val rootSecret: ByteArray,
    private val selfIsInitiator: Boolean,
) {
    private var sendEpoch: ByteArray = ByteArray(NexusCrypto.KEY_SIZE)
    private var recvEpoch: ByteArray = ByteArray(NexusCrypto.KEY_SIZE)
    private var sendCounter = 0
    private var recvCounter = 0
    private var sendSeed: ByteArray = deriveChain(rootSecret, sendEpoch, selfIsInitiator)
    private var recvSeed: ByteArray = deriveChain(rootSecret, recvEpoch, !selfIsInitiator)

    fun initiatorSide(): Boolean = selfIsInitiator

    /** Establishes a fresh epoch for the sending direction and returns it. */
    fun establishSendEpoch(): ByteArray {
        sendEpoch = NexusCrypto.randomBytes(NexusCrypto.KEY_SIZE)
        sendCounter = 0
        sendSeed = deriveChain(rootSecret, sendEpoch, selfIsInitiator)
        return sendEpoch.copyOf()
    }

    fun currentSendEpoch(): ByteArray = sendEpoch.copyOf()

    fun observePeerEpoch(epoch: ByteArray) {
        require(epoch.size == NexusCrypto.KEY_SIZE) { "epoch must be 32 bytes" }
        recvEpoch = epoch.copyOf()
        recvCounter = 0
        recvSeed = deriveChain(rootSecret, recvEpoch, !selfIsInitiator)
    }

    fun nextSendNonce(): ByteArray = nonceFor(sendCounter)

    fun nextSendKey(): ByteArray {
        val key = sendSeed.copyOf()
        sendSeed = NexusCrypto.hkdfSha256(sendSeed, ByteArray(0), "nexus-chain-v1".toByteArray(Charsets.UTF_8), NexusCrypto.KEY_SIZE)
        sendCounter++
        return key
    }

    fun nextRecvKey(): ByteArray {
        val key = recvSeed.copyOf()
        recvSeed = NexusCrypto.hkdfSha256(recvSeed, ByteArray(0), "nexus-chain-v1".toByteArray(Charsets.UTF_8), NexusCrypto.KEY_SIZE)
        recvCounter++
        return key
    }

    private fun deriveChain(root: ByteArray, epoch: ByteArray, initiator: Boolean): ByteArray {
        val info = if (initiator) "nexus-chain-A-B" else "nexus-chain-B-A"
        return NexusCrypto.hkdfSha256(
            root + epoch,
            ByteArray(0),
            info.toByteArray(Charsets.UTF_8),
            NexusCrypto.KEY_SIZE,
        )
    }

    private fun nonceFor(index: Int): ByteArray =
        ByteArray(12).also { n ->
            n[0] = (index ushr 24 and 0xFF).toByte()
            n[1] = (index ushr 16 and 0xFF).toByte()
            n[2] = (index ushr 8 and 0xFF).toByte()
            n[3] = (index and 0xFF).toByte()
        }
}