package network.nexus.core.proto

import network.nexus.core.util.ByteReader
import network.nexus.core.util.ByteUtils
import network.nexus.core.util.ByteWriter

/**
 * Federated relay envelope v1 (user-consented deviation from direct-only,
 * needed when both sides sit behind CGNAT). The volunteer peer forwards the
 * inner record verbatim, so the recipient still sees a normal, signed,
 * end-to-end-encrypted application message. The relay learns only the
 * destination peerId and ciphertext bytes.
 */
object RelayCodec {

    const val VERSION = 1

    fun payloadV1(destPeerId: String, innerRecordBytes: ByteArray): ByteArray {
        val out = ByteWriter(innerRecordBytes.size + 64)
        out.u8(VERSION)
        ByteUtils.writeString(out, destPeerId)
        ByteUtils.writeBytes(out, innerRecordBytes)
        return out.toByteArray()
    }

    class Parsed(val destPeerId: String, val inner: ByteArray)

    fun parse(payload: ByteArray): Parsed? {
        if (payload.isEmpty()) return null
        val reader = ByteReader(payload)
        val version = reader.u8()
        if (version != VERSION) return null
        val dest = ByteUtils.readString(reader) ?: return null
        val inner = ByteUtils.readBytes(reader) ?: return null
        return Parsed(dest, inner)
    }
}