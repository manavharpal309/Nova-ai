package com.nova.live

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

object LiveScreenShare {

    private const val TAG = "NovaLiveScreen"
    private const val EXTRA_MODE = "mode"
    private const val EXTRA_DURATION = "duration_seconds"
    private const val EXTRA_INTERVAL = "interval_ms"

    @Volatile
    private var frameSink: ((ByteArray) -> Unit)? = null

    @Volatile
    var running: Boolean = false
        private set

    @Volatile
    private var pendingStart: Boolean = false

    @Volatile
    private var mode: String = LiveScreenCore.MODE_QA

    @Volatile
    private var frames: Int = 0

    @Volatile
    private var startedAtMs: Long = 0L

    @Volatile
    private var durationMs: Long = 0L

    @Volatile
    private var intervalMs: Long = 1000L

    @Volatile
    var lastError: String = ""
        private set

    internal fun reportError(message: String) {
        lastError = message
    }

    fun start(
        ctx: Context,
        modeRaw: String,
        durationRequested: Int,
        fps: Int,
        onFrame: (ByteArray) -> Unit
    ): JSONObject {
        val wantedMode = LiveScreenCore.normalizeMode(modeRaw)
        val (batteryPercent, charging) = battery(ctx)
        val duration = LiveScreenCore.durationSeconds(wantedMode, durationRequested, batteryPercent, charging)
        if (duration <= 0) {
            return fail(
                "Battery bahut kam hai (${batteryPercent}%). Charging lagao ya battery badhne do, phir live screen share karo."
            )
        }
        if (running || pendingStart) {
            return JSONObject()
                .put("ok", true)
                .put("already", true)
                .put("result", "Live screen share pehle se chal raha hai (mode $mode, $frames frames).")
        }
        frameSink = onFrame
        pendingStart = true
        val lowPower = LiveScreenCore.lowPowerMode(batteryPercent, charging)
        val base = LiveScreenCore.baseIntervalMs(wantedMode, fps)
        val interval = LiveScreenCore.batteryAdjustedInterval(base, batteryPercent, charging)
        val intent = Intent(ctx, LiveScreenActivity::class.java)
            .putExtra(EXTRA_MODE, wantedMode)
            .putExtra(EXTRA_DURATION, duration)
            .putExtra(EXTRA_INTERVAL, interval)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(intent)
            JSONObject()
                .put("ok", true)
                .put("starting", true)
                .put("mode", wantedMode)
                .put("max_seconds", duration)
                .put("interval_ms", interval)
                .put("low_power", lowPower)
                .put(
                    "result",
                    "Screen share consent screen khol diya. User Allow karega to screen frames live voice session me stream honge (mode $wantedMode, ${duration}s max, ${interval}ms/frame)."
                )
        } catch (t: Throwable) {
            pendingStart = false
            frameSink = null
            lastError = t.message ?: t.javaClass.simpleName
            fail("Screen share consent screen nahi khuli: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun stop(ctx: Context): JSONObject {
        val wasActive = running || pendingStart
        val count = frames
        if (!wasActive) {
            return JSONObject().put("ok", true).put("result", "Live screen share chal nahi raha tha.")
        }
        pendingStart = false
        frameSink = null
        running = false
        return try {
            ctx.startService(
                Intent(ctx, LiveScreenService::class.java).setAction(LiveScreenService.ACTION_STOP)
            )
            JSONObject().put("ok", true).put(
                "result",
                if (wasActive) "Live screen share band kar diya ($count frames)."
                else "Live screen share chal nahi raha tha."
            )
        } catch (t: Throwable) {
            JSONObject().put("ok", true).put("result", "Live screen share band kar diya ($count frames).")
        }
    }

    fun statusJson(): JSONObject {
        val elapsed = if (running && startedAtMs > 0L) {
            (SystemClock.elapsedRealtime() - startedAtMs) / 1000L
        } else 0L
        return JSONObject()
            .put("ok", true)
            .put("running", running)
            .put("starting", pendingStart)
            .put("mode", mode)
            .put("frames", frames)
            .put("elapsed_seconds", elapsed)
            .put("interval_ms", intervalMs)
            .put("last_error", lastError)
            .put(
                "result",
                when {
                    running -> "Live screen share ON hai (mode $mode, $frames frames, ${elapsed}s)."
                    pendingStart -> "Screen share consent ka intezaar hai."
                    else -> "Live screen share OFF hai."
                }
            )
    }

    fun clearPending() {
        pendingStart = false
        frameSink = null
    }

    internal fun onServiceStarted(modeRaw: String, durationSec: Int, intervalMsRaw: Long) {
        mode = LiveScreenCore.normalizeMode(modeRaw)
        frames = 0
        startedAtMs = SystemClock.elapsedRealtime()
        durationMs = durationSec * 1000L
        intervalMs = intervalMsRaw
        lastError = ""
        pendingStart = false
        running = true
    }

    internal fun dispatchFrame(jpeg: ByteArray) {
        if (!running) return
        frames++
        try {
            frameSink?.invoke(jpeg)
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
        }
    }

    internal fun finish() {
        running = false
        pendingStart = false
        frameSink = null
    }

    fun battery(ctx: Context): Pair<Int, Boolean> = try {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        pct to charging
    } catch (_: Throwable) {
        -1 to false
    }

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)
}

class LiveScreenActivity : Activity() {

    companion object {
        private const val REQ_CAPTURE = 4323
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_DURATION = "duration_seconds"
        private const val EXTRA_INTERVAL = "interval_ms"
    }

    private var mode = LiveScreenCore.MODE_QA
    private var durationSec = 45
    private var intervalMs = 1000L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent?.getStringExtra(EXTRA_MODE) ?: LiveScreenCore.MODE_QA
        durationSec = intent?.getIntExtra(EXTRA_DURATION, 45) ?: 45
        intervalMs = intent?.getLongExtra(EXTRA_INTERVAL, 1000L) ?: 1000L
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            if (manager == null) {
                Toast.makeText(this, "Screen share is device par available nahi hai", Toast.LENGTH_LONG).show()
                LiveScreenShare.clearPending()
                finish()
                return
            }
            @Suppress("DEPRECATION")
            startActivityForResult(manager.createScreenCaptureIntent(), REQ_CAPTURE)
        } catch (t: Throwable) {
            Toast.makeText(this, "Screen share start nahi hua: ${t.message ?: "error"}", Toast.LENGTH_LONG).show()
            LiveScreenShare.clearPending()
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                try {
                    LiveScreenService.start(this, resultCode, data, mode, durationSec, intervalMs)
                } catch (t: Throwable) {
                    Toast.makeText(this, "Screen share start nahi hua: ${t.message ?: "error"}", Toast.LENGTH_LONG).show()
                    LiveScreenShare.clearPending()
                }
            } else {
                Toast.makeText(this, "Screen share permission cancel ho gayi", Toast.LENGTH_SHORT).show()
                LiveScreenShare.clearPending()
            }
        }
        finish()
    }
}

class LiveScreenService : Service() {

    companion object {
        const val ACTION_START = "com.nova.live.action.LIVE_SCREEN_START"
        const val ACTION_STOP = "com.nova.live.action.LIVE_SCREEN_STOP"
        const val CHANNEL = "nova_live_screen"
        const val NOTIF_ID = 4330
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_DURATION = "duration_seconds"
        private const val EXTRA_INTERVAL = "interval_ms"

        fun start(
            ctx: Context,
            resultCode: Int,
            data: Intent,
            mode: String,
            durationSec: Int,
            intervalMs: Long
        ) {
            val intent = Intent(ctx, LiveScreenService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_MODE, mode)
                .putExtra(EXTRA_DURATION, durationSec)
                .putExtra(EXTRA_INTERVAL, intervalMs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }

        @Suppress("DEPRECATION")
        private fun resultData(intent: Intent): Intent? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                intent.getParcelableExtra(EXTRA_RESULT_DATA)
            }
    }

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastSentAt = 0L
    private var mode = LiveScreenCore.MODE_QA
    private var intervalMs = 1000L
    private var durationSec = 45

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val cmd = intent
        if (cmd == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (cmd.action) {
            ACTION_START -> {
                ensureChannel()
                if (!startForegroundCompat()) {
                    LiveScreenShare.finish()
                    stopSelf()
                    return START_NOT_STICKY
                }
                val resultCode = cmd.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = resultData(cmd)
                if (resultCode != Activity.RESULT_OK || data == null) {
                    Toast.makeText(this, "Screen share permission nahi mili", Toast.LENGTH_SHORT).show()
                    stopShare()
                    return START_NOT_STICKY
                }
                mode = cmd.getStringExtra(EXTRA_MODE) ?: LiveScreenCore.MODE_QA
                durationSec = cmd.getIntExtra(EXTRA_DURATION, 45).coerceIn(5, 120)
                intervalMs = cmd.getLongExtra(EXTRA_INTERVAL, 1000L).coerceIn(200L, 5000L)
                startCapture(resultCode, data)
            }
            ACTION_STOP -> stopShare()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpManager == null) {
            Toast.makeText(this, "MediaProjection service available nahi hai", Toast.LENGTH_SHORT).show()
            stopShare()
            return
        }
        val dm = resources.displayMetrics
        val (batteryPercent, charging) = LiveScreenShare.battery(this)
        val lowPower = LiveScreenCore.lowPowerMode(batteryPercent, charging)
        val (width, height) = LiveScreenCore.resolutionFor(dm.widthPixels, dm.heightPixels, lowPower)
        val density = dm.densityDpi.coerceAtLeast(120)
        val mp = try {
            mpManager.getMediaProjection(resultCode, data)
        } catch (_: Throwable) {
            null
        }
        if (mp == null) {
            Toast.makeText(this, "Screen capture session nahi mila", Toast.LENGTH_LONG).show()
            stopShare()
            return
        }
        try {
            val thread = HandlerThread("nova-live-screen")
            thread.start()
            val handler = Handler(thread.looper)
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    mainHandler.post { stopShare() }
                }
            }
            mp.registerCallback(callback, handler)
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            val processing = AtomicBoolean(false)
            reader.setOnImageAvailableListener({ r ->
                val image = try {
                    r.acquireLatestImage()
                } catch (_: Throwable) {
                    null
                }
                if (image != null) {
                    val now = SystemClock.elapsedRealtime()
                    val (bp, ch) = LiveScreenShare.battery(this@LiveScreenService)
                    val adjusted = LiveScreenCore.batteryAdjustedInterval(intervalMs, bp, ch)
                    if (now - lastSentAt < adjusted || !processing.compareAndSet(false, true)) {
                        image.close()
                    } else {
                        lastSentAt = now
                        try {
                            val jpeg = imageToJpeg(image, width, height)
                            if (jpeg != null) LiveScreenShare.dispatchFrame(jpeg)
                        } catch (t: Throwable) {
                            LiveScreenShare.reportError(t.message ?: t.javaClass.simpleName)
                        } finally {
                            try {
                                image.close()
                            } catch (_: Throwable) {
                            }
                            processing.set(false)
                        }
                    }
                }
            }, handler)
            val vd = mp.createVirtualDisplay(
                "NovaLiveScreen",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
            if (vd == null) {
                reader.close()
                mp.stop()
                thread.quitSafely()
                Toast.makeText(this, "Live screen virtual display nahi bana", Toast.LENGTH_LONG).show()
                stopShare()
                return
            }
            handlerThread = thread
            captureHandler = handler
            projection = mp
            projectionCallback = callback
            virtualDisplay = vd
            imageReader = reader
            lastSentAt = 0L
            LiveScreenShare.onServiceStarted(mode, durationSec, intervalMs)
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.notify(
                    NOTIF_ID,
                    notification(
                        "Nova live screen ON",
                        if (mode == LiveScreenCore.MODE_GAME) "Game commentary live — tap Stop to end"
                        else "Screen share live — tap Stop to end",
                        true
                    )
                )
            } catch (_: Throwable) {
            }
            handler.postDelayed({ stopShare() }, durationSec * 1000L)
        } catch (t: Throwable) {
            Log.w("NovaLiveScreen", "startCapture failed", t)
            Toast.makeText(this, "Live screen share start nahi hua: ${t.message ?: t.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            stopShare()
        }
    }

    private fun imageToJpeg(image: Image, width: Int, height: Int): ByteArray? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        val bmpWidth = width + if (pixelStride > 0 && rowPadding > 0) rowPadding / pixelStride else 0
        val bmp = Bitmap.createBitmap(bmpWidth, height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(buffer)
        val cropped = if (bmpWidth != width) {
            Bitmap.createBitmap(bmp, 0, 0, width, height)
        } else {
            bmp
        }
        val out = ByteArrayOutputStream()
        cropped.compress(Bitmap.CompressFormat.JPEG, 55, out)
        if (cropped !== bmp) cropped.recycle()
        bmp.recycle()
        return out.toByteArray()
    }

    private fun ensureChannel() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL) == null) {
                val ch = NotificationChannel(CHANNEL, "Nova live screen", NotificationManager.IMPORTANCE_LOW)
                ch.description = "Live screen share status"
                nm.createNotificationChannel(ch)
            }
        } catch (_: Throwable) {
        }
    }

    private fun notification(title: String, text: String, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this,
            4330,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
        if (ongoing) {
            val stop = PendingIntent.getService(
                this,
                4331,
                Intent(this, LiveScreenService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_launcher_fg),
                    "Stop",
                    stop
                ).build()
            )
        }
        return builder.build()
    }

    private fun startForegroundCompat(): Boolean {
        return try {
            val n = notification("Nova live screen", "Screen share live…", true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIF_ID, n)
            }
            true
        } catch (t: Throwable) {
            Toast.makeText(this, "Live screen foreground start nahi hua: ${t.message ?: "error"}", Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun stopShare() {
        try {
            captureHandler?.removeCallbacksAndMessages(null)
        } catch (_: Throwable) {
        }
        captureHandler = null
        try {
            imageReader?.close()
        } catch (_: Throwable) {
        }
        imageReader = null
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        virtualDisplay = null
        try {
            projectionCallback?.let { projection?.unregisterCallback(it) }
        } catch (_: Throwable) {
        }
        projectionCallback = null
        try {
            projection?.stop()
        } catch (_: Throwable) {
        }
        projection = null
        try {
            handlerThread?.quitSafely()
        } catch (_: Throwable) {
        }
        handlerThread = null
        LiveScreenShare.finish()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIF_ID)
        } catch (_: Throwable) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        stopShare()
        super.onDestroy()
    }
}
