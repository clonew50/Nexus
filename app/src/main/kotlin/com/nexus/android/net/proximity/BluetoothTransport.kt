package com.nexus.android.net.proximity

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import network.nexus.core.util.LocalPeerId

/**
 * Bluetooth classic discovery (~10m). Bonded devices appear immediately;
 * ACTION_FOUND adds devices that are discoverable right now. Discovery only —
 * the Nexus session itself runs over TCP.
 */
class BluetoothTransport(private val context: Context) : LocalTransport {

    override val kind = "bluetooth"
    override val displayName = "بلوتوث"

    private var adapter: BluetoothAdapter? = null
    private var listener: LocalTransportListener? = null
    private var receiver: BroadcastReceiver? = null
    @Volatile private var running = false

    override fun setListener(listener: LocalTransportListener?) {
        this.listener = listener
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? =
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                    device?.let { emit(it) }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> Unit
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun start() {
        if (running) return
        val bt = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
            ?: return
        adapter = bt
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        context.registerReceiver(btReceiver, filter)
        receiver = btReceiver
        running = true
        runCatching {
            bt.bondedDevices?.forEach { emit(it) }
            if (!bt.isDiscovering) bt.startDiscovery()
        }.onFailure { listener?.onTransportError(kind, it.message ?: "startDiscovery failed") }
    }

    override fun stop() {
        if (!running) return
        runCatching { adapter?.cancelDiscovery() }
        runCatching { context.unregisterReceiver(receiver) }
        receiver = null
        running = false
    }

    @SuppressLint("MissingPermission")
    private fun emit(device: BluetoothDevice) {
        val label = runCatching { device.name }.getOrNull() ?: device.address
        listener?.onLocalPeerFound(LocalPeer(LocalPeerId.stable(device.address), label, kind))
    }

    override fun isAvailable(): Boolean = adapter != null ||
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter != null
}