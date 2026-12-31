package com.nova.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.net.Uri
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object UltronPilot {
    const val CHANNEL = "nova_ultron_pilot"
    const val NOTIF_ID = 4540

    @Volatile
    var active: Boolean = false
        private set

    @Volatile
    var lastActivity: Long = 0L
        private set

    @Volatile
    var steps: Int = 0
        private set

    @Volatile
    var goal: String = ""
        private set

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun isActive(): Boolean = active

    fun isTimedOut(now: Long = System.currentTimeMillis()): Boolean =
        active && now - lastActivity > UltronCore.QUIET_TIMEOUT_MS

    fun touch() {
        lastActivity = System.currentTimeMillis()
    }

    private fun start(ctx: Context, goalText: String): JSONObject {
        if (!NovaAccessibilityService.isEnabled(ctx)) {
            return JSONObject()
                .put("ok", false)
                .put("error", "Accessibility service off hai. Nova Settings > Accessibility me Nova ON karo, phir pilot start karo.")
                .put("needs_accessibility", true)
        }
        active = true
        lastActivity = System.currentTimeMillis()
        steps = 0
        goal = goalText.take(200)
        UltronPilotStopService.start(ctx)
        return ok(
            "Ultron Pilot ON (mode: ${UltronPilotPolicy.modeLabel(Prefs.ultronPilotMode(ctx))}). " +
                "Actions: tap, type, swipe, long_press, drag, key, scroll_find, launch, deep_link, " +
                "vision_tap, vision_read, wait, clipboard_get/set, read, global, run, audit, mode, allow. " +
                "STOP button red bar/notification me hai; 5 min quiet, screen off, ya 'Ultron stop' bolne par band ho jayega. " +
                "Banking/payment/password apps me Pilot blocked hai."
        )
    }

    fun stop(ctx: Context, reason: String = "manual"): JSONObject {
        val wasActive = active
        active = false
        goal = ""
        try {
            UltronPilotStopService.stop(ctx)
        } catch (_: Throwable) {
        }
        val label = when (reason) {
            "timeout" -> "5 min quiet — auto STOP"
            "blocked" -> "banking/payment/password app — STOP"
            "allowlist" -> "allowlist ke bahar app — STOP"
            "screen_off" -> "screen off — STOP"
            "stop_button" -> "STOP button"
            "panic", "voice_panic" -> "panic STOP (Ultron stop)"
            else -> "manual STOP"
        }
        return ok(if (wasActive) "Ultron Pilot band ($label)." else "Ultron Pilot pehle se band tha.")
    }

    fun status(ctx: Context): JSONObject {
        val acc = if (NovaAccessibilityService.isEnabled(ctx)) "ON" else "OFF"
        val state = if (active) "ON" else "OFF"
        val quietLeft = if (active) {
            ((UltronCore.QUIET_TIMEOUT_MS - (System.currentTimeMillis() - lastActivity)).coerceAtLeast(0L) / 1000L)
        } else 0L
        val bar = if (UltronPilotStopService.running) "STOP bar ON" else "STOP bar OFF"
        val mode = Prefs.ultronPilotMode(ctx)
        val allow = UltronPilotPolicy.parseAllowlist(Prefs.ultronPilotAllowlist(ctx))
        val pkg = NovaAccessibilityService.instance?.currentPackage().orEmpty()
        val allowText = if (allow.isEmpty()) "allowlist: all (non-blocked)" else "allowlist: ${allow.joinToString(",")}"
        val pkgText = if (pkg.isNotBlank()) " · app: $pkg" else ""
        return ok(
            "Ultron Pilot: $state · mode: ${UltronPilotPolicy.modeLabel(mode)} · accessibility: $acc · steps: $steps · $bar · quiet auto-stop in ${quietLeft}s · $allowText$pkgText" +
                if (goal.isNotBlank()) " · goal: $goal" else ""
        )
    }

    private fun sessionGate(ctx: Context, enforceAllowlist: Boolean): JSONObject? {
        if (!active) {
            return fail("Ultron Pilot ON nahi hai. Pehle 'pilot' action=start bolo (ya bolo 'Nova Ultron ko bulao' ke baad pilot start karo).")
        }
        if (isTimedOut()) {
            stop(ctx, "timeout")
            return fail("Pilot 5 min se quiet tha — auto STOP ho gaya. Naya pilot start karo.")
        }
        if (!NovaAccessibilityService.isEnabled(ctx) || NovaAccessibilityService.instance == null) {
            stop(ctx, "manual")
            return fail("Accessibility service off ho gaya — Pilot band kar diya.")
        }
        val pkg = NovaAccessibilityService.instance?.currentPackage()
        if (UltronCore.isBlockedPackage(pkg)) {
            stop(ctx, "blocked")
            return fail("Banking/payment/password app detect hua ($pkg) — Pilot yahan allowed nahi, STOP kar diya.")
        }
        if (enforceAllowlist && !UltronPilotPolicy.packageAllowed(pkg, Prefs.ultronPilotAllowlist(ctx))) {
            stop(ctx, "allowlist")
            return fail("App \"$pkg\" allowlist me nahi hai — Pilot STOP kar diya. pilot action=allow packages=\"$pkg\" se add karo ya allowlist clear karo.")
        }
        return null
    }

    private fun needsSession(ctx: Context): JSONObject? = sessionGate(ctx, true)

    private fun countStep(ctx: Context): JSONObject? {
        steps++
        touch()
        if (steps > UltronCore.MAX_SILENT_STEPS) {
            stop(ctx, "manual")
            return fail("Pilot step limit (${UltronCore.MAX_SILENT_STEPS}) cross ho gaya — STOP kar diya. Naya pilot start karo.")
        }
        return null
    }

    private fun askConfirmation(summary: String): Boolean {
        val latch = CountDownLatch(1)
        val answer = AtomicBoolean(false)
        try {
            ConfirmBus.ask("pilot", summary) { allow ->
                if (answer.compareAndSet(false, allow)) latch.countDown()
            }
        } catch (_: Throwable) {
            return false
        }
        return try {
            if (latch.await(60, TimeUnit.SECONDS)) answer.get() else false
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun confirmByPolicy(
        ctx: Context,
        action: String,
        args: JSONObject,
        label: String? = null
    ): JSONObject? {
        val mode = Prefs.ultronPilotMode(ctx)
        val risky = !label.isNullOrBlank() && UltronCore.isRiskyLabel(label)
        if (!UltronPilotPolicy.needsConfirm(mode, action, risky)) return null
        val detail = if (!label.isNullOrBlank()) label else UltronPilotPolicy.stepSummary(action, args)
        val summary = if (risky) {
            "Risky screen action: \"$detail\" (send/pay/delete/install/order type) — allow?"
        } else {
            "Ultron Pilot (Ask mode) — ${UltronPilotPolicy.stepSummary(action, args)} — allow?"
        }
        if (askConfirmation(summary)) return null
        return JSONObject()
            .put("ok", false)
            .put("needs_confirmation", true)
            .put("error", "User confirmation nahi mila — action skip kiya: ${detail.take(80)}")
    }

    private fun screenHash(svc: NovaAccessibilityService): String = try {
        svc.screenText().hashCode().toString()
    } catch (_: Throwable) {
        ""
    }

    private fun verifyNote(before: String?, verify: Boolean): String {
        if (!verify || before == null) return ""
        try {
            Thread.sleep(650)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val svc = NovaAccessibilityService.instance ?: return ""
        val after = screenHash(svc)
        return if (after == before) " · screen text unchanged" else " · screen updated"
    }

    private fun withNote(base: JSONObject, before: String?, verify: Boolean): JSONObject {
        val note = verifyNote(before, verify)
        if (note.isNotEmpty()) base.put("result", base.optString("result") + note)
        return base
    }

    private fun locateBlocking(ctx: Context, description: String): JSONObject {
        val latch = CountDownLatch(1)
        val ref = java.util.concurrent.atomic.AtomicReference<JSONObject>()
        ScreenVision.locate(ctx, description) { res ->
            ref.set(res)
            latch.countDown()
        }
        return try {
            if (latch.await(50, TimeUnit.SECONDS)) {
                ref.get() ?: fail("Vision locate ka jawab nahi mila.")
            } else fail("Vision locate timeout (50s).")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            fail("Vision locate cancel ho gaya.")
        }
    }

    private fun visionReadBlocking(ctx: Context, question: String): JSONObject {
        val latch = CountDownLatch(1)
        val ref = java.util.concurrent.atomic.AtomicReference<JSONObject>()
        ScreenVision.analyze(ctx, question) { res ->
            ref.set(res)
            latch.countDown()
        }
        return try {
            if (latch.await(70, TimeUnit.SECONDS)) {
                ref.get() ?: fail("Vision read ka jawab nahi mila.")
            } else fail("Vision read timeout (70s).")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            fail("Vision read cancel ho gaya.")
        }
    }

    private fun stepsOf(args: JSONObject): List<JSONObject> {
        val arr = args.optJSONArray("steps") ?: try {
            val raw = args.optString("steps").trim()
            if (raw.startsWith("[")) JSONArray(raw) else null
        } catch (_: Throwable) {
            null
        } ?: return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    private val RUN_ACTIONS = setOf(
        "tap", "click", "type", "type_text", "input", "swipe", "scroll",
        "long_press", "drag", "key", "launch", "deep_link", "clipboard_get",
        "clipboard_set", "wait", "read", "screen_text", "scroll_find",
        "vision_tap", "vision_read", "global", "back", "home", "recents", "notifications"
    )

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val appCtx = ctx.applicationContext ?: ctx
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }
        val result = try {
            commandInner(appCtx, args, action)
        } catch (t: Throwable) {
            fail("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
        }
        try {
            if (action !in setOf("audit", "plan", "mode_get")) {
                val detail = if (action == "run") {
                    val n = stepsOf(args).size
                    "run plan ($n steps)"
                } else {
                    UltronPilotPolicy.stepSummary(action, args)
                }
                UltronPilotAudit.add(
                    appCtx,
                    action,
                    detail,
                    result.optBoolean("ok", false),
                    if (result.optBoolean("ok", false)) "" else result.optString("error").take(80)
                )
            }
        } catch (_: Throwable) {
        }
        return result
    }

    private fun commandInner(appCtx: Context, args: JSONObject, action: String): JSONObject {
        val mode = Prefs.ultronPilotMode(appCtx)
        if (!UltronPilotPolicy.actionAllowed(mode, action)) {
            return fail("Observe mode me sirf read/status/wait/audit/vision_read allowed hai. Mode badalne ke liye pilot action=mode value=auto|ask bolo.")
        }
        return when (action) {
            "start", "on", "begin" -> {
                if (args.optString("mode").isNotBlank()) {
                    Prefs.setUltronPilotMode(appCtx, args.optString("mode"))
                }
                start(appCtx, args.optString("goal"))
            }
            "stop", "off", "cancel" -> stop(appCtx, args.optString("reason").ifBlank { "manual" })
            "status", "state", "mode_get" -> status(appCtx)
            "mode" -> {
                val asked = args.optString("value").ifBlank { args.optString("mode") }
                if (asked.isNotBlank()) {
                    val m = Prefs.setUltronPilotMode(appCtx, asked)
                    ok("Pilot mode set: ${UltronPilotPolicy.modeLabel(m)}")
                } else {
                    ok("Pilot mode: ${UltronPilotPolicy.modeLabel(mode)} · available: auto, ask, observe")
                }
            }
            "allow" -> {
                val raw = args.optString("packages")
                    .ifBlank { args.optString("allowlist") }
                    .ifBlank { args.optString("value") }
                if (args.optBoolean("clear", false)) {
                    Prefs.setUltronPilotAllowlist(appCtx, "")
                    ok("Allowlist clear — sabhi non-blocked apps allowed.")
                } else if (raw.isNotBlank()) {
                    val list = Prefs.setUltronPilotAllowlist(appCtx, raw)
                    ok("Allowlist set: ${if (list.isEmpty()) "empty (all allowed)" else list.joinToString(",")}")
                } else {
                    val list = UltronPilotPolicy.parseAllowlist(Prefs.ultronPilotAllowlist(appCtx))
                    ok(if (list.isEmpty()) "Allowlist empty — sabhi non-blocked apps allowed." else "Allowlist: ${list.joinToString(",")}")
                }
            }
            "audit" -> ok(UltronPilotAudit.format(appCtx, args.optInt("limit", 15)))
            "clear_audit" -> UltronPilotAudit.clear(appCtx)
            "plan" -> {
                val steps = stepsOf(args)
                if (steps.isEmpty()) return fail("plan ke liye steps (JSON array) do.")
                if (steps.size > 20) return fail("Ek plan me max 20 steps allowed hain.")
                val sb = StringBuilder("Plan preview (${steps.size} steps):\n")
                for ((i, step) in steps.withIndex()) {
                    val sa = step.optString("action").trim().lowercase(Locale.ROOT)
                    if (sa !in RUN_ACTIONS) {
                        return fail("Step ${i + 1}: action '$sa' plan me allowed nahi hai.")
                    }
                    sb.append(i + 1).append(". ").append(UltronPilotPolicy.stepSummary(sa, step)).append('\n')
                }
                ok(sb.toString().trim())
            }
            "run" -> {
                needsSession(appCtx)?.let { return it }
                val steps = stepsOf(args)
                if (steps.isEmpty()) return fail("run ke liye steps (JSON array) do.")
                if (steps.size > 20) return fail("Ek plan me max 20 steps allowed hain.")
                for ((i, step) in steps.withIndex()) {
                    val sa = step.optString("action").trim().lowercase(Locale.ROOT)
                    if (sa !in RUN_ACTIONS) {
                        return fail("Step ${i + 1}: action '$sa' plan me allowed nahi hai.")
                    }
                }
                val cont = args.optBoolean("continue_on_error", false)
                val results = JSONArray()
                var failedAt = -1
                for ((idx, step) in steps.withIndex()) {
                    val sa = step.optString("action").trim().lowercase(Locale.ROOT)
                    val clean = JSONObject(step.toString()).put("action", sa)
                    val r = command(appCtx, clean)
                    val okStep = r.optBoolean("ok", false)
                    results.put(
                        JSONObject()
                            .put("step", idx + 1)
                            .put("action", sa)
                            .put("ok", okStep)
                            .put("result", r.optString("result").ifBlank { r.optString("error") }.take(300))
                    )
                    if (!okStep) {
                        failedAt = idx + 1
                        if (!cont) break
                    }
                }
                val summary = if (failedAt < 0) {
                    "Plan complete (${results.length()} steps)."
                } else {
                    "Plan step $failedAt par fail hua (${results.length()}/${steps.size} steps)."
                }
                val out = JSONObject().put("ok", failedAt < 0).put("result", summary).put("steps", results)
                if (failedAt >= 0) out.put("error", "Plan step $failedAt fail hua — details steps me dekho.")
                out
            }
            "read", "screen_text", "read_screen" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                touch()
                val text = svc.screenText()
                ok(text.ifBlank { "Screen par koi readable text nahi mila." })
            }
            "tap", "click" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val text = args.optString("text").trim()
                val verify = args.optBoolean("verify", false)
                val before = if (verify) screenHash(svc) else null
                var label = text
                var done: Boolean
                if (text.isNotEmpty()) {
                    confirmByPolicy(appCtx, action, args, label)?.let { return it }
                    countStep(appCtx)?.let { return it }
                    done = svc.tapByText(text)
                } else {
                    val x = args.optDouble("x", Double.NaN)
                    val y = args.optDouble("y", Double.NaN)
                    if (x.isNaN() || y.isNaN()) {
                        return fail("pilot tap ke liye text ya x+y coordinates do.")
                    }
                    label = svc.labelAt(x.toFloat(), y.toFloat())
                    confirmByPolicy(appCtx, action, args, label)?.let { return it }
                    countStep(appCtx)?.let { return it }
                    done = svc.tapAt(x.toFloat(), y.toFloat())
                }
                if (done) withNote(ok("Tap ho gaya" + if (label.isNotBlank()) ": \"${label.take(60)}\"" else "."), before, verify)
                else fail("Tap fail hua — element screen par nahi mila ya gesture fail.")
            }
            "long_press" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val text = args.optString("text").trim()
                val dur = args.optLong("duration_ms", 650L).coerceIn(400L, 2000L)
                val verify = args.optBoolean("verify", false)
                val before = if (verify) screenHash(svc) else null
                var label = text
                var done: Boolean
                if (text.isNotEmpty()) {
                    confirmByPolicy(appCtx, action, args, label)?.let { return it }
                    countStep(appCtx)?.let { return it }
                    done = svc.longPressByText(text, dur)
                } else {
                    val x = args.optDouble("x", Double.NaN)
                    val y = args.optDouble("y", Double.NaN)
                    if (x.isNaN() || y.isNaN()) return fail("pilot long_press ke liye text ya x+y do.")
                    label = svc.labelAt(x.toFloat(), y.toFloat())
                    confirmByPolicy(appCtx, action, args, label)?.let { return it }
                    countStep(appCtx)?.let { return it }
                    done = svc.longPressAt(x.toFloat(), y.toFloat(), dur)
                }
                if (done) withNote(ok("Long press ho gaya" + if (label.isNotBlank()) ": \"${label.take(60)}\"" else "."), before, verify)
                else fail("Long press fail hua — element nahi mila ya gesture fail.")
            }
            "drag" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val x1 = args.optDouble("x1", Double.NaN)
                val y1 = args.optDouble("y1", Double.NaN)
                val x2 = args.optDouble("x2", Double.NaN)
                val y2 = args.optDouble("y2", Double.NaN)
                if (x1.isNaN() || y1.isNaN() || x2.isNaN() || y2.isNaN()) {
                    return fail("pilot drag ke liye x1,y1,x2,y2 coordinates do.")
                }
                confirmByPolicy(appCtx, action, args, null)?.let { return it }
                countStep(appCtx)?.let { return it }
                val verify = args.optBoolean("verify", false)
                val before = if (verify) screenHash(svc) else null
                val dur = args.optLong("duration_ms", 600L).coerceIn(200L, 3000L)
                if (svc.swipe(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), dur)) withNote(ok("Drag ho gaya."), before, verify)
                else fail("Drag fail hua.")
            }
            "key" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val key = args.optString("name").ifBlank { "enter" }.trim().lowercase(Locale.ROOT)
                if (key !in setOf("enter", "done", "go", "search", "send", "next", "delete", "backspace", "clear")) {
                    return fail("key name enter/done/go/search/send/next/delete/backspace/clear me se ho.")
                }
                val label = if (key == "send") "send" else null
                confirmByPolicy(appCtx, action, args, label)?.let { return it }
                countStep(appCtx)?.let { return it }
                if (svc.pressKey(key)) ok("Key '$key' press ho gaya.") else fail("Key '$key' press fail hua.")
            }
            "type", "type_text", "input" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val text = args.optString("text")
                if (text.isEmpty()) return fail("pilot type ke liye text do.")
                if (svc.hasSensitiveField()) {
                    return fail("Password/PIN/OTP/card jaise sensitive field detect hue — Ultron Pilot yahan type nahi karega. User se khud type karne ko bolo.")
                }
                confirmByPolicy(appCtx, action, args, null)?.let { return it }
                countStep(appCtx)?.let { return it }
                val verify = args.optBoolean("verify", false)
                val before = if (verify) screenHash(svc) else null
                if (svc.typeText(text)) withNote(ok("Type ho gaya (${text.length} chars)."), before, verify)
                else fail("Type fail hua — koi editable field focus me nahi mila.")
            }
            "swipe", "scroll" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val direction = args.optString("direction").trim().lowercase(Locale.ROOT)
                val size = svc.screenSize()
                val w = size.first.toFloat()
                val h = size.second.toFloat()
                val cx = w / 2f
                val cy = h / 2f
                val coords = when (direction) {
                    "up" -> floatArrayOf(cx, h * 0.75f, cx, h * 0.30f)
                    "down" -> floatArrayOf(cx, h * 0.30f, cx, h * 0.75f)
                    "left" -> floatArrayOf(w * 0.80f, cy, w * 0.20f, cy)
                    "right" -> floatArrayOf(w * 0.20f, cy, w * 0.80f, cy)
                    else -> {
                        val x1 = args.optDouble("x1", Double.NaN)
                        val y1 = args.optDouble("y1", Double.NaN)
                        val x2 = args.optDouble("x2", Double.NaN)
                        val y2 = args.optDouble("y2", Double.NaN)
                        if (x1.isNaN() || y1.isNaN() || x2.isNaN() || y2.isNaN()) {
                            return fail("pilot swipe ke liye direction (up/down/left/right) ya x1,y1,x2,y2 do.")
                        }
                        floatArrayOf(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat())
                    }
                }
                confirmByPolicy(appCtx, action, args, null)?.let { return it }
                countStep(appCtx)?.let { return it }
                val verify = args.optBoolean("verify", false)
                val before = if (verify) screenHash(svc) else null
                val dur = args.optLong("duration_ms", 320L).coerceIn(80L, 2000L)
                if (svc.swipe(coords[0], coords[1], coords[2], coords[3], dur)) withNote(ok("Swipe ho gaya."), before, verify)
                else fail("Swipe fail hua.")
            }
            "scroll_find" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val text = args.optString("text").trim()
                if (text.isEmpty()) return fail("scroll_find ke liye text do.")
                val direction = args.optString("direction").trim().lowercase(Locale.ROOT).ifEmpty { "up" }
                if (direction != "up" && direction != "down") return fail("scroll_find direction up ya down ho.")
                val maxScrolls = args.optInt("max_scrolls", 5).coerceIn(1, 8)
                val doTap = args.optBoolean("tap", false)
                confirmByPolicy(appCtx, action, args, if (doTap) text else null)?.let { return it }
                countStep(appCtx)?.let { return it }
                val size = svc.screenSize()
                val w = size.first.toFloat()
                val h = size.second.toFloat()
                val cx = w / 2f
                for (i in 0..maxScrolls) {
                    val screen = svc.screenText()
                    if (screen.contains(text, ignoreCase = true)) {
                        touch()
                        if (!doTap) return ok("Text \"$text\" screen par mil gaya (${i} scroll ke baad).")
                        confirmByPolicy(appCtx, "tap", args, text)?.let { return it }
                        return if (svc.tapByText(text)) ok("Text \"$text\" mil gaya aur tap ho gaya (${i} scroll ke baad).")
                        else fail("Text \"$text\" mil gaya par tap fail hua.")
                    }
                    if (i == maxScrolls) break
                    val x1 = cx
                    val y1 = if (direction == "up") h * 0.75f else h * 0.30f
                    val y2 = if (direction == "up") h * 0.30f else h * 0.75f
                    svc.swipe(x1, y1, x1, y2, 320L)
                    touch()
                    try {
                        Thread.sleep(500)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
                fail("Scroll karne par bhi \"$text\" screen par nahi mila.")
            }
            "wait" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val target = args.optString("for").trim()
                if (target.isNotEmpty()) {
                    val timeout = args.optLong("timeout_ms", 8000L).coerceIn(500L, 15000L)
                    val start = System.currentTimeMillis()
                    while (System.currentTimeMillis() - start < timeout) {
                        if (svc.screenText().contains(target, ignoreCase = true)) {
                            touch()
                            return ok("Text \"$target\" mil gaya.")
                        }
                        try {
                            Thread.sleep(350)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        }
                    }
                    return fail("wait timeout — \"$target\" screen par nahi aaya.")
                }
                val ms = args.optLong("ms", 800L).coerceIn(50L, 10000L)
                try {
                    Thread.sleep(ms)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                touch()
                ok("$ms ms wait ho gaya.")
            }
            "launch" -> {
                sessionGate(appCtx, false)?.let { return it }
                val target = args.optString("app_name").ifBlank { args.optString("package") }.ifBlank { args.optString("target") }.trim()
                if (target.isEmpty()) return fail("launch ke liye app_name ya package do.")
                confirmByPolicy(appCtx, action, args, null)?.let { return it }
                countStep(appCtx)?.let { return it }
                val res = ToolRunner.execute(appCtx, "open_app", JSONObject().put("app_name", target))
                if (res.optBoolean("ok", false)) ok("Launched $target: ${res.optString("result").take(120)}")
                else fail(res.optString("error").ifBlank { "App launch fail hua: $target" })
            }
            "deep_link" -> {
                sessionGate(appCtx, false)?.let { return it }
                val url = args.optString("url").trim()
                if (url.isEmpty()) return fail("deep_link ke liye url do.")
                confirmByPolicy(appCtx, action, args, null)?.let { return it }
                countStep(appCtx)?.let { return it }
                try {
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        val res = ToolRunner.execute(appCtx, "open_site", JSONObject().put("url", url))
                        if (res.optBoolean("ok", false)) ok("Opened $url") else fail(res.optString("error").ifBlank { "URL open fail hua." })
                    } else {
                        val its = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        appCtx.startActivity(its)
                        ok("Deep link khola: ${url.take(100)}")
                    }
                } catch (t: Throwable) {
                    fail("deep_link fail: ${t.javaClass.simpleName}: ${t.message ?: ""}")
                }
            }
            "clipboard_get" -> {
                needsSession(appCtx)?.let { return it }
                val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    ?: return fail("Clipboard available nahi hai.")
                val text = try {
                    cm.primaryClip?.getItemAt(0)?.coerceToText(appCtx)?.toString().orEmpty()
                } catch (_: Throwable) {
                    ""
                }
                touch()
                if (text.isBlank()) ok("Clipboard khaali hai.") else ok("Clipboard: ${text.take(500)}")
            }
            "clipboard_set" -> {
                needsSession(appCtx)?.let { return it }
                val text = args.optString("text")
                if (text.isEmpty()) return fail("clipboard_set ke liye text do.")
                confirmByPolicy(appCtx, action, args, null)?.let { return it }
                countStep(appCtx)?.let { return it }
                try {
                    val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        ?: return fail("Clipboard available nahi hai.")
                    cm.setPrimaryClip(ClipData.newPlainText("Ultron", text))
                    ok("Clipboard set (${text.length} chars).")
                } catch (t: Throwable) {
                    fail("clipboard_set fail: ${t.message ?: t.javaClass.simpleName}")
                }
            }
            "vision_read" -> {
                needsSession(appCtx)?.let { return it }
                touch()
                val question = args.optString("question").trim()
                visionReadBlocking(appCtx, question)
            }
            "vision_tap" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val describe = args.optString("describe").ifBlank { args.optString("text") }.trim()
                if (describe.isEmpty()) return fail("vision_tap ke liye describe do (e.g. 'blue button').")
                touch()
                val located = locateBlocking(appCtx, describe)
                if (!located.optBoolean("found", false)) {
                    return fail(located.optString("error").ifBlank { "Screen par \"$describe\" nahi mila." })
                }
                val label = located.optString("label").ifBlank { describe }
                confirmByPolicy(appCtx, action, args, label)?.let { return it }
                countStep(appCtx)?.let { return it }
                val size = svc.screenSize()
                val nx = located.optDouble("x", 0.5)
                val ny = located.optDouble("y", 0.5)
                val px = (nx * size.first).toFloat()
                val py = (ny * size.second).toFloat()
                val verify = args.optBoolean("verify", false)
                val before = if (verify) screenHash(svc) else null
                val done = svc.tapAt(px, py)
                if (done) {
                    withNote(ok("Vision tap ho gaya: \"${label.take(60)}\" @ ${(nx * 100).toInt()}%,${(ny * 100).toInt()}%"), before, verify)
                } else {
                    fail("Vision tap gesture fail hua (\"${label.take(60)}\").")
                }
            }
            "global", "back", "home", "recents", "notifications" -> {
                needsSession(appCtx)?.let { return it }
                val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                val act = if (action == "global") args.optString("name").trim().lowercase(Locale.ROOT) else action
                if (act !in setOf("back", "home", "recents", "notifications", "screenshot", "screen_off")) {
                    return fail("global name back/home/recents/notifications/screenshot/screen_off me se ho.")
                }
                confirmByPolicy(appCtx, action, args, null)?.let { return it }
                countStep(appCtx)?.let { return it }
                if (svc.performGlobal(act)) ok("$act ho gaya.") else fail("$act fail hua.")
            }
            else -> fail("Unknown pilot action. Use start, stop, status, mode, allow, audit, plan, run, read, tap, long_press, drag, key, type, swipe, scroll_find, wait, launch, deep_link, clipboard_get, clipboard_set, vision_read, vision_tap, global.")
        }
    }

    fun onAccessibilityEvent(ctx: Context, event: android.view.accessibility.AccessibilityEvent) {
        if (!active) return
        try {
            val pkg = event.packageName?.toString()
            if (UltronCore.isBlockedPackage(pkg)) {
                stop(ctx, "blocked")
                return
            }
            touch()
        } catch (_: Throwable) {
        }
    }
}

class UltronPilotStopService : Service() {
    companion object {
        const val ACTION_SHOW = "com.nova.live.action.ULTRON_PILOT_SHOW"
        const val ACTION_STOP = "com.nova.live.action.ULTRON_PILOT_STOP"

        @Volatile
        var running: Boolean = false
            private set

        fun start(ctx: Context) {
            try {
                val intent = Intent(ctx, UltronPilotStopService::class.java).setAction(ACTION_SHOW)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(intent)
                else ctx.startService(intent)
            } catch (_: Throwable) {
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, UltronPilotStopService::class.java))
            } catch (_: Throwable) {
            }
        }
    }

    private var windowManager: WindowManager? = null
    private var stopView: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private var screenReceiver: BroadcastReceiver? = null

    private val timeoutCheck = object : Runnable {
        override fun run() {
            if (!UltronPilot.isActive()) {
                stopSelf()
                return
            }
            if (UltronPilot.isTimedOut()) {
                UltronPilot.stop(applicationContext, "timeout")
                stopSelf()
                return
            }
            handler.postDelayed(this, 15_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW -> {
                ensureChannel()
                if (!startForegroundCompat()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (Settings.canDrawOverlays(this)) addStopBar()
                running = true
                handler.removeCallbacks(timeoutCheck)
                handler.postDelayed(timeoutCheck, 15_000L)
                registerScreenReceiver()
            }
            ACTION_STOP -> {
                UltronPilot.stop(applicationContext, "stop_button")
                stopSelf()
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeoutCheck)
        try {
            screenReceiver?.let { unregisterReceiver(it) }
        } catch (_: Throwable) {
        }
        screenReceiver = null
        removeStopBar()
        running = false
        super.onDestroy()
    }

    private fun registerScreenReceiver() {
        if (screenReceiver != null) return
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                        UltronPilot.stop(applicationContext, "screen_off")
                        stopSelf()
                    }
                }
            }
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            screenReceiver = receiver
        } catch (_: Throwable) {
        }
    }

    private fun ensureChannel() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(UltronPilot.CHANNEL) == null) {
                val ch = NotificationChannel(
                    UltronPilot.CHANNEL,
                    "Ultron Pilot STOP",
                    NotificationManager.IMPORTANCE_LOW
                )
                ch.description = "Ultron Pilot ke liye STOP button"
                nm.createNotificationChannel(ch)
            }
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(): Notification {
        val stop = PendingIntent.getService(
            this,
            4541,
            Intent(this, UltronPilotStopService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, UltronPilot.CHANNEL)
            .setSmallIcon(R.drawable.ic_ultron_logo)
            .setContentTitle("Ultron Pilot ON")
            .setContentText("Screen control active — STOP dabao turant rokne ke liye")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(stop)
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_ultron_logo),
                    "STOP",
                    stop
                ).build()
            )
            .build()
    }

    private fun startForegroundCompat(): Boolean {
        return try {
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(UltronPilot.NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(UltronPilot.NOTIF_ID, n)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun addStopBar() {
        if (stopView != null) return
        try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
            windowManager = wm
            val view = TextView(this).apply {
                text = "STOP ULTRON"
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(9), dp(16), dp(9))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#E61E2A3A"))
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), Color.parseColor("#FFFF3B4A"))
                }
                setOnClickListener {
                    UltronPilot.stop(applicationContext, "stop_button")
                    stopSelf()
                }
            }
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(42)
            }
            wm.addView(view, params)
            stopView = view
        } catch (_: Throwable) {
        }
    }

    private fun removeStopBar() {
        try {
            stopView?.let { windowManager?.removeView(it) }
        } catch (_: Throwable) {
        }
        stopView = null
    }
}
