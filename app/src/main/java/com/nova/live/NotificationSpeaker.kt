package com.nova.live

import android.app.KeyguardManager
import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Local Android TTS announcer for incoming notifications and callers.
 * Binds the engine lazily on the main looper and fails silently if TTS is missing.
 */
object NotificationSpeaker {

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var tts: TextToSpeech? = null
    private var ready = false
    private var notifState = NotificationSpeakCore.State()
    private var callState = NotificationSpeakCore.State()
    private var pendingText: String? = null
    private val callKeys = LinkedHashMap<String, Long>()

    fun onIncoming(
        ctx: Context,
        pkg: String,
        app: String,
        title: String,
        text: String,
        category: String?,
        key: String = "",
        fullScreenIntent: Boolean = false
    ) {
        try {
            val appCtx = ctx.applicationContext ?: ctx
            val now = System.currentTimeMillis()
            if (NotificationSpeakCore.isCallCategory(category)) {
                if (!NotificationSpeakCore.looksLikeIncomingCall(title, text, fullScreenIntent)) return
                if (key.isNotEmpty()) {
                    val seen = synchronized(lock) {
                        val cutoff = now - 5 * 60_000L
                        callKeys.entries.removeAll { it.value < cutoff }
                        val mapKey = pkg + "|" + key
                        val old = callKeys[mapKey]
                        if (old != null && now - old < 5 * 60_000L) {
                            true
                        } else {
                            callKeys[mapKey] = now
                            if (callKeys.size > 40) {
                                val first = callKeys.keys.firstOrNull()
                                if (first != null) callKeys.remove(first)
                            }
                            false
                        }
                    }
                    if (seen) return
                }
                val decision = synchronized(lock) {
                    val d = NotificationSpeakCore.callDecision(
                        enabled = Prefs.callAnnounce(appCtx),
                        title = title,
                        text = text,
                        nowMs = now,
                        state = callState,
                        selfPkg = appCtx.packageName,
                        pkg = pkg
                    )
                    callState = d.state
                    d
                }
                if (decision.speak) speak(appCtx, decision.text)
                return
            }
            val screenOn = isScreenOn(appCtx)
            val keyguardLocked = isKeyguardLocked(appCtx)
            val decision = synchronized(lock) {
                val d = NotificationSpeakCore.notificationDecision(
                    enabled = Prefs.notifSpeak(appCtx),
                    lockedOnly = Prefs.notifSpeakLockedOnly(appCtx),
                    screenOn = screenOn,
                    keyguardLocked = keyguardLocked,
                    app = app,
                    pkg = pkg,
                    title = title,
                    text = text,
                    nowMs = now,
                    state = notifState,
                    selfPkg = appCtx.packageName
                )
                notifState = d.state
                d
            }
            if (decision.speak) speak(appCtx, decision.text)
        } catch (_: Throwable) {
        }
    }

    fun testSpeak(ctx: Context, text: String) {
        speak(ctx.applicationContext ?: ctx, text)
    }

    fun speakNow(ctx: Context, text: String) {
        speak(ctx.applicationContext ?: ctx, text)
    }

    private fun isScreenOn(ctx: Context): Boolean = try {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isInteractive ?: true
    } catch (_: Throwable) {
        true
    }

    private fun isKeyguardLocked(ctx: Context): Boolean = try {
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        km?.isKeyguardLocked ?: false
    } catch (_: Throwable) {
        false
    }

    private fun speak(ctx: Context, text: String) {
        val clean = NotificationSpeakCore.clean(text)
        if (clean.isEmpty()) return
        main.post {
            try {
                val engine = ensureEngine(ctx) ?: return@post
                if (!ready) {
                    pendingText = clean
                    return@post
                }
                doSpeak(engine, clean)
            } catch (_: Throwable) {
            }
        }
    }

    private fun ensureEngine(ctx: Context): TextToSpeech? {
        synchronized(lock) {
            tts?.let { return it }
            val engine = TextToSpeech(ctx.applicationContext) { status ->
                var toSpeak: String? = null
                synchronized(lock) {
                    if (status == TextToSpeech.SUCCESS) {
                        ready = true
                        toSpeak = pendingText
                        pendingText = null
                    } else {
                        ready = false
                        try {
                            tts?.shutdown()
                        } catch (_: Throwable) {
                        }
                        tts = null
                    }
                }
                val pending = toSpeak
                if (!pending.isNullOrBlank()) {
                    main.post {
                        try {
                            val e = synchronized(lock) { tts } ?: return@post
                            doSpeak(e, pending)
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
            tts = engine
            return engine
        }
    }

    private fun doSpeak(engine: TextToSpeech, text: String) {
        try {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        } catch (_: Throwable) {
        }
        val locale = Locale.forLanguageTag(NotificationSpeakCore.languageTag(text))
        val available = try {
            engine.isLanguageAvailable(locale)
        } catch (_: Throwable) {
            TextToSpeech.LANG_NOT_SUPPORTED
        }
        engine.language = if (available >= TextToSpeech.LANG_AVAILABLE) locale else Locale.getDefault()
        engine.speak(text, TextToSpeech.QUEUE_ADD, null, "nova_" + SystemClock.elapsedRealtime())
    }
}
