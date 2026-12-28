package com.nova.live

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.ExifInterface
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

class DocScannerActivity : Activity() {

    companion object {
        private const val REQ_CAMERA = 31
        private const val MAX_PAGE_DIM = 1800
        private const val CAPTURE_TIMEOUT_MS = 9000L
    }

    private lateinit var textureView: TextureView
    private var topCount: TextView? = null
    private var statusText: TextView? = null
    private var captureButton: TextView? = null
    private var doneButton: TextView? = null
    private var retakeButton: TextView? = null
    private var torchButton: TextView? = null
    private var ocrButton: TextView? = null

    private val main = Handler(Looper.getMainLooper())
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var cameraId: String? = null
    private var previewSize: Size? = null
    private var jpegSize: Size? = null
    private var cameraGeneration = 0
    private var cameraOpening = false

    private val pageFiles = mutableListOf<File>()
    private val ocrTexts = mutableListOf<String>()
    private var capturing = false
    private var saving = false
    private var torchOn = false
    private var ocrEnabled = true
    private var permissionAsked = false

    private val worker = Executors.newSingleThreadExecutor()
    private val tempDir: File by lazy { File(cacheDir, "scans").apply { mkdirs() } }

    private val captureTimeout = Runnable {
        if (capturing) {
            capturing = false
            updateUi()
            setStatus("Capture timeout ho gaya. Dobara try karo.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = if (Glass.active()) Glass.BG else Color.BLACK
        window.navigationBarColor = if (Glass.active()) Glass.BG else Color.BLACK
        ocrEnabled = Prefs.apiKey(this).isNotBlank()
        setContentView(buildUi())
        if (hasCameraPermission()) {
            // camera opens when TextureView surface is ready
        } else if (!permissionAsked) {
            permissionAsked = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasCameraPermission() && textureView.isAvailable) openCamera()
    }

    override fun onPause() {
        closeCamera()
        super.onPause()
    }

    override fun onDestroy() {
        closeCamera()
        try {
            cameraThread?.quitSafely()
        } catch (_: Throwable) {
        }
        try {
            worker.shutdownNow()
        } catch (_: Throwable) {
        }
        try {
            tempDir.listFiles()?.forEach { it.delete() }
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (hasCameraPermission()) {
                if (textureView.isAvailable) openCamera()
            } else {
                toast("Camera permission ke bina scan nahi ho sakta")
                finish()
            }
        }
    }

    private fun hasCameraPermission(): Boolean = try {
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundedBg(color: Int, radiusDp: Int = 16): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    private fun chipBg(active: Boolean, activeColors: IntArray, inactiveColor: Int): android.graphics.drawable.Drawable =
        if (Glass.active()) {
            if (active) NovaUi.gradient(this, activeColors, 16f)
            else Glass.soft(this, 16f)
        } else {
            roundedBg(if (active) activeColors[0] else inactiveColor, 16)
        }

    private fun makeButton(label: String, bg: Int, textColor: Int = Color.WHITE): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(textColor)
            textSize = 14f
            typeface = NovaUi.inter(this@DocScannerActivity, 600)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            background = if (Glass.active()) Glass.soft(this@DocScannerActivity, 16f) else roundedBg(bg, 16)
            isClickable = true
            isFocusable = true
        }

    private fun buildUi(): View {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        textureView = TextureView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    if (hasCameraPermission()) openCamera()
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                }

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    closeCamera()
                    return true
                }

                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                }
            }
        }
        root.addView(textureView)

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(if (Glass.active()) Color.argb(190, 13, 24, 80) else Color.argb(160, 0, 0, 0))
            setPadding(dp(16), dp(12), dp(12), dp(12))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        topBar.addView(TextView(this).apply {
            text = "Document Scanner"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = NovaUi.inter(this@DocScannerActivity, 700)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topCount = TextView(this).apply {
            text = "0 pages"
            setTextColor(if (Glass.active()) Glass.PALE else Color.parseColor("#C7D2FE"))
            textSize = 13f
            typeface = NovaUi.inter(this@DocScannerActivity, 600)
            setPadding(dp(8), dp(4), dp(10), dp(4))
            background = if (Glass.active()) Glass.soft(this@DocScannerActivity, 12f)
            else roundedBg(Color.argb(80, 124, 92, 255), 12)
        }
        topBar.addView(topCount)
        topBar.addView(TextView(this).apply {
            text = "Close"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = NovaUi.inter(this@DocScannerActivity, 600)
            setPadding(dp(14), dp(8), dp(8), dp(8))
            setOnClickListener { finish() }
        })
        root.addView(topBar)

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(if (Glass.active()) Color.argb(210, 10, 18, 62) else Color.argb(200, 0, 0, 0))
            setPadding(dp(16), dp(12), dp(16), dp(20))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        statusText = TextView(this).apply {
            text = "Camera se pages capture karo. Done dabane par PDF banega."
            setTextColor(if (Glass.active()) Color.parseColor("#C7D8FF") else Color.parseColor("#E5E7EB"))
            textSize = 12.5f
            typeface = NovaUi.inter(this@DocScannerActivity, 400)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        }
        bottom.addView(statusText)

        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        retakeButton = makeButton("Retake", Color.argb(255, 55, 65, 81)).apply {
            setOnClickListener { retakeLast() }
        }
        torchButton = makeButton("Torch Off", Color.argb(255, 55, 65, 81)).apply {
            setOnClickListener { toggleTorch() }
        }
        ocrButton = makeButton(if (ocrEnabled) "OCR On" else "OCR Off", if (ocrEnabled) Color.parseColor("#0E7490") else Color.argb(255, 55, 65, 81)).apply {
            setOnClickListener { toggleOcr() }
        }
        val chipParams = { left: Int, right: Int ->
            LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                setMargins(dp(left), 0, dp(right), 0)
            }
        }
        chipRow.addView(retakeButton, chipParams(0, 5))
        chipRow.addView(torchButton, chipParams(5, 5))
        chipRow.addView(ocrButton, chipParams(5, 0))
        bottom.addView(chipRow)

        captureButton = makeButton("CAPTURE PAGE", Color.parseColor("#7C5CFF")).apply {
            textSize = 15.5f
            typeface = NovaUi.inter(this@DocScannerActivity, 700)
            if (Glass.active()) background = NovaUi.primaryGradient(this@DocScannerActivity, 16f)
            setOnClickListener { capturePage() }
        }
        bottom.addView(captureButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(50)
        ).apply { topMargin = dp(12) })

        doneButton = makeButton("DONE — SAVE PDF", Color.parseColor("#059669")).apply {
            textSize = 15f
            typeface = NovaUi.inter(this@DocScannerActivity, 700)
            if (Glass.active()) background = NovaUi.gradient(
                this@DocScannerActivity,
                intArrayOf(Color.parseColor("#34D399"), Color.parseColor("#059669")),
                16f
            )
            setOnClickListener { savePdf() }
        }
        bottom.addView(doneButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(48)
        ).apply { topMargin = dp(10) })

        root.addView(bottom)
        updateUi()
        return root
    }

    private fun updateUi() {
        main.post {
            try {
                topCount?.text = "${pageFiles.size} page" + if (pageFiles.size == 1) "" else "s"
                retakeButton?.alpha = if (pageFiles.isNotEmpty() && !capturing && !saving) 1f else 0.45f
                captureButton?.alpha = if (!capturing && !saving) 1f else 0.5f
                doneButton?.alpha = if (!saving && pageFiles.isNotEmpty()) 1f else 0.5f
                captureButton?.text = if (capturing) "CAPTURING..." else "CAPTURE PAGE"
                torchButton?.text = if (torchOn) "Torch On" else "Torch Off"
                torchButton?.background = chipBg(
                    torchOn,
                    intArrayOf(Color.parseColor("#F59E0B"), Color.parseColor("#EA580C")),
                    Color.argb(255, 55, 65, 81)
                )
                ocrButton?.text = if (ocrEnabled) "OCR On" else "OCR Off"
                ocrButton?.background = chipBg(
                    ocrEnabled,
                    intArrayOf(Color.parseColor("#22C8F5"), Color.parseColor("#356DFF")),
                    Color.argb(255, 55, 65, 81)
                )
            } catch (_: Throwable) {
            }
        }
    }

    private fun setStatus(text: String) {
        main.post {
            try {
                statusText?.text = text
            } catch (_: Throwable) {
            }
        }
    }

    private fun toast(message: String) {
        try {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        } catch (_: Throwable) {
        }
    }

    private fun ensureCameraThread() {
        if (cameraThread?.isAlive == true && cameraHandler != null) return
        val t = HandlerThread("nova-doc-scanner-cam").apply { start() }
        cameraThread = t
        cameraHandler = Handler(t.looper)
    }

    private fun openCamera() {
        if (cameraOpening || cameraDevice != null) return
        if (!hasCameraPermission()) return
        if (!textureView.isAvailable) return
        ensureCameraThread()
        val handler = cameraHandler ?: return
        val cm = getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: run {
            setStatus("Camera service unavailable")
            return
        }
        val chars: CameraCharacteristics
        val id: String
        try {
            var chosen: String? = null
            var chosenChars: CameraCharacteristics? = null
            for (candidate in cm.cameraIdList) {
                val c = cm.getCameraCharacteristics(candidate)
                if (c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                    chosen = candidate
                    chosenChars = c
                    break
                }
                if (chosen == null) {
                    chosen = candidate
                    chosenChars = c
                }
            }
            if (chosen == null || chosenChars == null) {
                setStatus("Is phone me camera nahi mila")
                return
            }
            id = chosen
            chars = chosenChars
        } catch (t: Throwable) {
            setStatus("Camera info nahi mili: ${t.message ?: "error"}")
            return
        }
        val map: StreamConfigurationMap? = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        previewSize = pickPreviewSize(map, textureView.width, textureView.height)
        jpegSize = pickJpegSize(map)
        val preview = previewSize
        val jpeg = jpegSize
        if (preview == null || jpeg == null) {
            setStatus("Camera output sizes nahi mile")
            return
        }
        if (!hasCameraPermission()) return
        cameraOpening = true
        cameraGeneration++
        val gen = cameraGeneration
        cameraId = id
        setStatus("Camera on ho raha hai...")
        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (gen != cameraGeneration) {
                        try {
                            camera.close()
                        } catch (_: Throwable) {
                        }
                        return
                    }
                    cameraOpening = false
                    cameraDevice = camera
                    startSession(camera, gen)
                    main.post { updateUi() }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    try {
                        camera.close()
                    } catch (_: Throwable) {
                    }
                    if (gen == cameraGeneration) {
                        cameraOpening = false
                        if (cameraDevice === camera) cameraDevice = null
                        setStatus("Camera disconnect ho gaya. Dobara kholo.")
                    }
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    try {
                        camera.close()
                    } catch (_: Throwable) {
                    }
                    if (gen == cameraGeneration) {
                        cameraOpening = false
                        if (cameraDevice === camera) cameraDevice = null
                        setStatus("Camera error ($error)")
                    }
                }
            }, handler)
        } catch (t: Throwable) {
            cameraOpening = false
            setStatus("Camera open nahi hui: ${t.message ?: "permission?"}")
        }
    }

    private fun pickPreviewSize(map: StreamConfigurationMap?, viewW: Int, viewH: Int): Size? {
        val sizes = try {
            map?.getOutputSizes(SurfaceTexture::class.java) ?: return null
        } catch (_: Throwable) {
            return null
        }
        if (sizes.isEmpty()) return null
        val targetRatio = if (viewW > 0 && viewH > 0) viewW.toFloat() / viewH.toFloat() else 3f / 4f
        val candidates = sizes.filter { it.width <= 1920 && it.height <= 1920 }
        val pool = if (candidates.isEmpty()) sizes.toList() else candidates
        return pool.minByOrNull { size ->
            val ratio = size.width.toFloat() / size.height.toFloat()
            kotlin.math.abs(ratio - targetRatio) * 100f -
                (size.width.toLong() * size.height.toLong() / 1_000_000.0).toFloat()
        }
    }

    private fun pickJpegSize(map: StreamConfigurationMap?): Size? {
        val sizes = try {
            map?.getOutputSizes(ImageFormat.JPEG) ?: return null
        } catch (_: Throwable) {
            return null
        }
        if (sizes.isEmpty()) return null
        val candidates = sizes.filter { it.width <= 3000 && it.height <= 3000 && it.width >= 640 && it.height >= 480 }
        val pool = if (candidates.isEmpty()) sizes.toList() else candidates
        return pool.maxByOrNull { it.width.toLong() * it.height.toLong() }
    }

    private fun startSession(camera: CameraDevice, gen: Int) {
        val tv = textureView
        val preview = previewSize ?: return
        val jpeg = jpegSize ?: return
        val handler = cameraHandler ?: return
        try {
            val st = tv.surfaceTexture ?: return
            st.setDefaultBufferSize(preview.width, preview.height)
            val surface = Surface(st)
            previewSurface = surface
            val reader = ImageReader.newInstance(jpeg.width, jpeg.height, ImageFormat.JPEG, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ r ->
                val image = try {
                    r.acquireLatestImage()
                } catch (_: Throwable) {
                    null
                } ?: return@setOnImageAvailableListener
                try {
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    if (bytes.isNotEmpty() && gen == cameraGeneration) {
                        worker.execute { processJpeg(bytes, gen) }
                    }
                } catch (_: Throwable) {
                    main.post {
                        if (capturing) {
                            capturing = false
                            main.removeCallbacks(captureTimeout)
                            updateUi()
                            setStatus("Photo process nahi hui. Dobara try karo.")
                        }
                    }
                } finally {
                    try {
                        image.close()
                    } catch (_: Throwable) {
                    }
                }
            }, handler)
            val previewRequest = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                try {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                } catch (_: Throwable) {
                }
            }.build()
            @Suppress("DEPRECATION")
            camera.createCaptureSession(listOf(surface, reader.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (gen != cameraGeneration || cameraDevice !== camera) {
                        try {
                            session.close()
                        } catch (_: Throwable) {
                        }
                        return
                    }
                    captureSession = session
                    try {
                        session.setRepeatingRequest(previewRequest, null, handler)
                        setStatus("Camera ready hai. CAPTURE PAGE dabao.")
                    } catch (t: Throwable) {
                        setStatus("Preview start nahi hua: ${t.message ?: "error"}")
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (gen == cameraGeneration) setStatus("Camera session configure fail hua")
                }
            }, handler)
        } catch (t: Throwable) {
            setStatus("Camera preview start nahi hua: ${t.message ?: "error"}")
        }
    }

    private fun closeCamera() {
        cameraGeneration++
        cameraOpening = false
        try {
            captureSession?.stopRepeating()
        } catch (_: Throwable) {
        }
        try {
            captureSession?.close()
        } catch (_: Throwable) {
        }
        captureSession = null
        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Throwable) {
        }
        imageReader = null
        val cam = cameraDevice
        cameraDevice = null
        val id = cameraId
        if (torchOn && id != null) {
            try {
                (getSystemService(Context.CAMERA_SERVICE) as? CameraManager)?.setTorchMode(id, false)
            } catch (_: Throwable) {
            }
        }
        torchOn = false
        main.post { updateUi() }
        val handler = cameraHandler
        val release = Runnable {
            try {
                cam?.close()
            } catch (_: Throwable) {
            }
            try {
                previewSurface?.release()
            } catch (_: Throwable) {
            }
            previewSurface = null
        }
        if (cam != null) {
            if (handler != null && Looper.myLooper() != handler.looper) handler.post(release) else release.run()
        } else {
            try {
                previewSurface?.release()
            } catch (_: Throwable) {
            }
            previewSurface = null
        }
        capturing = false
        main.removeCallbacks(captureTimeout)
    }

    private fun capturePage() {
        if (capturing || saving) return
        val session = captureSession ?: run {
            toast("Camera abhi ready nahi hai")
            return
        }
        val camera = cameraDevice ?: return
        val reader = imageReader ?: return
        val handler = cameraHandler ?: return
        capturing = true
        updateUi()
        setStatus("Page capture ho raha hai...")
        main.removeCallbacks(captureTimeout)
        main.postDelayed(captureTimeout, CAPTURE_TIMEOUT_MS)
        try {
            handler.post {
                try {
                    try {
                        reader.acquireLatestImage()?.close()
                    } catch (_: Throwable) {
                    }
                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(reader.surface)
                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        try {
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        } catch (_: Throwable) {
                        }
                        try {
                            set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                        } catch (_: Throwable) {
                        }
                    }.build()
                    session.capture(request, object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureFailed(
                            s: CameraCaptureSession,
                            req: CaptureRequest,
                            failure: android.hardware.camera2.CaptureFailure
                        ) {
                            main.post {
                                if (capturing) {
                                    capturing = false
                                    main.removeCallbacks(captureTimeout)
                                    updateUi()
                                    setStatus("Capture fail hua. Dobara CAPTURE dabao.")
                                }
                            }
                        }
                    }, handler)
                } catch (t: Throwable) {
                    main.post {
                        if (capturing) {
                            capturing = false
                            main.removeCallbacks(captureTimeout)
                            updateUi()
                            setStatus("Capture start nahi hua: ${t.message ?: "error"}")
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            capturing = false
            updateUi()
            setStatus("Capture start nahi hua: ${t.message ?: "error"}")
        }
    }

    private fun processJpeg(bytes: ByteArray, gen: Int) {
        var result: Pair<File, String>? = null
        var error: String? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("JPEG decode nahi hua")
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_PAGE_DIM) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: throw IllegalStateException("JPEG decode nahi hua")
            val oriented = rotateByExif(bytes, decoded)
            if (oriented !== decoded) {
                try {
                    decoded.recycle()
                } catch (_: Throwable) {
                }
            }
            if (gen != cameraGeneration) {
                try {
                    oriented.recycle()
                } catch (_: Throwable) {
                }
                return
            }
            val file = File(tempDir, "page-${System.currentTimeMillis()}.jpg")
            try {
                FileOutputStream(file).use { out ->
                    oriented.compress(Bitmap.CompressFormat.JPEG, 88, out)
                }
            } finally {
                // keep bitmap for OCR below, recycle after
            }
            var ocr = ""
            if (ocrEnabled) {
                val key = Prefs.apiKey(applicationContext)
                if (key.isNotBlank()) {
                    ocr = try {
                        ScreenVision.callGemini(
                            key,
                            "Extract all readable text from this scanned document page (OCR). Preserve paragraphs and line breaks. Reply with only the extracted text.",
                            oriented
                        )
                    } catch (_: Throwable) {
                        ""
                    }
                }
            }
            try {
                oriented.recycle()
            } catch (_: Throwable) {
            }
            result = file to ocr.trim()
        } catch (t: Throwable) {
            error = t.message ?: t.javaClass.simpleName
        }
        main.post {
            main.removeCallbacks(captureTimeout)
            if (gen != cameraGeneration) {
                result?.first?.delete()
                capturing = false
                return@post
            }
            if (result != null) {
                pageFiles.add(result.first)
                ocrTexts.add(result.second)
                capturing = false
                val hasOcr = result.second.isNotBlank()
                setStatus("${pageFiles.size} page capture ho gaya" + if (hasOcr) " (OCR bhi ho gaya)" else ".")
                updateUi()
            } else {
                capturing = false
                updateUi()
                setStatus("Page save nahi hua: ${error ?: "unknown error"}")
            }
        }
    }

    private fun rotateByExif(bytes: ByteArray, bitmap: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Throwable) {
            bitmap
        }
    }

    private fun retakeLast() {
        if (capturing || saving) {
            toast("Capture/save chal raha hai, thoda ruko")
            return
        }
        val last = pageFiles.removeLastOrNull() ?: run {
            toast("Retake ke liye koi page nahi hai")
            return
        }
        try {
            last.delete()
        } catch (_: Throwable) {
        }
        if (ocrTexts.isNotEmpty()) ocrTexts.removeAt(ocrTexts.size - 1)
        setStatus("Last page hata diya. ${pageFiles.size} page bache.")
        updateUi()
    }

    private fun toggleTorch() {
        val id = cameraId
        if (id == null || cameraDevice == null) {
            toast("Camera ready nahi hai")
            return
        }
        val want = !torchOn
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
            cm.setTorchMode(id, want)
            torchOn = want
            updateUi()
        } catch (t: Throwable) {
            toast("Torch on/off nahi hua: ${t.message ?: "error"}")
        }
    }

    private fun toggleOcr() {
        ocrEnabled = !ocrEnabled
        if (ocrEnabled && Prefs.apiKey(this).isBlank()) {
            toast("OCR ke liye Gemini API key Settings > Assistant me set karo. Abhi pages bina OCR ke save honge.")
        }
        updateUi()
    }

    private fun savePdf() {
        if (saving) return
        if (capturing) {
            toast("Pehle current page capture hone do")
            return
        }
        if (pageFiles.isEmpty()) {
            toast("Pehle koi page capture karo")
            return
        }
        saving = true
        updateUi()
        setStatus("PDF ban raha hai...")
        val paths = pageFiles.map { it.absolutePath }
        val ocrBuilder = StringBuilder()
        for (i in paths.indices) {
            val t = ocrTexts.getOrNull(i)?.trim().orEmpty()
            if (t.isNotEmpty()) {
                if (ocrBuilder.isNotEmpty()) ocrBuilder.append("\n\n")
                ocrBuilder.append("Page ").append(i + 1).append("\n").append(t)
            }
        }
        val ocrText = if (ocrEnabled) ocrBuilder.toString() else ""
        val appCtx = applicationContext
        worker.execute {
            val res = DocScanTool.buildAndSavePdf(appCtx, paths, ocrText, "")
            main.post {
                saving = false
                if (res.optBoolean("ok")) {
                    val path = res.optString("pdf_path")
                    val pages = res.optInt("pages")
                    toast("Saved: $path ($pages page)")
                    finish()
                } else {
                    val err = res.optString("error").ifBlank { "PDF save fail hua" }
                    setStatus(err)
                    toast(err)
                    updateUi()
                }
            }
        }
    }
}
