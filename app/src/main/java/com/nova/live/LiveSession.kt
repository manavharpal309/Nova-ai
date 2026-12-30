package com.nova.live

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class LiveSession(
    private val apiKey: String,
    private val voice: String,
    private val language: String,
    private val systemPrompt: String,
    private val listener: Listener,
    private val onProblem: (String) -> Unit = {},
    private val model: String = MODEL,
    private val tools: JSONArray = NovaTools.declarations()
) {
    @Volatile
    private var lastLiveTokens = 0
    @Volatile
    private var lastLivePromptTokens = 0
    @Volatile
    private var lastLiveCompletionTokens = 0

    interface Listener {
        fun onOpen()
        fun onSetupComplete()
        fun onAudio(pcm: ByteArray)
        fun onInputText(text: String)
        fun onOutputText(text: String)
        fun onTurnComplete()
        fun onInterrupted()
        fun onGoAway()
        fun onToolCalls(calls: List<ToolCall>)
        fun onClosed(reason: String)
        fun onError(message: String)
        fun onSlowNetwork(kbps: Double) {}
    }

    data class ToolCall(val id: String, val name: String, val args: JSONObject)

    companion object {
        const val MODEL = "models/gemini-3.8-live"
        val MODELS = listOf(
            MODEL,
            "models/gemini-live-1",
            "models/gemini-4-live"
        )
        private const val URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val SETUP_TIMEOUT_MS = 12000L

        private val ipv4FirstDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val all = Dns.SYSTEM.lookup(hostname)
                if (all.size < 2) return all
                return all.sortedBy { if (it is Inet4Address) 0 else 1 }
            }
        }

        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .dns(ipv4FirstDns)
                .connectTimeout(8, TimeUnit.SECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }

    @Volatile
    var resumptionHandle: String? = null
        private set

    val voiceName: String
        get() = voice

    @Volatile
    var active = false
        private set

    @Volatile
    private var ready = false

    private val pendingText = mutableListOf<String>()
    private val audioWindow = mutableListOf<Pair<Long, Int>>()
    @Volatile
    private var lastSlowNoticeAt = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private var setupTimeout: Runnable? = null
    private var setupBytes = 0
    private var setupSent = false
    private var preReadyFrames = 0
    private var serverClosing = ""

    private var webSocket: WebSocket? = null

    private fun cancelSetupTimeout() {
        setupTimeout?.let { mainHandler.removeCallbacks(it) }
        setupTimeout = null
    }

    private fun armSetupTimeout(ws: WebSocket) {
        cancelSetupTimeout()
        val timeout = Runnable {
            setupTimeout = null
            if (webSocket === ws && active && !ready) {
                active = false
                try {
                    ws.close(1000, "setup timeout")
                } catch (_: Exception) {
                }
                mainHandler.postDelayed({
                    try {
                        ws.cancel()
                    } catch (_: Exception) {
                    }
                }, 1500)
                val extra = StringBuilder()
                    .append("setup ").append(setupBytes).append('B')
                    .append(" sent=").append(setupSent)
                    .append(" rx=").append(preReadyFrames)
                if (serverClosing.isNotEmpty()) extra.append(' ').append(serverClosing)
                listener.onError("Setup timeout — server ne jawab nahi diya (${extra})")
            }
        }
        setupTimeout = timeout
        mainHandler.postDelayed(timeout, SETUP_TIMEOUT_MS)
    }

    fun connect(handle: String? = null) {
        active = true
        ready = false
        setupBytes = 0
        setupSent = false
        preReadyFrames = 0
        serverClosing = ""
        resumptionHandle = null
        synchronized(audioWindow) { audioWindow.clear() }
        lastSlowNoticeAt = 0L
        val request = Request.Builder()
            .url("$URL?key=$apiKey")
            .build()

        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!active) {
                    try {
                        webSocket.close(1000, "cancelled")
                    } catch (_: Exception) {
                    }
                    return
                }
                sendSetup(webSocket, handle)
                armSetupTimeout(webSocket)
                listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!ready) preReadyFrames++
                handleServerMessage(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (!ready) preReadyFrames++
                handleServerMessage(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (!ready) serverClosing = "closing $code ${reason.take(48)}".trim()
                try {
                    webSocket.close(1000, null)
                } catch (_: Exception) {
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                cancelSetupTimeout()
                if (active) {
                    active = false
                    listener.onClosed("close code $code — ${reason.ifBlank { "no reason" }}")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                cancelSetupTimeout()
                if (active) {
                    active = false
                    val raw = StringBuilder()
                    raw.append(t.javaClass.simpleName).append(": ").append(t.message ?: "unknown error")
                    response?.let { r ->
                        raw.append("\nHTTP ").append(r.code).append(' ').append(r.message)
                        try {
                            val body = r.body?.string()
                            if (!body.isNullOrBlank()) raw.append("\n\n").append(body.take(4000))
                        } catch (_: Exception) {
                        }
                    }
                    listener.onError(raw.toString())
                }
            }
        })
        webSocket = ws
    }

    fun sendAudio(pcm: ByteArray) {
        if (!active || !ready) return
        val data = Base64.encodeToString(pcm, Base64.NO_WRAP)
        webSocket?.send(
            "{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"" +
                data + "\"}}}"
        )
    }

    fun sendVideoFrame(jpeg: ByteArray) {
        if (!active || !ready) return
        val data = Base64.encodeToString(jpeg, Base64.NO_WRAP)
        val message = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "video",
                JSONObject()
                    .put("mimeType", "image/jpeg")
                    .put("data", data)
            )
        )
        webSocket?.send(message.toString())
    }

    fun sendAudioStreamEnd() {
        if (!active) return
        webSocket?.send(
            JSONObject()
                .put("realtimeInput", JSONObject().put("audioStreamEnd", true))
                .toString()
        )
    }

    fun sendText(text: String) {
        if (!active) return
        if (!ready) {
            synchronized(pendingText) { pendingText.add(text) }
            return
        }
        sendClientText(text)
    }

    private fun sendClientText(text: String) {
        val message = JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", text))
                            )
                    )
                )
                .put("turnComplete", true)
        )
        webSocket?.send(message.toString())
    }

    fun disconnect() {
        active = false
        ready = false
        cancelSetupTimeout()
        synchronized(pendingText) { pendingText.clear() }
        try {
            webSocket?.close(1000, "client stopped")
        } catch (_: Exception) {
        }
        webSocket = null
    }

    private fun recordAudioBytes(bytes: Int) {
        val now = SystemClock.elapsedRealtime()
        synchronized(audioWindow) {
            audioWindow.add(now to bytes)
            while (audioWindow.isNotEmpty() && now - audioWindow.first().first > 6000L) {
                audioWindow.removeAt(0)
            }
            val span = if (audioWindow.isEmpty()) 0L else now - audioWindow.first().first
            var total = 0
            for (entry in audioWindow) total += entry.second
            if (span >= 5000L && total > 0) {
                val bytesPerSec = total * 1000.0 / span
                if (bytesPerSec < 36000.0 && now - lastSlowNoticeAt > 20000L) {
                    lastSlowNoticeAt = now
                    listener.onSlowNetwork(bytesPerSec * 8.0 / 1000.0)
                }
            }
        }
    }

    private fun sendSetup(ws: WebSocket, handle: String?) {
        val speechConfig = JSONObject()
            .put(
                "voiceConfig",
                JSONObject().put(
                    "prebuiltVoiceConfig",
                    JSONObject().put("voiceName", voice)
                )
            )
            .put("languageCode", language)

        val generationConfig = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", speechConfig)

        val setup = JSONObject()
            .put("model", model)
            .put("generationConfig", generationConfig)
            .put(
                "tools",
                JSONArray().put(JSONObject().put("functionDeclarations", tools))
            )
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", systemPrompt))
                )
            )
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("sessionResumption", if (handle != null) JSONObject().put("handle", handle) else JSONObject())
            .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))

        val payload = JSONObject().put("setup", setup).toString()
        setupBytes = payload.length
        setupSent = ws.send(payload)
    }

    fun sendToolResponses(responses: List<Pair<ToolCall, JSONObject>>) {
        if (!active || responses.isEmpty()) return
        val arr = JSONArray()
        for ((call, result) in responses) {
            arr.put(
                JSONObject()
                    .put("id", call.id)
                    .put("name", call.name)
                    .put("response", result)
            )
        }
        webSocket?.send(
            JSONObject()
                .put("toolResponse", JSONObject().put("functionResponses", arr))
                .toString()
        )
    }

    private fun parseToolCall(fc: JSONObject): ToolCall? {
        val name = fc.optString("name", "")
        if (name.isEmpty()) return null
        val id = fc.optString("id", "").ifEmpty { "call_${System.nanoTime()}" }
        val args = fc.optJSONObject("args") ?: JSONObject()
        return ToolCall(id, name, args)
    }

    private fun handleServerMessage(text: String) {
        try {
            val message = JSONObject(text)

            if (message.has("error")) {
                listener.onError(message.toString())
                return
            }

            if (message.has("setupComplete")) {
                cancelSetupTimeout()
                ready = true
                UsageStats.record(NovaApp.appContext, "Gemini Live", true)
                listener.onSetupComplete()
                val queued = synchronized(pendingText) {
                    val copy = pendingText.toList()
                    pendingText.clear()
                    copy
                }
                queued.forEach { sendClientText(it) }
                return
            }

            message.optJSONObject("usageMetadata")?.let { usage ->
                val total = usage.optInt("totalTokenCount", 0)
                val prompt = usage.optInt("promptTokenCount", 0)
                val completion = usage.optInt("candidatesTokenCount", 0)
                val deltaTotal = (total - lastLiveTokens).coerceAtLeast(0)
                if (deltaTotal > 0) {
                    val deltaPrompt = (prompt - lastLivePromptTokens).coerceAtLeast(0)
                    val deltaCompletion = (completion - lastLiveCompletionTokens).coerceAtLeast(0)
                    lastLiveTokens = total
                    lastLivePromptTokens = prompt
                    lastLiveCompletionTokens = completion
                    UsageStats.addTokens(
                        NovaApp.appContext,
                        "Gemini Live",
                        promptTokens = deltaPrompt,
                        completionTokens = deltaCompletion,
                        totalTokens = deltaTotal
                    )
                }
            }

            message.optJSONObject("sessionResumptionUpdate")?.let { update ->
                val handle = update.optString("newHandle", "")
                if (update.optBoolean("resumable") && handle.isNotEmpty()) {
                    resumptionHandle = handle
                } else if (!update.optBoolean("resumable")) {
                    resumptionHandle = null
                }
            }

            if (message.has("goAway")) listener.onGoAway()

            message.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
                val parsed = mutableListOf<ToolCall>()
                for (i in 0 until calls.length()) {
                    calls.optJSONObject(i)?.let { fc ->
                        parseToolCall(fc)?.let { parsed.add(it) }
                    }
                }
                if (parsed.isNotEmpty()) listener.onToolCalls(parsed)
            }

            val content = message.optJSONObject("serverContent") ?: return

            content.optJSONObject("inputTranscription")?.let {
                val t = it.optString("text", "")
                if (t.isNotEmpty()) listener.onInputText(t)
            }

            val inlineCalls = mutableListOf<ToolCall>()
            content.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val piece = part.optString("text", "")
                    if (piece.isNotEmpty()) listener.onOutputText(piece)
                    part.optJSONObject("functionCall")?.let { fc ->
                        parseToolCall(fc)?.let { inlineCalls.add(it) }
                    }
                    val inline = part.optJSONObject("inlineData") ?: continue
                    val data = inline.optString("data", "")
                    if (data.isNotEmpty()) {
                        val pcm = Base64.decode(data, Base64.DEFAULT)
                        recordAudioBytes(pcm.size)
                        listener.onAudio(pcm)
                    }
                }
            }
            if (inlineCalls.isNotEmpty()) listener.onToolCalls(inlineCalls)

            content.optJSONObject("outputTranscription")?.let {
                val t = it.optString("text", "")
                if (t.isNotEmpty()) listener.onOutputText(t)
            }

            if (content.optBoolean("interrupted")) listener.onInterrupted()
            if (content.optBoolean("turnComplete")) listener.onTurnComplete()
        } catch (t: Exception) {
            onProblem("Server message parse fail: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
