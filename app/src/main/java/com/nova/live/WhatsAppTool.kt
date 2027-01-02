package com.nova.live

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object WhatsAppTool {

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun hasPermission(context: Context, permission: String): Boolean = try {
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun resolvePackage(context: Context, args: JSONObject): String? =
        WhatsAppCore.preferredPackage(
            normalInstalled = isInstalled(context, WhatsAppCore.PKG_WHATSAPP),
            businessInstalled = isInstalled(context, WhatsAppCore.PKG_BUSINESS),
            wantBusiness = WhatsAppCore.wantsBusiness(args)
        )

    private fun resolveDigits(context: Context, args: JSONObject): Pair<String?, JSONObject?> {
        val rawNumber = args.optString("number").trim()
        if (rawNumber.isNotEmpty()) {
            val digits = WhatsAppCore.normalizeNumber(rawNumber)
                ?: return null to fail("WhatsApp number looks invalid: $rawNumber")
            return digits to null
        }
        val contact = args.optString("contact").trim()
        if (contact.isEmpty()) return null to fail("Provide contact or number")
        if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) {
            return null to JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "Contacts permission is off. Ask the user to allow Contacts permission on the prompt that just opened, then try again."
                )
                .put("needs_contacts_permission", true)
        }
        val number = ContactsTool.findNumber(context, contact)
            ?: return null to fail("Contact not found: $contact")
        val digits = WhatsAppCore.normalizeNumber(number)
            ?: return null to fail("WhatsApp number looks invalid: $number")
        return digits to null
    }

    fun send(context: Context, args: JSONObject): JSONObject {
        val message = args.optString("message").trim()
        if (message.isEmpty()) return fail("message is required")
        val (digits, error) = resolveDigits(context, args)
        if (digits == null) return error ?: fail("Provide contact or number")
        val pkg = resolvePackage(context, args) ?: return fail("WhatsApp is not installed")
        val uri = Uri.parse("whatsapp://send?phone=$digits&text=" + Uri.encode(message))
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            return fail("Could not open WhatsApp: ${t.message ?: t.javaClass.simpleName}")
        }
        if (NovaAccessibilityService.instance == null) {
            return JSONObject()
                .put("ok", true)
                .put("sent", false)
                .put(
                    "result",
                    "Opened WhatsApp chat with $digits and message prefilled, but accessibility is off so Nova could not press Send. Ask the user to press Send, or enable Nova accessibility to send automatically."
                )
        }
        val deadline = System.currentTimeMillis() + 9000L
        var clicked = false
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(500)
            } catch (_: InterruptedException) {
                break
            }
            if (tapSendOnMain()) {
                clicked = true
                break
            }
        }
        if (clicked) {
            try {
                Thread.sleep(600)
            } catch (_: InterruptedException) {
            }
            return JSONObject()
                .put("ok", true)
                .put("sent", true)
                .put("result", "WhatsApp message sent to $digits")
        }
        return JSONObject()
            .put("ok", true)
            .put("sent", false)
            .put(
                "result",
                "Opened WhatsApp chat with $digits and message prefilled, but Nova could not find the Send button automatically. Ask the user to press Send."
            )
    }

    fun call(context: Context, args: JSONObject): JSONObject {
        val (digits, error) = resolveDigits(context, args)
        if (digits == null) return error ?: fail("Provide contact or number")
        val pkg = resolvePackage(context, args) ?: return fail("WhatsApp is not installed")
        val video = args.optBoolean("video", false)
        val kind = if (video) "video" else "voice"
        val uri = Uri.parse("whatsapp://send?phone=$digits")
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            return fail("Could not open WhatsApp: ${t.message ?: t.javaClass.simpleName}")
        }
        if (NovaAccessibilityService.instance == null) {
            return JSONObject()
                .put("ok", true)
                .put("called", false)
                .put(
                    "result",
                    "WhatsApp chat khol diya ($digits). Accessibility off hai isliye $kind call button auto tap nahi hua. Chat me $kind call button dabao ya Nova accessibility on karo."
                )
        }
        val deadline = System.currentTimeMillis() + 10000L
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(800)
            } catch (_: InterruptedException) {
                break
            }
            if (tapCallOnMain(video)) {
                try {
                    Thread.sleep(700)
                } catch (_: InterruptedException) {
                }
                return JSONObject()
                    .put("ok", true)
                    .put("called", true)
                    .put("result", "WhatsApp $kind call started for $digits")
            }
        }
        return JSONObject()
            .put("ok", true)
            .put("called", false)
            .put(
                "result",
                "WhatsApp chat khol diya ($digits) lekin $kind call button auto nahi mila. Chat me $kind call button manually dabao."
            )
    }

    fun sendFile(context: Context, args: JSONObject): JSONObject {
        val pkg = resolvePackage(context, args) ?: return fail("WhatsApp is not installed")
        val path = args.optString("path").trim()
        val caption = args.optString("caption").trim().ifEmpty { args.optString("message").trim() }
        val contact = args.optString("contact").trim()
        val fileUri: Uri
        val fileName: String
        val mime: String
        when {
            path.startsWith("content://") -> {
                fileUri = Uri.parse(path)
                fileName = queryDisplayName(context, fileUri) ?: fileUri.lastPathSegment ?: "file"
                mime = WhatsAppCore.mimeForFile(fileName)
            }
            path.isNotEmpty() -> {
                val src = File(path)
                if (!src.exists() || !src.isFile) return fail("File not found: $path")
                if (src.length() > 100L * 1024 * 1024) {
                    return fail("File 100MB se bada hai. WhatsApp ke liye chhota file do.")
                }
                val safe = src.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "file" }
                val dest = File(File(context.cacheDir, "shares").apply { mkdirs() }, safe)
                try {
                    src.inputStream().use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                } catch (t: Throwable) {
                    return fail("File share ke liye copy nahi hui: ${t.message ?: t.javaClass.simpleName}")
                }
                fileUri = Uri.parse("content://${context.packageName}.share/$safe")
                fileName = src.name
                mime = WhatsAppCore.mimeForFile(src.name)
            }
            else -> {
                val latest = MediaGalleryTool.latest(context, "image")
                if (latest == null) {
                    if (!MediaGalleryTool.hasMediaPermission(context)) {
                        return JSONObject()
                            .put("ok", false)
                            .put("error", "Photo permission off hai. Photos permission do ya path do.")
                            .put("needs_media_permission", true)
                    }
                    return fail("Gallery me koi photo nahi mili. path do.")
                }
                fileUri = latest.first
                fileName = latest.second
                mime = WhatsAppCore.mimeForFile(fileName)
            }
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, fileUri)
            if (caption.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, caption)
            clipData = ClipData.newRawUri("file", fileUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            setPackage(pkg)
        }
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            return fail("WhatsApp share nahi khula: ${t.message ?: t.javaClass.simpleName}")
        }
        if (NovaAccessibilityService.instance == null) {
            return JSONObject()
                .put("ok", true)
                .put("sent", false)
                .put(
                    "result",
                    "WhatsApp share sheet khul gaya ($fileName). Accessibility off hai — contact select karke Send dabao, ya Nova accessibility on karo."
                )
        }
        val deadline = System.currentTimeMillis() + 14000L
        var tappedContact = false
        var sent = false
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(700)
            } catch (_: InterruptedException) {
                break
            }
            if (!tappedContact && contact.isNotEmpty() && tapTextOnMain(contact)) {
                tappedContact = true
                try {
                    Thread.sleep(1800)
                } catch (_: InterruptedException) {
                }
            }
            if (tapSendOnMain()) {
                sent = true
                break
            }
        }
        if (sent) {
            try {
                Thread.sleep(600)
            } catch (_: InterruptedException) {
            }
            return JSONObject()
                .put("ok", true)
                .put("sent", true)
                .put("result", "WhatsApp par file bhej di: $fileName")
        }
        return JSONObject()
            .put("ok", true)
            .put("sent", false)
            .put(
                "result",
                "WhatsApp share sheet khul gaya ($fileName), lekin contact ya Send auto select nahi hua. Contact pick karke Send dabao."
            )
    }

    fun read(context: Context, args: JSONObject): JSONObject {
        val limit = args.optInt("limit", 8).coerceIn(1, 30)
        val hours = args.optInt("hours", 24).coerceIn(1, 168)
        val speak = args.optBoolean("speak", true)
        val source = args.optString("source").trim().lowercase()
        val svc = NovaAccessibilityService.instance
        val pkgNow = if (svc != null) currentPackageOnMain() else null
        val wantsCurrent = source.isEmpty() || source == "auto" || source == "chat"
        val readCurrent = wantsCurrent && svc != null &&
            WhatsAppCore.isWhatsAppPackage(pkgNow.orEmpty())
        val raw = if (readCurrent) {
            screenTextOnMain()
        } else {
            val isWa = { e: NovaNotificationListenerService.Entry ->
                WhatsAppCore.isWhatsAppPackage(e.pkg)
            }
            val current = NovaNotificationListenerService.snapshot().filter(isWa)
            val list = if (current.isNotEmpty()) {
                current
            } else {
                NovaNotificationListenerService.history(context, hours, 60).filter(isWa)
            }
            list.takeLast(limit).joinToString("\n") { e ->
                val title = e.title.trim()
                val text = e.text.trim()
                when {
                    title.isEmpty() -> text
                    text.isEmpty() -> title
                    else -> "$title: $text"
                }
            }
        }
        if (raw.isBlank()) {
            return fail("WhatsApp chat open karo ya WhatsApp notification aane do (notification access on hona chahiye).")
        }
        val cleaned = WhatsAppCore.cleanChatTranscript(raw)
        if (cleaned.isBlank()) return fail("WhatsApp par padhne layak messages nahi mile.")
        val spoken = WhatsAppCore.forSpeech(cleaned)
        if (speak && spoken.isNotBlank()) NotificationSpeaker.speakNow(context, spoken)
        return JSONObject()
            .put("ok", true)
            .put("read", cleaned)
            .put("spoken", speak)
            .put(
                "result",
                if (readCurrent) "WhatsApp chat read aloud:\n$cleaned"
                else "Latest WhatsApp notifications read aloud:\n$cleaned"
            )
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() } else null
            }
    } catch (_: Throwable) {
        null
    }

    private fun tapSendOnMain(): Boolean = onMain {
        NovaAccessibilityService.instance?.tapWhatsAppSend() ?: false
    } ?: false

    private fun tapCallOnMain(video: Boolean): Boolean = onMain {
        NovaAccessibilityService.instance?.tapWhatsAppCall(video) ?: false
    } ?: false

    private fun tapTextOnMain(text: String): Boolean = onMain {
        NovaAccessibilityService.instance?.tapByText(text) ?: false
    } ?: false

    private fun currentPackageOnMain(): String? = onMain {
        NovaAccessibilityService.instance?.currentPackage()
    }

    private fun screenTextOnMain(): String = onMain {
        NovaAccessibilityService.instance?.screenText().orEmpty()
    } ?: ""

    private fun <T> onMain(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return try {
                block()
            } catch (_: Throwable) {
                null
            }
        }
        val latch = CountDownLatch(1)
        val result = AtomicReference<T?>(null)
        Handler(Looper.getMainLooper()).post {
            try {
                result.set(block())
            } catch (_: Throwable) {
            }
            latch.countDown()
        }
        try {
            latch.await(2500, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        return result.get()
    }

    private fun isInstalled(context: Context, pkg: String): Boolean = try {
        context.packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }
}
