package network.nexus.core.proto

import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.util.ByteReader
import network.nexus.core.util.ByteUtils
import network.nexus.core.util.ByteWriter

/** Sealed application record types (carried inside DATA frames). */
object RecordType {
    const val AUTH = 1
    const val MSG = 2
    const val ACK = 3
    const val CLOSE = 4
    const val RELAY = 5
}

/**
 * One-direction AEAD channel. Sequence numbers strictly increase; a replay or
 * authentication failure returns null and the caller must drop the session.
 */
class AeadChannel(private val key: ByteArray, val direction: Byte) {

    private var sendSeq = 0
    private var highestSeenSeq = -1

    init {
        require(key.size == NexusCrypto.KEY_SIZE) { "channel key must be 32 bytes" }
        require(direction == 0.toByte() || direction == 1.toByte()) { "direction must be 0 or 1" }
    }

    /** Seals a record for this direction. [frameHeader] is the on-wire header (6 bytes). */
    fun seal(frameHeader: ByteArray, plaintext: ByteArray): ByteArray {
        val seqBytes = seqBytes(sendSeq)
        val aad = frameHeader + byteArrayOf(direction) + seqBytes
        val ciphertext = NexusCrypto.chachaSeal(key, nonce(sendSeq), aad, plaintext)
        sendSeq++
        return seqBytes + ciphertext
    }

    /** Opens a record; returns plaintext or null on failure/replay. */
    fun open(frameHeader: ByteArray, record: ByteArray): ByteArray? {
        if (record.size < 4) return null
        val seq = ((record[0].toInt() and 0xFF) shl 24) or
            ((record[1].toInt() and 0xFF) shl 16) or
            ((record[2].toInt() and 0xFF) shl 8) or
            (record[3].toInt() and 0xFF)
        if (seq <= highestSeenSeq) return null
        val seqBytes = record.copyOf(4)
        val aad = frameHeader + byteArrayOf(direction) + seqBytes
        val plaintext = NexusCrypto.chachaOpen(key, nonce(seq), aad, record.copyOfRange(4, record.size))
            ?: return null
        highestSeenSeq = seq
        return plaintext
    }

    companion object {
        /** ChaCha20-Poly1305 tag overhead added to every sealed record. */
        const val OVERHEAD_BYTES = 16

        const val DIRECTION_A_TO_B: Byte = 0
        const val DIRECTION_B_TO_A: Byte = 1

        private fun seqBytes(seq: Int): ByteArray = byteArrayOf(
            (seq ushr 24 and 0xFF).toByte(),
            (seq ushr 16 and 0xFF).toByte(),
            (seq ushr 8 and 0xFF).toByte(),
            (seq and 0xFF).toByte(),
        )

        private fun nonce(seq: Int): ByteArray {
            val n = seqBytes(seq)
            return n + ByteArray(8)
        }
    }
}

/** Application-level records inside DATA frames. */
object Records {

    fun authPayload(peerId: String, ed25519PublicKey: ByteArray, signature: ByteArray, timestamp: Long): ByteArray {
        val out = ByteWriter(120)
        out.u8(RecordType.AUTH)
        ByteUtils.writeString(out, peerId)
        out.raw(ed25519PublicKey)
        out.u64(timestamp)
        out.raw(signature)
        return out.toByteArray()
    }

    fun parseAuth(payload: ByteArray): AuthRecord? {
        return try {
            val reader = ByteReader(payload)
            val recordType = reader.u8()
            if (recordType != RecordType.AUTH) return null
            val peerId = ByteUtils.readString(reader) ?: return null
            val ed = reader.take(32)
            val timestamp = reader.u64()
            val signature = reader.take(64)
            AuthRecord(peerId, ed, timestamp, signature)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun authSignBytes(transcript: ByteArray, peerId: String, ed25519PublicKey: ByteArray): ByteArray =
        NexusCrypto.sha256(transcript + peerId.toByteArray(Charsets.UTF_8) + ed25519PublicKey)

    /**
     * MSG record: type, optional 32-byte epoch (set when the sender rotated keys),
     * then the protocol message bytes.
     */
    fun msgPayload(epoch: ByteArray?, messageBytes: ByteArray): ByteArray {
        val out = ByteWriter(messageBytes.size + 40)
        out.u8(RecordType.MSG)
        out.u8(if (epoch != null) 1 else 0)
        if (epoch != null) out.raw(epoch)
        ByteUtils.writeBytes(out, messageBytes)
        return out.toByteArray()
    }

    fun parseMsg(payload: ByteArray): MsgRecord? {
        return try {
            val reader = ByteReader(payload)
            val recordType = reader.u8()
            if (recordType != RecordType.MSG) return null
            val hasEpoch = reader.u8()
            val epoch = if (hasEpoch == 1) reader.take(32) else null
            val message = ByteUtils.readBytes(reader)
            MsgRecord(epoch, message)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun ackPayload(ackMessageBytes: ByteArray): ByteArray {
        val out = ByteWriter(ackMessageBytes.size + 8)
        out.u8(RecordType.ACK)
        ByteUtils.writeBytes(out, ackMessageBytes)
        return out.toByteArray()
    }

    fun parseAck(payload: ByteArray): ByteArray? {
        return try {
            val reader = ByteReader(payload)
            val recordType = reader.u8()
            if (recordType != RecordType.ACK) return null
            ByteUtils.readBytes(reader)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun closePayload(code: Int, text: String): ByteArray {
        val out = ByteWriter(text.length + 8)
        out.u8(RecordType.CLOSE)
        out.u8(code)
        ByteUtils.writeString(out, text)
        return out.toByteArray()
    }

    fun parseClose(payload: ByteArray): CloseRecord? {
        return try {
            val reader = ByteReader(payload)
            val recordType = reader.u8()
            if (recordType != RecordType.CLOSE) return null
            val code = reader.u8()
            val text = ByteUtils.readString(reader) ?: ""
            CloseRecord(code, text)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

class AuthRecord(val peerId: String, val ed25519PublicKey: ByteArray, val timestamp: Long, val signature: ByteArray)

class MsgRecord(val epoch: ByteArray?, val messageBytes: ByteArray?)

class CloseRecord(val code: Int, val text: String)