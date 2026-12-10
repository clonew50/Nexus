package com.nexus.android.net.proximity

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Registry of the proximity transports. Devices found here are hardware keys,
 * not Nexus peerIds — they only tell the user who is nearby so they can meet
 * on the same Wi-Fi or share an invite/endpoint. Opt-in: nothing scans unless
 * the user turns proximity on in Settings.
 */
class ProximityTransports(private val context: Context) {

    val all: List<LocalTransport> = listOf(WifiDirectTransport(context), BluetoothTransport(context))

    private val _discovered = MutableStateFlow<Map<String, LocalPeer>>(emptyMap())
    val discovered: StateFlow<Map<String, LocalPeer>> = _discovered.asStateFlow()

    private val listener = object : LocalTransportListener {
        override fun onLocalPeerFound(peer: LocalPeer) {
            _discovered.value = _discovered.value + (peer.key to peer)
        }

        override fun onLocalPeerLost(key: String) {
            _discovered.value = _discovered.value - key
        }

        override fun onTransportError(kind: String, message: String) {
            android.util.Log.w(TAG, "$kind: $message")
        }
    }

    fun startAll() {
        all.forEach { transport ->
            runCatching {
                transport.setListener(listener)
                transport.start()
            }.onFailure { android.util.Log.w(TAG, "${transport.kind} start failed", it) }
        }
    }

    fun stopAll() {
        all.forEach { transport ->
            runCatching {
                transport.stop()
                transport.setListener(null)
            }
        }
    }

    companion object {
        private const val TAG = "Nexus"
    }
}