package com.nova.live

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object CalendarTool {

    private const val CALENDAR_OFF =
        "Calendar permission is off. Ask the user to allow Calendar permission on the prompt that just opened, then try again."

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needCalendarPermission(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", CALENDAR_OFF)
            .put("needs_calendar_permission", true)

    private fun hasPermission(context: Context, permission: String): Boolean = try {
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun run(context: Context, args: JSONObject): JSONObject = try {
        val action = args.optString("action").trim().lowercase().ifEmpty { "upcoming" }
        when (action) {
            "upcoming", "agenda", "list" -> upcoming(context, args, todayOnly = false)
            "today" -> upcoming(context, args, todayOnly = true)
            "add", "create", "insert" -> addEvent(context, args)
            else -> fail("Unknown action: $action. Use upcoming, today or add.")
        }
    } catch (t: Throwable) {
        fail("Calendar failed: ${t.message ?: t.javaClass.simpleName}")
    }

    private fun upcoming(context: Context, args: JSONObject, todayOnly: Boolean): JSONObject {
        if (!hasPermission(context, Manifest.permission.READ_CALENDAR)) {
            return needCalendarPermission()
        }
        val now = System.currentTimeMillis()
        val days = args.optInt("days", 7).let { if (it <= 0) 7 else it.coerceIn(1, 30) }
        val begin: Long
        val end: Long
        if (todayOnly) {
            val startOfDay = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            begin = startOfDay.timeInMillis
            end = Calendar.getInstance().apply {
                timeInMillis = begin
                add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
        } else {
            begin = now
            end = now + days * 86_400_000L
        }
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(begin.toString())
            .appendPath(end.toString())
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME
        )
        val selection = "${CalendarContract.Instances.BEGIN} <= ? AND ${CalendarContract.Instances.END} >= ?"
        val selectionArgs = arrayOf(end.toString(), now.toString())
        val limit = args.optInt("limit", 20).let { if (it <= 0) 20 else it.coerceIn(1, 50) }
        val events = mutableListOf<String>()
        val cursor = try {
            context.contentResolver.query(
                uri,
                projection,
                selection,
                selectionArgs,
                CalendarContract.Instances.BEGIN + " ASC"
            )
        } catch (t: Throwable) {
            return fail("Could not read calendar: ${t.message ?: t.javaClass.simpleName}")
        }
        cursor?.use { c ->
            val iTitle = c.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
            val iBegin = c.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
            val iEnd = c.getColumnIndexOrThrow(CalendarContract.Instances.END)
            val iAllDay = c.getColumnIndexOrThrow(CalendarContract.Instances.ALL_DAY)
            val iLoc = c.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)
            val iCal = c.getColumnIndexOrThrow(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
            val dayFmt = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
            val dateTimeFmt = SimpleDateFormat("EEE, d MMM, h:mm a", Locale.getDefault())
            val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
            while (c.moveToNext() && events.size < limit) {
                val title = c.getString(iTitle)?.trim().orEmpty().ifEmpty { "(Untitled event)" }
                val b = c.getLong(iBegin)
                val e = c.getLong(iEnd)
                val allDay = c.getInt(iAllDay) != 0
                val loc = c.getString(iLoc)?.trim().orEmpty()
                val calName = c.getString(iCal)?.trim().orEmpty()
                val whenText = if (allDay) {
                    dayFmt.format(Date(b)) + " (all day)"
                } else {
                    dateTimeFmt.format(Date(b)) + " – " + timeFmt.format(Date(e))
                }
                val sb = StringBuilder()
                sb.append("• ").append(whenText).append(" — ").append(title)
                if (loc.isNotEmpty()) sb.append(" @ ").append(loc)
                if (calName.isNotEmpty()) sb.append(" [").append(calName).append("]")
                events.add(sb.toString())
            }
        } ?: return fail("Calendar is not available")
        if (events.isEmpty()) {
            return ok(
                if (todayOnly) "No events scheduled for today."
                else "No upcoming events in the next $days day(s)."
            )
        }
        val header = if (todayOnly) "Today's events:" else "Upcoming events (next $days day(s)):"
        return ok(header + "\n" + events.joinToString("\n"))
    }

    private fun addEvent(context: Context, args: JSONObject): JSONObject {
        val title = args.optString("title").trim()
        if (title.isEmpty()) return fail("title is required")
        val dateRaw = args.optString("date").trim().ifEmpty { "today" }
        val dateCal = parseDate(dateRaw)
            ?: return fail("Invalid date: $dateRaw. Use YYYY-MM-DD, today or tomorrow.")
        val startTime = args.optString("start_time").trim()
        val endTime = args.optString("end_time").trim()
        val durationMin = args.optInt("duration_minutes", 60).let {
            if (it <= 0) 60 else it.coerceIn(5, 1440)
        }
        val location = args.optString("location").trim()
        val notes = args.optString("notes").trim()
        val allDay = startTime.isEmpty()
        val tz = TimeZone.getDefault()
        val startMillis: Long
        val endMillis: Long
        if (allDay) {
            val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
            utc.clear()
            utc.set(
                dateCal.get(Calendar.YEAR),
                dateCal.get(Calendar.MONTH),
                dateCal.get(Calendar.DAY_OF_MONTH)
            )
            startMillis = utc.timeInMillis
            utc.add(Calendar.DAY_OF_MONTH, 1)
            endMillis = utc.timeInMillis
        } else {
            val hm = parseTime(startTime)
                ?: return fail("Invalid start_time: $startTime. Use HH:mm in 24-hour format, e.g. 18:30.")
            dateCal.set(Calendar.HOUR_OF_DAY, hm.first)
            dateCal.set(Calendar.MINUTE, hm.second)
            dateCal.set(Calendar.SECOND, 0)
            dateCal.set(Calendar.MILLISECOND, 0)
            startMillis = dateCal.timeInMillis
            if (endTime.isNotEmpty()) {
                val em = parseTime(endTime)
                    ?: return fail("Invalid end_time: $endTime. Use HH:mm in 24-hour format.")
                val endCal = Calendar.getInstance().apply { timeInMillis = startMillis }
                endCal.set(Calendar.HOUR_OF_DAY, em.first)
                endCal.set(Calendar.MINUTE, em.second)
                endCal.set(Calendar.SECOND, 0)
                endCal.set(Calendar.MILLISECOND, 0)
                if (endCal.timeInMillis <= startMillis) endCal.add(Calendar.DAY_OF_MONTH, 1)
                endMillis = endCal.timeInMillis
            } else {
                endMillis = startMillis + durationMin * 60_000L
            }
        }

        if (!hasPermission(context, Manifest.permission.WRITE_CALENDAR)) {
            return needCalendarPermission()
        }
        val requestedCalendar = args.optLong("calendar_id", -1L)
        val calId = if (requestedCalendar > 0) requestedCalendar else findWritableCalendar(context)
        if (calId <= 0) {
            return insertIntent(
                context, title, startMillis, endMillis, allDay, location, notes
            )
        }
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calId)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
            put(CalendarContract.Events.EVENT_TIMEZONE, if (allDay) "UTC" else tz.id)
            put(CalendarContract.Events.HAS_ALARM, 0)
            if (location.isNotEmpty()) put(CalendarContract.Events.EVENT_LOCATION, location)
            if (notes.isNotEmpty()) put(CalendarContract.Events.DESCRIPTION, notes)
        }
        return try {
            val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: return fail("Could not add event to calendar")
            val id = ContentUris.parseId(uri)
            ok(
                "Event added: $title — ${formatWhen(startMillis, endMillis, allDay)}" +
                    if (location.isNotEmpty()) " @ $location" else ""
            )
        } catch (t: Throwable) {
            fail("Add event failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun findWritableCalendar(context: Context): Long {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL
        )
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND " +
            "${CalendarContract.Calendars.VISIBLE} = 1"
        val args = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                selection,
                args,
                "${CalendarContract.Calendars.IS_PRIMARY} DESC"
            )?.use { c ->
                if (c.moveToFirst()) return c.getLong(0)
            }
        } catch (_: Throwable) {
        }
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                selection,
                args,
                null
            )?.use { c ->
                if (c.moveToFirst()) return c.getLong(0)
            }
        } catch (_: Throwable) {
        }
        return -1L
    }

    private fun insertIntent(
        context: Context,
        title: String,
        startMillis: Long,
        endMillis: Long,
        allDay: Boolean,
        location: String,
        notes: String
    ): JSONObject {
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
            .putExtra(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (location.isNotEmpty()) intent.putExtra(CalendarContract.Events.EVENT_LOCATION, location)
        if (notes.isNotEmpty()) intent.putExtra(CalendarContract.Events.DESCRIPTION, notes)
        return try {
            context.startActivity(intent)
            ok(
                "Opened calendar app with event prefilled: $title — " +
                    formatWhen(startMillis, endMillis, allDay) +
                    ". Ask the user to press Save."
            )
        } catch (t: Throwable) {
            fail("No calendar app found: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun parseDate(raw: String): Calendar? {
        val t = raw.trim().lowercase()
        val base = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        when (t) {
            "today", "aaj" -> return base
            "tomorrow", "kal" -> {
                base.add(Calendar.DAY_OF_YEAR, 1)
                return base
            }
            "day after tomorrow", "parso" -> {
                base.add(Calendar.DAY_OF_YEAR, 2)
                return base
            }
        }
        val formats = listOf(
            "yyyy-MM-dd", "dd-MM-yyyy", "yyyy/MM/dd", "dd/MM/yyyy",
            "d MMM yyyy", "d MMMM yyyy", "d MMM", "d MMMM"
        )
        for (p in formats) {
            try {
                val fmt = SimpleDateFormat(p, Locale.US)
                fmt.isLenient = false
                val d = fmt.parse(raw.trim()) ?: continue
                val cal = Calendar.getInstance()
                cal.time = d
                if (!p.contains('y')) cal.set(Calendar.YEAR, base.get(Calendar.YEAR))
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                return cal
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun parseTime(raw: String): Pair<Int, Int>? {
        val t = raw.trim().lowercase().replace(" ", "")
        val m = Regex("^(\\d{1,2})(?::(\\d{2}))?(am|pm)?$").matchEntire(t) ?: return null
        var h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
        val ap = m.groupValues[3]
        if (min !in 0..59) return null
        if (ap == "pm") {
            if (h !in 1..12) return null
            if (h != 12) h += 12
        } else if (ap == "am") {
            if (h !in 1..12) return null
            if (h == 12) h = 0
        } else if (h !in 0..23) {
            return null
        }
        return h to min
    }

    private fun formatWhen(startMillis: Long, endMillis: Long, allDay: Boolean): String {
        val dayFmt = SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault())
        if (allDay) return dayFmt.format(Date(startMillis)) + " (all day)"
        val startFmt = SimpleDateFormat("EEE, d MMM yyyy, h:mm a", Locale.getDefault())
        val endFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
        return startFmt.format(Date(startMillis)) + " – " + endFmt.format(Date(endMillis))
    }
}
