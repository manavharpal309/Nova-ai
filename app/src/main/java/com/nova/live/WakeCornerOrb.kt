package com.nova.live

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

class WakeCornerOrb(private val context: Context) {

    companion object {
        private val NOVA_COLOR = Color.parseColor("#8B5CF6")
        private val ULTRON_COLOR = Color.parseColor("#FF2D2D")
        private const val FLASH_MS = 1250L
        private const val IDLE_PULSE_MS = 2400L
        private const val ORB_SIZE_DP = 52
        private const val MARGIN_X_DP = 2
        private const val MARGIN_Y_DP = 38

        fun canDraw(ctx: Context): Boolean = try {
            Settings.canDrawOverlays(ctx)
        } catch (_: Throwable) {
            false
        }
    }

    private var manager: WindowManager? = null
    private var dot: OrbDot? = null
    private var wanted = false
    private var flashAt = 0L
    private var flashColor = NOVA_COLOR
    private val flashEnd = Runnable {
        if (dot != null) {
            flashAt = 0L
            dot?.invalidate()
            if (!wanted) detach()
        }
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    private fun canShow(): Boolean = Prefs.wakeOrb(context) && canDraw(context)

    private fun isFlashing(now: Long = SystemClock.uptimeMillis()): Boolean =
        flashAt != 0L && now - flashAt in 0L until FLASH_MS

    fun showIdle() {
        if (!canShow()) {
            wanted = false
            detach()
            return
        }
        wanted = true
        ensureAttached()
        dot?.invalidate()
    }

    fun flash(ultron: Boolean) {
        if (!canShow()) return
        flashColor = if (ultron) ULTRON_COLOR else NOVA_COLOR
        flashAt = SystemClock.uptimeMillis()
        ensureAttached()
        val d = dot ?: return
        d.removeCallbacks(flashEnd)
        d.invalidate()
        d.postDelayed(flashEnd, FLASH_MS + 40L)
    }

    fun setWanted(on: Boolean) {
        wanted = on
        if (!on) {
            if (isFlashing()) {
                dot?.invalidate()
            } else {
                detach()
            }
        } else {
            showIdle()
        }
    }

    fun release() {
        wanted = false
        flashAt = 0L
        detach()
    }

    private fun ensureAttached() {
        if (dot != null) return
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val size = dp(ORB_SIZE_DP)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(MARGIN_X_DP)
            y = dp(MARGIN_Y_DP)
        }
        val view = OrbDot()
        try {
            wm.addView(view, params)
            manager = wm
            dot = view
            if (isFlashing()) {
                val left = flashAt + FLASH_MS + 40L - SystemClock.uptimeMillis()
                view.postDelayed(flashEnd, left.coerceAtLeast(40L))
            }
        } catch (_: Throwable) {
            dot = null
            manager = null
        }
    }

    private fun detach() {
        val view = dot
        if (view != null) {
            view.removeCallbacks(flashEnd)
            try {
                manager?.removeView(view)
            } catch (_: Throwable) {
            }
        }
        dot = null
        manager = null
    }

    private inner class OrbDot : View(context) {
        private val density = resources.displayMetrics.density
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val core = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            val now = SystemClock.uptimeMillis()
            val cx = width / 2f
            val cy = height / 2f
            val maxR = min(width, height) / 2f
            val flashing = isFlashing(now)
            val color: Int
            val glowScale: Float
            val coreScale: Float
            if (flashing) {
                val t = ((now - flashAt).toFloat() / FLASH_MS).coerceIn(0f, 1f)
                color = flashColor
                glowScale = 1.0f - 0.25f * t
                coreScale = 1.0f + 0.45f * (1f - t)
                ring.color = withAlpha(color, ((1f - t) * 200f).toInt())
                ring.strokeWidth = (1.4f + 2.2f * t) * density
                canvas.drawCircle(cx, cy, maxR * (0.32f + 0.62f * t), ring)
            } else {
                color = NOVA_COLOR
                val phase = (now % IDLE_PULSE_MS).toFloat() / IDLE_PULSE_MS
                val breathe = 0.5f + 0.5f * sin(phase * 2f * PI.toFloat())
                glowScale = 0.78f + 0.22f * breathe
                coreScale = 0.9f + 0.12f * breathe
            }
            val glowR = maxR * 0.92f * glowScale
            val glowAlpha = if (flashing) 210 else 120
            glow.shader = RadialGradient(
                cx,
                cy,
                glowR,
                intArrayOf(
                    withAlpha(color, glowAlpha),
                    withAlpha(color, glowAlpha / 3),
                    withAlpha(color, 0)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, glowR, glow)
            glow.shader = null
            val coreR = 6.2f * density * coreScale
            core.color = withAlpha(color, if (flashing) 255 else 210)
            canvas.drawCircle(cx, cy, coreR, core)
            core.color = withAlpha(Color.WHITE, if (flashing) 190 else 120)
            canvas.drawCircle(cx - coreR * 0.28f, cy - coreR * 0.3f, coreR * 0.34f, core)
            postInvalidateOnAnimation()
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
}
