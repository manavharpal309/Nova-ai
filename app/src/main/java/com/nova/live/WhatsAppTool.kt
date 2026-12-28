package com.nova.live

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object WhatsAppTool {

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun hasPermission(context: Context, permission: String): Boolean = try {
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun send(context: Context, args: JSONObject): JSONObject {
        val message = args.optString("message").trim()
        if (message.isEmpty()) return fail("message is required")
        val rawNumber = args.optString("number").trim()
        val contact = args.optString("contact").trim()
        val number = when {
            rawNumber.isNotEmpty() -> rawNumber
            contact.isNotEmpty() -> {
                if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) {
                    return JSONObject()
                        .put("ok", false)
                        .put(
                            "error",
                            "Contacts permission is off. Ask the user to allow Contacts permission on the prompt that just opened, then try again."
                        )
                        .put("needs_contacts_permission", true)
                }
                ContactsTool.findNumber(context, contact)
                    ?: return fail("Contact not found: $contact")
            }
            else -> return fail("Provide contact or number")
        }
        var digits = number.filter { it.isDigit() }
        if (digits.length == 10) digits = "91$digits"
        if (digits.length < 8) return fail("WhatsApp number looks invalid: $number")
        val pkg = when {
            isInstalled(context, "com.whatsapp") -> "com.whatsapp"
            isInstalled(context, "com.whatsapp.w4b") -> "com.whatsapp.w4b"
            else -> null
        } ?: return fail("WhatsApp is not installed")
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

    private fun tapSendOnMain(): Boolean {
        val svc = NovaAccessibilityService.instance ?: return false
        val latch = CountDownLatch(1)
        val clicked = AtomicBoolean(false)
        Handler(Looper.getMainLooper()).post {
            try {
                clicked.set(svc.tapWhatsAppSend())
            } catch (_: Throwable) {
            }
            latch.countDown()
        }
        try {
            latch.await(1500, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        return clicked.get()
    }

    private fun isInstalled(context: Context, pkg: String): Boolean = try {
        context.packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }
}
