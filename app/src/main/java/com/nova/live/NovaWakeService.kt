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
        const val ACTION_STOP_SESSION = "com.nova.live.action.WAKE_STOP_SESSION"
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
            svc.main.post { svc.wakeOrb?.refresh() }
        }

        fun stopHeadlessForUi() {
            val svc = current ?: return
            svc.main.post { svc.stopHeadless(false) }
        }

        internal fun clearError() {
            lastError = null
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var listener: VoskWakeListener? = null
    private var headless: HeadlessVoiceSession? = null
    private var wakeOrb: WakeEdgeLight? = null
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

    private fun orb(): WakeEdgeLight = wakeOrb ?: WakeEdgeLight(this).also { wakeOrb = it }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        when (action) {
            ACTION_DISABLE -> {
                Prefs.setWakeEnabled(this, false)
                stopHeadlessInternal()
                stopListening()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopHeadlessInternal()
                stopListening()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_SESSION -> {
                stopHeadless(true)
                return START_STICKY
            }
            ACTION_PAUSE -> {
                pauseInternal()
                return START_STICKY
            }
            ACTION_RESTART -> {
                stopHeadlessInternal()
                paused = false
                stopListening()
                return startServiceFully()
            }
            ACTION_START -> {
                stopHeadlessInternal()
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
        if (!paused && listener?.isActive == true) {
            listening = true
            return START_STICKY
        }
        if (!paused) startListening()
        return START_STICKY
    }

    private fun pauseInternal() {
        stopHeadlessInternal()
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
        stopHeadlessInternal()
        if (!canStart(this)) return
        paused = false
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
        val ownerProfile = VoiceGuardian.profile(this)
        val ownerOn = Prefs.ownerOnlyVoice(this) && VoiceGuardian.enabled(this) &&
            ownerProfile != null
        val ownerThreshold = if (ownerOn) {
            VoiceGuardian.effectiveThreshold(this, ownerProfile)
        } else {
            null
        }
        val ownerOnly = ownerOn && ownerThreshold != null
        l.start(
            WakeModelStore.modelDir(this),
            Prefs.wakeWord(this),
            Prefs.wakeSensitivity(this),
            Prefs.wakeBatterySaver(this),
            ownerProfile = if (ownerOnly) ownerProfile!!.embeddings else emptyList(),
            ownerThreshold = ownerThreshold,
            ownerOnly = ownerOnly,
            mediaGuard = Prefs.wakeMediaGuard(this)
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
        if (!MainActivity.foreground) {
            clearTriggerNotification()
            startHeadlessSession(query, ultron)
            return
        }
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

    private fun startHeadlessSession(query: String, ultron: Boolean) {
        paused = true
        wakeOrb?.setWanted(false)
        val heard = if (ultron) "Ultron" else wakeLabel()
        var self: HeadlessVoiceSession? = null
        val session = HeadlessVoiceSession(this, object : HeadlessVoiceSession.Callback {
            override fun onStatus(text: String, speaking: Boolean) {
                if (!running || headless !== self) return
                updateNotification(
                    text,
                    tapToTalk = false,
                    title = if (speaking) "Nova bol rahi hai" else "Nova sun rahi hai",
                    sessionActive = true
                )
            }

            override fun onClosed(reason: String?) {
                main.post {
                    if (headless !== self) return@post
                    headless = null
                    onHeadlessClosed(reason)
                }
            }
        })
        self = session
        headless = session
        acquireWakeLock()
        updateNotification(
            "Connect ho rahi hu…",
            tapToTalk = false,
            title = "$heard chalu hai",
            sessionActive = true
        )
        session.start(query, ultron)
    }

    private fun stopHeadlessInternal() {
        val session = headless
        headless = null
        if (session != null) {
            try {
                session.stop()
            } catch (_: Throwable) {
            }
        }
    }

    private fun stopHeadless(resumeWake: Boolean) {
        val session = headless ?: return
        headless = null
        try {
            session.stop()
        } catch (_: Throwable) {
        }
        if (!running) return
        if (resumeWake) {
            paused = false
            startListening()
        } else {
            paused = true
            updateNotification("Session active — wake paused", tapToTalk = false)
        }
    }

    private fun onHeadlessClosed(reason: String?) {
        if (!running) return
        if (reason != null && reason.startsWith("error")) {
            paused = false
            val msg = reason.removePrefix("error").trimStart(':', ' ').ifEmpty { "Connection fail" }
                .take(100)
            lastError = msg
            Diag.report(this, "Connection", "Background session fail: $msg")
            updateNotification("Error: $msg", tapToTalk = false)
            main.postDelayed({
                if (running && !paused && headless == null) startListening()
            }, 5000L)
            return
        }
        paused = false
        startListening()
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
        title: String = "Nova",
        sessionActive: Boolean = false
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
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(Notification.PRIORITY_LOW)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(if (sessionActive) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_SECRET)
        if (sessionActive) {
            val stop = Intent(this, NovaWakeService::class.java).setAction(ACTION_STOP_SESSION)
            val stopPi = PendingIntent.getService(
                this,
                2,
                stop,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_pause, "Band karo", stopPi)
        }
        return builder.build()
    }

    private fun updateNotification(
        text: String,
        tapToTalk: Boolean,
        title: String = "Nova",
        sessionActive: Boolean = false
    ) {
        if (!running) return
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(text, tapToTalk, title, sessionActive))
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        stopHeadlessInternal()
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
