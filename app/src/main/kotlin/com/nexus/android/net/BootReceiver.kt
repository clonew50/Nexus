package com.nexus.android.net

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nexus.android.NexusApplication
import network.nexus.core.app.ParticipationMode

/** Re-arms the node after reboot when the user opted into background participation. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = NexusApplication.from(context)
        val mode = app.connectionManager.participationMode
        if (mode == ParticipationMode.OFFLINE) return
        if (mode == ParticipationMode.BATTERY_SAVER) return
        ConnectionService.start(context)
    }
}