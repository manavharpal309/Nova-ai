package com.nova.live

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class HabitReminderReceiver : BroadcastReceiver() {

    companion object {
        private const val ACTION_CHECK = "com.nova.live.action.HABIT_REMINDER"
        private const val REQUEST_CODE = 4401
        private const val CHANNEL_ID = "nova_habits"
        private const val NOTIFY_ID = 44011

        private fun parseTime(raw: String): Pair<Int, Int>? {
            val match = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(raw.trim()) ?: return null
            val h = match.groupValues[1].toIntOrNull() ?: return null
            val m = match.groupValues[2].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h to m
        }

        private fun pendingIntent(ctx: Context): PendingIntent {
            val intent = Intent(ctx, HabitReminderReceiver::class.java).setAction(ACTION_CHECK)
            return PendingIntent.getBroadcast(
                ctx,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun schedule(ctx: Context) {
            val time = parseTime(Prefs.habitReminderTime(ctx)) ?: return
            val alarm = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, time.first)
                set(Calendar.MINUTE, time.second)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            val pi = pendingIntent(ctx)
            try {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()) {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                } else {
                    alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                }
            } catch (_: SecurityException) {
                try {
                    alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                } catch (_: Throwable) {
                }
            } catch (_: Throwable) {
            }
        }

        fun cancel(ctx: Context) {
            try {
                val alarm = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val pi = pendingIntent(ctx)
                alarm.cancel(pi)
                pi.cancel()
            } catch (_: Throwable) {
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_CHECK) return
        val pending = goAsync()
        val appCtx = context.applicationContext
        Thread {
            try {
                val text = HabitTool.summaryText(appCtx)
                notify(appCtx, text)
            } catch (_: Throwable) {
            } finally {
                try {
                    HabitReminderReceiver.schedule(appCtx)
                } catch (_: Throwable) {
                }
                try {
                    pending.finish()
                } catch (_: Throwable) {
                }
            }
        }.start()
    }

    private fun notify(ctx: Context, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Nova Habits & Water", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Daily habit aur paani ka reminder" }
            )
        }
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        val pi = if (launch != null) {
            PendingIntent.getActivity(
                ctx,
                44010,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            null
        }
        val timeText = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        val builder = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Habit & Water Check-in")
            .setContentText(text.lineSequence().firstOrNull().orEmpty())
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setDefaults(Notification.DEFAULT_ALL)
        if (pi != null) builder.setContentIntent(pi)
        try {
            nm.notify(NOTIFY_ID, builder.build())
        } catch (_: Throwable) {
        }
    }
}
