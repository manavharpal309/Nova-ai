package com.nova.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ReminderReceiver : BroadcastReceiver() {

    companion object {
        const val EXTRA_MESSAGE = "nova_reminder_message"
        const val EXTRA_ID = "nova_reminder_id"
        const val CHANNEL_ID = "nova_reminders"
    }

    override fun onReceive(context: Context, intent: Intent) {
        try {
            val reminderId = intent.getLongExtra(EXTRA_ID, -1L)
            if (reminderId > 0) ReminderStore.remove(context, reminderId)
            val message = intent.getStringExtra(EXTRA_MESSAGE)?.takeIf { it.isNotBlank() } ?: "Reminder"
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Nova Reminders",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { description = "Reminders set by Nova" }
                nm.createNotificationChannel(channel)
            }
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            val pi = if (launch != null) {
                PendingIntent.getActivity(
                    context,
                    0,
                    launch,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                null
            }
            val builder = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Nova Reminder")
                .setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setDefaults(Notification.DEFAULT_ALL)
            if (pi != null) builder.setContentIntent(pi)
            nm.notify((System.currentTimeMillis() and 0xFFFFFF).toInt(), builder.build())
        } catch (_: Throwable) {
        }
    }
}
