package com.nova.live

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class VoicePulseView(ctx: Context) : View(ctx) {
    var active: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private var phase = 0f
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnim()
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    private fun startAnim() {
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2400
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopAnim() {
        animator?.cancel()
        animator = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val base = dp(33f)
        val breathe = 0.5f + 0.5f * sin((phase * 2f * PI).toFloat())

        paint.style = Paint.Style.FILL
        paint.shader = android.graphics.RadialGradient(
            cx, cy, base + dp(16f),
            intArrayOf(
                Glass.rgb(phase, (58 + 36 * breathe).toInt()),
                Glass.rgb(phase + 0.2f, 0)
            ),
            floatArrayOf(0f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, base + dp(16f), paint)
        paint.shader = null

        drawGyroRing(canvas, cx, cy, base + dp(6.5f), -30f, 0.42f, phase, Glass.rgb(phase + 0.55f, 200), 160)
        drawGyroRing(canvas, cx, cy, base + dp(6.5f), 28f, 0.42f, phase + 0.42f, Glass.rgb(phase + 0.82f, 180), 150)

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Glass.rgb(phase, (70f + 50f * breathe).toInt())
        paint.strokeWidth = dp(2f)
        canvas.drawCircle(cx, cy, base + dp(1.5f), paint)
        paint.color = Glass.rgb(phase + 0.25f, 66)
        paint.strokeWidth = dp(1.2f)
        canvas.drawCircle(cx, cy, base + dp(4f), paint)

        if (active) {
            for (k in 0 until 3) {
                val p = (phase + k / 3f) % 1f
                val r = base + dp(3f) + p * dp(21f)
                val alpha = ((1f - p) * 150f).toInt().coerceAtLeast(0)
                paint.color = Glass.rgb(phase + k * 0.18f, alpha)
                paint.strokeWidth = dp(2f)
                canvas.drawCircle(cx, cy, r, paint)
            }
        }

        paint.style = Paint.Style.FILL
        paint.shader = android.graphics.RadialGradient(
            cx - base * 0.34f, cy - base * 0.38f, base * 0.5f,
            intArrayOf(Color.argb(190, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            null,
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx - base * 0.34f, cy - base * 0.38f, base * 0.5f, paint)
        paint.shader = null
    }

    private fun drawGyroRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        tilt: Float,
        squash: Float,
        spin: Float,
        color: Int,
        alpha: Int
    ) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(tilt)
        canvas.scale(1f, squash)
        paint.style = Paint.Style.STROKE
        paint.shader = null
        paint.strokeCap = Paint.Cap.ROUND

        paint.strokeWidth = dp(1.1f)
        paint.color = Color.argb(
            (alpha * 0.35f).toInt().coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
        canvas.drawOval(-r, -r, r, r, paint)

        paint.strokeWidth = dp(2.3f)
        paint.color = Color.argb(
            alpha.coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
        val start = (spin * 360f) % 360f
        canvas.drawArc(-r, -r, r, r, start, 92f, false, paint)

        paint.strokeWidth = dp(1.4f)
        paint.color = Color.argb(
            (alpha * 0.55f).toInt().coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
        canvas.drawArc(-r, -r, r, r, start - 70f, 60f, false, paint)
        canvas.restore()
    }

    private fun dp(value: Float): Float = NovaUi.dp(context, value).toFloat()
}
