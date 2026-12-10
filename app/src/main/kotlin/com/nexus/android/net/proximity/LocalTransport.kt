package com.nexus.android.net.proximity

/**
 * A proximity transport: a local radio link that can discover nearby devices
 * without any router or internet. Sessions are still established over the
 * Nexus TCP channel — these transports only answer "who is near me".
 */
interface LocalTransport {
    /** Stable id: "wifi-direct" | "bluetooth". */
    val kind: String

    /** Arabic display name for the UI. */
    val displayName: String

    fun isAvailable(): Boolean

    fun setListener(listener: LocalTransportListener?)

    fun start()

    fun stop()
}

/** A nearby device as seen by a [LocalTransport]. [key] is a hardware key, not a peerId. */
data class LocalPeer(val key: String, val label: String, val kind: String)

interface LocalTransportListener {
    fun onLocalPeerFound(peer: LocalPeer)
    fun onLocalPeerLost(key: String)
    fun onTransportError(kind: String, message: String)
}