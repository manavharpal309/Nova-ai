package com.nova.live

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.ContactsContract
import org.json.JSONObject
import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale

object BirthdayTool {

    private data class Occasion(
        val contactId: Long,
        val name: String,
        val month: Int,
        val day: Int,
        val year: Int?,
        val typeName: String
    )

    private data class Upcoming(val occasion: Occasion, val date: LocalDate, val daysLeft: Long)

    private val DAY_FMT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needContacts(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put(
                "error",
                "Contacts permission is off. Ask the user to allow Contacts permission on the prompt that just opened, then try again."
            )
            .put("needs_contacts_permission", true)

    private fun hasContacts(ctx: Context): Boolean = try {
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun parseDate(raw: String): Pair<Int, Pair<Int, Int?>>? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val core = s.substringBefore('T').substringBefore(' ')
        var month: Int?
        var day: Int?
        var year: Int? = null
        if (core.startsWith("--")) {
            val parts = core.removePrefix("--").split(Regex("[^0-9]+")).filter { it.isNotEmpty() }
            if (parts.size < 2) return null
            month = parts[0].toIntOrNull()
            day = parts[1].toIntOrNull()
        } else {
            val onlyDigits = core.all { it.isDigit() }
            if (onlyDigits && core.length == 8) {
                year = core.substring(0, 4).toIntOrNull()
                month = core.substring(4, 6).toIntOrNull()
                day = core.substring(6, 8).toIntOrNull()
            } else {
                val parts = core.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }
                when (parts.size) {
                    3 -> {
                        year = parts[0].toIntOrNull()
                        month = parts[1].toIntOrNull()
                        day = parts[2].toIntOrNull()
                    }
                    2 -> {
                        month = parts[0].toIntOrNull()
                        day = parts[1].toIntOrNull()
                    }
                    else -> return null
                }
            }
        }
        val m = month ?: return null
        val d = day ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        try {
            LocalDate.of(2000, m, d)
        } catch (_: DateTimeException) {
            return null
        }
        val y = year?.takeIf { it in 1900..2100 }
        return m to (d to y)
    }

    private fun load(ctx: Context): List<Occasion> {
        val out = mutableListOf<Occasion>()
        val projection = arrayOf(
            ContactsContract.Data.CONTACT_ID,
            ContactsContract.Data.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Event.TYPE,
            ContactsContract.CommonDataKinds.Event.START_DATE
        )
        val selection = ContactsContract.Data.MIMETYPE + " = ?"
        val selectionArgs = arrayOf(ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE)
        ctx.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { c ->
            while (c.moveToNext()) {
                val contactId = c.getLong(0)
                val name = c.getString(1)?.trim().orEmpty().ifEmpty { "Unknown" }
                val type = c.getInt(2)
                val raw = c.getString(3) ?: continue
                val parsed = parseDate(raw) ?: continue
                val (month, dayYear) = parsed
                val (day, year) = dayYear
                val typeName = when (type) {
                    ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY -> "Birthday"
                    ContactsContract.CommonDataKinds.Event.TYPE_ANNIVERSARY -> "Anniversary"
                    else -> "Event"
                }
                out.add(Occasion(contactId, name, month, day, year, typeName))
            }
        }
        return out.distinctBy { listOf(it.contactId, it.month, it.day, it.typeName) }
    }

    private fun nextDate(o: Occasion, today: LocalDate): LocalDate {
        for (year in today.year..(today.year + 1)) {
            val d = try {
                LocalDate.of(year, o.month, o.day)
            } catch (_: DateTimeException) {
                LocalDate.of(year, 2, 28)
            }
            if (!d.isBefore(today)) return d
        }
        return LocalDate.of(today.year + 1, o.month, if (o.month == 2 && o.day == 29) 28 else o.day)
    }

    private fun dayText(daysLeft: Long): String = when (daysLeft) {
        0L -> "aaj"
        1L -> "kal"
        else -> "$daysLeft din baad"
    }

    private fun ageNote(o: Occasion, date: LocalDate): String? {
        val y = o.year ?: return null
        val n = date.year - y
        if (n <= 0 || n > 150) return null
        return if (o.typeName == "Birthday") "$n saal ke ho rahe hain" else "$n saal"
    }

    private fun upcomingList(ctx: Context, days: Int): List<Upcoming> {
        val today = LocalDate.now()
        return load(ctx)
            .map { o ->
                val d = nextDate(o, today)
                Upcoming(o, d, java.time.temporal.ChronoUnit.DAYS.between(today, d))
            }
            .filter { it.daysLeft in 0..days.toLong() }
            .sortedWith(compareBy<Upcoming> { it.daysLeft }.thenBy { it.occasion.name.lowercase() })
    }

    private fun line(u: Upcoming): String {
        val age = ageNote(u.occasion, u.date)
        val extra = if (age != null) ", $age" else ""
        return "${u.occasion.name} — ${u.occasion.typeName}: ${DAY_FMT.format(u.date)} (${dayText(u.daysLeft)}$extra)"
    }

    private fun defaultWish(o: Occasion): String = when (o.typeName) {
        "Birthday" -> "Happy Birthday, ${o.name}! Aapka din shandaar ho aur saal khushiyon se bhara rahe. — Nova"
        "Anniversary" -> "Happy Anniversary, ${o.name}! Aapki jodi hamesha khush rahe. — Nova"
        else -> "Mubarak ho, ${o.name}! — Nova"
    }

    private fun wish(ctx: Context, args: JSONObject): JSONObject {
        val query = args.optString("contact").trim().ifEmpty { args.optString("name").trim() }
        val number = args.optString("number").trim()
        val today = LocalDate.now()
        val all = load(ctx)
        if (all.isEmpty()) {
            return fail("Contacts me koi birthday ya anniversary save nahi hai. Contacts app me date add karo.")
        }
        val targets: List<Occasion> = if (query.isEmpty()) {
            if (number.isNotEmpty()) return fail("number ke saath contact/name bhi do")
            val todays = all.filter { nextDate(it, today) == today }
            if (todays.isEmpty()) {
                return fail("Aaj kisi ka birthday ya anniversary nahi hai. 'birthdays upcoming' se aane wali dates dekho.")
            }
            todays
        } else {
            val q = query.lowercase()
            val exact = all.filter { it.name.lowercase() == q }
            val found = if (exact.isNotEmpty()) exact else all.filter { it.name.lowercase().contains(q) }
            if (found.isEmpty()) return fail("Contacts me '$query' naam ka koi birthday/anniversary nahi mila.")
            val preferred = found.firstOrNull { it.typeName == "Birthday" } ?: found.first()
            listOf(preferred)
        }
        val custom = args.optString("message").trim()
        val lines = mutableListOf<String>()
        var anyOk = false
        var anySent = false
        for (t in targets) {
            val msg = custom.ifEmpty { defaultWish(t) }
            val payload = JSONObject().put("message", msg)
            if (number.isNotEmpty() && targets.size == 1) {
                payload.put("number", number)
            } else {
                payload.put("contact", t.name)
            }
            val res = WhatsAppTool.send(ctx, payload)
            if (res.optBoolean("ok")) anyOk = true
            if (res.optBoolean("sent")) anySent = true
            val detail = if (res.optBoolean("ok")) {
                res.optString("result").ifBlank { "WhatsApp opened" }
            } else {
                res.optString("error").ifBlank { "failed" }
            }
            lines.add("${t.name} (${t.typeName}): $detail")
        }
        val summary = lines.joinToString("\n")
        val out = JSONObject()
            .put("ok", anyOk)
            .put("sent", anySent)
            .put("result", "Birthday wish:\n$summary")
        if (!anyOk) out.put("error", summary)
        return out
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        return try {
        val action = args.optString("action").trim().lowercase().ifEmpty { "upcoming" }
        when (action) {
            "upcoming", "list", "aane_wale" -> {
                if (!hasContacts(ctx)) return needContacts()
                val days = args.optInt("days", 30).coerceIn(1, 3660)
                val limit = args.optInt("limit", 15).coerceIn(1, 50)
                val list = upcomingList(ctx, days).take(limit)
                if (list.isEmpty()) {
                    ok("Agle $days din me koi birthday ya anniversary nahi hai. Contacts me dates add karne par yahan dikhengi.")
                } else {
                    val lines = list.mapIndexed { i, u -> "${i + 1}. ${line(u)}" }
                    ok("Upcoming birthdays & anniversaries (agle $days din, ${list.size}):\n" + lines.joinToString("\n"))
                }
            }
            "today", "aaj" -> {
                if (!hasContacts(ctx)) return needContacts()
                val list = upcomingList(ctx, 0)
                if (list.isEmpty()) {
                    ok("Aaj kisi ka birthday ya anniversary nahi hai.")
                } else {
                    ok("Aaj ke birthdays & anniversaries (${list.size}):\n" + list.joinToString("\n") { "• ${line(it)}" })
                }
            }
            "wish", "wish_today", "send_wish", "wish_all" -> {
                if (!hasContacts(ctx)) return needContacts()
                wish(ctx, args)
            }
            "remind_on", "remind", "on", "enable_reminder" -> {
                val hour = if (args.has("hour")) args.optInt("hour") else Prefs.birthdayReminderHour(ctx)
                val minute = if (args.has("minute")) args.optInt("minute") else Prefs.birthdayReminderMinute(ctx)
                if (hour !in 0..23 || minute !in 0..59) return fail("hour 0-23 aur minute 0-59 ke beech hone chahiye")
                Prefs.get(ctx).edit()
                    .putBoolean(Prefs.KEY_BIRTHDAY_REMINDER_ENABLED, true)
                    .putInt(Prefs.KEY_BIRTHDAY_REMINDER_HOUR, hour)
                    .putInt(Prefs.KEY_BIRTHDAY_REMINDER_MINUTE, minute)
                    .apply()
                BirthdayReminderReceiver.schedule(ctx)
                val timeText = String.format(Locale.US, "%02d:%02d", hour, minute)
                ok("Daily birthday reminder ON — roz $timeText baje. Aaj/kal ke birthdays aur anniversaries ka alert aayega (notification permission zaroori hai).")
            }
            "remind_off", "reminder_off", "off", "disable_reminder" -> {
                Prefs.get(ctx).edit().putBoolean(Prefs.KEY_BIRTHDAY_REMINDER_ENABLED, false).apply()
                BirthdayReminderReceiver.cancel(ctx)
                ok("Daily birthday reminder OFF ho gaya.")
            }
            "status" -> {
                if (!hasContacts(ctx)) return needContacts()
                val enabled = Prefs.birthdayReminderEnabled(ctx)
                val timeText = String.format(
                    Locale.US,
                    "%02d:%02d",
                    Prefs.birthdayReminderHour(ctx),
                    Prefs.birthdayReminderMinute(ctx)
                )
                val all = load(ctx)
                val next = upcomingList(ctx, 7)
                val sb = StringBuilder()
                sb.append("Birthday reminder: ").append(if (enabled) "ON, roz $timeText" else "OFF")
                sb.append("\nContacts me birthdays/anniversaries: ").append(all.size)
                if (next.isEmpty()) {
                    sb.append("\nAgle 7 din me kuch nahi.")
                } else {
                    sb.append("\nAgle 7 din:\n").append(next.joinToString("\n") { "• ${line(it)}" })
                }
                JSONObject().put("ok", true).put("result", sb.toString())
                    .put("reminder_enabled", enabled)
                    .put("reminder_time", timeText)
            }
            else -> fail("Unknown action: $action. Use upcoming, today, wish, remind_on, remind_off or status.")
        }
        } catch (_: SecurityException) {
            needContacts()
        } catch (t: Throwable) {
            fail("Birthdays failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun todayNotificationText(ctx: Context): String? {
        if (!hasContacts(ctx)) return null
        val lines = upcomingList(ctx, 2)
        if (lines.isEmpty()) return null
        return lines.joinToString("\n") { "• ${line(it)}" }
    }
}

class BirthdayReminderReceiver : BroadcastReceiver() {

    companion object {
        private const val ACTION_CHECK = "com.nova.live.action.BIRTHDAY_REMINDER"
        private const val REQUEST_CODE = 4402
        private const val CHANNEL_ID = "nova_birthdays"
        private const val NOTIFY_ID = 44021

        private fun pendingIntent(ctx: Context): PendingIntent {
            val intent = Intent(ctx, BirthdayReminderReceiver::class.java).setAction(ACTION_CHECK)
            return PendingIntent.getBroadcast(
                ctx,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun schedule(ctx: Context) {
            if (!Prefs.birthdayReminderEnabled(ctx)) return
            val alarm = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val hour = Prefs.birthdayReminderHour(ctx)
            val minute = Prefs.birthdayReminderMinute(ctx)
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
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
                val text = BirthdayTool.todayNotificationText(appCtx)
                if (!text.isNullOrBlank()) notify(appCtx, text)
            } catch (_: Throwable) {
            } finally {
                try {
                    BirthdayReminderReceiver.schedule(appCtx)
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
                NotificationChannel(CHANNEL_ID, "Nova Birthdays & Anniversaries", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Birthday aur anniversary reminders" }
            )
        }
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        val pi = if (launch != null) {
            PendingIntent.getActivity(
                ctx,
                44020,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            null
        }
        val builder = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Birthday / Anniversary Reminder")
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
