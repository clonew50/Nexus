package network.nexus.core.util

import network.nexus.core.crypto.NexusCrypto

/**
 * Stable opaque id for a locally discovered device (Bluetooth address, Wi-Fi
 * Direct MAC). This is NOT a Nexus peerId — it only identifies hardware so the
 * UI can list nearby devices; identity is still proven over the protocol.
 */
object LocalPeerId {
    const val DOMAIN = "nexus-local-peer-v1"

    fun stable(raw: String): String = NexusCrypto.sha256((DOMAIN + raw).toByteArray(Charsets.UTF_8))
        .let { raw2 -> ByteUtils.hex(raw2).take(32) }
}