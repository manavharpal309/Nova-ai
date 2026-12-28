package com.nova.live

import android.Manifest
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class ScanPage(private val activity: MainActivity) {

    companion object {
        const val REQ_CAMERA = 21
    }

    private enum class Mode(val label: String, val prompt: String) {
        OBJECTS(
            "Objects",
            "Look at this camera image and identify the main objects you see. Reply in Hinglish (Hindi in Latin script) with a short list of what you see and one useful detail about each."
        ),
        TEXT(
            "Text",
            "Read all the text visible in this camera image and transcribe it exactly, keeping line breaks. If there is no readable text, say so in Hinglish."
        ),
        SCENE(
            "Scene",
            "Describe this real-world scene from a camera in Hinglish: where it seems to be, what is happening, the environment, and anything important or useful the user should notice. Keep it short and friendly."
        )
    }

    private val main = Handler(Looper.getMainLooper())

    private var textureView: TextureView? = null
    private var previewBox: FrameLayout? = null
    private var placeholder: TextView? = null
    private var previewCard: FrameLayout? = null
    private var resultText: TextView? = null
    private var statusText: TextView? = null
    private var liveChip: TextView? = null
    private var modeChips = mutableListOf<Pair<Mode, TextView>>()
    private var scanLine: ScanLineView? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var previewSurface: Surface? = null
    private var currentCameraId: String? = null
    private var frontCamera = false
    private var mode = Mode.OBJECTS
    private var live = false
    private var analyzing = false
    private var attached = false
    private var permissionAsked = false
    private val liveTick = object : Runnable {
        override fun run() {
            if (!live || !attached) return
            if (!analyzing && cameraDevice != null) captureAndAnalyze(auto = true)
            main.postDelayed(this, 4500L)
        }
    }

    fun view(): View {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(NovaUi.dp(activity, 16), NovaUi.dp(activity, 6), NovaUi.dp(activity, 16), NovaUi.dp(activity, 8))
        }

        root.addView(TextView(activity).apply {
            text = "Vision Camera"
            setTextColor(NovaUi.text)
            textSize = 23f
            typeface = NovaUi.inter(activity, 700)
            includeFontPadding = false
        })
        root.addView(TextView(activity).apply {
            text = "Live Vision — objects, text aur environment pehchano"
            setTextColor(NovaUi.subtext)
            textSize = 13f
            typeface = NovaUi.inter(activity, 400)
            setPadding(0, NovaUi.dp(activity, 4), 0, NovaUi.dp(activity, 4))
        })
        root.addView(View(activity).apply {
            background = if (Glass.active()) NovaUi.primaryGradient(activity, 2f)
            else NovaUi.rounded(activity, NovaUi.accent, 2f)
            layoutParams = LinearLayout.LayoutParams(NovaUi.dp(activity, 58), NovaUi.dp(activity, 3)).apply {
                topMargin = NovaUi.dp(activity, 1)
                bottomMargin = NovaUi.dp(activity, 8)
            }
        })

        // camera preview
        previewCard = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.15f
            )
            background = if (Glass.active()) Glass.soft(activity, 26f)
            else NovaUi.rounded(activity, Color.parseColor("#101828"), 26f, Clay.withAlpha(NovaUi.accent, 60), 1.5f)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, NovaUi.dp(activity, 26).toFloat())
                }
            }
        }
        val tv = TextureView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    startPreviewIfAllowed()
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                }

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    stopCamera()
                    return true
                }

                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                }
            }
        }
        textureView = tv
        previewCard?.addView(tv)

        placeholder = TextView(activity).apply {
            text = "Camera on karne ke liye tap karo"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = NovaUi.inter(activity, 600)
            gravity = Gravity.CENTER
            setPadding(NovaUi.dp(activity, 20), NovaUi.dp(activity, 20), NovaUi.dp(activity, 20), NovaUi.dp(activity, 20))
            background = android.graphics.drawable.GradientDrawable().apply {
                orientation = android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM
                colors = if (Glass.active()) {
                    intArrayOf(Color.argb(238, 30, 56, 166), Color.argb(244, 10, 18, 62))
                } else {
                    intArrayOf(Color.parseColor("#1B2A4A"), Color.parseColor("#0D1526"))
                }
            }
            setOnClickListener { ensureCamera() }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        previewCard?.addView(placeholder)

        scanLine = ScanLineView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                NovaUi.dp(activity, 70)
            )
        }
        previewCard?.addView(scanLine)

        // corner brackets overlay
        previewCard?.addView(ScanCornerView(activity), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // top-left Live Vision chip
        val liveBadge = TextView(activity).apply {
            text = "●  LIVE VISION"
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = 0.06f
            setPadding(NovaUi.dp(activity, 10), NovaUi.dp(activity, 5), NovaUi.dp(activity, 10), NovaUi.dp(activity, 5))
            background = if (Glass.active()) Glass.soft(activity, 14f)
            else NovaUi.rounded(activity, Color.argb(150, 15, 23, 42), 14f, Color.argb(90, 255, 255, 255), 1f)
        }
        previewCard?.addView(liveBadge, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ).apply {
            topMargin = NovaUi.dp(activity, 12)
            leftMargin = NovaUi.dp(activity, 12)
        })

        // flip camera button
        val flipBtn = NovaUi.iconButton(activity, "flip", 38, Color.WHITE, Color.argb(150, 15, 23, 42)) {
            if (checkPermission()) {
                frontCamera = !frontCamera
                stopCamera()
                startPreviewIfAllowed()
            }
        }
        previewCard?.addView(flipBtn, FrameLayout.LayoutParams(
            NovaUi.dp(activity, 38),
            NovaUi.dp(activity, 38),
            Gravity.TOP or Gravity.END
        ).apply {
            topMargin = NovaUi.dp(activity, 10)
            rightMargin = NovaUi.dp(activity, 10)
        })

        root.addView(previewCard)

        // mode chips row
        val chipsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = NovaUi.dp(activity, 10)
            }
        }
        modeChips.clear()
        for (m in Mode.values()) {
            val chip = NovaUi.chip(activity, m.label, m == mode) { selectMode(m) }
            modeChips.add(m to chip)
            chipsRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = NovaUi.dp(activity, 8) })
        }
        liveChip = NovaUi.chip(activity, "Live", live) { toggleLive() }.apply {
            text = "◉ Live"
        }
        liveChip?.let {
            chipsRow.addView(it, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        root.addView(chipsRow)

        // scan button
        val scanBtn = NovaUi.primaryButton(activity, "Scan karo", { scanNow() }, 46).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                NovaUi.dp(activity, 46)
            ).apply { topMargin = NovaUi.dp(activity, 10) }
        }
        root.addView(scanBtn)

        // result card
        val resultCard = NovaUi.clayCard(activity, 24f).apply {
            setPadding(NovaUi.dp(activity, 14), NovaUi.dp(activity, 10), NovaUi.dp(activity, 14), NovaUi.dp(activity, 12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                0.85f
            ).apply { topMargin = NovaUi.dp(activity, 10) }
        }
        val resultHead = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        resultHead.addView(NovaIconView(activity).apply {
            name = "sparkles"
            tint = NovaUi.accent
        }, LinearLayout.LayoutParams(NovaUi.dp(activity, 16), NovaUi.dp(activity, 16)))
        statusText = TextView(activity).apply {
            text = "Nova ka jawab"
            setTextColor(NovaUi.accent)
            textSize = 11f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = 0.05f
            setPadding(NovaUi.dp(activity, 6), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        resultHead.addView(statusText)
        val copyBtn = NovaUi.iconButton(activity, "download", 30, NovaUi.subtext, NovaUi.card) { copyResult() }
        resultHead.addView(copyBtn)
        resultCard.addView(resultHead)
        val resultScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { topMargin = NovaUi.dp(activity, 4) }
            isVerticalScrollBarEnabled = false
        }
        resultText = TextView(activity).apply {
            text = "Camera kholo, mode chuno (Objects / Text / Scene) aur \"Scan karo\" dabao. Live on karke real-time vision bhi chala sakte ho."
            setTextColor(NovaUi.subtext)
            textSize = 13.5f
            typeface = NovaUi.inter(activity, 400)
            setLineSpacing(NovaUi.dp(activity, 2).toFloat(), 1f)
        }
        resultScroll.addView(resultText)
        resultCard.addView(resultScroll)
        root.addView(resultCard)

        attached = true
        if (checkPermission()) {
            main.post { startPreviewIfAllowed() }
        } else if (!permissionAsked) {
            placeholder?.text = "Camera permission chahiye\nTap karo"
        }
        return root
    }

    fun onShown() {
        attached = true
        if (checkPermission()) {
            main.post { startPreviewIfAllowed() }
        }
        restartLiveLoop()
    }

    fun onHidden() {
        attached = false
        live = false
        main.removeCallbacks(liveTick)
        updateLiveChip()
        stopCamera()
    }

    fun onResume() {
        if (attached && checkPermission()) {
            main.post { startPreviewIfAllowed() }
            restartLiveLoop()
        }
    }

    fun onPause() {
        main.removeCallbacks(liveTick)
        stopCamera()
    }

    fun onDestroy() {
        attached = false
        main.removeCallbacks(liveTick)
        stopCamera()
        try {
            cameraThread?.quitSafely()
        } catch (_: Throwable) {
        }
        cameraThread = null
        cameraHandler = null
    }

    fun onPermissionResult(granted: Boolean) {
        permissionAsked = true
        if (granted) {
            placeholder?.text = ""
            placeholder?.visibility = View.GONE
            startPreviewIfAllowed()
        } else {
            placeholder?.visibility = View.VISIBLE
            placeholder?.text = "Camera permission nahi mili\nSettings me on karo, phir tap karo"
            toast("Camera permission chahiye Vision ke liye")
        }
    }

    private fun selectMode(m: Mode) {
        mode = m
        for ((mm, chip) in modeChips) styleChip(chip, mm == mode)
        if (resultText?.text?.startsWith("Camera kholo") == true) {
            resultText?.text = "Mode: " + m.label + ". Ab \"Scan karo\" dabao."
        }
    }

    private fun styleChip(chip: TextView, selected: Boolean) {
        chip.setTextColor(if (selected) Color.WHITE else NovaUi.text)
        chip.background = NovaUi.ripple(
            activity,
            if (selected) NovaUi.primaryGradient(activity, 20f)
            else NovaUi.rounded(activity, NovaUi.card, 20f, NovaUi.stroke, 1f)
        )
    }

    private fun toggleLive() {
        live = !live
        updateLiveChip()
        if (live) {
            if (!checkPermission()) {
                live = false
                updateLiveChip()
                ensureCamera()
                return
            }
            startPreviewIfAllowed()
            restartLiveLoop()
            setStatus("LIVE VISION ON")
            if (resultText?.text?.startsWith("Camera kholo") == true) {
                resultText?.text = "Live Vision on hai — camera apne aap har kuch seconds me dekh kar batayegi."
            }
        } else {
            main.removeCallbacks(liveTick)
            setStatus("Nova ka jawab")
        }
    }

    private fun updateLiveChip() {
        val chip = liveChip ?: return
        chip.text = if (live) "◉ Live ON" else "◉ Live"
        styleChip(chip, live)
    }

    private fun restartLiveLoop() {
        main.removeCallbacks(liveTick)
        if (live && attached) main.postDelayed(liveTick, 1500L)
    }

    private fun setStatus(text: String) {
        statusText?.text = text
    }

    private fun checkPermission(): Boolean =
        activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun ensureCamera() {
        permissionAsked = true
        if (checkPermission()) {
            placeholder?.visibility = View.GONE
            startPreviewIfAllowed()
        } else {
            activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    private fun scanNow() {
        if (!checkPermission()) {
            ensureCamera()
            return
        }
        if (cameraDevice == null) {
            startPreviewIfAllowed()
            setStatus("Camera khul rahi hai…")
            return
        }
        captureAndAnalyze(auto = false)
    }

    private fun captureAndAnalyze(auto: Boolean) {
        if (analyzing) return
        val apiKey = Prefs.apiKey(activity)
        if (apiKey.isBlank()) {
            live = false
            updateLiveChip()
            resultText?.text = "Pehle Settings me Gemini API key set karo, phir Vision kaam karegi."
            setStatus("API key chahiye")
            return
        }
        val tv = textureView
        if (tv == null || !tv.isAvailable) {
            if (!auto) toast("Camera abhi ready nahi hai")
            return
        }
        val raw = try {
            tv.bitmap
        } catch (_: Throwable) {
            null
        }
        if (raw == null) {
            if (!auto) toast("Frame nahi mila, phir try karo")
            return
        }
        analyzing = true
        if (!auto) {
            setStatus("Dekh rahi hu…")
            resultText?.text = "Image analyse ho rahi hai…"
        }
        val currentMode = mode
        Thread {
            var scaled: Bitmap? = null
            try {
                val maxSide = 900
                val w = raw.width
                val h = raw.height
                val ratio = if (w > h) maxSide.toFloat() / w else maxSide.toFloat() / h
                scaled = if (ratio < 1f) {
                    Bitmap.createScaledBitmap(raw, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
                } else raw
                val answer = ScreenVision.callGemini(apiKey, currentMode.prompt, scaled)
                val clean = answer.trim().ifBlank { "Kuch samajh nahi aaya, phir try karo." }
                main.post {
                    analyzing = false
                    if (auto) {
                        setStatus("Live · " + currentMode.label)
                    } else {
                        setStatus("Nova ka jawab")
                    }
                    resultText?.text = clean
                }
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                main.post {
                    analyzing = false
                    if (!auto) {
                        setStatus("Problem")
                        resultText?.text = "Vision fail ho gaya: $msg"
                    }
                }
            } finally {
                if (scaled != null && scaled !== raw) {
                    try {
                        scaled.recycle()
                    } catch (_: Throwable) {
                    }
                }
                try {
                    raw.recycle()
                } catch (_: Throwable) {
                }
            }
        }.start()
    }

    private fun copyResult() {
        try {
            val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            manager.setPrimaryClip(ClipData.newPlainText("Nova Vision", resultText?.text?.toString().orEmpty()))
            toast("Result copy ho gaya")
        } catch (_: Throwable) {
        }
    }

    // ---------------- camera2 ----------------

    private fun ensureThread() {
        if (cameraThread?.isAlive == true) return
        val thread = HandlerThread("nova-vision-camera")
        thread.start()
        cameraThread = thread
        cameraHandler = Handler(thread.looper)
    }

    private fun startPreviewIfAllowed() {
        if (!attached && !(textureView?.isAvailable == true)) return
        if (!checkPermission()) return
        val tv = textureView ?: return
        if (!tv.isAvailable) return
        if (cameraDevice != null) return
        ensureThread()
        val handler = cameraHandler ?: main
        val cm = activity.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (cm == null) {
            showPreviewError("Camera service unavailable")
            return
        }
        val cameraId = try {
            pickCameraId(cm, frontCamera)
        } catch (_: Throwable) {
            null
        }
        if (cameraId == null) {
            for (i in 0 until 2) {
                frontCamera = !frontCamera
                try {
                    if (pickCameraId(cm, frontCamera) != null) break
                } catch (_: Throwable) {
                }
            }
        }
        val id = currentCameraId ?: (try {
            pickCameraId(cm, frontCamera)
        } catch (_: Throwable) {
            null
        }) ?: run {
            showPreviewError("Is phone me camera nahi mila")
            return
        }
        currentCameraId = id
        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    main.post {
                        if (textureView?.isAvailable != true) {
                            try {
                                camera.close()
                            } catch (_: Throwable) {
                            }
                            return@post
                        }
                        cameraDevice = camera
                        placeholder?.visibility = View.GONE
                        startSession(camera, id, handler)
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    try {
                        camera.close()
                    } catch (_: Throwable) {
                    }
                    main.post {
                        if (cameraDevice === camera) cameraDevice = null
                    }
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    try {
                        camera.close()
                    } catch (_: Throwable) {
                    }
                    main.post {
                        if (cameraDevice === camera) cameraDevice = null
                        showPreviewError("Camera error ($error)")
                    }
                }
            }, handler)
        } catch (t: Throwable) {
            showPreviewError("Camera open nahi hui: " + (t.message ?: "unknown"))
        }
    }

    private fun startSession(camera: CameraDevice, id: String, handler: Handler) {
        try {
            val tv = textureView ?: return
            val surfaceTexture = tv.surfaceTexture ?: return
            val cm = activity.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            val chars = try {
                cm?.getCameraCharacteristics(id)
            } catch (_: Throwable) {
                null
            }
            val size = pickPreviewSize(chars)
            surfaceTexture.setDefaultBufferSize(size.width, size.height)
            val surface = Surface(surfaceTexture)
            previewSurface = surface
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                try {
                    val af = chars?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                    if (af != null && af.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    }
                } catch (_: Throwable) {
                }
            }.build()
            @Suppress("DEPRECATION")
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraDevice !== camera) {
                        try {
                            session.close()
                        } catch (_: Throwable) {
                        }
                        return
                    }
                    captureSession = session
                    try {
                        session.setRepeatingRequest(request, null, handler)
                    } catch (t: Throwable) {
                        main.post {
                            if (!analyzing) {
                                scanLine?.visibility = View.GONE
                            }
                        }
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    main.post { showPreviewError("Camera preview fail hua") }
                }
            }, handler)
        } catch (t: Throwable) {
            showPreviewError("Preview start nahi hua: " + (t.message ?: "unknown"))
        }
    }

    private fun stopCamera() {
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
            cameraDevice?.close()
        } catch (_: Throwable) {
        }
        cameraDevice = null
        try {
            previewSurface?.release()
        } catch (_: Throwable) {
        }
        previewSurface = null
    }

    private fun pickCameraId(cm: CameraManager, front: Boolean): String? {
        val want = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val ids = cm.cameraIdList
        var fallback: String? = ids.firstOrNull()
        for (id in ids) {
            val facing = try {
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            } catch (_: Throwable) {
                null
            }
            if (facing == want) return id
        }
        return fallback
    }

    private fun pickPreviewSize(chars: CameraCharacteristics?): Size {
        val fallback = Size(960, 720)
        return try {
            val map = chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return fallback
            val sizes = map.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
            if (sizes.isEmpty()) return fallback
            val target = 960
            val portrait = activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
            val candidates = sizes.filter { maxOf(it.width, it.height) <= 1280 && minOf(it.width, it.height) >= 480 }
            val pool = if (candidates.isNotEmpty()) candidates else sizes
            pool.minByOrNull { kotlin.math.abs(maxOf(it.width, it.height) - target) }
                ?: fallback
        } catch (_: Throwable) {
            fallback
        }
    }

    private fun showPreviewError(message: String) {
        placeholder?.visibility = View.VISIBLE
        placeholder?.text = message + "\nTap karke phir try karo"
        placeholder?.setOnClickListener { ensureCamera() }
    }

    private fun toast(message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }

    // ---------------- decorative views ----------------

    private class ScanLineView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var pos = 0f
        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2200
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                pos = it.animatedValue as Float
                invalidate()
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            animator.start()
        }

        override fun onDetachedFromWindow() {
            animator.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val y = h * pos
            val glass = Glass.active()
            val c1 = if (glass) Glass.rgb(pos + 0.08f, 40) else Clay.withAlpha(NovaUi.accent, 40)
            val c2 = if (glass) Glass.rgb(pos + 0.16f, 165) else Clay.withAlpha(NovaUi.accent, 150)
            paint.shader = LinearGradient(
                0f, y - h * 0.35f, 0f, y + 6f,
                intArrayOf(Color.TRANSPARENT, c1, c2),
                floatArrayOf(0f, 0.75f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, y - h * 0.35f, w, y, paint)
            paint.shader = null
            paint.color = if (glass) Glass.rgb(pos + 0.2f, 238) else Clay.withAlpha(Color.WHITE, 210)
            canvas.drawRoundRect(0f, y - 1.2f, w, y + 1.2f, 2f, 2f, paint)
        }
    }

    private class ScanCornerView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = NovaUi.dp(context, 2.5f).toFloat()
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(235, 255, 255, 255)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            paint.color = if (Glass.active()) Glass.rgb(0.12f, 238) else Color.argb(235, 255, 255, 255)
            val m = NovaUi.dp(context, 26).toFloat()
            val len = NovaUi.dp(context, 26).toFloat()
            // top-left
            canvas.drawLine(m, m + len, m, m, paint)
            canvas.drawLine(m, m, m + len, m, paint)
            // top-right
            canvas.drawLine(w - m, m + len, w - m, m, paint)
            canvas.drawLine(w - m, m, w - m - len, m, paint)
            // bottom-left
            canvas.drawLine(m, h - m - len, m, h - m, paint)
            canvas.drawLine(m, h - m, m + len, h - m, paint)
            // bottom-right
            canvas.drawLine(w - m, h - m - len, w - m, h - m, paint)
            canvas.drawLine(w - m, h - m, w - m - len, h - m, paint)
        }
    }
}
