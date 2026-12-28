package com.nova.live

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

object Updater {
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val main = Handler(Looper.getMainLooper())

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(240, TimeUnit.SECONDS)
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
        Prefs.get(ctx).getString(Prefs.KEY_UPDATE_URL, "").orEmpty().trim()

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
        val feed = url.trim()
        if (feed.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "Pehle update feed URL save karo")
        }
        if (!feed.startsWith("http://") && !feed.startsWith("https://")) {
            return JSONObject().put("ok", false).put("error", "Feed URL http:// ya https:// se start hona chahiye")
        }
        return try {
            val request = Request.Builder()
                .url(feed)
                .header("User-Agent", "Nova/2.25 (Android)")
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

    private fun download(ctx: Context, url: String): File {
        val target = apkFile(ctx)
        val temp = File(target.parentFile, "nova-update.apk.tmp")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Nova/2.25 (Android)")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("APK download HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("APK download body missing")
            FileOutputStream(temp).use { out ->
                body.byteStream().use { input -> input.copyTo(out) }
            }
        }
        if (temp.length() < 10_000L) {
            temp.delete()
            throw IllegalStateException("Downloaded APK bahut chhota hai")
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        return target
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

    fun checkAndInstall(ctx0: Context, url: String, callback: (Boolean, String) -> Unit) {
        val ctx = appCtx(ctx0)
        Thread {
            var ok = false
            var message: String
            try {
                val result = check(ctx, url)
                if (!result.optBoolean("ok", false)) {
                    message = result.optString("error", "Update check failed")
                } else if (!result.optBoolean("available", false)) {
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
                    val file = download(ctx, info.url)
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
            }
            main.post { callback(ok, message) }
        }.start()
    }
}
