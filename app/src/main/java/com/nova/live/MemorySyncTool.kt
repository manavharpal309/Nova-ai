package com.nova.live

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object MemorySyncTool {

    private const val PREFIX = "NOVA1:"
    private const val PBKDF2_ITERATIONS = 60_000
    private const val MIME_BLOB = "application/octet-stream"
    private const val MIME_XML = "application/xml; charset=utf-8"

    private val SETTING_KEYS = setOf(
        Prefs.KEY_LANG, Prefs.KEY_VOICE, Prefs.KEY_PERSONA, Prefs.KEY_PROMPT, Prefs.KEY_WAKE,
        Prefs.KEY_WAKE_OFFLINE, Prefs.KEY_WAKE_WORD, Prefs.KEY_WAKE_SENSITIVITY,
        Prefs.KEY_WAKE_BATTERY_SAVER,
        Prefs.KEY_BARGE_IN, Prefs.KEY_NOISE_GUARD, Prefs.KEY_MEMORY_ENABLED,
        Prefs.KEY_AVATAR_OUTFIT, Prefs.KEY_AVATAR_HAIR, Prefs.KEY_AVATAR_EYES,
        Prefs.KEY_AVATAR_BG, Prefs.KEY_AGENT_MAX_STEPS, Prefs.KEY_AGENT_TIME_BUDGET,
        Prefs.KEY_AGENT_VERIFY, Prefs.KEY_AGENT_CLARIFY, Prefs.KEY_CALL_ASSISTANT,
        Prefs.KEY_CALL_SCREEN_UNKNOWN, Prefs.KEY_CALL_SCREEN_SPAM, Prefs.KEY_EXPENSE_BUDGET
    )

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .writeTimeout(40, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needsPassphrase(): JSONObject =
        JSONObject().put("ok", false)
            .put("needs_sync_passphrase", true)
            .put("error", "Cloud Sync ke liye passphrase set karo: Nova Settings > Connectors & Sync > Cloud Sync me Sync Passphrase save karo (backup isi se encrypt hota hai).")

    private fun needsWebdav(): JSONObject =
        JSONObject().put("ok", false)
            .put("needs_webdav_config", true)
            .put("error", "WebDAV set nahi hai. Nova Settings > Connectors & Sync > Cloud Sync me WebDAV URL, username aur password save karo.")

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }
        return try {
            when (action) {
                "export", "backup", "save" -> export(ctx, args)
                "import", "restore" -> restoreFrom(ctx, args)
                "upload" -> upload(ctx, args)
                "download" -> download(ctx, args)
                "status" -> status(ctx)
                else -> fail("action must be export, import, upload, download or status")
            }
        } catch (t: Throwable) {
            fail("Cloud sync failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun buildSnapshot(ctx: Context): JSONObject {
        val memories = JSONArray()
        MemoryStore.all(ctx).forEach { memories.put(JSONObject(it.toString())) }
        val notes = JSONArray()
        NoteStore.all(ctx).forEach {
            notes.put(JSONObject().put("id", it.id).put("text", it.text).put("time", it.time))
        }
        val emotion = EmotionStore.state(ctx)
        val emo = JSONObject()
            .put("mood", emotion.mood)
            .put("intensity", emotion.intensity)
            .put("bond", emotion.bond)
            .put("reason", emotion.reason)
            .put("updated", emotion.updatedAt)
        val settings = JSONObject()
        val all = Prefs.get(ctx).all
        for (key in SETTING_KEYS) {
            if (!all.containsKey(key)) continue
            when (val value = all[key]) {
                is Boolean, is Int, is Long, is Float, is String -> settings.put(key, value)
                else -> {}
            }
        }
        val expenses = try {
            JSONArray(Prefs.expenseData(ctx))
        } catch (_: Throwable) {
            JSONArray()
        }
        return JSONObject()
            .put("format", "nova-backup")
            .put("version", 1)
            .put("createdAt", System.currentTimeMillis())
            .put("memories", memories)
            .put("notes", notes)
            .put("emotion", emo)
            .put("settings", settings)
            .put("expenses", expenses)
    }

    private fun restoreSnapshot(ctx: Context, root: JSONObject): String {
        if (root.optString("format") != "nova-backup") {
            throw IllegalArgumentException("Ye Nova backup nahi hai (format missing)")
        }
        val nowMs = System.currentTimeMillis()
        val existingEntries = MemoryStore.all(ctx).map {
            MemoryCore.Entry(
                it.optString("text", ""),
                MemoryCore.kindOf(it.optString("kind", "fact")),
                it.optLong("at", 0L)
            )
        }
        val incomingMems = mutableListOf<MemoryCore.Entry>()
        val mems = root.optJSONArray("memories") ?: JSONArray()
        for (i in 0 until mems.length()) {
            val o = mems.optJSONObject(i) ?: continue
            val text = o.optString("text").trim()
            if (text.isEmpty()) continue
            val at = o.optLong("at", 0L).let { if (it > 0L) it else nowMs }
            incomingMems.add(
                MemoryCore.Entry(
                    text,
                    MemoryCore.kindOf(o.optString("kind", "fact")),
                    at
                )
            )
        }
        val (mergedMems, memAdded) = MemoryCore.merge(existingEntries, incomingMems)
        val keptMems = MemoryCore.prune(mergedMems, nowMs)
        val memOut = JSONArray()
        keptMems.forEach { e ->
            memOut.put(
                JSONObject()
                    .put("text", e.text.take(MemoryCore.maxTextFor(e.kind)))
                    .put("kind", MemoryCore.kindOf(e.kind))
                    .put("at", if (e.at > 0L) e.at else nowMs)
            )
        }
        ctx.getSharedPreferences("nova_memory", Context.MODE_PRIVATE).edit()
            .putString("items", memOut.toString()).apply()

        val notePrefs = ctx.getSharedPreferences("nova_notes", Context.MODE_PRIVATE)
        val existingNotes = mutableListOf<JSONObject>()
        try {
            val arr = JSONArray(notePrefs.getString("notes", "[]") ?: "[]")
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { existingNotes.add(it) }
        } catch (_: Throwable) {
        }
        val noteIds = existingNotes.map { it.optLong("id") }.toHashSet()
        val noteTexts = existingNotes.map { it.optString("text").trim().lowercase(Locale.ROOT) }.toHashSet()
        var notesAdded = 0
        val notes = root.optJSONArray("notes") ?: JSONArray()
        for (i in 0 until notes.length()) {
            val o = notes.optJSONObject(i) ?: continue
            val text = o.optString("text").trim()
            if (text.isEmpty()) continue
            val id = o.optLong("id", System.currentTimeMillis() + i)
            if (noteIds.contains(id) || noteTexts.contains(text.lowercase(Locale.ROOT))) continue
            noteIds.add(id)
            noteTexts.add(text.lowercase(Locale.ROOT))
            existingNotes.add(JSONObject().put("id", id).put("text", text).put("time", o.optLong("time", System.currentTimeMillis())))
            notesAdded++
        }
        val sortedNotes = existingNotes.sortedByDescending { it.optLong("time", 0L) }.take(200)
        val notesOut = JSONArray()
        sortedNotes.forEach { notesOut.put(it) }
        notePrefs.edit().putString("notes", notesOut.toString()).apply()

        var settingsApplied = 0
        val settings = root.optJSONObject("settings")
        if (settings != null) {
            val editor = Prefs.get(ctx).edit()
            for (key in SETTING_KEYS) {
                if (!settings.has(key) || settings.isNull(key)) continue
                when (val value = settings.opt(key)) {
                    is Boolean -> editor.putBoolean(key, value)
                    is Number -> editor.putInt(key, value.toInt())
                    is String -> editor.putString(key, value)
                    else -> continue
                }
                settingsApplied++
            }
            editor.apply()
        }

        val emo = root.optJSONObject("emotion")
        if (emo != null) {
            val mood = emo.optString("mood").trim().lowercase(Locale.ROOT)
            if (mood in EmotionStore.MOODS) {
                ctx.getSharedPreferences("nova_emotion", Context.MODE_PRIVATE).edit()
                    .putString("mood", mood)
                    .putInt("intensity", emo.optInt("intensity", 50).coerceIn(1, 100))
                    .putInt("bond", emo.optInt("bond", 50).coerceIn(0, 100))
                    .putString("reason", emo.optString("reason", "").take(200))
                    .putLong("updated", emo.optLong("updated", System.currentTimeMillis()))
                    .apply()
            }
        }

        val existingExp = mutableListOf<JSONObject>()
        try {
            val arr = JSONArray(Prefs.expenseData(ctx))
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { existingExp.add(it) }
        } catch (_: Throwable) {
        }
        val expKeys = existingExp.map { it.optString("key") }.toHashSet()
        var expAdded = 0
        val exps = root.optJSONArray("expenses") ?: JSONArray()
        for (i in 0 until exps.length()) {
            val o = exps.optJSONObject(i) ?: continue
            val key = o.optString("key")
            if (key.isEmpty() || !expKeys.add(key)) continue
            existingExp.add(o)
            expAdded++
        }
        if (expAdded > 0) {
            val out = JSONArray()
            existingExp.sortedByDescending { it.optLong("at", 0L) }.take(2000).forEach { out.put(it) }
            Prefs.get(ctx).edit().putString(Prefs.KEY_EXPENSE_DATA, out.toString()).apply()
        }

        return "$memAdded memories, $notesAdded notes, $settingsApplied settings, $expAdded expenses added"
    }

    private fun export(ctx: Context, args: JSONObject): JSONObject {
        val pass = Prefs.syncPassphrase(ctx)
        if (pass.isEmpty()) return needsPassphrase()
        val snap = buildSnapshot(ctx)
        val encrypted = encryptText(snap.toString(), pass)
        val name = args.optString("name").trim().ifEmpty {
            "nova-backup-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".nova"
        }.let { if (it.endsWith(".nova")) it else "$it.nova" }
        val where = saveLocal(ctx, name, encrypted)
        return ok(
            "Encrypted backup saved: $where (" +
                "${snap.optJSONArray("memories")?.length() ?: 0} memories, " +
                "${snap.optJSONArray("notes")?.length() ?: 0} notes, " +
                "${snap.optJSONArray("expenses")?.length() ?: 0} expenses, " +
                "${snap.optJSONObject("settings")?.length() ?: 0} settings). " +
                "Isi passphrase se import hoga — passphrase bhoolna mat."
        ).put("name", name)
    }

    private fun restoreFrom(ctx: Context, args: JSONObject): JSONObject {
        val name = args.optString("name").trim().ifEmpty { args.optString("file").trim() }
        val (resolvedName, text) = readLocal(ctx, name)
        val pass = Prefs.syncPassphrase(ctx)
        if (text.trim().startsWith(PREFIX) && pass.isEmpty()) return needsPassphrase()
        val plain = decryptText(text, pass)
        val root = JSONObject(plain)
        val summary = restoreSnapshot(ctx, root)
        return ok("Restored from $resolvedName: $summary")
    }

    private fun upload(ctx: Context, args: JSONObject): JSONObject {
        val base = Prefs.webdavUrl(ctx)
        val user = Prefs.webdavUser(ctx)
        val pass = Prefs.webdavPassword(ctx)
        if (base.isEmpty() || user.isEmpty() || pass.isEmpty()) return needsWebdav()
        val syncPass = Prefs.syncPassphrase(ctx)
        if (syncPass.isEmpty()) return needsPassphrase()
        val snap = buildSnapshot(ctx)
        val encrypted = encryptText(snap.toString(), syncPass)
        val name = args.optString("name").trim().ifEmpty {
            "nova-backup-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".nova"
        }.let { if (it.endsWith(".nova")) it else "$it.nova" }
        val url = base.trimEnd('/') + "/" + name
        val request = Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(user, pass, Charsets.UTF_8))
            .put(encrypted.toRequestBody(MIME_BLOB.toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return fail("WebDAV upload failed (HTTP ${response.code}): ${response.body?.string()?.take(200).orEmpty()}")
            }
        }
        return ok(
            "Encrypted backup WebDAV par upload ho gaya: $url (" +
                "${snap.optJSONArray("memories")?.length() ?: 0} memories, " +
                "${snap.optJSONArray("notes")?.length() ?: 0} notes, " +
                "${snap.optJSONArray("expenses")?.length() ?: 0} expenses)."
        ).put("name", name)
    }

    private fun download(ctx: Context, args: JSONObject): JSONObject {
        val base = Prefs.webdavUrl(ctx).trimEnd('/')
        val user = Prefs.webdavUser(ctx)
        val pass = Prefs.webdavPassword(ctx)
        if (base.isEmpty() || user.isEmpty() || pass.isEmpty()) return needsWebdav()
        val auth = Credentials.basic(user, pass, Charsets.UTF_8)
        val requested = args.optString("name").trim()
        val name = requested.ifEmpty { latestRemote(base, auth) }
            ?: return fail("WebDAV folder me koi nova-backup .nova file nahi mili. Name do: memory_sync action=download name=nova-backup-....nova")
        val url = base + "/" + name
        val request = Request.Builder().url(url).header("Authorization", auth).get().build()
        val text = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return fail("WebDAV download failed (HTTP ${response.code}): ${response.body?.string()?.take(200).orEmpty()}")
            }
            response.body?.string().orEmpty()
        }
        val syncPass = Prefs.syncPassphrase(ctx)
        if (text.trim().startsWith(PREFIX) && syncPass.isEmpty()) return needsPassphrase()
        val plain = decryptText(text, syncPass)
        val root = JSONObject(plain)
        val summary = restoreSnapshot(ctx, root)
        return ok("Downloaded $name from WebDAV → restored: $summary")
    }

    private fun latestRemote(base: String, auth: String): String? {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\" ?>" +
            "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:displayname/></d:prop></d:propfind>"
        val request = Request.Builder()
            .url("$base/")
            .header("Authorization", auth)
            .header("Depth", "1")
            .method("PROPFIND", body.toRequestBody(MIME_XML.toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val xml = response.body?.string().orEmpty()
            val names = Regex("(?i)<(?:d:)?href>([^<]+)</(?:d:)?href>").findAll(xml)
                .mapNotNull { match ->
                    val raw = match.groupValues[1].trim().substringAfterLast('/')
                    val decoded = try {
                        java.net.URLDecoder.decode(raw, "UTF-8")
                    } catch (_: Throwable) {
                        raw
                    }
                    if (decoded.startsWith("nova-backup-") && decoded.endsWith(".nova")) decoded else null
                }
                .toList()
            return names.maxOrNull()
        }
    }

    private fun status(ctx: Context): JSONObject {
        val memCount = MemoryStore.all(ctx).size
        val noteCount = NoteStore.all(ctx).size
        val expCount = try {
            JSONArray(Prefs.expenseData(ctx)).length()
        } catch (_: Throwable) {
            0
        }
        val passSet = Prefs.syncPassphrase(ctx).isNotEmpty()
        val davUrl = Prefs.webdavUrl(ctx)
        val davSet = davUrl.isNotEmpty() && Prefs.webdavUser(ctx).isNotEmpty() && Prefs.webdavPassword(ctx).isNotEmpty()
        val sb = StringBuilder()
        sb.append("Cloud Sync status:\n")
        sb.append("Memories: $memCount · Notes: $noteCount · Expenses: $expCount\n")
        sb.append("Encryption passphrase: ").append(if (passSet) "set (AES-256-GCM, PBKDF2)" else "NOT set — Settings > Connectors & Sync > Cloud Sync me passphrase save karo").append('\n')
        sb.append("WebDAV: ").append(if (davSet) davUrl else "not configured").append('\n')
        val latest = latestLocalName(ctx)
        sb.append("Latest local backup: ").append(latest ?: "none (export se banao, Downloads/Nova me save hota hai)")
        return ok(sb.toString())
    }

    private fun latestLocalName(ctx: Context): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return try {
                ctx.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                    "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
                    arrayOf("nova-backup-%.nova"),
                    "${MediaStore.Downloads.DATE_ADDED} DESC"
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            } catch (_: Throwable) {
                null
            }
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Nova")
        return dir.listFiles { f -> f.name.startsWith("nova-backup-") && f.name.endsWith(".nova") }
            ?.maxByOrNull { it.lastModified() }?.name
    }

    private fun saveLocal(ctx: Context, name: String, content: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, MIME_BLOB)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Nova")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Downloads me backup file create nahi hui")
            resolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                ?: throw IllegalStateException("Backup file write nahi hui")
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            return "Downloads/Nova/$name"
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Nova")
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Downloads/Nova folder create nahi hua")
        File(dir, name).writeText(content, Charsets.UTF_8)
        return "Downloads/Nova/$name"
    }

    private fun readLocal(ctx: Context, nameRaw: String): Pair<String, String> {
        val name = nameRaw.trim()
        if (name.startsWith("content://")) {
            val uri = Uri.parse(name)
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Content URI read nahi hua")
            return (name.substringAfterLast('/').ifEmpty { "backup" }) to String(bytes, Charsets.UTF_8)
        }
        if (name.startsWith("/")) {
            val file = File(name)
            if (!file.exists()) throw IllegalStateException("Backup file nahi mili: $name")
            return file.name to file.readText(Charsets.UTF_8)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val projection = arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME)
            val selection: String
            val selectionArgs: Array<String>
            if (name.isNotEmpty()) {
                selection = "${MediaStore.Downloads.DISPLAY_NAME} = ?"
                selectionArgs = arrayOf(name)
            } else {
                selection = "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
                selectionArgs = arrayOf("nova-backup-%.nova")
            }
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Downloads.DATE_ADDED} DESC"
            )?.use { c ->
                if (c.moveToFirst()) {
                    val id = c.getLong(0)
                    val display = c.getString(1)
                    val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Backup file read nahi hui")
                    return display to String(bytes, Charsets.UTF_8)
                }
            }
            throw IllegalStateException("Downloads/Nova me backup file nahi mili" + if (name.isNotEmpty()) ": $name" else "")
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Nova")
        val file = if (name.isNotEmpty()) {
            File(dir, name)
        } else {
            dir.listFiles { f -> f.name.startsWith("nova-backup-") && f.name.endsWith(".nova") }
                ?.maxByOrNull { it.lastModified() }
        }
        if (file == null || !file.exists()) throw IllegalStateException("Backup file nahi mili")
        return file.name to file.readText(Charsets.UTF_8)
    }

    private fun encryptText(plain: String, pass: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(deriveKey(pass, salt), "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val blob = ByteArray(16 + 12 + ct.size)
        System.arraycopy(salt, 0, blob, 0, 16)
        System.arraycopy(iv, 0, blob, 16, 12)
        System.arraycopy(ct, 0, blob, 28, ct.size)
        return PREFIX + Base64.getEncoder().encodeToString(blob)
    }

    private fun decryptText(text: String, pass: String): String {
        val trimmed = text.trim()
        if (!trimmed.startsWith(PREFIX)) {
            if (trimmed.startsWith("{")) return trimmed
            throw IllegalArgumentException("Backup format samajh nahi aaya (NOVA1 prefix missing)")
        }
        val blob = try {
            Base64.getMimeDecoder().decode(trimmed.removePrefix(PREFIX))
        } catch (_: Throwable) {
            throw IllegalArgumentException("Backup file corrupt hai")
        }
        if (blob.size < 29) throw IllegalArgumentException("Backup file chhoti/corrupt hai")
        val salt = blob.copyOfRange(0, 16)
        val iv = blob.copyOfRange(16, 28)
        val ct = blob.copyOfRange(28, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(deriveKey(pass, salt), "AES"), GCMParameterSpec(128, iv))
        return try {
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (_: Throwable) {
            throw IllegalArgumentException("Passphrase galat hai ya backup corrupt hai")
        }
    }

    private fun deriveKey(pass: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pass.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
