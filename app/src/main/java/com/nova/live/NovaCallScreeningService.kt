package com.nova.live

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telephony.SmsManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class NovaCallScreeningService : CallScreeningService() {

    companion object {
        private val autoReplyAt = ConcurrentHashMap<String, Long>()
    }

    override fun onScreenCall(callDetails: Call.Details) {
        var action = "allowed"
        var reject = false
        var replyNumber = ""
        var replyMessage: String? = null
        var replyAt = 0L
        try {
            val number = callDetails.handle?.schemeSpecificPart?.trim().orEmpty().ifBlank { "Private number" }
            val isKnown = isKnownContact(number)
            val enabled = Prefs.callAssistantEnabled(this)
            val assessment = CallScreeningTool.assess(this, number, isKnown)
            val verdict = when {
                !enabled -> "ok"
                isKnown -> "known"
                assessment.category == "spam" && Prefs.callScreenSpam(this) -> "spam"
                !isKnown && Prefs.callScreenUnknown(this) -> "unknown"
                else -> "ok"
            }
            action = when (verdict) {
                "spam" -> {
                    if (Prefs.callBlockSpam(this)) {
                        reject = true
                        "blocked (spam)"
                    } else {
                        "allowed (flagged as spam)"
                    }
                }
                "unknown" -> "allowed (unknown number)"
                "known" -> "allowed (contact)"
                else -> "allowed"
            }
            val now = System.currentTimeMillis()
            val callReply = CallAutoReplyCore.decide(
                enabled = enabled && Prefs.autoReplyCalls(this),
                mode = Prefs.autoReplyMode(this),
                dndActive = isDndActive(),
                knownContact = isKnown,
                smsAllowed = hasSendSmsPermission(),
                number = number,
                nowMs = now,
                lastAt = autoReplyAt.toMap()
            )
            if (callReply.reply) {
                reject = true
                action = "rejected + SMS auto-reply"
                autoReplyAt.clear()
                autoReplyAt.putAll(callReply.state)
                replyNumber = number
                replyMessage = Prefs.autoReplyMessage(this)
                replyAt = now
            }
            appendLog(
                number,
                verdict,
                action,
                callDetails.creationTimeMillis.takeIf { it > 0 } ?: now,
                assessment.reason
            )
        } catch (_: Throwable) {
        }
        val response = if (reject) {
            CallResponse.Builder()
                .setDisallowCall(true)
                .setRejectCall(true)
                .setSkipNotification(true)
                .build()
        } else {
            CallResponse.Builder().build()
        }
        respondToCall(callDetails, response)
        val message = replyMessage
        if (message != null) sendAutoReplySms(replyNumber, message, replyAt)
    }

    private fun isDndActive(): Boolean = try {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
        filter != NotificationManager.INTERRUPTION_FILTER_ALL
    } catch (_: Throwable) {
        false
    }

    private fun hasSendSmsPermission(): Boolean = try {
        checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun sendAutoReplySms(number: String, message: String, at: Long) {
        try {
            val sm = SmsManager.getDefault()
            val parts = sm.divideMessage(message)
            if (parts.isEmpty()) throw IllegalStateException("empty auto-reply")
            sm.sendMultipartTextMessage(number, null, parts, null, null)
            try {
                Prefs.get(this).edit().putString(
                    Prefs.KEY_AUTO_REPLY_LAST,
                    JSONObject()
                        .put("at", at)
                        .put("app", "Call")
                        .put("from", number)
                        .put("message", message)
                        .toString()
                ).apply()
            } catch (_: Throwable) {
            }
        } catch (_: Throwable) {
            autoReplyAt.remove(CallAutoReplyCore.normalize(number))
        }
    }

    private fun isKnownContact(number: String): Boolean {
        if (number.isBlank() || number == "Private number") return false
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup._ID),
                null,
                null,
                null
            )?.use { c -> c.moveToFirst() } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    private fun appendLog(number: String, verdict: String, action: String, at: Long, reason: String) {
        try {
            val arr = try {
                JSONArray(Prefs.callsLog(this))
            } catch (_: Throwable) {
                JSONArray()
            }
            arr.put(
                JSONObject()
                    .put("number", number.take(40))
                    .put("verdict", verdict)
                    .put("action", action)
                    .put("reason", reason.take(160))
                    .put("at", at)
            )
            val trimmed = if (arr.length() > 60) {
                JSONArray().also { out ->
                    for (i in arr.length() - 60 until arr.length()) out.put(arr.opt(i))
                }
            } else arr
            Prefs.saveCallsLog(this, trimmed.toString())
        } catch (_: Throwable) {
        }
    }
}
