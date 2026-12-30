package com.nova.live

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

class AnimeAvatarView(context: Context) : View(context) {

    enum class State { IDLE, CONNECTING, LISTENING, THINKING, SPEAKING, ERROR }

    @Volatile
    var micLevel: Float = 0f

    @Volatile
    var voiceLevel: Float = 0f

    @Volatile
    var mood: String = "calm"
        set(value) {
            val v = value.lowercase(Locale.US)
            if (field == v) return
            field = v
            invalidate()
        }

    @Volatile
    var persona: String = Prefs.DEFAULT_PERSONA
        set(value) {
            val v = value.lowercase(Locale.US)
            if (field == v) return
            field = v
            invalidate()
        }

    var state: OrbView.State = OrbView.State.IDLE
        set(value) {
            field = value
            invalidate()
        }

    data class Style(
        val outfit: Int,
        val outfitDark: Int,
        val shirt: Int,
        val hair: Int,
        val hairDark: Int,
        val hairShine: Int,
        val eye: Int,
        val eyeLight: Int,
        val eyeDeep: Int,
        val bgTop: Int,
        val bgBottom: Int,
        val night: Boolean
    )

    private var style: Style = styleFor(context)
    var forceLightBackground: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                reloadStyle()
            }
        }

    var heroAsset: String? = null
        set(value) {
            field = value
            heroBitmap = if (value.isNullOrBlank()) null else try {
                context.assets.open(value).use { BitmapFactory.decodeStream(it) }
            } catch (t: Throwable) {
                android.util.Log.e("NovaAvatar", "hero asset load failed: $value", t)
                null
            }
            heroMouthNeutral = try {
                context.assets.open("avatar/hero_mouth_neutral.png").use { BitmapFactory.decodeStream(it) }
            } catch (t: Throwable) {
                null
            }
            heroLidL = sampleLidColor(heroBitmap, HERO_EYE_L, Color.parseColor("#C68A7E"))
            heroLidR = sampleLidColor(heroBitmap, HERO_EYE_R, Color.parseColor("#D9A08F"))
            heroSkinColor = sampleBoxColor(heroBitmap, 385f, 750f, 400f, 770f, Color.parseColor("#C58875"))
            heroSleeveColor = sampleBoxColor(heroBitmap, 440f, 450f, 470f, 480f, Color.parseColor("#527AD6"))
            invalidate()
        }

    private var heroBitmap: Bitmap? = null
    private var heroMouthNeutral: Bitmap? = null
    private var heroLidL: Int = Color.parseColor("#C68A7E")
    private var heroLidR: Int = Color.parseColor("#D9A08F")
    private var heroSkinColor: Int = Color.parseColor("#C58875")
    private var heroSleeveColor: Int = Color.parseColor("#527AD6")
    @Volatile
    private var waveTapAt = 0L

    fun triggerWave() {
        waveTapAt = SystemClock.uptimeMillis()
        invalidate()
    }
    private var phase = 0f
    private var paused = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iris = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fxFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fxStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val rect = RectF()
    private val rect2 = RectF()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 12000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun reloadStyle() {
        val base = styleFor(context)
        style = if (forceLightBackground && (base.night || base.bgTop == Color.parseColor("#1E2A4A"))) {
            base.copy(
                bgTop = Color.parseColor("#F8FBFF"),
                bgBottom = Color.parseColor("#DCEBFF"),
                night = false
            )
        } else base
        invalidate()
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        if (paused) animator.cancel() else animator.start()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!paused) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        try {
            if (persona == UltronCore.PERSONA_ID) {
                drawUltronOrb(canvas)
                return
            }
            val hero = heroBitmap
            if (hero != null) drawHero(canvas, hero) else drawAvatar(canvas)
        } catch (t: Throwable) {
            android.util.Log.e("NovaAvatar", "anime avatar draw failed", t)
        }
    }

    private fun drawUltronOrb(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val now = SystemClock.uptimeMillis() / 1000.0
        val t = now.toFloat()
        val cx = w / 2f
        val cy = h * 0.50f
        val level = when (state) {
            OrbView.State.LISTENING -> micLevel
            OrbView.State.SPEAKING -> voiceLevel
            else -> 0f
        }.coerceIn(0f, 1f)
        val accent = Theme.orbAccent()
        val deep = Theme.orbDeep()
        val base = min(w, h) * 0.27f
        val pulse = 1f + 0.035f * sin(t * 2.4f) + level * 0.05f

        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        val haloR = base * (3.0f + level * 0.5f)
        p.shader = RadialGradient(
            cx, cy, haloR,
            intArrayOf(
                Clay.withAlpha(accent, 110),
                Clay.withAlpha(accent, 42),
                Clay.withAlpha(deep, 16),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.35f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, haloR, p)
        p.shader = null

        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        for (i in 0 until 3) {
            val rr = base * (1.42f + i * 0.26f)
            val tilt = 0.28f + i * 0.2f
            val spin = t * (0.45f + i * 0.22f) * (if (i % 2 == 0) 1f else -1f) * 57.3f
            p.strokeWidth = maxOf(1.6f, base * 0.035f)
            p.color = Clay.withAlpha(if (i == 1) deep else accent, (150 - i * 28).coerceAtLeast(50))
            canvas.save()
            canvas.rotate(spin % 360f, cx, cy)
            canvas.scale(1f, tilt, cx, cy)
            canvas.drawCircle(cx, cy, rr, p)
            canvas.restore()
        }

        val coreR = base * pulse
        val core = Paint(Paint.ANTI_ALIAS_FLAG)
        core.style = Paint.Style.FILL
        core.shader = RadialGradient(
            cx - coreR * 0.28f, cy - coreR * 0.32f, coreR * 1.35f,
            intArrayOf(
                Color.parseColor("#FFF4F4"),
                clayMix(accent, Color.WHITE, 0.45f),
                accent,
                deep,
                Color.parseColor("#1A0204")
            ),
            floatArrayOf(0f, 0.18f, 0.48f, 0.82f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreR, core)
        core.shader = null

        val rim = Paint(Paint.ANTI_ALIAS_FLAG)
        rim.style = Paint.Style.STROKE
        rim.strokeWidth = maxOf(1.4f, base * 0.03f)
        rim.color = Clay.withAlpha(Color.parseColor("#FFD7D7"), 120)
        canvas.drawCircle(cx, cy, coreR * 0.96f, rim)

        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        dot.style = Paint.Style.FILL
        dot.color = Color.parseColor("#FFECEC")
        for (i in 0 until 3) {
            val rr = base * (1.42f + i * 0.26f)
            val tilt = 0.28f + i * 0.2f
            val a = t * (0.8f + i * 0.25f) * (if (i % 2 == 0) 1f else -1f) + i * 2.1f
            val ex = cx + cos(a) * rr
            val ey = cy + sin(a) * rr * tilt
            dot.color = Clay.withAlpha(if (i == 1) Color.parseColor("#FFD0D0") else accent, 230)
            canvas.drawCircle(ex, ey, base * (0.085f + 0.02f * sin(t * 3f + i)), dot)
        }

        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#FF5A5A")
        p.alpha = 60
        canvas.drawCircle(cx, cy + base * 0.22f, base * 0.42f, p)
    }

    private fun clayMix(a: Int, b: Int, f: Float): Int {
        val t = f.coerceIn(0f, 1f)
        val ia = Color.argb(
            (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t).toInt(),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
        )
        return ia
    }

    private fun drawHero(canvas: Canvas, bmp: Bitmap) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val now = SystemClock.uptimeMillis() / 1000.0
        val t = ((now % 10.0) / 10.0).toFloat()
        val cx = w / 2f
        val cy = h * 0.52f
        val level = when (state) {
            OrbView.State.LISTENING -> micLevel
            OrbView.State.SPEAKING -> voiceLevel
            else -> 0f
        }.coerceIn(0f, 1f)
        val breathe = 0.5f + 0.5f * sin((now * 1.3).toFloat() * 2f * PI.toFloat())

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val glowR = min(w, h) * (0.56f + 0.04f * breathe + level * 0.07f)
        val glowShift = when (persona) {
            "pro" -> 0.26f
            "rogue" -> 0.62f
            else -> 0f
        }
        val gt = t + glowShift
        glowPaint.shader = RadialGradient(
            cx, cy, glowR,
            intArrayOf(Glass.rgb(gt, 96), Glass.rgb(gt + 0.28f, 52), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowR, glowPaint)
        val gx = w * 0.24f
        val gy = h * 0.36f
        glowPaint.shader = RadialGradient(
            gx, gy, glowR * 0.82f,
            intArrayOf(Glass.rgb(gt + 0.55f, 60), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(gx, gy, glowR * 0.82f, glowPaint)
        glowPaint.shader = null

        val pad = NovaUi.dp(context, 4).toFloat()
        val availW = (w - pad * 2).coerceAtLeast(1f)
        val availH = (h - pad * 2).coerceAtLeast(1f)
        val scale = min(availW / bmp.width, availH / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val bobAmp = NovaUi.dp(context, if (state == OrbView.State.SPEAKING) 4 else 3)
        val bob = sin((now * 1.15 * 2.0 * PI).toFloat()).toFloat() * bobAmp *
            (if (state == OrbView.State.IDLE || state == OrbView.State.SPEAKING) 1f else 0.4f)
        val left = cx - dw / 2f
        val top = (h - dh) / 2f + bob
        val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val dst = RectF(left, top, left + dw, top + dh)
        val fadeH = dh * 0.14f
        val layer = canvas.saveLayer(dst, null)
        canvas.drawBitmap(bmp, null, dst, bp)
        val k = dw / HERO_W
        val moodNorm = mood.lowercase(Locale.US)
        val neutralMouth = state != OrbView.State.SPEAKING &&
            (moodNorm == "sad" || moodNorm == "angry" || moodNorm == "hurt" ||
                moodNorm == "worried" || moodNorm == "tired")
        if (neutralMouth) {
            val patch = heroMouthNeutral
            if (patch != null) {
                canvas.save()
                canvas.translate(left, top)
                canvas.scale(k, k)
                bp.isFilterBitmap = true
                canvas.drawBitmap(
                    patch, null,
                    rectOf(HERO_PATCH_X, HERO_PATCH_Y, HERO_PATCH_X + HERO_PATCH_W, HERO_PATCH_Y + HERO_PATCH_H),
                    bp
                )
                canvas.restore()
            }
        }
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(k, k)
        drawHeroFace(canvas, now, moodNorm, level)
        drawHeroWave(canvas, now)
        canvas.restore()
        val fade = Paint(Paint.ANTI_ALIAS_FLAG)
        fade.shader = LinearGradient(
            0f, top + dh - fadeH, 0f, top + dh,
            intArrayOf(Color.TRANSPARENT, Color.BLACK),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        fade.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        canvas.drawRect(left, top + dh - fadeH, left + dw, top + dh, fade)
        canvas.restoreToCount(layer)
    }

    private fun drawHeroFace(canvas: Canvas, now: Double, m: String, level: Float) {
        val st = state
        val speak = st == OrbView.State.SPEAKING
        val blink = heroBlink(now, m)
        val baseOpen = when (m) {
            "tired" -> 0.46f
            "angry", "hurt" -> 0.80f
            "sad" -> 0.78f
            else -> 1f
        }
        val smileEyes = (m == "happy" || m == "excited") && !speak && heroSmileEyes(now)
        var openL = baseOpen * (1f - blink)
        var openR = openL
        if (!smileEyes && (m == "playful" || m == "affectionate") && st == OrbView.State.IDLE) {
            val wink = heroWink(now)
            if (wink > 0f) openR = min(openR, baseOpen * (1f - wink))
        }
        if (smileEyes) {
            openL = 0f
            openR = 0f
        }
        when (m) {
            "playful", "affectionate" -> {
                heroBlush(canvas, 402f, 205f, 12f, 7f, 13f, 60)
                heroBlush(canvas, 449f, 190f, 14f, 8f, 15f, 70)
            }
            "happy", "excited" -> {
                heroBlush(canvas, 402f, 205f, 11.5f, 6.5f, 13f, 45)
                heroBlush(canvas, 449f, 190f, 13.5f, 7.5f, 15f, 55)
            }
        }
        if (!speak) {
            when (m) {
                "angry" -> {
                    heroBrows(canvas, "angry")
                    heroMoodMouth(canvas, "angry")
                }
                "hurt" -> {
                    heroBrows(canvas, "angry")
                    heroMoodMouth(canvas, "hurt")
                }
                "sad" -> {
                    heroBrows(canvas, "sad")
                    heroMoodMouth(canvas, "sad")
                }
                "worried" -> {
                    heroBrows(canvas, "worried")
                    heroMoodMouth(canvas, "worried")
                }
                "tired" -> heroMoodMouth(canvas, "tired")
            }
        }
        heroEye(canvas, HERO_EYE_L, openL, heroLidL, smileEyes, -1f)
        heroEye(canvas, HERO_EYE_R, openR, heroLidR, smileEyes, 1f)
        if (speak) {
            val base = if (voiceLevel > 0.04f) voiceLevel else 0.30f + 0.16f * sin(now * 13.0).toFloat()
            val open = (base * (0.82f + 0.18f * sin(now * 21.0).toFloat())).coerceIn(0.08f, 1f)
            heroSpeakingMouth(canvas, open)
        } else if (st == OrbView.State.LISTENING) {
            heroSpeakingMouth(canvas, 0.16f)
        }
        when (m) {
            "angry" -> heroAngerMark(canvas, 480f, 136f, 8.5f, Color.argb(235, 255, 86, 86), now)
            "hurt" -> heroAngerMark(canvas, 480f, 134f, 6f, Color.argb(190, 255, 120, 120), now)
            "sad" -> heroTear(canvas, 401f, 197f + 1.5f * sin(now * 1.4).toFloat(), 5.5f)
            "worried" -> heroSweat(canvas, 475f, 154f, 7f, now)
            "tired" -> heroZzz(canvas, now)
        }
        if ((m == "happy" || m == "excited") && !speak) heroSparkles(canvas, now)
        if (m == "affectionate" || (m == "happy" && !speak)) heroHearts(canvas, now)
    }

    private fun heroBlink(now: Double, m: String): Float {
        val period = 4.3 + 0.5 * sin(now * 0.21)
        val t = ((now + 0.8) % period).toFloat()
        val dur = if (m == "tired") 0.32f else 0.17f
        if (t > dur) return 0f
        val h = dur / 2f
        return if (t < h) t / h else 1f - (t - h) / h
    }

    private fun heroWink(now: Double): Float {
        val period = 6.4
        val t = ((now + 1.9) % period).toFloat()
        val dur = 0.30f
        if (t > dur) return 0f
        val h = dur / 2f
        return if (t < h) t / h else 1f - (t - h) / h
    }

    private fun heroSmileEyes(now: Double): Boolean {
        val t = (now + 2.3) % 7.8
        return t < 0.70
    }

    private fun tint(color: Int, factor: Float, alpha: Int): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(alpha.coerceIn(0, 255), r, g, b)
    }

    private fun heroEye(
        canvas: Canvas,
        e: FloatArray,
        open: Float,
        lidColor: Int,
        smile: Boolean,
        outer: Float
    ) {
        if (!smile && open >= 0.94f) return
        val rx = e[2]
        val ry = e[3]
        canvas.save()
        canvas.translate(e[0], e[1])
        canvas.rotate(-e[4])
        fxFill.shader = LinearGradient(
            0f, -ry * 1.2f, 0f, ry * 1.2f,
            tint(lidColor, 0.84f, 252), tint(lidColor, 0.98f, 252),
            Shader.TileMode.CLAMP
        )
        if (smile || open < 0.2f) {
            fxFill.maskFilter = BlurMaskFilter(1.6f, BlurMaskFilter.Blur.NORMAL)
            canvas.drawOval(rectOf(-rx * 0.94f, -ry * 1.04f, rx * 0.94f, ry * 1.04f), fxFill)
            fxFill.maskFilter = null
        } else {
            val edge = ry * (1.45f - 2.55f * open)
            path.reset()
            path.addOval(rectOf(-rx * 0.99f, -ry * 1.10f, rx * 0.99f, ry * 1.10f), Path.Direction.CW)
            canvas.save()
            canvas.clipPath(path)
            canvas.drawRect(-rx * 1.3f, -ry * 1.6f, rx * 1.3f, edge + 0.8f, fxFill)
            canvas.restore()
        }
        fxFill.shader = null
        if (smile || open < 0.3f) {
            fxStroke.color = tint(lidColor, 0.72f, 110)
            fxStroke.strokeWidth = 1.0f
            path.reset()
            path.moveTo(-rx * 0.55f, -ry * 0.62f)
            path.quadTo(0f, -ry * 0.86f, rx * 0.55f, -ry * 0.62f)
            canvas.drawPath(path, fxStroke)
        }
        fxStroke.color = Color.parseColor("#241216")
        fxStroke.strokeWidth = 2.15f
        path.reset()
        val yEnd: Float
        if (smile) {
            path.moveTo(-rx * 0.80f, ry * 0.34f)
            path.quadTo(0f, -ry * 0.52f, rx * 0.80f, ry * 0.34f)
            yEnd = ry * 0.34f
        } else if (open < 0.2f) {
            path.moveTo(-rx * 0.82f, ry * 0.12f)
            path.quadTo(0f, ry * 0.64f, rx * 0.82f, ry * 0.20f)
            yEnd = ry * 0.17f
        } else {
            val edge = ry * (1.45f - 2.55f * open)
            path.moveTo(-rx * 0.85f, edge - ry * 0.12f)
            path.quadTo(0f, edge + ry * 0.30f, rx * 0.85f, edge - ry * 0.12f)
            yEnd = edge - ry * 0.08f
        }
        canvas.drawPath(path, fxStroke)
        fxStroke.strokeWidth = 1.5f
        path.reset()
        path.moveTo(outer * rx * 0.80f, yEnd)
        path.lineTo(outer * rx * 1.05f, yEnd - ry * 0.25f)
        canvas.drawPath(path, fxStroke)
        canvas.restore()
    }

    private fun heroSpeakingMouth(canvas: Canvas, openF: Float) {
        val rx = HERO_MOUTH[2]
        val ry = HERO_MOUTH[3]
        val open = openF.coerceIn(0f, 1f)
        val oh = ry * (0.24f + 0.62f * open)
        val ox = rx * 0.76f
        val ccy = ry * 0.10f
        canvas.save()
        canvas.translate(HERO_MOUTH[0], HERO_MOUTH[1])
        canvas.rotate(-HERO_MOUTH[4])
        path.reset()
        path.addOval(rectOf(-ox, ccy - oh, ox, ccy + oh), Path.Direction.CW)
        canvas.save()
        canvas.clipPath(path)
        fxFill.color = Color.parseColor("#541826")
        canvas.drawRect(-ox - 1f, ccy - oh - 1f, ox + 1f, ccy + oh + 1f, fxFill)
        val teethH = maxOf(minOf(oh * 0.34f, 3.1f), 1.8f)
        val t0 = ccy - oh
        fxFill.color = Color.parseColor("#F6F1EB")
        rect.set(-ox * 0.62f, t0 - 2f, ox * 0.62f, t0 + teethH)
        canvas.drawRoundRect(rect, 0.5f, 0.5f, fxFill)
        if (oh > 4.0f) {
            fxStroke.color = Color.parseColor("#D6C4BE")
            fxStroke.strokeWidth = 0.7f
            canvas.drawLine(-ox * 0.62f, t0 + teethH - 0.4f, ox * 0.62f, t0 + teethH - 0.4f, fxStroke)
        }
        fxFill.color = Color.parseColor("#E06A7C")
        canvas.drawOval(
            rectOf(-ox * 0.52f, ccy + oh * 0.06f, ox * 0.52f, ccy + oh * 0.94f),
            fxFill
        )
        canvas.restore()
        canvas.restore()
    }

    private fun heroMoodMouth(canvas: Canvas, kind: String) {
        val rx = HERO_MOUTH[2]
        val ry = HERO_MOUTH[3]
        canvas.save()
        canvas.translate(HERO_MOUTH[0], HERO_MOUTH[1])
        canvas.rotate(-HERO_MOUTH[4])
        when (kind) {
            "sad", "worried" -> {
                fxFill.color = Color.argb(215, 208, 104, 114)
                canvas.drawOval(rectOf(-rx * 0.42f, ry * 0.24f, rx * 0.42f, ry * 0.92f), fxFill)
                fxStroke.color = Color.argb(255, 146, 66, 80)
                fxStroke.strokeWidth = 2.1f
                path.reset()
                path.moveTo(-rx * 0.44f, ry * 0.42f)
                path.quadTo(0f, -ry * 0.12f, rx * 0.44f, ry * 0.42f)
                canvas.drawPath(path, fxStroke)
            }
            "angry", "hurt" -> {
                fxFill.color = Color.argb(215, 204, 98, 110)
                canvas.drawOval(rectOf(-rx * 0.30f, ry * 0.28f, rx * 0.30f, ry * 0.84f), fxFill)
                fxStroke.color = Color.argb(255, 142, 62, 76)
                fxStroke.strokeWidth = 2.2f
                path.reset()
                path.moveTo(-rx * 0.30f, ry * 0.34f)
                path.quadTo(0f, ry * 0.12f, rx * 0.30f, ry * 0.34f)
                canvas.drawPath(path, fxStroke)
            }
            "tired" -> {
                fxFill.color = Color.argb(190, 204, 102, 112)
                canvas.drawOval(rectOf(-rx * 0.34f, ry * 0.28f, rx * 0.34f, ry * 0.76f), fxFill)
                fxStroke.color = Color.argb(230, 146, 68, 82)
                fxStroke.strokeWidth = 1.9f
                path.reset()
                path.moveTo(-rx * 0.34f, ry * 0.30f)
                path.quadTo(0f, ry * 0.44f, rx * 0.34f, ry * 0.30f)
                canvas.drawPath(path, fxStroke)
            }
        }
        canvas.restore()
    }

    private fun heroBrows(canvas: Canvas, kind: String) {
        val specs = when (kind) {
            "angry" -> BROW_ANGRY
            "sad" -> BROW_SAD
            else -> BROW_WORRIED
        }
        fxStroke.color = Color.argb(175, 58, 32, 28)
        fxStroke.strokeWidth = 2.9f * (HERO_EYE_L[2] / 19f)
        for (i in 0..1) {
            val e = if (i == 0) HERO_EYE_L else HERO_EYE_R
            val sp = specs[i]
            val sc = e[2] / 19f
            canvas.save()
            canvas.translate(e[0], e[1] - e[3] * 1.62f)
            canvas.rotate(-e[4])
            path.reset()
            path.moveTo(sp[0] * sc, sp[1] * sc)
            path.quadTo(sp[2] * sc, sp[3] * sc, sp[4] * sc, sp[5] * sc)
            canvas.drawPath(path, fxStroke)
            canvas.restore()
        }
    }

    private fun heroBlush(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, ang: Float, alpha: Int) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(-ang)
        canvas.scale(rx, ry)
        fxFill.shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                Color.argb(alpha, 255, 110, 140),
                Color.argb((alpha * 2) / 3, 255, 110, 140),
                Color.argb(0, 255, 110, 140)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(0f, 0f, 1f, fxFill)
        fxFill.shader = null
        canvas.restore()
    }

    private fun heroAngerMark(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, now: Double) {
        val pulse = 1f + 0.09f * sin(now * 7.0).toFloat()
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(pulse, pulse)
        canvas.translate(-x, -y)
        fxStroke.color = color
        fxStroke.strokeWidth = 2.7f
        for (sx in SIGNS) {
            for (sy in SIGNS) {
                path.reset()
                path.moveTo(x + sx * r * 0.95f, y + sy * r * 0.22f)
                path.quadTo(x + sx * r * 0.50f, y + sy * r * 0.48f, x + sx * r * 0.22f, y + sy * r * 0.95f)
                canvas.drawPath(path, fxStroke)
            }
        }
        canvas.restore()
    }

    private fun heroTear(canvas: Canvas, x: Float, y: Float, s: Float) {
        fxFill.color = Color.argb(225, 168, 224, 255)
        canvas.drawOval(rectOf(x - s * 0.48f, y - s * 0.15f, x + s * 0.48f, y + s * 0.85f), fxFill)
        path.reset()
        path.moveTo(x, y - s * 0.85f)
        path.lineTo(x - s * 0.42f, y + s * 0.15f)
        path.lineTo(x + s * 0.42f, y + s * 0.15f)
        path.close()
        canvas.drawPath(path, fxFill)
        fxFill.color = Color.argb(210, 255, 255, 255)
        canvas.drawOval(rectOf(x - s * 0.25f, y + s * 0.15f, x - s * 0.02f, y + s * 0.42f), fxFill)
    }

    private fun heroSweat(canvas: Canvas, x: Float, y: Float, s: Float, now: Double) {
        val p = ((now * 0.45) % 1.0).toFloat()
        val a = (sin(p * PI).toFloat().coerceIn(0f, 1f) * 225f).toInt()
        if (a < 10) return
        val sy = y + p * 10f
        fxFill.color = Color.argb(a, 190, 230, 255)
        canvas.drawOval(rectOf(x - s * 0.42f, sy - s * 0.05f, x + s * 0.42f, sy + s * 0.85f), fxFill)
        path.reset()
        path.moveTo(x, sy - s * 0.75f)
        path.lineTo(x - s * 0.36f, sy + s * 0.20f)
        path.lineTo(x + s * 0.36f, sy + s * 0.20f)
        path.close()
        canvas.drawPath(path, fxFill)
        fxFill.color = Color.argb((a * 93) / 100, 255, 255, 255)
        canvas.drawOval(rectOf(x - s * 0.20f, sy + s * 0.18f, x - s * 0.02f, sy + s * 0.40f), fxFill)
    }

    private fun heroZzz(canvas: Canvas, now: Double) {
        fxStroke.strokeWidth = 2.2f
        for (i in ZZZ.indices) {
            val z = ZZZ[i]
            val p = ((now * 0.22 + z[3]) % 1.0).toFloat()
            val a = (sin(p * PI).toFloat().coerceIn(0f, 1f) * 210f).toInt()
            if (a < 10) continue
            fxStroke.color = Color.argb(a, 235, 240, 255)
            val s = z[2]
            val x = z[0] + p * 5f
            val y = z[1] - p * 11f
            path.reset()
            path.moveTo(x - s * 0.5f, y - s * 0.5f)
            path.lineTo(x + s * 0.5f, y - s * 0.5f)
            path.lineTo(x - s * 0.5f, y + s * 0.5f)
            path.lineTo(x + s * 0.5f, y + s * 0.5f)
            canvas.drawPath(path, fxStroke)
        }
    }

    private fun heroSparkles(canvas: Canvas, now: Double) {
        for (i in SPARKLES.indices) {
            val s = SPARKLES[i]
            val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(now * 2.2 + i * 1.7).toFloat())
            fill.color = Color.argb(
                (s[3] * tw).toInt().coerceIn(0, 255),
                (s[4] * 255).toInt(),
                (s[5] * 255).toInt(),
                (s[6] * 255).toInt()
            )
            star4(canvas, s[0], s[1], s[2] * (0.7f + 0.4f * tw))
        }
    }

    private fun heroHearts(canvas: Canvas, now: Double) {
        for (h in HEART_ITEMS) {
            val p = ((now * 0.14 + h[3]) % 1.0).toFloat()
            val a = (sin(p * PI).toFloat().coerceIn(0f, 1f) * 215f).toInt()
            if (a < 8) continue
            fill.color = Color.argb(a, 255, 128, 170)
            heart(
                canvas,
                h[0] + 4f * sin((p * 6.2831853).toFloat()),
                h[1] - p * 34f,
                h[2] * (0.8f + 0.3f * p)
            )
        }
    }

    private fun drawHeroWave(canvas: Canvas, now: Double) {
        val m = mood.lowercase(Locale.US)
        if (m == "sad" || m == "angry" || m == "hurt" || m == "worried" || m == "tired") return
        val st = state
        var env = 0f
        var phase = 0.0
        if (st == OrbView.State.SPEAKING) {
            env = 0.72f + 0.28f * voiceLevel.coerceIn(0f, 1f)
            phase = now * 2.0 * PI * 2.5
        } else if (st == OrbView.State.IDLE) {
            val cyc = (now + 2.6) % 14.0
            if (cyc < 2.3) {
                val p = (cyc / 2.3).toFloat()
                env = sin(p * PI).toFloat().coerceIn(0f, 1f)
                phase = cyc * 2.0 * PI * 2.4
            }
            val tapT = (SystemClock.uptimeMillis() - waveTapAt) / 1000.0
            if (waveTapAt > 0L && tapT in 0.0..2.1) {
                val p = (tapT / 2.1).toFloat()
                val e2 = sin(p * PI).toFloat().coerceIn(0f, 1f)
                if (e2 > env) {
                    env = e2
                    phase = tapT * 2.0 * PI * 2.7
                }
            }
        } else return
        if (env <= 0.01f) return
        val alpha = (env * 255f).toInt().coerceIn(0, 255)
        val waveDeg = sin(phase).toFloat() * 13f
        val px = 586f
        val py = 340f + (1f - env) * 22f
        canvas.save()
        canvas.translate(px, py)
        canvas.rotate(8f + waveDeg)
        val skin = withAlpha(heroSkinColor, alpha)
        val skinShade = withAlpha(tint(heroSkinColor, 0.72f, 255), alpha)
        val sleeve = withAlpha(heroSleeveColor, alpha)
        val sleeveShade = withAlpha(tint(heroSleeveColor, 0.78f, 255), alpha)

        fxFill.color = sleeveShade
        canvas.drawRoundRect(rectOf(-27f, 0f, 29f, 92f), 14f, 14f, fxFill)
        fxFill.color = sleeve
        canvas.drawRoundRect(rectOf(-24f, -2f, 26f, 90f), 13f, 13f, fxFill)

        fxStroke.strokeCap = Paint.Cap.ROUND
        fxStroke.color = skinShade
        fxStroke.strokeWidth = 11.5f
        for (f in HERO_FINGERS) canvas.drawLine(f[0], f[1], f[2], f[3], fxStroke)
        fxStroke.strokeWidth = 12f
        canvas.drawLine(-14f, -20f, -33f, -34f, fxStroke)
        fxFill.color = skinShade
        canvas.drawRoundRect(rectOf(-23f, -52f, 23f, 2f), 17f, 17f, fxFill)

        fxStroke.color = skin
        fxStroke.strokeWidth = 9f
        for (f in HERO_FINGERS) canvas.drawLine(f[0], f[1], f[2], f[3], fxStroke)
        fxStroke.strokeWidth = 9.5f
        canvas.drawLine(-14f, -20f, -33f, -34f, fxStroke)
        fxFill.color = skin
        canvas.drawRoundRect(rectOf(-21f, -50f, 21f, 0f), 16f, 16f, fxFill)

        fxFill.color = sleeveShade
        canvas.drawRoundRect(rectOf(-29f, -6f, 31f, 18f), 10f, 10f, fxFill)
        fxFill.color = sleeve
        canvas.drawRoundRect(rectOf(-26f, -3f, 28f, 15f), 8f, 8f, fxFill)
        canvas.restore()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun sampleBoxColor(
        bmp: Bitmap?,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        fallback: Int
    ): Int {
        if (bmp == null) return fallback
        val kx = bmp.width / HERO_W
        val ky = bmp.height / HERO_H
        val l = (x0 * kx).toInt().coerceIn(0, bmp.width - 1)
        val r = (x1 * kx).toInt().coerceIn(l, bmp.width - 1)
        val t = (y0 * ky).toInt().coerceIn(0, bmp.height - 1)
        val b = (y1 * ky).toInt().coerceIn(t, bmp.height - 1)
        var sr = 0L
        var sg = 0L
        var sb = 0L
        var n = 0
        for (y in t..b) {
            for (x in l..r) {
                val c = bmp.getPixel(x, y)
                if (Color.alpha(c) > 128) {
                    sr += Color.red(c)
                    sg += Color.green(c)
                    sb += Color.blue(c)
                    n++
                }
            }
        }
        if (n == 0) return fallback
        return Color.rgb((sr / n).toInt(), (sg / n).toInt(), (sb / n).toInt())
    }

    private fun sampleLidColor(bmp: Bitmap?, e: FloatArray, fallback: Int): Int {
        if (bmp == null) return fallback
        val kx = bmp.width / HERO_W
        val ky = bmp.height / HERO_H
        val cx = e[0] * kx
        val cy = e[1] * ky
        val rx = e[2] * kx
        val ry = e[3] * ky
        val a = Math.toRadians(e[4].toDouble())
        val ca = cos(a).toFloat()
        val sa = sin(a).toFloat()
        val x0 = maxOf(0, (cx - rx * 1.7f).toInt())
        val x1 = minOf(bmp.width - 1, (cx + rx * 1.7f).toInt())
        val y0 = maxOf(0, (cy - ry * 1.8f).toInt())
        val y1 = minOf(bmp.height - 1, (cy + ry * 1.8f).toInt())
        var sr = 0L
        var sg = 0L
        var sb = 0L
        var n = 0
        for (y in y0..y1) {
            for (x in x0..x1) {
                val dx = x - cx
                val dy = y - cy
                val lx = dx * ca + dy * sa
                val ly = -dx * sa + dy * ca
                val d = hypot((lx / rx).toDouble(), (ly / ry).toDouble()).toFloat()
                if (d in 1.15f..1.55f) {
                    val c = bmp.getPixel(x, y)
                    val r = Color.red(c)
                    val g = Color.green(c)
                    val b = Color.blue(c)
                    if (r > 140 && g > 85 && r >= g - 5 && b > 60) {
                        sr += r
                        sg += g
                        sb += b
                        n++
                    }
                }
            }
        }
        if (n == 0) return fallback
        return Color.rgb((sr / n).toInt(), (sg / n).toInt(), (sb / n).toInt())
    }

    private fun drawAvatar(canvas: Canvas) {
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val now = SystemClock.uptimeMillis() / 1000.0
        val cx = width / 2f
        val cy = height / 2f
        val unit = size / 100f

        canvas.save()
        canvas.translate(cx - size / 2f, cy - size / 2f)
        canvas.scale(unit, unit)

        val r = 47f
        val level = when (state) {
            OrbView.State.LISTENING -> micLevel
            OrbView.State.SPEAKING -> voiceLevel
            else -> 0f
        }.coerceIn(0f, 1f)

        // soft aura behind the frame
        fill.color = Clay.withAlpha(if (style.night) style.eye else NovaUi.accent, (38 + level * 40).toInt())
        canvas.drawCircle(50f, 50f, r + 2.6f + level * 1.2f, fill)

        // clip to circle
        canvas.save()
        path.reset()
        path.addCircle(50f, 50f, r, Path.Direction.CW)
        canvas.clipPath(path)

        // background
        bgPaint.shader = android.graphics.LinearGradient(
            50f, 2f, 50f, 98f,
            intArrayOf(style.bgTop, style.bgBottom), null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, 100f, 100f, bgPaint)
        bgPaint.shader = null

        // clouds
        fill.color = if (style.night) Color.argb(26, 255, 255, 255) else Color.argb(150, 255, 255, 255)
        canvas.drawOval(rectOf(2f, 66f, 36f, 82f), fill)
        canvas.drawOval(rectOf(62f, 8f, 100f, 26f), fill)

        // twinkling sparkles
        val stars = arrayOf(
            floatArrayOf(16f, 18f, 2.4f), floatArrayOf(84f, 26f, 2.0f),
            floatArrayOf(80f, 62f, 2.4f), floatArrayOf(13f, 50f, 1.8f),
            floatArrayOf(70f, 12f, 1.5f), floatArrayOf(28f, 8f, 1.5f)
        )
        for (i in stars.indices) {
            val s = stars[i]
            val tw = 0.45f + 0.55f * (0.5f + 0.5f * sin((now * 1.1 + i * 1.7) * 2.0 * PI).toFloat())
            fill.color = if (style.night) Clay.withAlpha(Color.WHITE, (tw * 200).toInt())
            else Clay.withAlpha(style.eye, (tw * 150).toInt())
            star4(canvas, s[0], s[1], s[2] * (0.7f + 0.3f * tw))
        }

        // --- character ---
        // hood behind neck
        fill.color = style.outfitDark
        canvas.drawOval(rectOf(28f, 58f, 72f, 92f), fill)

        // back hair
        fill.color = style.hairDark
        canvas.drawOval(rectOf(19.5f, 13f, 80.5f, 73f), fill)
        fill.color = style.hair
        canvas.drawOval(rectOf(22f, 15f, 78f, 68f), fill)

        // neck
        fill.color = Color.parseColor("#F7C8AE")
        canvas.drawRoundRect(rectOf(44f, 57f, 56f, 75f), 4.2f, 4.2f, fill)
        fill.color = Color.parseColor("#EFB79C")
        canvas.drawOval(rectOf(44f, 58f, 56f, 66f), fill)

        // body / hoodie
        fill.color = style.outfit
        path.reset()
        path.moveTo(6f, 104f)
        path.cubicTo(6f, 86f, 13f, 78f, 27f, 74f)
        path.lineTo(39f, 69.5f)
        path.lineTo(61f, 69.5f)
        path.lineTo(73f, 74f)
        path.cubicTo(87f, 78f, 94f, 86f, 94f, 104f)
        path.close()
        canvas.drawPath(path, fill)

        // shirt V
        fill.color = style.shirt
        path.reset()
        path.moveTo(40.5f, 69.5f)
        path.lineTo(50f, 89f)
        path.lineTo(59.5f, 69.5f)
        path.close()
        canvas.drawPath(path, fill)

        // hood collar sides
        fill.color = style.outfitDark
        path.reset()
        path.moveTo(33.5f, 67f)
        path.cubicTo(35.5f, 78f, 43f, 84f, 50f, 88f)
        path.cubicTo(45f, 80f, 43f, 73f, 42f, 67f)
        path.close()
        canvas.drawPath(path, fill)
        path.reset()
        path.moveTo(66.5f, 67f)
        path.cubicTo(64.5f, 78f, 57f, 84f, 50f, 88f)
        path.cubicTo(55f, 80f, 57f, 73f, 58f, 67f)
        path.close()
        canvas.drawPath(path, fill)

        // zipper
        stroke.color = style.outfitDark
        stroke.strokeWidth = 1.1f
        canvas.drawLine(50f, 88.5f, 50f, 102f, stroke)
        fill.color = Color.parseColor("#E2E8F0")
        canvas.drawRoundRect(rectOf(48.8f, 92f, 51.2f, 96.5f), 0.9f, 0.9f, fill)

        // hoodie strings
        stroke.color = style.shirt
        stroke.strokeWidth = 1.5f
        canvas.drawLine(43f, 79f, 44f, 93f, stroke)
        canvas.drawLine(57f, 79f, 56f, 93f, stroke)
        fill.color = style.shirt
        canvas.drawCircle(43.5f, 93f, 1.2f, fill)
        canvas.drawCircle(56.5f, 93f, 1.2f, fill)

        // side locks in front of ears
        fill.color = style.hair
        path.reset()
        path.moveTo(27f, 30f)
        path.cubicTo(22.5f, 40f, 21.8f, 54f, 24.5f, 66f)
        path.cubicTo(27.5f, 66.5f, 30f, 63f, 30.4f, 58f)
        path.cubicTo(30.8f, 50f, 30.4f, 40f, 31f, 32f)
        path.close()
        canvas.drawPath(path, fill)
        canvas.save()
        canvas.scale(-1f, 1f, 50f, 0f)
        canvas.drawPath(path, fill)
        canvas.restore()

        // ears
        fill.color = Color.parseColor("#FFD7C2")
        canvas.drawOval(rectOf(26.6f, 41f, 32f, 50f), fill)
        canvas.drawOval(rectOf(68f, 41f, 73.4f, 50f), fill)

        // face
        fill.color = Color.parseColor("#FFE4D2")
        path.reset()
        path.moveTo(50f, 24f)
        path.cubicTo(64f, 24f, 71f, 33f, 71f, 44f)
        path.cubicTo(71f, 54f, 62f, 63.5f, 50f, 63.5f)
        path.cubicTo(38f, 63.5f, 29f, 54f, 29f, 44f)
        path.cubicTo(29f, 33f, 36f, 24f, 50f, 24f)
        path.close()
        canvas.drawPath(path, fill)

        // bangs
        fill.color = style.hair
        path.reset()
        path.moveTo(27.4f, 44f)
        path.cubicTo(25.2f, 31f, 32f, 19.5f, 43f, 18.2f)
        path.cubicTo(47f, 15.2f, 56f, 15.4f, 60.6f, 18.8f)
        path.cubicTo(71f, 21.4f, 75f, 32f, 72.6f, 44f)
        path.cubicTo(71.6f, 39.4f, 69f, 36f, 66.6f, 33.4f)
        path.quadTo(66.4f, 39f, 62.6f, 41.6f)
        path.quadTo(61.6f, 35f, 58.6f, 31.2f)
        path.quadTo(57.4f, 38f, 53.4f, 40.4f)
        path.quadTo(52.2f, 34f, 50f, 29.6f)
        path.quadTo(47.8f, 35.6f, 43.6f, 40.6f)
        path.quadTo(43f, 34.6f, 40.8f, 31f)
        path.quadTo(40f, 38f, 36.4f, 41.6f)
        path.quadTo(34.4f, 36.4f, 32.4f, 34f)
        path.quadTo(31f, 39f, 29.4f, 44f)
        path.close()
        canvas.drawPath(path, fill)

        // hair shine
        stroke.color = Clay.withAlpha(style.hairShine, 120)
        stroke.strokeWidth = 1.9f
        path.reset()
        path.moveTo(35f, 26f)
        path.cubicTo(40f, 21.5f, 46f, 20.4f, 50f, 20.4f)
        path.cubicTo(54f, 20.4f, 60f, 21.5f, 65f, 26f)
        canvas.drawPath(path, stroke)

        // ahoge
        val sway = sin((now * 2.1).toFloat()).toFloat() * 1.4f
        stroke.color = style.hair
        stroke.strokeWidth = 2.1f
        path.reset()
        path.moveTo(49.6f, 16.4f)
        path.cubicTo(47.6f + sway, 11.6f, 52.4f + sway, 9.2f, 55.6f + sway, 11.6f)
        canvas.drawPath(path, stroke)

        // eyebrows
        val sad = state == OrbView.State.ERROR
        stroke.color = style.hairDark
        stroke.strokeWidth = 1.2f
        path.reset()
        if (sad) {
            path.moveTo(36.4f, 38.6f)
            path.quadTo(40.4f, 36.2f, 44.2f, 37f)
        } else {
            path.moveTo(36.4f, 37.6f)
            path.quadTo(40.2f, 35.6f, 44.2f, 37.4f)
        }
        canvas.drawPath(path, stroke)
        path.reset()
        if (sad) {
            path.moveTo(63.6f, 38.6f)
            path.quadTo(59.6f, 36.2f, 55.8f, 37f)
        } else {
            path.moveTo(63.6f, 37.6f)
            path.quadTo(59.8f, 35.6f, 55.8f, 37.4f)
        }
        canvas.drawPath(path, stroke)

        // eyes
        val tSec = now
        val lookX: Float
        val lookY: Float
        val eyeScale: Float
        when (state) {
            OrbView.State.LISTENING -> { lookX = 0f; lookY = -0.4f; eyeScale = 1.05f }
            OrbView.State.THINKING -> { lookX = -0.9f; lookY = -1.1f; eyeScale = 0.97f }
            OrbView.State.SPEAKING -> { lookX = 0f; lookY = 0.2f; eyeScale = 1f }
            OrbView.State.CONNECTING -> { lookX = 0f; lookY = 0.6f; eyeScale = 0.94f }
            OrbView.State.ERROR -> { lookX = 0f; lookY = 1.2f; eyeScale = 0.9f }
            else -> { lookX = 0.3f * sin((tSec * 0.8).toFloat()).toFloat(); lookY = 0.2f; eyeScale = 1f }
        }
        val openL = eyeOpen(tSec)
        val openR = eyeOpen(tSec + 0.02)
        drawEye(canvas, 40.4f, 45.2f, openL, eyeScale, lookX, lookY, false)
        drawEye(canvas, 59.6f, 45.2f, openR, eyeScale, lookX, lookY, true)

        // blush
        fill.color = Color.argb(64, 255, 122, 150)
        canvas.drawOval(rectOf(31.8f, 49.4f, 39.4f, 53.2f), fill)
        canvas.drawOval(rectOf(60.6f, 49.4f, 68.2f, 53.2f), fill)

        // nose
        stroke.color = Color.parseColor("#E8A48F")
        stroke.strokeWidth = 1.1f
        canvas.drawLine(50.6f, 51.2f, 49.6f, 52.6f, stroke)

        // mouth
        drawMouth(canvas, now)

        // floating hearts (subtle)
        val hearts = arrayOf(
            floatArrayOf(17f, 36f, 0f), floatArrayOf(83f, 44f, 0.35f), floatArrayOf(74f, 16f, 0.65f)
        )
        for (i in hearts.indices) {
            val h = hearts[i]
            val p = ((now * 0.09 + h[2]) % 1.0).toFloat()
            val hy = h[1] - p * 14f
            val alpha = (sin(p * PI).toFloat().coerceIn(0f, 1f) * 150).toInt()
            fill.color = Color.argb(alpha, 255, 150, 180)
            heart(canvas, h[0], hy, 2.1f)
        }

        canvas.restore() // end clip

        // frame ring
        stroke.color = Color.WHITE
        stroke.strokeWidth = 4.2f
        canvas.drawCircle(50f, 50f, r + 1.8f, stroke)
        stroke.color = Clay.withAlpha(NovaUi.accent, 110)
        stroke.strokeWidth = 1.2f
        canvas.drawCircle(50f, 50f, r + 4.6f, stroke)
        if (level > 0.04f || state == OrbView.State.LISTENING || state == OrbView.State.THINKING) {
            val pulse = 0.5f + 0.5f * sin((now * 3.2).toFloat()).toFloat()
            stroke.color = Clay.withAlpha(NovaUi.accent, (60 + level * 110).toInt())
            stroke.strokeWidth = 1.8f + level * 2.4f
            canvas.drawCircle(50f, 50f, r + 6.2f + pulse * 1.6f + level * 1.4f, stroke)
        }
        canvas.restore()
    }

    private fun eyeOpen(now: Double): Float {
        val cycle = 4.4
        val t = ((now + 0.35) % cycle)
        return when {
            t < 0.05 -> (1f - (t / 0.05).toFloat() * 0.93f).coerceIn(0.07f, 1f)
            t < 0.10 -> 0.07f
            t < 0.17 -> (0.07f + ((t - 0.10) / 0.07).toFloat() * 0.93f).coerceIn(0.07f, 1f)
            else -> 1f
        }
    }

    private fun drawEye(
        canvas: Canvas,
        ex: Float,
        ey: Float,
        open: Float,
        scale: Float,
        lookX: Float,
        lookY: Float,
        right: Boolean
    ) {
        // sclera + iris (scaled with blink and expression)
        canvas.save()
        canvas.translate(ex, ey)
        canvas.scale(scale, (scale * open).coerceAtLeast(0.06f))
        rect.set(-4.4f, -5.4f, 4.4f, 5.4f)
        fill.color = Color.WHITE
        canvas.drawOval(rect, fill)
        path.reset()
        path.addOval(rect, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(path)
        val lx = lookX
        val ly = lookY
        iris.shader = RadialGradient(
            lx, ly - 1.2f, 6.4f,
            intArrayOf(style.eyeLight, style.eye, style.eyeDeep),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(lx, ly + 0.3f, 4.35f, iris)
        iris.shader = null
        fill.color = Color.parseColor("#1E1B3A")
        canvas.drawOval(rectOf(lx - 1.75f, ly - 1.55f, lx + 1.75f, ly + 2.55f), fill)
        // iris rim
        stroke.color = Clay.withAlpha(style.eyeDeep, 150)
        stroke.strokeWidth = 0.7f
        canvas.drawCircle(lx, ly + 0.3f, 4.25f, stroke)
        // highlights
        fill.color = Color.WHITE
        canvas.drawCircle(lx - 1.7f, ly - 1.8f, 1.45f, fill)
        canvas.drawCircle(lx + 1.8f, ly + 2.3f, 0.7f, fill)
        canvas.restore()
        canvas.restore()

        // upper lash
        canvas.save()
        canvas.translate(ex, ey)
        canvas.scale(scale, (scale * open).coerceAtLeast(0.12f))
        stroke.color = Color.parseColor("#201C33")
        stroke.strokeWidth = 1.65f
        path.reset()
        path.moveTo(-5.2f, -2.2f)
        path.cubicTo(-3.4f, -5.2f, -0.8f, -6.2f, 1.2f, -6.0f)
        path.cubicTo(3.4f, -5.8f, 4.8f, -4.4f, 5.2f, -2.2f)
        canvas.drawPath(path, stroke)
        val dir = if (right) 1f else -1f
        stroke.strokeWidth = 1.35f
        canvas.drawLine(4.6f * dir + 0.4f * dir, -3.6f, 6.4f * dir + 0.4f * dir, -4.9f, stroke)
        canvas.drawLine(3.8f * dir + 0.6f * dir, -4.8f, 5.2f * dir + 0.6f * dir, -6.2f, stroke)
        canvas.restore()

        // closed eyelid line
        if (open < 0.24f) {
            canvas.save()
            canvas.translate(ex, ey)
            stroke.color = Color.parseColor("#201C33")
            stroke.strokeWidth = 1.5f
            path.reset()
            path.moveTo(-4.6f, 0.2f)
            path.quadTo(0f, 2.6f, 4.6f, 0.2f)
            canvas.drawPath(path, stroke)
            canvas.restore()
        }
    }

    private fun drawMouth(canvas: Canvas, now: Double) {
        when (state) {
            OrbView.State.SPEAKING -> {
                val base = if (voiceLevel > 0.03f) voiceLevel else 0.32f + 0.16f * sin((now * 13.0)).toFloat()
                val open = base.coerceIn(0.18f, 1f)
                val top = 54.7f
                val bottom = 56.9f + 2.6f * open
                fill.color = Color.parseColor("#8A3746")
                canvas.drawOval(rectOf(50f - 3.0f, top, 50f + 3.0f, bottom), fill)
                fill.color = Color.parseColor("#F08A9B")
                canvas.drawOval(rectOf(50f - 1.9f, bottom - 1.6f, 50f + 1.9f, bottom - 0.2f), fill)
                if (open > 0.5f) {
                    fill.color = Color.WHITE
                    canvas.drawRoundRect(rectOf(50f - 2.2f, top + 0.1f, 50f + 2.2f, top + 0.8f), 0.35f, 0.35f, fill)
                }
            }
            OrbView.State.LISTENING -> {
                fill.color = Color.parseColor("#B55865")
                canvas.drawOval(rectOf(48.0f, 54.8f, 52.0f, 58.4f), fill)
                fill.color = Color.parseColor("#7E3340")
                canvas.drawOval(rectOf(48.9f, 55.7f, 51.1f, 57.6f), fill)
            }
            OrbView.State.ERROR -> {
                stroke.color = Color.parseColor("#B4545E")
                stroke.strokeWidth = 1.35f
                path.reset()
                path.moveTo(46.4f, 57.6f)
                path.quadTo(50f, 55.2f, 53.6f, 57.6f)
                canvas.drawPath(path, stroke)
            }
            else -> {
                stroke.color = Color.parseColor("#B4545E")
                stroke.strokeWidth = 1.35f
                path.reset()
                path.moveTo(46.2f, 55.2f)
                path.quadTo(50f, 58.2f, 53.8f, 55.2f)
                canvas.drawPath(path, stroke)
            }
        }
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
        canvas.drawPath(path, fill)
    }

    private fun heart(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        path.reset()
        path.moveTo(cx, cy + s * 0.9f)
        path.cubicTo(cx - s * 1.5f, cy - s * 0.2f, cx - s * 0.9f, cy - s * 1.3f, cx, cy - s * 0.45f)
        path.cubicTo(cx + s * 0.9f, cy - s * 1.3f, cx + s * 1.5f, cy - s * 0.2f, cx, cy + s * 0.9f)
        path.close()
        canvas.drawPath(path, fill)
    }

    private fun rectOf(l: Float, t: Float, r: Float, b: Float): RectF {
        rect2.set(l, t, r, b)
        return rect2
    }

    companion object {
        private const val HERO_W = 864f
        private const val HERO_H = 1152f
        private const val HERO_PATCH_X = 392f
        private const val HERO_PATCH_Y = 198f
        private const val HERO_PATCH_W = 68f
        private const val HERO_PATCH_H = 40f
        private val HERO_EYE_L = floatArrayOf(397.5f, 187.0f, 11.5f, 7.0f, 15.0f)
        private val HERO_EYE_R = floatArrayOf(440.5f, 171.5f, 11.5f, 7.0f, 17.0f)
        private val HERO_MOUTH = floatArrayOf(425.5f, 215.5f, 21.5f, 9.0f, 11.0f)
        private val HERO_FINGERS = arrayOf(
            floatArrayOf(-14f, -40f, -19f, -66f),
            floatArrayOf(-4f, -42f, -7f, -72f),
            floatArrayOf(6f, -42f, 6f, -72f),
            floatArrayOf(15f, -40f, 19f, -64f)
        )
        private val SIGNS = intArrayOf(-1, 1)
        private val BROW_ANGRY = arrayOf(
            floatArrayOf(-42f, -4f, -30f, -1f, -8f, 2.5f),
            floatArrayOf(8f, -3f, 24f, -0.5f, 42f, -3.5f)
        )
        private val BROW_SAD = arrayOf(
            floatArrayOf(-42f, 1.5f, -28f, -1.5f, -8f, -2.5f),
            floatArrayOf(8f, -3f, 24f, -3f, 42f, 1f)
        )
        private val BROW_WORRIED = arrayOf(
            floatArrayOf(-42f, 1f, -29f, -1f, -8f, -1.5f),
            floatArrayOf(8f, -2f, 24f, -2.2f, 42f, 0.5f)
        )
        private val ZZZ = arrayOf(
            floatArrayOf(479f, 142f, 5.5f, 0f),
            floatArrayOf(491f, 130f, 4.3f, 0.33f),
            floatArrayOf(500f, 120f, 3.4f, 0.66f)
        )
        private val SPARKLES = arrayOf(
            floatArrayOf(355f, 140f, 5f, 215f, 1f, 0.92f, 0.6f),
            floatArrayOf(486f, 150f, 4.5f, 190f, 1f, 0.94f, 0.76f),
            floatArrayOf(342f, 112f, 4f, 160f, 1f, 1f, 1f),
            floatArrayOf(474f, 112f, 4.5f, 200f, 1f, 0.86f, 0.6f)
        )
        private val HEART_ITEMS = arrayOf(
            floatArrayOf(366f, 162f, 6f, 0f),
            floatArrayOf(478f, 160f, 7f, 0.35f),
            floatArrayOf(487f, 130f, 5f, 0.65f),
            floatArrayOf(358f, 132f, 5f, 0.8f)
        )

        val OUTFITS = listOf(
            "purple" to "Purple Hoodie",
            "blue" to "Sky Blue",
            "pink" to "Blossom Pink",
            "mint" to "Mint",
            "night" to "Midnight"
        )
        val HAIRS = listOf(
            "navy" to "Navy Black",
            "brown" to "Chestnut",
            "pink" to "Sakura Pink",
            "silver" to "Silver",
            "blue" to "Ocean Blue"
        )
        val EYES = listOf(
            "violet" to "Violet",
            "sky" to "Sky Blue",
            "emerald" to "Emerald",
            "amber" to "Amber",
            "rose" to "Rose"
        )
        val BGS = listOf(
            "sky" to "Blue Sky",
            "clouds" to "Clouds",
            "sunset" to "Sunset",
            "night" to "Starry Night"
        )

        private fun c(hex: String): Int = try {
            Color.parseColor(hex)
        } catch (_: Throwable) {
            Color.GRAY
        }

        fun styleFor(context: Context): Style {
            val outfitKey = Prefs.avatarOutfit(context)
            val hairKey = Prefs.avatarHair(context)
            val eyeKey = Prefs.avatarEyes(context)
            val bgKey = Prefs.avatarBg(context)

            val outfit = when (outfitKey) {
                "blue" -> Triple(c("#3B82F6"), c("#1D4ED8"), c("#F0F9FF"))
                "pink" -> Triple(c("#EC4899"), c("#BE185D"), c("#FFF1F7"))
                "mint" -> Triple(c("#10B981"), c("#047857"), c("#F0FDF9"))
                "night" -> Triple(c("#475569"), c("#1E293B"), c("#E2E8F0"))
                else -> Triple(c("#8B5CF6"), c("#6D28D9"), c("#FFFFFF"))
            }
            val hair = when (hairKey) {
                "brown" -> Triple(c("#5B3A2E"), c("#3B241D"), c("#D9B8A8"))
                "pink" -> Triple(c("#F472B6"), c("#BE185D"), c("#FFE4F1"))
                "silver" -> Triple(c("#CBD5E1"), c("#94A3B8"), c("#FFFFFF"))
                "blue" -> Triple(c("#3B82F6"), c("#1E3A8A"), c("#BFDBFE"))
                else -> Triple(c("#262B47"), c("#15182C"), c("#8E9BC9"))
            }
            val eye = when (eyeKey) {
                "sky" -> Triple(c("#38BDF8"), c("#7DD3FC"), c("#075985"))
                "emerald" -> Triple(c("#34D399"), c("#6EE7B7"), c("#065F46"))
                "amber" -> Triple(c("#FBBF24"), c("#FDE68A"), c("#92400E"))
                "rose" -> Triple(c("#FB7185"), c("#FDA4AF"), c("#881337"))
                else -> Triple(c("#7C6CF6"), c("#B5AAFF"), c("#3B2FA8"))
            }
            val bg = when (bgKey) {
                "clouds" -> Triple(c("#F8FBFF"), c("#DCEBFF"), false)
                "sunset" -> Triple(c("#FFE4E1"), c("#FFD3B6"), false)
                "night" -> Triple(c("#1E2A4A"), c("#0F172A"), true)
                else -> Triple(c("#EAF4FF"), c("#BFDBFE"), false)
            }
            return Style(
                outfit = outfit.first, outfitDark = outfit.second, shirt = outfit.third,
                hair = hair.first, hairDark = hair.second, hairShine = hair.third,
                eye = eye.first, eyeLight = eye.second, eyeDeep = eye.third,
                bgTop = bg.first, bgBottom = bg.second, night = bg.third
            )
        }
    }
}
