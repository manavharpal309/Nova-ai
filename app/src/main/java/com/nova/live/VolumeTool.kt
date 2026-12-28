package com.nova.live

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import org.json.JSONObject
import kotlin.math.roundToInt

object VolumeTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needDndAccess(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put(
                "error",
                "Do Not Disturb access is off. Ask the user to enable Nova in Do Not Disturb access in the settings screen that just opened, then try again."
            )
            .put("needs_dnd_access", true)

    fun run(context: Context, args: JSONObject): JSONObject {
        return try {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return fail("Audio service unavailable")
        val percent = args.optDouble("percent", Double.NaN)
        val ringer = args.optString("ringer").trim().lowercase()
        val streamName = args.optString("stream").trim().lowercase().ifEmpty { "media" }
        if (percent.isNaN() && ringer.isEmpty()) {
            return fail("Provide percent and/or ringer (silent, vibrate, normal)")
        }
        val parts = mutableListOf<String>()
        if (!percent.isNaN()) {
            val stream = when (streamName) {
                "media", "music" -> AudioManager.STREAM_MUSIC
                "ring", "ringer", "ringtone" -> AudioManager.STREAM_RING
                "alarm" -> AudioManager.STREAM_ALARM
                "call", "voice", "voice_call" -> AudioManager.STREAM_VOICE_CALL
                "notification", "notif" -> AudioManager.STREAM_NOTIFICATION
                "system" -> AudioManager.STREAM_SYSTEM
                else -> return fail(
                    "Unknown stream: $streamName. Use media, ring, alarm, call, notification or system."
                )
            }
            val max = am.getStreamMaxVolume(stream)
            val target = (percent.coerceIn(0.0, 100.0) * max / 100.0).roundToInt().coerceIn(0, max)
            try {
                am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
            } catch (_: SecurityException) {
                return needDndAccess()
            }
            val actual = if (max > 0) am.getStreamVolume(stream) * 100 / max else 0
            parts.add("$streamName volume set to $actual%")
        }
        if (ringer.isNotEmpty()) {
            val mode = when (ringer) {
                "silent", "mute", "silence" -> AudioManager.RINGER_MODE_SILENT
                "vibrate", "vibration" -> AudioManager.RINGER_MODE_VIBRATE
                "normal", "ring", "sound" -> AudioManager.RINGER_MODE_NORMAL
                else -> return fail("Unknown ringer mode: $ringer. Use silent, vibrate or normal.")
            }
            if (mode != AudioManager.RINGER_MODE_NORMAL) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val granted = try {
                    nm?.isNotificationPolicyAccessGranted == true
                } catch (_: Throwable) {
                    false
                }
                if (!granted) return needDndAccess()
            }
            try {
                am.ringerMode = mode
            } catch (_: SecurityException) {
                return needDndAccess()
            }
            parts.add("ringer mode set to $ringer")
        }
        ok(parts.joinToString("; "))
        } catch (t: Throwable) {
            fail("Volume change failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
