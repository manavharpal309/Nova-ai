package com.nova.live

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

interface SettingsHost {
    fun settingsRecreate()
    fun settingsOpenFullLegacy()
    fun settingsOpenApp(pkg: String, label: String)
    fun settingsOpenDiag()
    fun settingsRequestCallRole()
    fun settingsOpenHistory()
    fun settingsOpenAgent()
    fun settingsOpenOnboarding()
    fun settingsPermission(kind: String)
    fun settingsReloadAvatar()
    fun settingsToast(msg: String)
}

class SettingsUi(private val activity: MainActivity, private val host: SettingsHost) {

    private fun dp(v: Int): Int = NovaUi.dp(activity, v)

    private data class Category(
        val key: String,
        val title: String,
        val desc: String,
        val icon: String,
        val tint: Int
    )

    private val categoryStyle: Map<String, Pair<String, Int>> = mapOf(
        "themes" to ("palette" to NovaUi.violet),
        "call" to ("phone" to NovaUi.blue),
        "assistant" to ("bot" to NovaUi.green),
        "voice" to ("volume" to NovaUi.sky),
        "agent" to ("bot" to NovaUi.violet),
        "kaam" to ("bolt" to NovaUi.amber),
        "social" to ("globe" to NovaUi.pink),
        "connectors" to ("key" to NovaUi.sky),
        "advanced" to ("settings" to NovaUi.violet),
        "safety" to ("shield" to NovaUi.green)
    )

    private val categories = SettingsSearchCore.sections.map { section ->
        val style = categoryStyle[section.key]
        Category(
            section.key,
            section.title,
            section.desc,
            style?.first ?: "settings",
            style?.second ?: NovaUi.violet
        )
    }

    private var lastSearchQuery: String = ""

    fun mainPage(
        onBack: () -> Unit,
        onCategory: (String) -> Unit,
        onSearchResult: (String, String?) -> Unit = { key, _ -> onCategory(key) }
    ): View {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(4), dp(18), dp(24))
        }

        // profile card
        val profile = NovaUi.clayCard(activity, 26f).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val glassHero = Glass.active()
        val miniPersona = Prefs.persona(activity)
        val mini = AnimeAvatarView(activity).apply {
            persona = miniPersona.id
            if (glassHero) {
                heroAsset = miniPersona.asset
                layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
            } else {
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            }
            setPaused(true)
        }
        profile.addView(mini)
        val profileTextBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        profileTextBox.addView(TextView(activity).apply {
            text = "Nova AI"
            setTextColor(NovaUi.text)
            textSize = 19f
            typeface = NovaUi.inter(activity, 700)
        })
        profileTextBox.addView(TextView(activity).apply {
            text = "Personal AI Assistant · v${versionLabel()}"
            setTextColor(NovaUi.subtext)
            textSize = 12f
            typeface = NovaUi.inter(activity, 400)
            setPadding(0, dp(2), 0, 0)
        })
        profile.addView(profileTextBox)
        profile.addView(NovaIconView(activity).apply {
            name = "sparkles"
            tint = NovaUi.accent
        }, LinearLayout.LayoutParams(dp(24), dp(24)))
        content.addView(profile)

        content.addView(NovaUi.sectionTitle(activity, "Settings"))

        val catList = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val resultsBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val searchField = EditText(activity).apply {
            hint = "Settings search karo… (theme, voice, paisa, alarm)"
            setHintTextColor(NovaUi.subtext)
            setTextColor(NovaUi.text)
            textSize = 14f
            typeface = NovaUi.inter(activity, 400)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setSingleLine(true)
            background = null
            setPadding(dp(10), dp(11), dp(6), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val clearBtn = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            visibility = View.GONE
            setOnClickListener { searchField.setText("") }
        }
        clearBtn.addView(NovaIconView(activity).apply {
            name = "close"
            tint = NovaUi.subtext
        }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        val searchBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NovaUi.rounded(activity, NovaUi.field, 20f, NovaUi.stroke, 1f)
            setPadding(dp(12), dp(2), dp(6), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }
        searchBox.addView(NovaIconView(activity).apply {
            name = "search"
            tint = NovaUi.subtext
        }, LinearLayout.LayoutParams(dp(18), dp(18)))
        searchBox.addView(searchField)
        searchBox.addView(clearBtn)
        content.addView(searchBox)
        content.addView(catList)
        content.addView(resultsBox)

        for (cat in categories) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(12), dp(12))
                background = NovaUi.ripple(activity, NovaUi.cardBg(activity, 22f))
                elevation = NovaUi.dp(activity, 1.5f).toFloat()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(9) }
                setOnClickListener { onCategory(cat.key) }
            }
            val iconBox = FrameLayout(activity).apply {
                background = NovaUi.rounded(activity, Clay.withAlpha(cat.tint, 24), 16f)
            }
            iconBox.addView(NovaIconView(activity).apply {
                name = cat.icon
                tint = cat.tint
            }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            row.addView(iconBox, LinearLayout.LayoutParams(dp(44), dp(44)))
            val textBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(6), 0)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textBox.addView(TextView(activity).apply {
                text = cat.title
                setTextColor(NovaUi.text)
                textSize = 15f
                typeface = NovaUi.inter(activity, 600)
            })
            textBox.addView(TextView(activity).apply {
                text = cat.desc
                setTextColor(NovaUi.subtext)
                textSize = 11.5f
                typeface = NovaUi.inter(activity, 400)
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(textBox)
            row.addView(NovaIconView(activity).apply {
                name = "chevron"
                tint = Clay.withAlpha(NovaUi.subtext, 160)
            }, LinearLayout.LayoutParams(dp(18), dp(18)))
            catList.addView(row)
        }

        fun openHit(hit: SettingsSearchCore.Hit) {
            hideKeyboard(searchField)
            val entry = hit.entry
            if (entry == null) {
                hit.section?.key?.let { onCategory(it) }
                return
            }
            if (entry.categoryKey == SettingsSearchCore.LEGACY) {
                host.settingsOpenFullLegacy()
            } else {
                onSearchResult(entry.categoryKey, entry.title)
            }
        }

        fun render(raw: String) {
            lastSearchQuery = raw
            val query = raw.trim()
            clearBtn.visibility = if (raw.isEmpty()) View.GONE else View.VISIBLE
            if (query.isEmpty()) {
                catList.visibility = View.VISIBLE
                resultsBox.visibility = View.GONE
                resultsBox.removeAllViews()
                return
            }
            catList.visibility = View.GONE
            resultsBox.visibility = View.VISIBLE
            resultsBox.removeAllViews()
            val hits = SettingsSearchCore.search(query)
            if (hits.isEmpty()) {
                val empty = card(8)
                empty.addView(textTitle("Koi setting nahi mili"))
                empty.addView(textDesc("\"$query\" se koi setting match nahi hui. Aise try karo: theme, voice, noise, wake word, paisa, termux."))
                resultsBox.addView(empty)
                return
            }
            resultsBox.addView(TextView(activity).apply {
                text = if (hits.size == 1) "1 setting mili" else "${hits.size} settings mili"
                setTextColor(NovaUi.subtext)
                textSize = 11.5f
                typeface = NovaUi.inter(activity, 600)
                letterSpacing = 0.06f
                setPadding(dp(4), dp(4), 0, dp(6))
            })
            for (hit in hits) {
                resultsBox.addView(searchResultRow(hit) { openHit(hit) })
            }
        }

        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                render(s?.toString().orEmpty())
            }
        })
        if (lastSearchQuery.isNotBlank()) {
            searchField.setText(lastSearchQuery)
            searchField.setSelection(searchField.text.length)
        } else {
            render("")
        }

        return shell("Settings", "Nova ko apne jaisa banao", onBack, content, scroll = false)
    }

    fun categoryPage(key: String, onBack: () -> Unit, focus: String? = null): View {
        val content = when (key) {
            "themes" -> themesContent()
            "call" -> callContent()
            "assistant" -> assistantContent()
            "voice" -> voiceContent()
            "agent" -> agentContent()
            "kaam" -> kaamContent()
            "social" -> socialContent()
            "connectors" -> connectorsContent()
            "advanced" -> advancedContent()
            "safety" -> safetyContent()
            else -> LinearLayout(activity)
        }
        val title = categories.firstOrNull { it.key == key }?.title ?: "Settings"
        val page = shell(title, null, onBack, content, scroll = true)
        if (!focus.isNullOrBlank()) applyFocus(page, content, focus)
        return page
    }

    // ---------- shell & helpers ----------

    private fun shell(title: String, subtitle: String?, onBack: () -> Unit, content: View, scroll: Boolean): View {
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        header.addView(NovaUi.iconButton(activity, "back", 40, NovaUi.text, NovaUi.card) { onBack() })
        val titleBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBox.addView(TextView(activity).apply {
            text = title
            setTextColor(NovaUi.text)
            textSize = 20f
            typeface = NovaUi.inter(activity, 700)
            includeFontPadding = false
        })
        if (subtitle != null) {
            titleBox.addView(TextView(activity).apply {
                text = subtitle
                setTextColor(NovaUi.subtext)
                textSize = 12f
                typeface = NovaUi.inter(activity, 400)
                setPadding(0, dp(2), 0, 0)
            })
        }
        header.addView(titleBox)
        page.addView(header)
        if (scroll) {
            val sv = ScrollView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
                isVerticalScrollBarEnabled = false
                clipToPadding = false
            }
            sv.addView(content)
            page.addView(sv)
        } else {
            val sv = ScrollView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
                isVerticalScrollBarEnabled = false
                clipToPadding = false
            }
            sv.addView(content)
            page.addView(sv)
        }
        return page
    }

    private fun box(): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(4), dp(18), dp(28))
    }

    private fun card(top: Int = 0): LinearLayout = NovaUi.clayCard(activity, 22f).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(13), dp(16), dp(13))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(top) }
    }

    private fun textTitle(text: String, size: Float = 14.5f): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(NovaUi.text)
        textSize = size
        typeface = NovaUi.inter(activity, 600)
    }

    private fun textDesc(text: String): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(NovaUi.subtext)
        textSize = 12f
        typeface = NovaUi.inter(activity, 400)
        setLineSpacing(dp(2).toFloat(), 1f)
        setPadding(0, dp(2), 0, 0)
    }

    private fun infoCard(intro: String, body: String? = null) {
        // no-op placeholder to keep API symmetrical
    }

    private fun versionLabel(): String = try {
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        val code = if (android.os.Build.VERSION.SDK_INT >= 28) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        "${info.versionName ?: "?"} ($code)"
    } catch (_: Throwable) {
        "?"
    }

    private fun sectionLabel(text: String): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(NovaUi.subtext)
        textSize = 11.5f
        typeface = NovaUi.inter(activity, 600)
        letterSpacing = 0.08f
        setPadding(dp(4), dp(14), 0, dp(6))
    }

    private fun toggle(
        title: String,
        desc: String,
        key: String,
        default: Boolean,
        onChange: ((Boolean) -> Unit)? = null
    ): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val tb = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tb.addView(textTitle(title))
        tb.addView(textDesc(desc))
        row.addView(tb)
        val sw = Switch(activity).apply {
            isChecked = Prefs.get(activity).getBoolean(key, default)
            buttonTintList = android.content.res.ColorStateList.valueOf(NovaUi.accent)
            setOnCheckedChangeListener { _, value ->
                Prefs.get(activity).edit().putBoolean(key, value).apply()
                onChange?.invoke(value)
            }
        }
        row.addView(sw)
        return row
    }

    private fun actionRow(icon: String, tint: Int, title: String, desc: String, onClick: () -> Unit): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
            setOnClickListener { onClick() }
        }
        val iconBox = FrameLayout(activity).apply {
            background = NovaUi.rounded(activity, Clay.withAlpha(tint, 24), 14f)
        }
        iconBox.addView(NovaIconView(activity).apply {
            name = icon
            this.tint = tint
        }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        row.addView(iconBox, LinearLayout.LayoutParams(dp(38), dp(38)))
        val tb = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tb.addView(textTitle(title, 14f))
        tb.addView(textDesc(desc))
        row.addView(tb)
        row.addView(NovaIconView(activity).apply {
            this.name = "chevron"
            this.tint = Clay.withAlpha(NovaUi.subtext, 150)
        }, LinearLayout.LayoutParams(dp(16), dp(16)))
        return row
    }

    private fun searchResultRow(hit: SettingsSearchCore.Hit, onClick: () -> Unit): View {
        val entry = hit.entry
        val key = hit.key
        val cat = categories.firstOrNull { it.key == key }
        val legacy = entry?.categoryKey == SettingsSearchCore.LEGACY
        val icon = if (legacy) "settings" else (cat?.icon ?: if (hit.isSection) "settings" else "search")
        val tint = if (legacy) NovaUi.violet else (cat?.tint ?: NovaUi.accent)
        val label = when {
            hit.isSection -> "SECTION"
            legacy -> "FULL SETTINGS"
            else -> SettingsSearchCore.categoryTitle(key).uppercase(Locale.ROOT)
        }
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(10), dp(11))
            background = NovaUi.ripple(activity, NovaUi.cardBg(activity, 18f))
            elevation = NovaUi.dp(activity, 1f).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) }
            setOnClickListener { onClick() }
        }
        val iconBox = FrameLayout(activity).apply {
            background = NovaUi.rounded(activity, Clay.withAlpha(tint, 24), 13f)
        }
        iconBox.addView(NovaIconView(activity).apply {
            name = icon
            this.tint = tint
        }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        row.addView(iconBox, LinearLayout.LayoutParams(dp(38), dp(38)))
        val textBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textBox.addView(TextView(activity).apply {
            text = label
            setTextColor(tint)
            textSize = 9.5f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = 0.08f
        })
        textBox.addView(TextView(activity).apply {
            text = hit.title
            setTextColor(NovaUi.text)
            textSize = 14.5f
            typeface = NovaUi.inter(activity, 600)
            setPadding(0, dp(1), 0, 0)
        })
        textBox.addView(TextView(activity).apply {
            text = hit.desc
            setTextColor(NovaUi.subtext)
            textSize = 11.5f
            typeface = NovaUi.inter(activity, 400)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(textBox)
        row.addView(NovaIconView(activity).apply {
            name = "chevron"
            this.tint = Clay.withAlpha(NovaUi.subtext, 150)
        }, LinearLayout.LayoutParams(dp(16), dp(16)))
        return row
    }

    private fun hideKeyboard(view: View) {
        try {
            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
        } catch (_: Throwable) {
        }
        view.clearFocus()
    }

    private fun applyFocus(page: View, content: View, focus: String) {
        val scroll = ((page as? ViewGroup)?.let { vg ->
            (0 until vg.childCount).map { vg.getChildAt(it) }.firstOrNull { it is ScrollView }
        } as? ScrollView) ?: return
        val target = findTitleView(content, focus) ?: return
        scroll.post {
            try {
                target.requestRectangleOnScreen(
                    android.graphics.Rect(0, 0, target.width.coerceAtLeast(1), target.height.coerceAtLeast(1)),
                    true
                )
            } catch (_: Throwable) {
            }
            highlightView(target)
        }
    }

    private fun findTitleView(root: View, title: String): TextView? {
        val want = title.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        var found: TextView? = null
        var partial: TextView? = null
        fun walk(v: View) {
            if (found != null) return
            if (v is TextView) {
                val text = v.text?.toString().orEmpty()
                    .lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
                if (text == want && v.visibility == View.VISIBLE) {
                    found = v
                    return
                }
                if (partial == null && text.isNotEmpty() && v.visibility == View.VISIBLE &&
                    (text.startsWith(want) || text.contains(want))
                ) {
                    partial = v
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i))
                    if (found != null) return
                }
            }
        }
        walk(root)
        return found ?: partial
    }

    private fun highlightView(v: TextView) {
        val origBg = v.background
        val l = v.paddingLeft
        val t = v.paddingTop
        val r = v.paddingRight
        val b = v.paddingBottom
        val origColor = v.currentTextColor
        try {
            v.background = NovaUi.rounded(activity, Clay.withAlpha(NovaUi.accent, 56), 12f)
            v.setPadding(dp(8), dp(4), dp(8), dp(4))
            v.setTextColor(NovaUi.text)
        } catch (_: Throwable) {
        }
        v.postDelayed({
            try {
                v.background = origBg
                v.setPadding(l, t, r, b)
                v.setTextColor(origColor)
            } catch (_: Throwable) {
            }
        }, 2200)
    }

    private fun selectableChips(
        options: List<Pair<String, String>>,
        selectedId: () -> String,
        onSelect: (String) -> Unit
    ): HorizontalScrollView {
        val hsv = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hsv.addView(row)
        val chips = mutableListOf<Pair<String, TextView>>()
        fun refresh() {
            for ((id, chip) in chips) {
                val sel = id == selectedId()
                chip.setTextColor(if (sel) Color.WHITE else NovaUi.text)
                chip.background = NovaUi.ripple(
                    activity,
                    if (sel) NovaUi.primaryGradient(activity, 20f)
                    else NovaUi.rounded(activity, NovaUi.card, 20f, NovaUi.stroke, 1f)
                )
            }
        }
        for ((id, label) in options) {
            val chip = TextView(activity).apply {
                text = label
                textSize = 12.5f
                typeface = NovaUi.inter(activity, 600)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener {
                    onSelect(id)
                    refresh()
                }
            }
            chips.add(id to chip)
            row.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) })
        }
        refresh()
        return hsv
    }

    private fun saveTheme(themeId: String) {
        Theme.save(activity, themeId, Theme.surface.id, Theme.font.id, Theme.orbPalette.id, Theme.orbStyle.id)
        host.settingsToast("Theme apply ho gaya")
        host.settingsRecreate()
    }

    private fun keyField(hint: String, existing: String): EditText = EditText(activity).apply {
        this.hint = if (existing.isBlank()) hint else "Set hai (…${existing.takeLast(4)}) — naya paste karo"
        setHintTextColor(NovaUi.subtext)
        setTextColor(NovaUi.text)
        textSize = 13.5f
        typeface = NovaUi.inter(activity, 400)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        setSingleLine(true)
        setPadding(dp(14), dp(11), dp(14), dp(11))
        background = NovaUi.rounded(activity, NovaUi.field, 18f, NovaUi.stroke, 1f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    private fun plainField(hint: String, existing: String, number: Boolean = false): EditText = EditText(activity).apply {
        this.hint = hint
        setText(existing)
        setHintTextColor(NovaUi.subtext)
        setTextColor(NovaUi.text)
        textSize = 13.5f
        typeface = NovaUi.inter(activity, 400)
        inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
        setSingleLine(true)
        setPadding(dp(14), dp(11), dp(14), dp(11))
        background = NovaUi.rounded(activity, NovaUi.field, 18f, NovaUi.stroke, 1f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    private fun multiField(hint: String, existing: String, minLines: Int = 4): EditText = EditText(activity).apply {
        this.hint = hint
        setText(existing)
        setHintTextColor(NovaUi.subtext)
        setTextColor(NovaUi.text)
        textSize = 12.5f
        typeface = NovaUi.inter(activity, 400)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        gravity = Gravity.TOP or Gravity.START
        setPadding(dp(14), dp(11), dp(14), dp(11))
        background = NovaUi.rounded(activity, NovaUi.field, 18f, NovaUi.stroke, 1f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
        this.minLines = minLines
    }

    private fun saveButton(label: String, onClick: () -> Unit): View =
        NovaUi.primaryButton(activity, label, onClick, 44).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(10) }
        }

    // ---------- Themes Studio ----------

    private fun themesContent(): LinearLayout {
        val box = box()
        var outfit = Prefs.avatarOutfit(activity)
        var hair = Prefs.avatarHair(activity)
        var eyes = Prefs.avatarEyes(activity)
        var bg = Prefs.avatarBg(activity)

        val previewCard = card(6).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val glassPreview = Glass.active()
        val previewPersona = Prefs.persona(activity)
        val preview = AnimeAvatarView(activity).apply {
            persona = previewPersona.id
            if (glassPreview) {
                heroAsset = previewPersona.asset
                layoutParams = LinearLayout.LayoutParams(dp(200), dp(330)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(2)
                }
            } else {
                layoutParams = LinearLayout.LayoutParams(dp(160), dp(160)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                setPaused(true)
            }
        }
        previewCard.addView(TextView(activity).apply {
            text = if (previewPersona.id == UltronCore.PERSONA_ID) "ULTRON · CORE"
            else if (glassPreview) "NOVA · GLASS AVATAR" else "AVATAR PREVIEW"
            setTextColor(NovaUi.accent)
            textSize = 10.5f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = 0.08f
        })
        previewCard.addView(preview)
        val previewLabel = TextView(activity).apply {
            text = "${previewPersona.name} · ${previewPersona.tagline}"
            setTextColor(NovaUi.subtext)
            textSize = 12f
            typeface = NovaUi.inter(activity, 400)
            gravity = Gravity.CENTER
        }
        previewCard.addView(previewLabel)
        box.addView(previewCard)

        val personaCard = card(12)
        personaCard.addView(textTitle("Persona"))
        personaCard.addView(textDesc("Nova ka andaaz, avatar look aur default voice — turant switch karo."))
        personaCard.addView(selectableChips(
            Prefs.PERSONAS.map { it.id to it.name },
            { Prefs.persona(activity).id },
            { id ->
                val p = Prefs.setPersona(activity, id)
                preview.persona = p.id
                if (glassPreview) preview.heroAsset = p.asset
                previewLabel.text = "${p.name} · ${p.tagline}"
                host.settingsReloadAvatar()
                host.settingsToast("${p.name} mode on · voice ${p.voice}")
            }
        ))
        box.addView(personaCard)

        fun applyAvatar() {
            Prefs.setAvatarStyle(activity, outfit, hair, eyes, bg)
            preview.reloadStyle()
            host.settingsReloadAvatar()
        }

        val avatarCard = card(12)
        if (glassPreview) {
            avatarCard.addView(textDesc("Glass theme me realistic hero avatar active hai. Outfit, hair, eyes aur background light themes me lagte hain."))
        }
        avatarCard.addView(textTitle("Outfit").apply { if (glassPreview) setPadding(0, dp(10), 0, 0) })
        avatarCard.addView(selectableChips(
            AnimeAvatarView.OUTFITS, { outfit }, { outfit = it; applyAvatar() }
        ))
        avatarCard.addView(textTitle("Hair").apply { setPadding(0, dp(12), 0, 0) })
        avatarCard.addView(selectableChips(
            AnimeAvatarView.HAIRS, { hair }, { hair = it; applyAvatar() }
        ))
        avatarCard.addView(textTitle("Eyes").apply { setPadding(0, dp(12), 0, 0) })
        avatarCard.addView(selectableChips(
            AnimeAvatarView.EYES, { eyes }, { eyes = it; applyAvatar() }
        ))
        avatarCard.addView(textTitle("Background").apply { setPadding(0, dp(12), 0, 0) })
        avatarCard.addView(selectableChips(
            AnimeAvatarView.BGS, { bg }, { bg = it; applyAvatar() }
        ))
        box.addView(avatarCard)

        val themeCard = card(12)
        themeCard.addView(textTitle("App Theme"))
        themeCard.addView(textDesc("Light soft themes ya dark themes — jo pasand ho."))
        themeCard.addView(selectableChips(
            Theme.THEMES.map { it.id to it.label },
            { Theme.palette.id },
            { saveTheme(it) }
        ))
        box.addView(themeCard)

        val surfaceCard = card(12)
        surfaceCard.addView(textTitle("Surface Style"))
        surfaceCard.addView(selectableChips(
            SurfaceStyle.values().map { it.id to it.label },
            { Theme.surface.id },
            { id ->
                Theme.save(activity, Theme.palette.id, id, Theme.font.id, Theme.orbPalette.id, Theme.orbStyle.id)
                host.settingsToast("Surface: $id")
                host.settingsRecreate()
            }
        ))
        box.addView(surfaceCard)

        val fontCard = card(12)
        fontCard.addView(textTitle("Font"))
        fontCard.addView(selectableChips(
            FontStyle.values().map { it.id to it.label },
            { Theme.font.id },
            { id ->
                Theme.save(activity, Theme.palette.id, Theme.surface.id, id, Theme.orbPalette.id, Theme.orbStyle.id)
                host.settingsToast("Font apply ho gaya")
                host.settingsRecreate()
            }
        ))
        box.addView(fontCard)
        return box
    }

    // ---------- AI Call Assistant ----------

    private fun callContent(): LinearLayout {
        val box = box()
        val info = card(6)
        info.addView(textTitle("AI Call Assistant"))
        info.addView(textDesc("Nova unknown aur spam calls ko screen karti hai, local spam list + telemarketing prefix + repeat-call patterns se pehchanti hai aur log rakhti hai. Spam auto-reject optional hai (default OFF)."))
        box.addView(info)

        val toggles = card(12)
        toggles.addView(toggle(
            "Call screening on rakho",
            "Nova calls screen kare jab Call Screening role mila ho.",
            Prefs.KEY_CALL_ASSISTANT, true
        ))
        toggles.addView(NovaUi.hRule(activity))
        toggles.addView(toggle(
            "Spam calls flag karo",
            "Unknown/spam jaise numbers ko Nova spam mark karegi.",
            Prefs.KEY_CALL_SCREEN_SPAM, true
        ))
        toggles.addView(NovaUi.hRule(activity))
        toggles.addView(toggle(
            "Unknown numbers screen karo",
            "Jo contact me nahi hai unhe bhi screen karo.",
            Prefs.KEY_CALL_SCREEN_UNKNOWN, false
        ))
        toggles.addView(NovaUi.hRule(activity))
        toggles.addView(toggle(
            "Spam calls auto-reject karo",
            "Spam-marked ya spam list wale calls Nova reject kar degi. Default OFF.",
            Prefs.KEY_CALL_BLOCK_SPAM, false
        ))
        box.addView(toggles)

        val roleCard = card(12)
        roleCard.addView(textTitle("Call Screening Role"))
        roleCard.addView(textDesc("Android me Nova ko Call Screening app banao taaki calls screen ho sake."))
        roleCard.addView(NovaUi.primaryButton(activity, "Call Screening set karo", { host.settingsRequestCallRole() }, 44).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(10) }
        })
        box.addView(roleCard)

        val logCard = card(12)
        logCard.addView(textTitle("Screened Calls"))
        val entries = try {
            val arr = JSONArray(Prefs.callsLog(activity))
            val list = mutableListOf<org.json.JSONObject>()
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
            list.reversed().take(12)
        } catch (_: Throwable) {
            emptyList()
        }
        if (entries.isEmpty()) {
            logCard.addView(textDesc("Abhi koi call screen nahi hui. Jab call aayegi, uska record yahan dikhega.").apply {
                setPadding(0, dp(8), 0, dp(2))
            })
        } else {
            val fmt = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())
            for (e in entries) {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(9), 0, dp(9))
                }
                val top = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(NovaIconView(activity).apply {
                    name = "phone"
                    tint = if (e.optString("verdict") == "spam") NovaUi.danger else NovaUi.green
                }, LinearLayout.LayoutParams(dp(16), dp(16)))
                top.addView(TextView(activity).apply {
                    text = "  " + e.optString("number", "Unknown")
                    setTextColor(NovaUi.text)
                    textSize = 13.5f
                    typeface = NovaUi.inter(activity, 600)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                top.addView(TextView(activity).apply {
                    text = fmt.format(Date(e.optLong("at", System.currentTimeMillis())))
                    setTextColor(NovaUi.subtext)
                    textSize = 10.5f
                    typeface = NovaUi.inter(activity, 400)
                })
                row.addView(top)
                row.addView(TextView(activity).apply {
                    text = (e.optString("verdict").ifBlank { "unknown" }).replaceFirstChar { it.uppercase() } +
                        " · " + e.optString("action", "allowed")
                    setTextColor(NovaUi.subtext)
                    textSize = 11.5f
                    typeface = NovaUi.inter(activity, 400)
                    setPadding(dp(22), dp(2), 0, 0)
                })
                logCard.addView(row)
            }
        }
        box.addView(logCard)
        return box
    }

    // ---------- Assistant ----------

    private fun assistantContent(): LinearLayout {
        val box = box()
        val info = card(6)
        info.addView(textTitle("Sub-agents"))
        info.addView(textDesc("Nova Gemini (live voice, vision) aur fallback providers (extra Gemini keys, DeepSeek agent, OpenRouter free) use kar sakti hai. Agent tasks me DeepSeek pehle try hota hai, normal chat/vision me Gemini. Ek provider ka quota khatam ho to agla automatically try hota hai. Usage & Cost Guard paid providers ko daily token budget ke andar rakhta hai. Keys sirf phone ke secret store me rehti hain."))
        box.addView(info)

        val gemini = card(12)
        gemini.addView(textTitle("Gemini API Key"))
        gemini.addView(textDesc("Live voice, screen vision, weather aur camera analysis ke liye zaroori."))
        val geminiField = keyField("AIza… Gemini API key paste karo", Prefs.apiKey(activity))
        gemini.addView(geminiField)
        val geminiBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        geminiBtns.addView(NovaUi.primaryButton(activity, "Save key", {
            val v = geminiField.text.toString().trim()
            if (v.isBlank()) {
                host.settingsToast("Key paste karo pehle")
            } else {
                Prefs.saveSecret(activity, Prefs.KEY_API, v)
                geminiField.setText("")
                geminiField.hint = "Set hai (…${v.takeLast(4)}) — naya paste karo"
                host.settingsToast("Gemini key save ho gayi")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        geminiBtns.addView(NovaUi.softButton(activity, "Clear", NovaUi.danger, {
            Prefs.saveSecret(activity, Prefs.KEY_API, "")
            geminiField.hint = "AIza… Gemini API key paste karo"
            host.settingsToast("Gemini key hata di")
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        gemini.addView(geminiBtns)

        val extraField = EditText(activity).apply {
            val existing = Prefs.extraGeminiKeys(activity)
            hint = if (existing.isEmpty()) "Extra Gemini keys (optional) — har key nayi line ya comma se" else "Set hain (${existing.size} extra keys) — naye paste karo"
            setHintTextColor(NovaUi.subtext)
            setTextColor(NovaUi.text)
            textSize = 13.5f
            typeface = NovaUi.inter(activity, 400)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = NovaUi.rounded(activity, NovaUi.field, 18f, NovaUi.stroke, 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            minLines = 2
        }
        gemini.addView(extraField)
        val extraBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        extraBtns.addView(NovaUi.primaryButton(activity, "Save extra keys", {
            val v = extraField.text.toString().trim()
            if (v.isBlank()) {
                host.settingsToast("Keys paste karo pehle")
            } else {
                Prefs.saveExtraGeminiKeys(activity, v)
                extraField.setText("")
                extraField.hint = "Set hain (${Prefs.extraGeminiKeys(activity).size} extra keys) — naye paste karo"
                host.settingsToast("Extra Gemini keys save ho gayi")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        extraBtns.addView(NovaUi.softButton(activity, "Clear", NovaUi.danger, {
            Prefs.saveExtraGeminiKeys(activity, "")
            extraField.hint = "Extra Gemini keys (optional) — har key nayi line ya comma se"
            host.settingsToast("Extra Gemini keys hata di")
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        gemini.addView(extraBtns)
        box.addView(gemini)

        val deepseek = card(12)
        deepseek.addView(textTitle("DeepSeek API Key"))
        deepseek.addView(textDesc("Optional — DeepSeek sub-agent on karne ke liye."))
        deepseek.addView(toggle(
            "DeepSeek sub-agent on",
            "Complex reasoning aur coding tasks DeepSeek ko diye jayenge.",
            Prefs.KEY_DEEPSEEK_ENABLED, true
        ))
        val dsField = keyField("sk-… DeepSeek API key paste karo", Prefs.deepseekKey(activity))
        deepseek.addView(dsField)
        val dsBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        dsBtns.addView(NovaUi.primaryButton(activity, "Save key", {
            val v = dsField.text.toString().trim()
            if (v.isBlank()) {
                host.settingsToast("Key paste karo pehle")
            } else {
                Prefs.saveDeepseekKey(activity, v)
                dsField.setText("")
                dsField.hint = "Set hai (…${v.takeLast(4)}) — naya paste karo"
                host.settingsToast("DeepSeek key save ho gayi")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        dsBtns.addView(NovaUi.softButton(activity, "Clear", NovaUi.danger, {
            Prefs.saveDeepseekKey(activity, "")
            dsField.hint = "sk-… DeepSeek API key paste karo"
            host.settingsToast("DeepSeek key hata di")
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        deepseek.addView(dsBtns)
        box.addView(deepseek)

        val openrouter = card(12)
        openrouter.addView(textTitle("OpenRouter Fallback (free models)"))
        openrouter.addView(textDesc("Gemini quota khatam hone par Nova OpenRouter ke free models use karegi. openrouter.ai par free API key banao."))
        openrouter.addView(toggle(
            "OpenRouter fallback on",
            "Agent, sub-agents aur swarm/council text tasks OpenRouter pe fallback karenge.",
            Prefs.KEY_OPENROUTER_ENABLED, true
        ))
        val orKeyField = keyField("sk-or-… OpenRouter API key paste karo", Prefs.openrouterKey(activity))
        openrouter.addView(orKeyField)
        val orModelField = plainField("Model ID (default openrouter/free)", Prefs.openrouterModel(activity))
        openrouter.addView(orModelField)
        val orBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        orBtns.addView(NovaUi.primaryButton(activity, "Save", {
            val v = orKeyField.text.toString().trim()
            val model = orModelField.text.toString().trim()
            if (v.isBlank() && Prefs.openrouterKey(activity).isBlank()) {
                host.settingsToast("Key paste karo pehle")
            } else {
                if (v.isNotBlank()) {
                    Prefs.saveOpenrouterKey(activity, v)
                    orKeyField.setText("")
                    orKeyField.hint = "Set hai (…${v.takeLast(4)}) — naya paste karo"
                }
                Prefs.saveOpenrouterModel(activity, model)
                orModelField.setText(Prefs.openrouterModel(activity))
                host.settingsToast("OpenRouter settings save ho gayi")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        orBtns.addView(NovaUi.softButton(activity, "Clear key", NovaUi.danger, {
            Prefs.saveOpenrouterKey(activity, "")
            orKeyField.hint = "sk-or-… OpenRouter API key paste karo"
            host.settingsToast("OpenRouter key hata di")
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        openrouter.addView(orBtns)
        box.addView(openrouter)

        val usageCard = card(12)
        usageCard.addView(textTitle("API Usage & Cost Guard"))
        usageCard.addView(textDesc("Nova ke LLM calls ka local hisaab — provider-wise requests, tokens aur failures. Data sirf is phone par rehta hai."))
        usageCard.addView(toggle(
            "Free models only",
            "DeepSeek aur paid OpenRouter band — sirf Gemini aur free OpenRouter models use honge.",
            Prefs.KEY_LLM_FREE_ONLY, false
        ))
        val budgetField = plainField(
            "Daily paid token budget (0 = unlimited)",
            Prefs.llmDailyTokenBudget(activity).toString(),
            number = true
        )
        usageCard.addView(budgetField)
        val usageText = textDesc(UsageStats.summary(activity))
        val budgetBtn = NovaUi.softButton(activity, "Save budget", NovaUi.accent, {
            val parsed = budgetField.text.toString().trim().toIntOrNull()
            if (parsed == null || parsed < 0) {
                host.settingsToast("Sahi number daalo (0 = unlimited)")
            } else {
                Prefs.saveLlmDailyTokenBudget(activity, parsed)
                budgetField.setText(Prefs.llmDailyTokenBudget(activity).toString())
                usageText.text = UsageStats.summary(activity)
                host.settingsToast("Daily paid token budget save ho gaya")
            }
        }, 44)
        usageCard.addView(budgetBtn)
        usageCard.addView(usageText)
        val usageBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        usageBtns.addView(NovaUi.softButton(activity, "Refresh", NovaUi.accent, {
            usageText.text = UsageStats.summary(activity)
            host.settingsToast("Usage refresh ho gaya")
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        usageBtns.addView(NovaUi.softButton(activity, "Reset stats", NovaUi.danger, {
            UsageStats.reset(activity)
            usageText.text = UsageStats.summary(activity)
            host.settingsToast("Usage stats reset ho gaye")
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        usageCard.addView(usageBtns)
        box.addView(usageCard)

        val imageCard = card(12)
        imageCard.addView(textTitle("Image Generation"))
        imageCard.addView(textDesc("generate_image tool se Nova Pictures/Nova me image banakar save karti hai. Pehle Gemini image model try hota hai (Gemini key se), fail hone par Pollinations free fallback use hota hai. Aspect: square, landscape, portrait ya wide."))
        box.addView(imageCard)

        val customCard = card(12)
        customCard.addView(textTitle("Custom Tools & MCP"))
        customCard.addView(textDesc("Custom HTTP tools (custom_ prefix) aur MCP servers (Streamable HTTP) add karo. Format:\nHTTP: [{\"name\":\"crypto\",\"description\":\"...\",\"method\":\"GET\",\"url\":\"https://api.../{{coin}}\",\"headers\":{}, \"params\":{\"coin\":{\"type\":\"STRING\",\"description\":\"coin id\",\"required\":true}}, \"body\":\"\"}]\nMCP: [{\"name\":\"weather\",\"url\":\"https://.../mcp\",\"headers\":{}, \"enabled\":true}]"))
        val customStatus = textDesc("Abhi: " + CustomTools.statusText(activity))
        customCard.addView(customStatus)
        val customField = multiField("Custom HTTP tools JSON", CustomTools.rawCustomTools(activity), 5)
        customCard.addView(customField)
        val saveCustomBtn = NovaUi.primaryButton(activity, "Save custom tools", {
            val err = CustomTools.saveCustomTools(activity, customField.text.toString())
            if (err != null) {
                host.settingsToast(err)
            } else {
                customStatus.text = "Abhi: " + CustomTools.statusText(activity)
                host.settingsToast("Custom tools save ho gaye")
            }
        }, 44)
        saveCustomBtn.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(44)
        ).apply { topMargin = dp(10) }
        customCard.addView(saveCustomBtn)
        val mcpField = multiField("MCP servers JSON", CustomTools.rawMcpServers(activity), 4)
        customCard.addView(mcpField)
        val mcpBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val saveMcpBtn = NovaUi.primaryButton(activity, "Save MCP", {
            val err = CustomTools.saveMcpServers(activity, mcpField.text.toString())
            if (err != null) {
                host.settingsToast(err)
            } else {
                customStatus.text = "Abhi: " + CustomTools.statusText(activity)
                host.settingsToast("MCP servers save ho gaye — ab Sync dabao")
            }
        }, 44)
        mcpBtns.addView(saveMcpBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        lateinit var syncMcpBtn: TextView
        syncMcpBtn = NovaUi.softButton(activity, "Sync MCP", NovaUi.accent, {
            syncMcpBtn.isEnabled = false
            customStatus.text = "Sync ho raha hai…"
            Thread {
                val result = CustomTools.syncMcp(activity)
                activity.runOnUiThread {
                    syncMcpBtn.isEnabled = true
                    customStatus.text = "Abhi: " + CustomTools.statusText(activity)
                    host.settingsToast(result)
                }
            }.start()
        }, 44)
        mcpBtns.addView(syncMcpBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        customCard.addView(mcpBtns)
        box.addView(customCard)

        val advanced = card(12)
        advanced.addView(textTitle("Aur options"))
        advanced.addView(textDesc("Model, wake word, noise aur baaki assistant settings original panel me hain."))
        advanced.addView(NovaUi.softButton(activity, "Poori assistant settings kholo", NovaUi.accent, {
            host.settingsOpenFullLegacy()
        }, 44).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(10) }
        })
        box.addView(advanced)
        return box
    }

    // ---------- Voice & Noise Guard ----------

    private fun voiceContent(): LinearLayout {
        val box = box()
        val guard = card(6)
        guard.addView(textTitle("Noise Guard"))
        guard.addView(textDesc("Background shor kam karke Nova ki sunne ki accuracy badhao."))
        guard.addView(toggle(
            "Noise Guard on",
            "Voice sunte waqt noise filter karega.",
            Prefs.KEY_NOISE_GUARD, true
        ))
        box.addView(guard)

        val voice = card(12)
        voice.addView(textTitle("Voice & Wake"))
        voice.addView(textDesc("Voice aur bhasha original panel me set karo. Neeche custom wake word aur sensitivity choose karo."))
        box.addView(voice)

        val wake = card(12)
        wake.addView(textTitle("Custom Wake Word"))
        wake.addView(textDesc("Nova ko kis naam se bulaoge usi par jag jayegi. Default \"Nova\". \"Hey Nova\" aur \"Hey Ultron\" dono bol sakte ho. Wake word ab phone par hi local offline model se chalta hai — pehli baar ~41 MB model download hoga, uske baad bina internet ke aur bina mic on/off flicker ke sunta rahega."))
        val wakeField = plainField("Wake word, e.g. Nova ya Jadoo", Prefs.wakeWord(activity))
        wake.addView(wakeField)
        wake.addView(textTitle("Wake Sensitivity").apply { setPadding(0, dp(12), 0, 0) })
        var sensitivity = Prefs.wakeSensitivity(activity)
        wake.addView(selectableChips(
            listOf("0" to "Low", "1" to "Normal", "2" to "High"),
            { sensitivity.toString() },
            { sensitivity = it.toIntOrNull() ?: 1 }
        ))
        wake.addView(toggle(
            "Wake battery saver on",
            "Lambe silence me wake decoder pause karke battery bachao — accuracy same rehti hai.",
            Prefs.KEY_WAKE_BATTERY_SAVER,
            true
        ) { if (NovaWakeService.running) NovaWakeService.restart(activity) })
        wake.addView(toggle(
            "Sirf owner ki awaaz par wake",
            "Doosre logon ki awaaz par Nova wake nahi hogi. Voice Guardian me apni awaaz ke 3-5 samples save hone chahiye; bina samples ke ye setting kaam nahi karegi.",
            Prefs.KEY_WAKE_OWNER_ONLY,
            true
        ) { if (NovaWakeService.running) NovaWakeService.restart(activity) })
        wake.addView(toggle(
            "Media chalte waqt wake pause",
            "YouTube, video ya gaana chalte waqt wake word sunna pause rehta hai — 1.2 second silence ke baad wapas chalu.",
            Prefs.KEY_WAKE_MEDIA_GUARD,
            true
        ) { if (NovaWakeService.running) NovaWakeService.restart(activity) })
        wake.addView(toggle(
            "Edge RGB light",
            "Nova khulne par display ke charo taraf RGB light dikhegi. \"Hey Nova\" bolne par violet aur \"Hey Ultron\" bolne par crimson flash hoga; baaki time ye hidden rehti hai. Display over other apps permission chahiye.",
            Prefs.KEY_WAKE_ORB,
            true
        ) {
            NovaWakeService.refreshOrb(activity)
            activity.refreshWakeEdge()
        })
        wake.addView(saveButton("Wake word save karo") {
            val word = wakeField.text.toString().trim().ifEmpty { "Nova" }.take(30)
            Prefs.get(activity).edit()
                .putString(Prefs.KEY_WAKE_WORD, word)
                .putInt(Prefs.KEY_WAKE_SENSITIVITY, sensitivity.coerceIn(0, 2))
                .apply()
            wakeField.setText(word)
            if (NovaWakeService.running) NovaWakeService.restart(activity)
            host.settingsToast("Wake word \"$word\" save ho gaya")
        })
        box.addView(wake)

        val actions = card(12)
        actions.addView(actionRow("volume", NovaUi.sky, "Voice settings", "Voice aur language chuno", {
            host.settingsOpenFullLegacy()
        }))
        actions.addView(NovaUi.hRule(activity))
        actions.addView(actionRow("mic", NovaUi.violet, "Wake word settings", "Nova ko bulaane par sunna shuru kare", {
            host.settingsOpenFullLegacy()
        }))
        actions.addView(NovaUi.hRule(activity))
        actions.addView(actionRow("mic", NovaUi.green, "Mic permission", "Voice aur wake word sunne ke liye", {
            host.settingsPermission("mic")
        }))
        actions.addView(NovaUi.hRule(activity))
        actions.addView(actionRow("bell", NovaUi.amber, "Notification access", "Nova notifications sun sake", {
            host.settingsPermission("notifications")
        }))
        box.addView(actions)
        return box
    }

    // ---------- Kaam aur Messages ----------

    private fun kaamContent(): LinearLayout {
        val box = box()
        val info = card(6)
        info.addView(textTitle("Permissions & Kaam"))
        info.addView(textDesc("Har feature ke liye zaroori permission alag section me hai. Tap karke allow karo — jo on hai wahi Nova use karegi."))
        box.addView(info)

        box.addView(sectionLabel("MESSAGES & CALLS"))
        val msg = card(0)
        msg.addView(actionRow("send", NovaUi.blue, "SMS read", "read_sms — recent SMS aur OTP padhna", {
            host.settingsPermission("sms_read")
        }))
        msg.addView(NovaUi.hRule(activity))
        msg.addView(actionRow("phone", NovaUi.green, "Phone, SMS & Call answer", "call, call uthana, send_sms aur WhatsApp message ke liye", {
            host.settingsPermission("phone")
        }))
        msg.addView(NovaUi.hRule(activity))
        msg.addView(actionRow("history", NovaUi.amber, "Call log", "call_log — recent aur missed calls dekho", {
            host.settingsPermission("call_log")
        }))
        box.addView(msg)

        box.addView(sectionLabel("CONTACTS"))
        val contacts = card(0)
        contacts.addView(actionRow("user", NovaUi.green, "Contacts padho", "contacts — naam, number, email search karo", {
            host.settingsPermission("contacts")
        }))
        contacts.addView(NovaUi.hRule(activity))
        contacts.addView(actionRow("plus", NovaUi.blue, "Contact save karo", "add_contact — naya contact save karna", {
            host.settingsPermission("write_contacts")
        }))
        box.addView(contacts)

        box.addView(sectionLabel("LOCATION, CAMERA & MEDIA"))
        val loc = card(0)
        loc.addView(actionRow("globe", NovaUi.sky, "Location", "location — current GPS address aur coordinates", {
            host.settingsPermission("location")
        }))
        loc.addView(NovaUi.hRule(activity))
        loc.addView(actionRow("camera", NovaUi.green, "Camera", "take_photo, vision aur scan_qr", {
            host.settingsPermission("camera")
        }))
        loc.addView(NovaUi.hRule(activity))
        loc.addView(actionRow("scan", NovaUi.violet, "Document scanner", "doc_scan — multi-page scan, OCR aur PDF (Downloads/Nova)", {
            activity.startActivity(android.content.Intent(activity, DocScannerActivity::class.java))
        }))
        loc.addView(NovaUi.hRule(activity))
        loc.addView(actionRow("search", NovaUi.pink, "Photos & Media", "media_gallery — latest photos/videos dhoondo", {
            host.settingsPermission("media")
        }))
        box.addView(loc)

        box.addView(sectionLabel("SCREEN & USAGE"))
        val screen = card(0)
        screen.addView(actionRow("history", NovaUi.accent, "Usage access", "screen_time — aaj ka app usage / screen time", {
            host.settingsPermission("usage")
        }))
        screen.addView(NovaUi.hRule(activity))
        screen.addView(actionRow("accessibility", NovaUi.violet, "Accessibility service", "Screen padhna aur tap/swipe karna", {
            host.settingsPermission("accessibility")
        }))
        box.addView(screen)

        box.addView(sectionLabel("PHONE AUTOMATION"))
        val automation = card(0)
        automation.addView(actionRow("accessibility", NovaUi.violet, "Accessibility service", "clipboard history, macros, screen read/tap", {
            host.settingsPermission("accessibility")
        }))
        automation.addView(NovaUi.hRule(activity))
        automation.addView(actionRow("download", NovaUi.sky, "Files access", "file_manager, pdf_image_toolkit — shared storage", {
            host.settingsPermission("files")
        }))
        automation.addView(NovaUi.hRule(activity))
        automation.addView(actionRow("phone", NovaUi.amber, "Display over other apps", "floating_bubble — draggable Nova bubble", {
            host.settingsPermission("overlay")
        }))
        automation.addView(NovaUi.hRule(activity))
        automation.addView(actionRow("chat", NovaUi.green, "Floating bubble", if (FloatingBubbleService.running) "ON hai — tap karke band karo" else "OFF hai — tap karke on karo", {
            val res = FloatingBubble.command(
                activity,
                JSONObject().put("action", if (FloatingBubbleService.running) "off" else "on")
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }))
        automation.addView(NovaUi.hRule(activity))
        automation.addView(actionRow("clip", NovaUi.accent, "Clipboard history", "clipboard_ai — copied text, search aur AI actions", {
            val res = ClipboardAiTool.command(activity, JSONObject().put("action", "status"))
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }))
        automation.addView(textDesc("Phone Automation tools: clipboard_ai, macro_recorder, file_manager, pdf_image_toolkit, screen_recorder, screenshot_ai, focus_automation, floating_bubble aur share_inbox. DND aur brightness ke liye SYSTEM & NOTIFICATIONS section dekho.").apply {
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(automation)

        box.addView(sectionLabel("SYSTEM & NOTIFICATIONS"))
        val system = card(0)
        system.addView(actionRow("bell", NovaUi.blue, "Notification access", "Notifications padh ke reply kar sake", {
            host.settingsPermission("notifications")
        }))
        system.addView(NovaUi.hRule(activity))
        system.addView(actionRow("bell", NovaUi.amber, "Notification permission", "Nova ke apne alerts dikhane ke liye", {
            host.settingsPermission("notif_perm")
        }))
        system.addView(NovaUi.hRule(activity))
        system.addView(actionRow("settings", NovaUi.sky, "Modify system settings", "Brightness aur system settings badalna", {
            host.settingsPermission("write_settings")
        }))
        system.addView(NovaUi.hRule(activity))
        system.addView(actionRow("moon", NovaUi.violet, "Do Not Disturb access", "Ringer mode silent/vibrate/normal", {
            host.settingsPermission("dnd")
        }))
        system.addView(NovaUi.hRule(activity))
        system.addView(actionRow("bolt", NovaUi.pink, "Battery optimization", "Background me Nova band na ho", {
            host.settingsPermission("battery")
        }))
        box.addView(system)

        box.addView(sectionLabel("FILES, HEALTH & MONEY"))
        val extras = card(0)
        extras.addView(actionRow("download", NovaUi.sky, "Files access", "read_file, list_files — PDF, docs, images padhna", {
            host.settingsPermission("files")
        }))
        extras.addView(NovaUi.hRule(activity))
        extras.addView(actionRow("heart", NovaUi.pink, "Health Connect", "health_data — steps, sleep, heart rate, workouts", {
            host.settingsPermission("health")
        }))
        extras.addView(NovaUi.hRule(activity))
        extras.addView(actionRow("memory", NovaUi.green, "Expense tracker (SMS scan)", "expenses — bank/UPI SMS se kharch track karo", {
            host.settingsPermission("sms_read")
        }))
        extras.addView(textDesc("Expense ka monthly budget 'Connectors & Sync' section me set hota hai.").apply {
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(extras)

        box.addView(sectionLabel("CALENDAR & ALARMS"))
        val cal = card(0)
        cal.addView(actionRow("calendar", NovaUi.green, "Calendar", "Events padhna aur add karna", {
            host.settingsPermission("calendar")
        }))
        cal.addView(textDesc("alarms_manage aur reminders_manage ke liye alag permission nahi chahiye.").apply {
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(cal)

        box.addView(sectionLabel("TERMUX & AGENT"))
        val term = card(0)
        term.addView(actionRow("bolt", NovaUi.amber, "Termux permission", "APK build, shell commands aur OpenCode agent", {
            host.settingsPermission("termux")
        }))
        term.addView(textDesc("OpenCode model aur agent features 'Agent & Termux' section me hain.").apply {
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(term)

        box.addView(sectionLabel("SHORTCUTS"))
        val shortcuts = card(0)
        shortcuts.addView(actionRow("history", NovaUi.accent, "History", "Pichhli baatein dekho", {
            host.settingsOpenHistory()
        }))
        shortcuts.addView(NovaUi.hRule(activity))
        shortcuts.addView(actionRow("bot", NovaUi.green, "Agent / Tasks", "Chal rahe aur seekhe hue kaam", {
            host.settingsOpenAgent()
        }))
        box.addView(shortcuts)
        return box
    }

    // ---------- Agent & Termux ----------

    private fun agentContent(): LinearLayout {
        val box = box()
        val info = card(6)
        info.addView(textTitle("Agent & Termux"))
        info.addView(textDesc("Nova Termux me shell commands chala sakti hai, OpenCode coding agent se code likh sakti hai aur autonomous agent tasks phone par khud complete kar sakti hai."))
        box.addView(info)

        val installed = TermuxTool.isInstalled(activity)
        val allowed = TermuxTool.hasPermission(activity)

        box.addView(sectionLabel("TERMUX BRIDGE"))
        val termux = card(0)
        termux.addView(textTitle(if (installed && allowed) "Termux ready hai" else "Termux setup baaki hai"))
        termux.addView(textDesc(when {
            !installed -> "Termux app installed nahi hai. Pehle Termux install karo, phir yahan permission do."
            !allowed -> "Termux installed hai, par Nova ko RUN_COMMAND permission nahi mili."
            else -> "Termux installed hai aur RUN_COMMAND permission on hai. termux_run, build_apk aur opencode kaam karenge. Long jobs ke logs, stop aur restart ke liye Nova se bolo: \"job logs dikhao\", \"job stop karo\" ya \"job restart karo\"."
        }))
        termux.addView(actionRow("bolt", NovaUi.amber, "Termux permission", "Nova ko Termux me commands chalane do (RUN_COMMAND)", {
            host.settingsPermission("termux")
        }))
        termux.addView(NovaUi.hRule(activity))
        termux.addView(actionRow("settings", NovaUi.sky, "Termux app kholo", "allow-external-apps on hai ya nahi check karo", {
            if (!installed) host.settingsToast("Pehle Termux install karo") else host.settingsOpenApp("com.termux", "Termux")
        }))
        box.addView(termux)

        box.addView(sectionLabel("OPENCODE CODING AGENT"))
        val opencode = card(0)
        opencode.addView(textTitle("OpenCode model"))
        opencode.addView(textDesc("Free opencode model chuno — tap karte hi save ho jata hai. Nova chat me bolo \"OpenCode se ye kaam karo\" to yahi model use hoga."))
        val modelField = EditText(activity).apply {
            hint = Prefs.DEFAULT_OPENCODE_MODEL
            setText(Prefs.opencodeModel(activity))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setHintTextColor(NovaUi.subtext)
            setTextColor(NovaUi.text)
            textSize = 13.5f
            typeface = NovaUi.inter(activity, 400)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = NovaUi.rounded(activity, NovaUi.field, 18f, NovaUi.stroke, 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        opencode.addView(textDesc("FREE MODELS — tap = instant save").apply {
            setPadding(0, dp(10), 0, 0)
        })
        opencode.addView(selectableChips(
            Prefs.OPENCODE_FREE_MODELS.map { it to it.removePrefix("opencode/").removeSuffix("-free") },
            selectedId = { Prefs.opencodeModel(activity) },
            onSelect = { id ->
                Prefs.get(activity).edit().putString(Prefs.KEY_OPENCODE_MODEL, id).apply()
                modelField.setText(id)
                host.settingsToast("Model set: " + id.removePrefix("opencode/"))
            }
        ))
        opencode.addView(textDesc("CUSTOM MODEL").apply {
            setPadding(0, dp(10), 0, 0)
        })
        opencode.addView(modelField)
        opencode.addView(NovaUi.primaryButton(activity, "Save model", {
            val value = modelField.text.toString().trim().ifEmpty { Prefs.DEFAULT_OPENCODE_MODEL }
            Prefs.get(activity).edit().putString(Prefs.KEY_OPENCODE_MODEL, value).apply()
            modelField.setText(value)
            host.settingsToast("OpenCode model save ho gaya")
        }, 44).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(10) }
        })
        opencode.addView(textDesc("All " + Prefs.OPENCODE_FREE_MODELS.size + " free models: " + Prefs.OPENCODE_FREE_MODELS.joinToString(", ") { it.removePrefix("opencode/") } + ". Zero cost, no paid plan.").apply {
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(opencode)

        box.addView(sectionLabel("AGENT FEATURES"))
        val features = card(0)
        features.addView(actionRow("bot", NovaUi.violet, "Agent / Tasks", "agent_task, agent_control aur saved checkpoints", {
            host.settingsOpenAgent()
        }))
        features.addView(NovaUi.hRule(activity))
        features.addView(actionRow("settings", NovaUi.sky, "Agent limits & rules", "Max steps, time budget, verification aur tool policy", {
            host.settingsOpenFullLegacy()
        }))
        features.addView(textDesc("• opencode — coding agent (file edit, build, test)\n• build_apk — Nova APK build\n• termux_run — Termux shell commands\n• agent_task — long autonomous tasks\n• swarm / council — parallel sub-agents\n• schedule_agent / trigger_agent — timed aur event tasks").apply {
            setPadding(0, dp(10), 0, 0)
        })
        box.addView(features)
        return box
    }

    // ---------- Social & Connectors ----------

    private fun socialContent(): LinearLayout {
        val box = box()
        val info = card(6)
        info.addView(textTitle("Social & Connectors"))
        info.addView(textDesc("Apps seedhe kholo ya Nova se bolo — \"YouTube kholo\", \"music chalao\". Unified connectors jald aa rahe hain."))
        box.addView(info)

        val apps = listOf(
            Triple("WhatsApp", "com.whatsapp", NovaUi.green),
            Triple("YouTube", "com.google.android.youtube", Color.parseColor("#FF0033")),
            Triple("Instagram", "com.instagram.android", Color.parseColor("#E1306C")),
            Triple("Gmail", "com.google.android.gm", Color.parseColor("#EA4335")),
            Triple("Google Maps", "com.google.android.apps.maps", NovaUi.blue),
            Triple("Spotify", "com.spotify.music", Color.parseColor("#1DB954"))
        )
        val appsCard = card(12)
        for ((i, app) in apps.withIndex()) {
            if (i > 0) appsCard.addView(NovaUi.hRule(activity))
            val initial = app.first.take(1)
            val badge = TextView(activity).apply {
                text = initial
                setTextColor(Color.WHITE)
                textSize = 15f
                typeface = NovaUi.inter(activity, 700)
                gravity = Gravity.CENTER
                background = NovaUi.rounded(activity, app.third, 14f)
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(9), 0, dp(9))
                addView(badge)
                val tb = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(6), 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                tb.addView(textTitle(app.first, 14f))
                tb.addView(textDesc(if (isInstalled(app.second)) "Installed · tap karke kholo" else "Installed nahi hai"))
                addView(tb)
                addView(NovaIconView(activity).apply {
                    name = "chevron"
                    tint = Clay.withAlpha(NovaUi.subtext, 150)
                }, LinearLayout.LayoutParams(dp(16), dp(16)))
                setOnClickListener { host.settingsOpenApp(app.second, app.first) }
            }
            appsCard.addView(row)
        }
        box.addView(appsCard)
        return box
    }

    // ---------- Connectors & Sync ----------

    private fun connectorsContent(): LinearLayout {
        val box = box()
        val info = card(6)
        info.addView(textTitle("Connectors & Sync"))
        info.addView(textDesc("Email, ghar ke smart devices, PC aur cloud backup ko Nova se jodo. Passwords aur tokens encrypted secret store me rehte hain."))
        box.addView(info)

        val emailCard = card(12)
        emailCard.addView(textTitle("Email Inbox (IMAP + SMTP)"))
        emailCard.addView(textDesc("Gmail ke liye 2-Step Verification on karke App Password banao aur yahan daalo (normal password kaam nahi karta). Nova inbox padh aur mail bhej sakti hai."))
        val emailAddr = plainField("Email address, e.g. you@gmail.com", Prefs.emailAddress(activity))
        emailAddr.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val emailPass = keyField("App Password paste karo", Prefs.emailPassword(activity))
        val imapField = plainField("IMAP host", Prefs.emailImapHost(activity))
        val smtpField = plainField("SMTP host", Prefs.emailSmtpHost(activity))
        emailCard.addView(emailAddr)
        emailCard.addView(emailPass)
        emailCard.addView(imapField)
        emailCard.addView(smtpField)
        emailCard.addView(saveButton("Email settings save karo") {
            val address = emailAddr.text.toString().trim()
            val pass = emailPass.text.toString().trim()
            val imap = imapField.text.toString().trim().ifEmpty { "imap.gmail.com" }
            val smtp = smtpField.text.toString().trim().ifEmpty { "smtp.gmail.com" }
            if (address.isEmpty() || !address.contains("@")) {
                host.settingsToast("Valid email address bharo")
            } else {
                Prefs.get(activity).edit()
                    .putString(Prefs.KEY_EMAIL_ADDRESS, address)
                    .putString(Prefs.KEY_EMAIL_IMAP_HOST, imap)
                    .putString(Prefs.KEY_EMAIL_SMTP_HOST, smtp)
                    .apply()
                if (pass.isNotEmpty()) Prefs.saveSecret(activity, Prefs.KEY_EMAIL_PASSWORD, pass)
                emailPass.setText("")
                imapField.setText(imap)
                smtpField.setText(smtp)
                host.settingsToast(
                    "Email save ho gaya" + if (Prefs.emailPassword(activity).isEmpty()) " — App Password bhi daalo" else ""
                )
            }
        })
        emailCard.addView(textDesc("App Password khali chhodoge to purana password waisa hi rahega. Test ke liye Nova se bolo: \"email status check karo\".").apply {
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(emailCard)

        val haCard = card(12)
        haCard.addView(textTitle("Smart Home (Home Assistant)"))
        haCard.addView(textDesc("Home Assistant ka URL (e.g. http://192.168.1.10:8123) aur long-lived access token daalo. Nova lights, AC aur switches on/off kar sakti hai."))
        val haUrlField = plainField("Home Assistant URL", Prefs.haUrl(activity))
        haUrlField.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val haTokenField = keyField("Long-lived access token", Prefs.haToken(activity))
        haCard.addView(haUrlField)
        haCard.addView(haTokenField)
        haCard.addView(saveButton("Smart Home save karo") {
            val url = haUrlField.text.toString().trim().trimEnd('/')
            val token = haTokenField.text.toString().trim()
            if (url.isEmpty() || !url.startsWith("http")) {
                host.settingsToast("http:// wala valid URL daalo")
            } else if (token.isEmpty() && Prefs.haToken(activity).isEmpty()) {
                host.settingsToast("Access token daalo")
            } else {
                Prefs.get(activity).edit().putString(Prefs.KEY_HA_URL, url).apply()
                if (token.isNotEmpty()) Prefs.saveSecret(activity, Prefs.KEY_HA_TOKEN, token)
                haTokenField.setText("")
                haTokenField.hint = "Set hai — naya paste karo"
                haUrlField.setText(url)
                host.settingsToast("Smart Home save ho gaya")
            }
        })
        box.addView(haCard)

        val pcCard = card(12)
        pcCard.addView(textTitle("PC Control (SSH / SCP / ADB)"))
        pcCard.addView(textDesc("PC/Laptop ka host/IP, username aur port daalo. Password optional hai — Termux me sshpass chahiye; warna PC par SSH key setup karo. ADB commands bina config ke chalte hain."))
        val pcHostField = plainField("PC host/IP, e.g. 192.168.1.20", Prefs.pcHost(activity))
        val pcUserField = plainField("PC username", Prefs.pcUser(activity))
        val pcPortField = plainField("SSH port (default 22)", Prefs.pcPort(activity).toString(), number = true)
        val pcPassField = keyField("PC password (optional)", Prefs.pcPassword(activity))
        pcCard.addView(pcHostField)
        pcCard.addView(pcUserField)
        pcCard.addView(pcPortField)
        pcCard.addView(pcPassField)
        pcCard.addView(saveButton("PC Control save karo") {
            val pcHostValue = pcHostField.text.toString().trim()
            val user = pcUserField.text.toString().trim()
            val port = pcPortField.text.toString().trim().toIntOrNull() ?: 22
            val pass = pcPassField.text.toString()
            if (port !in 1..65535) {
                host.settingsToast("Port 1 se 65535 ke beech hona chahiye")
            } else {
                Prefs.get(activity).edit()
                    .putString(Prefs.KEY_PC_HOST, pcHostValue)
                    .putString(Prefs.KEY_PC_USER, user)
                    .putInt(Prefs.KEY_PC_PORT, port)
                    .apply()
                if (pass.isNotEmpty()) Prefs.saveSecret(activity, Prefs.KEY_PC_PASSWORD, pass)
                pcPassField.setText("")
                pcPortField.setText(port.toString())
                host.settingsToast("PC Control save ho gaya")
            }
        })
        box.addView(pcCard)

        val syncCard = card(12)
        syncCard.addView(textTitle("Cloud Sync (WebDAV Backup)"))
        syncCard.addView(textDesc("Yaadein, notes, expenses aur settings ka encrypted backup. Sync Passphrase zaroori hai — isi se backup encrypt/decrypt hota hai, bhoolna mat. WebDAV URL optional hai (local backup Downloads/Nova me bhi banta hai)."))
        val davUrlField = plainField("WebDAV URL, e.g. https://dav.example.com/nova", Prefs.webdavUrl(activity))
        davUrlField.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val davUserField = plainField("WebDAV username", Prefs.webdavUser(activity))
        val davPassField = keyField("WebDAV password", Prefs.webdavPassword(activity))
        val syncPassField = keyField("Sync Passphrase (encryption)", Prefs.syncPassphrase(activity))
        syncCard.addView(davUrlField)
        syncCard.addView(davUserField)
        syncCard.addView(davPassField)
        syncCard.addView(syncPassField)
        syncCard.addView(saveButton("Cloud Sync save karo") {
            val url = davUrlField.text.toString().trim().trimEnd('/')
            val user = davUserField.text.toString().trim()
            val davPass = davPassField.text.toString()
            val syncPass = syncPassField.text.toString()
            Prefs.get(activity).edit()
                .putString(Prefs.KEY_WEBDAV_URL, url)
                .putString(Prefs.KEY_WEBDAV_USER, user)
                .apply()
            if (davPass.isNotEmpty()) Prefs.saveSecret(activity, Prefs.KEY_WEBDAV_PASSWORD, davPass)
            if (syncPass.isNotEmpty()) Prefs.saveSecret(activity, Prefs.KEY_SYNC_PASSPHRASE, syncPass)
            davUrlField.setText(url)
            davPassField.setText("")
            syncPassField.setText("")
            host.settingsToast("Cloud Sync save ho gaya")
        })
        syncCard.addView(textDesc("Nova se bolo: \"meri yaadein backup karo\" ya \"cloud backup upload karo\".").apply {
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(syncCard)

        val expCard = card(12)
        expCard.addView(textTitle("Expense Budget"))
        expCard.addView(textDesc("Monthly kharch ki limit. 0 ya khali = budget off. Expenses scan karne ke liye Nova se bolo: \"expenses scan karo\". Subscriptions track karne ke liye bolo: \"Netflix 649 monthly subscription add karo\", \"mere subscriptions dikhao\", \"kaun sa subscription due hai\"."))
        val subBrief = SubscriptionStore.briefLine(activity)
        if (subBrief.isNotEmpty()) {
            expCard.addView(textDesc(subBrief).apply {
                setPadding(0, dp(6), 0, 0)
            })
        }
        val budgetField = plainField(
            "Monthly budget, e.g. 15000",
            Prefs.expenseBudget(activity).let { if (it > 0) it.toString() else "" },
            number = true
        )
        expCard.addView(budgetField)
        expCard.addView(saveButton("Budget save karo") {
            val amount = budgetField.text.toString().trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
            Prefs.get(activity).edit().putInt(Prefs.KEY_EXPENSE_BUDGET, amount).apply()
            host.settingsToast(if (amount > 0) "Monthly budget save ho gaya" else "Budget off kar diya")
        })
        box.addView(expCard)

        val autoReplyCard = card(12)
        autoReplyCard.addView(textTitle("Auto-Reply (WhatsApp, SMS & Calls)"))
        autoReplyCard.addView(textDesc("Busy hone par incoming WhatsApp/SMS notification ka auto reply. Off = band, DND Only = sirf Do Not Disturb me, Always = har message par. Har sender ko 10 min me ek hi reply jata hai. Notification access zaroori hai."))
        var replyMode = Prefs.autoReplyMode(activity)
        autoReplyCard.addView(selectableChips(
            listOf("off" to "Off", "dnd" to "DND Only", "always" to "Always On"),
            { replyMode },
            {
                replyMode = it
                Prefs.get(activity).edit().putString(Prefs.KEY_AUTO_REPLY_MODE, it).apply()
                host.settingsToast(
                    when (it) {
                        "always" -> "Auto-reply ON — har WhatsApp/SMS par busy reply"
                        "dnd" -> "Auto-reply DND Only — DND on hone par hi reply"
                        else -> "Auto-reply OFF"
                    }
                )
            }
        ))
        autoReplyCard.addView(NovaUi.hRule(activity).apply { setPadding(0, dp(8), 0, dp(8)) })
        autoReplyCard.addView(actionRow("bell", NovaUi.amber, "Notification access", if (NovaNotificationListenerService.isEnabled(activity)) "On hai — auto-reply active rahega" else "Off hai — yahan tap karke on karo", {
            host.settingsPermission("notifications")
        }))
        autoReplyCard.addView(NovaUi.hRule(activity))
        autoReplyCard.addView(toggle(
            "Known contacts ke calls bhi auto-reply karo",
            "Busy mode me known contact ka call reject hoga aur wahi auto-reply SMS chala jayega. Har number ko 10 min me ek reply. Call Screening role aur SMS send permission zaroori hai.",
            Prefs.KEY_AUTO_REPLY_CALLS,
            false
        ))
        autoReplyCard.addView(actionRow("phone", NovaUi.green, "SMS send & Call Screening", "Calls auto-reply aur screening ke liye permission/role", {
            host.settingsPermission("phone")
        }))
        autoReplyCard.addView(NovaUi.hRule(activity))
        val replyMsgField = plainField("Auto-reply message", Prefs.autoReplyMessage(activity))
        autoReplyCard.addView(replyMsgField)
        autoReplyCard.addView(saveButton("Auto-reply message save karo") {
            val msg = replyMsgField.text.toString().trim()
            if (msg.isEmpty()) {
                host.settingsToast("Auto-reply message khali nahi ho sakta")
            } else {
                Prefs.get(activity).edit().putString(Prefs.KEY_AUTO_REPLY_MESSAGE, msg.take(300)).apply()
                replyMsgField.setText(msg)
                host.settingsToast("Auto-reply message save ho gaya")
            }
        })
        autoReplyCard.addView(textDesc("Test: mode Always On karo, phir doosre phone se WhatsApp/SMS bhejo — Nova turant reply karegi. Nova se bolo: \"auto reply status\".").apply {
            setPadding(0, dp(8), 0, 0)
        })
        autoReplyCard.addView(NovaUi.hRule(activity).apply { setPadding(0, dp(10), 0, dp(6)) })
        autoReplyCard.addView(textTitle("Notification Read-Aloud & Caller Announce"))
        autoReplyCard.addView(toggle(
            "Incoming notifications bol kar sunao",
            "Naya message/notification aane par local TTS se read-aloud. Notification access on hona chahiye.",
            Prefs.KEY_NOTIF_SPEAK,
            false
        ))
        autoReplyCard.addView(toggle(
            "Sirf locked screen par sunao",
            "On = sirf screen band/locked hone par padho; Off = har notification par padho.",
            Prefs.KEY_NOTIF_SPEAK_LOCKED_ONLY,
            true
        ))
        autoReplyCard.addView(toggle(
            "Call par caller ka naam bolo",
            "Incoming call aane par caller ka naam bol kar announce karo.",
            Prefs.KEY_CALL_ANNOUNCE,
            true
        ))
        autoReplyCard.addView(actionRow("bell", NovaUi.blue, "TTS test", "Notification read-aloud aawaz test karo", {
            NotificationSpeaker.testSpeak(activity, "Nova notification read aloud test")
            host.settingsToast("TTS test bheja gaya")
        }))
        box.addView(autoReplyCard)

        val birthdayCard = card(12)
        birthdayCard.addView(textTitle("Birthdays & Anniversaries"))
        birthdayCard.addView(textDesc("Contacts me saved birthdays aur anniversaries se wishes aur daily reminder. Nova se bolo: \"upcoming birthdays\", \"aaj kiska birthday hai\", \"Rahul ko birthday wish karo\"."))
        birthdayCard.addView(actionRow("user", NovaUi.green, "Contacts permission", "Birthdays/anniversaries padhne ke liye zaroori", {
            host.settingsPermission("contacts")
        }))
        birthdayCard.addView(NovaUi.hRule(activity))
        val bdayEnabled = Prefs.birthdayReminderEnabled(activity)
        val bdayTimeExisting = if (bdayEnabled) {
            String.format(Locale.US, "%02d:%02d", Prefs.birthdayReminderHour(activity), Prefs.birthdayReminderMinute(activity))
        } else {
            ""
        }
        val bdayTimeField = plainField("Daily reminder time HH:mm, e.g. 09:00 (khali = off)", bdayTimeExisting)
        birthdayCard.addView(bdayTimeField)
        birthdayCard.addView(saveButton("Birthday reminder save karo") {
            val raw = bdayTimeField.text.toString().trim()
            if (raw.isEmpty()) {
                Prefs.get(activity).edit().putBoolean(Prefs.KEY_BIRTHDAY_REMINDER_ENABLED, false).apply()
                BirthdayReminderReceiver.cancel(activity)
                host.settingsToast("Daily birthday reminder OFF ho gaya")
            } else {
                val m = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(raw)
                val h = m?.groupValues?.get(1)?.toIntOrNull()
                val min = m?.groupValues?.get(2)?.toIntOrNull()
                if (h == null || min == null || h !in 0..23 || min !in 0..59) {
                    host.settingsToast("Time HH:mm format me do, e.g. 09:00")
                } else {
                    val normalized = String.format(Locale.US, "%02d:%02d", h, min)
                    Prefs.get(activity).edit()
                        .putBoolean(Prefs.KEY_BIRTHDAY_REMINDER_ENABLED, true)
                        .putInt(Prefs.KEY_BIRTHDAY_REMINDER_HOUR, h)
                        .putInt(Prefs.KEY_BIRTHDAY_REMINDER_MINUTE, min)
                        .apply()
                    BirthdayReminderReceiver.schedule(activity)
                    bdayTimeField.setText(normalized)
                    host.settingsToast("Birthday reminder ON — roz $normalized baje")
                }
            }
        })
        box.addView(birthdayCard)

        val habitCard = card(12)
        habitCard.addView(textTitle("Habits & Water Tracker"))
        habitCard.addView(textDesc("Roz ka paani aur habits track karo. Nova se bolo: \"ek glass paani piya\", \"habit add karo Exercise\", \"Exercise done karo\", \"habits status\"."))
        val waterGoalField = plainField("Water goal in ml, default 2500", Prefs.waterGoal(activity).toString(), number = true)
        val habitTimeField = plainField("Daily check-in time HH:mm, e.g. 21:00 (khali = off)", Prefs.habitReminderTime(activity))
        habitCard.addView(waterGoalField)
        habitCard.addView(habitTimeField)
        habitCard.addView(saveButton("Habits settings save karo") {
            val goal = waterGoalField.text.toString().trim().toIntOrNull()
            val rawTime = habitTimeField.text.toString().trim()
            if (goal == null || goal !in 500..10000) {
                host.settingsToast("Water goal 500 se 10000 ml ke beech rakho")
            } else {
                var valid = true
                var normalized = ""
                if (rawTime.isNotEmpty()) {
                    val m = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(rawTime)
                    val h = m?.groupValues?.get(1)?.toIntOrNull()
                    val min = m?.groupValues?.get(2)?.toIntOrNull()
                    if (h == null || min == null || h !in 0..23 || min !in 0..59) {
                        valid = false
                        host.settingsToast("Reminder time HH:mm format me do, e.g. 21:00")
                    } else {
                        normalized = String.format(Locale.US, "%02d:%02d", h, min)
                    }
                }
                if (valid) {
                    Prefs.get(activity).edit()
                        .putInt(Prefs.KEY_WATER_GOAL, goal)
                        .putString(Prefs.KEY_HABIT_REMINDER_TIME, normalized)
                        .apply()
                    waterGoalField.setText(goal.toString())
                    habitTimeField.setText(normalized)
                    if (normalized.isEmpty()) {
                        HabitReminderReceiver.cancel(activity)
                        host.settingsToast("Habits save ho gaye, reminder OFF hai")
                    } else {
                        HabitReminderReceiver.schedule(activity)
                        host.settingsToast("Habits save ho gaye, reminder ON — roz $normalized baje")
                    }
                }
            }
        })
        box.addView(habitCard)

        val guardianCard = card(12)
        guardianCard.addView(textTitle("Voice Guardian & Away Mode"))
        guardianCard.addView(textDesc("On-device voiceprint security: sirf owner ki verified awaaz me sensitive tools (call, SMS, WhatsApp, delete, share, Termux, settings) chalte hain. Away Mode me phone ke paas anjaan awaaz aayi to warning beep/vibrate hoke 5 second me phone lock ho jayega."))
        guardianCard.addView(actionRow(
            "shield",
            NovaUi.green,
            "Voice Guardian kholein",
            "Voice samples (3-5), sensitivity aur Away Mode switch",
            { activity.startActivity(Intent(activity, VoiceGuardianActivity::class.java)) }
        ))
        box.addView(guardianCard)

        return box
    }

    private fun isInstalled(pkg: String): Boolean = try {
        activity.packageManager.getPackageInfo(pkg, 0) != null
    } catch (_: Throwable) {
        false
    }

    // ---------- Advanced ----------

    private fun advancedContent(): LinearLayout {
        val box = box()
        val briefingCard = card(6)
        briefingCard.addView(textTitle("Morning Briefing Agent"))
        briefingCard.addView(textDesc("Roz set time par notification: aaj ka mausam, calendar events, reminders, habits/paani aur top news. Sab free — koi API key nahi."))
        val briefingTimeField = plainField("Time 24-hour, e.g. 07:00", Briefing.configuredTime(activity))
        val briefingCityField = plainField("City (khali = auto detect)", Briefing.configuredCity(activity))
        briefingCard.addView(briefingTimeField)
        briefingCard.addView(briefingCityField)
        briefingCard.addView(toggle("Sirf weekdays (Mon-Fri)", "Weekend par briefing band rahegi", Prefs.KEY_BRIEFING_WEEKDAYS, false))
        briefingCard.addView(toggle("News headlines shamil karo", "Briefing me top 5 news", Prefs.KEY_BRIEFING_NEWS, true))
        briefingCard.addView(saveButton("Save & ON") {
            val res = Briefing.enable(
                activity,
                briefingTimeField.text.toString(),
                Prefs.get(activity).getBoolean(Prefs.KEY_BRIEFING_WEEKDAYS, false),
                briefingCityField.text.toString(),
                Prefs.get(activity).getBoolean(Prefs.KEY_BRIEFING_NEWS, true)
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        })
        val briefingBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        briefingBtns.addView(NovaUi.softButton(activity, "Test now", NovaUi.accent, {
            if (BriefingService.start(activity, test = true)) {
                host.settingsToast("Briefing ban rahi hai — notification check karo")
            } else {
                host.settingsToast("Briefing start nahi hui")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        briefingBtns.addView(NovaUi.softButton(activity, "OFF", NovaUi.violet, {
            val res = Briefing.disable(activity)
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        briefingCard.addView(briefingBtns)
        box.addView(briefingCard)

        val nightCard = card(12)
        nightCard.addView(textTitle("Night Review Agent"))
        nightCard.addView(textDesc("Raat ko set time par din ka summary: habits/paani, reminders, calendar, kharcha, screen time, battery, kal ka mausam aur plan. Free, on-device."))
        val nightTimeField = plainField("Time 24-hour, e.g. 22:00", NightReview.configuredTime(activity))
        nightCard.addView(nightTimeField)
        nightCard.addView(toggle("Sirf weekdays (Mon-Fri)", "Weekend par night review band rahega", Prefs.KEY_NIGHT_WEEKDAYS, false))
        nightCard.addView(saveButton("Save & ON") {
            val res = NightReview.enable(
                activity,
                nightTimeField.text.toString(),
                Prefs.get(activity).getBoolean(Prefs.KEY_NIGHT_WEEKDAYS, false)
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        })
        val nightBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        nightBtns.addView(NovaUi.softButton(activity, "Test now", NovaUi.accent, {
            if (NightReviewService.start(activity, test = true)) {
                host.settingsToast("Night Review ban raha hai — notification check karo")
            } else {
                host.settingsToast("Night Review start nahi hua")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        nightBtns.addView(NovaUi.softButton(activity, "OFF", NovaUi.violet, {
            val res = NightReview.disable(activity)
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        nightCard.addView(nightBtns)
        box.addView(nightCard)

        val weeklyCard = card(12)
        weeklyCard.addView(textTitle("Weekly Review Agent"))
        weeklyCard.addView(textDesc("Har hafte set din/time par pichle 7 din ka summary: kharcha aur top categories, habits/paani, reminders, calendar, screen time, subscriptions due, agent tasks, device health aur agle hafte ke suggestions. Free, on-device."))
        val weeklyTimeField = plainField("Time 24-hour, e.g. 20:00", WeeklyReview.configuredTime(activity))
        val weeklyDayField = plainField("Day: sun, mon, tue, wed, thu, fri, sat", WeeklyReviewCore.weekdayLabel(WeeklyReview.configuredDay(activity)))
        weeklyCard.addView(weeklyTimeField)
        weeklyCard.addView(weeklyDayField)
        weeklyCard.addView(saveButton("Save & ON") {
            val res = WeeklyReview.enable(
                activity,
                weeklyTimeField.text.toString(),
                weeklyDayField.text.toString()
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        })
        val weeklyBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        weeklyBtns.addView(NovaUi.softButton(activity, "Test now", NovaUi.accent, {
            if (WeeklyReviewService.start(activity)) {
                host.settingsToast("Weekly Review ban raha hai — notification check karo")
            } else {
                host.settingsToast("Weekly Review start nahi hua")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        weeklyBtns.addView(NovaUi.softButton(activity, "OFF", NovaUi.violet, {
            val res = WeeklyReview.disable(activity)
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        weeklyCard.addView(weeklyBtns)
        box.addView(weeklyCard)

        val healthCard = card(12)
        healthCard.addView(textTitle("Device Health Agent"))
        healthCard.addView(textDesc("Battery, storage aur RAM check karta hai, health score deta hai aur cleanup suggestions deta hai. Daily background check notification on kar sakte ho — sab on-device."))
        val healthTimeField = plainField("Time 24-hour, e.g. 21:00", DeviceHealth.configuredTime(activity))
        healthCard.addView(healthTimeField)
        healthCard.addView(toggle("Sirf weekdays (Mon-Fri)", "Weekend par health check band rahega", Prefs.KEY_DEVICE_HEALTH_WEEKDAYS, false))
        healthCard.addView(saveButton("Save & ON") {
            val res = DeviceHealth.enable(
                activity,
                healthTimeField.text.toString(),
                Prefs.get(activity).getBoolean(Prefs.KEY_DEVICE_HEALTH_WEEKDAYS, false)
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        })
        val healthBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        healthBtns.addView(NovaUi.softButton(activity, "Check now", NovaUi.accent, {
            val res = DeviceHealth.command(activity, org.json.JSONObject().put("action", "check"))
            val text = res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" }
            host.settingsToast(text.lineSequence().take(3).joinToString(" · "))
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        healthBtns.addView(NovaUi.softButton(activity, "OFF", NovaUi.violet, {
            val res = DeviceHealth.disable(activity)
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        healthCard.addView(healthBtns)
        box.addView(healthCard)

        val expenseCard = card(12)
        expenseCard.addView(textTitle("Expense Agent"))
        expenseCard.addView(textDesc("Roz set time par kharcha update: aaj ka total aur transactions, is mahine ka total vs budget aur saving suggestions. Free, on-device."))
        val expenseTimeField = plainField("Time 24-hour, e.g. 21:30", ExpenseAgent.configuredTime(activity))
        expenseCard.addView(expenseTimeField)
        expenseCard.addView(toggle("Sirf weekdays (Mon-Fri)", "Weekend par expense update band rahega", Prefs.KEY_EXPENSE_AGENT_WEEKDAYS, false))
        expenseCard.addView(saveButton("Save & ON") {
            val res = ExpenseAgent.enable(
                activity,
                expenseTimeField.text.toString(),
                Prefs.get(activity).getBoolean(Prefs.KEY_EXPENSE_AGENT_WEEKDAYS, false)
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        })
        val expenseBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        expenseBtns.addView(NovaUi.softButton(activity, "Test now", NovaUi.accent, {
            if (ExpenseAgentService.start(activity)) {
                host.settingsToast("Expense Update ban raha hai — notification check karo")
            } else {
                host.settingsToast("Expense Agent start nahi hua")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        expenseBtns.addView(NovaUi.softButton(activity, "OFF", NovaUi.violet, {
            val res = ExpenseAgent.disable(activity)
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        expenseCard.addView(expenseBtns)
        box.addView(expenseCard)

        val billCard = card(12)
        billCard.addView(textTitle("Bill & Subscription Agent"))
        billCard.addView(textDesc("Roz set time par overdue aur aane wale bills ka reminder: total due, monthly subscription total aur bachat suggestions. Free, on-device."))
        val billTimeField = plainField("Time 24-hour, e.g. 09:00", BillAgent.configuredTime(activity))
        billCard.addView(billTimeField)
        val billDaysField = plainField("Due window days (1-30)", BillAgent.configuredDays(activity).toString(), number = true)
        billCard.addView(billDaysField)
        billCard.addView(toggle("Sirf weekdays (Mon-Fri)", "Weekend par bill reminder band rahega", Prefs.KEY_BILL_AGENT_WEEKDAYS, false))
        billCard.addView(saveButton("Save & ON") {
            val days = billDaysField.text.toString().trim().toIntOrNull() ?: BillAgent.configuredDays(activity)
            val res = BillAgent.enable(
                activity,
                billTimeField.text.toString(),
                Prefs.get(activity).getBoolean(Prefs.KEY_BILL_AGENT_WEEKDAYS, false),
                days
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        })
        val billBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        billBtns.addView(NovaUi.softButton(activity, "Test now", NovaUi.accent, {
            if (BillAgentService.start(activity)) {
                host.settingsToast("Bill & Subscription Update ban raha hai — notification check karo")
            } else {
                host.settingsToast("Bill Agent start nahi hua")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        billBtns.addView(NovaUi.softButton(activity, "OFF", NovaUi.violet, {
            val res = BillAgent.disable(activity)
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        billCard.addView(billBtns)
        box.addView(billCard)

        val healthAgentCard = card(12)
        healthAgentCard.addView(textTitle("Health Agent"))
        healthAgentCard.addView(textDesc("Roz set time par health update: dawai (taken/pending/skipped), paani vs goal, habits, Health Connect steps/sleep/workouts aur 7-din ka trend + suggestions. Free, on-device."))
        val healthAgentTimeField = plainField("Time 24-hour, e.g. 20:00", HealthAgent.configuredTime(activity))
        healthAgentCard.addView(healthAgentTimeField)
        healthAgentCard.addView(toggle("Sirf weekdays (Mon-Fri)", "Weekend par health update band rahega", Prefs.KEY_HEALTH_AGENT_WEEKDAYS, false))
        healthAgentCard.addView(saveButton("Save & ON") {
            val res = HealthAgent.enable(
                activity,
                healthAgentTimeField.text.toString(),
                Prefs.get(activity).getBoolean(Prefs.KEY_HEALTH_AGENT_WEEKDAYS, false)
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        })
        val healthAgentBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        healthAgentBtns.addView(NovaUi.softButton(activity, "Test now", NovaUi.accent, {
            if (HealthAgentService.start(activity)) {
                host.settingsToast("Health Update ban raha hai — notification check karo")
            } else {
                host.settingsToast("Health Agent start nahi hua")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        healthAgentBtns.addView(NovaUi.softButton(activity, "OFF", NovaUi.violet, {
            val res = HealthAgent.disable(activity)
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        healthAgentCard.addView(healthAgentBtns)
        box.addView(healthAgentCard)

        val relAgentCard = card(12)
        relAgentCard.addView(textTitle("Relationship Follow-up Agent"))
        relAgentCard.addView(textDesc("Roz set time par follow-up reminder: overdue aur aane wale follow-ups/promises, birthdays, gift ideas aur jo logon se kuch din se baat nahi hui. Relationship CRM se — free, on-device."))
        val relTimeField = plainField("Time 24-hour, e.g. 10:00", RelationshipAgent.configuredTime(activity))
        relAgentCard.addView(relTimeField)
        val relDaysField = plainField("Due window days (1-60)", RelationshipAgent.configuredDays(activity).toString(), number = true)
        relAgentCard.addView(relDaysField)
        val relStaleField = plainField("No-contact days (1-365)", RelationshipAgent.configuredStaleDays(activity).toString(), number = true)
        relAgentCard.addView(relStaleField)
        relAgentCard.addView(toggle("Sirf weekdays (Mon-Fri)", "Weekend par follow-up reminder band rahega", Prefs.KEY_RELATIONSHIP_AGENT_WEEKDAYS, false))
        relAgentCard.addView(saveButton("Save & ON") {
            val days = relDaysField.text.toString().trim().toIntOrNull() ?: RelationshipAgent.configuredDays(activity)
            val stale = relStaleField.text.toString().trim().toIntOrNull() ?: RelationshipAgent.configuredStaleDays(activity)
            val res = RelationshipAgent.enable(
                activity,
                relTimeField.text.toString(),
                Prefs.get(activity).getBoolean(Prefs.KEY_RELATIONSHIP_AGENT_WEEKDAYS, false),
                days,
                stale
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        })
        val relAgentBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        relAgentBtns.addView(NovaUi.softButton(activity, "Test now", NovaUi.accent, {
            if (RelationshipAgentService.start(activity)) {
                host.settingsToast("Relationship Follow-up ban raha hai — notification check karo")
            } else {
                host.settingsToast("Relationship Agent start nahi hua")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        relAgentBtns.addView(NovaUi.softButton(activity, "OFF", NovaUi.violet, {
            val res = RelationshipAgent.disable(activity)
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        relAgentCard.addView(relAgentBtns)
        box.addView(relAgentCard)

        val triageCard = card(12)
        triageCard.addView(textTitle("Notification Triage Agent"))
        triageCard.addView(textDesc("Notifications ko urgent, important, promo/spam me classify karta hai. Scheduled summary notification, promo auto-clean aur urgent alerts — sab on-device aur free. Notification access zaroori hai."))
        triageCard.addView(actionRow("bell", NovaUi.amber, "Notification access", if (NovaNotificationListenerService.isEnabled(activity)) "On hai — triage kaam karega" else "Off hai — yahan tap karke on karo", {
            host.settingsPermission("notifications")
        }))
        val triageTimeField = plainField("Time 24-hour, e.g. 20:00", NotificationTriage.configuredTime(activity))
        triageCard.addView(triageTimeField)
        triageCard.addView(toggle("Sirf weekdays (Mon-Fri)", "Weekend par triage summary band rahegi", Prefs.KEY_TRIAGE_WEEKDAYS, false))
        triageCard.addView(toggle("Promo auto-clean karo", "Scheduled triage par promo/spam notifications khud hata do", Prefs.KEY_TRIAGE_AUTO_DISMISS, false))
        triageCard.addView(toggle("Urgent par turant alert", "Triage ON rehte OTP, missed call, payment fail jaise urgent alerts par foran alert", Prefs.KEY_TRIAGE_URGENT_ALERTS, true))
        triageCard.addView(saveButton("Save & ON") {
            val prefs = Prefs.get(activity)
            val res = NotificationTriage.enable(
                activity,
                triageTimeField.text.toString(),
                prefs.getBoolean(Prefs.KEY_TRIAGE_WEEKDAYS, false),
                prefs.getBoolean(Prefs.KEY_TRIAGE_AUTO_DISMISS, false),
                prefs.getBoolean(Prefs.KEY_TRIAGE_URGENT_ALERTS, true)
            )
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        })
        val triageBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        triageBtns.addView(NovaUi.softButton(activity, "Test now", NovaUi.accent, {
            if (NotificationTriageService.start(activity)) {
                host.settingsToast("Triage summary ban rahi hai — notification check karo")
            } else {
                host.settingsToast("Triage start nahi hua")
            }
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        triageBtns.addView(NovaUi.softButton(activity, "OFF", NovaUi.violet, {
            val res = NotificationTriage.disable(activity)
            host.settingsToast(res.optString(if (res.optBoolean("ok")) "result" else "error").ifBlank { "Ho gaya" })
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        triageCard.addView(triageBtns)
        box.addView(triageCard)

        val updateCard = card(12)
        updateCard.addView(textTitle("App Updater"))
        updateCard.addView(textDesc("Default update feed set hai — bas Check update dabao. Apna feed chahiye to JSON URL daalo (format: {\"versionCode\":127,\"versionName\":\"2.26\",\"url\":\"https://.../nova.apk\",\"notes\":\"...\",\"sha256\":\"optional\"}). Naya APK fast download hoke install prompt khulega (timeout par auto retry + fallback)."))
        val feedField = plainField("Update feed URL", Updater.feedUrl(activity))
        updateCard.addView(feedField)
        val updateBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        updateBtns.addView(NovaUi.softButton(activity, "Save URL", NovaUi.accent, {
            Updater.saveFeedUrl(activity, feedField.text.toString())
            host.settingsToast("Update feed URL save ho gaya")
        }, 44), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        lateinit var checkUpdateBtn: TextView
        checkUpdateBtn = NovaUi.primaryButton(activity, "Check update", {
            val url = feedField.text.toString().trim().ifEmpty { Updater.DEFAULT_FEED_URL }
            Updater.saveFeedUrl(activity, url)
            checkUpdateBtn.isEnabled = false
            checkUpdateBtn.text = "Checking…"
            host.settingsToast("Update check ho raha hai…")
            Updater.checkAndInstall(activity, url, { _, msg ->
                checkUpdateBtn.isEnabled = true
                checkUpdateBtn.text = "Check update"
                host.settingsToast(msg)
            }, { pct ->
                checkUpdateBtn.post { checkUpdateBtn.text = "Download $pct%" }
            })
        }, 44)
        updateBtns.addView(checkUpdateBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        updateCard.addView(updateBtns)
        updateCard.addView(NovaUi.softButton(activity, "Home screen widget pin karo", NovaUi.violet, {
            val pinned = NovaWidgetProvider.requestPin(activity)
            if (pinned) {
                host.settingsToast("Widget pin request bhej di — home screen par place karo")
            } else {
                host.settingsToast("Launcher pin support nahi karta — home screen long-press se Nova widget add karo")
            }
        }, 44).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(10) }
        })
        box.addView(updateCard)

        val card1 = card(6)
        card1.addView(actionRow("sparkles", NovaUi.accent, "Setup Wizard", "Onboarding, persona, API key aur permissions dobara chalao", {
            host.settingsOpenOnboarding()
        }))
        card1.addView(NovaUi.hRule(activity))
        card1.addView(actionRow("history", NovaUi.accent, "History", "Purani baaton ka record", {
            host.settingsOpenHistory()
        }))
        card1.addView(NovaUi.hRule(activity))
        card1.addView(actionRow("bot", NovaUi.green, "Agent / Tasks", "Agent ka checkpoint, trace aur learned tasks", {
            host.settingsOpenAgent()
        }))
        card1.addView(NovaUi.hRule(activity))
        card1.addView(actionRow("info", NovaUi.amber, "Health / Problems", "Diagnostics aur missing permissions", {
            host.settingsOpenDiag()
        }))
        card1.addView(NovaUi.hRule(activity))
        card1.addView(actionRow("settings", NovaUi.violet, "Original full settings", "Saari detailed settings ek jagah", {
            host.settingsOpenFullLegacy()
        }))
        box.addView(card1)

        val about = card(12)
        about.addView(textTitle("About Nova"))
        about.addView(textDesc("Nova AI · Version ${versionLabel()}\nCompanion avatar + live voice + vision + yaadein + agent.\nMade for Manav."))
        box.addView(about)
        return box
    }

    // ---------- Look & Safety ----------

    private fun safetyContent(): LinearLayout {
        val box = box()
        val themeCard = card(6)
        themeCard.addView(textTitle("Theme (Look)"))
        themeCard.addView(textDesc("Soft light themes ya dark themes — turant apply hoga."))
        themeCard.addView(selectableChips(
            Theme.THEMES.map { it.id to it.label },
            { Theme.palette.id },
            { saveTheme(it) }
        ))
        box.addView(themeCard)

        val surfaceCard = card(12)
        surfaceCard.addView(textTitle("Surface Style"))
        surfaceCard.addView(selectableChips(
            SurfaceStyle.values().map { it.id to it.label },
            { Theme.surface.id },
            { id ->
                Theme.save(activity, Theme.palette.id, id, Theme.font.id, Theme.orbPalette.id, Theme.orbStyle.id)
                host.settingsRecreate()
            }
        ))
        box.addView(surfaceCard)

        val privacy = card(12)
        privacy.addView(textTitle("Privacy & Safety"))
        privacy.addView(toggle(
            "Yaadein yaad rakho",
            "Off karne par Nova naye personal details save nahi karegi.",
            Prefs.KEY_MEMORY_ENABLED, true
        ))
        privacy.addView(NovaUi.hRule(activity))
        privacy.addView(toggle(
            "Noise Guard",
            "Voice ke waqt background noise filter karo.",
            Prefs.KEY_NOISE_GUARD, true
        ))
        privacy.addView(NovaUi.hRule(activity))
        privacy.addView(actionRow("shield", NovaUi.green, "Battery optimization", "Nova ko background me zinda rakho", {
            host.settingsPermission("battery")
        }))
        box.addView(privacy)

        val note = card(12)
        note.addView(textTitle("Tumhara data, tumhare paas"))
        note.addView(textDesc("Yaadein, history, settings aur API keys sab is phone me rehti hain. Keys encrypted secret store me hoti hain. Nova bina bole kuch upload nahi karti."))
        box.addView(note)
        return box
    }
}
