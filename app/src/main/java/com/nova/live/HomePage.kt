package com.nova.live

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

class HomePage(
    private val activity: MainActivity,
    private val onQuick: (String) -> Unit,
    private val onVoice: () -> Unit,
    private val onSend: (String) -> Unit,
    private val onAttach: () -> Unit,
    private val onUltronHud: () -> Unit = {}
) {
    val avatar: HeroAvatarView = HeroAvatarView(activity).apply {
        fallback.forceLightBackground = true
        val p = Prefs.persona(activity)
        fallback.persona = p.id
        fallback.heroAsset = p.asset
        persona = p.id
        onTap = {
            try {
                onVoice()
            } catch (_: Throwable) {
            }
        }
    }
    lateinit var status: TextView

    private val main = Handler(Looper.getMainLooper())

    private lateinit var greetSmall: TextView
    private lateinit var ultronBadge: LinearLayout
    private lateinit var dateDay: TextView
    private lateinit var dateFull: TextView
    private lateinit var moodTitle: TextView
    private lateinit var moodSub: TextView
    private lateinit var weatherIcon: NovaIconView
    private lateinit var weatherTemp: TextView
    private lateinit var weatherCity: TextView
    private lateinit var energyValue: TextView
    private lateinit var energyPill: LinearLayout
    private lateinit var rootScroll: ScrollView
    private lateinit var liveCard: LinearLayout
    private lateinit var liveDot: TextView
    private lateinit var liveTitle: TextView
    private lateinit var liveBadge: TextView
    private lateinit var liveElapsed: TextView
    private lateinit var liveClose: TextView
    private lateinit var liveTask: TextView
    private lateinit var liveStatusView: TextView
    private lateinit var liveMeta: TextView
    private lateinit var liveFeed: LinearLayout
    private lateinit var liveAnswer: TextView
    private lateinit var liveHint: TextView
    private var liveExpanded = false
    private var liveRenderedJob = 0
    private var liveRenderedVersion = -1L
    private var liveRenderedExpanded = false
    private var weatherBusy = false
    private var sceneView: FrameLayout? = null
    private var sceneBaseHeight = 0
    private var fixedContentHeight = 0
    private var pageActive = true
    private var scrolledAway = false

    private val liveTick = object : Runnable {
        override fun run() {
            renderLive()
            main.postDelayed(this, 700L)
        }
    }

    fun view(): View {
        rootScroll = ScrollView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
        rootScroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                main.removeCallbacks(liveTick)
                main.post(liveTick)
            }

            override fun onViewDetachedFromWindow(v: View) {
                main.removeCallbacks(liveTick)
            }
        })
        sceneBaseHeight = dp(356)
        val content = object : LinearLayout(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val mode = MeasureSpec.getMode(heightMeasureSpec)
                val scene = sceneView
                if (mode == MeasureSpec.EXACTLY && scene != null && fixedContentHeight > 0) {
                    val target = (MeasureSpec.getSize(heightMeasureSpec) - fixedContentHeight)
                        .coerceAtLeast(sceneBaseHeight)
                    val lp = scene.layoutParams
                    if (lp != null && lp.height != target) lp.height = target
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                if (mode == MeasureSpec.UNSPECIFIED && scene != null) {
                    fixedContentHeight = measuredHeight - scene.measuredHeight
                }
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(14))
        }
        rootScroll.addView(content)
        rootScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            val away = scrollY > dp(210)
            if (away != scrolledAway) {
                scrolledAway = away
                syncAvatarPlayback()
            }
        }

        // ---------- hero scene: greeting + energy pill + 3D avatar ----------
        val scene = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                sceneBaseHeight
            )
        }
        sceneView = scene
        scene.addView(HomeWaveView(activity), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        avatar.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        scene.addView(avatar)

        val headRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(4), dp(4), dp(2), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val greetCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        greetSmall = TextView(activity).apply {
            text = greetingText()
            setTextColor(NovaUi.text)
            textSize = 20.5f
            typeface = NovaUi.inter(activity, 600)
            letterSpacing = -0.01f
            includeFontPadding = false
        }
        ultronBadge = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(6), dp(3), dp(9), dp(3))
            background = NovaUi.ripple(
                activity,
                NovaUi.rounded(
                    activity,
                    Color.parseColor("#26FF5A66"),
                    14f,
                    Color.parseColor("#59FF5A66"),
                    1f
                )
            )
            setOnClickListener {
                try {
                    onUltronHud()
                } catch (_: Throwable) {
                }
            }
        }
        ultronBadge.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_ultron_logo)
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        })
        ultronBadge.addView(TextView(activity).apply {
            text = "ULTRON"
            setTextColor(Color.parseColor("#FF5A66"))
            textSize = 11.5f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = 0.18f
            includeFontPadding = false
            setPadding(dp(6), 0, 0, 0)
        })
        ultronBadge.addView(TextView(activity).apply {
            text = "HUD ›"
            setTextColor(Color.parseColor("#FFB0B7"))
            textSize = 10.5f
            typeface = NovaUi.inter(activity, 600)
            letterSpacing = 0.08f
            includeFontPadding = false
            setPadding(dp(8), 0, 0, 0)
        })
        greetCol.addView(ultronBadge)
        greetCol.addView(greetSmall)
        val nameFrame = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(1), 0, dp(3))
        }
        val nameView = TextView(activity).apply {
            text = "Manav"
            setTextColor(NovaUi.text)
            textSize = 37f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = -0.01f
            includeFontPadding = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        nameFrame.addView(nameView)
        greetCol.addView(nameFrame)
        status = TextView(activity).apply {
            text = "Sun rahi hai…"
            setTextColor(Color.parseColor("#CFE0FF"))
            textSize = 13.5f
            typeface = NovaUi.inter(activity, 500)
            includeFontPadding = false
            setPadding(dp(1), 0, 0, 0)
            visibility = View.VISIBLE
        }
        greetCol.addView(status)
        headRow.addView(greetCol)

        energyPill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), dp(8), dp(14), dp(8))
            background = NovaUi.ripple(
                activity,
                if (Glass.active()) Glass.pill(activity, ripple = false)
                else NovaUi.rounded(activity, NovaUi.card, 24f, Clay.withAlpha(NovaUi.blue, 32), 1f)
            )
            elevation = dp(4).toFloat()
            setOnClickListener {
                val pct = batteryPercent()
                Toast.makeText(activity, "Battery $pct% — phone ki energy", Toast.LENGTH_SHORT).show()
            }
        }
        energyPill.addView(NovaIconView(activity).apply {
            name = "flame"
            tint = Color.parseColor("#FF8FA8")
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        val energyCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), 0, 0, 0)
        }
        energyValue = TextView(activity).apply {
            text = "--%"
            setTextColor(NovaUi.text)
            textSize = 16f
            typeface = NovaUi.inter(activity, 700)
            includeFontPadding = false
        }
        energyCol.addView(energyValue)
        energyCol.addView(TextView(activity).apply {
            text = "Energy"
            setTextColor(NovaUi.subtext)
            textSize = 10.5f
            typeface = NovaUi.inter(activity, 500)
            includeFontPadding = false
        })
        energyPill.addView(energyCol)
        energyPill.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) }
        headRow.addView(energyPill)
        scene.addView(headRow)
        content.addView(scene)

        // ---------- quick pills ----------
        val quickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(12)
            }
        }
        quickRow.addView(quickPill("music", "Gaana", Glass.CYAN) { onQuick("music") }, pillParams(0, dp(4)))
        quickRow.addView(quickPill("study", "Padhai", Color.parseColor("#A5C4FF")) { onQuick("study") }, pillParams(dp(4), dp(4)))
        quickRow.addView(quickPill("sketch", "Journal", Glass.PINK) { onQuick("sketch") }, pillParams(dp(4), 0))
        content.addView(quickRow)

        buildLiveCard()
        content.addView(liveCard)

        // ---------- info cards ----------
        val infoRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val weatherCard = infoCard("weather_cloud", "Mausam", null)
        weatherIcon = weatherCard.headerIcon
        weatherTemp = TextView(activity).apply {
            text = "--°"
            setTextColor(NovaUi.text)
            textSize = 22f
            typeface = NovaUi.inter(activity, 700)
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        weatherCard.body.addView(weatherTemp)
        weatherCity = TextView(activity).apply {
            text = "Dhoondh rahi hu…"
            setTextColor(NovaUi.subtext)
            textSize = 12.5f
            typeface = NovaUi.inter(activity, 500)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }
        weatherCard.body.addView(weatherCity)
        weatherCard.root.setOnClickListener {
            fetchWeather(true)
            Toast.makeText(activity, "Mausam refresh kar rahi hu…", Toast.LENGTH_SHORT).show()
        }
        infoRow.addView(weatherCard.root, infoParams(0, dp(5)))

        val dateCard = infoCard("calendar", "Aaj", null)
        dateDay = TextView(activity).apply {
            text = ""
            setTextColor(NovaUi.text)
            textSize = 22f
            typeface = NovaUi.inter(activity, 700)
            includeFontPadding = false
            maxLines = 1
        }
        dateCard.body.addView(dateDay)
        dateFull = TextView(activity).apply {
            text = ""
            setTextColor(NovaUi.subtext)
            textSize = 12.5f
            typeface = NovaUi.inter(activity, 500)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }
        dateCard.body.addView(dateFull)
        dateCard.root.setOnClickListener {
            val full = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())
            Toast.makeText(activity, full, Toast.LENGTH_SHORT).show()
        }
        infoRow.addView(dateCard.root, infoParams(dp(5), dp(5)))

        val moodCard = infoCard("heart", "Mood", "heart")
        moodTitle = TextView(activity).apply {
            text = "Sukoon"
            setTextColor(NovaUi.text)
            textSize = 22f
            typeface = NovaUi.inter(activity, 700)
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        moodCard.body.addView(moodTitle)
        moodSub = TextView(activity).apply {
            text = "Bond 50%"
            setTextColor(NovaUi.subtext)
            textSize = 12.5f
            typeface = NovaUi.inter(activity, 500)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }
        moodCard.body.addView(moodSub)
        moodCard.root.setOnClickListener {
            val st = safeState()
            Toast.makeText(
                activity,
                "${moodLabel(st.mood)} · Intensity ${st.intensity}% · Bond ${st.bond}%",
                Toast.LENGTH_SHORT
            ).show()
        }
        infoRow.addView(moodCard.root, infoParams(dp(5), 0))
        content.addView(infoRow)

        // ---------- input bar ----------
        val glassUi = Glass.active()
        val inputBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(5), dp(6), dp(5))
            background = if (glassUi) Glass.pill(activity, ripple = false)
            else NovaUi.rounded(activity, NovaUi.card, 30f, Clay.withAlpha(NovaUi.blue, 30), 1f)
            elevation = dp(if (glassUi) 6 else 4).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(58)
            ).apply { topMargin = dp(14) }
        }
        val attach = FrameLayout(activity).apply {
            background = NovaUi.ripple(activity, NovaUi.rounded(activity, Color.TRANSPARENT, 20f))
            setOnClickListener { onAttach() }
        }
        attach.addView(NovaIconView(activity).apply {
            name = "clip"
            tint = if (glassUi) Color.parseColor("#C7D8FF") else NovaUi.subtext
        }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        inputBar.addView(attach, LinearLayout.LayoutParams(dp(42), dp(42)))

        val input = EditText(activity).apply {
            hint = "Nova se kuch bhi poochho..."
            setHintTextColor(if (glassUi) Color.parseColor("#A9BCE8") else Color.parseColor("#8496B3"))
            setTextColor(NovaUi.text)
            textSize = 15f
            typeface = NovaUi.inter(activity, 500)
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(8), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendInput(this)
                    true
                } else false
            }
        }
        inputBar.addView(input)

        val send = FrameLayout(activity).apply {
            background = if (glassUi) NovaUi.ripple(activity, Glass.sendButton(activity), Clay.withAlpha(Color.WHITE, 90))
            else NovaUi.ripple(
                activity,
                NovaUi.rounded(activity, NovaUi.card, 22f, Clay.withAlpha(NovaUi.blue, 36), 1f)
            )
            elevation = dp(if (glassUi) 5 else 2).toFloat()
            setOnClickListener { sendInput(input) }
        }
        send.addView(NovaIconView(activity).apply {
            name = "send"
            tint = if (glassUi) Color.WHITE else NovaUi.blue
        }, FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER))
        inputBar.addView(send, LinearLayout.LayoutParams(dp(44), dp(44)))
        content.addView(inputBar)

        refresh()
        return rootScroll
    }

    private fun sendInput(input: EditText) {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isBlank()) return
        input.setText("")
        try {
            onSend(text)
        } catch (_: Throwable) {
        }
    }

    private fun greetingText(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            h in 5..11 -> "Good morning"
            h in 12..16 -> "Good afternoon"
            h in 17..20 -> "Good evening"
            else -> "Good night"
        }
    }

    private fun batteryPercent(): Int {
        try {
            val bm = activity.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (cap in 0..100) return cap
        } catch (_: Throwable) {
        }
        return try {
            val i = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) (level * 100f / scale).toInt().coerceIn(0, 100) else 0
        } catch (_: Throwable) {
            0
        }
    }

    private fun pillParams(left: Int, right: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            leftMargin = left
            rightMargin = right
        }

    private fun quickPill(icon: String, title: String, tint: Int = Glass.CYAN, onClick: () -> Unit): View {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), 0)
            background = NovaUi.ripple(
                activity,
                if (Glass.active()) Glass.pill(activity, ripple = false)
                else NovaUi.rounded(activity, NovaUi.card, 20f, Clay.withAlpha(NovaUi.blue, 26), 1f)
            )
            elevation = dp(4).toFloat()
            addView(NovaIconView(activity).apply {
                name = icon
                this.tint = if (Glass.active()) tint else NovaUi.blue
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(TextView(activity).apply {
                text = title
                setTextColor(NovaUi.text)
                textSize = 13.5f
                typeface = NovaUi.inter(activity, 700)
                letterSpacing = 0.01f
                setPadding(dp(7), 0, 0, 0)
                includeFontPadding = false
            })
            setOnClickListener { onClick() }
        }
    }

    private fun buildLiveCard() {
        val glass = Glass.active()
        liveCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(13), dp(11), dp(13), dp(10))
            background = NovaUi.ripple(
                activity,
                if (glass) Glass.card(activity, ripple = false)
                else NovaUi.rounded(activity, NovaUi.card, 22f, Clay.withAlpha(NovaUi.blue, 34), 1f)
            )
            elevation = dp(if (glass) 5 else 3).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener {
                liveExpanded = !liveExpanded
                renderLive()
            }
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        liveDot = TextView(activity).apply {
            text = "●"
            textSize = 10f
            includeFontPadding = false
            setPadding(0, 0, dp(5), 0)
        }
        header.addView(liveDot)
        liveTitle = TextView(activity).apply {
            text = "OPENCODE LIVE"
            textSize = 11.5f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = 0.1f
            includeFontPadding = false
        }
        header.addView(liveTitle)
        liveBadge = TextView(activity).apply {
            text = "LIVE"
            textSize = 9.5f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = 0.08f
            includeFontPadding = false
            setPadding(dp(7), dp(2), dp(7), dp(2))
        }
        header.addView(liveBadge)
        header.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        liveElapsed = TextView(activity).apply {
            setTextColor(NovaUi.subtext)
            textSize = 11f
            typeface = NovaUi.inter(activity, 600)
            includeFontPadding = false
        }
        header.addView(liveElapsed)
        liveClose = TextView(activity).apply {
            text = "✕"
            setTextColor(NovaUi.subtext)
            textSize = 14f
            typeface = NovaUi.inter(activity, 600)
            includeFontPadding = false
            setPadding(dp(10), 0, dp(2), 0)
            visibility = View.GONE
            setOnClickListener {
                liveExpanded = false
                OpenCodeLive.dismiss()
                renderLive()
            }
        }
        header.addView(liveClose)
        liveCard.addView(header)

        liveTask = TextView(activity).apply {
            setTextColor(NovaUi.subtext)
            textSize = 12f
            typeface = NovaUi.inter(activity, 500)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, dp(4), 0, 0)
        }
        liveCard.addView(liveTask)

        liveStatusView = TextView(activity).apply {
            setTextColor(NovaUi.text)
            textSize = 14f
            typeface = NovaUi.inter(activity, 700)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setLineSpacing(dp(1).toFloat(), 1f)
            setPadding(0, dp(4), 0, 0)
        }
        liveCard.addView(liveStatusView)

        liveMeta = TextView(activity).apply {
            setTextColor(NovaUi.subtext)
            textSize = 10.5f
            typeface = NovaUi.inter(activity, 500)
            includeFontPadding = false
            setPadding(0, dp(3), 0, 0)
        }
        liveCard.addView(liveMeta)

        liveFeed = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        liveCard.addView(liveFeed)

        liveAnswer = TextView(activity).apply {
            textSize = 12.5f
            typeface = NovaUi.inter(activity, 500)
            visibility = View.GONE
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(9), dp(7), dp(9), dp(8))
            background = NovaUi.rounded(activity, Clay.withAlpha(NovaUi.blue, 20), 10f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(5) }
        }
        liveCard.addView(liveAnswer)

        liveHint = TextView(activity).apply {
            setTextColor(NovaUi.subtext)
            textSize = 10f
            typeface = NovaUi.inter(activity, 500)
            gravity = Gravity.END
            includeFontPadding = false
            visibility = View.GONE
            setPadding(0, dp(5), 0, 0)
        }
        liveCard.addView(liveHint)
        renderLive()
    }

    private fun renderLive() {
        if (!::liveCard.isInitialized) return
        val st = OpenCodeLive.state()
        if (st == null) {
            if (liveCard.visibility != View.GONE) {
                liveCard.visibility = View.GONE
                liveRenderedJob = 0
                liveRenderedVersion = -1L
            }
            return
        }
        if (st.jobId != liveRenderedJob || st.version != liveRenderedVersion || liveRenderedExpanded != liveExpanded) {
            buildLiveContent(st)
            liveRenderedJob = st.jobId
            liveRenderedVersion = st.version
            liveRenderedExpanded = liveExpanded
        }
        val now = System.currentTimeMillis()
        val end = if (st.active) now else st.finishedAt.coerceAtLeast(st.startedAt)
        liveElapsed.text = OpenCodeLiveCore.elapsedText((end - st.startedAt).coerceAtLeast(0L))
        if (st.active) {
            liveDot.alpha = if ((now / 400L) % 2L == 0L) 1f else 0.35f
        } else {
            liveDot.alpha = 1f
        }
    }

    private fun buildLiveContent(st: OpenCodeLive.State) {
        liveCard.visibility = View.VISIBLE
        val glass = Glass.active()
        val badge = OpenCodeLiveCore.badgeLabel(st.active, st.ok, st.stopped)
        val badgeColor = when {
            st.active -> if (glass) Glass.CYAN else NovaUi.accent
            st.stopped -> Color.parseColor("#F59E0B")
            st.ok == true -> Color.parseColor("#10B981")
            else -> NovaUi.danger
        }
        liveDot.setTextColor(badgeColor)
        liveBadge.text = badge
        liveBadge.setTextColor(badgeColor)
        liveTitle.setTextColor(if (glass) Glass.CYAN else NovaUi.blue)
        liveClose.visibility = if (st.active) View.GONE else View.VISIBLE

        val taskText = st.task.trim()
        liveTask.text = taskText
        liveTask.visibility = if (taskText.isEmpty()) View.GONE else View.VISIBLE

        val status = st.status.ifBlank { if (st.active) "Chal raha hai…" else "" }
        liveStatusView.text = status
        val tone = OpenCodeLiveCore.statusTone(status)
        liveStatusView.setTextColor(
            when (tone) {
                "error" -> NovaUi.danger
                "done" -> Color.parseColor("#10B981")
                "warn" -> Color.parseColor("#F59E0B")
                else -> if (glass) Glass.CYAN else NovaUi.accent
            }
        )

        val meta = OpenCodeLiveCore.metaText(st.steps, st.tools, st.errors, st.tokens, st.costUsd)
        liveMeta.text = meta
        liveMeta.visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE

        liveFeed.removeAllViews()
        val all = st.lines
        val maxShown = if (liveExpanded) 28 else 5
        val shown = all.takeLast(maxShown)
        for (ln in shown) liveFeed.addView(liveFeedRow(ln))
        liveFeed.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE

        val showFooter = !st.active && (
            (st.ok == true && st.answer.isNotBlank()) ||
                (st.ok != true && !st.stopped && st.lastError.isNotBlank())
            )
        if (showFooter) {
            val footer = if (st.ok == true) st.answer else st.lastError
            val clean = footer.trim().take(1200)
            liveAnswer.visibility = View.VISIBLE
            liveAnswer.text = if (liveExpanded) clean else clipLines(clean, if (st.ok == true) 4 else 3)
            liveAnswer.setTextColor(if (st.ok == true) NovaUi.text else NovaUi.danger)
        } else {
            liveAnswer.visibility = View.GONE
        }

        val more = all.size > maxShown || showFooter
        liveHint.visibility = if (more || liveExpanded) View.VISIBLE else View.GONE
        liveHint.text = if (liveExpanded) "Tap: chhupao" else "Tap: pura log"
    }

    private fun liveFeedRow(line: OpenCodeLive.Line): TextView {
        val coding = line.kind == "code"
        val color = when (line.kind) {
            "error", "fail" -> NovaUi.danger
            "fixed", "done" -> Color.parseColor("#10B981")
            "edit", "write" -> NovaUi.accent
            "stop" -> Color.parseColor("#F59E0B")
            "cmd", "text" -> NovaUi.text
            else -> NovaUi.subtext
        }
        return TextView(activity).apply {
            if (coding) {
                text = colorizeDiff(line.text)
                typeface = Typeface.MONOSPACE
                textSize = 10.5f
                setPadding(dp(8), dp(5), dp(8), dp(5))
                background = NovaUi.rounded(
                    activity,
                    Clay.withAlpha(Color.BLACK, if (Glass.active()) 46 else 14),
                    10f
                )
            } else {
                text = line.text
                setTextColor(color)
                textSize = 12f
                setPadding(0, dp(2), 0, dp(2))
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
            }
            setLineSpacing(dp(1).toFloat(), 1f)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        }
    }

    private fun colorizeDiff(text: String): CharSequence {
        val sb = SpannableStringBuilder()
        val lines = text.split("\n")
        for ((i, ln) in lines.withIndex()) {
            val start = sb.length
            sb.append(ln)
            val color = when {
                ln.startsWith("+") -> Color.parseColor("#34D399")
                ln.startsWith("-") -> Color.parseColor("#F87171")
                ln.startsWith("@@") -> NovaUi.accent
                else -> NovaUi.subtext
            }
            sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (i < lines.size - 1) sb.append("\n")
        }
        return sb
    }

    private fun clipLines(text: String, maxLines: Int): String {
        val lines = text.trim().lines()
        if (lines.size <= maxLines) return text.trim()
        return lines.take(maxLines).joinToString("\n") + "\n…"
    }

    private fun infoParams(left: Int, right: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = left
            rightMargin = right
        }

    private class InfoCard(
        val root: FrameLayout,
        val headerIcon: NovaIconView,
        val body: LinearLayout
    )

    private fun infoCard(icon: String, label: String, watermark: String?): InfoCard {
        val glass = Glass.active()
        val root = FrameLayout(activity).apply {
            minimumHeight = dp(112)
            background = NovaUi.ripple(
                activity,
                if (glass) Glass.card(activity, ripple = false)
                else NovaUi.rounded(activity, NovaUi.card, 22f, Clay.withAlpha(NovaUi.blue, 28), 1f)
            )
            elevation = dp(if (glass) 5 else 3).toFloat()
        }
        if (watermark != null) {
            root.addView(NovaIconView(activity).apply {
                name = watermark
                tint = if (glass) Clay.withAlpha(Glass.PINK, 58) else Clay.withAlpha(NovaUi.pink, 46)
            }, FrameLayout.LayoutParams(dp(58), dp(58), Gravity.END or Gravity.BOTTOM).apply {
                rightMargin = dp(4)
                bottomMargin = dp(2)
            })
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(11), dp(9), dp(11))
        }
        val top = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconView = NovaIconView(activity).apply {
            name = icon
            tint = if (glass) Glass.CYAN else NovaUi.blue
        }
        top.addView(iconView, LinearLayout.LayoutParams(dp(18), dp(18)))
        top.addView(TextView(activity).apply {
            text = label
            setTextColor(if (glass) Color.parseColor("#CFE6FF") else Color.parseColor("#1D4ED8"))
            textSize = 12f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = 0.01f
            setPadding(dp(5), 0, 0, 0)
            includeFontPadding = false
        })
        body.addView(top)
        root.addView(body, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return InfoCard(root, iconView, body)
    }

    fun setVisible(active: Boolean) {
        if (pageActive == active) return
        pageActive = active
        syncAvatarPlayback()
    }

    private fun syncAvatarPlayback() {
        avatar.setPaused(!pageActive || scrolledAway)
    }

    fun refresh() {
        if (!::dateDay.isInitialized) return
        greetSmall.text = greetingText()
        val now = Date()
        dateDay.text = SimpleDateFormat("d", Locale.getDefault()).format(now)
        dateFull.text = SimpleDateFormat("EEE, MMM", Locale.getDefault()).format(now)
        val st = safeState()
        applyMoodState(st)
        val pct = batteryPercent()
        energyValue.text = "$pct%"
        applyWeatherFromCache()
        fetchWeather(false)
        renderLive()
    }

    fun syncMood() {
        if (!::moodTitle.isInitialized) return
        applyMoodState(safeState())
    }

    fun applyPersona() {
        val p = Prefs.persona(activity)
        avatar.fallback.persona = p.id
        avatar.persona = p.id
        if (avatar.fallback.heroAsset != p.asset) avatar.fallback.heroAsset = p.asset
        if (::ultronBadge.isInitialized) {
            ultronBadge.visibility = if (p.id == UltronCore.PERSONA_ID) View.VISIBLE else View.GONE
        }
        avatar.invalidate()
        avatar.reloadStyle()
    }

    private fun applyMoodState(st: EmotionStore.State) {
        avatar.mood = st.mood
        moodTitle.text = moodLabel(st.mood)
        moodSub.text = if (st.bond >= 60) "Sab badhiya" else "Bond ${st.bond}%"
    }

    private fun safeState(): EmotionStore.State = try {
        EmotionStore.state(activity)
    } catch (_: Throwable) {
        EmotionStore.State(EmotionStore.DEFAULT_MOOD, 50, 50, "", 0L)
    }

    private fun moodLabel(mood: String): String = when (mood.lowercase(Locale.getDefault())) {
        "happy", "khush" -> "Khush"
        "excited" -> "Josh"
        "playful" -> "Masti"
        "affectionate" -> "Pyaar ..."
        "sad" -> "Udaas"
        "hurt" -> "Naraz"
        "angry" -> "Gussa"
        "worried" -> "Tension"
        "tired" -> "Thaka"
        "calm" -> "Sukoon"
        else -> mood.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
        }
    }

    private fun applyWeatherFromCache(): Boolean {
        val raw = Prefs.weatherCache(activity)
        if (raw.isBlank()) return false
        return try {
            val obj = JSONObject(raw)
            val text = obj.optString("text")
            val at = obj.optLong("at", 0L)
            if (text.isBlank()) return false
            applyWeather(text)
            val age = System.currentTimeMillis() - at
            age in 0..(20 * 60 * 1000L)
        } catch (_: Throwable) {
            false
        }
    }

    private fun fetchWeather(force: Boolean) {
        if (weatherBusy) return
        val raw = Prefs.weatherCache(activity)
        if (!force && raw.isNotBlank()) {
            try {
                val at = JSONObject(raw).optLong("at", 0L)
                if (at > 0 && System.currentTimeMillis() - at < 15 * 60 * 1000L) return
            } catch (_: Throwable) {
            }
        }
        weatherBusy = true
        Thread {
            val result = try {
                WeatherTool.current("")
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("error", t.message ?: "Weather failed")
            }
            val ok = result.optBoolean("ok", false)
            val text = if (ok) result.optString("result") else ""
            if (ok && text.isNotBlank()) {
                try {
                    Prefs.saveWeatherCache(
                        activity,
                        JSONObject().put("at", System.currentTimeMillis()).put("text", text).toString()
                    )
                } catch (_: Throwable) {
                }
            }
            main.post {
                weatherBusy = false
                if (ok && text.isNotBlank()) {
                    applyWeather(text)
                } else if (!ok) {
                    weatherCity.text = "Internet check karo"
                }
            }
        }.start()
    }

    private fun applyWeather(text: String) {
        try {
            val rawCity = text.substringBefore(":", "Aapka shehar").trim().ifBlank { "Aapka shehar" }
            val city = rawCity.substringBefore(",").trim().ifBlank { rawCity }
            val rest = text.substringAfter(":", text)
            val tempMatch = Regex("(-?\\d+(?:\\.\\d+)?)\\s*°").find(rest)
            val temp = tempMatch?.groupValues?.get(1)?.toDoubleOrNull()
                ?.let { "${it.roundToInt()}°" } ?: "--°"
            weatherTemp.text = temp
            weatherCity.text = city
            val lc = text.lowercase()
            weatherIcon.name = when {
                lc.contains("thunder") || lc.contains("storm") -> "weather_storm"
                lc.contains("snow") || lc.contains("freez") -> "weather_snow"
                lc.contains("rain") || lc.contains("drizzle") || lc.contains("shower") -> "weather_rain"
                lc.contains("fog") || lc.contains("mist") || lc.contains("haze") -> "weather_fog"
                lc.contains("cloud") || lc.contains("overcast") -> "weather_cloud"
                else -> "weather_sun"
            }
        } catch (_: Throwable) {
        }
    }

    private fun dp(value: Int): Int = NovaUi.dp(activity, value)

    // ---------- custom views ----------

    private class HaloDrawable(ctx: Context) : android.graphics.drawable.GradientDrawable() {
        init {
            shape = OVAL
            orientation = Orientation.TOP_BOTTOM
            colors = intArrayOf(
                Color.parseColor("#F4FAFF"),
                Color.parseColor("#D6E9FF"),
                Color.parseColor("#E6F2FF")
            )
            setStroke(NovaUi.dp(ctx, 3.5f), Color.WHITE)
        }
    }

    private class HomeWaveView(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = NovaUi.dp(ctx, 1.35f).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private val path = Path()
        private var phase = 0f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            animator = ValueAnimator.ofFloat(0f, (2f * PI).toFloat()).apply {
                duration = 6500
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val glassMode = Glass.active()
            val start = if (glassMode) Glass.PURPLE else Color.parseColor("#8B5CF6")
            val end = if (glassMode) Glass.CYAN else Color.parseColor("#38BDF8")
            val lines = 9
            val baseTop = h * 0.50f
            val gap = NovaUi.dp(context, 3.1f).toFloat()
            val amp = NovaUi.dp(context, 7.5f).toFloat()
            for (i in 0 until lines) {
                val t = i / (lines - 1f)
                val r = (Color.red(start) * (1f - t) + Color.red(end) * t).toInt()
                val g = (Color.green(start) * (1f - t) + Color.green(end) * t).toInt()
                val b = (Color.blue(start) * (1f - t) + Color.blue(end) * t).toInt()
                paint.color = Color.argb((if (glassMode) 74 - i * 5 else 102 - i * 8).coerceAtLeast(24), r, g, b)
                val baseY = baseTop + i * gap
                val lineAmp = amp * (0.55f + 0.45f * sin(t * PI).toFloat())
                path.reset()
                var x = 0f
                val step = 6f
                var first = true
                while (x <= w) {
                    val u = x / w
                    val envelope = sin((u * PI).toFloat()).coerceAtLeast(0f)
                    val y = baseY + sin(
                        (u * 2.3f * 2f * PI).toFloat() + phase + i * 0.42f
                    ) * lineAmp * (0.25f + 0.75f * envelope)
                    if (first) {
                        path.moveTo(x, y)
                        first = false
                    } else {
                        path.lineTo(x, y)
                    }
                    x += step
                }
                canvas.drawPath(path, paint)
            }
        }
    }
}
