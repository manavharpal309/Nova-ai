package com.nova.live

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.animation.ValueAnimator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.Locale

object WhiteboardShare {

    @Volatile
    private var active: WeakReference<WhiteboardActivity>? = null

    fun register(activity: WhiteboardActivity) {
        active = WeakReference(activity)
    }

    fun unregister(activity: WhiteboardActivity) {
        if (active?.get() === activity) active = null
    }

    fun isOpen(): Boolean = active?.get() != null

    fun start(ctx: Context, lesson: WhiteboardCore.Lesson, narrate: Boolean, cardsAdded: Int = 0): JSONObject {
        if (lesson.steps.isEmpty()) {
            return JSONObject().put("ok", false).put(
                "error",
                "Whiteboard lesson me koi step nahi mila. steps me title/bullets/speech do (ya script lines do)."
            )
        }
        val intent = Intent(ctx, WhiteboardActivity::class.java)
            .putExtra(WhiteboardActivity.EXTRA_TITLE, lesson.title)
            .putExtra(WhiteboardActivity.EXTRA_STEPS, WhiteboardCore.stepsJson(lesson))
            .putExtra(WhiteboardActivity.EXTRA_NARRATE, narrate)
            .putExtra(WhiteboardActivity.EXTRA_CARDS_ADDED, cardsAdded)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(intent)
            JSONObject()
                .put("ok", true)
                .put("starting", true)
                .put("topic", lesson.title)
                .put("steps", lesson.steps.size)
                .put("narrate", narrate)
                .put("cards_added", cardsAdded)
                .put(
                    "result",
                    "Whiteboard khul gaya: '${lesson.title}' (${lesson.steps.size} steps)." +
                        (if (narrate) " Har step board par draw hote hue local TTS se samjhaya jayega."
                        else " Board steps dikhata rahega; narration tum khud karo.") +
                        (if (cardsAdded > 0) " $cardsAdded flashcards study deck me add ho gaye — quiz ke liye study tool use karo."
                        else " Revision ke liye board par 'Cards' button dabao ya study tool se flashcards/quiz banao.")
                )
        } catch (t: Throwable) {
            JSONObject().put("ok", false)
                .put("error", "Whiteboard open nahi hua: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun stop(): JSONObject {
        val activity = active?.get()
        if (activity == null) {
            return JSONObject().put("ok", true).put("result", "Whiteboard abhi khula nahi hai.")
        }
        Handler(Looper.getMainLooper()).post {
            try {
                activity.finish()
            } catch (_: Throwable) {
            }
        }
        return JSONObject().put("ok", true).put("result", "Whiteboard band kar diya.")
    }
}

class WhiteboardActivity : Activity() {

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_STEPS = "steps"
        const val EXTRA_NARRATE = "narrate"
        const val EXTRA_CARDS_ADDED = "cards_added"
    }

    private var lesson: WhiteboardCore.Lesson? = null
    private var pages: List<WhiteboardCore.Page> = emptyList()
    private var index = 0
    private var narrate = true
    private lateinit var boardView: BoardView
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech = ""
    private var pendingDone: (() -> Unit)? = null
    private var currentUtterance = ""
    private var utterSeq = 0

    private val ttsListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
        }

        override fun onDone(utteranceId: String?) {
            mainHandler.post { handleTtsDone(utteranceId) }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            mainHandler.post { handleTtsDone(utteranceId) }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            mainHandler.post { handleTtsDone(utteranceId) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val parsed = WhiteboardCore.parseLesson(
            intent?.getStringExtra(EXTRA_TITLE).orEmpty(),
            intent?.getStringExtra(EXTRA_STEPS).orEmpty()
        )
        if (parsed.steps.isEmpty()) {
            Toast.makeText(this, "Whiteboard lesson khali hai", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        lesson = parsed
        narrate = intent?.getBooleanExtra(EXTRA_NARRATE, true) ?: true
        val cardsAdded = intent?.getIntExtra(EXTRA_CARDS_ADDED, 0) ?: 0
        pages = WhiteboardCore.layout(parsed)
        WhiteboardShare.register(this)
        try {
            window.statusBarColor = Color.parseColor("#FFFDF7")
            window.navigationBarColor = Color.parseColor("#FFFDF7")
            val flags = window.decorView.systemUiVisibility
            val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            window.decorView.systemUiVisibility = flags or light
        } catch (_: Throwable) {
        }
        setContentView(buildUi())
        if (cardsAdded > 0) {
            toast("$cardsAdded flashcards study me add ho gaye — quiz ke liye Nova se bolo")
        }
        showPage(0, true)
    }

    private fun dp(value: Int): Int = NovaUi.dp(this, value)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun buildUi(): View {
        val root = FrameLayout(this)
        boardView = BoardView(this)
        root.addView(
            boardView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = NovaUi.rounded(this@WhiteboardActivity, NovaUi.card, 24f, NovaUi.stroke, 1f)
            elevation = dp(6).toFloat()
        }
        bar.addView(chip("Prev", false) { go(-1) })
        bar.addView(chip("Replay", false) { showPage(index, true) })
        bar.addView(chip("Next", true) { go(1) })
        bar.addView(chip("Cards", false) { saveCards() })
        bar.addView(chip("Close", false) { finish() })
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(14) }
        root.addView(bar, lp)
        return root
    }

    private fun chip(label: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = NovaUi.inter(this@WhiteboardActivity, 600)
            setTextColor(if (primary) Color.WHITE else NovaUi.text)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = if (primary) {
                NovaUi.ripple(this@WhiteboardActivity, NovaUi.primaryGradient(this@WhiteboardActivity, 16f))
            } else {
                NovaUi.ripple(
                    this@WhiteboardActivity,
                    NovaUi.rounded(this@WhiteboardActivity, NovaUi.card, 16f, NovaUi.stroke, 1f)
                )
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(3)
                rightMargin = dp(3)
            }
            setOnClickListener { onClick() }
        }

    private fun go(delta: Int) {
        if (pages.isEmpty()) return
        val target = (index + delta).coerceIn(0, pages.lastIndex)
        if (target == index) {
            if (delta > 0) toast("Lesson ke last step par ho")
            return
        }
        showPage(target, true)
    }

    private fun showPage(i: Int, speakIt: Boolean) {
        if (i !in pages.indices) return
        ttsStop()
        index = i
        val page = pages[i]
        boardView.setPage(page)
        if (!speakIt) return
        if (narrate) {
            mainHandler.postDelayed({
                if (index == page.index) {
                    speak(page.speech) {
                        if (index == page.index) {
                            mainHandler.postDelayed({
                                if (index == page.index) advanceAfterPage()
                            }, 700L)
                        }
                    }
                }
            }, 450L)
        } else {
            val ms = (2600L + page.speech.length * 52L).coerceIn(2600L, 9500L)
            mainHandler.postDelayed({
                if (index == page.index) advanceAfterPage()
            }, ms)
        }
    }

    private fun advanceAfterPage() {
        if (index < pages.lastIndex) {
            showPage(index + 1, true)
        } else {
            toast("Lesson complete — Cards se flashcards banao ya Close karo")
        }
    }

    private fun ensureTts() {
        if (tts != null) return
        try {
            tts = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    val engine = tts
                    if (engine != null) {
                        try {
                            val res = engine.setLanguage(Locale("hi", "IN"))
                            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                                engine.setLanguage(Locale.getDefault())
                            }
                        } catch (_: Throwable) {
                        }
                        try {
                            engine.setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                        } catch (_: Throwable) {
                        }
                        engine.setOnUtteranceProgressListener(ttsListener)
                        val waiting = pendingSpeech
                        if (waiting.isNotEmpty()) {
                            pendingSpeech = ""
                            startUtterance(engine, waiting)
                        }
                    }
                } else {
                    pendingSpeech = ""
                    val cb = pendingDone
                    pendingDone = null
                    mainHandler.post { cb?.invoke() }
                }
            }
        } catch (_: Throwable) {
            pendingSpeech = ""
            val cb = pendingDone
            pendingDone = null
            mainHandler.post { cb?.invoke() }
        }
    }

    private fun speak(text: String, onDone: (() -> Unit)?) {
        if (!narrate) {
            onDone?.invoke()
            return
        }
        val clean = WhiteboardCore.clean(text, WhiteboardCore.MAX_SPEECH_CHARS)
        if (clean.isEmpty()) {
            onDone?.invoke()
            return
        }
        pendingSpeech = clean
        pendingDone = onDone
        ensureTts()
        val engine = tts
        if (engine != null && ttsReady) {
            pendingSpeech = ""
            startUtterance(engine, clean)
        }
    }

    private fun startUtterance(engine: TextToSpeech, text: String) {
        val id = "wb-${++utterSeq}"
        currentUtterance = id
        val ok = try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            currentUtterance = ""
            val cb = pendingDone
            pendingDone = null
            mainHandler.post { cb?.invoke() }
        }
    }

    private fun handleTtsDone(id: String?) {
        if (id.isNullOrEmpty() || id != currentUtterance) return
        currentUtterance = ""
        val cb = pendingDone
        pendingDone = null
        cb?.invoke()
    }

    private fun ttsStop() {
        mainHandler.removeCallbacksAndMessages(null)
        pendingSpeech = ""
        pendingDone = null
        currentUtterance = ""
        try {
            tts?.stop()
        } catch (_: Throwable) {
        }
    }

    private fun saveCards() {
        val l = lesson ?: return
        val drafts = WhiteboardCore.flashcards(l)
        if (drafts.isEmpty()) {
            toast("Is lesson me flashcards ke liye content nahi hai")
            return
        }
        val added = StudyTool.addWhiteboardCards(this, l.title, drafts)
        if (added > 0) {
            toast("$added flashcards study deck '${l.title}' me add — quiz ke liye Nova se bolo")
        } else {
            toast("Cards add nahi hue (already hain ya study deck full)")
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        pendingSpeech = ""
        pendingDone = null
        currentUtterance = ""
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        }
        tts = null
        ttsReady = false
        WhiteboardShare.unregister(this)
        super.onDestroy()
    }

    private class BoardView(context: Context) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var page: WhiteboardCore.Page? = null
        private var reveal = 1f
        private var animator: ValueAnimator? = null

        private val bg = Color.parseColor("#FFFDF7")
        private val ink = Color.parseColor("#172554")
        private val accent = Color.parseColor("#2563EB")
        private val green = Color.parseColor("#059669")
        private val muted = Color.parseColor("#64748B")

        fun setPage(p: WhiteboardCore.Page) {
            page = p
            animator?.cancel()
            reveal = 0f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 900L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    reveal = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            super.onDetachedFromWindow()
        }

        private fun colorOf(key: String): Int = when (key) {
            "accent" -> accent
            "green" -> green
            "muted" -> muted
            "orange" -> Color.parseColor("#EA580C")
            else -> ink
        }

        private fun fade(color: Int, alpha: Float): Int {
            val a = (Color.alpha(color) * alpha.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
            return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(bg)
            val p = page ?: return
            val s = minOf(width / WhiteboardCore.BOARD_W, height / WhiteboardCore.BOARD_H)
            if (s <= 0f) return
            canvas.save()
            canvas.translate((width - WhiteboardCore.BOARD_W * s) / 2f, (height - WhiteboardCore.BOARD_H * s) / 2f)
            canvas.scale(s, s)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f
            paint.color = Color.parseColor("#0F000000")
            var gx = 100f
            while (gx < WhiteboardCore.BOARD_W) {
                canvas.drawLine(gx, 40f, gx, 1360f, paint)
                gx += 100f
            }
            var gy = 100f
            while (gy < 1360f) {
                canvas.drawLine(40f, gy, 960f, gy, paint)
                gy += 100f
            }

            val ops = p.ops
            val animated = (ops.size - 2).coerceAtLeast(0)
            for ((i, op) in ops.withIndex()) {
                val local = when {
                    i < 2 -> 1f
                    animated == 0 -> 1f
                    else -> (reveal * animated - (i - 2)).coerceIn(0f, 1f)
                }
                if (local <= 0f) continue
                drawOp(canvas, op, local)
            }

            paint.style = Paint.Style.FILL
            paint.color = muted
            paint.textSize = 30f
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("${p.index + 1}/${p.total}", 928f, 84f, paint)
            paint.textAlign = Paint.Align.LEFT
            canvas.restore()
        }

        private fun drawOp(canvas: Canvas, op: WhiteboardCore.Op, alpha: Float) {
            when (op.kind) {
                WhiteboardCore.KIND_HEADER -> {
                    paint.style = Paint.Style.FILL
                    paint.typeface = Typeface.DEFAULT_BOLD
                    paint.textSize = 30f
                    paint.textAlign = Paint.Align.LEFT
                    paint.color = fade(colorOf(op.color), alpha)
                    canvas.drawText(op.text, op.x, op.y + 36f, paint)
                }
                WhiteboardCore.KIND_TITLE -> drawLines(canvas, op, 50f, 62f, true, alpha)
                WhiteboardCore.KIND_BULLET -> drawLines(canvas, op, 34f, 46f, false, alpha)
                WhiteboardCore.KIND_EQUATION -> {
                    if (op.text.isEmpty()) return
                    paint.style = Paint.Style.FILL
                    paint.typeface = Typeface.DEFAULT_BOLD
                    paint.textSize = 44f
                    paint.textAlign = Paint.Align.CENTER
                    paint.color = fade(colorOf(op.color), alpha)
                    var baseline = op.y + 42f
                    for (line in op.text.split('\n')) {
                        canvas.drawText(line, op.x + op.w / 2f, baseline, paint)
                        baseline += 56f
                    }
                    paint.textAlign = Paint.Align.LEFT
                }
                WhiteboardCore.KIND_BOX -> drawBox(canvas, op, alpha)
                WhiteboardCore.KIND_CIRCLE -> drawCircleShape(canvas, op, alpha)
                WhiteboardCore.KIND_ARROW -> drawArrow(canvas, op, alpha)
                WhiteboardCore.KIND_LINE -> drawLineShape(canvas, op, alpha)
            }
        }

        private fun drawLines(canvas: Canvas, op: WhiteboardCore.Op, size: Float, lineHeight: Float, bold: Boolean, alpha: Float) {
            if (op.text.isEmpty()) return
            paint.style = Paint.Style.FILL
            paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            paint.textSize = size
            paint.textAlign = Paint.Align.LEFT
            paint.color = fade(colorOf(op.color), alpha)
            var baseline = op.y + size * 0.9f
            for (line in op.text.split('\n')) {
                canvas.drawText(line, op.x, baseline, paint)
                baseline += lineHeight
            }
        }

        private fun drawBox(canvas: Canvas, op: WhiteboardCore.Op, alpha: Float) {
            val rect = RectF(op.x, op.y, op.x + op.w, op.y + op.h)
            paint.style = Paint.Style.FILL
            paint.color = fade(Color.parseColor("#142563EB"), alpha)
            canvas.drawRoundRect(rect, 18f, 18f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f
            paint.color = fade(colorOf(op.color), alpha)
            canvas.drawRoundRect(rect, 18f, 18f, paint)
            val lines = op.text.split('\n')
            val lineH = 34f
            var baseline = op.y + op.h / 2f - (lines.size * lineH) / 2f + 27f
            paint.style = Paint.Style.FILL
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = 28f
            paint.textAlign = Paint.Align.CENTER
            paint.color = fade(colorOf(op.color), alpha)
            for (line in lines) {
                canvas.drawText(line, op.x + op.w / 2f, baseline, paint)
                baseline += lineH
            }
            paint.textAlign = Paint.Align.LEFT
        }

        private fun drawCircleShape(canvas: Canvas, op: WhiteboardCore.Op, alpha: Float) {
            val cx = op.x + op.w / 2f
            val cy = op.y + op.h / 2f
            val r = minOf(op.w, op.h) / 2f
            paint.style = Paint.Style.FILL
            paint.color = fade(Color.parseColor("#14059669"), alpha)
            canvas.drawCircle(cx, cy, r, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f
            paint.color = fade(colorOf(op.color), alpha)
            canvas.drawCircle(cx, cy, r, paint)
            val lines = op.text.split('\n')
            val lineH = 30f
            var baseline = cy - (lines.size * lineH) / 2f + 23f
            paint.style = Paint.Style.FILL
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = 26f
            paint.textAlign = Paint.Align.CENTER
            paint.color = fade(colorOf(op.color), alpha)
            for (line in lines) {
                canvas.drawText(line, cx, baseline, paint)
                baseline += lineH
            }
            paint.textAlign = Paint.Align.LEFT
        }

        private fun drawArrow(canvas: Canvas, op: WhiteboardCore.Op, alpha: Float) {
            val cy = op.y + op.h / 2f
            val startX = op.x + 4f
            val endX = op.x + op.w - 4f
            val ex = startX + (endX - startX) * alpha
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 5f
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = fade(colorOf(op.color), alpha)
            if (ex > startX + 2f) {
                canvas.drawLine(startX, cy, ex, cy, paint)
                if (ex - startX > 14f) {
                    val path = Path()
                    val head = 12f
                    path.moveTo(ex - head, cy - head * 0.55f)
                    path.lineTo(ex, cy)
                    path.lineTo(ex - head, cy + head * 0.55f)
                    canvas.drawPath(path, paint)
                }
            }
            if (op.text.isNotEmpty() && op.w > 200f) {
                paint.style = Paint.Style.FILL
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.textSize = 28f
                paint.textAlign = Paint.Align.CENTER
                paint.color = fade(colorOf(op.color), alpha)
                canvas.drawText(op.text, op.x + op.w / 2f, cy - 18f, paint)
                paint.textAlign = Paint.Align.LEFT
            }
            paint.strokeCap = Paint.Cap.BUTT
        }

        private fun drawLineShape(canvas: Canvas, op: WhiteboardCore.Op, alpha: Float) {
            val cy = op.y + op.h / 2f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            paint.color = fade(colorOf(op.color), alpha)
            canvas.drawLine(op.x, cy, op.x + op.w * alpha, cy, paint)
            if (op.text.isNotEmpty()) {
                paint.style = Paint.Style.FILL
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.textSize = 26f
                paint.textAlign = Paint.Align.CENTER
                paint.color = fade(colorOf(op.color), alpha)
                canvas.drawText(op.text, op.x + op.w / 2f, cy - 14f, paint)
                paint.textAlign = Paint.Align.LEFT
            }
        }
    }
}
