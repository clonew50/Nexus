package com.nexus.android.net

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import network.nexus.core.proto.Frame
import network.nexus.core.proto.ProtocolException
import network.nexus.core.proto.Wire

class TransportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Read/write NEXUS frames over a TCP socket. One [FrameChannel] per socket; the
 * write side is synchronized because the keepalive pinger and the send path may
 * race.
 */
class FrameChannel(private val socket: Socket) {

    private val input: InputStream = BufferedInputStream(socket.getInputStream())
    private val output: OutputStream = BufferedOutputStream(socket.getOutputStream())

    var onClosed: (() -> Unit)? = null

    fun sendFrame(frame: Frame) {
        synchronized(output) {
            output.write(frame.encode())
            output.flush()
        }
    }

    /** Returns null on clean EOF; throws [TransportException] on malformed data. */
    fun receiveFrame(): Frame? {
        val header = readExactly(Wire.HEADER_SIZE) ?: return null
        val parsed = try {
            Frame.decodeHeader(header)
        } catch (e: ProtocolException) {
            throw TransportException("bad frame header: ${e.message}", e)
        }
        if (parsed.payloadLength > Wire.MAX_PAYLOAD) throw TransportException("frame too large")
        val payload = readExactly(parsed.payloadLength.toInt())
            ?: throw TransportException("truncated frame")
        return Frame(parsed.type, payload)
    }

    private fun readExactly(n: Int): ByteArray? {
        val buffer = ByteArray(n)
        var offset = 0
        while (offset < n) {
            val read = try {
                input.read(buffer, offset, n - offset)
            } catch (e: java.net.SocketTimeoutException) {
                throw TransportException("read timeout", e)
            } catch (e: IOException) {
                throw TransportException("read failed", e)
            }
            if (read < 0) {
                return if (offset == 0) null else throw TransportException("unexpected EOF")
            }
            offset += read
        }
        return buffer
    }

    fun close() {
        try {
            socket.close()
        } catch (_: IOException) {
        } finally {
            onClosed?.invoke()
        }
    }
}