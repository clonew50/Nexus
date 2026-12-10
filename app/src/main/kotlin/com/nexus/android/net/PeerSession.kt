package com.nexus.android.net

import com.nexus.android.data.ContactEntity
import network.nexus.core.proto.AeadChannel
import network.nexus.core.proto.Frame
import network.nexus.core.proto.Handshake
import network.nexus.core.proto.Records
import network.nexus.core.proto.Wire

/** One live, authenticated peer connection. */
class PeerSession(
    val peerId: String,
    val contact: ContactEntity,
    val channel: FrameChannel,
    val tx: AeadChannel,
    val rx: AeadChannel,
    val transcript: ByteArray,
    val initiator: Boolean,
    val startedAt: Long = System.currentTimeMillis(),
) {
    @Volatile var lastActivity: Long = startedAt
    @Volatile var messagesSent: Int = 0
    @Volatile var messagesReceived: Int = 0
    @Volatile var bytesSent: Long = 0
    @Volatile var bytesReceived: Long = 0

    fun sessionAgeSeconds(now: Long = System.currentTimeMillis()): Int =
        ((now - startedAt) / 1000).toInt().coerceAtLeast(0)

    /** Header for a DATA frame carrying an encrypted record of [recordLength] bytes. */
    fun dataHeader(recordLength: Int) = Frame.data(ByteArray(recordLength)).headerBytes()

    /** Seal and send an application record. */
    fun sendRecord(payload: ByteArray) {
        val header = dataHeader(payload.size + AeadChannel.OVERHEAD_BYTES)
        val record = tx.seal(header, payload)
        channel.sendFrame(Frame.data(record))
        messagesSent++
        bytesSent += record.size + Wire.HEADER_SIZE
    }

    fun openDataFrame(frame: Frame): ByteArray? {
        bytesReceived += frame.payload.size + Wire.HEADER_SIZE
        return rx.open(dataHeader(frame.payload.size), frame.payload)
    }

    companion object {
        const val AUTH_BYTES = 121
    }
}