package com.nova.live

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

object CameraCapture {

    fun hasPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun capture(ctx: Context, front: Boolean, callback: (JSONObject) -> Unit) {
        if (!hasPermission(ctx)) {
            callback(
                JSONObject()
                    .put("ok", false)
                    .put(
                        "error",
                        "Camera permission not granted. Ask the user to allow camera permission, then try again."
                    )
                    .put("needs_camera_permission", true)
            )
            return
        }

        val appCtx = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        val thread = HandlerThread("nova-camera")
        thread.start()
        val handler = Handler(thread.looper)
        val finished = AtomicBoolean(false)
        var cleanup: () -> Unit = {}

        fun finish(result: JSONObject) {
            if (finished.compareAndSet(false, true)) {
                try {
                    cleanup()
                } catch (_: Throwable) {
                }
                thread.quitSafely()
                main.post { callback(result) }
            }
        }

        val timeout = Runnable {
            finish(JSONObject().put("ok", false).put("error", "Camera timed out, try again"))
        }
        handler.postDelayed(timeout, 12_000L)

        val cm = appCtx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (cm == null) {
            finish(JSONObject().put("ok", false).put("error", "Camera service unavailable"))
            return
        }

        val wanted = if (front) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        val cameraId = try {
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
        if (cameraId == null) {
            finish(JSONObject().put("ok", false).put("error", "No camera found on this device"))
            return
        }

        val chars = try {
            cm.getCameraCharacteristics(cameraId)
        } catch (_: Throwable) {
            null
        }
        val sizes = try {
            chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.JPEG)
                ?.toList()
                .orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
        val target = pickSize(sizes)

        var reader: ImageReader? = null
        var device: CameraDevice? = null
        var sessionRef: CameraCaptureSession? = null
        cleanup = {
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

        val imageReader = try {
            ImageReader.newInstance(target.width, target.height, ImageFormat.JPEG, 1)
        } catch (t: Throwable) {
            finish(JSONObject().put("ok", false).put("error", "Camera init failed: ${t.message}"))
            return
        }
        reader = imageReader

        imageReader.setOnImageAvailableListener({ r ->
            val image = try {
                r.acquireNextImage()
            } catch (_: Throwable) {
                null
            }
            if (image != null) {
                try {
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    if (finished.get()) return@setOnImageAvailableListener
                    val saved = saveJpeg(appCtx, bytes)
                    if (saved != null) {
                        finish(
                            JSONObject()
                                .put("ok", true)
                                .put("result", "Photo captured and saved to gallery: ${saved.second}")
                                .put("path", saved.first)
                        )
                    } else {
                        finish(JSONObject().put("ok", false).put("error", "Could not save photo"))
                    }
                } catch (t: Throwable) {
                    finish(
                        JSONObject()
                            .put("ok", false)
                            .put("error", "Photo save failed: ${t.message ?: "unknown"}")
                    )
                } finally {
                    try {
                        image.close()
                    } catch (_: Throwable) {
                    }
                }
            }
        }, handler)

        val readerRef = imageReader
        val stateCallback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                device = camera
                try {
                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                    req.addTarget(readerRef.surface)
                    try {
                        val afModes = chars?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                        if (afModes != null && afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
                            req.set(
                                CaptureRequest.CONTROL_AF_MODE,
                                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                            )
                        }
                    } catch (_: Throwable) {
                    }
                    val request = req.build()
                    val sessionCallback = object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) {
                            sessionRef = session
                            try {
                                session.capture(request, null, handler)
                            } catch (t: Throwable) {
                                finish(
                                    JSONObject()
                                        .put("ok", false)
                                        .put("error", "Capture failed: ${t.message ?: "unknown"}")
                                )
                            }
                        }

                        override fun onConfigureFailed(session: CameraCaptureSession) {
                            finish(JSONObject().put("ok", false).put("error", "Camera session failed"))
                        }
                    }
                    @Suppress("DEPRECATION")
                    camera.createCaptureSession(listOf(readerRef.surface), sessionCallback, handler)
                } catch (t: Throwable) {
                    finish(
                        JSONObject()
                            .put("ok", false)
                            .put("error", "Camera error: ${t.message ?: "unknown"}")
                    )
                }
            }

            override fun onDisconnected(camera: CameraDevice) {
                finish(JSONObject().put("ok", false).put("error", "Camera disconnected"))
            }

            override fun onError(camera: CameraDevice, error: Int) {
                finish(JSONObject().put("ok", false).put("error", "Camera error code $error"))
            }
        }

        try {
            cm.openCamera(cameraId, stateCallback, handler)
        } catch (t: Throwable) {
            finish(
                JSONObject()
                    .put("ok", false)
                    .put("error", "Camera open failed: ${t.message ?: "unknown"}")
            )
        }
    }

    private fun pickSize(sizes: List<Size>): Size {
        if (sizes.isEmpty()) return Size(1280, 720)
        val good = sizes.filter { s ->
            val long = maxOf(s.width, s.height)
            long in 640..2560
        }
        if (good.isNotEmpty()) {
            return good.maxBy { it.width.toLong() * it.height.toLong() }
        }
        return sizes.minBy { maxOf(it.width, it.height) }
    }

    private fun saveJpeg(ctx: Context, bytes: ByteArray): Pair<String, String>? {
        val name = "nova_${System.currentTimeMillis()}.jpg"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = ctx.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/Nova"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                try {
                    val stream = resolver.openOutputStream(uri) ?: throw IllegalStateException("No output stream")
                    stream.use { it.write(bytes) }
                } catch (t: Throwable) {
                    try {
                        resolver.delete(uri, null, null)
                    } catch (_: Throwable) {
                    }
                    return null
                }
                val done = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
                uri.toString() to "Pictures/Nova/$name"
            } else {
                val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Nova")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, name)
                FileOutputStream(file).use { it.write(bytes) }
                MediaScannerConnection.scanFile(ctx, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
                file.absolutePath to file.absolutePath
            }
        } catch (_: Throwable) {
            null
        }
    }
}
