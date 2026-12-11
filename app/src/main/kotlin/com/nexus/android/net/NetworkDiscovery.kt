package com.nexus.android.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import network.nexus.core.id.PeerId as NexusPeerId
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/** A peer found on the local network via mDNS/NSD. */
data class DiscoveredPeer(
    val peerId: String,
    val host: String,
    val port: Int,
) {
    val endpoint: String get() = "$host:$port"
}

/**
 * Local-network discovery over Android NSD (mDNS): this device advertises its
 * PeerID on TCP [ConnectionManager.PORT] and resolves peers that advertise the
 * `_nexus._tcp.` service type. Discovery replaces nothing else — a relay is
 * never used — it only supplies direct addresses on the same broadcast domain.
 *
 * The classic listener APIs are used on purpose (identical behavior 26..36).
 */
class NetworkDiscovery(private val context: Context) {

    private val nsd: NsdManager? = runCatching {
        context.applicationContext.getSystemService(NsdManager::class.java)
    }.getOrNull()

    private val _discovered = MutableStateFlow<Map<String, DiscoveredPeer>>(emptyMap())
    val discovered: StateFlow<Map<String, DiscoveredPeer>> = _discovered.asStateFlow()

    private val discovering = AtomicBoolean(false)
    private val advertising = AtomicBoolean(false)

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    var onPeerFound: ((DiscoveredPeer) -> Unit)? = null
    var onPeerLost: ((String) -> Unit)? = null

    fun startDiscovery() {
        if (nsd == null || !discovering.compareAndSet(false, true)) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                Log.i(TAG, "nsd discovery started")
            }

            override fun onDiscoveryStopped(serviceType: String) {
                discovering.set(false)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discovering.set(false)
                Log.w(TAG, "discovery start failed: $errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                discovering.set(false)
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolve(nsd, serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val peerId = PeerIdFor(serviceInfo)
                _discovered.updateMap { remove(peerId) }
                onPeerLost?.invoke(peerId)
            }
        }
        discoveryListener = listener
        runCatching {
            nsd?.discoverServices(ConnectionManager.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            discovering.set(false)
            Log.w(TAG, "discoverServices failed: ${it.message}")
        }
    }

    /**
     * Advertises this device under its PeerID name with the TCP port [port].
     * The DNS-SD service *instance* name must be a valid single label: lowercase
     * letters/digits only (the full PeerID contains ':' which mDNS rejects), so
     * the name is the 50-char base36 body and the full PeerID travels in a TXT
     * attribute. Discovery maps back via [peerIdFor].
     */
    fun startAdvertising(peerId: String, port: Int) {
        if (nsd == null || !advertising.compareAndSet(false, true)) return
        val info = NsdServiceInfo().apply {
            serviceName = NsdName.of(peerId)
            serviceType = ConnectionManager.SERVICE_TYPE
            this.port = port
            setAttribute("v", "1")
            setAttribute("pid", peerId)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(registered: NsdServiceInfo) {
                Log.i(TAG, "advertising ${registered.serviceName} on $port")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                advertising.set(false)
                Log.w(TAG, "advertise failed: $errorCode")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                advertising.set(false)
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                advertising.set(false)
            }
        }
        registrationListener = listener
        runCatching {
            nsd?.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            advertising.set(false)
            Log.w(TAG, "registerService failed: ${it.message}")
        }
    }

    fun stopDiscovery() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        runCatching { nsd?.stopServiceDiscovery(listener) }
        discovering.set(false)
        _discovered.value = emptyMap()
    }

    fun stopAdvertising() {
        val listener = registrationListener ?: return
        registrationListener = null
        runCatching { nsd?.unregisterService(listener) }
        advertising.set(false)
    }

    fun shutdown() {
        stopDiscovery()
        stopAdvertising()
    }

    private val inFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun resolve(nsd: NsdManager, serviceInfo: NsdServiceInfo) {
        val serviceName = serviceInfo.serviceName ?: return
        if (!inFlight.add(serviceName)) return
        runCatching {
            nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    inFlight.remove(serviceName)
                }

                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    inFlight.remove(serviceName)
                    val host = resolved.host?.hostAddress ?: return
                    val port = resolved.port
                    val realPeerId = PeerIdFor(resolved)
                    val peer = DiscoveredPeer(realPeerId, host, port)
                    _discovered.updateMap { put(realPeerId, peer) }
                    onPeerFound?.invoke(peer)
                }
            })
        }.onFailure {
            inFlight.remove(serviceName)
        }
    }

    /** True PeerID from a resolved/lost NsdServiceInfo (TXT pid, legacy name fallback). */
    private fun PeerIdFor(info: NsdServiceInfo): String {
        val txt = runCatching { info.attributes["pid"]?.toString(Charsets.UTF_8) }.getOrNull()
        val full = txt?.takeIf { it.startsWith(NexusPeerId.PREFIX) }
        return full ?: (NexusPeerId.PREFIX + (info.serviceName ?: ""))
    }

    /** Safe DNS label for a PeerID (strip prefix; body is already [a-z0-9]{50}). */
    private object NsdName {
        fun of(peerId: String): String =
            peerId.removePrefix(NexusPeerId.PREFIX).takeIf { it.length == 50 && it.all { c -> c in 'a'..'z' || c in '0'..'9' } }
                ?: "nexus${kotlin.math.abs(peerId.hashCode()).toString(36)}"
    }

    private inline fun MutableStateFlow<Map<String, DiscoveredPeer>>.updateMap(block: MutableMap<String, DiscoveredPeer>.() -> Unit) {
        val copy = HashMap(value)
        block(copy)
        value = copy
    }

    companion object {
        private const val TAG = "NetworkDiscovery"
    }
}