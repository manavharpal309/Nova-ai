package com.nova.live

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ScreenRecorder {
    const val EXTRA_AUDIO = "audio"
    const val CHANNEL = "nova_screen_record"
    const val NOTIF_ID = 4322
    const val SAVED_NOTIF_ID = 4323

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun isRecording(ctx: Context): Boolean = ScreenRecordService.running

    fun start(ctx: Context, audio: Boolean): JSONObject {
        return try {
            val intent = Intent(ctx, ScreenRecordActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_AUDIO, audio)
            ctx.startActivity(intent)
            ok("Screen recording ki permission screen khul gayi. User 'Start now' dabaye aur record karna shuru ho jayega. Recording stop karne ke liye screen_recorder action=stop bolo.")
        } catch (t: Throwable) {
            fail("Screen recording permission screen open nahi hui: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun stop(ctx: Context): JSONObject {
        if (!ScreenRecordService.running) return fail("Screen recording abhi chal nahi rahi hai")
        return try {
            val intent = Intent(ctx, ScreenRecordService::class.java)
                .setAction(ScreenRecordService.ACTION_STOP)
            ctx.startService(intent)
            ok("Screen recording stop ho rahi hai… saved file ki notification aa jayegi.")
        } catch (t: Throwable) {
            fail("Screen recording stop nahi ho payi: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun status(ctx: Context): JSONObject {
        return if (ScreenRecordService.running) {
            val since = ScreenRecordService.startedAt
            val secs = if (since > 0) ((System.currentTimeMillis() - since) / 1000) else 0
            ok("Screen recording chal rahi hai (${secs}s). Output: ${ScreenRecordService.currentLabel(ctx)}. Stop karne ke liye screen_recorder action=stop.")
        } else {
            val last = ScreenRecordService.lastSavedLabel
            if (last.isNotBlank()) {
                ok("Screen recording chal nahi rahi. Last saved: $last")
            } else {
                ok("Screen recording chal nahi rahi. Start karne ke liye screen_recorder action=start (optional audio=true).")
            }
        }
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        return when (args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }) {
            "start", "record", "on" -> start(ctx, args.optBoolean("audio", false))
            "stop", "off", "end" -> stop(ctx)
            "status", "state" -> status(ctx)
            else -> fail("Unknown screen_recorder action. Use start, stop or status.")
        }
    }
}

class ScreenRecordActivity : Activity() {
    companion object {
        private const val REQ_CAPTURE = 4322
    }

    private var requestAudio = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ScreenRecordService.running) {
            Toast.makeText(this, "Screen recording pehle se chal rahi hai", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        requestAudio = intent?.getBooleanExtra(ScreenRecorder.EXTRA_AUDIO, false) ?: false
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            if (manager == null) {
                Toast.makeText(this, "Screen recording is device par available nahi hai", Toast.LENGTH_LONG).show()
                finish()
                return
            }
            @Suppress("DEPRECATION")
            startActivityForResult(manager.createScreenCaptureIntent(), REQ_CAPTURE)
        } catch (t: Throwable) {
            Toast.makeText(this, "Screen recording start nahi hui: ${t.message ?: "error"}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                try {
                    ScreenRecordService.start(this, resultCode, data, requestAudio)
                } catch (t: Throwable) {
                    Toast.makeText(this, "Screen recording start nahi hui: ${t.message ?: "error"}", Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(this, "Screen recording permission cancel ho gayi", Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }
}

class ScreenRecordService : Service() {
    companion object {
        const val ACTION_START = "com.nova.live.action.SCREEN_RECORD_START"
        const val ACTION_STOP = "com.nova.live.action.SCREEN_RECORD_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_AUDIO = "audio"

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var startedAt: Long = 0L
            private set

        @Volatile
        var lastSavedLabel: String = ""
            private set

        private var recordingUri: Uri? = null

        fun currentLabel(ctx: Context): String {
            return recordingUri?.let { "Movies/Nova (MediaStore video)" } ?: "Movies/Nova"
        }

        fun start(ctx: Context, resultCode: Int, data: Intent, audio: Boolean) {
            val intent = Intent(ctx, ScreenRecordService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_AUDIO, audio)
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

    private var mediaRecorder: MediaRecorder? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var outputPfd: ParcelFileDescriptor? = null
    private var outputUri: Uri? = null
    private var outputFile: File? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                ensureChannel()
                if (!startForegroundCompat()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
                val data = intent?.let { resultData(it) }
                val audio = intent?.getBooleanExtra(EXTRA_AUDIO, false) ?: false
                if (resultCode != Activity.RESULT_OK || data == null) {
                    Toast.makeText(this, "Screen recording permission nahi mili", Toast.LENGTH_SHORT).show()
                    finishAndStop()
                    return START_NOT_STICKY
                }
                startCapture(resultCode, data, audio)
            }
            ACTION_STOP -> {
                stopRecording()
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(ScreenRecorder.CHANNEL) == null) {
                val ch = NotificationChannel(
                    ScreenRecorder.CHANNEL,
                    "Screen recording",
                    NotificationManager.IMPORTANCE_LOW
                )
                ch.description = "Nova screen recorder status"
                nm.createNotificationChannel(ch)
            }
        } catch (_: Throwable) {
        }
    }

    private fun notification(title: String, text: String, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this,
            4322,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, ScreenRecorder.CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
        if (ongoing) {
            val stop = PendingIntent.getService(
                this,
                4323,
                Intent(this, ScreenRecordService::class.java).setAction(ACTION_STOP),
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
            val n = notification("Screen recording", "Recording screen…", true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    ScreenRecorder.NOTIF_ID,
                    n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(ScreenRecorder.NOTIF_ID, n)
            }
            true
        } catch (t: Throwable) {
            Toast.makeText(this, "Screen recording foreground start nahi hua: ${t.message ?: "error"}", Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun startCapture(resultCode: Int, data: Intent, withAudio: Boolean) {
        if (running) {
            stopRecording()
        }
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpManager == null) {
            Toast.makeText(this, "MediaProjection service available nahi hai", Toast.LENGTH_SHORT).show()
            finishAndStop()
            return
        }
        val dm = resources.displayMetrics
        val width = (dm.widthPixels and 1.inv()).coerceAtLeast(2)
        val height = (dm.heightPixels and 1.inv()).coerceAtLeast(2)
        val density = dm.densityDpi.coerceAtLeast(120)
        val audioWanted = withAudio &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        try {
            val prepared = prepareRecorder(width, height, audioWanted)
                ?: if (audioWanted) prepareRecorder(width, height, false) else null
            if (prepared == null) {
                Toast.makeText(this, "Screen recorder prepare nahi hua", Toast.LENGTH_LONG).show()
                finishAndStop()
                return
            }
            val recorder = prepared.first
            val displayLabel = prepared.second
            val mp = mpManager.getMediaProjection(resultCode, data)
            if (mp == null) {
                cleanupRecorder(recorder, displayLabel, false)
                Toast.makeText(this, "Screen capture session nahi mila", Toast.LENGTH_LONG).show()
                finishAndStop()
                return
            }
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    handler.post { if (running) stopRecording() }
                }
            }
            mp.registerCallback(callback, handler)
            val vd = mp.createVirtualDisplay(
                "NovaScreen",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface,
                null,
                handler
            )
            recorder.start()
            mediaRecorder = recorder
            projection = mp
            projectionCallback = callback
            virtualDisplay = vd
            recordingUri = outputUri
            running = true
            startedAt = System.currentTimeMillis()
            lastSavedLabel = ""
            Prefs.get(this).edit().putBoolean(Prefs.KEY_SCREEN_RECORD_STATE, true).apply()
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.notify(ScreenRecorder.NOTIF_ID, notification("Screen recording", "Recording screen… tap Stop to finish", true))
            } catch (_: Throwable) {
            }
        } catch (t: Throwable) {
            Toast.makeText(this, "Screen recording failed: ${t.message ?: t.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            cleanupFailed()
        }
    }

    private fun prepareRecorder(width: Int, height: Int, withAudio: Boolean): Pair<MediaRecorder, String>? {
        var recorder: MediaRecorder? = null
        var pfd: ParcelFileDescriptor? = null
        var uri: Uri? = null
        var file: File? = null
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val name = "screen_$stamp.mp4"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Nova")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                if (uri == null) throw IllegalStateException("MediaStore video entry create nahi hui")
                pfd = contentResolver.openFileDescriptor(uri, "w")
                if (pfd == null) throw IllegalStateException("Video output file open nahi hui")
            } else {
                val base = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir
                val dir = File(base, "Nova")
                if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Movies/Nova folder create nahi hua")
                file = File(dir, name)
                pfd = ParcelFileDescriptor.open(
                    file,
                    ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE
                )
            }
            recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            if (withAudio) recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setOutputFile(pfd.fileDescriptor)
            recorder.setVideoFrameRate(30)
            recorder.setVideoEncodingBitRate(6_000_000)
            recorder.setVideoSize(width, height)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (withAudio) {
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                recorder.setAudioEncodingBitRate(128_000)
                recorder.setAudioSamplingRate(44_100)
            }
            recorder.prepare()
            outputPfd = pfd
            outputUri = uri
            outputFile = file
            val label = if (uri != null) "Movies/Nova/$name" else (file?.absolutePath ?: name)
            return recorder to label
        } catch (t: Throwable) {
            try {
                recorder?.reset()
                recorder?.release()
            } catch (_: Throwable) {
            }
            try {
                pfd?.close()
            } catch (_: Throwable) {
            }
            try {
                if (uri != null) contentResolver.delete(uri, null, null)
                file?.delete()
            } catch (_: Throwable) {
            }
            return null
        }
    }

    private fun stopRecording() {
        if (!running) {
            finishAndStop()
            return
        }
        running = false
        val recorder = mediaRecorder
        mediaRecorder = null
        var stopOk = false
        try {
            recorder?.stop()
            stopOk = true
        } catch (_: Throwable) {
            stopOk = false
        }
        try {
            recorder?.reset()
            recorder?.release()
        } catch (_: Throwable) {
        }
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        virtualDisplay = null
        try {
            projectionCallback?.let { projection?.unregisterCallback(it) }
        } catch (_: Throwable) {
        }
        try {
            projection?.stop()
        } catch (_: Throwable) {
        }
        projection = null
        projectionCallback = null
        val uri = outputUri
        val file = outputFile
        val pfd = outputPfd
        outputUri = null
        outputFile = null
        outputPfd = null
        recordingUri = uri
        val label = when {
            uri != null -> "Movies/Nova"
            file != null -> file.absolutePath
            else -> ""
        }
        try {
            if (uri != null) {
                if (stopOk) {
                    val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    contentResolver.update(uri, done, null, null)
                } else {
                    contentResolver.delete(uri, null, null)
                }
            } else if (file != null && !stopOk) {
                file.delete()
            }
        } catch (_: Throwable) {
        }
        try {
            pfd?.close()
        } catch (_: Throwable) {
        }
        startedAt = 0L
        lastSavedLabel = if (stopOk) label else ""
        Prefs.get(this).edit().putBoolean(Prefs.KEY_SCREEN_RECORD_STATE, false).apply()
        finishAndStop()
        if (stopOk) {
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.notify(
                    ScreenRecorder.SAVED_NOTIF_ID,
                    notification("Screen recording saved", label, false)
                )
            } catch (_: Throwable) {
            }
        }
    }

    private fun cleanupRecorder(recorder: MediaRecorder, label: String, updateDone: Boolean) {
        try {
            recorder.reset()
            recorder.release()
        } catch (_: Throwable) {
        }
        cleanupFailed()
    }

    private fun cleanupFailed() {
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        virtualDisplay = null
        try {
            projectionCallback?.let { projection?.unregisterCallback(it) }
        } catch (_: Throwable) {
        }
        try {
            projection?.stop()
        } catch (_: Throwable) {
        }
        projection = null
        projectionCallback = null
        try {
            outputPfd?.close()
        } catch (_: Throwable) {
        }
        outputPfd = null
        val uri = outputUri
        outputUri = null
        try {
            if (uri != null) contentResolver.delete(uri, null, null)
            outputFile?.delete()
        } catch (_: Throwable) {
        }
        outputFile = null
        running = false
        startedAt = 0L
        Prefs.get(this).edit().putBoolean(Prefs.KEY_SCREEN_RECORD_STATE, false).apply()
        finishAndStop()
    }

    private fun finishAndStop() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        if (running) {
            stopRecording()
        }
        super.onDestroy()
    }
}
