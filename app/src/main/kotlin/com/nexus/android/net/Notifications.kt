package com.nexus.android.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.nexus.android.MainActivity
import com.nexus.android.R

/** Foreground + message notifications (Android 13+ requires POST_NOTIFICATIONS). */
class Notifications(private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        val status = NotificationChannel(
            CHANNEL_STATUS,
            "حالة الشبكة",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "إشعار دائم يوضح أن نكسس يحافظ على اتصالاته المباشرة"
            setShowBadge(false)
        }
        manager.createNotificationChannel(status)

        val messages = NotificationChannel(
            CHANNEL_MESSAGES,
            "الرسائل",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "إشعارات الرسائل الواردة من الأصدقاء"
        }
        manager.createNotificationChannel(messages)
    }

    fun statusNotification(connectedPeers: Int): Notification {
        val pending = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setContentTitle("Nexus متصل")
            .setContentText("اتصالات: $connectedPeers")
            .setSmallIcon(R.drawable.ic_stat_nexus)
            .setOngoing(true)
            .setContentIntent(pending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    fun messageNotification(peerId: String, text: String) {
        val pending = PendingIntent.getActivity(
            context, 1, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setContentTitle(peerId.takeLast(8))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_nexus)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        manager.notify(peerId.hashCode(), notification)
    }

    companion object {
        const val CHANNEL_STATUS = "nexus.status"
        const val CHANNEL_MESSAGES = "nexus.messages"
        const val STATUS_NOTIFICATION_ID = 1001
    }
}