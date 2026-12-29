package com.nova.live

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object Proactive {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun fmt(ts: Long): String =
        SimpleDateFormat("EEE dd MMM, HH:mm", Locale.getDefault()).format(Date(ts))

    private fun normalizeTime(raw: String): String? {
        val parts = raw.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    fun nextTriggerMillis(time: String, repeat: String, from: Long): Long {
        if (repeat.startsWith("weekly")) {
            val day = repeat.substringAfter(":", "sun")
            return WeeklyReviewCore.nextWeeklyMillis(time, day, from)
        }
        val parts = time.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 8
        val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val cal = Calendar.getInstance()
        cal.timeInMillis = from
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= from) cal.add(Calendar.DAY_OF_YEAR, 1)
        if (repeat == "weekdays") {
            var guard = 0
            while ((cal.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY ||
                    cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) && guard < 7
            ) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
                guard++
            }
        }
        return cal.timeInMillis
    }

    fun scheduleAlarm(ctx: Context, item: JSONObject) {
        val id = item.optString("id")
        val at = item.optLong("nextAt", 0)
        if (id.isEmpty() || at <= 0) return
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(ctx, AgentAlarmReceiver::class.java)
            .setAction(AgentAlarmReceiver.ACTION_SCHEDULE)
            .putExtra(AgentAlarmReceiver.EXTRA_ID, id)
        val pi = PendingIntent.getBroadcast(
            ctx,
            ("sched:" + id).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (_: Throwable) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } catch (_: Throwable) {
            }
        }
    }

    fun cancelScheduleAlarm(ctx: Context, id: String) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(ctx, AgentAlarmReceiver::class.java)
            .setAction(AgentAlarmReceiver.ACTION_SCHEDULE)
            .putExtra(AgentAlarmReceiver.EXTRA_ID, id)
        val pi = PendingIntent.getBroadcast(
            ctx,
            ("sched:" + id).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.cancel(pi)
        } catch (_: Throwable) {
        }
    }

    private fun syncBatteryCheck(ctx: Context) {
        val hasBattery = try {
            AgentStore.triggers(ctx).any {
                it.optBoolean("enabled", true) && it.optString("type") == "battery_low"
            }
        } catch (_: Throwable) {
            false
        }
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(ctx, AgentAlarmReceiver::class.java)
            .setAction(AgentAlarmReceiver.ACTION_CHECK_TRIGGERS)
        val pi = PendingIntent.getBroadcast(
            ctx,
            9201,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (!hasBattery) {
                am.cancel(pi)
                return
            }
            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 60_000L,
                15 * 60_000L,
                pi
            )
        } catch (_: Throwable) {
        }
    }

    private const val LOCATION_REQUEST_CODE = 9302

    private fun hasFineLocation(ctx: Context): Boolean = try {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun hasCoarseLocation(ctx: Context): Boolean = try {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun hasBackgroundLocation(ctx: Context): Boolean = try {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun locationPermissionNote(ctx: Context): String = when {
        !hasFineLocation(ctx) && !hasCoarseLocation(ctx) ->
            "\nNote: Location permission nahi hai. Nova Settings me Location 'Allow all the time' karo, tabhi location trigger chalega."
        !hasBackgroundLocation(ctx) ->
            "\nNote: Location permission 'Allow all the time' karo, warna background me location trigger nahi chalega."
        else -> ""
    }

    private fun locationPointFromArgs(args: JSONObject): GeoCore.Point? {
        val lat = args.optString("lat").trim().ifEmpty { args.optString("latitude").trim() }.toDoubleOrNull()
        val lngRaw = args.optString("lng").trim().ifEmpty { args.optString("lon").trim() }.ifEmpty { args.optString("longitude").trim() }
        val lng = lngRaw.toDoubleOrNull()
        if (lat != null && lng != null && GeoCore.validCoords(lat, lng)) return GeoCore.Point(lat, lng)
        val raw = args.optString("coords").trim().ifEmpty { args.optString("latlng").trim() }
            .ifEmpty { args.optString("location_coords").trim() }
        return GeoCore.parseCoords(raw)
    }

    private fun locationPendingIntent(ctx: Context): PendingIntent? = try {
        val intent = Intent(ctx, AgentAlarmReceiver::class.java)
            .setAction(AgentAlarmReceiver.ACTION_LOCATION_UPDATE)
        PendingIntent.getBroadcast(
            ctx,
            LOCATION_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    } catch (_: Throwable) {
        null
    }

    fun syncLocationTriggers(ctx: Context) {
        try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            val pi = locationPendingIntent(ctx) ?: return
            try {
                lm.removeUpdates(pi)
            } catch (_: Throwable) {
            }
            val active = try {
                AgentStore.triggers(ctx).any {
                    it.optBoolean("enabled", true) && it.optString("type") == "location"
                }
            } catch (_: Throwable) {
                false
            }
            if (!active) return
            if (!hasFineLocation(ctx) && !hasCoarseLocation(ctx)) return
            val fine = hasFineLocation(ctx)
            val enabled = { p: String -> try { lm.isProviderEnabled(p) } catch (_: Throwable) { false } }
            val providers = mutableListOf<String>()
            if (enabled(LocationManager.NETWORK_PROVIDER)) providers.add(LocationManager.NETWORK_PROVIDER)
            if (fine && enabled(LocationManager.GPS_PROVIDER)) providers.add(LocationManager.GPS_PROVIDER)
            if (providers.isEmpty()) {
                try {
                    lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 60_000L, 25f, pi)
                } catch (_: Throwable) {
                }
                return
            }
            for (p in providers) {
                try {
                    lm.requestLocationUpdates(p, 60_000L, 25f, pi)
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun fillTemplate(template: String, vars: Map<String, String>): String {
        var out = template
        for ((k, v) in vars) {
            out = out.replace("{$k}", v.trim().take(600))
        }
        return out
    }

    fun fireGoal(ctx: Context, goal: String, source: String): Boolean {
        val clean = goal.trim()
        if (clean.isEmpty()) return false
        if (AgentRunService.start(ctx, clean, source)) return true
        return try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
            val intent = Intent(ctx, AgentAlarmReceiver::class.java)
                .setAction(AgentAlarmReceiver.ACTION_FIRE_GOAL)
                .putExtra(AgentAlarmReceiver.EXTRA_GOAL, clean)
                .putExtra(AgentAlarmReceiver.EXTRA_SOURCE, source)
            val pi = PendingIntent.getBroadcast(
                ctx,
                ("fire:" + source + ":" + clean.hashCode()).hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val at = System.currentTimeMillis() + 600
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } catch (_: Throwable) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun schedule(context: Context, args: JSONObject): JSONObject {
        val ctx = context.applicationContext
        val action = args.optString("action").trim().lowercase().ifEmpty { "list" }
        val list = AgentStore.schedules(ctx)
        return when (action) {
            "add", "create", "set" -> {
                val time = normalizeTime(args.optString("time"))
                    ?: return fail("time HH:MM (24-hour, e.g. 08:00) chahiye.")
                val goal = args.optString("goal").trim()
                if (goal.isEmpty()) return fail("goal chahiye — agent ko kya karna hai.")
                val repeatRaw = args.optString("repeat").trim().lowercase().ifEmpty { "daily" }
                val repeat = when (repeatRaw) {
                    "once", "one", "single" -> "once"
                    "weekday", "weekdays", "mon-fri" -> "weekdays"
                    else -> "daily"
                }
                if (list.size >= 20) return fail("Max 20 schedules — pehle kuch remove karo.")
                val id = "s" + UUID.randomUUID().toString().take(6)
                val nextAt = nextTriggerMillis(time, repeat, System.currentTimeMillis())
                val item = JSONObject()
                    .put("id", id)
                    .put("time", time)
                    .put("goal", goal.take(2000))
                    .put("repeat", repeat)
                    .put("enabled", true)
                    .put("createdAt", System.currentTimeMillis())
                    .put("nextAt", nextAt)
                    .put("lastRun", 0)
                list.add(item)
                AgentStore.saveSchedules(ctx, list)
                scheduleAlarm(ctx, item)
                ok(
                    "Scheduled agent #$id set: $time ($repeat) — \"${goal.take(80)}\".\nNext run: ${fmt(nextAt)}\n" +
                        "Background me chalega aur result notification me milega."
                )
            }
            "list" -> {
                if (list.isEmpty()) {
                    ok("Koi scheduled agent nahi hai. Chat me bolo: 'har subah 8 baje news bhejo'.")
                } else {
                    val sb = StringBuilder("Scheduled agents (${list.size}):\n")
                    for (item in list) {
                        sb.append("- #").append(item.optString("id"))
                            .append(" · ").append(item.optString("time"))
                            .append(" · ").append(item.optString("repeat"))
                            .append(" · ").append(if (item.optBoolean("enabled", true)) "ON" else "OFF")
                            .append('\n')
                            .append("  goal: ").append(item.optString("goal").take(140)).append('\n')
                        val next = item.optLong("nextAt", 0)
                        if (next > 0 && item.optBoolean("enabled", true)) {
                            sb.append("  next: ").append(fmt(next)).append('\n')
                        }
                    }
                    ok(sb.toString().trim())
                }
            }
            "remove", "delete" -> {
                val id = args.optString("id").trim().removePrefix("#")
                val idx = list.indexOfFirst { it.optString("id") == id }
                if (idx < 0) return fail("Schedule #$id nahi mila. Pehle list karo.")
                cancelScheduleAlarm(ctx, id)
                list.removeAt(idx)
                AgentStore.saveSchedules(ctx, list)
                ok("Schedule #$id hata diya.")
            }
            "enable", "disable" -> {
                val id = args.optString("id").trim().removePrefix("#")
                val idx = list.indexOfFirst { it.optString("id") == id }
                if (idx < 0) return fail("Schedule #$id nahi mila.")
                val enable = action == "enable"
                val item = list[idx]
                item.put("enabled", enable)
                if (enable) {
                    val next = nextTriggerMillis(
                        item.optString("time"),
                        item.optString("repeat", "daily"),
                        System.currentTimeMillis()
                    )
                    item.put("nextAt", next)
                    scheduleAlarm(ctx, item)
                } else {
                    cancelScheduleAlarm(ctx, id)
                    item.put("nextAt", 0)
                }
                list[idx] = item
                AgentStore.saveSchedules(ctx, list)
                ok("Schedule #$id ${if (enable) "ON" else "OFF"} ho gaya.")
            }
            else -> fail("Unknown schedule_agent action: $action")
        }
    }

    fun trigger(context: Context, args: JSONObject): JSONObject {
        val ctx = context.applicationContext
        val action = args.optString("action").trim().lowercase().ifEmpty { "list" }
        val list = AgentStore.triggers(ctx)
        return when (action) {
            "add", "create", "set" -> {
                val typeRaw = args.optString("type").trim().lowercase()
                val type = when (typeRaw) {
                    "battery_low", "battery", "battery-low" -> "battery_low"
                    "notification", "notif", "notifications" -> "notification"
                    "location", "loc", "place", "geofence", "gps" -> "location"
                    else -> return fail("type 'battery_low', 'notification' ya 'location' hona chahiye.")
                }
                val goal = args.optString("goal").trim()
                if (goal.isEmpty()) return fail("goal chahiye — trigger hone par agent kya kare.")
                if (list.size >= 30) return fail("Max 30 triggers — pehle kuch remove karo.")
                val id = "t" + UUID.randomUUID().toString().take(6)
                val cooldown = args.optInt("cooldown_min", GeoCore.DEFAULT_COOLDOWN_MIN).coerceIn(1, 1440)
                val item = JSONObject()
                    .put("id", id)
                    .put("type", type)
                    .put("goal", goal.take(2000))
                    .put("cooldownMin", cooldown)
                    .put("enabled", true)
                    .put("lastFired", 0)
                    .put("createdAt", System.currentTimeMillis())
                var locationNote = ""
                if (type == "battery_low") {
                    val threshold = args.optDouble("threshold", 20.0).coerceIn(5.0, 50.0).toInt()
                    item.put("threshold", threshold)
                } else if (type == "notification") {
                    item.put("app", args.optString("app").trim())
                    item.put("keyword", args.optString("keyword").trim())
                } else {
                    val point = locationPointFromArgs(args)
                        ?: return fail("Location trigger ke liye lat aur lng do (jaise lat=28.6139 lng=77.2090) ya coords='28.6139,77.2090'. Radius meters me (default 150, min 25, max 10000).")
                    val radius = GeoCore.normalizeRadius(args.optInt("radius", GeoCore.DEFAULT_RADIUS_M))
                    val event = GeoCore.normalizeEvent(args.optString("event").trim().ifEmpty { args.optString("on").trim() })
                        ?: return fail("event 'enter', 'exit' ya 'both' hona chahiye.")
                    val place = args.optString("place").trim().ifEmpty { args.optString("label").trim() }.take(80)
                    item.put("lat", point.lat)
                    item.put("lng", point.lng)
                    item.put("radius", radius)
                    item.put("event", event)
                    if (place.isNotEmpty()) item.put("place", place)
                    locationNote = locationPermissionNote(ctx)
                }
                list.add(item)
                AgentStore.saveTriggers(ctx, list)
                if (type == "battery_low") syncBatteryCheck(ctx)
                if (type == "location") syncLocationTriggers(ctx)
                val desc = when (type) {
                    "battery_low" -> "battery <= ${item.optInt("threshold", 20)}% (not charging)"
                    "location" -> {
                        val label = item.optString("place")
                        "location " + (if (label.isNotBlank()) "$label " else "") +
                            "(${GeoCore.coordText(item.optDouble("lat"), item.optDouble("lng"))}) ±${GeoCore.radiusLabel(item.optInt("radius", GeoCore.DEFAULT_RADIUS_M))} · on ${item.optString("event", "enter")}"
                    }
                    else -> "notification" +
                        (if (item.optString("app").isNotBlank()) " app=${item.optString("app")}" else "") +
                        (if (item.optString("keyword").isNotBlank()) " keyword=${item.optString("keyword")}" else "")
                }
                ok("Trigger agent #$id set: $desc → \"${goal.take(80)}\".\nCooldown: $cooldown min.$locationNote")
            }
            "list" -> {
                if (list.isEmpty()) {
                    ok("Koi trigger agent nahi hai. Chat me bolo: 'battery 20% par batao', 'is app ka message aaye toh summary do' ya 'ghar pahunchte hi reminder do'.")
                } else {
                    val sb = StringBuilder("Trigger agents (${list.size}):\n")
                    for (item in list) {
                        sb.append("- #").append(item.optString("id"))
                            .append(" · ").append(item.optString("type"))
                            .append(" · ").append(if (item.optBoolean("enabled", true)) "ON" else "OFF")
                        when (item.optString("type")) {
                            "battery_low" -> sb.append(" · <= ").append(item.optInt("threshold", 20)).append('%')
                            "location" -> {
                                val label = item.optString("place")
                                if (label.isNotBlank()) sb.append(" · ").append(label)
                                sb.append(" · ").append(GeoCore.coordText(item.optDouble("lat"), item.optDouble("lng")))
                                    .append(" ±").append(GeoCore.radiusLabel(item.optInt("radius", GeoCore.DEFAULT_RADIUS_M)))
                                    .append(" · on ").append(item.optString("event", "enter"))
                                if (item.has("inside") && !item.isNull("inside")) {
                                    sb.append(" · now ").append(if (item.optBoolean("inside", false)) "inside" else "outside")
                                }
                                if (item.has("lastDistance") && !item.isNull("lastDistance")) {
                                    sb.append(" (").append(GeoCore.distanceText(item.optDouble("lastDistance", 0.0))).append(")")
                                }
                            }
                            else -> {
                                if (item.optString("app").isNotBlank()) sb.append(" · app=").append(item.optString("app"))
                                if (item.optString("keyword").isNotBlank()) sb.append(" · keyword=").append(item.optString("keyword"))
                            }
                        }
                        sb.append('\n').append("  goal: ").append(item.optString("goal").take(140)).append('\n')
                    }
                    ok(sb.toString().trim())
                }
            }
            "remove", "delete" -> {
                val id = args.optString("id").trim().removePrefix("#")
                val idx = list.indexOfFirst { it.optString("id") == id }
                if (idx < 0) return fail("Trigger #$id nahi mila.")
                val removed = list.removeAt(idx)
                AgentStore.saveTriggers(ctx, list)
                if (removed.optString("type") == "battery_low") syncBatteryCheck(ctx)
                if (removed.optString("type") == "location") syncLocationTriggers(ctx)
                ok("Trigger #$id hata diya.")
            }
            "enable", "disable" -> {
                val id = args.optString("id").trim().removePrefix("#")
                val idx = list.indexOfFirst { it.optString("id") == id }
                if (idx < 0) return fail("Trigger #$id nahi mila.")
                val enable = action == "enable"
                val item = list[idx]
                item.put("enabled", enable)
                list[idx] = item
                AgentStore.saveTriggers(ctx, list)
                syncBatteryCheck(ctx)
                syncLocationTriggers(ctx)
                ok("Trigger #$id ${if (enable) "ON" else "OFF"} ho gaya." + if (enable && item.optString("type") == "location") locationPermissionNote(ctx) else "")
            }
            else -> fail("Unknown trigger_agent action: $action")
        }
    }

    fun onNotification(ctx: Context, pkg: String, appLabel: String, title: String, text: String) {
        try {
            val list = AgentStore.triggers(ctx)
            if (list.isEmpty()) return
            val now = System.currentTimeMillis()
            var changed = false
            val fires = mutableListOf<String>()
            for (item in list) {
                if (!item.optBoolean("enabled", true)) continue
                if (item.optString("type") != "notification") continue
                val cooldown = item.optInt("cooldownMin", 30).coerceAtLeast(1) * 60_000L
                if (now - item.optLong("lastFired", 0) < cooldown) continue
                val appFilter = item.optString("app").trim().lowercase()
                val kw = item.optString("keyword").trim().lowercase()
                if (appFilter.isNotEmpty()) {
                    val a = appLabel.lowercase()
                    val p = pkg.lowercase()
                    val matchApp = a.contains(appFilter) || p.contains(appFilter) ||
                        (a.isNotEmpty() && appFilter.contains(a))
                    if (!matchApp) continue
                }
                val hay = (title + " " + text).lowercase()
                if (kw.isNotEmpty()) {
                    val words = kw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    if (words.isNotEmpty() && words.none { hay.contains(it) }) continue
                }
                item.put("lastFired", now)
                changed = true
                val goal = fillTemplate(
                    item.optString("goal"),
                    mapOf("title" to title, "text" to text, "app" to appLabel, "package" to pkg)
                )
                if (goal.isNotBlank()) fires.add(goal)
            }
            if (changed) AgentStore.saveTriggers(ctx, list)
            for (g in fires) fireGoal(ctx, g, "trigger")
        } catch (_: Throwable) {
        }
    }

    fun checkBattery(ctx: Context) {
        try {
            val list = AgentStore.triggers(ctx)
            if (list.isEmpty()) return
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return
            val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (level <= 0) return
            if (bm.isCharging) return
            val now = System.currentTimeMillis()
            var changed = false
            val fires = mutableListOf<String>()
            for (item in list) {
                if (!item.optBoolean("enabled", true)) continue
                if (item.optString("type") != "battery_low") continue
                val threshold = item.optInt("threshold", 20)
                if (level > threshold) continue
                val cooldown = item.optInt("cooldownMin", 30).coerceAtLeast(1) * 60_000L
                if (now - item.optLong("lastFired", 0) < cooldown) continue
                item.put("lastFired", now)
                changed = true
                val goal = fillTemplate(item.optString("goal"), mapOf("battery" to level.toString()))
                if (goal.isNotBlank()) fires.add(goal)
            }
            if (changed) AgentStore.saveTriggers(ctx, list)
            for (g in fires) fireGoal(ctx, g, "trigger")
        } catch (_: Throwable) {
        }
    }

    fun onLocationUpdate(ctx: Context, intent: Intent) {
        try {
            val loc: Location? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(LocationManager.KEY_LOCATION_CHANGED, Location::class.java)
            } else {
                @Suppress("DEPRECATION")
                val legacy: Location? = intent.getParcelableExtra(LocationManager.KEY_LOCATION_CHANGED)
                legacy
            }
            if (loc == null) return
            checkLocation(ctx, loc.latitude, loc.longitude)
        } catch (_: Throwable) {
        }
    }

    fun checkLocation(ctx: Context, lat: Double, lng: Double) {
        try {
            if (!GeoCore.validCoords(lat, lng)) return
            val list = AgentStore.triggers(ctx)
            if (list.isEmpty()) return
            val now = System.currentTimeMillis()
            var changed = false
            val fires = mutableListOf<String>()
            for (item in list) {
                if (!item.optBoolean("enabled", true)) continue
                if (item.optString("type") != "location") continue
                val tLat = item.optDouble("lat", Double.NaN)
                val tLng = item.optDouble("lng", Double.NaN)
                if (!GeoCore.validCoords(tLat, tLng)) continue
                val radius = GeoCore.normalizeRadius(item.optInt("radius", GeoCore.DEFAULT_RADIUS_M))
                val dist = GeoCore.haversineMeters(lat, lng, tLat, tLng)
                val inside = dist <= radius
                val hadPrev = item.has("inside") && !item.isNull("inside")
                val prev: Boolean? = if (hadPrev) item.optBoolean("inside", false) else null
                item.put("inside", inside)
                item.put("lastDistance", dist.toInt())
                item.put("lastChecked", now)
                changed = true
                val event = GeoCore.normalizeEvent(item.optString("event")) ?: "enter"
                if (!GeoCore.shouldFire(event, prev, inside)) continue
                val cooldown = item.optInt("cooldownMin", GeoCore.DEFAULT_COOLDOWN_MIN).coerceAtLeast(1) * 60_000L
                if (now - item.optLong("lastFired", 0) < cooldown) continue
                item.put("lastFired", now)
                val place = item.optString("place").trim().ifEmpty { GeoCore.coordText(tLat, tLng) }
                val goal = fillTemplate(
                    item.optString("goal"),
                    mapOf(
                        "place" to place,
                        "distance" to GeoCore.distanceText(dist),
                        "lat" to String.format(Locale.US, "%.5f", lat),
                        "lng" to String.format(Locale.US, "%.5f", lng),
                        "radius" to GeoCore.radiusLabel(radius),
                        "event" to if (inside) "enter" else "exit"
                    )
                )
                if (goal.isNotBlank()) fires.add(goal)
            }
            if (changed) AgentStore.saveTriggers(ctx, list)
            for (g in fires) fireGoal(ctx, g, "trigger")
        } catch (_: Throwable) {
        }
    }

    fun onBoot(ctx: Context) {
        try {
            val list = AgentStore.schedules(ctx)
            val now = System.currentTimeMillis()
            var changed = false
            for (item in list) {
                if (!item.optBoolean("enabled", true)) continue
                val repeat = item.optString("repeat", "daily")
                if (repeat == "once") {
                    val next = item.optLong("nextAt", 0)
                    if (next > now) {
                        scheduleAlarm(ctx, item)
                    } else {
                        item.put("enabled", false)
                        item.put("nextAt", 0)
                        changed = true
                    }
                } else {
                    val next = nextTriggerMillis(item.optString("time"), repeat, now)
                    item.put("nextAt", next)
                    scheduleAlarm(ctx, item)
                    changed = true
                }
            }
            if (changed) AgentStore.saveSchedules(ctx, list)
            syncBatteryCheck(ctx)
            syncLocationTriggers(ctx)
        } catch (_: Throwable) {
        }
    }
}

object NovaNotify {
    private const val CHANNEL = "nova_agent"

    fun ensureChannel(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL) == null) {
                val ch = NotificationChannel(CHANNEL, "Nova Agent", NotificationManager.IMPORTANCE_DEFAULT)
                ch.description = "Scheduled and background agent updates"
                nm.createNotificationChannel(ch)
            }
        } catch (_: Throwable) {
        }
    }

    fun build(ctx: Context, title: String, text: String, ongoing: Boolean): Notification {
        ensureChannel(ctx)
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        val pi = if (launch != null) {
            PendingIntent.getActivity(
                ctx,
                0,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            null
        }
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(ctx, CHANNEL)
        } else {
            Notification.Builder(ctx)
        }
        builder.setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(!ongoing)
        if (ongoing) builder.setOngoing(true)
        if (pi != null) builder.setContentIntent(pi)
        return builder.build()
    }

    fun notify(ctx: Context, id: Int, title: String, text: String, ongoing: Boolean = false) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(id, build(ctx, title, text, ongoing))
        } catch (_: Throwable) {
        }
    }
}

class AgentAlarmReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SCHEDULE = "com.nova.live.action.AGENT_SCHEDULE"
        const val ACTION_CHECK_TRIGGERS = "com.nova.live.action.CHECK_TRIGGERS"
        const val ACTION_LOCATION_UPDATE = "com.nova.live.action.LOCATION_UPDATE"
        const val ACTION_FIRE_GOAL = "com.nova.live.action.FIRE_GOAL"
        const val EXTRA_ID = "id"
        const val EXTRA_GOAL = "goal"
        const val EXTRA_SOURCE = "source"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val ctx = context.applicationContext
        try {
            when (intent?.action) {
                ACTION_SCHEDULE -> {
                    val id = intent.getStringExtra(EXTRA_ID) ?: return
                    val list = AgentStore.schedules(ctx)
                    val idx = list.indexOfFirst { it.optString("id") == id }
                    if (idx < 0) return
                    val item = list[idx]
                    if (!item.optBoolean("enabled", true)) return
                    val goal = item.optString("goal").trim()
                    val repeat = item.optString("repeat", "daily")
                    val now = System.currentTimeMillis()
                    item.put("lastRun", now)
                    if (repeat == "once") {
                        item.put("enabled", false)
                        item.put("nextAt", 0)
                    } else {
                        val next = Proactive.nextTriggerMillis(item.optString("time"), repeat, now)
                        item.put("nextAt", next)
                        Proactive.scheduleAlarm(ctx, item)
                    }
                    list[idx] = item
                    AgentStore.saveSchedules(ctx, list)
                    if (item.optString("kind") == "briefing") {
                        if (!BriefingService.start(ctx)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    Briefing.deliver(ctx)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == "routine") {
                        val rid = item.optString("id")
                        if (!RoutineService.start(ctx, rid)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    Routine.runRoutine(ctx, rid)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == "night_review") {
                        if (!NightReviewService.start(ctx)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    NightReview.deliver(ctx)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == "weekly_review") {
                        if (!WeeklyReviewService.start(ctx)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    WeeklyReview.deliver(ctx)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == "device_health") {
                        if (!DeviceHealthService.start(ctx)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    DeviceHealth.deliver(ctx)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == "expense_agent") {
                        if (!ExpenseAgentService.start(ctx)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    ExpenseAgent.deliver(ctx)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == "bill_agent") {
                        if (!BillAgentService.start(ctx)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    BillAgent.deliver(ctx)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == "health_agent") {
                        if (!HealthAgentService.start(ctx)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    HealthAgent.deliver(ctx)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == "relationship_agent") {
                        if (!RelationshipAgentService.start(ctx)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    RelationshipAgent.deliver(ctx)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == "notification_triage") {
                        if (!NotificationTriageService.start(ctx)) {
                            val pending = goAsync()
                            Thread {
                                try {
                                    NotificationTriage.deliver(ctx)
                                } catch (_: Throwable) {
                                } finally {
                                    try {
                                        pending.finish()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }.start()
                        }
                    } else if (item.optString("kind") == FocusAutomation.KIND) {
                        FocusAutomation.executeScheduled(ctx, item)
                    } else if (goal.isNotEmpty()) {
                        Proactive.fireGoal(ctx, goal, "schedule")
                    }
                }
                ACTION_CHECK_TRIGGERS -> Proactive.checkBattery(ctx)
                ACTION_LOCATION_UPDATE -> Proactive.onLocationUpdate(ctx, intent)
                ACTION_FIRE_GOAL -> {
                    val goal = intent.getStringExtra(EXTRA_GOAL).orEmpty()
                    val source = intent.getStringExtra(EXTRA_SOURCE).orEmpty().ifEmpty { "trigger" }
                    if (goal.isNotBlank()) AgentRunService.start(ctx, goal, source)
                }
            }
        } catch (_: Throwable) {
        }
    }
}

class AgentRunService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.AGENT_RUN"
        private const val EXTRA_GOAL = "goal"
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_RESUME = "resume"
        private const val NOTIF_ID = 4301
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context, goal: String, source: String, resume: Boolean = false): Boolean {
            return try {
                val intent = Intent(ctx, AgentRunService::class.java)
                    .setAction(ACTION_RUN)
                    .putExtra(EXTRA_GOAL, goal)
                    .putExtra(EXTRA_SOURCE, source)
                    .putExtra(EXTRA_RESUME, resume)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val goal = intent?.getStringExtra(EXTRA_GOAL)?.trim().orEmpty()
        val source = intent?.getStringExtra(EXTRA_SOURCE)?.trim().orEmpty().ifEmpty { "background" }
        val resume = intent?.getBooleanExtra(EXTRA_RESUME, false) ?: false
        if (goal.isEmpty() && !resume) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val appCtx = applicationContext
        try {
            val notif = NovaNotify.build(
                appCtx,
                "Nova kaam kar rahi hai…",
                goal.ifEmpty { "Resuming task" }.take(140),
                true
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Throwable) {
            try {
                startForeground(
                    NOTIF_ID,
                    NovaNotify.build(appCtx, "Nova kaam kar rahi hai…", goal.take(140), true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            val result = try {
                AgentEngine.run(appCtx, AgentEngine.Params(goal = goal, resume = resume, source = source))
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("error", "${t.javaClass.simpleName}: ${t.message ?: "failed"}")
            }
            val ok = result.optBoolean("ok")
            val resultText = result.optString("result").ifBlank { result.optString("error", "No result") }
            try {
                HistoryStore.add(appCtx, "Boss", goal.ifBlank { "Resume agent task" })
                HistoryStore.add(appCtx, "Nova", resultText.take(1800))
            } catch (_: Throwable) {
            }
            try {
                NovaNotify.notify(
                    appCtx,
                    NOTIF_ID,
                    if (ok) "Nova task update" else "Nova agent problem",
                    resultText.take(900),
                    false
                )
            } catch (_: Throwable) {
            }
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}
