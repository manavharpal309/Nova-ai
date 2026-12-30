package com.nova.live

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.util.Locale
import kotlin.math.hypot

/**
 * Home hero avatar. Renders the live WebGL 3D hologram stage (three.js) and keeps
 * the classic 2D AnimeAvatarView as an instant / automatic fallback.
 * Exposes the same state + level API MainActivity already drives on the orb.
 */
class HeroAvatarView(context: Context) : FrameLayout(context) {

    val fallback: AnimeAvatarView = AnimeAvatarView(context)
    private val appContext = context.applicationContext
    var onTap: (() -> Unit)? = null

    @Volatile
    private var stateValue: OrbView.State = OrbView.State.IDLE

    @Volatile
    private var micValue: Float = 0f

    @Volatile
    private var voiceValue: Float = 0f

    @Volatile
    private var moodValue: String = "calm"

    private var paused = false
    private var pageReady = false
    private var stageOk = false
    private var failed = false
    private var web: WebView? = null
    private var overlay: TouchOverlay? = null

    var state: OrbView.State
        get() = stateValue
        set(value) {
            stateValue = value
            fallback.state = value
            pushState(value)
        }

    var micLevel: Float
        get() = micValue
        set(value) {
            micValue = value
            fallback.micLevel = value
        }

    var voiceLevel: Float
        get() = voiceValue
        set(value) {
            voiceValue = value
            fallback.voiceLevel = value
        }

    var mood: String
        get() = moodValue
        set(value) {
            val v = value.lowercase(java.util.Locale.US)
            if (v == moodValue) return
            moodValue = v
            fallback.mood = v
            pushMood(v)
        }

    var persona: String = Prefs.DEFAULT_PERSONA
        set(value) {
            val v = value.lowercase(java.util.Locale.US)
            field = v
            pushPersona(v)
        }

    init {
        addView(
            fallback,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        val ov = TouchOverlay(context)
        overlay = ov
        addView(
            ov,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
    }

    fun reloadStyle() {
        fallback.reloadStyle()
        pushLook()
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        syncFallback()
        if (!pageReady || !stageOk) {
            pushPaused(value)
            return
        }
        try {
            if (value) {
                pushPaused(true)
                web?.onPause()
            } else {
                web?.onResume()
                pushPaused(false)
                pushState(stateValue)
                pushMood(moodValue)
                pushPersona(persona)
                pushLook()
            }
        } catch (_: Throwable) {
        }
    }

    private fun syncFallback() {
        val live3d = stageOk && !failed
        fallback.visibility = if (live3d) View.GONE else View.VISIBLE
        fallback.setPaused(paused || live3d)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncFallback()
    }

    override fun onDetachedFromWindow() {
        web?.let {
            try {
                removeView(it)
            } catch (_: Throwable) {
            }
            try {
                it.destroy()
            } catch (_: Throwable) {
            }
        }
        web = null
        pageReady = false
        stageOk = false
        failed = false
        try {
            fallback.setPaused(false)
            fallback.visibility = View.VISIBLE
        } catch (_: Throwable) {
        }
        super.onDetachedFromWindow()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb() {
        val wv = try {
            WebView(context).apply {
                setBackgroundColor(Color.TRANSPARENT)
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.setSupportZoom(false)
                settings.builtInZoomControls = false
                settings.displayZoomControls = false
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                isFocusable = false
                isFocusableInTouchMode = false
                isClickable = false
                isLongClickable = false
                setOnTouchListener { _, _ -> true }
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        pageReady = true
                        pushState(stateValue)
                        pushMood(moodValue)
                        pushPersona(persona)
                        pushLook()
                        pushPaused(paused)
                    }
                }
                addJavascriptInterface(Bridge(), "NovaHeroBridge")
                loadUrl("file:///android_asset/avatar/hero3d.html")
            }
        } catch (t: Throwable) {
            Log.e("NovaHero", "hero 3d init failed", t)
            failed = true
            return
        }
        web = wv
        addView(
            wv,
            0,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        overlay?.bringToFront()
    }

    private fun pushState(value: OrbView.State) {
        if (!pageReady) return
        try {
            web?.evaluateJavascript(
                "window.novaSetState && window.novaSetState('${value.name}')", null
            )
        } catch (_: Throwable) {
        }
    }

    private fun pushMood(value: String) {
        if (!pageReady) return
        try {
            web?.evaluateJavascript(
                "window.novaSetMood && window.novaSetMood('$value')", null
            )
        } catch (_: Throwable) {
        }
    }

    private fun pushPersona(value: String) {
        if (!pageReady) return
        try {
            web?.evaluateJavascript(
                "window.novaSetPersona && window.novaSetPersona('$value')", null
            )
        } catch (_: Throwable) {
        }
    }

    private fun jsString(value: String): String =
        value.replace("\\", "\\\\").replace("'", "\\'")

    private fun pushLook() {
        if (!pageReady) return
        val look = AvatarLookCore.resolve(
            Prefs.avatarOutfit(appContext),
            Prefs.avatarHair(appContext),
            Prefs.avatarEyes(appContext)
        )
        try {
            web?.evaluateJavascript(
                "window.novaSetLook && window.novaSetLook('${jsString(look.outfitColor)}','${jsString(look.hairColor)}','${jsString(look.eyeColor)}')",
                null
            )
        } catch (_: Throwable) {
        }
    }

    private fun pushPaused(value: Boolean) {
        if (!pageReady) return
        try {
            web?.evaluateJavascript(
                "window.novaSetPaused && window.novaSetPaused($value)", null
            )
        } catch (_: Throwable) {
        }
    }

    private fun pushTilt(dx: Float, dy: Float) {
        if (!pageReady || !stageOk) return
        try {
            val sx = String.format(Locale.US, "%.3f", dx)
            val sy = String.format(Locale.US, "%.3f", dy)
            web?.evaluateJavascript("window.novaTilt && window.novaTilt($sx,$sy)", null)
        } catch (_: Throwable) {
        }
    }

    private fun pushTap() {
        if (!pageReady) return
        try {
            web?.evaluateJavascript("window.novaTap && window.novaTap()", null)
        } catch (_: Throwable) {
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun levels(): String =
            micValue.coerceIn(0f, 1f).toString() + "," + voiceValue.coerceIn(0f, 1f).toString()

        @JavascriptInterface
        fun lowPower(): Boolean =
            try {
                (appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
            } catch (_: Throwable) {
                false
            }

        @JavascriptInterface
        fun ready() {
            post {
                if (web == null) return@post
                if (!stageOk) {
                    stageOk = true
                }
                failed = false
                try {
                    web?.visibility = View.VISIBLE
                } catch (_: Throwable) {
                }
                syncFallback()
                pushState(stateValue)
                pushMood(moodValue)
                pushPersona(persona)
                pushLook()
                pushPaused(paused)
            }
        }

        @JavascriptInterface
        fun failed() {
            post {
                if (web == null) return@post
                stageOk = false
                failed = true
                syncFallback()
                try {
                    web?.visibility = View.GONE
                    web?.onPause()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private inner class TouchOverlay(ctx: Context) : View(ctx) {
        private val slop = NovaUi.dp(ctx, 8).toFloat().coerceAtLeast(1f)
        private var downX = 0f
        private var downY = 0f
        private var downAt = 0L
        private var dragging = false
        private var lastPush = 0L

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downAt = SystemClock.uptimeMillis()
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > slop) dragging = true
                    if (dragging) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastPush >= 16L) {
                            lastPush = now
                            val nx = (dx / (width.coerceAtLeast(1) * 0.5f)).coerceIn(-1f, 1f)
                            val ny = (dy / (height.coerceAtLeast(1) * 0.5f)).coerceIn(-1f, 1f)
                            pushTilt(nx, ny)
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val quick = SystemClock.uptimeMillis() - downAt < 380L
                    if (!dragging && quick) {
                        pushTap()
                        try {
                            fallback.triggerWave()
                        } catch (_: Throwable) {
                        }
                        try {
                            onTap?.invoke()
                        } catch (_: Throwable) {
                        }
                    } else {
                        pushTilt(0f, 0f)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    pushTilt(0f, 0f)
                }
            }
            return true
        }
    }
}
