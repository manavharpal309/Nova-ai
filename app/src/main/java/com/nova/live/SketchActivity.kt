package com.nova.live

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SketchActivity : Activity() {

    private enum class Tool(val label: String, val icon: String) {
        PEN("Pen", "sketch"),
        BRUSH("Brush", "palette"),
        ERASER("Eraser", "close")
    }

    private val colors = intArrayOf(
        Color.parseColor("#1F2937"),
        Color.parseColor("#2563EB"),
        Color.parseColor("#7C3AED"),
        Color.parseColor("#EC4899"),
        Color.parseColor("#F97316"),
        Color.parseColor("#10B981"),
        Color.parseColor("#0EA5E9"),
        Color.parseColor("#FFFFFF")
    )

    private var currentColor = colors[0]
    private var currentWidth = 8f
    private var tool = Tool.PEN
    private lateinit var canvasView: SketchView
    private var colorChips = mutableListOf<Pair<Int, FrameLayout>>()
    private var toolChips = mutableListOf<Pair<Tool, TextView>>()
    private var widthChips = mutableListOf<Pair<Float, TextView>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        val p = Theme.palette
        window.statusBarColor = p.bg
        window.navigationBarColor = NovaUi.card
        try {
            val flags = window.decorView.systemUiVisibility
            val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            window.decorView.systemUiVisibility = if (p.light) flags or light else flags and light.inv()
        } catch (_: Throwable) {
        }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContentView(buildUi())
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = NovaBackgroundDrawable(this@SketchActivity)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(8))
        }
        header.addView(NovaUi.iconButton(this, "back", 40, NovaUi.text, NovaUi.card) { finish() })
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBox.addView(TextView(this).apply {
            text = "Sketch"
            setTextColor(NovaUi.text)
            textSize = 20f
            typeface = NovaUi.inter(this@SketchActivity, 700)
            includeFontPadding = false
        })
        titleBox.addView(TextView(this).apply {
            text = "Ungli se banao — Nova AI Sketch Studio"
            setTextColor(NovaUi.subtext)
            textSize = 11.5f
            typeface = NovaUi.inter(this@SketchActivity, 400)
        })
        header.addView(titleBox)
        header.addView(NovaUi.iconButton(this, "trash", 40, NovaUi.danger, NovaUi.card) {
            canvasView.clear()
            toast("Canvas saaf ho gaya")
        })
        val saveBtn = NovaUi.primaryButton(this, "Save", { saveSketch() }, 40).apply {
            layoutParams = LinearLayout.LayoutParams(dp(82), dp(40)).apply { leftMargin = dp(8) }
            textSize = 13f
        }
        header.addView(saveBtn)
        root.addView(header)

        // canvas card
        val canvasCard = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                setMargins(dp(14), dp(4), dp(14), dp(10))
            }
            background = NovaUi.rounded(this@SketchActivity, Color.WHITE, 24f, NovaUi.stroke, 1.5f)
            elevation = dp(2).toFloat()
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(24).toFloat())
                }
            }
        }
        canvasView = SketchView(this)
        canvasView.bindProviders({ currentColor }, { currentWidth }, { tool == Tool.ERASER })
        canvasCard.addView(canvasView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        root.addView(canvasCard)

        // toolbar
        val toolCard = NovaUi.clayCard(this, 24f).apply {
            setPadding(dp(14), dp(10), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(14), 0, dp(14), dp(14))
            }
        }

        // tools row
        val toolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolChips.clear()
        for (t in Tool.values()) {
            val chip = TextView(this).apply {
                text = t.label
                textSize = 12.5f
                typeface = NovaUi.inter(this@SketchActivity, 600)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener {
                    tool = t
                    refreshToolChips()
                }
            }
            toolChips.add(t to chip)
            toolsRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) })
        }
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        toolsRow.addView(spacer)
        // widths
        widthChips.clear()
        for (w in listOf(4f, 8f, 16f)) {
            val chip = TextView(this).apply {
                text = when (w.toInt()) {
                    4 -> "Thin"
                    8 -> "Med"
                    else -> "Thick"
                }
                textSize = 11.5f
                typeface = NovaUi.inter(this@SketchActivity, 600)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(7), dp(10), dp(7))
                setOnClickListener {
                    currentWidth = w
                    refreshWidthChips()
                }
            }
            widthChips.add(w to chip)
            toolsRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) })
        }
        toolCard.addView(toolsRow)
        refreshToolChips()
        refreshWidthChips()

        // colors row
        val colorsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        colorChips.clear()
        for (c in colors) {
            val chip = FrameLayout(this).apply {
                background = NovaUi.rounded(this@SketchActivity, c, 16f, Clay.withAlpha(Color.BLACK, 30), 1f)
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(8) }
                setOnClickListener {
                    currentColor = c
                    refreshColorChips()
                }
            }
            colorChips.add(c to chip)
            colorsRow.addView(chip)
        }
        toolCard.addView(colorsRow)
        refreshColorChips()

        root.addView(toolCard)
        return root
    }

    private fun refreshToolChips() {
        for ((t, chip) in toolChips) {
            val sel = t == tool
            chip.setTextColor(if (sel) Color.WHITE else NovaUi.text)
            chip.background = NovaUi.ripple(
                this,
                if (sel) NovaUi.primaryGradient(this, 18f)
                else NovaUi.rounded(this, NovaUi.card, 18f, NovaUi.stroke, 1f)
            )
        }
    }

    private fun refreshWidthChips() {
        for ((w, chip) in widthChips) {
            val sel = w == currentWidth
            chip.setTextColor(if (sel) NovaUi.accent else NovaUi.subtext)
            chip.background = NovaUi.ripple(
                this,
                if (sel) NovaUi.rounded(this, Clay.withAlpha(NovaUi.accent, 22), 18f, Clay.withAlpha(NovaUi.accent, 70), 1f)
                else NovaUi.rounded(this, Color.TRANSPARENT, 18f)
            )
        }
    }

    private fun refreshColorChips() {
        for ((c, chip) in colorChips) {
            val sel = c == currentColor
            chip.background = NovaUi.rounded(
                this,
                c,
                16f,
                if (sel) NovaUi.accent else Clay.withAlpha(Color.BLACK, 30),
                if (sel) 3f else 1f
            )
        }
    }

    private fun saveSketch() {
        try {
            val bmp = canvasView.exportBitmap()
            val name = "nova-sketch-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".png"
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = android.content.ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Nova")
                }
                val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val out = contentResolver.insert(collection, values) ?: throw IllegalStateException("MediaStore insert failed")
                contentResolver.openOutputStream(out)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                out
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Nova")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, name)
                FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                Uri.fromFile(file)
            }
            try {
                val manager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                manager?.setPrimaryClip(ClipData.newPlainText("Nova Sketch", uri.toString()))
            } catch (_: Throwable) {
            }
            toast("Sketch save ho gaya: Pictures/Nova/$name")
        } catch (t: Throwable) {
            toast("Save fail: " + (t.message ?: "unknown"))
        }
    }

    private fun dp(value: Int): Int = NovaUi.dp(this, value)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private class SketchView(context: Context) : View(context) {
        private data class Stroke(val color: Int, val width: Float, val points: MutableList<Float>, val erase: Boolean)

        private val strokes = mutableListOf<Stroke>()
        private var current: Stroke? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(Color.WHITE)
            for (s in strokes) {
                drawStroke(canvas, s)
            }
            current?.let { drawStroke(canvas, it) }
        }

        private fun drawStroke(canvas: Canvas, s: Stroke) {
            if (s.points.size < 4) {
                if (s.points.size == 2) {
                    paint.color = if (s.erase) Color.WHITE else s.color
                    paint.strokeWidth = s.width
                    canvas.drawCircle(s.points[0], s.points[1], s.width / 2f, paint)
                }
                return
            }
            val p = Path()
            p.moveTo(s.points[0], s.points[1])
            var i = 2
            while (i + 3 < s.points.size) {
                val x1 = s.points[i]
                val y1 = s.points[i + 1]
                val x2 = s.points[i + 2]
                val y2 = s.points[i + 3]
                val midX = (x1 + x2) / 2f
                val midY = (y1 + y2) / 2f
                p.quadTo(x1, y1, midX, midY)
                i += 2
            }
            if (i + 1 < s.points.size) p.lineTo(s.points[i], s.points[i + 1])
            paint.color = if (s.erase) Color.WHITE else s.color
            paint.strokeWidth = s.width
            canvas.drawPath(p, paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val s = Stroke(currentColor(), currentWidth(), mutableListOf(event.x, event.y), currentTool())
                    current = s
                    strokes.add(s)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val s = current ?: return true
                    val history = event.historySize
                    if (history > 0) {
                        for (h in 0 until history) {
                            s.points.add(event.getHistoricalX(h))
                            s.points.add(event.getHistoricalY(h))
                        }
                    }
                    s.points.add(event.x)
                    s.points.add(event.y)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val s = current
                    if (s != null) {
                        s.points.add(event.x)
                        s.points.add(event.y)
                    }
                    current = null
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        fun clear() {
            strokes.clear()
            current = null
            invalidate()
        }

        fun exportBitmap(): Bitmap {
            val w = if (width > 0) width else 1080
            val h = if (height > 0) height else 1440
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(Color.WHITE)
            for (s in strokes) drawStroke(c, s)
            return bmp
        }

        private var colorProvider: (() -> Int)? = null
        private var widthProvider: (() -> Float)? = null
        private var toolProvider: (() -> Boolean)? = null

        fun bindProviders(color: () -> Int, width: () -> Float, erase: () -> Boolean) {
            colorProvider = color
            widthProvider = width
            toolProvider = erase
        }

        private fun currentColor(): Int = colorProvider?.invoke() ?: Color.BLACK
        private fun currentWidth(): Float = widthProvider?.invoke() ?: 8f
        private fun currentTool(): Boolean = toolProvider?.invoke() ?: false
    }
}
