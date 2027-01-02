package com.nova.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.Locale

class HeadlessVoiceSession(
    context: Context,
    private val callback: Callback
) {

    interface Callback {
        fun onStatus(text: String, speaking: Boolean)
        fun onClosed(reason: String?)
    }

    companion object {
        private const val IDLE_AFTER_TURN_MS = 12_000L
        private const val IDLE_AFTER_TOOL_MS = 20_000L
        private const val IDLE_INITIAL_MS = 30_000L
        private const val MAX_SESSION_MS = 180_000L
    }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var active = false

    @Volatile
    private var session: LiveSession? = null

    @Volatile
    private var audio: AudioEngine? = null

    @Volatile
    private var playing = false

    private var sessionReady = false
    private var reconnects = 0
    private var liveModelIndex = 0
    private var recoverScheduled = false
    private var sessionGeneration = 0
    private var pendingTools = 0
    private var turnCompleted = false
    private var wakeQuery: String? = null
    private var sessionToolQuery: String? = null
    private val outputBuf = StringBuilder()
    private var audioFocusRequest: AudioFocusRequest? = null
    private var idleRunnable: Runnable? = null
    private var maxRunnable: Runnable? = null

    val isActive: Boolean
        get() = active

    fun start(query: String?, ultron: Boolean) {
        if (active) return
        if (Prefs.apiKey(appContext).isBlank()) {
            callback.onClosed("error:Gemini API key set nahi hai")
            return
        }
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            callback.onClosed("error:Mic permission nahi hai")
            return
        }
        active = true
        if (ultron) {
            if (Prefs.persona(appContext).id != UltronCore.PERSONA_ID) {
                Prefs.setPersona(appContext, UltronCore.PERSONA_ID)
            }
        } else if (Prefs.persona(appContext).id == UltronCore.PERSONA_ID) {
            Prefs.setPersona(appContext, Prefs.DEFAULT_PERSONA)
        }
        wakeQuery = query?.trim()?.takeIf { it.isNotEmpty() }
        sessionToolQuery = wakeQuery
        outputBuf.setLength(0)
        turnCompleted = false
        pendingTools = 0
        reconnects = 0
        liveModelIndex = 0
        recoverScheduled = false
        sessionReady = false
        playing = false
        VoiceGuardian.beginLiveSession(appContext, true) { blocked ->
            main.post { audio?.setOutputBlocked(blocked) }
        }
        enterCallAudio()
        callback.onStatus("Connect ho rahi hu…", false)
        connect(null)
        val max = Runnable { if (active) finish("timeout") }
        maxRunnable = max
        main.postDelayed(max, MAX_SESSION_MS)
    }

    fun stop() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            finish("stopped")
        } else {
            main.post { finish("stopped") }
        }
    }

    private fun connect(handle: String?) {
        sessionGeneration++
        session?.disconnect()
        sessionReady = false
        val apiKey = Prefs.apiKey(appContext).trim()
        val voice = Prefs.get(appContext).getString(Prefs.KEY_VOICE, Prefs.DEFAULT_VOICE)
            ?: Prefs.DEFAULT_VOICE
        val language = Prefs.get(appContext).getString(Prefs.KEY_LANG, Prefs.DEFAULT_LANG)
            ?: Prefs.DEFAULT_LANG
        val livePrompt = LivePromptCore.build(appContext, sessionToolQuery)
        val listener = SessionListener()
        val model = LiveSession.MODELS[liveModelIndex.coerceIn(0, LiveSession.MODELS.size - 1)]
        val s = LiveSession(
            apiKey,
            voice,
            language,
            livePrompt,
            listener,
            onProblem = { msg ->
                if (listener.isCurrent()) Diag.report(appContext, "Connection", msg)
            },
            model = model,
            tools = NovaTools.declarationsFor(sessionToolQuery)
        )
        listener.owner = s
        session = s
        s.connect(handle)
    }

    private inner class SessionListener : LiveSession.Listener {
        lateinit var owner: LiveSession

        fun isCurrent(): Boolean = session === owner

        private fun current(): Boolean = active && isCurrent()

        override fun onOpen() {
            main.post {
                if (current()) callback.onStatus("Connect ho rahi hu…", false)
            }
        }

        override fun onSetupComplete() {
            main.post {
                if (!current()) return@post
                reconnects = 0
                sessionReady = true
                Diag.resolve(appContext, "Connection")
                callback.onStatus("Sun rahi hu… bolo", false)
                GuardianAudioGate.pauseForSession()
                ensureAudio().start()
                val q = wakeQuery
                wakeQuery = null
                if (!q.isNullOrBlank()) {
                    callback.onStatus("Soch rahi hu…", false)
                    session?.sendText(q)
                }
                scheduleIdle(IDLE_INITIAL_MS)
            }
        }

        override fun onAudio(pcm: ByteArray) {
            if (current()) audio?.queuePcm(pcm)
        }

        override fun onInputText(text: String) {
            main.post {
                if (!current()) return@post
                cancelIdle()
                turnCompleted = false
                scheduleIdle(IDLE_INITIAL_MS)
            }
        }

        override fun onOutputText(text: String) {
            main.post {
                if (!current()) return@post
                outputBuf.append(text)
                cancelIdle()
                turnCompleted = false
            }
        }

        override fun onTurnComplete() {
            main.post {
                if (!current()) return@post
                val answer = outputBuf.toString().trim()
                if (answer.isNotEmpty()) {
                    HistoryStore.add(appContext, "Nova", answer, Prefs.persona(appContext).id)
                }
                outputBuf.setLength(0)
                turnCompleted = true
                if (pendingTools == 0 && !playing) scheduleIdle(IDLE_AFTER_TURN_MS)
            }
        }

        override fun onInterrupted() {
            main.post {
                if (!current()) return@post
                audio?.interruptPlayback()
                outputBuf.setLength(0)
                turnCompleted = false
                callback.onStatus("Sun rahi hu…", false)
                scheduleIdle(IDLE_AFTER_TURN_MS)
            }
        }

        override fun onGoAway() {
            main.post {
                if (current()) handleSocketFailure("goAway — server session closing")
            }
        }

        override fun onToolCalls(calls: List<LiveSession.ToolCall>) {
            main.post {
                if (!current()) return@post
                for (call in calls) dispatchTool(call)
            }
        }

        override fun onClosed(reason: String) {
            main.post {
                if (current()) handleSocketFailure(reason)
            }
        }

        override fun onError(message: String) {
            main.post {
                if (current()) handleSocketFailure(message)
            }
        }

        override fun onSlowNetwork(kbps: Double) {
            Diag.report(appContext, "Connection", "Slow network: ~${kbps.toInt()}kbps (background voice)")
        }
    }

    private fun ensureAudio(): AudioEngine {
        audio?.let { return it }
        val engine = AudioEngine(
            onMicChunk = { chunk ->
                val out = VoiceGuardian.feedLiveChunk(appContext, chunk)
                if (active) session?.sendAudio(out)
            },
            onMicLevel = {},
            onPlayLevel = {},
            onPlayingChanged = { isPlaying ->
                main.post {
                    if (!active) return@post
                    playing = isPlaying
                    VoiceGuardian.setAssistantSpeaking(isPlaying)
                    if (isPlaying) {
                        cancelIdle()
                        callback.onStatus("Bol rahi hu…", true)
                    } else {
                        callback.onStatus("Sun rahi hu…", false)
                        if (turnCompleted && pendingTools == 0) scheduleIdle(IDLE_AFTER_TURN_MS)
                    }
                }
            },
            onProblem = { msg ->
                main.post { Diag.report(appContext, "Audio", msg) }
            },
            onMicState = {}
        )
        engine.setBoost(1.2f)
        engine.setNoiseGuard(Prefs.noiseGuard(appContext))
        engine.setBargeInEnabled(Prefs.bargeInEnabled(appContext))
        audio = engine
        return engine
    }

    private fun dispatchTool(call: LiveSession.ToolCall) {
        val guardianBlock = VoiceGuardian.gateTool(appContext, call.name)
        if (guardianBlock != null) {
            sendToolResult(call, guardianBlock)
            return
        }
        val policy = ToolPolicy.policy(appContext, call.name)
        if (policy == ToolPolicy.BLOCK) {
            sendToolResult(
                call,
                JSONObject().put("ok", false).put(
                    "error",
                    "Tool '${call.name}' is blocked by user settings. Tell the user it is blocked in Nova settings."
                )
            )
            return
        }
        if (policy == ToolPolicy.CONFIRM) {
            sendToolResult(
                call,
                JSONObject().put("ok", false).put(
                    "error",
                    "Confirmation needed for '${call.name}', but Nova is running in background without the app screen. " +
                        "Tell the user to open the Nova app and confirm there, or set this tool to Auto in Nova settings."
                )
            )
            return
        }
        pendingTools++
        cancelIdle()
        callback.onStatus("Kaam kar rahi hu…", false)
        executeTool(call) { result ->
            main.post {
                if (!active) return@post
                pendingTools = (pendingTools - 1).coerceAtLeast(0)
                session?.sendToolResponses(listOf(call to result))
                if (pendingTools == 0 && !playing) {
                    callback.onStatus("Sun rahi hu…", false)
                    scheduleIdle(if (turnCompleted) IDLE_AFTER_TURN_MS else IDLE_AFTER_TOOL_MS)
                }
            }
        }
    }

    private fun sendToolResult(call: LiveSession.ToolCall, result: JSONObject) {
        if (!active) return
        session?.sendToolResponses(listOf(call to result))
    }

    private fun executeTool(call: LiveSession.ToolCall, onResult: (JSONObject) -> Unit) {
        val name = call.name
        val args = call.args
        try {
            when (name) {
                "take_photo" -> {
                    val front = args.optString("camera").trim().lowercase(Locale.ROOT) == "front"
                    CameraCapture.capture(appContext, front) { result -> onResult(result) }
                }
                "camera_vision" -> {
                    val mode = args.optString("mode").trim().lowercase(Locale.ROOT).ifEmpty { "look" }
                    if (mode == "stop") {
                        onResult(CameraVision.stop())
                    } else if (mode == "start") {
                        val front = args.optString("camera").trim().lowercase(Locale.ROOT) == "front"
                        CameraVision.start(
                            appContext,
                            front,
                            args.optInt("duration_seconds", 20),
                            onFrame = { frame -> if (active) session?.sendVideoFrame(frame) }
                        ) { result -> onResult(result) }
                    } else {
                        ToolRunner.executeAsync(appContext, name, args) { result -> onResult(result) }
                    }
                }
                "live_screen" -> {
                    val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "start" }
                    when (action) {
                        "stop" -> onResult(LiveScreenShare.stop(appContext))
                        "status" -> onResult(LiveScreenShare.statusJson())
                        else -> {
                            val mode = LiveScreenCore.normalizeMode(args.optString("mode"))
                            var announced = false
                            onResult(
                                LiveScreenShare.start(
                                    appContext,
                                    mode,
                                    args.optInt("duration_seconds", 0),
                                    args.optInt("fps", 0)
                                ) { frame ->
                                    if (!announced) {
                                        announced = true
                                        if (active) session?.sendText(LiveScreenCore.livePrompt(mode))
                                    }
                                    if (active) session?.sendVideoFrame(frame)
                                }
                            )
                        }
                    }
                }
                else -> {
                    if (ToolRunner.isAsync(name)) {
                        ToolRunner.executeAsync(appContext, name, args) { result -> onResult(result) }
                    } else {
                        onResult(ToolRunner.execute(appContext, name, args))
                    }
                }
            }
        } catch (t: Throwable) {
            onResult(
                JSONObject().put("ok", false)
                    .put("error", "Tool '${name}' failed: ${t.message ?: t.javaClass.simpleName}")
            )
        }
    }

    private fun handleSocketFailure(message: String) {
        if (!active || recoverScheduled) return
        val alreadyConnected = message.contains("already connected", ignoreCase = true)
        val goAway = message.contains("goaway", ignoreCase = true)
        val timedOut = message.contains("Setup timeout", ignoreCase = true)
        val expired = !alreadyConnected && (
            message.contains("1008") ||
                message.contains("session not found", ignoreCase = true) ||
                message.contains("expired", ignoreCase = true)
            )
        val networkIssue = isNetworkIssue(message)
        val handle = session?.resumptionHandle
        val maxRetries = when {
            alreadyConnected -> 3
            goAway -> 4
            networkIssue -> 5
            else -> 2
        }
        val canRetry = reconnects < maxRetries &&
            (handle != null || expired || timedOut || !sessionReady || networkIssue || goAway)
        if (!canRetry) {
            failSession(message)
            return
        }
        reconnects++
        recoverScheduled = true
        cancelIdle()
        callback.onStatus(if (networkIssue) "Network ka intezaar…" else "Reconnect ho rahi hu…", false)
        val first = message.lineSequence().firstOrNull().orEmpty().take(120)
        Diag.report(appContext, "Connection", "Background connection retry $reconnects: $first")
        val generation = sessionGeneration
        val badModel = !networkIssue && (
            message.contains("not found", ignoreCase = true) ||
                message.contains("not supported", ignoreCase = true) ||
                message.contains("invalid model", ignoreCase = true)
            )
        if (badModel) liveModelIndex = (liveModelIndex + 1) % LiveSession.MODELS.size
        val nextHandle = if (alreadyConnected) handle else if (expired || timedOut) null else handle
        val delay = when {
            alreadyConnected -> 1000L * reconnects
            goAway -> 700L
            expired || timedOut -> 1500L
            networkIssue -> minOf(5000L, 800L shl (reconnects - 1).coerceAtMost(3))
            else -> 800L
        }
        main.postDelayed({
            recoverScheduled = false
            if (active && generation == sessionGeneration) {
                callback.onStatus("Connect ho rahi hu…", false)
                connect(nextHandle)
            }
        }, delay)
    }

    private fun isNetworkIssue(message: String): Boolean {
        val m = message.lowercase(Locale.US)
        return m.contains("unknownhost") ||
            m.contains("unable to resolve host") ||
            m.contains("no address associated") ||
            m.contains("network is unreachable") ||
            m.contains("no route to host") ||
            m.contains("failed to connect") ||
            m.contains("timeout") ||
            m.contains("socket")
    }

    private fun failSession(raw: String) {
        val first = raw.lineSequence().firstOrNull().orEmpty().take(100)
        finish("error:$first")
    }

    private fun scheduleIdle(delayMs: Long) {
        cancelIdle()
        if (!active || pendingTools > 0 || playing) return
        val r = Runnable {
            idleRunnable = null
            if (active && pendingTools == 0 && !playing) finish("idle")
        }
        idleRunnable = r
        main.postDelayed(r, delayMs)
    }

    private fun cancelIdle() {
        idleRunnable?.let { main.removeCallbacks(it) }
        idleRunnable = null
    }

    private fun finish(reason: String?) {
        if (!active) return
        active = false
        sessionGeneration++
        recoverScheduled = false
        cancelIdle()
        maxRunnable?.let { main.removeCallbacks(it) }
        maxRunnable = null
        try {
            CameraVision.stop()
        } catch (_: Throwable) {
        }
        try {
            LiveScreenShare.stop(appContext)
        } catch (_: Throwable) {
        }
        try {
            session?.disconnect()
        } catch (_: Throwable) {
        }
        session = null
        sessionReady = false
        try {
            audio?.stop()
        } catch (_: Throwable) {
        }
        audio = null
        playing = false
        VoiceGuardian.endLiveSession()
        GuardianAudioGate.resumeAfterSession()
        exitCallAudio()
        callback.onClosed(reason)
    }

    private fun enterCallAudio() {
        try {
            val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return
            if (audioFocusRequest == null) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                audioFocusRequest = req
                manager.requestAudioFocus(req)
            }
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val speaker = manager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                val routed = speaker != null && manager.setCommunicationDevice(speaker)
                if (!routed) {
                    @Suppress("DEPRECATION")
                    manager.isSpeakerphoneOn = true
                }
            } else {
                @Suppress("DEPRECATION")
                manager.isSpeakerphoneOn = true
            }
            try {
                val maxVolume = manager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
                manager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, maxVolume, 0)
            } catch (_: Throwable) {
            }
        } catch (_: Throwable) {
        }
    }

    private fun exitCallAudio() {
        try {
            val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioFocusRequest?.let { req ->
                try {
                    manager?.abandonAudioFocusRequest(req)
                } catch (_: Throwable) {
                }
            }
            audioFocusRequest = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                manager?.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                manager?.isSpeakerphoneOn = false
            }
            manager?.mode = AudioManager.MODE_NORMAL
        } catch (_: Throwable) {
        }
    }
}
