package com.nova.live

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class WakeWordListener(
    private val context: Context,
    private val onWake: (String) -> Unit,
    private val onUnavailable: (String) -> Unit
) {

    companion object {
        private const val RESTART_MS = 200L
        private const val QUICK_RESTART_MS = 650L
        private const val ERROR_RESTART_MS = 900L
        private const val BUSY_RESTART_MS = 1200L
        private const val NETWORK_RESTART_MS = 2500L
        private const val WATCHDOG_MS = 13000L
        private const val SLOW_RESTART_MS = 8000L
        private const val LANGUAGE_RETRY_MS = 300L
        private const val PARTIAL_GRACE_MS = 450L
        private const val RESTART_MIN_MS = 150L
        private const val RECREATE_MIN_MS = 350L
        private const val ERROR_WINDOW_MS = 15000L
        private const val ERROR_LOOP_THRESHOLD = 8

        private val WAKE_TOKENS = setOf(
            "nova", "novaa", "novaaa", "noova", "noba", "novha", "novah",
            "novva", "novar", "nobar", "nowa", "nowaa", "novoa", "nauva",
            "navva", "nobha"
        )
        private val WORD_REGEX = Regex("[\\p{L}\\p{N}]+")
        private val FIRST_WORD_REGEX = Regex("^[\\p{L}\\p{M}\\p{N}]+")
        private val DEVANAGARI_WAKE = Regex("नोवा|नोव्हा|नोव|नोबा|नोब")
        private val ULTRON_TOKENS = setOf(
            "ultron", "ultrone", "ultronn", "ultro", "ultroon", "altron",
            "altronn", "ultran", "ultram", "ulrton", "utron", "ulttron",
            "ulthron", "ooltron"
        )
        private val ULTRON_REGEX = Regex("ultr[aeiou]n{1,2}e?")
        private val ULTRON_PAIR_FIRST = setOf("ultra", "all", "ul", "ool", "ull")
        private val ULTRON_PAIR_SECOND = setOf("tron", "trone", "tronn", "tran")
        private val ULTRON_DEVANAGARI = Regex("अल्ट्रॉन|अल्ट्रोन|अल्ट्रान|उल्ट्रॉन|अल्ट्रन|अल्ट्रोन्")
        private val ULTRON_FUZZY_TOKENS = setOf("ultra", "ultrah", "altra", "ultara")
        private val ULTRON_CONTEXT_BEFORE = setOf(
            "hey", "hay", "he", "hi", "ok", "okay", "oh", "suno", "are", "please",
            "wake", "jago", "jaago", "uth", "utho", "abhi", "aur", "to"
        )
        private val ULTRON_CONTEXT_AFTER = setOf(
            "jago", "jaago", "jagao", "jaagao", "uth", "utho", "aaja", "aao", "mode", "wake",
            "up", "on", "one", "activate", "start", "chalu", "karo", "kar", "bulao", "ko",
            "please", "suno", "open", "kholo", "play", "chalao", "call", "message", "send",
            "bhejo", "weather", "mausam", "time", "samay", "battery", "volume", "brightness",
            "screenshot", "photo", "camera", "music", "song", "gaana", "news", "search", "set",
            "remind", "what", "who", "when", "where", "how", "kya", "kitna", "batao", "show",
            "dikhao", "alarm", "timer", "whatsapp", "youtube", "google"
        )
        private val SUMMON_FILLERS = setOf(
            "jago", "jaago", "jagao", "jaagao", "jaga", "jag", "uth", "utho",
            "uthao", "uttho", "aao", "aaja", "aajao", "aa", "jao", "bulao",
            "bula", "bulau", "bulana", "lao", "le", "lo", "ko", "mode",
            "activate", "start", "on", "karo", "kar", "krdo", "kardo", "chalu",
            "wake", "up", "rise", "come", "please", "hey", "ok", "okay", "abhi",
            "suno", "aur", "and", "then", "phir", "to",
            "जागो", "जगाओ", "उठो", "आओ", "आ", "बुलाओ", "बुला", "मोड", "ऑन",
            "स्टार्ट", "करो", "चालू"
        )

        data class WakeHit(val query: String, val ultron: Boolean)

        private fun normalizeUnknowns(text: String): String =
            text.replace("[unk]", " ", ignoreCase = true)
                .replace(Regex("\\s+"), " ")
                .trim()

        fun matchWake(text: String, wakeWord: String = "nova", sensitivity: Int = 1): String? {
            val target = wakeWord.trim().lowercase(Locale.ROOT).ifEmpty { "nova" }
            val level = sensitivity.coerceIn(0, 2)
            val clean = normalizeUnknowns(text)
            if (target != "nova") {
                val custom = matchCustom(clean, target, level)
                if (custom != null) return custom
            }
            return matchNova(clean, level)
        }

        fun matchesWake(text: String, wakeWord: String = "nova", sensitivity: Int = 1): Boolean =
            matchWake(text, wakeWord, sensitivity) != null

        fun matchWakeHit(text: String, wakeWord: String = "nova", sensitivity: Int = 1): WakeHit? {
            val target = wakeWord.trim().lowercase(Locale.ROOT).ifEmpty { "nova" }
            val level = sensitivity.coerceIn(0, 2)
            if (target == "ultron" || target.startsWith("ultron ")) {
                val clean = normalizeUnknowns(text)
                val regular = matchCustom(clean, target, level)
                if (regular != null) return WakeHit(stripLeadingFillers(regular), true)
                val nova = matchNova(clean, level)
                if (nova != null) return WakeHit(nova, false)
            } else {
                val regular = matchWake(text, wakeWord, sensitivity)
                if (regular != null) return WakeHit(regular, false)
            }
            val ultronTail = matchUltronWake(text, level) ?: return null
            return WakeHit(ultronTail, true)
        }

        private fun matchUltronWake(rawText: String, sensitivity: Int): String? {
            val text = normalizeUnknowns(rawText)
            val lower = text.lowercase(Locale.ROOT)
            ULTRON_DEVANAGARI.find(lower)?.let { m ->
                return stripSummonFillers(text, m.range.last)
            }
            val tokens = WORD_REGEX.findAll(lower).toList()
            for (i in tokens.indices) {
                val token = tokens[i].value
                if (isUltronToken(token, sensitivity)) {
                    return stripSummonFillers(text, tokens[i].range.last)
                }
                if (sensitivity >= 1 && token in ULTRON_PAIR_FIRST && i + 1 < tokens.size) {
                    val next = tokens[i + 1].value
                    if (next in ULTRON_PAIR_SECOND) {
                        return stripSummonFillers(text, tokens[i + 1].range.last)
                    }
                }
                if (sensitivity >= 1 && token in ULTRON_FUZZY_TOKENS) {
                    val prev = if (i > 0) tokens[i - 1].value else ""
                    val next = if (i + 1 < tokens.size) tokens[i + 1].value else ""
                    if (prev in ULTRON_CONTEXT_BEFORE || next in ULTRON_CONTEXT_AFTER ||
                        tokens.size == 1
                    ) {
                        return stripSummonFillers(text, tokens[i].range.last)
                    }
                }
            }
            return null
        }

        private fun isUltronToken(token: String, sensitivity: Int): Boolean {
            if (token in ULTRON_TOKENS) return true
            if (sensitivity >= 1 && ULTRON_REGEX.matches(token)) return true
            if (sensitivity >= 2 && token.length in 5..8) {
                if (token.startsWith("ultron") || token.startsWith("altron")) return true
                if (editDistanceAtMostOne(token, "ultron")) return true
            }
            return false
        }

        private fun stripSummonFillers(text: String, endIndex: Int): String {
            val raw = if (endIndex + 1 >= text.length) "" else text.substring(endIndex + 1)
            return stripLeadingFillers(raw)
        }

        private fun stripLeadingFillers(query: String): String {
            var rest = trimNonWord(query)
            while (rest.isNotEmpty()) {
                val m = FIRST_WORD_REGEX.find(rest) ?: break
                val word = m.value.lowercase(Locale.ROOT)
                if (word !in SUMMON_FILLERS) break
                rest = trimNonWord(rest.substring(m.range.last + 1))
            }
            return rest
        }

        private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c in '\u0900'..'\u097F'

        private fun trimNonWord(value: String): String {
            var start = 0
            var end = value.length
            while (start < end && !isWordChar(value[start])) start++
            while (end > start && !isWordChar(value[end - 1])) end--
            return value.substring(start, end)
        }

        private fun matchNova(text: String, sensitivity: Int): String? {
            val lower = text.lowercase(Locale.ROOT)
            DEVANAGARI_WAKE.find(lower)?.let { m ->
                return tailAfter(text, m.range.last)
            }
            val tokens = WORD_REGEX.findAll(lower).toList()
            for (i in tokens.indices) {
                val token = tokens[i].value
                var end = -1
                if (token in WAKE_TOKENS) {
                    end = tokens[i].range.last
                } else if (sensitivity >= 1 && token.startsWith("nova") && token.length <= 6) {
                    end = tokens[i].range.last
                } else if (sensitivity >= 1 && token == "no" && i + 1 < tokens.size) {
                    val next = tokens[i + 1].value
                    if (next == "va" || next == "wa" || next == "vah" || next == "wah") {
                        end = tokens[i + 1].range.last
                    }
                } else if (sensitivity >= 2 && isNearNova(token)) {
                    end = tokens[i].range.last
                }
                if (end >= 0) return tailAfter(text, end)
            }
            return null
        }

        private fun matchCustom(text: String, target: String, sensitivity: Int): String? {
            val targetTokens = WORD_REGEX.findAll(target).map { it.value }.toList()
            if (targetTokens.isEmpty()) return null
            val tokens = WORD_REGEX.findAll(text.lowercase(Locale.ROOT)).toList()
            if (tokens.size < targetTokens.size) return null
            outer@ for (start in 0..tokens.size - targetTokens.size) {
                var end = -1
                for (k in targetTokens.indices) {
                    val token = tokens[start + k]
                    val expected = targetTokens[k]
                    val ok = token.value == expected ||
                        (sensitivity >= 2 && expected.length >= 4 &&
                            editDistanceAtMostOne(token.value, expected))
                    if (!ok) continue@outer
                    end = token.range.last
                }
                if (end >= 0) return tailAfter(text, end)
            }
            return null
        }

        private fun isNearNova(token: String): Boolean {
            if (token.length !in 4..5) return false
            return editDistanceAtMostOne(token, "nova")
        }

        private fun editDistanceAtMostOne(a: String, b: String): Boolean {
            if (a == b) return true
            if (kotlin.math.abs(a.length - b.length) > 1) return false
            if (a.length == b.length) {
                var diff = 0
                for (i in a.indices) {
                    if (a[i] != b[i] && ++diff > 1) return false
                }
                return diff <= 1
            }
            val longer = if (a.length > b.length) a else b
            val shorter = if (a.length > b.length) b else a
            var i = 0
            var j = 0
            var skipped = false
            while (i < longer.length && j < shorter.length) {
                if (longer[i] == shorter[j]) {
                    i++
                    j++
                } else {
                    if (skipped) return false
                    skipped = true
                    i++
                }
            }
            return true
        }

        private fun tailAfter(text: String, endIndex: Int): String {
            if (endIndex + 1 >= text.length) return ""
            return text.substring(endIndex + 1).trim { !it.isLetterOrDigit() }
        }

        internal fun buildLanguageCandidates(requested: String, resolved: String? = null): List<String> {
            val out = LinkedHashSet<String>()
            if (resolved != null) out.add(resolved)
            val req = requested.trim()
            if (req.isNotEmpty()) out.add(req)
            out.add("en-US")
            out.add("en-IN")
            out.add("")
            return out.toList()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var restartScheduled = false
    private var language = "en-IN"
    private var offlineOnly = false
    private var wakeWord = "nova"
    private var sensitivity = 1
    private var generation = 0
    private var lastCallback = 0L
    private var languageCandidates: List<String> = listOf("en-US", "")
    private var languageIndex = 0
    private var preferOffline = false
    private var onDeviceUsed = false
    private var preferOnDevice = false
    private var lastDeviceFallback = 0L
    private var wakeGracePending = false
    private var quickErrors = 0
    private var errorWindowStart = 0L
    private var errorWindowCount = 0
    private var watchdog: Runnable? = null

    val isActive: Boolean
        get() = active

    val usingOnDevice: Boolean
        get() = onDeviceUsed

    fun start(
        lang: String = "en-IN",
        offlineOnly: Boolean = false,
        wakeWord: String = "nova",
        sensitivity: Int = 1
    ) {
        languageCandidates = buildLanguageCandidates(lang, Prefs.wakeResolvedLanguage(context))
        languageIndex = 0
        language = languageCandidates.first()
        preferOffline = offlineOnly
        this.offlineOnly = offlineOnly
        this.wakeWord = wakeWord.trim().ifEmpty { "nova" }
        this.sensitivity = sensitivity.coerceIn(0, 2)
        if (active) return
        if (offlineOnly && !canUseOnDevice()) {
            onUnavailable("Offline-only wake ke liye on-device speech chahiye (Android 12+)")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context) && !canUseOnDevice()) {
            onUnavailable("Speech recognition is device par available nahi")
            return
        }
        active = true
        preferOnDevice = offlineOnly
        lastDeviceFallback = 0L
        onDeviceUsed = false
        wakeGracePending = false
        quickErrors = 0
        errorWindowStart = SystemClock.elapsedRealtime()
        errorWindowCount = 0
        createAndListen(fresh = true)
    }

    fun stop() {
        active = false
        restartScheduled = false
        wakeGracePending = false
        generation++
        main.removeCallbacksAndMessages(null)
        watchdog = null
        release()
    }

    private fun canUseOnDevice(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            } else {
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun createRecognizer(): SpeechRecognizer? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && preferOnDevice && canUseOnDevice()) {
            val onDevice = try {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } catch (_: Throwable) {
                null
            }
            if (onDevice != null) {
                onDeviceUsed = true
                return onDevice
            }
            preferOnDevice = false
        }
        if (offlineOnly) return null
        onDeviceUsed = false
        return try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (_: Throwable) {
            null
        }
    }

    private fun currentLanguage(): String = language

    private fun buildIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            val lang = currentLanguage()
            if (lang.isNotEmpty()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                2200L
            )
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 500L)
        }

    private fun listenerFor(gen: Int) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            touch(gen)
            if (active && gen == generation) markLanguageWorking()
        }

        override fun onBeginningOfSpeech() {
            touch(gen)
        }

        override fun onRmsChanged(rmsdB: Float) {
            touch(gen)
        }

        override fun onBufferReceived(buffer: ByteArray?) {
            touch(gen)
        }

        override fun onEndOfSpeech() {
            touch(gen)
        }

        override fun onError(error: Int) {
            handleError(gen, error)
        }

        override fun onResults(results: Bundle?) {
            handleResults(gen, results, final = true)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            handleResults(gen, partialResults, final = false)
        }

        override fun onEvent(eventType: Int, params: Bundle?) {
            touch(gen)
        }
    }

    private fun createAndListen(fresh: Boolean = true) {
        if (!active) return
        restartScheduled = false
        wakeGracePending = false
        var sr = recognizer
        if (fresh || sr == null) {
            release()
            sr = createRecognizer()
            if (sr == null) {
                active = false
                onUnavailable(
                    if (offlineOnly) {
                        "Offline speech engine available nahi — Settings me Offline only off karo"
                    } else {
                        "Speech recognition unavailable"
                    }
                )
                return
            }
            recognizer = sr
        }
        val gen = ++generation
        sr.setRecognitionListener(listenerFor(gen))
        lastCallback = SystemClock.elapsedRealtime()
        armWatchdog(gen)
        val target = sr
        if (fresh) {
            main.postDelayed({
                if (active && gen == generation && recognizer === target) {
                    startListeningNow(target, gen)
                }
            }, 90L)
        } else {
            startListeningNow(target, gen)
        }
    }

    private fun startListeningNow(sr: SpeechRecognizer, gen: Int) {
        if (!active || gen != generation) return
        lastCallback = SystemClock.elapsedRealtime()
        try {
            sr.startListening(buildIntent())
        } catch (t: Throwable) {
            Diag.report(context, "Wake", "Mic start fail: ${t.message ?: t.javaClass.simpleName}")
            scheduleRestart(ERROR_RESTART_MS, gen, recreate = true)
        }
    }

    private fun touch(gen: Int) {
        if (!active || gen != generation) return
        lastCallback = SystemClock.elapsedRealtime()
    }

    private fun armWatchdog(gen: Int) {
        watchdog?.let { main.removeCallbacks(it) }
        val runnable = object : Runnable {
            override fun run() {
                if (!active || gen != generation || restartScheduled) return
                if (SystemClock.elapsedRealtime() - lastCallback > WATCHDOG_MS) {
                    Diag.report(context, "Wake", "Speech recognizer jawab nahi de raha — restart")
                    restartFresh(0L, gen, recreate = true)
                } else {
                    watchdog = this
                    main.postDelayed(this, WATCHDOG_MS)
                }
            }
        }
        watchdog = runnable
        main.postDelayed(runnable, WATCHDOG_MS)
    }

    private fun release() {
        recognizer?.let {
            try {
                it.cancel()
            } catch (_: Throwable) {
            }
            try {
                it.destroy()
            } catch (_: Throwable) {
            }
        }
        recognizer = null
    }

    private fun scheduleRestart(delay: Long, gen: Int, recreate: Boolean = false) {
        if (!active || gen != generation || restartScheduled) return
        restartScheduled = true
        main.postDelayed({
            restartScheduled = false
            if (!active || gen != generation) return@postDelayed
            val sr = recognizer
            if (recreate || sr == null) {
                createAndListen(fresh = true)
                return@postDelayed
            }
            sr.setRecognitionListener(listenerFor(gen))
            lastCallback = SystemClock.elapsedRealtime()
            armWatchdog(gen)
            startListeningNow(sr, gen)
        }, delay.coerceAtLeast(RESTART_MIN_MS))
    }

    private fun restartFresh(delay: Long, gen: Int, recreate: Boolean = true) {
        if (!active || gen != generation || restartScheduled) return
        restartScheduled = true
        main.postDelayed({
            restartScheduled = false
            if (active && gen == generation) createAndListen(fresh = recreate)
        }, delay.coerceAtLeast(if (recreate) RECREATE_MIN_MS else RESTART_MIN_MS))
    }

    private fun handleError(gen: Int, error: Int) {
        if (!active || gen != generation) return
        lastCallback = SystemClock.elapsedRealtime()
        if (wakeGracePending) {
            wakeGracePending = false
            triggerWake(gen, "")
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - errorWindowStart > ERROR_WINDOW_MS) {
            errorWindowStart = now
            errorWindowCount = 0
        }
        errorWindowCount++
        if (errorWindowCount == ERROR_LOOP_THRESHOLD) {
            Diag.report(
                context,
                "Wake",
                "Wake mic baar baar restart ho raha hai (${errorName(error)})"
            )
        }
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                quickErrors = 0
                scheduleRestart(RESTART_MS, gen)
            }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_AUDIO -> {
                quickErrors++
                val recreate = quickErrors >= 3
                if (recreate) {
                    quickErrors = 0
                    if (onDeviceUsed && !offlineOnly) {
                        preferOnDevice = false
                        onDeviceUsed = false
                        lastDeviceFallback = SystemClock.elapsedRealtime()
                        languageIndex = 0
                        language = languageCandidates[0]
                        Diag.report(
                            context,
                            "Wake",
                            "${errorName(error)} on-device — online speech try"
                        )
                        restartFresh(300L, gen)
                        return
                    }
                }
                scheduleRestart(
                    if (recreate) BUSY_RESTART_MS else QUICK_RESTART_MS,
                    gen,
                    recreate
                )
            }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                Diag.report(context, "Wake", "Mic permission nahi hai wake word ke liye")
                stop()
                onUnavailable("Mic permission chahiye wake word ke liye")
            }
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                Diag.report(context, "Wake", errorName(error))
                fallbackOrRestart(NETWORK_RESTART_MS, gen)
            }
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> {
                Diag.report(context, "Wake", "Speech service busy (too many requests)")
                restartFresh(3500L, gen, recreate = false)
            }
            12, 13, 14 -> handleLanguageError(gen, error)
            else -> {
                Diag.report(context, "Wake", "Speech error: ${errorName(error)}")
                fallbackOrRestart(ERROR_RESTART_MS, gen)
            }
        }
    }

    private fun langLabel(lang: String): String = lang.ifEmpty { "system default" }

    private fun markLanguageWorking() {
        try {
            Prefs.saveWakeResolvedLanguage(context, language)
        } catch (_: Throwable) {
        }
        Diag.resolve(context, "Wake")
    }

    private fun handleLanguageError(gen: Int, error: Int) {
        if (languageIndex + 1 < languageCandidates.size) {
            val failed = language
            languageIndex++
            language = languageCandidates[languageIndex]
            Diag.report(
                context,
                "Wake",
                "${errorName(error)} (${langLabel(failed)}) — ${langLabel(language)} se try"
            )
            restartFresh(LANGUAGE_RETRY_MS, gen)
            return
        }
        if (onDeviceUsed && !offlineOnly) {
            preferOnDevice = false
            onDeviceUsed = false
            lastDeviceFallback = SystemClock.elapsedRealtime()
            languageIndex = 0
            language = languageCandidates[0]
            Diag.report(context, "Wake", "On-device language unsupported — online try")
            restartFresh(LANGUAGE_RETRY_MS, gen)
            return
        }
        if (offlineOnly) {
            Diag.report(
                context,
                "Wake",
                "Offline speech engine is language ko support nahi karta"
            )
            stop()
            onUnavailable("Offline speech engine is language ko support nahi karta")
            return
        }
        Diag.report(context, "Wake", "${errorName(error)} (${langLabel(language)})")
        restartFresh(SLOW_RESTART_MS, gen)
    }

    private fun fallbackOrRestart(delay: Long, gen: Int) {
        if (onDeviceUsed && !offlineOnly) {
            preferOnDevice = false
            onDeviceUsed = false
            lastDeviceFallback = SystemClock.elapsedRealtime()
            languageIndex = 0
            language = languageCandidates[0]
            Diag.report(context, "Wake", "On-device speech fail — online try")
            restartFresh(300L, gen)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (!offlineOnly && !onDeviceUsed && canUseOnDevice() &&
            now - lastDeviceFallback > 30000L
        ) {
            lastDeviceFallback = now
            preferOnDevice = true
            languageIndex = 0
            language = languageCandidates[0]
            Diag.report(context, "Wake", "Online speech fail — on-device fallback")
            restartFresh(300L, gen)
            return
        }
        scheduleRestart(delay, gen)
    }

    private fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
        SpeechRecognizer.ERROR_NETWORK -> "Network error"
        SpeechRecognizer.ERROR_AUDIO -> "Audio/mic error"
        SpeechRecognizer.ERROR_SERVER -> "Server error"
        SpeechRecognizer.ERROR_CLIENT -> "Recognizer client error"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Speech timeout"
        SpeechRecognizer.ERROR_NO_MATCH -> "No match"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mic permission missing"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Too many requests"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Server disconnected"
        12 -> "Language not supported"
        13 -> "Language unavailable"
        14 -> "Server error 14"
        else -> "Error $error"
    }

    private fun handleResults(gen: Int, bundle: Bundle?, final: Boolean) {
        if (!active || gen != generation) return
        lastCallback = SystemClock.elapsedRealtime()
        markLanguageWorking()
        val texts = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        if (texts != null) {
            var wakeSeen = false
            for (text in texts) {
                if (text == null) continue
                val query = matchWake(text, wakeWord, sensitivity) ?: continue
                wakeSeen = true
                if (query.isNotEmpty()) {
                    triggerWake(gen, query)
                    return
                }
            }
            if (wakeSeen) {
                if (!wakeGracePending) {
                    wakeGracePending = true
                    val token = gen
                    main.postDelayed({
                        if (active && token == generation && wakeGracePending) {
                            wakeGracePending = false
                            triggerWake(token, "")
                        }
                    }, PARTIAL_GRACE_MS)
                }
                return
            }
        }
        if (wakeGracePending) {
            wakeGracePending = false
            triggerWake(gen, "")
            return
        }
        if (final) scheduleRestart(RESTART_MS, gen)
    }

    private fun triggerWake(gen: Int, query: String) {
        if (!active || gen != generation) return
        active = false
        restartScheduled = false
        wakeGracePending = false
        generation++
        main.removeCallbacksAndMessages(null)
        watchdog = null
        release()
        onWake(query.trim())
    }
}
