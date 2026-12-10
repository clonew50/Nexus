package network.nexus.core.util

import java.util.Base64

/** Byte-level helpers shared by every codec in the protocol package. */
object ByteUtils {

    fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX[(v shr 4) and 0xF]).append(HEX[v and 0xF])
        }
        return out.toString()
    }

    fun fromHex(text: String): ByteArray {
        val clean = text.trim().lowercase()
        require(clean.length % 2 == 0) { "hex length must be even" }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "invalid hex input" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun fromBase64Url(text: String): ByteArray? = try {
        var t = text.trim().replace("\n", "").replace("\r", "")
        when (t.length % 4) {
            2 -> t += "=="
            3 -> t += "="
        }
        Base64.getUrlDecoder().decode(t)
    } catch (_: IllegalArgumentException) {
        null
    }

    private val HEX = "0123456789abcdef".toCharArray()

    // ---------- varint (unsigned LEB128) ----------

    fun writeVarint(out: ByteWriter, value: Long) {
        require(value >= 0) { "varint must be non-negative" }
        var v = value
        while (true) {
            val b = (v and 0x7F).toInt()
            v = v ushr 7
            if (v == 0L) {
                out.u8(b)
                return
            }
            out.u8(b or 0x80)
        }
    }

    fun readVarint(reader: ByteReader): Long {
        var result = 0L
        var shift = 0
        while (true) {
            require(shift <= 63) { "varint too long" }
            val b = reader.u8().toLong() and 0xFF
            result = result or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0L) break
            shift += 7
        }
        return result
    }

    /** Writes a length-prefixed (varint) byte string. */
    fun writeBytes(out: ByteWriter, bytes: ByteArray?) {
        if (bytes == null) {
            writeVarint(out, -1L and 0xFFFFFFFFL) // 0xFFFFFFFF marks "absent" (4-byte guard)
            return
        }
        writeVarint(out, bytes.size.toLong())
        out.raw(bytes)
    }

    fun readBytes(reader: ByteReader): ByteArray? {
        val size = readVarint(reader)
        if (size == 0xFFFFFFFFL) return null
        return reader.take(size.toInt())
    }

    fun writeString(out: ByteWriter, value: String?) {
        if (value == null) {
            writeBytes(out, null)
            return
        }
        writeBytes(out, value.toByteArray(Charsets.UTF_8))
    }

    fun readString(reader: ByteReader): String? {
        val bytes = readBytes(reader) ?: return null
        return String(bytes, Charsets.UTF_8)
    }
}

/** Growable big-endian writer. */
class ByteWriter(initialCapacity: Int = 64) {
    private var buf: ByteArray = ByteArray(initialCapacity.coerceAtLeast(32))
    private var len = 0

    val size: Int get() = len

    private fun ensure(extra: Int) {
        if (len + extra > buf.size) {
            var n = buf.size.coerceAtLeast(64)
            while (n < len + extra) n = n shl 1
            buf = buf.copyOf(n)
        }
    }

    fun u8(value: Int): ByteWriter { ensure(1); buf[len++] = value.toByte(); return this }
    fun u16(value: Int): ByteWriter { ensure(2); buf[len++] = (value shr 8).toByte(); buf[len++] = value.toByte(); return this }
    fun u32(value: Long): ByteWriter { ensure(4); write4(value); return this }
    fun u64(value: Long): ByteWriter { ensure(8); for (i in 0 until 8) buf[len++] = (value ushr (56 - 8 * i)).toByte(); return this }
    fun raw(bytes: ByteArray): ByteWriter { ensure(bytes.size); System.arraycopy(bytes, 0, buf, len, bytes.size); len += bytes.size; return this }
    fun raw(bytes: ByteArray, count: Int): ByteWriter { ensure(count); System.arraycopy(bytes, 0, buf, len, count); len += count; return this }

    private fun write4(value: Long) {
        buf[len++] = (value ushr 24).toByte()
        buf[len++] = (value ushr 16).toByte()
        buf[len++] = (value ushr 8).toByte()
        buf[len++] = value.toByte()
    }

    fun toByteArray(): ByteArray = buf.copyOf(len)
}

/** Random-access reader over a byte array. */
class ByteReader(val data: ByteArray, private var pos: Int = 0) {
    fun remaining(): Int = data.size - pos
    fun position(): Int = pos
    fun exhausted(): Boolean = pos >= data.size

    fun u8(): Int {
        require(pos < data.size) { "reader underflow" }
        return data[pos++].toInt() and 0xFF
    }

    fun u16(): Int {
        require(pos + 2 <= data.size) { "reader underflow" }
        val v = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
        pos += 2
        return v
    }

    fun u32(): Long {
        require(pos + 4 <= data.size) { "reader underflow" }
        var v = 0L
        for (i in 0 until 4) v = (v shl 8) or (data[pos + i].toLong() and 0xFF)
        pos += 4
        return v
    }

    fun u64(): Long {
        require(pos + 8 <= data.size) { "reader underflow" }
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (data[pos + i].toLong() and 0xFF)
        pos += 8
        return v
    }

    fun take(count: Int): ByteArray {
        require(count >= 0 && pos + count <= data.size) { "reader underflow" }
        val out = data.copyOfRange(pos, pos + count)
        pos += count
        return out
    }

    fun rest(): ByteArray = take(data.size - pos)
}