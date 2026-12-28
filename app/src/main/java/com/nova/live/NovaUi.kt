package com.nova.live

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

object NovaUi {
    val accent: Int get() = Theme.palette.accent
    val accentDeep: Int get() = Theme.palette.accentDeep
    val accentHi: Int get() = Theme.palette.accentHi
    val accentSoft: Int get() = Theme.palette.accentSoft
    val text: Int get() = Theme.palette.text
    val subtext: Int get() = Theme.palette.subtext
    val danger: Int get() = Theme.palette.danger
    val card: Int get() = Theme.palette.card
    val cardHi: Int get() = Theme.palette.cardHi
    val field: Int get() = Theme.palette.field
    val stroke: Int get() = Theme.palette.stroke

    val blue: Int = Color.parseColor("#2563EB")
    val sky: Int = Color.parseColor("#0EA5E9")
    val violet: Int = Color.parseColor("#7C3AED")
    val cyan: Int = Color.parseColor("#06B6D4")
    val pink: Int = Color.parseColor("#EC4899")
    val amber: Int = Color.parseColor("#F59E0B")
    val green: Int = Color.parseColor("#10B981")

    fun dp(ctx: Context, value: Number): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        ctx.resources.displayMetrics
    ).toInt()

    fun sp(ctx: Context, value: Number): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value.toFloat(),
        ctx.resources.displayMetrics
    )

    fun inter(ctx: Context, weight: Int): Typeface = when (weight) {
        700 -> ctx.resources.getFont(R.font.inter_bold)
        600 -> ctx.resources.getFont(R.font.inter_semibold)
        500 -> ctx.resources.getFont(R.font.inter_medium)
        else -> ctx.resources.getFont(R.font.inter_regular)
    }

    fun rounded(ctx: Context, fill: Int, radiusDp: Float, strokeColor: Int = Color.TRANSPARENT, strokeDp: Float = 1f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (Glass.active() && (fill == card || fill == cardHi || fill == field)) {
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                if (fill == field) {
                    colors = intArrayOf(
                        Color.argb(236, 28, 48, 142),
                        Color.argb(242, 11, 20, 68)
                    )
                } else {
                    colors = intArrayOf(
                        Color.argb(240, 48, 82, 205),
                        Color.argb(243, 13, 24, 80)
                    )
                }
                val stroke = if (Color.alpha(strokeColor) > 0) strokeColor else Color.argb(72, 210, 235, 255)
                setStroke(dp(ctx, strokeDp).coerceAtLeast(1), stroke)
            } else {
                setColor(fill)
                if (Color.alpha(strokeColor) > 0) {
                    setStroke(dp(ctx, strokeDp).coerceAtLeast(1), strokeColor)
                }
            }
        }

    fun gradient(ctx: Context, colors: IntArray, radiusDp: Float, orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            this.orientation = orientation
            this.colors = colors
            cornerRadius = dp(ctx, radiusDp).toFloat()
        }

    fun primaryGradient(ctx: Context, radiusDp: Float = 28f): GradientDrawable =
        if (Glass.active()) {
            gradient(
                ctx,
                intArrayOf(
                    Color.parseColor("#22C8F5"),
                    Color.parseColor("#356DFF"),
                    Color.parseColor("#7B4BD8")
                ),
                radiusDp
            )
        } else {
            gradient(ctx, intArrayOf(accent, accentDeep), radiusDp)
        }

    fun cardBg(ctx: Context, radiusDp: Float = 24f, fill: Int = card, strokeColor: Int = Clay.withAlpha(accent, 26)): GradientDrawable =
        rounded(ctx, fill, radiusDp, strokeColor, 1f)

    fun ripple(ctx: Context, content: Drawable, rippleColor: Int = Clay.withAlpha(accent, 60)): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)

    fun clayCard(ctx: Context, radiusDp: Float = 24f, fill: Int = card, strokeColor: Int = Clay.withAlpha(accent, 26), onClick: (() -> Unit)? = null): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = if (onClick != null) ripple(ctx, cardBg(ctx, radiusDp, fill, strokeColor)) else cardBg(ctx, radiusDp, fill, strokeColor)
            elevation = dp(ctx, if (Glass.active()) 4 else 2).toFloat()
            if (onClick != null) setOnClickListener { onClick() }
        }

    fun label(ctx: Context, text: String, sizeSp: Float = 12f, color: Int = accent, weight: Int = 700): TextView =
        TextView(ctx).apply {
            this.text = text
            setTextColor(color)
            textSize = sizeSp
            typeface = inter(ctx, weight)
            letterSpacing = 0.02f
            includeFontPadding = false
        }

    fun primaryButton(ctx: Context, label: String, onClick: () -> Unit, heightDp: Int = 48): TextView =
        TextView(ctx).apply {
            this.text = label
            textSize = 14.5f
            setTextColor(Color.WHITE)
            typeface = inter(ctx, 600)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 18), 0, dp(ctx, 18), 0)
            background = ripple(ctx, primaryGradient(ctx, 26f), Clay.withAlpha(Color.WHITE, 80))
            elevation = dp(ctx, 2).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(ctx, heightDp)
            )
            setOnClickListener { onClick() }
        }

    fun softButton(ctx: Context, label: String, color: Int = accent, onClick: () -> Unit, heightDp: Int = 44): TextView =
        TextView(ctx).apply {
            this.text = label
            textSize = 13.5f
            setTextColor(color)
            typeface = inter(ctx, 600)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 14), 0, dp(ctx, 14), 0)
            background = ripple(
                ctx,
                if (Glass.active()) Glass.soft(ctx, 22f, ripple = false)
                else rounded(ctx, Clay.withAlpha(color, 22), 22f, Clay.withAlpha(color, 60), 1f)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(ctx, heightDp)
            )
            setOnClickListener { onClick() }
        }

    fun chip(ctx: Context, label: String, selected: Boolean = false, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = label
            textSize = 12.5f
            typeface = inter(ctx, 600)
            setTextColor(if (selected) Color.WHITE else this@NovaUi.text)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8))
            background = ripple(
                ctx,
                if (selected) {
                    if (Glass.active()) {
                        gradient(
                            ctx,
                            intArrayOf(
                                Color.parseColor("#22C8F5"),
                                Color.parseColor("#356DFF"),
                                Color.parseColor("#7B4BD8")
                            ),
                            20f
                        )
                    } else {
                        gradient(ctx, intArrayOf(accent, accentDeep), 20f)
                    }
                } else {
                    if (Glass.active()) Glass.pill(ctx, ripple = false)
                    else rounded(ctx, card, 20f, stroke, 1f)
                }
            )
            setOnClickListener { onClick() }
        }

    fun iconView(ctx: Context, name: String, sizeDp: Int = 22, tint: Int = accent): NovaIconView =
        NovaIconView(ctx).apply {
            this.name = name
            this.tint = tint
            layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        }

    fun iconButton(ctx: Context, name: String, sizeDp: Int = 42, tint: Int = accent, bg: Int = card, onClick: () -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            val content = if (Glass.active()) {
                Glass.circle(ctx, sizeDp.toFloat())
            } else {
                rounded(ctx, bg, (sizeDp + 10) / 2f, Clay.withAlpha(accent, 28), 1f)
            }
            background = ripple(ctx, content)
            elevation = dp(ctx, if (Glass.active()) 4 else 1.5f).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
            addView(NovaIconView(ctx).apply {
                this.name = name
                this.tint = tint
                layoutParams = LinearLayout.LayoutParams(dp(ctx, (sizeDp * 0.52f).toInt()), dp(ctx, (sizeDp * 0.52f).toInt()))
            })
            setOnClickListener { onClick() }
        }

    fun hRule(ctx: Context, color: Int = Clay.withAlpha(stroke, 160)): View =
        View(ctx).apply {
            setBackgroundColor(color)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 1))
        }

    fun sectionTitle(ctx: Context, text: String): TextView =
        label(ctx, text.uppercase(), 11.5f, accentSoft, 700).apply {
            letterSpacing = 0.1f
            setPadding(dp(ctx, 4), dp(ctx, 14), dp(ctx, 4), dp(ctx, 8))
        }
}

class NovaBackgroundDrawable(context: Context) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private fun drawPerspectiveFloor(
        canvas: Canvas,
        b: android.graphics.Rect,
        horizonFraction: Float,
        strength: Float
    ) {
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val horizon = b.top + h * horizonFraction
        val bottom = b.bottom.toFloat()
        val vx = b.left + w * 0.5f
        gridPaint.strokeWidth = 1f * density

        gridPaint.color = Color.argb((26f * strength).toInt().coerceIn(0, 255), 150, 205, 255)
        canvas.drawLine(b.left.toFloat(), horizon, b.right.toFloat(), horizon, gridPaint)

        val rows = 9
        for (i in 1..rows) {
            val t = i / rows.toFloat()
            val y = horizon + (bottom - horizon) * (t * t)
            val a = ((8f + 24f * t) * strength).toInt().coerceIn(0, 255)
            gridPaint.color = Color.argb(a, 130, 190, 255)
            canvas.drawLine(b.left.toFloat(), y, b.right.toFloat(), y, gridPaint)
        }

        val cols = 14
        for (i in -cols..cols) {
            val f = i / cols.toFloat()
            val topX = vx + f * w * 0.08f
            val bottomX = vx + f * w * 1.25f
            val a = ((28f - kotlin.math.abs(f) * 18f) * strength).toInt().coerceIn(6, 255)
            gridPaint.color = Color.argb(a, 130, 190, 255)
            canvas.drawLine(topX, horizon, bottomX, bottom, gridPaint)
        }
    }

    override fun draw(canvas: Canvas) {
        try {
            drawBg(canvas)
        } catch (t: Throwable) {
            android.util.Log.e("NovaUi", "bg draw failed", t)
        }
    }

    private fun drawBg(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val p = Theme.palette
        if (p.id == "glass") {
            drawGlassBg(canvas, b)
            return
        }
        val w = b.width().toFloat()
        val h = b.height().toFloat()

        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(), b.left.toFloat(), b.bottom.toFloat(),
            intArrayOf(p.bgTop, p.bg, p.bgEnd),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, paint)

        blob(canvas, b.left + w * 0.88f, b.top + h * 0.14f, w * 0.82f, p.accentHi, if (p.light) 34 else 26)
        blob(canvas, b.left + w * 0.06f, b.top + h * 0.46f, w * 0.72f, p.accent, if (p.light) 20 else 18)
        blob(canvas, b.left + w * 0.55f, b.top + h * 0.86f, w * 0.95f, p.accentDeep, if (p.light) 16 else 15)

        dotPaint.color = Color.argb(if (p.light) 150 else 40, 255, 255, 255)
        val points = floatArrayOf(0.10f, 0.08f, 0.24f, 0.16f, 0.82f, 0.07f, 0.93f, 0.24f, 0.70f, 0.34f, 0.08f, 0.62f, 0.90f, 0.58f, 0.30f, 0.78f, 0.66f, 0.92f, 0.14f, 0.90f)
        var i = 0
        while (i + 1 < points.size) {
            val x = b.left + w * points[i]
            val y = b.top + h * points[i + 1]
            val r = ((i % 4) + 1) * 0.9f * density
            canvas.drawCircle(x, y, r, dotPaint)
            i += 2
        }
        drawPerspectiveFloor(canvas, b, 0.66f, if (p.light) 0.45f else 0.65f)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }

    private fun drawGlassBg(canvas: Canvas, b: android.graphics.Rect) {
        val w = b.width().toFloat()
        val h = b.height().toFloat()

        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(), b.left.toFloat(), b.bottom.toFloat(),
            intArrayOf(
                Color.parseColor("#0A0F2C"),
                Color.parseColor("#0C1650"),
                Color.parseColor("#112A8A"),
                Color.parseColor("#12379F"),
                Color.parseColor("#14359E"),
                Color.parseColor("#0E1D88"),
                Color.parseColor("#0A1466")
            ),
            floatArrayOf(0f, 0.13f, 0.32f, 0.48f, 0.62f, 0.82f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, paint)

        blob(canvas, b.left + w * 0.50f, b.top + h * 0.56f, w * 1.05f, Color.parseColor("#3E63FF"), 54)
        blob(canvas, b.left + w * 0.04f, b.top + h * 0.06f, w * 0.62f, Glass.PURPLE, 40)
        blob(canvas, b.right - w * 0.02f, b.top + h * 0.14f, w * 0.55f, Glass.PINK, 20)
        blob(canvas, b.right - w * 0.06f, b.top + h * 0.86f, w * 0.62f, Glass.CYAN, 24)

        dotPaint.shader = null
        dotPaint.style = Paint.Style.STROKE
        dotPaint.strokeWidth = 1.1f * density
        dotPaint.color = Color.argb(16, 150, 190, 255)
        canvas.save()
        canvas.rotate(-24f, b.left + w * 0.5f, b.top + h * 0.5f)
        val gap = 46f * density
        var gx = b.left - h + gap
        while (gx < b.right + h) {
            canvas.drawLine(gx, b.top - w, gx, b.bottom + w, dotPaint)
            gx += gap
        }
        canvas.restore()

        dotPaint.style = Paint.Style.STROKE
        dotPaint.strokeWidth = 1f * density
        dotPaint.color = Color.argb(26, 120, 175, 255)
        val cx = b.right - w * 0.12f
        val cy = b.top + h * 0.30f
        canvas.drawCircle(cx, cy, w * 0.72f, dotPaint)
        canvas.drawCircle(cx, cy, w * 1.12f, dotPaint)
        canvas.drawCircle(b.left + w * 0.18f, b.top + h * 0.80f, w * 0.55f, dotPaint)
        dotPaint.style = Paint.Style.FILL

        dotPaint.color = Color.argb(60, 210, 235, 255)
        val points = floatArrayOf(0.12f, 0.10f, 0.86f, 0.07f, 0.78f, 0.24f, 0.06f, 0.42f, 0.93f, 0.55f, 0.20f, 0.70f, 0.70f, 0.88f, 0.90f, 0.30f)
        var i = 0
        while (i + 1 < points.size) {
            canvas.drawCircle(b.left + w * points[i], b.top + h * points[i + 1], ((i % 3) + 1) * 0.8f * density, dotPaint)
            i += 2
        }
        drawPerspectiveFloor(canvas, b, 0.60f, 1f)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }

    private fun blob(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int, alpha: Int) {
        paint.shader = RadialGradient(
            cx, cy, radius,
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

class NovaIconView(context: Context) : View(context) {
    var name: String = "sparkles"
        set(value) {
            field = value
            invalidate()
        }
    var tint: Int = NovaUi.accent
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        try {
            drawIcon(canvas)
        } catch (t: Throwable) {
            android.util.Log.e("NovaIcon", "icon draw failed: $name", t)
        }
    }

    private fun drawIcon(canvas: Canvas) {
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        paint.color = tint
        fillPaint.color = tint
        paint.strokeWidth = 1.9f
        canvas.save()
        canvas.translate((width - size) / 2f, (height - size) / 2f)
        canvas.scale(size / 24f, size / 24f)
        when (name) {
            "menu" -> {
                line(canvas, 4f, 7f, 20f, 7f)
                line(canvas, 4f, 12f, 20f, 12f)
                line(canvas, 4f, 17f, 20f, 17f)
            }
            "bell" -> {
                path.reset()
                path.moveTo(12f, 3f)
                path.cubicTo(8.7f, 3f, 6f, 5.7f, 6f, 9f)
                path.lineTo(6f, 14f)
                path.lineTo(4f, 16.5f)
                path.lineTo(20f, 16.5f)
                path.lineTo(18f, 14f)
                path.lineTo(18f, 9f)
                path.cubicTo(18f, 5.7f, 15.3f, 3f, 12f, 3f)
                path.close()
                canvas.drawPath(path, paint)
                line(canvas, 12f, 1.6f, 12f, 3f)
                circle(canvas, 12f, 19.4f, 1.6f, true)
            }
            "sparkles" -> {
                star4(canvas, 10.5f, 11.5f, 6.4f)
                star4(canvas, 18.6f, 5.6f, 2.6f)
                star4(canvas, 18.4f, 17f, 2f)
            }
            "home" -> {
                path.reset()
                path.moveTo(3.5f, 11.5f)
                path.lineTo(12f, 4f)
                path.lineTo(20.5f, 11.5f)
                canvas.drawPath(path, paint)
                path.reset()
                path.moveTo(6f, 10f)
                path.lineTo(6f, 19.5f)
                path.lineTo(18f, 19.5f)
                path.lineTo(18f, 10f)
                canvas.drawPath(path, paint)
                roundRect(canvas, 10.2f, 13.5f, 13.8f, 19.5f, 0.8f, false)
            }
            "scan" -> {
                path.reset()
                path.moveTo(4f, 8.5f); path.lineTo(4f, 4.5f); path.lineTo(8f, 4.5f)
                path.moveTo(16f, 4.5f); path.lineTo(20f, 4.5f); path.lineTo(20f, 8.5f)
                path.moveTo(20f, 15.5f); path.lineTo(20f, 19.5f); path.lineTo(16f, 19.5f)
                path.moveTo(8f, 19.5f); path.lineTo(4f, 19.5f); path.lineTo(4f, 15.5f)
                canvas.drawPath(path, paint)
                line(canvas, 4f, 12f, 20f, 12f)
                circle(canvas, 12f, 12f, 2.2f, true)
            }
            "chat" -> {
                path.reset()
                path.moveTo(5f, 4.5f)
                path.lineTo(19f, 4.5f)
                path.quadTo(21f, 4.5f, 21f, 6.5f)
                path.lineTo(21f, 15f)
                path.quadTo(21f, 17f, 19f, 17f)
                path.lineTo(10.5f, 17f)
                path.lineTo(6f, 20.5f)
                path.lineTo(6f, 17f)
                path.quadTo(3f, 17f, 3f, 15f)
                path.lineTo(3f, 6.5f)
                path.quadTo(3f, 4.5f, 5f, 4.5f)
                path.close()
                canvas.drawPath(path, paint)
                circle(canvas, 8f, 11f, 1.05f, true)
                circle(canvas, 12f, 11f, 1.05f, true)
                circle(canvas, 16f, 11f, 1.05f, true)
            }
            "heart" -> {
                path.reset()
                path.moveTo(12f, 20.2f)
                path.cubicTo(5f, 15.2f, 3f, 12.2f, 3f, 8.7f)
                path.cubicTo(3f, 5.7f, 5.4f, 4f, 7.8f, 4f)
                path.cubicTo(9.6f, 4f, 11.2f, 5f, 12f, 6.4f)
                path.cubicTo(12.8f, 5f, 14.4f, 4f, 16.2f, 4f)
                path.cubicTo(18.6f, 4f, 21f, 5.7f, 21f, 8.7f)
                path.cubicTo(21f, 12.2f, 19f, 15.2f, 12f, 20.2f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            "memory" -> {
                path.reset()
                path.moveTo(12f, 20.2f)
                path.cubicTo(5f, 15.2f, 3f, 12.2f, 3f, 8.7f)
                path.cubicTo(3f, 5.7f, 5.4f, 4f, 7.8f, 4f)
                path.cubicTo(9.6f, 4f, 11.2f, 5f, 12f, 6.4f)
                path.cubicTo(12.8f, 5f, 14.4f, 4f, 16.2f, 4f)
                path.cubicTo(18.6f, 4f, 21f, 5.7f, 21f, 8.7f)
                path.cubicTo(21f, 12.2f, 19f, 15.2f, 12f, 20.2f)
                path.close()
                canvas.drawPath(path, paint)
                star4(canvas, 12f, 11f, 2.6f)
            }
            "mic" -> {
                roundRect(canvas, 9f, 2.5f, 15f, 13.5f, 3f, false)
                path.reset()
                path.moveTo(5.5f, 11f)
                path.cubicTo(5.5f, 14.7f, 8.2f, 17.5f, 12f, 17.5f)
                path.cubicTo(15.8f, 17.5f, 18.5f, 14.7f, 18.5f, 11f)
                canvas.drawPath(path, paint)
                line(canvas, 12f, 17.5f, 12f, 21f)
                line(canvas, 8.2f, 21f, 15.8f, 21f)
            }
            "send" -> {
                path.reset()
                path.moveTo(3.5f, 11.5f)
                path.lineTo(20.5f, 3.5f)
                path.lineTo(15f, 20.5f)
                path.lineTo(11f, 13f)
                path.close()
                canvas.drawPath(path, paint)
                line(canvas, 11f, 13f, 20.5f, 3.5f)
            }
            "smile" -> {
                circle(canvas, 12f, 12f, 8.6f, false)
                circle(canvas, 9f, 10f, 1.05f, true)
                circle(canvas, 15f, 10f, 1.05f, true)
                path.reset()
                path.moveTo(8.2f, 14.2f)
                path.quadTo(12f, 17.8f, 15.8f, 14.2f)
                canvas.drawPath(path, paint)
            }
            "music" -> {
                path.reset()
                path.moveTo(9f, 17.5f)
                path.lineTo(9f, 6f)
                path.lineTo(19f, 4f)
                path.lineTo(19f, 15.5f)
                canvas.drawPath(path, paint)
                circle(canvas, 6.4f, 17.5f, 2.6f, false)
                circle(canvas, 16.4f, 15.5f, 2.6f, false)
            }
            "study" -> {
                path.reset()
                path.moveTo(12f, 6.4f)
                path.cubicTo(9.8f, 4.8f, 6.6f, 4.8f, 4f, 5.8f)
                path.lineTo(4f, 19f)
                path.cubicTo(6.6f, 18f, 9.8f, 18f, 12f, 19.6f)
                path.cubicTo(14.2f, 18f, 17.4f, 18f, 20f, 19f)
                path.lineTo(20f, 5.8f)
                path.cubicTo(17.4f, 4.8f, 14.2f, 4.8f, 12f, 6.4f)
                path.close()
                canvas.drawPath(path, paint)
                line(canvas, 12f, 6.4f, 12f, 19.6f)
            }
            "sketch" -> {
                path.reset()
                path.moveTo(4f, 20f)
                path.lineTo(8.6f, 18.9f)
                path.lineTo(20.4f, 7.1f)
                path.lineTo(16.9f, 3.6f)
                path.lineTo(5.1f, 15.4f)
                path.close()
                canvas.drawPath(path, paint)
                line(canvas, 14.4f, 6.1f, 17.9f, 9.6f)
                line(canvas, 4.6f, 19.4f, 8.2f, 18.4f)
            }
            "weather_sun" -> {
                circle(canvas, 12f, 12f, 4.2f, false)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    line(canvas, 12f + cos(a).toFloat() * 7f, 12f + sin(a).toFloat() * 7f, 12f + cos(a).toFloat() * 9.4f, 12f + sin(a).toFloat() * 9.4f)
                }
            }
            "weather_cloud" -> cloud(canvas, 12f, 13.5f, 1f)
            "weather_rain" -> {
                cloud(canvas, 12f, 11f, 0.86f)
                line(canvas, 8.5f, 17f, 7.6f, 20f)
                line(canvas, 12.5f, 17f, 11.6f, 20f)
                line(canvas, 16.5f, 17f, 15.6f, 20f)
            }
            "weather_snow" -> {
                cloud(canvas, 12f, 11f, 0.86f)
                circle(canvas, 8f, 19f, 1.15f, true)
                circle(canvas, 12f, 20.5f, 1.15f, true)
                circle(canvas, 16f, 19f, 1.15f, true)
            }
            "weather_storm" -> {
                cloud(canvas, 12f, 10.5f, 0.86f)
                path.reset()
                path.moveTo(12.5f, 14.5f); path.lineTo(9.4f, 19f); path.lineTo(12f, 19f); path.lineTo(10.6f, 23f)
                path.lineTo(15.4f, 17.6f); path.lineTo(12.6f, 17.6f); path.lineTo(14.4f, 14.5f)
                canvas.drawPath(path, fillPaint)
            }
            "weather_fog" -> {
                cloud(canvas, 12f, 10.5f, 0.86f)
                line(canvas, 5.5f, 17.5f, 18.5f, 17.5f)
                line(canvas, 7.5f, 20.5f, 16.5f, 20.5f)
            }
            "calendar" -> {
                roundRect(canvas, 4f, 5.5f, 20f, 20f, 2.6f, false)
                line(canvas, 4f, 10f, 20f, 10f)
                line(canvas, 8f, 3f, 8f, 7f)
                line(canvas, 16f, 3f, 16f, 7f)
                circle(canvas, 8f, 14f, 1f, true)
                circle(canvas, 12f, 14f, 1f, true)
                circle(canvas, 16f, 14f, 1f, true)
                circle(canvas, 8f, 17.2f, 1f, true)
                circle(canvas, 12f, 17.2f, 1f, true)
            }
            "back" -> {
                line(canvas, 14.5f, 5f, 7.5f, 12f)
                line(canvas, 7.5f, 12f, 14.5f, 19f)
            }
            "chevron" -> {
                line(canvas, 9.5f, 5f, 16.5f, 12f)
                line(canvas, 16.5f, 12f, 9.5f, 19f)
            }
            "close" -> {
                line(canvas, 6f, 6f, 18f, 18f)
                line(canvas, 18f, 6f, 6f, 18f)
            }
            "settings" -> {
                line(canvas, 4f, 6.5f, 20f, 6.5f)
                circle(canvas, 9f, 6.5f, 2.3f, false)
                line(canvas, 4f, 12f, 20f, 12f)
                circle(canvas, 15.5f, 12f, 2.3f, false)
                line(canvas, 4f, 17.5f, 20f, 17.5f)
                circle(canvas, 8f, 17.5f, 2.3f, false)
            }
            "palette" -> {
                path.reset()
                path.moveTo(12f, 3f)
                path.cubicTo(6.5f, 3f, 3f, 7f, 3f, 12.4f)
                path.cubicTo(3f, 17.4f, 7f, 21f, 12f, 21f)
                path.cubicTo(14.4f, 21f, 15.4f, 19.5f, 14.9f, 17.6f)
                path.cubicTo(14.4f, 16f, 15.5f, 15f, 17f, 15f)
                path.lineTo(19f, 15f)
                path.cubicTo(20.8f, 15f, 21.6f, 13.7f, 21.4f, 12.2f)
                path.cubicTo(20.7f, 6.8f, 16.8f, 3f, 12f, 3f)
                path.close()
                canvas.drawPath(path, paint)
                circle(canvas, 7.6f, 10f, 1.15f, true)
                circle(canvas, 10.6f, 7.2f, 1.15f, true)
                circle(canvas, 14.6f, 7.6f, 1.15f, true)
                circle(canvas, 17.2f, 10.4f, 1.15f, true)
                circle(canvas, 7.9f, 15f, 1.5f, false)
            }
            "phone" -> {
                path.reset()
                path.moveTo(6.4f, 3.4f)
                path.lineTo(9.4f, 3.6f)
                path.lineTo(11f, 8.1f)
                path.lineTo(8.8f, 9.5f)
                path.cubicTo(9.8f, 11.9f, 12.1f, 14.2f, 14.5f, 15.2f)
                path.lineTo(15.9f, 13f)
                path.lineTo(20.4f, 14.6f)
                path.lineTo(20.5f, 17.6f)
                path.cubicTo(20.5f, 19.3f, 19f, 20.6f, 17.3f, 20.3f)
                path.cubicTo(9.9f, 19.2f, 4.8f, 14.1f, 3.7f, 6.7f)
                path.cubicTo(3.4f, 5f, 4.7f, 3.5f, 6.4f, 3.4f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            "bot" -> {
                roundRect(canvas, 5f, 8f, 19f, 19f, 3f, false)
                line(canvas, 12f, 8f, 12f, 5f)
                circle(canvas, 12f, 3.6f, 1.4f, true)
                circle(canvas, 9.3f, 12.6f, 1.15f, true)
                circle(canvas, 14.7f, 12.6f, 1.15f, true)
                line(canvas, 9.4f, 15.8f, 14.6f, 15.8f)
            }
            "volume" -> {
                path.reset()
                path.moveTo(3.6f, 9.5f); path.lineTo(7.4f, 9.5f); path.lineTo(12f, 5.8f); path.lineTo(12f, 18.2f); path.lineTo(7.4f, 14.5f); path.lineTo(3.6f, 14.5f); path.close()
                canvas.drawPath(path, paint)
                path.reset()
                path.moveTo(15.2f, 8.8f); path.quadTo(17.6f, 12f, 15.2f, 15.2f)
                canvas.drawPath(path, paint)
                path.reset()
                path.moveTo(17.8f, 6.4f); path.quadTo(21.8f, 12f, 17.8f, 17.6f)
                canvas.drawPath(path, paint)
            }
            "globe" -> {
                circle(canvas, 12f, 12f, 8.6f, false)
                path.reset()
                rect.set(8.2f, 3.4f, 15.8f, 20.6f)
                canvas.drawOval(rect, paint)
                line(canvas, 3.4f, 12f, 20.6f, 12f)
                line(canvas, 5f, 7.5f, 19f, 7.5f)
                line(canvas, 5f, 16.5f, 19f, 16.5f)
            }
            "bolt" -> {
                path.reset()
                path.moveTo(13.4f, 2f); path.lineTo(5f, 13.2f); path.lineTo(11f, 13.2f); path.lineTo(10f, 22f)
                path.lineTo(19f, 10.2f); path.lineTo(13f, 10.2f); path.close()
                canvas.drawPath(path, fillPaint)
            }
            "flame" -> {
                path.reset()
                path.moveTo(12.4f, 2f)
                path.cubicTo(12.6f, 5.6f, 17.8f, 8.2f, 17.8f, 13.8f)
                path.cubicTo(17.8f, 17.8f, 15.2f, 21f, 12f, 21f)
                path.cubicTo(8.8f, 21f, 6.2f, 17.8f, 6.2f, 13.8f)
                path.cubicTo(6.2f, 11.2f, 7.6f, 9.2f, 9.2f, 7.4f)
                path.cubicTo(9.4f, 9.2f, 10.2f, 10.4f, 11.2f, 11f)
                path.cubicTo(11.4f, 7.8f, 11.8f, 4.6f, 12.4f, 2f)
                path.close()
                canvas.drawPath(path, fillPaint)
                path.reset()
                path.moveTo(12f, 13.2f)
                path.cubicTo(13.4f, 14.6f, 14.2f, 15.8f, 14.2f, 17f)
                path.cubicTo(14.2f, 18.4f, 13.2f, 19.4f, 12f, 19.4f)
                path.cubicTo(10.8f, 19.4f, 9.8f, 18.4f, 9.8f, 17f)
                path.cubicTo(9.8f, 15.8f, 10.6f, 14.6f, 12f, 13.2f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            "droplet" -> {
                path.reset()
                path.moveTo(12f, 2.8f)
                path.cubicTo(9.2f, 7.2f, 6f, 11.2f, 6f, 14.8f)
                path.cubicTo(6f, 18.2f, 8.7f, 21f, 12f, 21f)
                path.cubicTo(15.3f, 21f, 18f, 18.2f, 18f, 14.8f)
                path.cubicTo(18f, 11.2f, 14.8f, 7.2f, 12f, 2.8f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            "shield" -> {
                path.reset()
                path.moveTo(12f, 3f); path.lineTo(19f, 5.8f); path.lineTo(19f, 11f)
                path.cubicTo(19f, 15.4f, 16.2f, 19f, 12f, 21f)
                path.cubicTo(7.8f, 19f, 5f, 15.4f, 5f, 11f)
                path.lineTo(5f, 5.8f)
                path.close()
                canvas.drawPath(path, paint)
                line(canvas, 8.6f, 12f, 11.2f, 14.6f)
                line(canvas, 11.2f, 14.6f, 15.6f, 9.4f)
            }
            "plus" -> {
                line(canvas, 12f, 5f, 12f, 19f)
                line(canvas, 5f, 12f, 19f, 12f)
            }
            "trash" -> {
                line(canvas, 4.5f, 7f, 19.5f, 7f)
                line(canvas, 9.5f, 4f, 14.5f, 4f)
                path.reset()
                path.moveTo(6.5f, 7f); path.lineTo(7.5f, 20f); path.lineTo(16.5f, 20f); path.lineTo(17.5f, 7f)
                canvas.drawPath(path, paint)
                line(canvas, 10.2f, 10.5f, 10.6f, 16.5f)
                line(canvas, 13.8f, 10.5f, 13.4f, 16.5f)
            }
            "check" -> {
                line(canvas, 5f, 12.5f, 10f, 17.5f)
                line(canvas, 10f, 17.5f, 19f, 7f)
            }
            "camera" -> {
                roundRect(canvas, 4f, 7f, 20f, 19.5f, 2.8f, false)
                path.reset()
                path.moveTo(8f, 7f); path.lineTo(9.6f, 4.4f); path.lineTo(14.4f, 4.4f); path.lineTo(16f, 7f)
                canvas.drawPath(path, paint)
                circle(canvas, 12f, 13.2f, 3.5f, false)
            }
            "flip" -> {
                path.reset()
                path.moveTo(4f, 12f); path.cubicTo(4f, 7.4f, 7.6f, 4f, 12f, 4f)
                path.cubicTo(15.2f, 4f, 17.8f, 5.7f, 19.2f, 8.4f)
                canvas.drawPath(path, paint)
                line(canvas, 19.4f, 4.6f, 19.2f, 8.6f); line(canvas, 19.2f, 8.6f, 15.2f, 8.2f)
                path.reset()
                path.moveTo(20f, 12f); path.cubicTo(20f, 16.6f, 16.4f, 20f, 12f, 20f)
                path.cubicTo(8.8f, 20f, 6.2f, 18.3f, 4.8f, 15.6f)
                canvas.drawPath(path, paint)
                line(canvas, 4.6f, 19.4f, 4.8f, 15.4f); line(canvas, 4.8f, 15.4f, 8.8f, 15.8f)
            }
            "history" -> {
                circle(canvas, 12f, 12f, 8.6f, false)
                line(canvas, 12f, 6.8f, 12f, 12.2f)
                line(canvas, 12f, 12.2f, 16f, 14.4f)
            }
            "user" -> {
                circle(canvas, 12f, 8f, 3.8f, false)
                path.reset()
                path.moveTo(4.5f, 20.5f); path.cubicTo(4.5f, 16f, 7.6f, 13.6f, 12f, 13.6f)
                path.cubicTo(16.4f, 13.6f, 19.5f, 16f, 19.5f, 20.5f)
                canvas.drawPath(path, paint)
            }
            "key" -> {
                circle(canvas, 8f, 15.5f, 3.6f, false)
                line(canvas, 10.6f, 12.9f, 19.4f, 4.1f)
                line(canvas, 15.4f, 8.1f, 18f, 10.7f)
                line(canvas, 12.6f, 10.9f, 14.8f, 13.1f)
            }
            "download" -> {
                line(canvas, 12f, 4f, 12f, 15.5f)
                line(canvas, 7.5f, 11f, 12f, 15.5f)
                line(canvas, 16.5f, 11f, 12f, 15.5f)
                line(canvas, 5f, 20f, 19f, 20f)
            }
            "upload" -> {
                line(canvas, 12f, 16f, 12f, 4.5f)
                line(canvas, 7.5f, 9f, 12f, 4.5f)
                line(canvas, 16.5f, 9f, 12f, 4.5f)
                line(canvas, 5f, 20f, 19f, 20f)
            }
            "info" -> {
                circle(canvas, 12f, 12f, 8.6f, false)
                line(canvas, 12f, 10.8f, 12f, 16.4f)
                circle(canvas, 12f, 7.8f, 1.05f, true)
            }
            "stop" -> {
                roundRect(canvas, 6f, 6f, 18f, 18f, 2.6f, true)
            }
            "lock" -> {
                roundRect(canvas, 5f, 10.5f, 19f, 20f, 3f, false)
                path.reset()
                path.moveTo(8f, 10.5f); path.lineTo(8f, 8f)
                path.cubicTo(8f, 5.4f, 9.8f, 4f, 12f, 4f)
                path.cubicTo(14.2f, 4f, 16f, 5.4f, 16f, 8f)
                path.lineTo(16f, 10.5f)
                canvas.drawPath(path, paint)
                circle(canvas, 12f, 15f, 1.3f, true)
            }
            "moon" -> {
                path.reset()
                path.moveTo(20f, 14.6f)
                path.cubicTo(18.4f, 17.9f, 15f, 20f, 11.4f, 19.2f)
                path.cubicTo(7f, 18.2f, 4f, 14f, 4.5f, 9.6f)
                path.cubicTo(4.9f, 6.2f, 7.8f, 3.4f, 11.2f, 3.1f)
                path.cubicTo(8.6f, 5.6f, 8.3f, 9.6f, 10.4f, 12.5f)
                path.cubicTo(12.2f, 15.2f, 16f, 16.3f, 20f, 14.6f)
                path.close()
                canvas.drawPath(path, paint)
            }
            "search" -> {
                circle(canvas, 10.6f, 10.6f, 6.4f, false)
                line(canvas, 15.4f, 15.4f, 20.4f, 20.4f)
            }
            "clip" -> {
                path.reset()
                path.moveTo(15.6f, 7f)
                path.lineTo(8.4f, 14.2f)
                path.cubicTo(7f, 15.6f, 7f, 17.8f, 8.4f, 19.2f)
                path.cubicTo(9.8f, 20.6f, 12.1f, 20.6f, 13.5f, 19.2f)
                path.lineTo(19f, 13.4f)
                path.cubicTo(20.9f, 11.4f, 20.8f, 8.2f, 18.8f, 6.3f)
                path.cubicTo(16.9f, 4.5f, 13.9f, 4.7f, 12.1f, 6.6f)
                path.lineTo(5.4f, 13.6f)
                canvas.drawPath(path, paint)
            }
            "accessibility" -> {
                circle(canvas, 12f, 4.8f, 2.1f, true)
                line(canvas, 5.5f, 9.2f, 18.5f, 9.2f)
                line(canvas, 12f, 9.2f, 12f, 14.6f)
                line(canvas, 12f, 14.6f, 8.2f, 20.4f)
                line(canvas, 12f, 14.6f, 15.8f, 20.4f)
            }
            else -> {
                circle(canvas, 12f, 12f, 8.4f, false)
                line(canvas, 12f, 8f, 12f, 16f)
            }
        }
        canvas.restore()
    }

    private fun line(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) {
        canvas.drawLine(x1, y1, x2, y2, paint)
    }

    private fun circle(canvas: Canvas, cx: Float, cy: Float, r: Float, fill: Boolean) {
        canvas.drawCircle(cx, cy, r, if (fill) fillPaint else paint)
    }

    private fun star4(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        path.reset()
        val k = r * 0.34f
        path.moveTo(cx, cy - r)
        path.quadTo(cx + k, cy - k, cx + r, cy)
        path.quadTo(cx + k, cy + k, cx, cy + r)
        path.quadTo(cx - k, cy + k, cx - r, cy)
        path.quadTo(cx - k, cy - k, cx, cy - r)
        path.close()
        canvas.drawPath(path, fillPaint)
    }

    private fun roundRect(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float, fill: Boolean) {
        rect.set(l, t, r, b)
        canvas.drawRoundRect(rect, rad, rad, if (fill) fillPaint else paint)
    }

    private fun cloud(canvas: Canvas, cx: Float, cy: Float, scale: Float) {
        path.reset()
        val s = scale
        path.moveTo(cx - 6.5f * s, cy + 4.2f * s)
        path.lineTo(cx + 5.2f * s, cy + 4.2f * s)
        path.cubicTo(cx + 8f * s, cy + 4.2f * s, cx + 9f * s, cy + 2.4f * s, cx + 9f * s, cy + 0.8f * s)
        path.cubicTo(cx + 9f * s, cy - 1.4f * s, cx + 7.4f * s, cy - 2.8f * s, cx + 5.4f * s, cy - 2.8f * s)
        path.cubicTo(cx + 5f * s, cy - 5.6f * s, cx + 2.7f * s, cy - 7.2f * s, cx, cy - 7.2f * s)
        path.cubicTo(cx - 2.7f * s, cy - 7.2f * s, cx - 4.6f * s, cy - 5.4f * s, cx - 5.2f * s, cy - 3.2f * s)
        path.cubicTo(cx - 7.4f * s, cy - 3f * s, cx - 9f * s, cy - 1.4f * s, cx - 9f * s, cy + 0.8f * s)
        path.cubicTo(cx - 9f * s, cy + 2.8f * s, cx - 8f * s, cy + 4.2f * s, cx - 6.5f * s, cy + 4.2f * s)
        path.close()
        canvas.drawPath(path, paint)
    }
}
