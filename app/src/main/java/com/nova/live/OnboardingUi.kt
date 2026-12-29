package com.nova.live

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class OnboardingUi(
    private val activity: MainActivity,
    private val onRequestMic: () -> Unit,
    private val onRequestNotifications: () -> Unit,
    private val onRequestBattery: () -> Unit,
    private val onFinish: () -> Unit
) {
    private data class PermissionRow(
        val kind: String,
        val pill: TextView,
        var granted: Boolean
    )

    private var step: OnboardingCore.Step = OnboardingCore.Step.WELCOME
    private var selectedPersonaId: String = Prefs.DEFAULT_PERSONA
    private var stepLabel: TextView? = null
    private var skipLink: TextView? = null
    private var stepHost: LinearLayout? = null
    private var actionHost: LinearLayout? = null
    private var scrollHost: ScrollView? = null
    private var avatarPreview: AnimeAvatarView? = null
    private var keyField: EditText? = null
    private val permissionRows = mutableListOf<PermissionRow>()
    private val progressSegments = mutableListOf<View>()

    private fun dp(value: Int): Int = NovaUi.dp(activity, value)

    fun view(): View {
        step = OnboardingCore.Step.WELCOME
        selectedPersonaId = Prefs.persona(activity).id
        permissionRows.clear()
        progressSegments.clear()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(16))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val label = TextView(activity).apply {
            setTextColor(NovaUi.accent)
            textSize = 11.5f
            typeface = NovaUi.inter(activity, 700)
            letterSpacing = 0.08f
        }
        stepLabel = label
        header.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val skip = TextView(activity).apply {
            text = "Skip"
            setTextColor(NovaUi.accent)
            textSize = 13f
            typeface = NovaUi.inter(activity, 600)
            setPadding(dp(12), dp(4), dp(4), dp(4))
            setOnClickListener { finish() }
        }
        skipLink = skip
        header.addView(skip)
        root.addView(header)

        val progress = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        for (i in OnboardingCore.STEPS.indices) {
            val seg = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(4), 1f).apply {
                    leftMargin = if (i == 0) 0 else dp(2)
                    rightMargin = if (i == OnboardingCore.STEPS.lastIndex) 0 else dp(2)
                }
            }
            progressSegments.add(seg)
            progress.addView(seg)
        }
        root.addView(progress)

        val host = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        stepHost = host
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        scrollHost = scroll
        scroll.addView(
            host,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        root.addView(scroll)

        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        actionHost = actions
        root.addView(actions)

        render()
        return root
    }

    fun onBack(): Boolean {
        val prev = OnboardingCore.previousStep(step) ?: return false
        goTo(prev)
        return true
    }

    fun refreshPermissions() {
        if (permissionRows.isEmpty()) return
        for (row in permissionRows) {
            row.granted = isPermissionGranted(row.kind)
            applyPermissionPill(row)
        }
    }

    private fun goTo(next: OnboardingCore.Step) {
        step = next
        render()
    }

    private fun finish() {
        onFinish()
    }

    private fun render() {
        stepLabel?.text = OnboardingCore.progressLabel(step).uppercase()
        skipLink?.visibility = if (step == OnboardingCore.Step.WELCOME) View.VISIBLE else View.GONE
        refreshProgress()
        permissionRows.clear()
        avatarPreview = null
        keyField = null
        stepHost?.removeAllViews()
        actionHost?.removeAllViews()
        when (step) {
            OnboardingCore.Step.WELCOME -> renderWelcome()
            OnboardingCore.Step.PERSONA -> renderPersona()
            OnboardingCore.Step.API_KEY -> renderApiKey()
            OnboardingCore.Step.PERMISSIONS -> renderPermissions()
            OnboardingCore.Step.DONE -> renderDone()
        }
        scrollHost?.post { scrollHost?.scrollTo(0, 0) }
        stepHost?.alpha = 0f
        stepHost?.animate()?.alpha(1f)?.setDuration(180)?.start()
    }

    private fun refreshProgress() {
        val current = OnboardingCore.STEPS.indexOf(step)
        for (i in progressSegments.indices) {
            val active = i <= current
            progressSegments[i].background = NovaUi.rounded(
                activity,
                if (active) NovaUi.accent else Clay.withAlpha(NovaUi.stroke, 150),
                3f
            )
        }
    }

    private fun renderWelcome() {
        val host = stepHost ?: return
        host.addView(buildAvatar(150))

        host.addView(titleText("Namaste, main Nova hoon", 24f, center = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        })
        host.addView(
            bodyText(
                "Aapki personal AI dost — bolti hai, dekhti hai, yaad rakhti hai aur phone ke kaam bhi karti hai.",
                center = true
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(8)
                    leftMargin = dp(6)
                    rightMargin = dp(6)
                }
            }
        )

        val features = card(18)
        features.addView(rowItem("chat", NovaUi.blue, "Baat-cheet", "Hindi, Hinglish ya English — bolo ya likho"))
        features.addView(NovaUi.hRule(activity))
        features.addView(rowItem("bot", NovaUi.violet, "Kaam ka agent", "Apps, reminders, messages aur lambi tasks"))
        features.addView(NovaUi.hRule(activity))
        features.addView(rowItem("shield", NovaUi.green, "Yaadein & privacy", "Sab kuch phone par, aapke control me"))
        host.addView(features)

        addPrimary("Shuru karo") { goTo(OnboardingCore.nextStep(step)) }
    }

    private fun renderPersona() {
        val host = stepHost ?: return
        addHeading(
            "Apna Nova chuno",
            "Andaaz, avatar aur default voice — baad me Settings se kabhi bhi badal sakte ho."
        )
        val avatar = buildAvatar(130)
        avatarPreview = avatar
        host.addView(avatar.apply {
            layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { topMargin = dp(10) }
        })

        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val cards = mutableListOf<Triple<String, LinearLayout, NovaIconView>>()
        fun refreshSelection() {
            for ((id, cardView, check) in cards) {
                val selected = id == selectedPersonaId
                cardView.background = NovaUi.ripple(
                    activity,
                    NovaUi.rounded(
                        activity,
                        NovaUi.card,
                        20f,
                        if (selected) NovaUi.accent else Clay.withAlpha(NovaUi.accent, 26),
                        if (selected) 2f else 1f
                    )
                )
                check.visibility = if (selected) View.VISIBLE else View.INVISIBLE
            }
        }
        for (p in Prefs.PERSONAS) {
            val tint = when (p.id) {
                "pro" -> NovaUi.blue
                "rogue" -> NovaUi.pink
                else -> NovaUi.violet
            }
            val icon = when (p.id) {
                "pro" -> "shield"
                "rogue" -> "flame"
                else -> "heart"
            }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener {
                    selectedPersonaId = p.id
                    val applied = Prefs.setPersona(activity, p.id)
                    avatarPreview?.persona = applied.id
                    if (Glass.active()) avatarPreview?.heroAsset = applied.asset
                    refreshSelection()
                }
            }
            val iconBox = FrameLayout(activity).apply {
                background = NovaUi.rounded(activity, Clay.withAlpha(tint, 26), 14f)
            }
            iconBox.addView(NovaIconView(activity).apply {
                name = icon
                this.tint = tint
            }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            row.addView(iconBox, LinearLayout.LayoutParams(dp(40), dp(40)))
            val tb = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(6), 0)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            tb.addView(TextView(activity).apply {
                text = p.name
                setTextColor(NovaUi.text)
                textSize = 15f
                typeface = NovaUi.inter(activity, 700)
            })
            tb.addView(TextView(activity).apply {
                text = "${p.tagline} · voice ${p.voice}"
                setTextColor(NovaUi.subtext)
                textSize = 12f
                typeface = NovaUi.inter(activity, 400)
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(tb)
            val check = NovaIconView(activity).apply {
                name = "check"
                this.tint = NovaUi.accent
            }
            row.addView(check, LinearLayout.LayoutParams(dp(20), dp(20)))
            cards.add(Triple(p.id, row, check))
            list.addView(row)
        }
        refreshSelection()
        host.addView(list)

        host.addView(bodyText("Voice aur avatar ka look turant badal jayega.", 12f).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        })

        addPrimary("Aage badho") { goTo(OnboardingCore.nextStep(step)) }
        addBottomLinks(showSkip = false, skipLabel = "")
    }

    private fun renderApiKey() {
        val host = stepHost ?: return
        val existing = Prefs.apiKey(activity).trim()
        addHeading(
            "Gemini API key jodo",
            "Live voice, sawal-jawab aur screen vision ke liye. Key sirf aapke phone ke encrypted store me rehti hai."
        )
        val keyCard = card(14)
        keyCard.addView(NovaUi.label(activity, "GEMINI API KEY", 11f, NovaUi.accentSoft, 700))
        val field = EditText(activity).apply {
            hint = if (existing.isBlank()) {
                "AIza… Gemini API key paste karo"
            } else {
                "Set hai (…${existing.takeLast(4)}) — naya paste karo"
            }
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
        keyField = field
        keyCard.addView(field)
        keyCard.addView(bodyText("Tip: Free key Google AI Studio se milti hai (AIza se shuru hoti hai).", 12f).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        })
        keyCard.addView(NovaUi.softButton(activity, "Free key kahan se milegi?", NovaUi.accent, {
            openApiKeyPage()
        }, 42).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(42)
            ).apply { topMargin = dp(10) }
        })
        host.addView(keyCard)
        host.addView(
            bodyText(
                "DeepSeek aur OpenRouter keys baad me Settings > Assistant me add kar sakte ho.",
                12f
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
        )

        addPrimary("Save & aage badho") { saveKeyAndContinue() }
        addBottomLinks(showSkip = OnboardingCore.canSkip(step), skipLabel = "Abhi nahi")
    }

    private fun renderPermissions() {
        val host = stepHost ?: return
        addHeading(
            "Zaroori permissions",
            "In ke bina Nova adhoori rehti hai. Aap kabhi bhi Settings se badal sakte ho."
        )
        val perms = card(14)
        addPermissionRow(
            perms, "mic", "mic", NovaUi.blue,
            "Microphone", "Voice, wake word 'Nova' aur voice commands ke liye"
        ) { onRequestMic() }
        perms.addView(NovaUi.hRule(activity))
        addPermissionRow(
            perms, "notifications", "bell", NovaUi.amber,
            "Notifications", "Reminders, morning briefing aur alerts ke liye"
        ) { onRequestNotifications() }
        perms.addView(NovaUi.hRule(activity))
        addPermissionRow(
            perms, "battery", "bolt", NovaUi.green,
            "Battery optimization", "Background me wake word aur agents chalein"
        ) { onRequestBattery() }
        host.addView(perms)
        host.addView(
            bodyText(
                "Nova permissions ka istemal sirf aapke kaam ke liye karti hai. Koi data bina bole upload nahi hota.",
                12f
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
        )

        addPrimary("Aage badho") { goTo(OnboardingCore.nextStep(step)) }
        addBottomLinks(showSkip = false, skipLabel = "")
    }

    private fun renderDone() {
        val host = stepHost ?: return
        val badge = FrameLayout(activity).apply {
            background = NovaUi.primaryGradient(activity, 48f)
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(92), dp(92)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
            }
        }
        badge.addView(NovaIconView(activity).apply {
            name = "check"
            tint = Color.WHITE
        }, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER))
        host.addView(badge)
        host.addView(titleText("Sab taiyaar hai, Boss", 24f, center = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        })
        host.addView(
            bodyText(
                "Nova ab aapki hai. Mic button dabao ya 'Nova' bolkar baat shuru karo.",
                center = true
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
        )

        val state = permissionState()
        val persona = Prefs.persona(activity)
        val hasKey = Prefs.apiKey(activity).isNotBlank()
        val summary = card(18)
        summary.addView(rowItem("sparkles", NovaUi.violet, "Persona", "${persona.name} · ${persona.tagline}"))
        summary.addView(NovaUi.hRule(activity))
        summary.addView(rowItem("key", NovaUi.blue, "Gemini key", OnboardingCore.keyStatus(hasKey)))
        summary.addView(NovaUi.hRule(activity))
        summary.addView(rowItem("shield", NovaUi.green, "Permissions", OnboardingCore.permissionsSummary(state)))
        host.addView(summary)
        if (!hasKey) {
            host.addView(
                bodyText(
                    "API key ke bina Nova kaam nahi karegi — Settings > Assistant me baad me add kar lena.",
                    12f,
                    NovaUi.amber
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(12) }
                }
            )
        }

        addPrimary("Nova kholo") { finish() }
    }

    private fun addHeading(title: String, subtitle: String?) {
        val host = stepHost ?: return
        host.addView(titleText(title).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        })
        if (!subtitle.isNullOrBlank()) {
            host.addView(bodyText(subtitle).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            })
        }
    }

    private fun addPrimary(label: String, onClick: () -> Unit) {
        actionHost?.addView(NovaUi.primaryButton(activity, label, onClick, 50))
    }

    private fun addBottomLinks(showSkip: Boolean, skipLabel: String) {
        val prev = OnboardingCore.previousStep(step) ?: return
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val back = NovaUi.softButton(activity, "Peeche", NovaUi.subtext, { goTo(prev) }, 44)
        if (showSkip) {
            row.addView(back, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
            val skip = NovaUi.softButton(activity, skipLabel, NovaUi.accent, {
                goTo(OnboardingCore.nextStep(step))
            }, 44)
            row.addView(skip, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        } else {
            row.addView(back, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        actionHost?.addView(row)
    }

    private fun saveKeyAndContinue() {
        val key = OnboardingCore.sanitizeKey(keyField?.text?.toString())
        if (key.isEmpty()) {
            if (Prefs.apiKey(activity).isNotBlank()) {
                goTo(OnboardingCore.nextStep(step))
            } else {
                toast("Gemini key paste karo ya 'Abhi nahi' dabao")
            }
            return
        }
        if (!OnboardingCore.isUsableKey(key)) {
            toast("Key sahi nahi lag rahi — poori Gemini API key paste karo")
            return
        }
        Prefs.saveSecret(activity, Prefs.KEY_API, key)
        keyField?.setText("")
        if (OnboardingCore.looksLikeGeminiKey(key)) {
            toast("Gemini key save ho gayi")
        } else {
            toast("Key save ho gayi (Gemini keys AIza se shuru hoti hain)")
        }
        goTo(OnboardingCore.nextStep(step))
    }

    private fun openApiKeyPage() {
        try {
            activity.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(OnboardingCore.API_KEY_URL))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            toast("Browser nahi mila — aistudio.google.com/app/apikey kholo")
        }
    }

    private fun addPermissionRow(
        parent: LinearLayout,
        kind: String,
        icon: String,
        tint: Int,
        title: String,
        desc: String,
        onRequest: () -> Unit
    ) {
        val granted = isPermissionGranted(kind)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val iconBox = FrameLayout(activity).apply {
            background = NovaUi.rounded(activity, Clay.withAlpha(tint, 26), 14f)
        }
        iconBox.addView(NovaIconView(activity).apply {
            name = icon
            this.tint = tint
        }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        row.addView(iconBox, LinearLayout.LayoutParams(dp(38), dp(38)))
        val tb = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tb.addView(TextView(activity).apply {
            text = title
            setTextColor(NovaUi.text)
            textSize = 14f
            typeface = NovaUi.inter(activity, 600)
        })
        tb.addView(TextView(activity).apply {
            text = desc
            setTextColor(NovaUi.subtext)
            textSize = 11.5f
            typeface = NovaUi.inter(activity, 400)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(tb)
        val data = PermissionRow(kind, TextView(activity), granted)
        data.pill.apply {
            gravity = Gravity.CENTER
            textSize = 12f
            typeface = NovaUi.inter(activity, 600)
            layoutParams = LinearLayout.LayoutParams(dp(82), dp(36))
            setOnClickListener {
                if (!data.granted) onRequest()
            }
        }
        permissionRows.add(data)
        applyPermissionPill(data)
        row.addView(data.pill)
        parent.addView(row)
    }

    private fun applyPermissionPill(row: PermissionRow) {
        row.pill.text = OnboardingCore.permissionLabel(row.granted)
        row.pill.setTextColor(if (row.granted) NovaUi.green else Color.WHITE)
        row.pill.background = NovaUi.ripple(
            activity,
            if (row.granted) {
                NovaUi.rounded(
                    activity,
                    Clay.withAlpha(NovaUi.green, 24),
                    18f,
                    Clay.withAlpha(NovaUi.green, 70),
                    1f
                )
            } else {
                NovaUi.primaryGradient(activity, 18f)
            }
        )
    }

    private fun isPermissionGranted(kind: String): Boolean = when (kind) {
        "mic" -> activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        "notifications" -> Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        "battery" -> (activity.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.isIgnoringBatteryOptimizations(activity.packageName) == true
        else -> false
    }

    private fun permissionState(): OnboardingCore.PermissionState = OnboardingCore.PermissionState(
        mic = isPermissionGranted("mic"),
        notifications = isPermissionGranted("notifications"),
        battery = isPermissionGranted("battery")
    )

    private fun buildAvatar(sizeDp: Int): AnimeAvatarView {
        val glass = Glass.active()
        val p = Prefs.persona(activity)
        return AnimeAvatarView(activity).apply {
            persona = p.id
            if (glass) {
                heroAsset = p.asset
                layoutParams = LinearLayout.LayoutParams(
                    dp(sizeDp + 30),
                    dp((sizeDp * 1.45f).toInt())
                ).apply { gravity = Gravity.CENTER_HORIZONTAL }
            } else {
                setPaused(true)
                layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
        }
    }

    private fun card(top: Int = 12): LinearLayout = NovaUi.clayCard(activity, 22f).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(top) }
    }

    private fun rowItem(icon: String, tint: Int, title: String, desc: String): LinearLayout {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
        }
        val iconBox = FrameLayout(activity).apply {
            background = NovaUi.rounded(activity, Clay.withAlpha(tint, 26), 14f)
        }
        iconBox.addView(NovaIconView(activity).apply {
            name = icon
            this.tint = tint
        }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        row.addView(iconBox, LinearLayout.LayoutParams(dp(38), dp(38)))
        val tb = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tb.addView(TextView(activity).apply {
            text = title
            setTextColor(NovaUi.text)
            textSize = 14f
            typeface = NovaUi.inter(activity, 600)
        })
        tb.addView(TextView(activity).apply {
            text = desc
            setTextColor(NovaUi.subtext)
            textSize = 12f
            typeface = NovaUi.inter(activity, 400)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(tb)
        return row
    }

    private fun titleText(text: String, size: Float = 23f, center: Boolean = false): TextView =
        TextView(activity).apply {
            this.text = text
            setTextColor(NovaUi.text)
            textSize = size
            typeface = NovaUi.inter(activity, 700)
            if (center) gravity = Gravity.CENTER_HORIZONTAL
        }

    private fun bodyText(
        text: String,
        size: Float = 13f,
        color: Int = NovaUi.subtext,
        center: Boolean = false
    ): TextView =
        TextView(activity).apply {
            this.text = text
            setTextColor(color)
            textSize = size
            typeface = NovaUi.inter(activity, 400)
            setLineSpacing(dp(3).toFloat(), 1f)
            if (center) gravity = Gravity.CENTER_HORIZONTAL
        }

    private fun toast(msg: String) {
        try {
            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }
}
