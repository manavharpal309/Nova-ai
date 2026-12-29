package com.nova.live

import android.app.ActivityManager
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.StatFs
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object DeviceHealth {

    const val NOTIF_ID = 4310

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun pretty(ts: Long): String =
        SimpleDateFormat("EEE dd MMM, h:mm a", Locale.US).format(Date(ts))

    private fun normalizeTime(raw: String): String? {
        val parts = raw.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    private fun items(ctx: Context): List<JSONObject> =
        AgentStore.schedules(ctx).filter { it.optString("kind") == "device_health" }

    fun configuredTime(ctx: Context): String =
        normalizeTime(Prefs.get(ctx).getString(Prefs.KEY_DEVICE_HEALTH_TIME, "21:00") ?: "21:00")
            ?: "21:00"

    fun weekdaysOnly(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_DEVICE_HEALTH_WEEKDAYS, false)

    fun isEnabled(ctx: Context): Boolean =
        items(ctx).any { it.optBoolean("enabled", true) }

    fun snapshot(ctx: Context): DeviceHealthCore.Snapshot {
        var batteryPct = 0
        try {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            batteryPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
        } catch (_: Throwable) {
        }
        var charging = false
        try {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        } catch (_: Throwable) {
        }
        var storageFree = 0L
        var storageTotal = 0L
        try {
            val stat = StatFs(ctx.filesDir.absolutePath)
            storageFree = stat.availableBytes
            storageTotal = stat.totalBytes
        } catch (_: Throwable) {
        }
        var ramAvail = 0L
        var ramTotal = 0L
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                ramAvail = info.availMem
                ramTotal = info.totalMem
            }
        } catch (_: Throwable) {
        }
        return DeviceHealthCore.Snapshot(
            batteryPct = batteryPct.coerceIn(0, 100),
            charging = charging,
            storageFreeBytes = storageFree,
            storageTotalBytes = storageTotal,
            ramAvailBytes = ramAvail,
            ramTotalBytes = ramTotal
        )
    }

    fun compose(ctx: Context): String = DeviceHealthCore.composeReport(snapshot(ctx))

    fun enable(ctx: Context, time: String, weekdays: Boolean): JSONObject {
        val t = normalizeTime(time) ?: return fail("time HH:MM (24-hour, e.g. 21:00) chahiye.")
        Prefs.get(ctx).edit()
            .putString(Prefs.KEY_DEVICE_HEALTH_TIME, t)
            .putBoolean(Prefs.KEY_DEVICE_HEALTH_WEEKDAYS, weekdays)
            .apply()
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "device_health" }
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "device_health" }
        val repeat = if (weekdays) "weekdays" else "daily"
        val now = System.currentTimeMillis()
        val nextAt = Proactive.nextTriggerMillis(t, repeat, now)
        val item = JSONObject()
            .put("id", "d" + UUID.randomUUID().toString().take(4))
            .put("kind", "device_health")
            .put("time", t)
            .put("repeat", repeat)
            .put("goal", "Device Health")
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok(
            "Device Health ON: ${if (weekdays) "Mon-Fri" else "roz"} $t.\n" +
                "Next check: ${pretty(nextAt)}. Background me chalega aur notification me milega."
        )
    }

    fun disable(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "device_health" }
        if (old.isEmpty()) return ok("Device Health pehle se OFF hai.")
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "device_health" }
        AgentStore.saveSchedules(ctx, list)
        return ok("Device Health OFF ho gaya.")
    }

    fun status(ctx: Context): JSONObject {
        val all = items(ctx)
        val item = all.firstOrNull { it.optBoolean("enabled", true) } ?: all.firstOrNull()
        val t = configuredTime(ctx)
        if (item == null || !item.optBoolean("enabled", true)) {
            return ok(
                "Device Health Agent OFF hai. On karne ke liye bolo: 'device health on karo 9 baje' " +
                    "ya Nova Settings > Advanced > Device Health Agent se set karo. (saved time $t)"
            )
        }
        val nextAt = item.optLong("nextAt", 0)
        return ok(
            "Device Health ON · ${item.optString("repeat", "daily")} ${item.optString("time", t)}" +
                (if (nextAt > 0) "\nNext: ${pretty(nextAt)}" else "")
        )
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "check" }
        return when (action) {
            "status", "show" -> status(ctx)
            "check", "report", "now", "run" -> ok(compose(ctx))
            "on", "enable", "add", "set" -> {
                val time = args.optString("time").trim().ifEmpty { configuredTime(ctx) }
                val repeatArg = args.optString("repeat").trim().lowercase()
                val weekdays = when (repeatArg) {
                    "weekdays", "weekday", "mon-fri" -> true
                    "daily", "everyday", "every day" -> false
                    else -> weekdaysOnly(ctx)
                }
                enable(ctx, time, weekdays)
            }
            "off", "disable", "stop", "remove" -> disable(ctx)
            "test" -> {
                if (DeviceHealthService.start(ctx)) {
                    ok("Device Health check bana raha hoon — notification check karo.")
                } else {
                    fail("Device Health service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown device_health action: $action. Use check, status, on, off or test.")
        }
    }

    fun deliver(ctx: Context): String {
        val text = compose(ctx)
        NovaNotify.notify(ctx, NOTIF_ID, "Device Health", text.take(1800), false)
        try {
            HistoryStore.add(ctx, "Nova", "Device Health:\n" + text.take(1700))
        } catch (_: Throwable) {
        }
        return text
    }
}

class DeviceHealthService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.DEVICE_HEALTH_RUN"
        private const val ONGOING_ID = 4311
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context): Boolean {
            return try {
                val intent = Intent(ctx, DeviceHealthService::class.java)
                    .setAction(ACTION_RUN)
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
        val appCtx = applicationContext
        try {
            val notif: Notification = NovaNotify.build(
                appCtx,
                "Device Health check ho raha hai…",
                "Battery, storage aur RAM ka status dekh raha hoon",
                true
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(ONGOING_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(ONGOING_ID, notif)
            }
        } catch (_: Throwable) {
            try {
                startForeground(
                    ONGOING_ID,
                    NovaNotify.build(appCtx, "Device Health check ho raha hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                DeviceHealth.deliver(appCtx)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        DeviceHealth.NOTIF_ID,
                        "Device Health",
                        "Check me problem aayi: ${t.message ?: t.javaClass.simpleName}",
                        false
                    )
                } catch (_: Throwable) {
                }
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
