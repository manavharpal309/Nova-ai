package com.nova.live

import android.content.Context
import android.content.res.ColorStateList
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
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import kotlin.math.max
import kotlin.math.min

object Glass {
    val BG: Int = Color.parseColor("#0B1030")
    val DEEP: Int = Color.parseColor("#24328C")
    val PURPLE: Int = Color.parseColor("#7B4BD8")
    val CYAN: Int = Color.parseColor("#45D6F5")
    val PINK: Int = Color.parseColor("#EE7FC4")
    val BLUE: Int = Color.parseColor("#2B55FF")
    val BLUE_DEEP: Int = Color.parseColor("#16246E")
    val PALE: Int = Color.parseColor("#DCEBFF")
    val TEXT: Int = Color.parseColor("#F4F8FF")

    fun active(): Boolean = Theme.palette.id == "glass"

    private val RGB_COLORS = intArrayOf(CYAN, BLUE, PURPLE, PINK, CYAN)

    fun rgb(t: Float, alpha: Int = 255): Int {
        val raw = ((t % 1f) + 1f) % 1f
        val scaled = raw * (RGB_COLORS.size - 1)
        val i = scaled.toInt().coerceIn(0, RGB_COLORS.size - 2)
        val f = scaled - i
        val a = RGB_COLORS[i]
        val b = RGB_COLORS[i + 1]
        return Color.argb(
            alpha,
            (Color.red(a) * (1f - f) + Color.red(b) * f).toInt(),
            (Color.green(a) * (1f - f) + Color.green(b) * f).toInt(),
            (Color.blue(a) * (1f - f) + Color.blue(b) * f).toInt()
        )
    }

    fun rgbGradient(alpha: Int = 160): IntArray = intArrayOf(
        Color.argb(alpha, Color.red(CYAN), Color.green(CYAN), Color.blue(CYAN)),
        Color.argb(alpha, Color.red(BLUE), Color.green(BLUE), Color.blue(BLUE)),
        Color.argb(alpha, Color.red(PURPLE), Color.green(PURPLE), Color.blue(PURPLE)),
        Color.argb(alpha, Color.red(PINK), Color.green(PINK), Color.blue(PINK)),
        Color.argb(alpha, Color.red(CYAN), Color.green(CYAN), Color.blue(CYAN))
    )

    fun panel(
        ctx: Context,
        radiusDp: Float,
        top: Int,
        bottom: Int,
        border: Int = PALE,
        borderAlpha: Int = 64,
        sheenAlpha: Int = 34,
        borderDp: Float = 1.1f
    ): Drawable = GlassPanelDrawable(ctx, radiusDp, top, bottom, border, borderAlpha, sheenAlpha, borderDp)

    fun panelRipple(
        ctx: Context,
        radiusDp: Float,
        top: Int,
        bottom: Int,
        border: Int = PALE,
        borderAlpha: Int = 64,
        sheenAlpha: Int = 34
    ): Drawable = ripple(ctx, panel(ctx, radiusDp, top, bottom, border, borderAlpha, sheenAlpha))

    fun ripple(ctx: Context, content: Drawable, rippleColor: Int = Color.argb(56, 207, 233, 255)): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)

    fun card(ctx: Context, ripple: Boolean = false): Drawable {
        val content = panel(
            ctx, 22f,
            Color.argb(240, 46, 76, 198),
            Color.argb(242, 14, 26, 82),
            borderAlpha = 66, sheenAlpha = 30
        )
        return if (ripple) this.ripple(ctx, content) else content
    }

    fun pill(ctx: Context, ripple: Boolean = true): Drawable {
        val content = panel(
            ctx, 22f,
            Color.argb(236, 52, 92, 228),
            Color.argb(240, 24, 42, 134),
            borderAlpha = 72, sheenAlpha = 46
        )
        return if (ripple) this.ripple(ctx, content) else content
    }

    fun soft(ctx: Context, radiusDp: Float, ripple: Boolean = false): Drawable {
        val content = panel(
            ctx, radiusDp,
            Color.argb(238, 34, 58, 168),
            Color.argb(242, 12, 21, 72),
            borderAlpha = 58, sheenAlpha = 26
        )
        return if (ripple) this.ripple(ctx, content) else content
    }

    fun dock(ctx: Context): Drawable = panel(
        ctx, 30f,
        Color.argb(238, 32, 54, 158),
        Color.argb(244, 11, 19, 66),
        borderAlpha = 58, sheenAlpha = 28
    )

    fun activeNav(ctx: Context): Drawable = panel(
        ctx, 20f,
        Color.parseColor("#4DA8FF"),
        Color.parseColor("#1B46D6"),
        border = Color.parseColor("#D4F1FF"),
        borderAlpha = 130, sheenAlpha = 72
    )

    fun circle(
        ctx: Context,
        sizeDp: Float,
        top: Int = Color.argb(242, 44, 74, 200),
        bottom: Int = Color.argb(246, 18, 30, 94),
        border: Int = PALE,
        borderAlpha: Int = 84,
        sheenAlpha: Int = 42
    ): Drawable = panel(ctx, sizeDp / 2f, top, bottom, border, borderAlpha, sheenAlpha, 1.2f)

    fun sendButton(ctx: Context): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        orientation = GradientDrawable.Orientation.TL_BR
        colors = intArrayOf(
            Color.parseColor("#7BE6FF"),
            Color.parseColor("#3797FF"),
            Color.parseColor("#1F49DC")
        )
        setStroke(NovaUi.dp(ctx, 1.4f).coerceAtLeast(1), Color.argb(180, 214, 244, 255))
    }
}

class GlassPanelDrawable(
    context: Context,
    radiusDp: Float,
    private val topColor: Int,
    private val bottomColor: Int,
    private val borderColor: Int,
    private val borderAlpha: Int,
    private val sheenAlpha: Int,
    borderDp: Float = 1.1f
) : Drawable() {

    private val density = context.resources.displayMetrics.density
    private val radius = radiusDp * density
    private val borderWidth = max(1f, borderDp * density)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val depth = Paint(Paint.ANTI_ALIAS_FLAG)
    private val innerGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bevel = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val innerRect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        rect.set(
            b.left + borderWidth / 2f,
            b.top + borderWidth / 2f,
            b.right - borderWidth / 2f,
            b.bottom - borderWidth / 2f
        )
        if (rect.width() <= 0f || rect.height() <= 0f) return
        val r = min(radius, min(rect.width(), rect.height()) / 2f)
        val w = rect.width()
        val h = rect.height()

        val topLit = Clay.lighten(topColor, 0.10f)
        val topLitA = Color.argb(
            Color.alpha(topColor),
            Color.red(topLit),
            Color.green(topLit),
            Color.blue(topLit)
        )
        fill.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(topLitA, topColor, bottomColor),
            floatArrayOf(0f, 0.28f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, r, r, fill)
        fill.shader = null

        if (sheenAlpha > 0) {
            sheen.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + h * 0.58f,
                intArrayOf(Color.argb(sheenAlpha, 255, 255, 255), Color.argb(0, 255, 255, 255)),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, sheen)
            sheen.shader = null

            val glintR = max(w, h) * 0.6f
            glint.shader = RadialGradient(
                rect.left + w * 0.2f, rect.top + h * 0.06f, glintR,
                intArrayOf(
                    Color.argb(min(255, sheenAlpha * 3), 255, 255, 255),
                    Color.argb(0, 255, 255, 255)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, glint)
            glint.shader = null
        }

        depth.shader = LinearGradient(
            rect.left, rect.top + h * 0.55f, rect.left, rect.bottom,
            intArrayOf(Color.argb(0, 2, 6, 28), Color.argb(78, 2, 6, 28)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, r, r, depth)
        depth.shader = null

        innerGlow.shader = LinearGradient(
            rect.left, rect.top + h * 0.72f, rect.left, rect.bottom,
            intArrayOf(
                Color.argb(0, Color.red(borderColor), Color.green(borderColor), Color.blue(borderColor)),
                Color.argb(min(255, 56 + sheenAlpha), Color.red(borderColor), Color.green(borderColor), Color.blue(borderColor))
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, r, r, innerGlow)
        innerGlow.shader = null

        val inset = borderWidth * 1.6f
        innerRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
        if (innerRect.width() > 0f && innerRect.height() > 0f) {
            val ir = (r - inset).coerceAtLeast(0f)
            canvas.save()
            canvas.clipRect(rect.left, rect.top, rect.right, rect.top + h * 0.46f)
            bevel.strokeWidth = max(1f, density * 1.1f)
            bevel.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.top + h * 0.46f,
                intArrayOf(
                    Color.argb(min(255, 130 + sheenAlpha * 2), 255, 255, 255),
                    Color.argb(min(110, 40 + sheenAlpha), 255, 255, 255),
                    Color.argb(0, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(innerRect, ir, ir, bevel)
            bevel.shader = null
            canvas.restore()
        }

        stroke.strokeWidth = borderWidth
        stroke.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(
                Color.argb(min(255, borderAlpha + 110), 255, 255, 255),
                Color.argb(min(255, borderAlpha + 36), 255, 255, 255),
                Color.argb(borderAlpha, Color.red(borderColor), Color.green(borderColor), Color.blue(borderColor))
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, r, r, stroke)
        stroke.shader = null
    }

    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.isEmpty) {
            outline.setEmpty()
            return
        }
        val r = min(radius, min(b.width(), b.height()) / 2f)
        outline.setRoundRect(b.left, b.top, b.right, b.bottom, r)
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        sheen.alpha = alpha
        glint.alpha = alpha
        depth.alpha = alpha
        innerGlow.alpha = alpha
        bevel.alpha = alpha
        stroke.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter
        sheen.colorFilter = colorFilter
        glint.colorFilter = colorFilter
        depth.colorFilter = colorFilter
        innerGlow.colorFilter = colorFilter
        bevel.colorFilter = colorFilter
        stroke.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
