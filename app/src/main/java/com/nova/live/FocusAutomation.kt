package com.nova.live

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

object FocusAutomation {
    const val KIND = "focus_automation"
    private const val NOTIF_ID = 4325

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needsDndAccess(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", "Do Not Disturb access is off. Ask the user to allow Nova in Do Not Disturb access in the settings screen that just opened, then try again.")
            .put("needs_dnd_access", true)

    private fun dndAllowed(ctx: Context): Boolean = try {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.isNotificationPolicyAccessGranted == true
    } catch (_: Throwable) {
        false
    }

    private fun dndIsOn(ctx: Context): Boolean = try {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
        filter != NotificationManager.INTERRUPTION_FILTER_ALL
    } catch (_: Throwable) {
        false
    }

    private fun dndLabel(filter: Int): String = when (filter) {
        NotificationManager.INTERRUPTION_FILTER_ALL -> "Off (all interruptions allowed)"
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "On (priority only)"
        NotificationManager.INTERRUPTION_FILTER_NONE -> "On (total silence)"
        NotificationManager.INTERRUPTION_FILTER_ALARMS -> "On (alarms only)"
        else -> "Unknown ($filter)"
    }

    private fun dndStatus(ctx: Context): String = try {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
        val access = if (nm?.isNotificationPolicyAccessGranted == true) "granted" else "not granted"
        "${dndLabel(filter)} · access $access"
    } catch (_: Throwable) {
        "unavailable"
    }

    private fun ringerLabel(mode: Int): String = when (mode) {
        AudioManager.RINGER_MODE_SILENT -> "silent"
        AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
        AudioManager.RINGER_MODE_NORMAL -> "normal"
        else -> "unknown"
    }

    private fun currentRinger(ctx: Context): String = try {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ringerLabel(am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL)
    } catch (_: Throwable) {
        "unknown"
    }

    private fun setRinger(ctx: Context, raw: String): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Ringer service unavailable"
        val mode = when (raw.trim().lowercase(Locale.ROOT)) {
            "silent", "mute", "muted" -> AudioManager.RINGER_MODE_SILENT
            "vibrate", "vibration" -> AudioManager.RINGER_MODE_VIBRATE
            "normal", "ring", "sound" -> AudioManager.RINGER_MODE_NORMAL
            else -> return "Unknown ringer mode: $raw (use silent, vibrate or normal)"
        }
        return try {
            am.ringerMode = mode
            "Ringer: ${ringerLabel(mode)}"
        } catch (t: Throwable) {
            "Ringer change failed (DND access zaroori ho sakta hai): ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun currentBrightnessPercent(ctx: Context): Int? = try {
        val raw = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        if (raw < 0) null else (raw.coerceIn(0, 255) * 100 / 255)
    } catch (_: Throwable) {
        null
    }

    private fun setBrightness(ctx: Context, percent: Int): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(ctx)) {
            return "Brightness change failed: Modify system settings permission off hai"
        }
        return try {
            val value = (percent.coerceIn(0, 100) * 255 / 100)
            Settings.System.putInt(
                ctx.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val done = Settings.System.putInt(
                ctx.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                value
            )
            if (done) "Brightness: ${percent.coerceIn(0, 100)}%" else "Brightness save nahi hui"
        } catch (t: Throwable) {
            "Brightness change failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun applyDnd(ctx: Context, on: Boolean, total: Boolean): JSONObject {
        if (!dndAllowed(ctx)) return needsDndAccess()
        return try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return fail("Notification service unavailable")
            val filter = when {
                !on -> NotificationManager.INTERRUPTION_FILTER_ALL
                total -> NotificationManager.INTERRUPTION_FILTER_NONE
                else -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
            }
            nm.setInterruptionFilter(filter)
            ok("Do Not Disturb: ${dndLabel(filter)}")
        } catch (t: Throwable) {
            fail("Do Not Disturb change failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun addScheduleItem(ctx: Context, args: JSONObject, requireTime: Boolean): JSONObject {
        val list = AgentStore.schedules(ctx)
        if (list.size >= 20) return fail("Max 20 schedules — pehle kuch remove karo.")
        val now = System.currentTimeMillis()
        val repeatRaw = args.optString("repeat").trim().lowercase(Locale.ROOT).ifEmpty { "daily" }
        val repeat = when (repeatRaw) {
            "once", "one", "single" -> "once"
            "weekday", "weekdays", "mon-fri" -> "weekdays"
            else -> "daily"
        }
        val timeRaw = args.optString("time").trim()
        val time = normalizeTime(timeRaw)
        val focusAction = normalizeFocusAction(
            args.optString("focus_action")
                .ifEmpty { args.optString("task") }
                .ifEmpty { args.optString("mode") }
                .ifEmpty { "on" }
        )
        if (focusAction == null) return fail("focus_action on, off ya toggle hona chahiye")
        if (time == null) {
            if (requireTime) return fail("time HH:MM (24-hour, e.g. 23:00) chahiye")
        }
        val finalTime = time ?: "00:00"
        val ringer = args.optString("ringer").trim().lowercase(Locale.ROOT)
        val brightness = if (args.has("brightness")) args.optInt("brightness", -1) else -1
        val total = args.optBoolean("total", false)
        val name = args.optString("name").trim().ifEmpty {
            "Focus ${if (focusAction == "off") "off" else "on"}"
        }
        val id = "f" + UUID.randomUUID().toString().take(6)
        val nextAt = if (time != null) Proactive.nextTriggerMillis(time, repeat, now) else 0L
        val item = JSONObject()
            .put("id", id)
            .put("kind", KIND)
            .put("name", name.take(80))
            .put("time", finalTime)
            .put("repeat", repeat)
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
            .put("focus_action", focusAction)
            .put("ringer", ringer)
            .put("brightness", brightness)
            .put("total", total)
            .put("goal", "Focus automation: $name")
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok(
            "Focus automation #$id set: $finalTime ($repeat) · ${name} · action=$focusAction" +
                (if (ringer.isNotEmpty()) " · ringer=$ringer" else "") +
                (if (brightness >= 0) " · brightness=$brightness%" else "") +
                "\nNext run: " + SimpleDateFormat("EEE dd MMM, HH:mm", Locale.getDefault()).format(Date(nextAt))
        )
    }

    private fun normalizeTime(raw: String): String? {
        val parts = raw.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    private fun normalizeFocusAction(raw: String): String? = when (raw.trim().lowercase(Locale.ROOT)) {
        "on", "focus", "start", "dnd_on", "enable" -> "on"
        "off", "end", "stop", "dnd_off", "disable" -> "off"
        "toggle", "flip" -> "toggle"
        "" -> "on"
        else -> null
    }

    private fun addAutoOffTimer(ctx: Context, minutes: Int): JSONObject {
        val list = AgentStore.schedules(ctx)
        if (list.size >= 20) return fail("Focus ON hai par auto-off timer set nahi hua (max 20 schedules).")
        val target = System.currentTimeMillis() + minutes.coerceIn(1, 1440) * 60_000L
        val fmt = SimpleDateFormat("HH:mm", Locale.US).format(Date(target))
        val id = "f" + UUID.randomUUID().toString().take(6)
        val item = JSONObject()
            .put("id", id)
            .put("kind", KIND)
            .put("name", "Focus auto-off")
            .put("time", fmt)
            .put("repeat", "once")
            .put("enabled", true)
            .put("createdAt", System.currentTimeMillis())
            .put("nextAt", target)
            .put("lastRun", 0)
            .put("focus_action", "off")
            .put("ringer", "")
            .put("brightness", -1)
            .put("total", false)
            .put("goal", "Focus auto-off")
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok("Auto-off timer #$id set: $fmt")
    }

    private fun applyAction(ctx: Context, focusAction: String, source: JSONObject): JSONObject {
        val action = normalizeFocusAction(focusAction) ?: return fail("Unknown focus action: $focusAction")
        val wantOn = when (action) {
            "toggle" -> !dndIsOn(ctx)
            else -> action == "on"
        }
        if (wantOn) {
            val useDnd = source.optBoolean("dnd", true)
            val parts = mutableListOf<String>()
            if (useDnd) {
                val dnd = applyDnd(ctx, true, source.optBoolean("total", false))
                if (!dnd.optBoolean("ok")) return dnd
                parts.add(dnd.optString("result"))
            }
            val ringer = source.optString("ringer").trim()
            if (ringer.isNotEmpty()) parts.add(setRinger(ctx, ringer))
            if (source.has("brightness") && source.optInt("brightness", -1) >= 0) {
                parts.add(setBrightness(ctx, source.optInt("brightness", 0)))
            }
            val minutes = source.optInt("minutes", 0)
            if (minutes > 0) {
                val timer = addAutoOffTimer(ctx, minutes)
                parts.add(if (timer.optBoolean("ok")) timer.optString("result") else timer.optString("error"))
            }
            return ok(parts.joinToString("\n"))
        } else {
            val useDnd = source.optBoolean("dnd", true)
            val parts = mutableListOf<String>()
            if (useDnd) {
                val dnd = applyDnd(ctx, false, false)
                if (!dnd.optBoolean("ok")) return dnd
                parts.add(dnd.optString("result"))
            }
            val ringer = source.optString("ringer").trim()
            if (ringer.isNotEmpty()) parts.add(setRinger(ctx, ringer))
            if (source.has("brightness") && source.optInt("brightness", -1) >= 0) {
                parts.add(setBrightness(ctx, source.optInt("brightness", 0)))
            }
            return ok(parts.joinToString("\n"))
        }
    }

    fun executeScheduled(ctx: Context, item: JSONObject) {
        val appCtx = ctx.applicationContext
        val action = item.optString("focus_action", "on").ifEmpty { "on" }
        val result = try {
            applyAction(appCtx, action, item)
        } catch (t: Throwable) {
            fail("Focus automation failed: ${t.message ?: t.javaClass.simpleName}")
        }
        val msg = if (result.optBoolean("ok")) result.optString("result") else result.optString("error")
        try {
            NovaNotify.notify(
                appCtx,
                NOTIF_ID,
                "Focus automation · ${item.optString("name", "Focus")}",
                msg.take(400),
                false
            )
        } catch (_: Throwable) {
        }
    }

    private fun batteryText(ctx: Context): String {
        return try {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent == null) return "Battery info unavailable"
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val pct = if (level >= 0) level * 100 / scale else -1
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            val health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
            val sb = StringBuilder("Battery: ")
            sb.append(if (pct >= 0) "$pct%" else "unknown")
            sb.append(if (charging) " · charging" else if (plugged) " · plugged" else " · discharging")
            if (temp != Int.MIN_VALUE) sb.append(" · ${String.format(Locale.US, "%.1f", temp / 10f)}°C")
            sb.append(" · health=${batteryHealth(health)}")
            sb.toString()
        } catch (t: Throwable) {
            "Battery info failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun batteryHealth(raw: Int): String = when (raw) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "good"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheat"
        BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over voltage"
        BatteryManager.BATTERY_HEALTH_COLD -> "cold"
        else -> "unknown"
    }

    private fun networkText(ctx: Context): String {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "Connectivity service unavailable"
            val network = cm.activeNetwork
            if (network == null) return "Network: offline (no active network)"
            val caps = cm.getNetworkCapabilities(network)
            if (caps == null) return "Network: offline (no capabilities)"
            val transports = mutableListOf<String>()
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports.add("Wi-Fi")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.add("Cellular")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.add("Ethernet")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports.add("VPN")
            if (transports.isEmpty()) transports.add("Other")
            val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            "Network: ${transports.joinToString(" + ")} · internet=${if (internet) "yes" else "no"} · validated=${if (validated) "yes" else "no"} · ${if (metered) "metered" else "unmetered"}"
        } catch (t: Throwable) {
            "Network info failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun formatSchedule(item: JSONObject): String {
        val sb = StringBuilder()
        sb.append("- #").append(item.optString("id"))
            .append(" · ").append(item.optString("name"))
            .append(" · ").append(item.optString("time"))
            .append(" · ").append(item.optString("repeat", "daily"))
            .append(" · ").append(if (item.optBoolean("enabled", true)) "ON" else "OFF")
            .append(" · action=").append(item.optString("focus_action", "on"))
        val ringer = item.optString("ringer")
        if (ringer.isNotBlank()) sb.append(" · ringer=").append(ringer)
        val brightness = item.optInt("brightness", -1)
        if (brightness >= 0) sb.append(" · brightness=$brightness%")
        if (item.optBoolean("total", false)) sb.append(" · total_silence=true")
        val next = item.optLong("nextAt", 0)
        if (next > 0 && item.optBoolean("enabled", true)) {
            sb.append("\n  next: ").append(
                SimpleDateFormat("EEE dd MMM, HH:mm", Locale.getDefault()).format(Date(next))
            )
        }
        return sb.toString()
    }

    private fun openSettings(ctx: Context, targetRaw: String): JSONObject {
        val target = targetRaw.trim().lowercase(Locale.ROOT)
        val action = when (target) {
            "dnd", "zen", "sound" -> Settings.ACTION_SOUND_SETTINGS
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "data", "mobile" -> Settings.ACTION_DATA_USAGE_SETTINGS
            "internet", "network" -> Settings.ACTION_WIRELESS_SETTINGS
            "dnd_access", "policy" -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ok("Opened ${if (target.isBlank()) "Settings" else target} settings")
        } catch (t: Throwable) {
            fail("Settings open nahi hui: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun status(ctx: Context): JSONObject {
        val brightness = currentBrightnessPercent(ctx)?.let { "$it%" } ?: "unknown"
        val count = AgentStore.schedules(ctx).count { it.optString("kind") == KIND }
        return ok(
            "Focus status:\n" +
                "Do Not Disturb: ${dndStatus(ctx)}\n" +
                "Ringer: ${currentRinger(ctx)}\n" +
                "Brightness: $brightness\n" +
                "Focus schedules: $count\n" +
                batteryText(ctx) + "\n" +
                networkText(ctx)
        )
    }

    private fun listSchedules(ctx: Context, all: Boolean = false): JSONObject {
        val items = AgentStore.schedules(ctx)
            .filter { all || it.optString("kind") == KIND }
        if (items.isEmpty()) return ok("Koi focus automation schedule nahi hai. action=schedule time=23:00 focus_action=on bolo.")
        val sb = StringBuilder(if (all) "All schedules (${items.size}):\n" else "Focus automation schedules (${items.size}):\n")
        for (item in items) sb.append(formatSchedule(item)).append('\n')
        return ok(sb.toString().trim())
    }

    private fun removeSchedule(ctx: Context, idRaw: String): JSONObject {
        val id = idRaw.trim().removePrefix("#")
        if (id.isEmpty()) return fail("id chahiye")
        val list = AgentStore.schedules(ctx)
        val idx = list.indexOfFirst { it.optString("id") == id }
        if (idx < 0) return fail("Schedule #$id nahi mila")
        val item = list[idx]
        if (item.optString("kind") != KIND) return fail("Schedule #$id focus automation nahi hai (kind=${item.optString("kind", "agent")})")
        Proactive.cancelScheduleAlarm(ctx, id)
        list.removeAt(idx)
        AgentStore.saveSchedules(ctx, list)
        return ok("Focus schedule #$id hata diya")
    }

    private fun setEnabled(ctx: Context, idRaw: String, enable: Boolean): JSONObject {
        val id = idRaw.trim().removePrefix("#")
        if (id.isEmpty()) return fail("id chahiye")
        val list = AgentStore.schedules(ctx)
        val idx = list.indexOfFirst { it.optString("id") == id }
        if (idx < 0) return fail("Schedule #$id nahi mila")
        val item = list[idx]
        if (item.optString("kind") != KIND) return fail("Schedule #$id focus automation nahi hai")
        item.put("enabled", enable)
        if (enable) {
            val next = Proactive.nextTriggerMillis(
                item.optString("time"),
                item.optString("repeat", "daily"),
                System.currentTimeMillis()
            )
            item.put("nextAt", next)
            Proactive.scheduleAlarm(ctx, item)
        } else {
            Proactive.cancelScheduleAlarm(ctx, id)
            item.put("nextAt", 0)
        }
        list[idx] = item
        AgentStore.saveSchedules(ctx, list)
        return ok("Focus schedule #$id ${if (enable) "ON" else "OFF"} ho gaya")
    }

    private fun clearSchedules(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val focus = list.filter { it.optString("kind") == KIND }
        if (focus.isEmpty()) return ok("Koi focus schedule nahi tha")
        for (item in focus) Proactive.cancelScheduleAlarm(ctx, item.optString("id"))
        list.removeAll { it.optString("kind") == KIND }
        AgentStore.saveSchedules(ctx, list)
        return ok("${focus.size} focus schedule hata diye")
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val appCtx = ctx.applicationContext
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }
        return try {
            when (action) {
                "status", "state" -> status(appCtx)
                "on", "focus", "start", "dnd_on" -> applyAction(appCtx, "on", args)
                "off", "end", "stop", "dnd_off" -> applyAction(appCtx, "off", args)
                "toggle" -> applyAction(appCtx, "toggle", args)
                "schedule", "add", "create" -> addScheduleItem(appCtx, args, true)
                "list", "schedules" -> listSchedules(appCtx, args.optBoolean("all", false))
                "all_schedules" -> listSchedules(appCtx, true)
                "remove", "delete" -> removeSchedule(appCtx, args.optString("id"))
                "enable" -> setEnabled(appCtx, args.optString("id"), true)
                "disable" -> setEnabled(appCtx, args.optString("id"), false)
                "clear" -> clearSchedules(appCtx)
                "run" -> {
                    val id = args.optString("id").trim().removePrefix("#")
                    if (id.isNotEmpty()) {
                        val item = AgentStore.schedules(appCtx).firstOrNull { it.optString("id") == id }
                            ?: return fail("Schedule #$id nahi mila")
                        val res = applyAction(appCtx, item.optString("focus_action", "on"), item)
                        if (res.optBoolean("ok")) ok("Focus schedule #$id chal gaya:\n${res.optString("result")}") else res
                    } else {
                        applyAction(appCtx, args.optString("focus_action").ifEmpty { "on" }, args)
                    }
                }
                "battery" -> ok(batteryText(appCtx))
                "network" -> ok(networkText(appCtx))
                "settings", "open" -> openSettings(appCtx, args.optString("target"))
                else -> fail("Unknown focus_automation action: $action. Use status, on, off, toggle, schedule, list, remove, enable, disable, clear, run, battery, network or settings.")
            }
        } catch (t: Throwable) {
            fail("Focus automation error: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
