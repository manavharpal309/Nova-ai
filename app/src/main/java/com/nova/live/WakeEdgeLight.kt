package com.nova.live

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager

class WakeEdgeView(context: Context) : View(context) {

    companion object {
        val NOVA_COLOR = Color.parseColor("#8B5CF6")
        val ULTRON_COLOR = Color.parseColor("#FF2D2D")
        const val FLASH_MS = 2400L
        private const val RGB_PERIOD_MS = 5200L
        private val BAND_ALPHA = intArrayOf(255, 205, 160, 120, 86, 58, 36, 20, 9)
    }

    var idleEnabled = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val glowDepth = 26f * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val colors = IntArray(4)
    private var flashAt = 0L
    private var flashColor = NOVA_COLOR

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    fun flash(ultron: Boolean) {
        flashColor = if (ultron) ULTRON_COLOR else NOVA_COLOR
        flashAt = SystemClock.uptimeMillis()
        invalidate()
    }

    fun clearFlash() {
        flashAt = 0L
        invalidate()
    }

    private fun isFlashing(now: Long): Boolean =
        flashAt != 0L && now - flashAt in 0L until FLASH_MS

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val now = SystemClock.uptimeMillis()
        val flashing = isFlashing(now)
        val idle = idleEnabled && !flashing
        if (!flashing && !idle) return
        val intensity: Float
        if (flashing) {
            val t = ((now - flashAt).toFloat() / FLASH_MS).coerceIn(0f, 1f)
            val fade = if (t < 0.35f) 1f else 1f - (t - 0.35f) / 0.65f
            val pulse = 0.86f + 0.14f * kotlin.math.sin(t * 18f)
            intensity = (fade * pulse).coerceIn(0f, 1f)
            colors[0] = flashColor
            colors[1] = flashColor
            colors[2] = flashColor
            colors[3] = flashColor
        } else {
            val breathe = 0.62f + 0.24f * kotlin.math.sin(
                (now % 3200L).toFloat() / 3200f * 2f * Math.PI.toFloat()
            )
            intensity = breathe
            val phase = (now % RGB_PERIOD_MS).toFloat() / RGB_PERIOD_MS * 360f
            for (i in 0 until 4) {
                val hue = ((phase + i * 90f) % 360f + 360f) % 360f
                colors[i] = Color.HSVToColor(floatArrayOf(hue, 0.72f, 1f))
            }
        }
        val depth = glowDepth.coerceAtMost(minOf(w, h) * 0.18f)
        val band = depth / BAND_ALPHA.size
        val horizontal = LinearGradient(0f, 0f, w, 0f, colors, null, Shader.TileMode.CLAMP)
        val vertical = LinearGradient(0f, 0f, 0f, h, colors, null, Shader.TileMode.CLAMP)
        for (i in BAND_ALPHA.indices) {
            val a = (BAND_ALPHA[i] * intensity).toInt().coerceIn(0, 255)
            if (a <= 0) continue
            val d = band * i
            val e = (d + band).coerceAtMost(depth)
            paint.shader = horizontal
            paint.alpha = a
            canvas.drawRect(0f, d, w, e, paint)
            canvas.drawRect(0f, h - e, w, h - d, paint)
            paint.shader = vertical
            canvas.drawRect(d, 0f, e, h, paint)
            canvas.drawRect(w - e, 0f, w - d, h, paint)
        }
        paint.shader = null
        if (flashing && isShown) postInvalidateOnAnimation()
        else if (idle && isShown) postInvalidateOnAnimation()
    }
}

class WakeEdgeLight(private val context: Context) {

    companion object {
        private const val DETACH_DELAY_MS = WakeEdgeView.FLASH_MS + 320L

        fun canDraw(ctx: Context): Boolean = try {
            Settings.canDrawOverlays(ctx)
        } catch (_: Throwable) {
            false
        }
    }

    private var manager: WindowManager? = null
    private var edge: WakeEdgeView? = null
    private val detachTask = Runnable { detach() }

    private fun canShow(): Boolean = Prefs.wakeOrb(context) && canDraw(context)

    fun showIdle() {
        detach()
    }

    fun flash(ultron: Boolean) {
        if (!canShow()) return
        ensureAttached() ?: return
        val view = edge ?: return
        view.removeCallbacks(detachTask)
        view.flash(ultron)
        view.postDelayed(detachTask, DETACH_DELAY_MS)
    }

    fun setWanted(on: Boolean) {
        if (!on) detach()
    }

    fun refresh() {
        if (!Prefs.wakeOrb(context)) detach()
    }

    fun release() {
        detach()
    }

    private fun ensureAttached(): WakeEdgeView? {
        edge?.let { return it }
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return null
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val view = WakeEdgeView(context).apply {
            idleEnabled = false
        }
        return try {
            wm.addView(view, params)
            manager = wm
            edge = view
            view
        } catch (_: Throwable) {
            edge = null
            manager = null
            null
        }
    }

    private fun detach() {
        val view = edge ?: return
        view.removeCallbacks(detachTask)
        view.clearFlash()
        try {
            manager?.removeView(view)
        } catch (_: Throwable) {
        }
        edge = null
        manager = null
    }
}
