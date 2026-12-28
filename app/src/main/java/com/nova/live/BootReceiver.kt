package com.nova.live

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != "android.intent.action.QUICKBOOT_POWERON"
        ) return
        try {
            Proactive.onBoot(context)
        } catch (_: Throwable) {
        }
        try {
            BirthdayReminderReceiver.schedule(context)
        } catch (_: Throwable) {
        }
        try {
            HabitReminderReceiver.schedule(context)
        } catch (_: Throwable) {
        }
        try {
            WebResearchTools.onBoot(context)
        } catch (_: Throwable) {
        }
        if (Prefs.voiceGuardianEnabled(context) && Prefs.voiceGuardianAway(context)) {
            try {
                if (android.os.Build.VERSION.SDK_INT < 34) VoiceGuardianService.start(context)
            } catch (_: Throwable) {
            }
            return
        }
        if (!Prefs.wakeEnabled(context)) return
        if (Prefs.apiKey(context).isBlank()) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        try {
            NovaWakeService.start(context)
        } catch (_: Throwable) {
        }
    }
}
