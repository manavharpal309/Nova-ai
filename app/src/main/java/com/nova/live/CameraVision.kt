package com.nova.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

object CameraVision {

    private val main = Handler(Looper.getMainLooper())
    private val frameWorker = Executors.newCachedThreadPool()

    private class LiveStream(
        val thread: HandlerThread,
        val handler: Handler,
        val stopAction: () -> Unit
    )

    @Volatile
    private var live: LiveStream? = null

    fun isLiveActive(): Boolean = live != null

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needsCameraPermission(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", "Camera permission not granted. Ask the user to allow camera permission, then try again.")
            .put("needs_camera_permission", true)

    fun look(context: Context, question: String, front: Boolean, callback: (JSONObject) -> Unit) {
        if (!CameraCapture.hasPermission(context)) {
            callback(needsCameraPermission())
            return
        }
        if (isLiveActive()) stop()
        val appCtx = context.applicationContext
        captureFrame(appCtx, front, 1280) { jpeg, rotation, error ->
            if (jpeg == null) {
                callback(fail("Camera capture failed: ${error ?: "unknown"}"))
                return@captureFrame
            }
            frameWorker.execute {
                val result = try {
                    val apiKey = Prefs.apiKey(appCtx)
                    if (LlmRouter.geminiKeys(appCtx).isEmpty()) {
                        throw IllegalStateException("Camera vision ke liye Gemini API key chahiye (Nova Settings).")
                    }
                    val bmp = decodeBitmap(jpeg, rotation, 1280)
                        ?: throw IllegalStateException("Could not decode camera image")
                    val q = question.trim()
                    val prompt = if (q.isEmpty()) {
                        "You are looking through the user's phone camera right now. Describe what you see " +
                            "and mention the most important details. Reply in the user's language " +
                            "(Hindi, Hinglish or English), concisely."
                    } else {
                        "The user is pointing their phone camera at something and asks: \"$q\". " +
                            "Use this camera image to answer accurately and concisely in the user's language " +
                            "(Hindi, Hinglish or English)."
                    }
                    try {
                        ok(ScreenVision.callGemini(apiKey, prompt, bmp))
                    } finally {
                        try {
                            bmp.recycle()
                        } catch (_: Throwable) {
                        }
                    }
                } catch (t: Throwable) {
                    fail("Camera vision failed: ${t.message ?: t.javaClass.simpleName}")
                }
                main.post { callback(result) }
            }
        }
    }

    fun start(
        context: Context,
        front: Boolean,
        durationSeconds: Int,
        onFrame: (ByteArray) -> Unit,
        callback: (JSONObject) -> Unit
    ) {
        if (!CameraCapture.hasPermission(context)) {
            main.post { callback(needsCameraPermission()) }
            return
        }
        val appCtx = context.applicationContext
        frameWorker.execute {
            val result = startBlocking(appCtx, front, durationSeconds, onFrame)
            main.post { callback(result) }
        }
    }

    private fun startBlocking(
        appCtx: Context,
        front: Boolean,
        durationSeconds: Int,
        onFrame: (ByteArray) -> Unit
    ): JSONObject {
        stop()
        val seconds = if (durationSeconds <= 0) 20 else durationSeconds.coerceIn(5, 60)
        val thread = HandlerThread("nova-camera-live")
        thread.start()
        val handler = Handler(thread.looper)
        val stopped = AtomicBoolean(false)
        val processing = AtomicBoolean(false)
        val lastSent = AtomicLong(0L)
        val startError = AtomicReference<String?>(null)
        val readyLatch = java.util.concurrent.CountDownLatch(1)
        var reader: ImageReader? = null
        var device: CameraDevice? = null
        var sessionRef: CameraCaptureSession? = null
        var streamRef: LiveStream? = null

        fun cleanup() {
            try {
                sessionRef?.stopRepeating()
            } catch (_: Throwable) {
            }
            try {
                sessionRef?.close()
            } catch (_: Throwable) {
            }
            try {
                device?.close()
            } catch (_: Throwable) {
            }
            try {
                reader?.close()
            } catch (_: Throwable) {
            }
            sessionRef = null
            device = null
            reader = null
            if (live === streamRef) live = null
            try {
                thread.quitSafely()
            } catch (_: Throwable) {
            }
        }

        fun stopStream() {
            if (stopped.compareAndSet(false, true)) {
                cleanup()
                readyLatch.countDown()
            }
        }

        val stream = LiveStream(thread, handler) { stopStream() }
        streamRef = stream
        live = stream

        val cm = appCtx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (cm == null) {
            stopStream()
            return fail("Camera service unavailable")
        }
        val cameraId = pickCameraId(cm, front)
        if (cameraId == null) {
            stopStream()
            return fail("No camera found on this device")
        }
        val chars = try {
            cm.getCameraCharacteristics(cameraId)
        } catch (_: Throwable) {
            null
        }
        val sensorOrientation = try {
            chars?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        } catch (_: Throwable) {
            0
        }
        val rotation = frameRotation(appCtx, sensorOrientation, front)
        val sizes = try {
            chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.JPEG)
                ?.toList()
                .orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
        val target = pickSize(sizes, 640)
        val imageReader = try {
            ImageReader.newInstance(target.width, target.height, ImageFormat.JPEG, 2)
        } catch (t: Throwable) {
            stopStream()
            return fail("Camera init failed: ${t.message ?: "unknown"}")
        }
        reader = imageReader

        imageReader.setOnImageAvailableListener({ r ->
            val image = try {
                r.acquireLatestImage()
            } catch (_: Throwable) {
                null
            } ?: return@setOnImageAvailableListener
            var frame: ByteArray? = null
            try {
                if (!stopped.get()) {
                    val now = System.currentTimeMillis()
                    val last = lastSent.get()
                    if (now - last >= 800L && lastSent.compareAndSet(last, now) &&
                        processing.compareAndSet(false, true)
                    ) {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        frame = bytes
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    image.close()
                } catch (_: Throwable) {
                }
            }
            val data = frame ?: return@setOnImageAvailableListener
            frameWorker.execute {
                try {
                    if (!stopped.get()) {
                        val out = encodeFrame(data, rotation, 640, 60)
                        if (out != null && !stopped.get()) onFrame(out)
                    }
                } catch (_: Throwable) {
                } finally {
                    processing.set(false)
                }
            }
        }, handler)

        val readerRef = imageReader
        try {
            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (stopped.get()) {
                        try {
                            camera.close()
                        } catch (_: Throwable) {
                        }
                        return
                    }
                    device = camera
                    try {
                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                        req.addTarget(readerRef.surface)
                        req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        try {
                            val af = chars?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                            if (af != null && af.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
                                req.set(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                )
                            }
                        } catch (_: Throwable) {
                        }
                        val request = req.build()
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(listOf(readerRef.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                if (stopped.get()) return
                                sessionRef = session
                                try {
                                    session.setRepeatingRequest(request, null, handler)
                                    readyLatch.countDown()
                                    handler.postDelayed({ stopStream() }, seconds * 1000L)
                                } catch (t: Throwable) {
                                    startError.set("Camera start failed: ${t.message ?: "unknown"}")
                                    stopStream()
                                }
                            }

                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                startError.set("Camera session failed")
                                stopStream()
                            }
                        }, handler)
                    } catch (t: Throwable) {
                        startError.set("Camera error: ${t.message ?: "unknown"}")
                        stopStream()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    startError.set("Camera disconnected")
                    stopStream()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    startError.set("Camera error code $error")
                    stopStream()
                }
            }, handler)
        } catch (t: Throwable) {
            startError.set("Camera open failed: ${t.message ?: "unknown"}")
            stopStream()
            return fail(startError.get() ?: "Camera open failed")
        }

        try {
            if (!readyLatch.await(4, TimeUnit.SECONDS)) {
                startError.set("Camera start timed out")
                stopStream()
            }
        } catch (_: InterruptedException) {
            startError.set("Camera start interrupted")
            stopStream()
        }
        val err = startError.get()
        if (err != null) return fail(err)
        return ok(
            "Live camera streaming started for $seconds seconds. Frames are being sent to you in real time. " +
                "Ask the user to point the camera and speak; answer based on what you see. " +
                "Streaming stops automatically after $seconds seconds, or call camera_vision with mode=stop."
        )
    }

    fun stop(): JSONObject {
        val active = live
        live = null
        if (active != null) {
            try {
                active.stopAction()
            } catch (_: Throwable) {
            }
            return ok("Live camera stopped")
        }
        return ok("Live camera was not running")
    }

    private fun captureFrame(
        ctx: Context,
        front: Boolean,
        preferredLong: Int,
        callback: (ByteArray?, Int, String?) -> Unit
    ) {
        val thread = HandlerThread("nova-camera-frame")
        thread.start()
        val handler = Handler(thread.looper)
        val done = AtomicBoolean(false)
        var reader: ImageReader? = null
        var device: CameraDevice? = null
        var sessionRef: CameraCaptureSession? = null

        fun closeAll() {
            try {
                sessionRef?.close()
            } catch (_: Throwable) {
            }
            try {
                device?.close()
            } catch (_: Throwable) {
            }
            try {
                reader?.close()
            } catch (_: Throwable) {
            }
            sessionRef = null
            device = null
            reader = null
        }

        fun finish(bytes: ByteArray?, rotation: Int, error: String?) {
            if (done.compareAndSet(false, true)) {
                closeAll()
                thread.quitSafely()
                main.post { callback(bytes, rotation, error) }
            }
        }

        handler.postDelayed({ finish(null, 0, "Camera timed out") }, 12_000L)
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (cm == null) {
            finish(null, 0, "Camera service unavailable")
            return
        }
        val cameraId = pickCameraId(cm, front)
        if (cameraId == null) {
            finish(null, 0, "No camera found on this device")
            return
        }
        val chars = try {
            cm.getCameraCharacteristics(cameraId)
        } catch (_: Throwable) {
            null
        }
        val sensorOrientation = try {
            chars?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        } catch (_: Throwable) {
            0
        }
        val rotation = frameRotation(ctx, sensorOrientation, front)
        val sizes = try {
            chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.JPEG)
                ?.toList()
                .orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
        val target = pickSize(sizes, preferredLong)
        val imageReader = try {
            ImageReader.newInstance(target.width, target.height, ImageFormat.JPEG, 2)
        } catch (t: Throwable) {
            finish(null, 0, "Camera init failed: ${t.message ?: "unknown"}")
            return
        }
        reader = imageReader

        imageReader.setOnImageAvailableListener({ r ->
            val image = try {
                r.acquireNextImage()
            } catch (_: Throwable) {
                null
            } ?: return@setOnImageAvailableListener
            var bytes: ByteArray? = null
            var err: String? = null
            try {
                val buffer = image.planes[0].buffer
                val data = ByteArray(buffer.remaining())
                buffer.get(data)
                bytes = data
            } catch (t: Throwable) {
                err = t.message ?: "read failed"
            } finally {
                try {
                    image.close()
                } catch (_: Throwable) {
                }
            }
            if (bytes != null) finish(bytes, rotation, null) else finish(null, 0, err)
        }, handler)

        val readerRef = imageReader
        try {
            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    try {
                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                        req.addTarget(readerRef.surface)
                        try {
                            val af = chars?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                            if (af != null && af.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
                                req.set(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                )
                            }
                        } catch (_: Throwable) {
                        }
                        val request = req.build()
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(listOf(readerRef.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                sessionRef = session
                                try {
                                    session.capture(request, null, handler)
                                } catch (t: Throwable) {
                                    finish(null, rotation, "Capture failed: ${t.message ?: "unknown"}")
                                }
                            }

                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                finish(null, rotation, "Camera session failed")
                            }
                        }, handler)
                    } catch (t: Throwable) {
                        finish(null, rotation, "Camera error: ${t.message ?: "unknown"}")
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    finish(null, rotation, "Camera disconnected")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    finish(null, rotation, "Camera error code $error")
                }
            }, handler)
        } catch (t: Throwable) {
            finish(null, rotation, "Camera open failed: ${t.message ?: "unknown"}")
        }
    }

    private fun pickCameraId(cm: CameraManager, front: Boolean): String? {
        val wanted = if (front) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return try {
            val ids = cm.cameraIdList
            ids.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == wanted
            } ?: ids.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) !=
                    CameraCharacteristics.LENS_FACING_EXTERNAL
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun pickSize(sizes: List<Size>, preferredLong: Int): Size {
        if (sizes.isEmpty()) return Size(640, 480)
        val upper = maxOf(preferredLong, 960)
        val near = sizes.filter { s ->
            val long = maxOf(s.width, s.height)
            long in 480..upper
        }
        val pool = near.ifEmpty {
            sizes.filter { s ->
                val long = maxOf(s.width, s.height)
                long in 240..1920
            }
        }
        val candidates = pool.ifEmpty { sizes }
        return candidates.minBy { s -> abs(maxOf(s.width, s.height) - preferredLong) }
    }

    private fun frameRotation(ctx: Context, sensorOrientation: Int, front: Boolean): Int {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        @Suppress("DEPRECATION")
        val rot = try {
            wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
        } catch (_: Throwable) {
            Surface.ROTATION_0
        }
        val degrees = when (rot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return if (front) {
            (sensorOrientation + degrees) % 360
        } else {
            (sensorOrientation - degrees + 360) % 360
        }
    }

    private fun decodeBitmap(jpeg: ByteArray, rotation: Int, maxLong: Int): Bitmap? {
        var bmp = try {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        } catch (_: Throwable) {
            null
        } ?: return null
        if (rotation != 0) {
            try {
                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (rotated !== bmp) {
                    bmp.recycle()
                    bmp = rotated
                }
            } catch (_: Throwable) {
            }
        }
        val long = maxOf(bmp.width, bmp.height)
        if (long > maxLong) {
            val scale = maxLong.toFloat() / long
            val w = (bmp.width * scale).toInt().coerceAtLeast(1)
            val h = (bmp.height * scale).toInt().coerceAtLeast(1)
            try {
                val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
                if (scaled !== bmp) {
                    bmp.recycle()
                    bmp = scaled
                }
            } catch (_: Throwable) {
            }
        }
        return bmp
    }

    private fun encodeFrame(jpeg: ByteArray, rotation: Int, maxLong: Int, quality: Int): ByteArray? {
        val bmp = decodeBitmap(jpeg, rotation, maxLong) ?: return null
        try {
            val out = ByteArrayOutputStream()
            return if (bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)) out.toByteArray() else null
        } finally {
            try {
                bmp.recycle()
            } catch (_: Throwable) {
            }
        }
    }
}
