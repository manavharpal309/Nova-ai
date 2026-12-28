package com.nova.live

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class NovaDrawer(
    private val activity: MainActivity,
    parent: FrameLayout,
    private val onAction: (String) -> Unit
) {
    data class Item(val id: String, val label: String, val icon: String, val section: String)

    private class ItemView(
        val root: LinearLayout,
        val icon: NovaIconView,
        val label: TextView
    )

    private val items = listOf(
        Item("home", "Home", "home", "HOME"),
        Item("scan", "Vision Scan", "scan", "HOME"),
        Item("yaadein", "Yaadein", "memory", "HOME"),
        Item("chat", "Chat", "chat", "HOME"),
        Item("history", "History", "history", "KAAM-KAAJ"),
        Item("agent", "Kaam / Agent", "bot", "KAAM-KAAJ"),
        Item("sketch", "Sketch Studio", "sketch", "KAAM-KAAJ"),
        Item("settings", "Settings", "settings", "SYSTEM"),
        Item("accessibility", "Accessibility", "accessibility", "SYSTEM"),
        Item("notifications", "Notification Access", "bell", "SYSTEM"),
        Item("diag", "Health Check", "info", "SYSTEM"),
        Item("about", "About Nova", "sparkles", "AUR"),
        Item("help", "Tips & Help", "bolt", "AUR")
    )

    private val host: FrameLayout = FrameLayout(activity).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        visibility = View.GONE
        isClickable = true
        clipChildren = false
        clipToPadding = false
    }
    private val scrim: View = View(activity).apply {
        setBackgroundColor(Color.parseColor("#5C0B1B3A"))
        alpha = 0f
        setOnClickListener { close() }
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }
    private val panelWidth = (activity.resources.displayMetrics.widthPixels * 0.79f)
        .toInt()
        .coerceAtLeast(NovaUi.dp(activity, 272))
        .coerceAtMost(NovaUi.dp(activity, 326))
    private val panel: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            panelWidth,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.START
        )
        background = panelBg()
        elevation = NovaUi.dp(activity, 18).toFloat()
        clipToPadding = false
        translationX = -panelWidth.toFloat()
    }
    private val listBox: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(2), dp(14), dp(10))
    }
    private var search: EditText? = null
    private var selectedId = "home"
    private val itemViews = HashMap<String, ItemView>()
    private var filter = ""
    private var closing = false

    var isOpen: Boolean = false
        private set

    init {
        host.addView(scrim)
        host.addView(panel)
        buildPanel()
        parent.addView(host)
    }

    private fun panelBg(): GradientDrawable {
        val r = dp(26).toFloat()
        val glass = Glass.active()
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            colors = if (glass) {
                intArrayOf(Color.parseColor("#1A2F86"), Color.parseColor("#0C1650"), Color.parseColor("#060A22"))
            } else {
                intArrayOf(Color.parseColor("#F7FBFF"), Color.parseColor("#E8F2FF"))
            }
            cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            if (glass) {
                setStroke(dp(1).coerceAtLeast(1), Color.argb(90, 190, 225, 255))
            }
        }
    }

    private fun buildPanel() {
        // header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(18), dp(16), dp(10))
        }
        val appIcon = ImageView(activity).apply {
            background = if (Glass.active()) Glass.soft(activity, 14f)
            else NovaUi.rounded(activity, Color.WHITE, 14f, Clay.withAlpha(NovaUi.blue, 30), 1f)
            clipToOutline = true
            setPadding(dp(5), dp(5), dp(5), dp(5))
            scaleType = ImageView.ScaleType.FIT_CENTER
            try {
                setImageDrawable(activity.packageManager.getApplicationIcon(activity.packageName))
            } catch (_: Throwable) {
            }
        }
        header.addView(appIcon, LinearLayout.LayoutParams(dp(46), dp(46)))
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), 0, 0, 0)
        }
        titleCol.addView(TextView(activity).apply {
            text = if (Glass.active()) "Nova" else "Nova AI"
            setTextColor(NovaUi.text)
            textSize = 21f
            typeface = NovaUi.inter(activity, 700)
            includeFontPadding = false
        })
        titleCol.addView(TextView(activity).apply {
            text = "by MANAV"
            setTextColor(NovaUi.subtext)
            textSize = 11.5f
            typeface = NovaUi.inter(activity, 500)
            setPadding(0, dp(2), 0, 0)
            includeFontPadding = false
        })
        header.addView(titleCol)
        panel.addView(header)

        // search
        val searchBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            background = if (Glass.active()) Glass.soft(activity, 20f)
            else NovaUi.rounded(activity, Color.parseColor("#DEEAFA"), 20f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(42)
            ).apply {
                leftMargin = dp(16)
                rightMargin = dp(16)
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
        }
        searchBox.addView(NovaIconView(activity).apply {
            name = "search"
            tint = if (Glass.active()) Color.parseColor("#BFD4FF") else Color.parseColor("#5B6F8E")
        }, LinearLayout.LayoutParams(dp(18), dp(18)))
        val searchInput = EditText(activity).apply {
            hint = "Settings me dhundo"
            setHintTextColor(if (Glass.active()) Color.parseColor("#9FB0DE") else Color.parseColor("#7E90AC"))
            setTextColor(NovaUi.text)
            textSize = 13.5f
            typeface = NovaUi.inter(activity, 500)
            background = null
            isSingleLine = true
            setPadding(dp(8), 0, dp(4), 0)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString()?.trim()?.lowercase().orEmpty()
                    if (q != filter) {
                        filter = q
                        rebuildList()
                    }
                }
            })
        }
        searchInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                try {
                    val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                        as? android.view.inputmethod.InputMethodManager
                    imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
                } catch (_: Throwable) {
                }
            }
        }
        searchBox.addView(searchInput)
        search = searchInput
        panel.addView(searchBox)

        // scroll list
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        scroll.addView(listBox, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        panel.addView(scroll)

        // footer
        panel.addView(TextView(activity).apply {
            text = "Nova v${versionName()}  •  MANAV"
            setTextColor(if (Glass.active()) Color.parseColor("#8FA6DC") else Color.parseColor("#7B8CA6"))
            textSize = 11.5f
            typeface = NovaUi.inter(activity, 500)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(16))
        })

        rebuildList()
    }

    private fun rebuildList() {
        listBox.removeAllViews()
        itemViews.clear()
        val q = filter
        val shown = if (q.isBlank()) items else items.filter {
            it.label.lowercase().contains(q) || it.section.lowercase().contains(q)
        }
        if (shown.isEmpty()) {
            listBox.addView(TextView(activity).apply {
                text = "Kuch nahi mila\n\"$q\" ke liye koi option nahi"
                setTextColor(NovaUi.subtext)
                textSize = 13f
                typeface = NovaUi.inter(activity, 500)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(36), dp(10), dp(20))
                setLineSpacing(dp(4).toFloat(), 1f)
            })
            return
        }
        var lastSection = ""
        for (item in shown) {
            if (item.section != lastSection) {
                lastSection = item.section
                listBox.addView(sectionLabel(item.section))
            }
            val row = buildItem(item)
            listBox.addView(row.root, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { bottomMargin = dp(8) })
            itemViews[item.id] = row
            paintItem(row, item.id == selectedId)
        }
    }

    private fun sectionLabel(text: String): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(if (Glass.active()) Color.parseColor("#9FB8E8") else Color.parseColor("#64748B"))
        textSize = 10.5f
        typeface = NovaUi.inter(activity, 700)
        letterSpacing = 0.12f
        setPadding(dp(4), dp(10), dp(4), dp(6))
    }

    private fun buildItem(item: Item): ItemView {
        val icon = NovaIconView(activity).apply {
            name = item.icon
            tint = NovaUi.blue
        }
        val label = TextView(activity).apply {
            text = item.label
            setTextColor(NovaUi.text)
            textSize = 14.5f
            typeface = NovaUi.inter(activity, 600)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val chevron = NovaIconView(activity).apply {
            name = "chevron"
            tint = if (Glass.active()) Color.parseColor("#9FB8E8") else Color.parseColor("#9AA9BF")
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(10), 0)
            clipToOutline = true
            setOnClickListener {
                selectedId = item.id
                refreshSelection()
                close()
                onAction(item.id)
            }
        }
        root.addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)))
        root.addView(label)
        root.addView(chevron, LinearLayout.LayoutParams(dp(16), dp(16)))
        return ItemView(root, icon, label)
    }

    private fun paintItem(row: ItemView, selected: Boolean) {
        if (selected) {
            row.root.background = NovaUi.ripple(
                activity,
                if (Glass.active()) {
                    NovaUi.gradient(
                        activity,
                        intArrayOf(
                            Color.parseColor("#22C8F5"),
                            Color.parseColor("#356DFF"),
                            Color.parseColor("#7B4BD8")
                        ),
                        18f
                    )
                } else {
                    NovaUi.gradient(
                        activity,
                        intArrayOf(Color.parseColor("#60A5FA"), Color.parseColor("#2563EB")),
                        18f
                    )
                },
                Clay.withAlpha(Color.WHITE, 70)
            )
            row.icon.tint = Color.WHITE
            row.label.setTextColor(Color.WHITE)
            row.label.typeface = NovaUi.inter(activity, 700)
            row.root.elevation = dp(3).toFloat()
        } else {
            row.root.background = NovaUi.ripple(
                activity,
                if (Glass.active()) Glass.soft(activity, 18f, ripple = false)
                else NovaUi.rounded(activity, Color.WHITE, 18f, Color.parseColor("#E3ECF9"), 1f)
            )
            row.icon.tint = if (Glass.active()) Color.parseColor("#7FE3FF") else NovaUi.blue
            row.label.setTextColor(if (Glass.active()) Color.parseColor("#EAF3FF") else NovaUi.text)
            row.label.typeface = NovaUi.inter(activity, 600)
            row.root.elevation = NovaUi.dp(activity, if (Glass.active()) 2.5f else 1.5f).toFloat()
        }
    }

    private fun refreshSelection() {
        itemViews.forEach { (id, view) -> paintItem(view, id == selectedId) }
    }

    fun setActiveTab(tab: Int) {
        val id = when (tab) {
            0 -> "home"
            1 -> "scan"
            3 -> "yaadein"
            4 -> "chat"
            else -> return
        }
        if (selectedId != id) {
            selectedId = id
            refreshSelection()
        }
    }

    fun open() {
        if (isOpen) return
        isOpen = true
        closing = false
        host.visibility = View.VISIBLE
        scrim.animate().cancel()
        panel.animate().cancel()
        scrim.alpha = 0f
        panel.translationX = -panelWidth.toFloat()
        scrim.animate().alpha(1f).setDuration(200).start()
        panel.animate()
            .translationX(0f)
            .setDuration(260)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    fun close() {
        if (!isOpen || closing) return
        closing = true
        isOpen = false
        try {
            val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager
            search?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }
        } catch (_: Throwable) {
        }
        scrim.animate().cancel()
        panel.animate().cancel()
        scrim.animate().alpha(0f).setDuration(180).start()
        panel.animate()
            .translationX(-panelWidth.toFloat())
            .setDuration(220)
            .setInterpolator(DecelerateInterpolator(1.4f))
            .withEndAction {
                if (!isOpen) {
                    host.visibility = View.GONE
                    closing = false
                }
            }
            .start()
    }

    private fun versionName(): String = try {
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "?"
    } catch (_: Throwable) {
        "?"
    }

    private fun dp(value: Int): Int = NovaUi.dp(activity, value)
}
