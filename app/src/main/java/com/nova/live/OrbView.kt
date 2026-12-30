package com.nova.live

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

class OrbView(context: Context) : FrameLayout(context) {

    enum class State { IDLE, CONNECTING, LISTENING, THINKING, SPEAKING, ERROR }

    @Volatile
    var micLevel: Float = 0f

    @Volatile
    var voiceLevel: Float = 0f

    var state: State = State.IDLE
        set(value) {
            field = value
            glow.state = value
            pushState(value)
        }

    private val glow = GlowView(context)
    private var web: WebView? = null
    private var pageReady = false
    private var paused = false

    init {
        addView(glow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        if (paused) glow.stop() else glow.start()
        pushPaused(value)
    }

    private fun pushPaused(value: Boolean) {
        if (!pageReady) return
        try {
            web?.evaluateJavascript(
                "window.novaSetPaused && window.novaSetPaused($value)",
                null
            )
        } catch (_: Throwable) {
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!paused) glow.start()
        if (web == null) setupWeb()
    }

    override fun onDetachedFromWindow() {
        glow.stop()
        web?.let {
            removeView(it)
            try {
                it.destroy()
            } catch (_: Throwable) {
            }
        }
        web = null
        pageReady = false
        super.onDetachedFromWindow()
    }

    private fun setupWeb() {
        val view = try {
            WebView(context).apply {
                setBackgroundColor(Color.TRANSPARENT)
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mediaPlaybackRequiresUserGesture = false
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        pageReady = true
                        pushTheme()
                        pushState(state)
                        pushPaused(paused)
                    }
                }
                addJavascriptInterface(Bridge(), "NovaBridge")
                loadUrl("file:///android_asset/avatar/core.html")
            }
        } catch (t: Throwable) {
            android.util.Log.e("NovaAvatar", "avatar init failed", t)
            Diag.report(context, "Avatar", "Avatar load fail: ${t.message ?: t.javaClass.simpleName}")
            return
        }
        web = view
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun refreshTheme() {
        glow.refreshTheme()
        pushTheme()
    }

    private fun pushTheme() {
        if (!pageReady) return
        try {
            val js = "window.novaSetTheme && window.novaSetTheme('${Theme.orbAccentHex()}','${Theme.orbDeepHex()}','${Theme.orbStyle.id}')"
            web?.evaluateJavascript(js, null)
        } catch (_: Throwable) {
        }
    }

    private fun pushState(value: State) {
        if (!pageReady) return
        try {
            web?.evaluateJavascript(
                "window.novaSetState && window.novaSetState('${value.name}')",
                null
            )
        } catch (_: Throwable) {
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun levels(): String =
            micLevel.coerceIn(0f, 1f).toString() + "," + voiceLevel.coerceIn(0f, 1f).toString()
    }

    private inner class GlowView(context: Context) : View(context) {

        var state: State = State.IDLE

        private var phase = 0f
        private var smoothMic = 0f
        private var smoothVoice = 0f
        private var topColor = Theme.orbColors(State.IDLE).first
        private var bottomColor = Theme.orbColors(State.IDLE).second

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var glowShader: RadialGradient? = null
        private var shadowShader: RadialGradient? = null
        private var shaderW = -1
        private var shaderH = -1
        private var lastInvalidate = 0L

        private val animator = ValueAnimator.ofFloat(0f, 2f * PI.toFloat()).apply {
            duration = 5200
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val now = SystemClock.uptimeMillis()
                if (now - lastInvalidate < 32L) return@addUpdateListener
                lastInvalidate = now
                phase = it.animatedValue as Float
                smoothMic += (micLevel.coerceIn(0f, 1f) - smoothMic) * 0.08f
                smoothVoice += (voiceLevel.coerceIn(0f, 1f) - smoothVoice) * 0.08f
                val target = Theme.orbColors(state)
                topColor = Clay.mix(topColor, target.first, 0.07f)
                bottomColor = Clay.mix(bottomColor, target.second, 0.07f)
                invalidate()
            }
        }

        fun start() {
            if (!animator.isStarted) animator.start()
        }

        fun stop() {
            animator.cancel()
        }

        fun refreshTheme() {
            shaderW = -1
            shaderH = -1
            glowShader = null
            shadowShader = null
            val target = Theme.orbColors(state)
            topColor = target.first
            bottomColor = target.second
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            try {
                drawOrb(canvas)
            } catch (t: Throwable) {
                android.util.Log.e("NovaOrb", "draw failed", t)
            }
        }

        private fun ensureShaders(w: Int, h: Int, base: Float) {
            if (glowShader != null && shaderW == w && shaderH == h) return
            shaderW = w
            shaderH = h
            glowShader = RadialGradient(
                0f,
                0f,
                base * 3.1f,
                intArrayOf(
                    Clay.withAlpha(Clay.SKY, 60),
                    Clay.withAlpha(Clay.SKY, 0)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            shadowShader = RadialGradient(
                0f,
                0f,
                base * 1.4f,
                intArrayOf(
                    Clay.withAlpha(Color.BLACK, 170),
                    Clay.withAlpha(Color.BLACK, 0)
                ),
                null,
                Shader.TileMode.CLAMP
            )
        }

        private fun drawOrb(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val cx = w / 2f
            val cy = h / 2f - h * 0.02f
            val level = when (state) {
                State.LISTENING -> smoothMic
                State.SPEAKING -> smoothVoice
                else -> 0f
            }.coerceIn(0f, 1f)
            val breath = 1f + 0.02f * sin(phase * 2f)
            val base = min(w, h) * 0.225f
            ensureShaders(width, height, base)

            paint.style = Paint.Style.FILL
            paint.shader = glowShader
            paint.alpha = (((26f + level * 34f) / 60f).coerceIn(0f, 1f) * 255f).toInt()
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(breath, breath)
            canvas.drawCircle(0f, 0f, base * 3.1f, paint)
            canvas.restore()
            paint.alpha = 255
            paint.shader = null

            val groundY = cy + base * 1.9f * breath
            shadowPaint.shader = shadowShader
            canvas.save()
            canvas.translate(cx, groundY)
            canvas.scale(breath, 0.22f * breath)
            canvas.drawCircle(0f, 0f, base * 1.4f, shadowPaint)
            canvas.restore()
            shadowPaint.shader = null
        }
    }

    companion object {
        private fun palette(state: State): Pair<Int, Int> = Theme.orbColors(state)
    }
}
