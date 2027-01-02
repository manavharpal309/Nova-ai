package com.nova.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.telecom.TelecomManager

object CallRingState {

    private const val WINDOW_MS = 45_000L
    private const val HANDLED_MUTE_MS = 10_000L

    @Volatile
    private var until = 0L

    @Volatile
    private var muteUntil = 0L

    fun onIncoming(now: Long = SystemClock.elapsedRealtime()) {
        until = maxOf(until, now + WINDOW_MS)
    }

    fun clear() {
        until = 0L
    }

    fun handled(now: Long = SystemClock.elapsedRealtime()) {
        until = 0L
        muteUntil = now + HANDLED_MUTE_MS
    }

    fun isRinging(ctx: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now < until) return true
        if (now < muteUntil) return false
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            am.mode == AudioManager.MODE_RINGTONE
        } catch (_: Throwable) {
            false
        }
    }
}

object CallAnswerer {

    fun perform(ctx: Context, action: CallCommandCore.Action): Boolean {
        if (tryTelecom(ctx, action)) {
            CallRingState.handled()
            return true
        }
        val tapped = accessibilityTap(action)
        if (tapped) CallRingState.handled()
        return tapped
    }

    private fun tryTelecom(ctx: Context, action: CallCommandCore.Action): Boolean {
        val granted = ctx.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return false
        val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return false
        return try {
            when (action) {
                CallCommandCore.Action.ANSWER -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
                    tm.acceptRingingCall()
                    true
                }
                CallCommandCore.Action.REJECT -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
                    tm.endCall()
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun accessibilityTap(action: CallCommandCore.Action): Boolean {
        val svc = NovaAccessibilityService.instance ?: return false
        val labels = when (action) {
            CallCommandCore.Action.ANSWER -> listOf(
                "answer", "accept", "pick up", "receive", "उत्तर", "स्वीकार", "उठाएं"
            )
            CallCommandCore.Action.REJECT -> listOf(
                "decline", "reject", "dismiss", "end call", "काटें", "अस्वीकार", "समाप्त"
            )
        }
        for (label in labels) {
            try {
                if (svc.tapByText(label)) return true
            } catch (_: Throwable) {
            }
        }
        return false
    }
}
