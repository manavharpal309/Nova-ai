package com.nova.live

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.max
import kotlin.math.min

object Clean {
    val ROSE: Int get() = Theme.palette.accent
    val ROSE_HI: Int get() = Theme.palette.accentHi
    val ROSE_SOFT: Int get() = Theme.palette.accentSoft
    val ROSE_DEEP: Int get() = Theme.palette.accentDeep
    val PLUM: Int get() = Theme.palette.accentDeep
    val VIOLET: Int get() = Clay.mix(Theme.palette.accentHi, Theme.palette.accentDeep, 0.5f)

    val TEXT: Int get() = Theme.palette.text
    val SUBTEXT: Int get() = Theme.palette.subtext

    val CARD: Int get() = Theme.palette.card
    val CARD_HI: Int get() = Theme.palette.cardHi
    val CHAT: Int get() = Theme.palette.chat
    val FIELD: Int get() = Theme.palette.field

    val BG: Int get() = Theme.palette.bg
    val BG_TOP: Int get() = Theme.palette.bgTop
    val STROKE: Int get() = Theme.palette.stroke
    val STROKE_SOFT: Int get() = Theme.palette.strokeSoft
    val DANGER: Int get() = Theme.palette.danger

    val SKY: Int get() = ROSE
}

class CleanBackgroundDrawable(context: Context) : Drawable() {

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, density * 0.7f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        try {
            drawBackground(canvas)
        } catch (t: Throwable) {
            android.util.Log.e("NovaClean", "background draw failed", t)
        }
    }

    private fun drawBackground(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val p = Theme.palette

        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            b.left.toFloat(),
            b.top.toFloat(),
            b.left.toFloat(),
            b.bottom.toFloat(),
            intArrayOf(p.bgTop, p.bg, p.bgEnd),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, paint)

        blob(canvas, b.left + w * 0.50f, b.top + h * 0.16f, w * 1.05f, p.accent, if (p.light) 26 else 40)
        blob(canvas, b.left + w * 0.08f, b.top + h * 0.58f, w * 0.78f, p.accentDeep, if (p.light) 12 else 24)
        blob(canvas, b.right - w * 0.02f, b.top + h * 0.40f, w * 0.62f, p.accentHi, if (p.light) 18 else 14)

        val spacing = 38f * density
        linePaint.color = Color.argb(
            if (p.light) 14 else 16,
            Color.red(p.accent),
            Color.green(p.accent),
            Color.blue(p.accent)
        )
        var gx = b.left + spacing
        while (gx < b.right) {
            canvas.drawLine(gx, b.top.toFloat(), gx, b.bottom.toFloat(), linePaint)
            gx += spacing
        }
        var gy = b.top + spacing
        while (gy < b.bottom) {
            canvas.drawLine(b.left.toFloat(), gy, b.right.toFloat(), gy, linePaint)
            gy += spacing
        }

        dotPaint.color = Color.argb(
            if (p.light) 26 else 30,
            Color.red(p.accent),
            Color.green(p.accent),
            Color.blue(p.accent)
        )
        val dotGap = 38f * density
        var dy = b.top + dotGap
        while (dy < b.bottom) {
            var dx = b.left + dotGap
            while (dx < b.right) {
                canvas.drawCircle(dx, dy, 1.15f * density, dotPaint)
                dx += dotGap
            }
            dy += dotGap
        }

        if (!p.light) {
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(
                b.left + w * 0.5f,
                b.top + h * 0.42f,
                max(w, h) * 0.9f,
                intArrayOf(Color.TRANSPARENT, Color.argb(140, 0, 0, 0)),
                floatArrayOf(0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(b, paint)
        }
        paint.shader = null
        paint.style = Paint.Style.FILL
    }

    private fun blob(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int, alpha: Int) {
        paint.shader = RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(
                Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)),
                Color.argb(0, Color.red(color), Color.green(color), Color.blue(color))
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

class CleanGlassDrawable(
    context: Context,
    private val fillColor: Int,
    radiusDp: Float,
    private val borderColor: Int = Clean.ROSE_HI,
    private val borderAlpha: Int = 34,
    private val sheenAlpha: Int = 14,
    private val borderDp: Float = 1f
) : Drawable() {

    private val density = context.resources.displayMetrics.density
    private val baseRadius = radiusDp * density
    private val borderWidth = max(1f, borderDp * density)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val depthPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val innerRect = RectF()

    var pressProgress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        try {
            drawGlass(canvas)
        } catch (t: Throwable) {
            android.util.Log.e("NovaClean", "glass draw failed", t)
        }
    }

    private fun drawGlass(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        rect.set(
            b.left + borderWidth / 2f, b.top + borderWidth / 2f,
            b.right - borderWidth / 2f, b.bottom - borderWidth / 2f
        )
        if (rect.width() <= 0f || rect.height() <= 0f) return
        val radius = min(baseRadius, min(rect.width(), rect.height()) / 2f)
        val w = rect.width()
        val h = rect.height()
        val sr = Color.red(borderColor)
        val sg = Color.green(borderColor)
        val sb = Color.blue(borderColor)

        paint.style = Paint.Style.FILL
        val lit = Clay.lighten(fillColor, (sheenAlpha / 100f).coerceAtLeast(0.06f))
        val topColor = Color.argb(
            Color.alpha(fillColor),
            Color.red(lit),
            Color.green(lit),
            Color.blue(lit)
        )
        val topLit = Clay.lighten(topColor, 0.08f)
        val topLitA = Color.argb(
            Color.alpha(topColor),
            Color.red(topLit),
            Color.green(topLit),
            Color.blue(topLit)
        )
        paint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(topLitA, topColor, fillColor),
            floatArrayOf(0f, 0.30f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null

        if (sheenAlpha > 0) {
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + h * 0.52f,
                intArrayOf(
                    Color.argb((sheenAlpha * 2 + 16).coerceAtMost(120), 255, 255, 255),
                    Color.argb(0, 255, 255, 255)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, radius, radius, sheenPaint)
            sheenPaint.shader = null

            glintPaint.shader = RadialGradient(
                rect.left + w * 0.2f, rect.top + h * 0.05f, max(w, h) * 0.58f,
                intArrayOf(
                    Color.argb((sheenAlpha * 2 + 26).coerceAtMost(140), 255, 255, 255),
                    Color.argb(0, 255, 255, 255)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, radius, radius, glintPaint)
            glintPaint.shader = null
        }

        depthPaint.shader = LinearGradient(
            rect.left, rect.top + h * 0.54f, rect.left, rect.bottom,
            intArrayOf(Color.argb(0, 2, 5, 24), Color.argb(82, 2, 5, 24)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, depthPaint)
        depthPaint.shader = null

        paint.shader = LinearGradient(
            rect.left, rect.top + h * 0.70f, rect.left, rect.bottom,
            intArrayOf(Color.argb(0, sr, sg, sb), Color.argb((48 + sheenAlpha).coerceAtMost(140), sr, sg, sb)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null

        if (pressProgress > 0f) {
            paint.color = Color.argb((pressProgress * 48f).toInt().coerceIn(0, 255), 0, 0, 0)
            canvas.drawRoundRect(rect, radius, radius, paint)
        }

        val inset = borderWidth * 1.6f
        innerRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
        if (innerRect.width() > 0f && innerRect.height() > 0f) {
            val ir = (radius - inset).coerceAtLeast(0f)
            canvas.save()
            canvas.clipRect(rect.left, rect.top, rect.right, rect.top + h * 0.46f)
            bevelPaint.strokeWidth = max(1f, density * 1.1f)
            bevelPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.top + h * 0.46f,
                intArrayOf(
                    Color.argb((120 + sheenAlpha * 2).coerceAtMost(255), 255, 255, 255),
                    Color.argb((40 + sheenAlpha).coerceAtMost(110), 255, 255, 255),
                    Color.argb(0, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(innerRect, ir, ir, bevelPaint)
            bevelPaint.shader = null
            canvas.restore()
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = borderWidth
        paint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(
                Color.argb((borderAlpha + 100).coerceAtMost(255), 255, 255, 255),
                Color.argb((borderAlpha + 30).coerceAtMost(255), 255, 255, 255),
                Color.argb(borderAlpha.coerceIn(0, 255), sr, sg, sb)
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }

    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.isEmpty) {
            outline.setEmpty()
            return
        }
        val r = min(baseRadius, min(b.width(), b.height()) / 2f)
        outline.setRoundRect(b.left, b.top, b.right, b.bottom, r)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        sheenPaint.alpha = alpha
        glintPaint.alpha = alpha
        depthPaint.alpha = alpha
        bevelPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        sheenPaint.colorFilter = colorFilter
        glintPaint.colorFilter = colorFilter
        depthPaint.colorFilter = colorFilter
        bevelPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
