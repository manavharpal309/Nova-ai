package com.nova.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

object Updater {
    const val DEFAULT_FEED_URL = "https://raw.githubusercontent.com/manavharpal309/Nova-ai/main/update.json"
    const val ACTION_DIRECT_UPDATE = "com.nova.live.action.DIRECT_UPDATE"
    const val EXTRA_DIRECT_UPDATE = "direct_update"
    private const val UA = "Nova/2.47 (Android)"
    private const val UPDATE_NOTIF_ID = 7741
    private const val UPDATE_AVAILABLE_NOTIF_ID = 7742
    private const val UPDATE_CHANNEL = "nova_update"
    private const val CHUNK_SIZE = 512L * 1024L
    private const val PARALLEL_CHUNKS = 16
    private const val CHUNK_ATTEMPTS = 6
    private const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val NOTIFY_COOLDOWN_MS = 12L * 60L * 60L * 1000L
    @Volatile private var downloadInProgress = false
    private val main = Handler(Looper.getMainLooper())

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    data class Info(
        val versionCode: Int,
        val versionName: String,
        val url: String,
        val notes: String,
        val sha256: String
    )

    private fun appCtx(context: Context): Context = context.applicationContext

    fun feedUrl(ctx: Context): String =
        Prefs.get(ctx).getString(Prefs.KEY_UPDATE_URL, "").orEmpty().trim().ifEmpty { DEFAULT_FEED_URL }

    fun saveFeedUrl(ctx: Context, url: String) {
        Prefs.get(ctx).edit().putString(Prefs.KEY_UPDATE_URL, url.trim()).apply()
    }

    fun currentVersionCode(ctx: Context): Long = try {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    } catch (_: Throwable) {
        0L
    }

    fun currentVersionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (_: Throwable) {
        "?"
    }

    private fun parseFeed(ctx: Context, raw: String): JSONObject {
        val root = try {
            JSONObject(raw)
        } catch (_: Throwable) {
            return JSONObject().put("ok", false).put("error", "Update feed valid JSON nahi hai")
        }
        val obj = root.optJSONObject("latest") ?: root
        val versionCode = obj.optInt("versionCode", obj.optInt("version_code", 0))
        val versionName = obj.optString("versionName", obj.optString("version", "")).trim()
        val url = obj.optString("url", obj.optString("apk", obj.optString("apkUrl", ""))).trim()
        val notes = obj.optString("notes", obj.optString("changelog", "")).trim()
        val sha = obj.optString("sha256", "").trim()
        if (versionCode <= 0) {
            return JSONObject().put("ok", false).put("error", "Feed me versionCode missing ya invalid hai")
        }
        if (versionName.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "Feed me versionName missing hai")
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return JSONObject().put("ok", false).put("error", "Feed me APK ka valid http(s) URL missing hai")
        }
        val current = currentVersionCode(ctx).toInt()
        val available = versionCode > current
        return JSONObject()
            .put("ok", true)
            .put("available", available)
            .put("versionCode", versionCode)
            .put("versionName", versionName)
            .put("url", url)
            .put("notes", notes)
            .put("sha256", sha)
            .put("currentCode", current)
            .put("currentName", currentVersionName(ctx))
    }

    fun check(ctx: Context, url: String): JSONObject {
        val feed = url.trim().ifEmpty { DEFAULT_FEED_URL }
        if (!feed.startsWith("http://") && !feed.startsWith("https://")) {
            return JSONObject().put("ok", false).put("error", "Feed URL http:// ya https:// se start hona chahiye")
        }
        return try {
            val request = Request.Builder()
                .url(feed)
                .header("User-Agent", UA)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return JSONObject().put("ok", false)
                        .put("error", "Update feed HTTP ${response.code}")
                }
                parseFeed(ctx, raw)
            }
        } catch (t: Throwable) {
            JSONObject().put("ok", false)
                .put("error", "Update check failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    private fun apkFile(ctx: Context): File {
        val dir = File(ctx.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "nova-update.apk")
    }

    private fun probeSize(url: String): Pair<Long, Boolean> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Range", "bytes=0-0")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 206) {
                val total = response.header("Content-Range").orEmpty()
                    .substringAfterLast('/').toLongOrNull() ?: -1L
                return total to (total > 0L)
            }
            if (response.isSuccessful) {
                return (response.body?.contentLength() ?: -1L) to false
            }
            if (response.code != 416) throw IllegalStateException("APK download HTTP ${response.code}")
        }
        return -1L to false
    }

    private fun downloadSingle(url: String, temp: File, onProgress: (Int) -> Unit) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("APK download HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("APK download body missing")
            val total = body.contentLength()
            var done = 0L
            var lastPct = -1
            FileOutputStream(temp).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        done += read
                        if (total > 0L) {
                            val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                try {
                                    onProgress(pct)
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun downloadChunk(
        url: String,
        start: Long,
        end: Long,
        temp: File,
        progress: AtomicLong,
        report: (Long) -> Unit
    ) {
        val expected = end - start
        var lastError: Throwable? = null
        for (attempt in 1..CHUNK_ATTEMPTS) {
            var written = 0L
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", UA)
                    .header("Range", "bytes=$start-${end - 1}")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.code != 206) throw IllegalStateException("Chunk HTTP ${response.code}")
                    val body = response.body ?: throw IllegalStateException("Chunk body missing")
                    RandomAccessFile(temp, "rw").use { raf ->
                        raf.seek(start)
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                raf.write(buffer, 0, read)
                                written += read
                                report(progress.addAndGet(read.toLong()))
                            }
                        }
                    }
                }
                if (written != expected) throw IllegalStateException("Chunk adhura reh gaya")
                return
            } catch (t: Throwable) {
                lastError = t
                progress.addAndGet(-written)
                if (attempt < CHUNK_ATTEMPTS) {
                    try {
                        Thread.sleep(minOf(1000L * attempt, 4000L))
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }
        throw lastError ?: IllegalStateException("Chunk download failed")
    }

    private fun downloadParallel(url: String, total: Long, temp: File, onProgress: (Int) -> Unit) {
        RandomAccessFile(temp, "rw").use { it.setLength(total) }
        val progress = AtomicLong(0L)
        val lastPct = AtomicInteger(-1)
        val report: (Long) -> Unit = { done ->
            val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
            if (lastPct.getAndSet(pct) != pct) {
                try {
                    onProgress(pct)
                } catch (_: Throwable) {
                }
            }
        }
        val pool = Executors.newFixedThreadPool(PARALLEL_CHUNKS) { r ->
            Thread(r, "nova-update-part").apply { isDaemon = true }
        }
        try {
            val futures = ArrayList<Future<*>>()
            var start = 0L
            while (start < total) {
                val end = minOf(start + CHUNK_SIZE, total)
                val s = start
                val e = end
                futures.add(pool.submit(Runnable { downloadChunk(url, s, e, temp, progress, report) }))
                start = end
            }
            for (future in futures) {
                try {
                    future.get()
                } catch (e: ExecutionException) {
                    throw (e.cause ?: e)
                }
            }
            report(total)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun download(ctx: Context, url: String, onProgress: (Int) -> Unit): File {
        val target = apkFile(ctx)
        val temp = File(target.parentFile, "nova-update.apk.tmp")
        if (temp.exists()) temp.delete()
        val (total, ranged) = probeSize(url)
        if (ranged && total > 2L * 1024L * 1024L) {
            downloadParallel(url, total, temp, onProgress)
        } else {
            downloadSingle(url, temp, onProgress)
        }
        val size = temp.length()
        if (size < 10_000L) {
            temp.delete()
            throw IllegalStateException("Downloaded APK bahut chhota hai")
        }
        if (total > 0L && size != total) {
            temp.delete()
            throw IllegalStateException("APK download adhura hai ($size/$total)")
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        return target
    }

    private fun notifyDownload(ctx: Context, pct: Int) {
        NovaNotify.notify(
            ctx,
            UPDATE_NOTIF_ID,
            "Nova update download",
            "$pct% complete — download chal raha hai, app khuli rakho",
            ongoing = true
        )
    }

    private fun cancelDownloadNotif(ctx: Context) {
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.cancel(UPDATE_NOTIF_ID)
        } catch (_: Throwable) {
        }
    }

    private fun launchInstaller(ctx: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !ctx.packageManager.canRequestPackageInstalls()
        ) {
            val settings = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(settings)
            return "Install permission on karo (Settings khul gayi), phir Check update dobara dabao"
        }
        val uri = Uri.parse("content://${ctx.packageName}.updates/nova-update.apk")
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(intent)
        return "Naya version download ho gaya — install prompt khol diya, Install dabao"
    }

    private fun ensureUpdateChannel(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(UPDATE_CHANNEL) == null) {
                val ch = NotificationChannel(
                    UPDATE_CHANNEL,
                    "Nova Updates",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
                ch.description = "Nova app update notifications"
                nm.createNotificationChannel(ch)
            }
        } catch (_: Throwable) {
        }
    }

    private fun cancelAvailableNotif(ctx: Context) {
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.cancel(UPDATE_AVAILABLE_NOTIF_ID)
        } catch (_: Throwable) {
        }
    }

    private fun notifyAvailable(ctx: Context, result: JSONObject) {
        try {
            ensureUpdateChannel(ctx)
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val versionName = result.optString("versionName", "Naya")
            val notes = result.optString("notes", "").trim()
            val launch = Intent(ctx, MainActivity::class.java).apply {
                action = ACTION_DIRECT_UPDATE
                putExtra(EXTRA_DIRECT_UPDATE, true)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pi = PendingIntent.getActivity(
                ctx,
                UPDATE_AVAILABLE_NOTIF_ID,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(ctx, UPDATE_CHANNEL)
            } else {
                Notification.Builder(ctx)
            }
            val detail = if (notes.isBlank()) {
                "Tap karo — direct download aur install prompt kholo"
            } else {
                "Tap karo — direct download. $notes"
            }
            builder.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Nova $versionName update available")
                .setContentText("Tap karo — direct download aur install")
                .setStyle(Notification.BigTextStyle().bigText("Nova $versionName update available. $detail"))
                .setAutoCancel(true)
                .setContentIntent(pi)
            nm.notify(UPDATE_AVAILABLE_NOTIF_ID, builder.build())
        } catch (_: Throwable) {
        }
    }

    fun autoCheckAndNotify(ctx0: Context, force: Boolean = false) {
        val ctx = appCtx(ctx0)
        val prefs = Prefs.get(ctx)
        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong(Prefs.KEY_UPDATE_LAST_CHECK, 0L)
        if (!force && lastCheck > 0L && lastCheck <= now && now - lastCheck < AUTO_CHECK_INTERVAL_MS) return
        Thread {
            try {
                val result = check(ctx, feedUrl(ctx))
                if (!result.optBoolean("ok", false)) return@Thread
                Prefs.get(ctx).edit().putLong(Prefs.KEY_UPDATE_LAST_CHECK, System.currentTimeMillis()).apply()
                if (!result.optBoolean("available", false)) {
                    cancelAvailableNotif(ctx)
                    return@Thread
                }
                if (downloadInProgress) return@Thread
                val code = result.optInt("versionCode", 0)
                if (code <= 0) return@Thread
                val p = Prefs.get(ctx)
                val lastCode = p.getInt(Prefs.KEY_UPDATE_NOTIFIED_CODE, 0)
                val lastAt = p.getLong(Prefs.KEY_UPDATE_NOTIFIED_AT, 0L)
                if (lastCode == code && lastAt > 0L && lastAt <= now && now - lastAt < NOTIFY_COOLDOWN_MS) {
                    return@Thread
                }
                p.edit()
                    .putInt(Prefs.KEY_UPDATE_NOTIFIED_CODE, code)
                    .putLong(Prefs.KEY_UPDATE_NOTIFIED_AT, now)
                    .apply()
                notifyAvailable(ctx, result)
            } catch (_: Throwable) {
            }
        }.start()
    }

    fun checkAndInstall(
        ctx0: Context,
        url: String,
        callback: (Boolean, String) -> Unit,
        onProgress: (Int) -> Unit = {}
    ) {
        val ctx = appCtx(ctx0)
        downloadInProgress = true
        cancelAvailableNotif(ctx)
        Thread {
            var ok = false
            var message = ""
            var notifyShown = false
            try {
                val result = check(ctx, url)
                if (!result.optBoolean("ok", false)) {
                    message = result.optString("error", "Update check failed")
                } else if (!result.optBoolean("available", false)) {
                    cancelAvailableNotif(ctx)
                    message = "Aap latest version (${result.optString("currentName", currentVersionName(ctx))}) par ho"
                    ok = true
                } else {
                    val info = Info(
                        versionCode = result.optInt("versionCode", 0),
                        versionName = result.optString("versionName"),
                        url = result.optString("url"),
                        notes = result.optString("notes"),
                        sha256 = result.optString("sha256")
                    )
                    notifyShown = true
                    notifyDownload(ctx, 0)
                    val file = download(ctx, info.url) { pct ->
                        notifyDownload(ctx, pct)
                        try {
                            onProgress(pct)
                        } catch (_: Throwable) {
                        }
                    }
                    notifyShown = false
                    cancelDownloadNotif(ctx)
                    if (info.sha256.isNotBlank() &&
                        !sha256(file).equals(info.sha256, ignoreCase = true)
                    ) {
                        file.delete()
                        throw IllegalStateException("SHA-256 match nahi hua — download reject kiya")
                    }
                    val archive = try {
                        ctx.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                    } catch (_: Throwable) {
                        null
                    }
                    if (archive != null) {
                        if (archive.packageName != ctx.packageName) {
                            file.delete()
                            throw IllegalStateException("APK ka package name match nahi hua")
                        }
                        val apkCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode
                        else {
                            @Suppress("DEPRECATION")
                            archive.versionCode.toLong()
                        }
                        if (apkCode.toInt() != info.versionCode) {
                            file.delete()
                            throw IllegalStateException("APK versionCode feed se match nahi hua")
                        }
                    }
                    message = launchInstaller(ctx)
                    ok = true
                }
            } catch (t: Throwable) {
                message = "Update failed: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                downloadInProgress = false
                if (notifyShown) cancelDownloadNotif(ctx)
            }
            main.post { callback(ok, message) }
        }.start()
    }
}
