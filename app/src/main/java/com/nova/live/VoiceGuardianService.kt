package com.nova.live

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Away Mode: foreground microphone monitor. When an unknown voice is heard near
 * the phone it warns (notification + beep + vibration) and locks the screen via
 * Nova's accessibility service after 5 seconds unless the owner's voice is
 * recognised again.
 */
class VoiceGuardianService : Service() {

    companion object {
        const val ACTION_ARM = "com.nova.live.action.GUARDIAN_ARM"
        const val ACTION_DISARM = "com.nova.live.action.GUARDIAN_DISARM"
        private const val STATUS_CHANNEL = "nova_guardian_status"
        private const val ALERT_CHANNEL = "nova_guardian_alert"
        private const val NOTIF_ID = 4301
        private const val ALERT_ID = 4302
        private const val LOCK_DELAY_MS = 5000L
        private const val LOCK_COOLDOWN_MS = 25_000L
        private const val NON_OWNER_WINDOW_MS = 20_000L
        private const val NON_OWNER_STRIKES = 3

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        private var current: VoiceGuardianService? = null

        fun start(ctx: Context): Boolean {
            if (!Prefs.voiceGuardianEnabled(ctx) || !Prefs.voiceGuardianAway(ctx)) return false
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) return false
            return try {
                val intent = Intent(ctx, VoiceGuardianService::class.java).setAction(ACTION_ARM)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, VoiceGuardianService::class.java))
            } catch (_: Throwable) {
            }
        }

        fun refreshProfile() {
            current?.reloadProfile()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val monitoring = AtomicBoolean(false)
    private var monitorThread: Thread? = null
    @Volatile
    private var analyzer: StreamingVoiceAnalyzer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var tone: ToneGenerator? = null
    private var started = false

    private var warningActive = false
    private var lockRunnable: Runnable? = null
    private var nonOwnerCount = 0
    private var nonOwnerWindowStart = 0L
    private var cooldownUntil = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        current = this
        createChannels()
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!startForegroundCompat(statusNotification("Away Mode ON — Voice Guardian sun raha hai"))) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_DISARM) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        val armed = try {
            Prefs.voiceGuardianEnabled(this) && Prefs.voiceGuardianAway(this)
        } catch (_: Throwable) {
            false
        }
        if (!armed) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            if (NovaWakeService.running) NovaWakeService.pause(this)
            reloadProfile()
            startMonitor()
        }
        return START_STICKY
    }

    private fun reloadProfile() {
        val apply = {
            val p = VoiceGuardian.profile(this)
            if (p != null && p.ready) {
                val threshold = VoiceGuardian.effectiveThreshold(this, p)
                    ?: VoiceprintCore.SINGLE_BASE_THRESHOLD
                val existing = analyzer
                if (existing != null) {
                    existing.updateProfile(p.embeddings, threshold)
                } else {
                    analyzer = StreamingVoiceAnalyzer(p.embeddings, threshold) { owner, sim ->
                        main.post { handleVerdict(owner, sim) }
                    }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else main.post { apply() }
    }

    private fun startMonitor() {
        if (!monitoring.compareAndSet(false, true)) return
        monitorThread = Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            var rec: AudioRecord? = null
            var announcedPause = false
            var announcedMedia = false
            try {
                while (monitoring.get()) {
                    if (VoiceGuardian.isMediaPlaying(this@VoiceGuardianService, includeCalls = true)) {
                        if (rec != null) {
                            releaseRecord(rec)
                            rec = null
                            GuardianAudioGate.setMonitorRecording(false)
                        }
                        analyzer?.reset()
                        if (!announcedMedia) {
                            announcedMedia = true
                            main.post {
                                updateStatusNotification("Away Mode ON — media chal raha hai, monitoring paused")
                            }
                        }
                        sleepQuietly(160L)
                        continue
                    } else if (announcedMedia) {
                        announcedMedia = false
                        analyzer?.reset()
                        main.post {
                            updateStatusNotification("Away Mode ON — Voice Guardian sun raha hai")
                        }
                    }
                    if (GuardianAudioGate.isHeld()) {
                        if (rec != null) {
                            releaseRecord(rec)
                            rec = null
                            GuardianAudioGate.setMonitorRecording(false)
                            analyzer?.reset()
                            if (!announcedPause) {
                                announcedPause = true
                                main.post {
                                    updateStatusNotification("Voice Guardian paused — voice session active")
                                }
                            }
                        }
                        sleepQuietly(140L)
                        continue
                    }
                    if (rec == null) {
                        rec = createRecord()
                        if (rec == null) {
                            sleepQuietly(600L)
                            continue
                        }
                        val okStart = try {
                            rec.startRecording()
                            rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
                        } catch (_: Throwable) {
                            false
                        }
                        if (!okStart) {
                            releaseRecord(rec)
                            rec = null
                            sleepQuietly(600L)
                            continue
                        }
                        GuardianAudioGate.setMonitorRecording(true)
                        if (announcedPause) {
                            announcedPause = false
                            main.post {
                                updateStatusNotification("Away Mode ON — Voice Guardian sun raha hai")
                            }
                        }
                    }
                    val buf = ByteArray(640)
                    val n = try {
                        rec.read(buf, 0, buf.size)
                    } catch (_: Throwable) {
                        -1
                    }
                    if (n > 0) {
                        val chunk = if (n == buf.size) buf else buf.copyOf(n)
                        val a = analyzer
                        if (a != null) {
                            try {
                                a.pushPcm(chunk)
                            } catch (_: Throwable) {
                            }
                        }
                    } else if (n < 0) {
                        releaseRecord(rec)
                        rec = null
                        GuardianAudioGate.setMonitorRecording(false)
                        sleepQuietly(350L)
                    } else {
                        sleepQuietly(20L)
                    }
                    if (GuardianAudioGate.isHeld() && rec != null) {
                        releaseRecord(rec)
                        rec = null
                        GuardianAudioGate.setMonitorRecording(false)
                        if (!announcedPause) {
                            announcedPause = true
                            main.post {
                                updateStatusNotification("Voice Guardian paused — voice session active")
                            }
                        }
                    }
                }
            } finally {
                if (rec != null) releaseRecord(rec)
                GuardianAudioGate.setMonitorRecording(false)
            }
        }.apply {
            name = "nova-guardian-mic"
            start()
        }
    }

    private fun createRecord(): AudioRecord? {
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                16000
            ).let { if (it <= 0) 4096 else it }
            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                16000,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, 640 * 4) * 2
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                try {
                    record.release()
                } catch (_: Throwable) {
                }
                null
            } else {
                record
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun releaseRecord(record: AudioRecord) {
        try {
            record.stop()
        } catch (_: Throwable) {
        }
        try {
            record.release()
        } catch (_: Throwable) {
        }
    }

    private fun handleVerdict(owner: Boolean, similarity: Float) {
        if (!running) return
        if (VoiceGuardian.isMediaPlaying(this, includeCalls = true)) return
        val now = SystemClock.elapsedRealtime()
        if (owner) {
            nonOwnerCount = 0
            if (warningActive) {
                cancelWarning()
            }
            return
        }
        if (warningActive || now < cooldownUntil) return
        if (now - nonOwnerWindowStart > NON_OWNER_WINDOW_MS) {
            nonOwnerWindowStart = now
            nonOwnerCount = 0
        }
        nonOwnerCount++
        if (nonOwnerCount >= NON_OWNER_STRIKES) startWarning()
    }

    private fun startWarning() {
        warningActive = true
        nonOwnerCount = 0
        notifyAlert("Anjaan awaaz suni — 5 second me phone lock hoga")
        updateStatusNotification("Away Mode: anjaan awaaz — warning")
        vibrateWarning()
        try {
            val generator = tone ?: ToneGenerator(AudioManager.STREAM_ALARM, 90).also { tone = it }
            generator.startTone(ToneGenerator.TONE_PROP_BEEP2, 700)
        } catch (_: Throwable) {
        }
        val runnable = Runnable { lockNow() }
        lockRunnable = runnable
        main.postDelayed(runnable, LOCK_DELAY_MS)
    }

    private fun cancelWarning() {
        warningActive = false
        lockRunnable?.let { main.removeCallbacks(it) }
        lockRunnable = null
        cancelAlert()
        updateStatusNotification("Away Mode ON — owner awaaz mili, lock cancel")
    }

    private fun lockNow() {
        warningActive = false
        lockRunnable = null
        val service = NovaAccessibilityService.instance
        val locked = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && service != null) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
        cooldownUntil = SystemClock.elapsedRealtime() + LOCK_COOLDOWN_MS
        nonOwnerCount = 0
        if (locked) {
            notifyAlert("Phone lock kar diya gaya — Away Mode abhi bhi armed hai")
            updateStatusNotification("Away Mode ON — phone lock hua")
        } else {
            notifyAlert("Lock nahi ho paya — Nova Accessibility ON karo")
            updateStatusNotification("Away Mode: lock fail (Accessibility off)")
            Diag.report(this, "Guardian", "Away Mode lock fail: Nova Accessibility ON nahi hai")
        }
    }

    private fun vibrateWarning() {
        try {
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            val pattern = longArrayOf(0L, 450L, 200L, 450L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        } catch (_: Throwable) {
        }
    }

    private fun createChannels() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val status = NotificationChannel(
            STATUS_CHANNEL,
            "Voice Guardian status",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Away Mode active hone par status"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        val alert = NotificationChannel(
            ALERT_CHANNEL,
            "Voice Guardian alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Anjaan awaaz par warning aur lock alert"
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 450L, 200L, 450L)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(status)
        manager.createNotificationChannel(alert)
    }

    private fun openIntent(): PendingIntent {
        val open = Intent(this, VoiceGuardianActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        return PendingIntent.getActivity(
            this,
            21,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun statusNotification(text: String): Notification =
        Notification.Builder(this, STATUS_CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("Voice Guardian — Away Mode")
            .setContentText(text)
            .setContentIntent(openIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(Notification.PRIORITY_LOW)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()

    private fun updateStatusNotification(text: String) {
        if (!running) return
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.notify(NOTIF_ID, statusNotification(text))
        } catch (_: Throwable) {
        }
    }

    private fun notifyAlert(text: String) {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val n = Notification.Builder(this, ALERT_CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_fg)
                .setContentTitle("Voice Guardian")
                .setContentText(text)
                .setContentIntent(openIntent())
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_ALARM)
                .build()
            manager.notify(ALERT_ID, n)
        } catch (_: Throwable) {
        }
    }

    private fun cancelAlert() {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.cancel(ALERT_ID)
        } catch (_: Throwable) {
        }
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
            true
        } catch (t: Throwable) {
            Diag.report(this, "Guardian", "Foreground start fail: ${t.message ?: t.javaClass.simpleName}")
            false
        }
    }

    private fun stopForegroundCompat() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nova:voiceGuardian")
            lock.setReferenceCounted(false)
            lock.acquire()
            wakeLock = lock
        } catch (_: Throwable) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        }
        wakeLock = null
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }

    override fun onDestroy() {
        monitoring.set(false)
        GuardianAudioGate.setMonitorRecording(false)
        main.removeCallbacksAndMessages(null)
        cancelAlert()
        try {
            tone?.release()
        } catch (_: Throwable) {
        }
        tone = null
        val thread = monitorThread
        monitorThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(700)
            } catch (_: Throwable) {
            }
        }
        running = false
        if (current === this) current = null
        releaseWakeLock()
        stopForegroundCompat()
        if (!started) {
            try {
                if (Prefs.voiceGuardianAway(this)) {
                    Prefs.get(this).edit().putBoolean(Prefs.KEY_VOICE_GUARDIAN_AWAY, false).apply()
                }
            } catch (_: Throwable) {
            }
        }
        if (!Prefs.voiceGuardianAway(this)) {
            try {
                if (Prefs.wakeEnabled(this) && Prefs.apiKey(this).isNotBlank() &&
                    checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    if (NovaWakeService.running) NovaWakeService.resume(this)
                    else NovaWakeService.start(this)
                }
            } catch (_: Throwable) {
            }
        }
        super.onDestroy()
    }
}
