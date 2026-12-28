package com.nova.live

import android.net.Uri
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService
import org.json.JSONArray
import org.json.JSONObject

class NovaCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        var action = "allowed"
        var reject = false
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
            appendLog(
                number,
                verdict,
                action,
                callDetails.creationTimeMillis.takeIf { it > 0 } ?: System.currentTimeMillis(),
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
