package com.nova.live

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.session.MediaSession
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent

class NovaWakeService : Service() {

    companion object {
        const val ACTION_START = "com.nova.live.action.WAKE_START"
        const val ACTION_PAUSE = "com.nova.live.action.WAKE_PAUSE"
        const val ACTION_STOP = "com.nova.live.action.WAKE_STOP"
        const val ACTION_DISABLE = "com.nova.live.action.WAKE_DISABLE"
        const val ACTION_RESTART = "com.nova.live.action.WAKE_RESTART"
        const val EXTRA_WAKE = "nova_wake"
        const val EXTRA_WAKE_QUERY = "nova_wake_query"
        const val EXTRA_WAKE_ULTRON = "nova_wake_ultron"

        private const val CHANNEL_ID = "nova_wake_listening_v2"
        private const val LEGACY_CHANNEL_ID = "nova_wake_listening"
        private const val NOTIFICATION_ID = 4101
        const val TRIGGER_NOTIFICATION_ID = 4102
        private const val TRIGGER_CHANNEL_ID = "nova_wake_trigger"

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var listening: Boolean = false
            private set

        @Volatile
        var lastError: String? = null
            private set

        @Volatile
        private var current: NovaWakeService? = null

        fun statusText(): String {
            val svc = current
            if (svc == null) return if (running) "starting" else "stopped"
            return when {
                svc.paused -> "paused (session active)"
                listening -> "listening"
                else -> "restarting"
            }
        }

        fun canStart(context: Context): Boolean {
            if (!Prefs.wakeEnabled(context)) return false
            if (Prefs.apiKey(context).isBlank()) return false
            if (VoiceGuardian.awayArmed(context)) return false
            return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        }

        fun start(context: Context): Boolean {
            if (!canStart(context)) return false
            return try {
                val intent = Intent(context, NovaWakeService::class.java).setAction(ACTION_START)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun restart(context: Context): Boolean {
            if (!canStart(context)) return false
            return try {
                val intent = Intent(context, NovaWakeService::class.java).setAction(ACTION_RESTART)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun pause(context: Context) {
            val svc = current
            if (svc != null) {
                svc.main.post { svc.pauseInternal() }
                return
            }
            try {
                val intent = Intent(context, NovaWakeService::class.java).setAction(ACTION_PAUSE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }

        fun resume(context: Context): Boolean {
            val svc = current
            if (svc != null) {
                svc.main.post { svc.resumeInternal() }
                return true
            }
            return start(context)
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, NovaWakeService::class.java))
            } catch (_: Throwable) {
            }
        }

        fun refreshOrb(context: Context) {
            val svc = current ?: return
            svc.main.post {
                if (!svc.paused && running) svc.orb().showIdle() else svc.wakeOrb?.setWanted(false)
            }
        }

        internal fun clearError() {
            lastError = null
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var listener: VoskWakeListener? = null
    private var wakeOrb: WakeCornerOrb? = null
    private var mediaSession: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var paused = false
    private var generation = 0
    private var listenGeneration = 0

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nova:wakeWord")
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

    override fun onCreate() {
        super.onCreate()
        running = true
        current = this
        createChannel()
        setUpMediaSession()
    }

    private fun setUpMediaSession() {
        try {
            mediaSession = MediaSession(this, "Nova").apply {
                setFlags(
                    MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                        MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
                )
                setCallback(object : MediaSession.Callback() {
                    override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                        @Suppress("DEPRECATION")
                        val event = mediaButtonIntent.getParcelableExtra<KeyEvent>(
                            Intent.EXTRA_KEY_EVENT
                        )
                        if (event != null && event.action == KeyEvent.ACTION_DOWN) {
                            when (event.keyCode) {
                                KeyEvent.KEYCODE_HEADSETHOOK,
                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                                KeyEvent.KEYCODE_VOICE_ASSIST -> {
                                    main.post { onWakeDetected("") }
                                    return true
                                }
                            }
                        }
                        return super.onMediaButtonEvent(mediaButtonIntent)
                    }
                })
                isActive = true
            }
        } catch (_: Throwable) {
            mediaSession = null
        }
    }

    private fun wakeLabel(): String =
        Prefs.wakeWord(this).replaceFirstChar { it.uppercase() }

    private fun orb(): WakeCornerOrb = wakeOrb ?: WakeCornerOrb(this).also { wakeOrb = it }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        when (action) {
            ACTION_DISABLE -> {
                Prefs.setWakeEnabled(this, false)
                stopListening()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopListening()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                pauseInternal()
                return START_STICKY
            }
            ACTION_RESTART -> {
                paused = false
                stopListening()
                return startServiceFully()
            }
            ACTION_START -> {
                paused = false
                return startServiceFully()
            }
            else -> {
                paused = false
                return startServiceFully()
            }
        }
    }

    private fun startServiceFully(): Int {
        if (!canStart(this)) {
            val away = VoiceGuardian.awayArmed(this)
            val reason = when {
                away -> "Voice Guardian Away Mode armed hai — wake word pause hai"
                !Prefs.wakeEnabled(this) -> "Wake word settings me off hai"
                Prefs.apiKey(this).isBlank() -> "Gemini API key set nahi hai"
                else -> "Mic permission nahi mili wake word ke liye"
            }
            if (away) {
                stopListening()
                wakeOrb?.setWanted(false)
                paused = true
                if (running && startForegroundCompat(buildNotification("Away Mode armed — wake paused", tapToTalk = false))) {
                    return START_STICKY
                }
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            Diag.report(this, "Wake", reason)
            stopListening()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = buildNotification(
            "Bolo '${wakeLabel()}'… sun raha hu",
            tapToTalk = false
        )
        acquireWakeLock()
        if (!startForegroundCompat(notification)) return START_NOT_STICKY
        if (!paused) orb().showIdle()
        if (!paused && listener?.isActive == true) {
            listening = true
            return START_STICKY
        }
        if (!paused) startListening()
        return START_STICKY
    }

    private fun pauseInternal() {
        if (paused && listener == null) return
        paused = true
        stopListening()
        wakeOrb?.setWanted(false)
        acquireWakeLock()
        if (running) {
            val text = "Session active — wake paused"
            if (!startForegroundCompat(buildNotification(text, tapToTalk = false))) {
                updateNotification(text, tapToTalk = false)
            }
        }
    }

    private fun resumeInternal() {
        if (!canStart(this)) return
        paused = false
        orb().showIdle()
        if (listener?.isActive == true) {
            listening = true
            updateNotification(
                "Awaaz sunne ke liye taiyaar",
                tapToTalk = false,
                title = "Nova chalu hai"
            )
            return
        }
        startListening()
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            Diag.report(this, "Wake", "Foreground wake start fail: $lastError")
            stopSelf()
            false
        }
    }

    private fun stopForegroundCompat() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
    }

    private fun startListening() {
        if (!running || paused) return
        if (!canStart(this)) return
        if (listener?.isActive == true) {
            listening = true
            return
        }
        stopListening()
        lastError = null
        if (!WakeModelStore.isReady(this)) {
            ensureWakeModel()
            return
        }
        val gen = ++listenGeneration
        val l = VoskWakeListener(
            applicationContext,
            onWake = { query, ultron ->
                main.post {
                    if (gen == listenGeneration) onWakeDetected(query, ultron)
                }
            },
            onUnavailable = { reason ->
                main.post {
                    if (gen == listenGeneration) onUnavailable(reason)
                }
            },
            onReady = {
                main.post {
                    if (gen == listenGeneration && running && !paused) {
                        listening = true
                        Diag.resolve(this, "Wake")
                        orb().showIdle()
                        updateNotification(
                            "Awaaz sunne ke liye taiyaar (local)",
                            tapToTalk = false,
                            title = "Nova chalu hai"
                        )
                    }
                }
            }
        )
        listener = l
        l.start(
            WakeModelStore.modelDir(this),
            Prefs.wakeWord(this),
            Prefs.wakeSensitivity(this),
            Prefs.wakeBatterySaver(this)
        )
    }

    private fun ensureWakeModel() {
        listening = false
        val gen = listenGeneration
        if (WakeModelStore.isDownloading()) {
            updateNotification("Wake model download ho raha hai…", tapToTalk = false)
            main.postDelayed({
                if (running && !paused && gen == listenGeneration && listener == null) {
                    startListening()
                }
            }, 4000L)
            return
        }
        updateNotification("Wake model download shuru ho raha hai…", tapToTalk = false)
        WakeModelStore.ensure(
            this,
            onProgress = { pct ->
                if (running && !paused && gen == listenGeneration) {
                    updateNotification("Wake model download: $pct%", tapToTalk = false)
                }
            },
            onReady = {
                if (gen == listenGeneration && running && !paused && listener == null) {
                    Diag.resolve(this, "Wake")
                    startListening()
                }
            },
            onError = { msg ->
                if (gen == listenGeneration && running && !paused && listener == null) {
                    lastError = msg
                    Diag.report(this, "Wake", "Wake model download fail: $msg")
                    updateNotification(
                        "Wake model download fail — retry ho raha hai",
                        tapToTalk = false
                    )
                    main.postDelayed({
                        if (running && !paused && gen == listenGeneration && listener == null) {
                            startListening()
                        }
                    }, 15000L)
                }
            }
        )
    }

    private fun stopListening() {
        listening = false
        listenGeneration++
        clearTriggerNotification()
        val current = listener
        listener = null
        try {
            current?.stop()
        } catch (_: Throwable) {
        }
    }

    private fun onWakeDetected(query: String, ultron: Boolean = false) {
        if (!running || paused) return
        listenGeneration++
        val old = listener
        listener = null
        listening = false
        try {
            old?.stop()
        } catch (_: Throwable) {
        }
        generation++
        val token = generation
        lastError = null
        val heard = if (ultron) "Ultron" else wakeLabel()
        orb().flash(ultron)
        updateNotification("$heard suna — tap karo ya bolo", tapToTalk = true, title = "$heard chalu hai")
        val launch = Intent(this, MainActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            .putExtra(EXTRA_WAKE, true)
        if (ultron) launch.putExtra(EXTRA_WAKE_ULTRON, true)
        if (query.isNotBlank()) launch.putExtra(EXTRA_WAKE_QUERY, query)
        try {
            startActivity(launch)
        } catch (_: Throwable) {
        }
        postWakeTrigger(query, ultron)
        main.postDelayed({
            if (running && !paused && generation == token && listener == null) {
                startListening()
            }
        }, 9000L)
    }

    private fun postWakeTrigger(query: String, ultron: Boolean = false) {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val launch = Intent(this, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
                .putExtra(EXTRA_WAKE, true)
            if (ultron) launch.putExtra(EXTRA_WAKE_ULTRON, true)
            if (query.isNotBlank()) launch.putExtra(EXTRA_WAKE_QUERY, query)
            val pi = PendingIntent.getActivity(
                this,
                3,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val heard = if (ultron) "Ultron" else wakeLabel()
            val notification = Notification.Builder(this, TRIGGER_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_fg)
                .setContentTitle("$heard suna")
                .setContentText("Tap karo ya bolo")
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_CALL)
                .build()
            manager.notify(TRIGGER_NOTIFICATION_ID, notification)
        } catch (_: Throwable) {
        }
    }

    private fun clearTriggerNotification() {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.cancel(TRIGGER_NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
    }

    private fun onUnavailable(reason: String) {
        listening = false
        listener = null
        wakeOrb?.setWanted(false)
        lastError = reason
        Diag.report(this, "Wake", reason)
        if (running && !paused) {
            updateNotification(reason, tapToTalk = false)
            val token = generation
            main.postDelayed({
                if (running && !paused && generation == token && listener == null) {
                    startListening()
                }
            }, 10000L)
        }
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val label = wakeLabel()
        try {
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        } catch (_: Throwable) {
        }
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Nova wake word",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Nova background me '$label' bolne par sunta hai"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        manager.createNotificationChannel(channel)
        val trigger = NotificationChannel(
            TRIGGER_CHANNEL_ID,
            "Nova wake trigger",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "$label bolne par turant kholne ke liye"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(trigger)
    }

    private fun buildNotification(
        text: String,
        tapToTalk: Boolean,
        title: String = "Nova"
    ): Notification {
        val open = Intent(this, MainActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        if (tapToTalk) open.putExtra(EXTRA_WAKE, true)
        val contentPi = PendingIntent.getActivity(
            this,
            0,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(Notification.PRIORITY_LOW)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .build()
    }

    private fun updateNotification(text: String, tapToTalk: Boolean, title: String = "Nova") {
        if (!running) return
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(text, tapToTalk, title))
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        stopListening()
        wakeOrb?.release()
        wakeOrb = null
        running = false
        listening = false
        generation++
        if (current === this) current = null
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Throwable) {
        }
        mediaSession = null
        stopForegroundCompat()
        super.onDestroy()
    }
}
