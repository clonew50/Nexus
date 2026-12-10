package com.nexus.android.net

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.nexus.android.NexusApplication
import com.nexus.android.messaging.InboundMessage
import com.nexus.android.net.NetworkStats
import network.nexus.core.app.ParticipationMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Keeps direct peer connections alive while the app is backgrounded
 * (foreground service type connectedDevice). Never starts by itself in
 * OFFLINE mode.
 */
class ConnectionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var notifications: Notifications
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        notifications = Notifications(this)
        val app = NexusApplication.from(this)
        runCatching { scheduleWakeLock() }
        runCatching { startForegroundCompat() }.onFailure {
            // A foreground-service rejection (Android 12+ start restrictions) must
            // never take the process down; keep a background-only service instead.
            android.util.Log.w(TAG, "startForeground failed, continuing without it", it)
            stopSelf()
            return
        }
        observeInbound(app)
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                Notifications.STATUS_NOTIFICATION_ID,
                notifications.statusNotification(0),
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(Notifications.STATUS_NOTIFICATION_ID, notifications.statusNotification(0))
        }
    }

    private fun scheduleWakeLock() {
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nexus:network").apply {
            acquire(10 * 60 * 1000L)
        }
    }

    private fun observeInbound(app: NexusApplication) {
        scope.launch {
            app.messagePipeline.inbound.collect { inbound: InboundMessage ->
                notifications.messageNotification(inbound.peerId, inbound.text ?: "")
                refreshStatus(app)
            }
        }
        scope.launch {
            app.connectionManager.stats.collect {
                refreshStatus(app)
            }
        }
    }

    private fun refreshStatus(app: NexusApplication) {
        val connected = app.connectionManager.stats.value.connectedPeers
        val notification = notifications.statusNotification(connected)
        val manager = getSystemService(android.app.NotificationManager::class.java)
        manager.notify(Notifications.STATUS_NOTIFICATION_ID, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = NexusApplication.from(this)
        runCatching {
            val mode = NexusApplication.loadParticipationMode(this)
            app.connectionManager.participationMode = mode
            if (mode == ParticipationMode.OFFLINE) {
                stopSelf()
            } else {
                app.connectionManager.startListening()
            }
            if (NexusApplication.isProximityEnabled(this)) app.proximityTransports.startAll()
        }.onFailure { android.util.Log.w(TAG, "onStartCommand failed", it) }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "Nexus"

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, ConnectionService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { android.util.Log.w(TAG, "service start rejected", it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ConnectionService::class.java))
        }
    }
}