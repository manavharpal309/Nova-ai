package com.nova.live

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object MacroTool {
    private const val NOTIF_ID = 4320
    private const val SAVED_NOTIF_ID = 4321
    private const val CHANNEL = "nova_macro"
    private const val MAX_STEPS = 60

    @Volatile
    private var active: JSONObject? = null

    @Volatile
    private var lastScrollAt = 0L

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needsAccessibility(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", "Accessibility service is off. Nova Settings > Accessibility me Nova ko ON karo, phir macro record/replay try karo.")
            .put("needs_accessibility", true)

    private fun pretty(ts: Long): String =
        SimpleDateFormat("d MMM, h:mm a", Locale.US).format(Date(ts))

    private fun loadMacros(ctx: Context): JSONArray {
        val raw = try {
            Prefs.get(ctx).getString(Prefs.KEY_MACROS, "[]") ?: "[]"
        } catch (_: Throwable) {
            "[]"
        }
        return try {
            JSONArray(raw)
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    private fun saveMacros(ctx: Context, arr: JSONArray) {
        Prefs.get(ctx).edit().putString(Prefs.KEY_MACROS, arr.toString()).apply()
    }

    private fun saveActive(ctx: Context, rec: JSONObject?) {
        active = rec
        if (rec == null) {
            Prefs.get(ctx).edit().remove(Prefs.KEY_MACRO_RECORDING).apply()
        } else {
            Prefs.get(ctx).edit().putString(Prefs.KEY_MACRO_RECORDING, rec.toString()).apply()
        }
    }

    private fun currentRecording(ctx: Context): JSONObject? {
        active?.let { return it }
        val raw = try {
            Prefs.get(ctx).getString(Prefs.KEY_MACRO_RECORDING, "") ?: ""
        } catch (_: Throwable) {
            ""
        }
        if (raw.isBlank()) return null
        return try {
            JSONObject(raw).also { active = it }
        } catch (_: Throwable) {
            null
        }
    }

    fun isRecording(ctx: Context): Boolean = currentRecording(ctx) != null

    private fun ensureChannel(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL) == null) {
                val ch = NotificationChannel(CHANNEL, "Nova Macro Recorder", NotificationManager.IMPORTANCE_LOW)
                ch.description = "Macro recording controls"
                nm.createNotificationChannel(ch)
            }
        } catch (_: Throwable) {
        }
    }

    private fun showRecordingNotification(ctx: Context, rec: JSONObject) {
        try {
            ensureChannel(ctx)
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val stop = Intent(ctx, MacroActionReceiver::class.java).setAction(MacroActionReceiver.ACTION_STOP)
            val cancel = Intent(ctx, MacroActionReceiver::class.java).setAction(MacroActionReceiver.ACTION_CANCEL)
            val stopPi = PendingIntent.getBroadcast(
                ctx, 4320, stop, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cancelPi = PendingIntent.getBroadcast(
                ctx, 4321, cancel, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            val contentPi = launch?.let {
                PendingIntent.getActivity(
                    ctx, 4322, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            @Suppress("DEPRECATION")
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(ctx, CHANNEL) else Notification.Builder(ctx)
            builder.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Macro recording: ${rec.optString("name", "Macro")}")
                .setContentText("Actions perform karo, phir Stop & Save dabao")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(null, "Stop & Save", stopPi).build())
                .addAction(Notification.Action.Builder(null, "Cancel", cancelPi).build())
            if (contentPi != null) builder.setContentIntent(contentPi)
            nm.notify(NOTIF_ID, builder.build())
        } catch (_: Throwable) {
        }
    }

    private fun hideRecordingNotification(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIF_ID)
        } catch (_: Throwable) {
        }
    }

    private fun start(ctx: Context, name: String): JSONObject {
        if (!NovaAccessibilityService.isEnabled(ctx)) return needsAccessibility()
        val rec = JSONObject()
            .put("name", name.ifBlank { "Macro" }.take(60))
            .put("startedAt", System.currentTimeMillis())
            .put("steps", JSONArray())
        saveActive(ctx, rec)
        showRecordingNotification(ctx, rec)
        return ok("Macro recording shuru: \"${rec.optString("name")}\". Ab doosri app me jaake taps/swipes karo, phir Nova me aakar 'macro stop karo' bolo ya notification se Stop & Save dabao.")
    }

    private fun stopAndSave(ctx: Context): JSONObject {
        val rec = currentRecording(ctx) ?: return fail("Koi macro recording active nahi hai.")
        val steps = rec.optJSONArray("steps") ?: JSONArray()
        if (steps.length() == 0) {
            saveActive(ctx, null)
            hideRecordingNotification(ctx)
            return fail("Recording me koi tap/swipe record nahi hua. Dobara record karo.")
        }
        val macros = loadMacros(ctx)
        if (macros.length() >= 30) {
            saveActive(ctx, null)
            hideRecordingNotification(ctx)
            return fail("Max 30 macros — pehle koi macro remove karo.")
        }
        val id = "m" + UUID.randomUUID().toString().take(6)
        val macro = JSONObject()
            .put("id", id)
            .put("name", rec.optString("name", "Macro").ifBlank { "Macro" }.take(60))
            .put("createdAt", System.currentTimeMillis())
            .put("steps", steps)
        macros.put(macro)
        saveMacros(ctx, macros)
        saveActive(ctx, null)
        hideRecordingNotification(ctx)
        return JSONObject()
            .put("ok", true)
            .put("result", "Macro #$id \"${macro.optString("name")}\" save ho gaya (${steps.length()} steps). Chalane ke liye bolo: 'macro #$id chalao'.")
            .put("id", id)
            .put("steps", steps.length())
    }

    private fun cancel(ctx: Context): JSONObject {
        saveActive(ctx, null)
        hideRecordingNotification(ctx)
        return ok("Macro recording cancel ho gayi.")
    }

    private fun onEvent(ctx: Context, event: AccessibilityEvent) {
        val rec = currentRecording(ctx) ?: return
        if (event.packageName?.toString() == ctx.packageName) return
        val steps = rec.optJSONArray("steps") ?: return
        if (steps.length() >= MAX_STEPS) return
        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            val source = try {
                event.source
            } catch (_: Throwable) {
                null
            } ?: return
            try {
                val bounds = Rect()
                source.getBoundsInScreen(bounds)
                if (bounds.width() <= 0 || bounds.height() <= 0) return
                val metrics = ctx.resources.displayMetrics
                val w = metrics.widthPixels.coerceAtLeast(1).toFloat()
                val h = metrics.heightPixels.coerceAtLeast(1).toFloat()
                val text = (source.text?.toString().orEmpty().ifBlank { source.contentDescription?.toString().orEmpty() })
                    .replace(Regex("\\s+"), " ").trim().take(80)
                val step = JSONObject()
                    .put("type", "tap")
                    .put("text", text)
                    .put("x", ((bounds.centerX()) / w).toDouble())
                    .put("y", ((bounds.centerY()) / h).toDouble())
                steps.put(step)
                rec.put("steps", steps)
                saveActive(ctx, rec)
            } catch (_: Throwable) {
            } finally {
                try {
                    source.recycle()
                } catch (_: Throwable) {
                }
            }
        } else if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val now = System.currentTimeMillis()
            if (now - lastScrollAt < 650L) return
            lastScrollAt = now
            var dx = 0f
            var dy = 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    dx = event.scrollDeltaX.toFloat()
                    dy = event.scrollDeltaY.toFloat()
                } catch (_: Throwable) {
                }
            }
            val direction = when {
                dy > 0f -> "up"
                dy < 0f -> "down"
                dx > 0f -> "left"
                dx < 0f -> "right"
                else -> ""
            }
            if (direction.isEmpty()) return
            val step = JSONObject()
                .put("type", "swipe")
                .put("direction", direction)
                .put("duration_ms", 320)
            steps.put(step)
            rec.put("steps", steps)
            saveActive(ctx, rec)
        }
    }

    fun onAccessibilityEvent(ctx: Context, event: AccessibilityEvent?) {
        if (event == null) return
        try {
            onEvent(ctx, event)
        } catch (_: Throwable) {
        }
    }

    private fun stepLabel(step: JSONObject): String {
        return when (step.optString("type")) {
            "swipe" -> "swipe ${step.optString("direction")}"
            "tap" -> {
                val text = step.optString("text")
                if (text.isNotEmpty()) "tap \"${text.take(28)}\"" else
                    "tap (${(step.optDouble("x", 0.5) * 100).toInt()}%, ${(step.optDouble("y", 0.5) * 100).toInt()}%)"
            }
            else -> step.optString("type", "step")
        }
    }

    private fun listText(macros: JSONArray): String {
        if (macros.length() == 0) return "Koi macro saved nahi hai. 'macro record karo <naam>' bolo."
        val sb = StringBuilder("Macros (${macros.length()}):\n")
        for (i in 0 until macros.length()) {
            val m = macros.optJSONObject(i) ?: continue
            val n = m.optJSONArray("steps")?.length() ?: 0
            sb.append("- #").append(m.optString("id")).append(" \"").append(m.optString("name")).append("\"")
                .append(" · ").append(n).append(" steps · ").append(pretty(m.optLong("createdAt", 0L))).append('\n')
        }
        sb.append("\nChalane ke liye: 'macro #id chalao'. Remove: 'macro #id delete karo'.")
        return sb.toString().trim()
    }

    private fun findMacro(macros: JSONArray, idRaw: String, nameRaw: String): JSONObject? {
        val id = idRaw.trim().removePrefix("#")
        if (id.isNotEmpty()) {
            for (i in 0 until macros.length()) {
                val m = macros.optJSONObject(i) ?: continue
                if (m.optString("id") == id) return m
            }
            return null
        }
        val name = nameRaw.trim()
        if (name.isNotEmpty()) {
            for (i in 0 until macros.length()) {
                val m = macros.optJSONObject(i) ?: continue
                if (m.optString("name").equals(name, ignoreCase = true) ||
                    m.optString("name").contains(name, ignoreCase = true)
                ) return m
            }
            return null
        }
        return if (macros.length() == 1) macros.optJSONObject(0) else null
    }

    private fun sleepQuiet(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun replay(ctx: Context, macro: JSONObject): JSONObject {
        if (!NovaAccessibilityService.isEnabled(ctx)) return needsAccessibility()
        val svc = NovaAccessibilityService.instance ?: return needsAccessibility()
        val steps = macro.optJSONArray("steps") ?: JSONArray()
        if (steps.length() == 0) return fail("Macro me koi steps nahi hain.")
        val size = svc.screenSize()
        val w = size.first.toFloat()
        val h = size.second.toFloat()
        var done = 0
        val errors = mutableListOf<String>()
        for (i in 0 until steps.length()) {
            val step = steps.optJSONObject(i) ?: continue
            val type = step.optString("type")
            if (type == "tap") {
                val x = (step.optDouble("x", 0.5) * w).toFloat()
                val y = (step.optDouble("y", 0.5) * h).toFloat()
                var okTap = false
                try {
                    okTap = svc.tapAt(x, y)
                } catch (_: Throwable) {
                }
                if (!okTap) {
                    val text = step.optString("text")
                    if (text.isNotBlank()) {
                        try {
                            okTap = svc.tapByText(text)
                        } catch (_: Throwable) {
                        }
                    }
                }
                if (okTap) done++ else errors.add("step ${i + 1} tap failed")
                sleepQuiet(520L)
            } else if (type == "swipe") {
                val cx = w / 2f
                val cy = h / 2f
                val direction = step.optString("direction")
                val coords = when (direction) {
                    "up" -> floatArrayOf(cx, h * 0.75f, cx, h * 0.30f)
                    "down" -> floatArrayOf(cx, h * 0.30f, cx, h * 0.75f)
                    "left" -> floatArrayOf(w * 0.80f, cy, w * 0.20f, cy)
                    "right" -> floatArrayOf(w * 0.20f, cy, w * 0.80f, cy)
                    else -> null
                }
                if (coords == null) {
                    errors.add("step ${i + 1} bad swipe")
                } else {
                    val duration = step.optLong("duration_ms", 320L).coerceIn(80L, 2000L)
                    val okSwipe = try {
                        svc.swipe(coords[0], coords[1], coords[2], coords[3], duration)
                    } catch (_: Throwable) {
                        false
                    }
                    if (okSwipe) done++ else errors.add("step ${i + 1} swipe failed")
                    sleepQuiet(duration + 350L)
                }
            }
        }
        val summary = "Macro \"${macro.optString("name")}\" chalaya: $done/${steps.length()} steps ok" +
            if (errors.isEmpty()) "." else " · " + errors.take(3).joinToString("; ")
        return ok(summary)
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }
        return try {
            val macros = loadMacros(ctx)
            when (action) {
                "start", "record", "begin" -> {
                    if (currentRecording(ctx) != null) return fail("Recording already active hai. Pehle 'macro stop karo' ya 'macro cancel karo' bolo.")
                    val name = args.optString("name").trim().ifEmpty { "Macro ${macros.length() + 1}" }
                    start(ctx, name)
                }
                "stop", "save", "finish" -> stopAndSave(ctx)
                "cancel", "discard" -> cancel(ctx)
                "status" -> {
                    val rec = currentRecording(ctx)
                    if (rec != null) {
                        val n = rec.optJSONArray("steps")?.length() ?: 0
                        ok("Macro recording CHALU: \"${rec.optString("name")}\" · $n steps record hue. Stop & Save ke liye 'macro stop karo' bolo.")
                    } else {
                        ok("Macro recording band hai. Saved macros: ${macros.length()}. 'macro record karo <naam>' se naya banao.")
                    }
                }
                "list", "all" -> ok(listText(macros))
                "run", "play", "replay" -> {
                    val macro = findMacro(macros, args.optString("id"), args.optString("name"))
                        ?: return fail("Macro nahi mila. Pehle list karo ya id do (e.g. #m123456).")
                    if (currentRecording(ctx) != null) return fail("Pehle active recording stop ya cancel karo.")
                    replay(ctx, macro)
                }
                "remove", "delete" -> {
                    val macro = findMacro(macros, args.optString("id"), args.optString("name"))
                        ?: return fail("Macro nahi mila. Pehle list karo.")
                    val out = JSONArray()
                    for (i in 0 until macros.length()) {
                        val m = macros.optJSONObject(i) ?: continue
                        if (m.optString("id") != macro.optString("id")) out.put(m)
                    }
                    saveMacros(ctx, out)
                    ok("Macro #${macro.optString("id")} delete ho gaya.")
                }
                "rename" -> {
                    val macro = findMacro(macros, args.optString("id"), args.optString("name"))
                        ?: return fail("Macro nahi mila. Pehle list karo.")
                    val newName = args.optString("new_name").trim().ifEmpty { args.optString("to").trim() }
                    if (newName.isBlank()) return fail("new_name chahiye.")
                    for (i in 0 until macros.length()) {
                        val m = macros.optJSONObject(i) ?: continue
                        if (m.optString("id") == macro.optString("id")) m.put("name", newName.take(60))
                    }
                    saveMacros(ctx, macros)
                    ok("Macro #${macro.optString("id")} ka naam \"${newName.take(60)}\" ho gaya.")
                }
                "show", "steps" -> {
                    val macro = findMacro(macros, args.optString("id"), args.optString("name"))
                        ?: return fail("Macro nahi mila ya naam ambiguous hai. id do.")
                    val steps = macro.optJSONArray("steps") ?: JSONArray()
                    val lines = (0 until steps.length()).mapNotNull { i ->
                        steps.optJSONObject(i)?.let { "${i + 1}. ${stepLabel(it)}" }
                    }
                    ok("Macro #${macro.optString("id")} \"${macro.optString("name")}\" (${steps.length()} steps):\n" + lines.joinToString("\n"))
                }
                else -> fail("Unknown macro_recorder action: $action. Use start/record, stop/save, cancel, status, list, run/play, show, rename or remove.")
            }
        } catch (t: Throwable) {
            fail("Macro error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun stopFromNotification(ctx: Context): String {
        val res = stopAndSave(ctx)
        return res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Macro saved" }
    }
}

class MacroActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_STOP = "com.nova.live.action.MACRO_STOP"
        const val ACTION_CANCEL = "com.nova.live.action.MACRO_CANCEL"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val ctx = context.applicationContext
        when (intent?.action) {
            ACTION_STOP -> {
                val msg = MacroTool.stopFromNotification(ctx)
                NovaNotify.notify(ctx, 4321, "Nova Macro", msg, false)
            }
            ACTION_CANCEL -> {
                MacroTool.command(ctx, JSONObject().put("action", "cancel"))
            }
        }
    }
}
