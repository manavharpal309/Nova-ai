package com.nova.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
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
            "Ultron Pilot ON. Main screen control kar sakta hoon (tap/type/swipe/read). " +
                "STOP button red bar/notification me hai; 5 min quiet ya screen off par khud band ho jayega. " +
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
            "screen_off" -> "screen off — STOP"
            "stop_button" -> "STOP button"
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
        return ok(
            "Ultron Pilot: $state · accessibility: $acc · steps: $steps · $bar · quiet auto-stop in ${quietLeft}s" +
                if (goal.isNotBlank()) " · goal: $goal" else ""
        )
    }

    private fun needsSession(ctx: Context): JSONObject? {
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
        return null
    }

    private fun countStep(ctx: Context): JSONObject? {
        steps++
        touch()
        if (steps > UltronCore.MAX_SILENT_STEPS) {
            stop(ctx, "manual")
            return fail("Pilot step limit (${UltronCore.MAX_SILENT_STEPS}) cross ho gaya — STOP kar diya. Naya pilot start karo.")
        }
        return null
    }

    private fun askConfirmation(label: String): Boolean {
        val latch = CountDownLatch(1)
        val answer = AtomicBoolean(false)
        try {
            ConfirmBus.ask("pilot", "Screen action: \"$label\" (risky — send/pay/delete/install type)") { allow ->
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

    private fun riskyBlocked(label: String): JSONObject? {
        if (!UltronCore.isRiskyLabel(label)) return null
        if (askConfirmation(label)) return null
        return JSONObject()
            .put("ok", false)
            .put("needs_confirmation", true)
            .put("error", "Risky action \"$label\" ke liye user confirmation chahiye tha aur nahi mila — action skip kiya. User se poocho.")
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val appCtx = ctx.applicationContext ?: ctx
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }
        return try {
            when (action) {
                "start", "on", "begin" -> start(appCtx, args.optString("goal"))
                "stop", "off", "cancel" -> stop(appCtx, "manual")
                "status", "state" -> status(appCtx)
                "read", "screen_text", "read_screen" -> {
                    needsSession(appCtx)?.let { return it }
                    val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                    countStep(appCtx)?.let { return it }
                    val text = svc.screenText()
                    ok(text.ifBlank { "Screen par koi readable text nahi mila." })
                }
                "tap", "click" -> {
                    needsSession(appCtx)?.let { return it }
                    val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                    val text = args.optString("text").trim()
                    var label = text
                    var done: Boolean
                    if (text.isNotEmpty()) {
                        riskyBlocked(label)?.let { return it }
                        countStep(appCtx)?.let { return it }
                        done = svc.tapByText(text)
                    } else {
                        val x = args.optDouble("x", Double.NaN)
                        val y = args.optDouble("y", Double.NaN)
                        if (x.isNaN() || y.isNaN()) {
                            return fail("pilot tap ke liye text ya x+y coordinates do.")
                        }
                        label = svc.labelAt(x.toFloat(), y.toFloat())
                        riskyBlocked(label)?.let { return it }
                        countStep(appCtx)?.let { return it }
                        done = svc.tapAt(x.toFloat(), y.toFloat())
                    }
                    if (done) ok("Tap ho gaya" + if (label.isNotBlank()) ": \"${label.take(60)}\"" else ".")
                    else fail("Tap fail hua — element screen par nahi mila ya gesture fail.")
                }
                "type", "type_text", "input" -> {
                    needsSession(appCtx)?.let { return it }
                    val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                    val text = args.optString("text")
                    if (text.isEmpty()) return fail("pilot type ke liye text do.")
                    if (svc.hasSensitiveField()) {
                        return fail("Password/PIN/OTP/card jaise sensitive field detect hue — Ultron Pilot yahan type nahi karega. User se khud type karne ko bolo.")
                    }
                    countStep(appCtx)?.let { return it }
                    if (svc.typeText(text)) ok("Type ho gaya (${text.length} chars).")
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
                    countStep(appCtx)?.let { return it }
                    val dur = args.optLong("duration_ms", 320L).coerceIn(80L, 2000L)
                    if (svc.swipe(coords[0], coords[1], coords[2], coords[3], dur)) ok("Swipe ho gaya.")
                    else fail("Swipe fail hua.")
                }
                "global", "back", "home", "recents", "notifications" -> {
                    needsSession(appCtx)?.let { return it }
                    val svc = NovaAccessibilityService.instance ?: return fail("Accessibility service available nahi hai.")
                    val act = if (action == "global") args.optString("name").trim().lowercase(Locale.ROOT) else action
                    if (act != "back" && act != "home" && act != "recents" && act != "notifications") {
                        return fail("global name back/home/recents/notifications me se ho.")
                    }
                    countStep(appCtx)?.let { return it }
                    if (svc.performGlobal(act)) ok("$act ho gaya.") else fail("$act fail hua.")
                }
                else -> fail("Unknown pilot action. Use start, stop, status, read, tap, type, swipe, global.")
            }
        } catch (t: Throwable) {
            fail("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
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
