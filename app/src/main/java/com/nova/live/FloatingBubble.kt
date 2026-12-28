package com.nova.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale

object FloatingBubble {
    const val CHANNEL = "nova_floating_bubble"
    const val NOTIF_ID = 4324
    private const val ACTION_HIDE = "com.nova.live.action.FLOATING_BUBBLE_HIDE"

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needsOverlay(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put(
                "error",
                "Display over other apps permission is off. Ask the user to allow Nova 'Display over other apps' in the settings screen that just opened, then try again."
            )
            .put("needs_overlay_permission", true)

    fun canDraw(ctx: Context): Boolean = try {
        Settings.canDrawOverlays(ctx)
    } catch (_: Throwable) {
        false
    }

    fun isRunning(): Boolean = FloatingBubbleService.running

    private fun start(ctx: Context): JSONObject {
        if (!canDraw(ctx)) return needsOverlay()
        if (FloatingBubbleService.running) return ok("Nova bubble pehle se screen par hai")
        return try {
            val intent = Intent(ctx, FloatingBubbleService::class.java)
                .setAction(FloatingBubbleService.ACTION_SHOW)
            ctx.startForegroundService(intent)
            Prefs.get(ctx).edit().putBoolean(Prefs.KEY_FLOATING_BUBBLE, true).apply()
            ok("Nova bubble on ho gaya. Screen par draggable N bubble dikhega; tap karne par Nova khulegi. Band karne ke liye action=off bolo.")
        } catch (t: Throwable) {
            fail("Nova bubble start nahi hua: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun stop(ctx: Context): JSONObject {
        return try {
            ctx.stopService(Intent(ctx, FloatingBubbleService::class.java))
            Prefs.get(ctx).edit().putBoolean(Prefs.KEY_FLOATING_BUBBLE, false).apply()
            ok("Nova bubble off ho gaya")
        } catch (t: Throwable) {
            fail("Nova bubble off nahi hua: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun status(ctx: Context): JSONObject {
        val permission = if (canDraw(ctx)) "granted" else "not granted"
        val running = if (FloatingBubbleService.running) "ON" else "OFF"
        return ok("Floating bubble: $running · overlay permission: $permission")
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        return when (args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }) {
            "on", "show", "start", "enable" -> start(ctx)
            "off", "hide", "stop", "disable" -> stop(ctx)
            "toggle" -> if (FloatingBubbleService.running) stop(ctx) else start(ctx)
            "status", "state" -> status(ctx)
            else -> fail("Unknown floating_bubble action. Use on, off, toggle or status.")
        }
    }
}

class FloatingBubbleService : Service() {
    companion object {
        const val ACTION_SHOW = "com.nova.live.action.FLOATING_BUBBLE_SHOW"
        private const val ACTION_HIDE = "com.nova.live.action.FLOATING_BUBBLE_HIDE"

        @Volatile
        var running: Boolean = false
            private set
    }

    private var windowManager: WindowManager? = null
    private var bubble: TextView? = null
    private var params: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW -> {
                if (!FloatingBubble.canDraw(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                ensureChannel()
                if (!startForegroundCompat()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!addBubble()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                running = true
            }
            ACTION_HIDE -> {
                stopSelf()
            }
            else -> {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(FloatingBubble.CHANNEL) == null) {
                val ch = NotificationChannel(
                    FloatingBubble.CHANNEL,
                    "Floating bubble",
                    NotificationManager.IMPORTANCE_LOW
                )
                ch.description = "Nova draggable bubble shortcut"
                nm.createNotificationChannel(ch)
            }
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            4324,
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_TALK_TO_NOVA)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hide = PendingIntent.getService(
            this,
            4325,
            Intent(this, FloatingBubbleService::class.java).setAction(ACTION_HIDE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Keep the service action constant local: ACTION_HIDE matches the one handled above.
        return Notification.Builder(this, FloatingBubble.CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("Nova bubble")
            .setContentText("Tap the bubble to talk to Nova")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_launcher_fg),
                    "Hide",
                    hide
                ).build()
            )
            .build()
    }

    private fun startForegroundCompat(): Boolean {
        return try {
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    FloatingBubble.NOTIF_ID,
                    n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(FloatingBubble.NOTIF_ID, n)
            }
            true
        } catch (t: Throwable) {
            Toast.makeText(this, "Floating bubble foreground start nahi hua: ${t.message ?: "error"}", Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun addBubble(): Boolean {
        return try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
            windowManager = wm
            val size = dp(56)
            val view = TextView(this).apply {
                text = "N"
                textSize = 22f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                includeFontPadding = false
                elevation = dp(8).toFloat()
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    colors = intArrayOf(
                        Color.parseColor("#22C8F5"),
                        Color.parseColor("#356DFF"),
                        Color.parseColor("#7B4BD8")
                    )
                    orientation = GradientDrawable.Orientation.TL_BR
                    setStroke(dp(2), Color.parseColor("#66FFFFFF"))
                }
            }
            val lp = WindowManager.LayoutParams(
                size,
                size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(8)
                y = resources.displayMetrics.heightPixels / 3
            }
            params = lp
            val slop = ViewConfiguration.get(this).scaledTouchSlop
            var downRawX = 0f
            var downRawY = 0f
            var startX = 0
            var startY = 0
            var dragging = false
            view.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = lp.x
                        startY = lp.y
                        dragging = false
                        view.alpha = 0.85f
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (!dragging && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) {
                            dragging = true
                        }
                        if (dragging) {
                            val dm = resources.displayMetrics
                            val maxX = (dm.widthPixels - size).coerceAtLeast(0)
                            val maxY = (dm.heightPixels - size).coerceAtLeast(0)
                            lp.x = (startX + dx.toInt()).coerceIn(0, maxX)
                            lp.y = (startY + dy.toInt()).coerceIn(0, maxY)
                            try {
                                wm.updateViewLayout(view, lp)
                            } catch (_: Throwable) {
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        view.alpha = 1f
                        if (!dragging && event.actionMasked == MotionEvent.ACTION_UP) {
                            try {
                                startActivity(
                                    Intent(this@FloatingBubbleService, MainActivity::class.java)
                                        .setAction(MainActivity.ACTION_TALK_TO_NOVA)
                                        .addFlags(
                                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                                Intent.FLAG_ACTIVITY_CLEAR_TOP
                                        )
                                )
                            } catch (_: Throwable) {
                            }
                        } else if (dragging) {
                            val dm = resources.displayMetrics
                            val snapX = if (lp.x + size / 2 < dm.widthPixels / 2) dp(8) else (dm.widthPixels - size - dp(8)).coerceAtLeast(0)
                            lp.x = snapX
                            try {
                                wm.updateViewLayout(view, lp)
                            } catch (_: Throwable) {
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
            wm.addView(view, lp)
            bubble = view
            true
        } catch (t: Throwable) {
            Toast.makeText(this, "Bubble add nahi hua: ${t.message ?: "error"}", Toast.LENGTH_SHORT).show()
            false
        }
    }

    override fun onDestroy() {
        running = false
        try {
            bubble?.let { windowManager?.removeView(it) }
        } catch (_: Throwable) {
        }
        bubble = null
        windowManager = null
        params = null
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        Prefs.get(this).edit().putBoolean(Prefs.KEY_FLOATING_BUBBLE, false).apply()
        super.onDestroy()
    }
}
