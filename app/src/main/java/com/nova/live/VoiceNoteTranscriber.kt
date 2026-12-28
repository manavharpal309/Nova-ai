package com.nova.live

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import org.json.JSONObject
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object VoiceNoteTranscriber {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun langTag(raw: String): String {
        val v = raw.trim().lowercase(Locale.US)
        return when {
            v.isEmpty() -> ""
            v.startsWith("hi") || v.contains("hindi") -> "hi-IN"
            v.startsWith("en") || v.contains("eng") -> "en-IN"
            v.contains("marathi") -> "mr-IN"
            v.contains("bengali") || v.contains("bangla") -> "bn-IN"
            v.contains("tamil") -> "ta-IN"
            v.contains("telugu") -> "te-IN"
            v.contains("gujarati") -> "gu-IN"
            v.contains("-") && v.length >= 4 -> raw.trim()
            else -> raw.trim()
        }
    }

    private fun summarize(ctx: Context, transcript: String): String {
        if (LlmRouter.hasAnyProvider(ctx)) {
            try {
                val prompt = "Yeh ek voice note ka transcript hai:\n\n" + transcript.take(6000) +
                    "\n\nHinglish me 2-3 line summary do. Agar koi kaam, tareekh, meeting, payment ya action item ho to ek 'Action:' line me batao. Sirf summary aur action likho."
                val ai = LlmRouter.generateText(ctx, prompt, 320).trim()
                if (ai.isNotEmpty()) return ai
            } catch (_: Throwable) {
            }
        }
        val sentences = transcript.split(Regex("[.!?।]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val summary = sentences.take(2).joinToString(". ").ifBlank { transcript.take(240) }
        val actions = sentences.filter {
            Regex("\\b(kal|parso|aaj|tomorrow|today|meeting|remind|yaad|dawai|medicine|paise|pay|bill|bhej|send|call|milte|milna|karna|karo|jana|jaana)\\b", RegexOption.IGNORE_CASE)
                .containsMatchIn(it)
        }.take(2)
        val sb = StringBuilder(summary.take(300))
        if (actions.isNotEmpty()) sb.append("\nAction: ").append(actions.joinToString("; ") { it.take(120) })
        return sb.toString()
    }

    private fun transcribe(ctx: Context, seconds: Int, language: String): JSONObject {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return JSONObject()
                .put("ok", false)
                .put("needs_mic_permission", true)
                .put("error", "Microphone permission OFF hai. Nova Settings > Permissions me Microphone allow karo.")
        }
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            return fail("Speech recognition is device par available nahi hai.")
        }
        val main = Handler(Looper.getMainLooper())
        val done = CountDownLatch(1)
        val cleaned = CountDownLatch(1)
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000L
        val segments = Collections.synchronizedList(mutableListOf<String>())
        val partial = AtomicReference("")
        val problem = AtomicReference<String?>(null)
        val recRef = AtomicReference<SpeechRecognizer?>(null)
        val lang = langTag(language)

        fun buildIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            if (lang.isNotEmpty()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        }

        val listener = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) partial.set(text)
            }

            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    segments.add(text)
                    partial.set("")
                }
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining > 2000L) {
                    main.postDelayed({
                        try {
                            recRef.get()?.startListening(buildIntent())
                        } catch (_: Throwable) {
                        }
                    }, 350L)
                } else {
                    done.countDown()
                }
            }

            override fun onError(error: Int) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        val captured = partial.get()
                        if (captured.isNotBlank()) {
                            segments.add(captured)
                            partial.set("")
                        }
                        if (remaining > 2000L) {
                            main.postDelayed({
                                try {
                                    recRef.get()?.startListening(buildIntent())
                                } catch (_: Throwable) {
                                }
                            }, 350L)
                        } else {
                            done.countDown()
                        }
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        problem.set("Microphone permission nahi mili.")
                        done.countDown()
                    }
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_SERVER,
                    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                        val captured = partial.get()
                        if (captured.isNotBlank()) {
                            segments.add(captured)
                            partial.set("")
                        }
                        if (segments.isNotEmpty()) {
                            done.countDown()
                        } else if (remaining > 4000L) {
                            main.postDelayed({
                                try {
                                    recRef.get()?.startListening(buildIntent())
                                } catch (_: Throwable) {
                                }
                            }, 500L)
                        } else {
                            problem.set("Speech recognition network/server error ($error).")
                            done.countDown()
                        }
                    }
                    else -> {
                        if (remaining > 3000L) {
                            main.postDelayed({
                                try {
                                    recRef.get()?.startListening(buildIntent())
                                } catch (_: Throwable) {
                                }
                            }, 400L)
                        } else {
                            done.countDown()
                        }
                    }
                }
            }
        }

        main.post {
            try {
                val rec = SpeechRecognizer.createSpeechRecognizer(ctx)
                recRef.set(rec)
                rec.setRecognitionListener(listener)
                rec.startListening(buildIntent())
            } catch (t: Throwable) {
                problem.set("Speech recognizer start nahi hua: ${t.message ?: t.javaClass.simpleName}")
                done.countDown()
            }
        }
        try {
            done.await(seconds * 1000L + 3000L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        main.post {
            try {
                recRef.get()?.stopListening()
            } catch (_: Throwable) {
            }
            try {
                recRef.get()?.destroy()
            } catch (_: Throwable) {
            }
            recRef.set(null)
            cleaned.countDown()
        }
        try {
            cleaned.await(1500L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        val parts = mutableListOf<String>()
        synchronized(segments) { parts.addAll(segments) }
        val p = partial.get()
        if (p.isNotBlank()) parts.add(p)
        val transcript = parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        if (transcript.isBlank()) {
            return fail(
                problem.get()
                    ?: "Kuch sunai nahi diya. Voice note ko speaker par play karo aur phir try karo (volume thoda loud rakho)."
            )
        }
        val summary = summarize(ctx, transcript)
        return ok("Transcript:\n$transcript\n\nSummary:\n$summary")
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        return try {
            val action = args.optString("action").trim().lowercase(Locale.US).ifEmpty { "transcribe" }
            if (action != "transcribe" && action != "listen" && action != "run") {
                return fail("Unknown voice_note_transcribe action: $action. Use transcribe.")
            }
            val seconds = args.optInt("seconds", 20).coerceIn(5, 60)
            transcribe(ctx, seconds, args.optString("language").trim())
        } catch (t: Throwable) {
            fail("Voice note transcription failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
