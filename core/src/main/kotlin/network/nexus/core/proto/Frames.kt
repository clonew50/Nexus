package network.nexus.core.proto

import network.nexus.core.util.ByteReader
import network.nexus.core.util.ByteWriter

/** Wire-level frame constants (NEXUS-PROTOCOL v1). */
object Wire {
    const val MAGIC_0: Byte = 0x4E // 'N'
    const val MAGIC_1: Byte = 0x58 // 'X'
    const val VERSION: Byte = 1
    const val HEADER_SIZE = 8 // magic(2) + version(1) + type(1) + length(4)
    const val MAX_PAYLOAD = 16 shl 20 // 16 MiB
    val MAGIC: ByteArray = byteArrayOf(MAGIC_0, MAGIC_1)
}

enum class FrameType(val id: Int) {
    HELLO(0x10),
    WELCOME(0x11),
    PING(0x12),
    PONG(0x13),
    DATA(0x20),
    CLOSE(0x2F),
    RELAY(0x30);

    companion object {
        fun from(id: Int): FrameType? = values().firstOrNull { it.id == id }
    }
}

/** One wire frame: fixed header + opaque payload. */
class Frame(val type: FrameType, val payload: ByteArray) {

    fun encode(): ByteArray {
        require(payload.size <= Wire.MAX_PAYLOAD) { "frame payload too large" }
        val out = ByteWriter(Wire.HEADER_SIZE + payload.size)
        out.raw(Wire.MAGIC)
        out.u8(Wire.VERSION.toInt())
        out.u8(type.id)
        out.u32(payload.size.toLong())
        out.raw(payload)
        return out.toByteArray()
    }

    /** Header bytes as used on the wire (needed as AEAD associated data). */
    fun headerBytes(): ByteArray {
        val out = ByteWriter(Wire.HEADER_SIZE)
        out.raw(Wire.MAGIC)
        out.u8(Wire.VERSION.toInt())
        out.u8(type.id)
        out.u32(payload.size.toLong())
        return out.toByteArray()
    }

    companion object {
        fun hello(payload: ByteArray) = Frame(FrameType.HELLO, payload)
        fun welcome(payload: ByteArray) = Frame(FrameType.WELCOME, payload)
        fun ping() = Frame(FrameType.PING, ByteArray(0))
        fun pong() = Frame(FrameType.PONG, ByteArray(0))
        fun data(payload: ByteArray) = Frame(FrameType.DATA, payload)
        fun close(reason: String) = Frame(FrameType.CLOSE, reason.toByteArray(Charsets.UTF_8))

        @Throws(ProtocolException::class)
        fun decodeHeader(bytes: ByteArray): FrameHeader {
            if (bytes.size < Wire.HEADER_SIZE) throw ProtocolException("header too short")
            val reader = ByteReader(bytes)
            val m0 = reader.u8().toByte()
            val m1 = reader.u8().toByte()
            if (m0 != Wire.MAGIC_0 || m1 != Wire.MAGIC_1) throw ProtocolException("bad magic")
            val version = reader.u8().toByte()
            if (version != Wire.VERSION) throw ProtocolException("unsupported protocol version $version")
            val typeId = reader.u8()
            val length = reader.u32()
            return FrameHeader(version, typeId, length)
        }
    }
}

class FrameHeader(val version: Byte, val typeId: Int, val payloadLength: Long) {
    val type: FrameType by lazy {
        FrameType.from(typeId) ?: throw ProtocolException("unknown frame type 0x${Integer.toHexString(typeId)}")
    }
}

class ProtocolException(message: String) : Exception(message)