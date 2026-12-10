package com.nexus.android.net.proximity

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.util.Log
import network.nexus.core.util.LocalPeerId

/**
 * Wi-Fi Direct discovery (works with no router, ~100m line of sight).
 * Discovery only: the Nexus session still runs over TCP once both devices know
 * each other's address (manually or via NSD on the peer-to-peer link).
 */
class WifiDirectTransport(private val context: Context) : LocalTransport {

    override val kind = "wifi-direct"
    override val displayName = "واي-فاي مباشر"

    private var manager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var listener: LocalTransportListener? = null
    private var receiver: BroadcastReceiver? = null
    @Volatile private var running = false

    private val p2pReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    if (state != WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                        listener?.onTransportError(kind, "واي-فاي المباشر مُعطَّل")
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()
            }
        }
    }

    override fun isAvailable(): Boolean =
        context.packageManager.hasSystemFeature("android.hardware.wifi.direct")

    override fun setListener(listener: LocalTransportListener?) {
        this.listener = listener
    }

    @SuppressLint("MissingPermission")
    override fun start() {
        if (running || !isAvailable()) return
        val mgr = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager ?: return
        manager = mgr
        channel = mgr.initialize(context, android.os.Looper.getMainLooper(), null)
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        }
        context.registerReceiver(p2pReceiver, filter)
        receiver = p2pReceiver
        running = true
        runCatching { mgr.discoverPeers(channel, null) }
            .onFailure { listener?.onTransportError(kind, it.message ?: "discoverPeers failed") }
        requestPeers()
    }

    override fun stop() {
        if (!running) return
        runCatching { manager?.stopPeerDiscovery(channel, null) }
        runCatching { context.unregisterReceiver(receiver) }
        receiver = null
        running = false
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        runCatching {
            mgr.requestPeers(ch) { list: WifiP2pDeviceList ->
                val peers = list.deviceList.map { device: WifiP2pDevice ->
                    LocalPeer(LocalPeerId.stable(device.deviceAddress), device.deviceName ?: device.deviceAddress, kind)
                }
                peers.forEach { listener?.onLocalPeerFound(it) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun sdk() = Build.VERSION.SDK_INT
}