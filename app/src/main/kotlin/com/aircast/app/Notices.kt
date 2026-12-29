package com.aircast.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

object Notices {
    const val QUIET = "receiver"
    private const val ALERT = "incoming"

    fun builder(c: Context, channel: String): Notification.Builder {
        if (Build.VERSION.SDK_INT < 26) @Suppress("DEPRECATION") return Notification.Builder(c)
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(QUIET, "Receiver", NotificationManager.IMPORTANCE_MIN))
        manager.createNotificationChannel(NotificationChannel(ALERT, "Incoming screens", NotificationManager.IMPORTANCE_HIGH))
        return Notification.Builder(c, channel)
    }

    /** Used when Android will not let us open the player over another app. */
    fun notifyWaiting(c: Context, open: Intent) {
        val n = builder(c, ALERT).setContentTitle("Someone is casting to this device").setContentText("Open AirCast to watch")
            .setSmallIcon(R.drawable.ic_stat).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_IMMUTABLE)).build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(2, n) }
    }
}
