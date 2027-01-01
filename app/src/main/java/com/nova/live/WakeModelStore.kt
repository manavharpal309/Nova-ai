package com.nova.live

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

object WakeModelStore {

    private const val MODEL_NAME = "vosk-model-small-en-us-0.15"
    private const val MODEL_URL =
        "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    private const val MARKER_MODEL = "am/final.mdl"
    private const val MARKER_CONF = "conf/model.conf"
    private const val MIN_ZIP_BYTES = 20_000_000L
    private val LEGACY_MODELS = listOf("vosk-model-small-en-in-0.4")

    private val busy = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    fun modelDir(context: Context): File = File(context.filesDir, MODEL_NAME)

    fun isReady(context: Context): Boolean {
        val dir = modelDir(context)
        return File(dir, MARKER_MODEL).isFile && File(dir, MARKER_CONF).isFile
    }

    fun isDownloading(): Boolean = busy.get()

    fun ensure(
        context: Context,
        onProgress: (Int) -> Unit,
        onReady: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (isReady(context)) {
            val app = context.applicationContext
            Thread({ cleanupLegacy(app) }, "NovaWakeModelCleanup").start()
            main.post { onReady() }
            return
        }
        if (!busy.compareAndSet(false, true)) {
            main.post { onError("Wake model download pehle se chal raha hai") }
            return
        }
        val app = context.applicationContext
        Thread({
            var err: String? = null
            try {
                cleanupLegacy(app)
                downloadAndExtract(app) { pct ->
                    main.post { onProgress(pct) }
                }
            } catch (t: Throwable) {
                err = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            } finally {
                busy.set(false)
            }
            val error = err
            main.post {
                if (error == null && isReady(app)) {
                    onReady()
                } else {
                    onError(error ?: "Wake model extract nahi hua")
                }
            }
        }, "NovaWakeModel").start()
    }

    private fun cleanupLegacy(context: Context) {
        for (name in LEGACY_MODELS) {
            try {
                val dir = File(context.filesDir, name)
                if (dir.exists()) dir.deleteRecursively()
            } catch (_: Throwable) {
            }
        }
    }

    private fun downloadAndExtract(context: Context, progress: (Int) -> Unit) {
        val cache = File(context.cacheDir, "wake-model.zip.part")
        if (cache.exists()) cache.delete()
        val tmp = File(context.filesDir, "$MODEL_NAME.tmp")
        try {
            val conn = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "NovaAndroid/2.19")
                setRequestProperty("Accept-Encoding", "identity")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("Wake model download HTTP $code")
                }
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    FileOutputStream(cache).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var sum = 0L
                        var lastPct = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            sum += n
                            if (total > 0L) {
                                val pct = ((sum * 100) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct && (pct % 2 == 0 || pct == 100)) {
                                    lastPct = pct
                                    progress(pct)
                                }
                            }
                        }
                    }
                }
            } finally {
                try {
                    conn.disconnect()
                } catch (_: Throwable) {
                }
            }
            if (cache.length() < MIN_ZIP_BYTES) {
                throw IllegalStateException("Wake model file adhuri hai")
            }
            if (tmp.exists()) tmp.deleteRecursively()
            if (!tmp.mkdirs()) {
                throw IllegalStateException("Wake model folder nahi ban paya")
            }
            ZipInputStream(cache.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.replace('\\', '/')
                    if (name.contains("..")) {
                        zip.closeEntry()
                        continue
                    }
                    val outFile = File(tmp, name)
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { o ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = zip.read(buf)
                                if (n <= 0) break
                                o.write(buf, 0, n)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            val target = modelDir(context)
            if (target.exists()) target.deleteRecursively()
            val root = File(tmp, MODEL_NAME)
            if (root.isDirectory) {
                if (!root.renameTo(target)) {
                    root.copyRecursively(target, overwrite = true)
                    root.deleteRecursively()
                }
            } else {
                if (!tmp.renameTo(target)) {
                    tmp.copyRecursively(target, overwrite = true)
                }
            }
            if (!isReady(context)) {
                if (target.exists()) target.deleteRecursively()
                throw IllegalStateException("Wake model extract ke baad files missing hain")
            }
        } finally {
            try {
                if (tmp.exists()) tmp.deleteRecursively()
            } catch (_: Throwable) {
            }
            try {
                if (cache.exists()) cache.delete()
            } catch (_: Throwable) {
            }
        }
    }
}
