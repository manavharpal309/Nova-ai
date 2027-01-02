package com.nova.live

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream

class VoiceGuardianActivity : Activity() {

    companion object {
        private const val REQ_MIC = 7401
        private const val SAMPLE_MS = 3500L
        private const val SAMPLE_RATE = 16000
    }

    private val main = Handler(Looper.getMainLooper())

    private lateinit var statusBody: TextView
    private lateinit var enrollProgress: TextView
    private lateinit var enrollInfo: TextView
    private lateinit var recordButton: TextView
    private lateinit var guardianButton: TextView
    private lateinit var removeButton: TextView
    private lateinit var sensitivityDesc: TextView
    private val sensitivityChips = mutableListOf<Pair<Int, TextView>>()
    private lateinit var awayStatus: TextView
    private lateinit var awayButton: TextView
    private lateinit var accessibilityButton: TextView

    private var recording = false
    private var recordThread: Thread? = null
    @Volatile
    private var activeRecord: AudioRecord? = null
    @Volatile
    private var destroyed = false
    private var gateHeld = false
    private var wakePausedByEnroll = false
    private var pendingAction: String? = null
    private var pendingAwayArm = false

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
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        if (pendingAwayArm) {
            pendingAwayArm = false
            if (NovaAccessibilityService.isEnabled(this)) {
                toggleAway()
            } else {
                toast("Accessibility abhi ON nahi hai — Away Mode ke liye Settings > Accessibility > Nova on karo")
            }
        }
        if (VoiceGuardian.awayArmed(this) && !VoiceGuardianService.running) {
            VoiceGuardianService.start(this)
        }
        refreshUi()
    }

    override fun onDestroy() {
        destroyed = true
        main.removeCallbacksAndMessages(null)
        try {
            activeRecord?.stop()
        } catch (_: Throwable) {
        }
        try {
            activeRecord?.release()
        } catch (_: Throwable) {
        }
        activeRecord = null
        val thread = recordThread
        recordThread = null
        if (gateHeld) finishMicHold()
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(300)
            } catch (_: Throwable) {
            }
        }
        super.onDestroy()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = NovaBackgroundDrawable(this@VoiceGuardianActivity)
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
            text = "Voice Guardian"
            setTextColor(NovaUi.text)
            textSize = 20f
            typeface = NovaUi.inter(this@VoiceGuardianActivity, 700)
            includeFontPadding = false
        })
        titleBox.addView(TextView(this).apply {
            text = "Owner awaaz se sensitive tools protect"
            setTextColor(NovaUi.subtext)
            textSize = 11.5f
            typeface = NovaUi.inter(this@VoiceGuardianActivity, 400)
        })
        header.addView(titleBox)
        header.addView(NovaUi.iconButton(this, "shield", 40, NovaUi.green, NovaUi.card) { refreshUi() })
        root.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isFillViewport = true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(24))
        }
        scroll.addView(box, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll)

        // Status card
        val statusCard = card()
        statusCard.addView(textTitle("Status"))
        statusBody = textDesc("").apply {
            setTextIsSelectable(false)
            setLineSpacing(0f, 1.15f)
        }
        statusCard.addView(statusBody)
        box.addView(statusCard)

        // Enrollment card
        val enrollCard = card()
        enrollCard.addView(textTitle("Owner Voiceprint"))
        enrollCard.addView(textDesc("3 se 5 samples save karo (har sample 3.5 second). Phone ke paas normal awaaz me bolo, jaise: \"Nova, ye meri awaaz hai, aaj mausam accha hai.\" Jitne clear samples, utni pakki pehchan. Sab kuch phone par hi process hota hai."))
        enrollProgress = NovaUi.label(this, "Samples: 0/${VoiceGuardian.MAX_SAMPLES}", 13.5f, NovaUi.accent, 700).apply {
            setPadding(0, dp(10), 0, dp(4))
        }
        enrollCard.addView(enrollProgress)
        recordButton = NovaUi.primaryButton(this, "Sample record karo (3.5s)", { startRecording() }, 46)
        enrollCard.addView(recordButton)
        guardianButton = NovaUi.softButton(
            this,
            "Voice Guardian ON karo",
            NovaUi.green,
            { toggleGuardian() },
            44
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(8) }
        }
        enrollCard.addView(guardianButton)
        removeButton = NovaUi.softButton(this, "Voice hatao", NovaUi.danger, { confirmRemoveVoice() }, 44).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(8) }
        }
        enrollCard.addView(removeButton)
        enrollInfo = textDesc("").apply { setPadding(0, dp(8), 0, 0) }
        enrollCard.addView(enrollInfo)
        box.addView(enrollCard)

        // Sensitivity card
        val sensCard = card()
        sensCard.addView(textTitle("Sensitivity"))
        val sensRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(8))
        }
        sensitivityChips.clear()
        for (value in 0..2) {
            val chip = TextView(this).apply {
                text = VoiceGuardian.sensitivityName(value)
                textSize = 12.5f
                typeface = NovaUi.inter(this@VoiceGuardianActivity, 600)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener {
                    if (recording) return@setOnClickListener
                    VoiceGuardian.setSensitivity(this@VoiceGuardianActivity, value)
                    if (!recording && NovaWakeService.running) NovaWakeService.restart(this@VoiceGuardianActivity)
                    toast("Sensitivity: ${VoiceGuardian.sensitivityName(value)}")
                    refreshUi()
                }
            }
            sensitivityChips.add(value to chip)
            sensRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) })
        }
        sensCard.addView(sensRow)
        sensitivityDesc = textDesc("")
        sensCard.addView(sensitivityDesc)
        box.addView(sensCard)

        // Away Mode card
        val awayCard = card()
        awayCard.addView(textTitle("Away Mode"))
        awayCard.addView(textDesc("Phone kahin chhod kar gaye ho? Away Mode ON karo — Nova mic par monitor karega. Anjaan awaaz 3 baar pakdi gayi to warning beep aur vibration hoga, phir 5 second me phone lock ho jayega. Owner ki awaaz aayi to warning cancel. Lock ke liye Nova Accessibility ON hona zaroori hai."))
        awayStatus = textDesc("").apply { setPadding(0, dp(8), 0, dp(8)) }
        awayCard.addView(awayStatus)
        awayButton = NovaUi.primaryButton(this, "Away Mode ON karo", { toggleAway() }, 46)
        awayCard.addView(awayButton)
        accessibilityButton = NovaUi.softButton(
            this,
            "Accessibility settings kholo",
            NovaUi.amber,
            { openAccessibilitySettings() },
            44
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(8) }
        }
        awayCard.addView(accessibilityButton)
        box.addView(awayCard)

        // Info card
        val infoCard = card()
        infoCard.addView(textTitle("Kaise kaam karta hai"))
        infoCard.addView(textDesc("• Live voice session me sensitive tools gate hote hain: calls, SMS, WhatsApp, delete/share, Termux/build/opencode, brightness/device_action, smart home, PC control, email, memory_sync aur voice_guardian khud.\n• Owner awaaz verify hone ke baad 2 minute tak sensitive tools allowed hain.\n• Chat/text mode aur background agent tasks gate nahi hote.\n• Away Mode ON karte hi wake word pause ho jata hai aur mic Voice Guardian use karta hai; session ya recording ke waqt monitor khud pause ho jata hai.\n• Phone par video/music chalte waqt monitoring pause rehti hai, aur sirf speech jaisi awaaz par hi verdict banta hai (steady tone/music ignore).\n• Voiceprint aur matching sirf phone par — koi voice sample server par nahi jata.").apply {
            setLineSpacing(0f, 1.2f)
        })
        box.addView(infoCard)

        return root
    }

    private fun refreshUi() {
        val p = VoiceGuardian.profile(this)
        val samples = p?.sampleCount ?: 0
        val ready = p?.ready == true
        val enabled = VoiceGuardian.enabled(this)
        val away = VoiceGuardian.awayArmed(this)
        val access = try {
            NovaAccessibilityService.isEnabled(this)
        } catch (_: Throwable) {
            false
        }
        val mic = VoiceGuardian.micGranted(this)
        val sensitivity = Prefs.voiceGuardianSensitivity(this)
        val threshold = VoiceGuardian.effectiveThreshold(this, p)

        val sb = StringBuilder()
        sb.append("Voice Guardian: ").append(if (enabled) "ON" else "OFF")
        sb.append("\nOwner voice: ").append(
            when {
                samples == 0 -> "save nahi hui"
                ready -> "$samples/${VoiceGuardian.MAX_SAMPLES} samples (taiyaar)"
                else -> "$samples/${VoiceGuardian.MAX_SAMPLES} samples (${VoiceGuardian.MIN_SAMPLES - samples} aur chahiye)"
            }
        )
        sb.append("\nAway Mode: ").append(if (away) "ARMED — monitoring ON" else "OFF")
        sb.append("\nSensitivity: ").append(VoiceGuardian.sensitivityName(sensitivity))
        if (threshold != null) {
            sb.append(" (threshold ").append((threshold * 100).toInt()).append("%)")
        }
        sb.append("\nAccessibility (lock ke liye): ").append(if (access) "ON" else "OFF")
        sb.append("\nMic permission: ").append(if (mic) "ON" else "OFF")
        if (enabled) {
            sb.append("\nLast live voice: ").append(VoiceGuardian.lastVerdictText())
        }
        statusBody.text = sb.toString()

        enrollProgress.text = "Samples: $samples/${VoiceGuardian.MAX_SAMPLES}" +
            if (recording) " — recording…" else ""
        recordButton.text = when {
            recording -> "Recording… 3.5 second bolte raho"
            samples >= VoiceGuardian.MAX_SAMPLES -> "5/5 samples poore"
            else -> "Sample record karo (3.5s)"
        }
        recordButton.isEnabled = !recording && samples < VoiceGuardian.MAX_SAMPLES
        recordButton.alpha = if (recordButton.isEnabled) 1f else 0.55f
        guardianButton.text = if (enabled) "Voice Guardian OFF karo" else "Voice Guardian ON karo"
        guardianButton.isEnabled = !recording && (enabled || ready)
        guardianButton.alpha = if (guardianButton.isEnabled) 1f else 0.55f
        removeButton.visibility = if (samples > 0) View.VISIBLE else View.GONE
        removeButton.isEnabled = !recording
        removeButton.alpha = if (recording) 0.55f else 1f
        enrollInfo.text = when {
            recording -> "Sun rahi hu… clear awaaz me 3.5 second bolte raho."
            samples == 0 -> "Pehla sample record karo. Kam se kam ${VoiceGuardian.MIN_SAMPLES} samples chahiye."
            !ready -> "Abhi ${VoiceGuardian.MIN_SAMPLES - samples} sample aur chahiye. Awaaz thodi alag tone me bhi do (normal baat-cheet)."
            enabled -> "Voiceprint taiyaar hai aur Voice Guardian ON hai. Live voice me owner verify hone par sensitive tools chalenge."
            else -> "Voiceprint taiyaar hai. Upar wale button se Voice Guardian ON karo."
        }

        for ((value, chip) in sensitivityChips) {
            val sel = value == sensitivity
            chip.setTextColor(if (sel) Color.WHITE else NovaUi.text)
            chip.background = NovaUi.ripple(
                this,
                if (sel) {
                    NovaUi.primaryGradient(this, 18f)
                } else {
                    NovaUi.rounded(this, NovaUi.card, 18f, NovaUi.stroke, 1f)
                }
            )
        }
        sensitivityDesc.text = VoiceGuardian.sensitivityDescription(sensitivity)

        awayButton.text = if (away) "Away Mode OFF karo" else "Away Mode ON karo"
        awayButton.isEnabled = !recording
        awayButton.alpha = if (recording) 0.55f else 1f
        accessibilityButton.visibility = if (access) View.GONE else View.VISIBLE
        awayStatus.text = when {
            away -> "Away Mode ARMED hai — anjaan awaaz par warning beep/vibrate aur 5 second me phone lock ho jayega. Band karne ke liye niche wala button dabao."
            !ready -> "Pehle ${VoiceGuardian.MIN_SAMPLES} voice samples save karo."
            !enabled -> "Pehle Voice Guardian ON karo (samples saving ke baad auto-on hota hai)."
            !mic -> "Away Mode ke liye mic permission chahiye."
            !access -> "Nova Accessibility OFF hai — iske bina phone lock nahi hoga. Pehle Accessibility ON karo."
            else -> "Taiyaar hai — Away Mode ON karo."
        }
    }

    private fun card(): LinearLayout = NovaUi.clayCard(this, 22f).apply {
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun textTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(NovaUi.text)
        textSize = 15f
        typeface = NovaUi.inter(this@VoiceGuardianActivity, 700)
        includeFontPadding = false
    }

    private fun textDesc(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(NovaUi.subtext)
        textSize = 12.5f
        typeface = NovaUi.inter(this@VoiceGuardianActivity, 400)
        setPadding(0, dp(6), 0, 0)
        setLineSpacing(0f, 1.12f)
    }

    // ---------- Enrollment ----------

    private fun startRecording() {
        if (recording || destroyed) return
        if (!VoiceGuardian.micGranted(this)) {
            pendingAction = "record"
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        val existing = VoiceGuardian.profile(this)
        if (existing != null && existing.sampleCount >= VoiceGuardian.MAX_SAMPLES) {
            toast("5 samples pehle se hain. Naya voiceprint chahiye to 'Voice hatao' dabao.")
            return
        }
        recording = true
        refreshUi()
        GuardianAudioGate.pauseForSession()
        gateHeld = true
        if (NovaWakeService.running) {
            wakePausedByEnroll = true
            NovaWakeService.pause(this)
        }
        main.postDelayed({
            if (destroyed || !recording) {
                if (gateHeld) finishMicHold()
                return@postDelayed
            }
            recordThread = Thread {
                val pcm = captureSample()
                main.post { onSampleCaptured(pcm) }
            }.apply {
                name = "nova-guardian-enroll"
                start()
            }
        }, 350L)
    }

    private fun captureSample(): ByteArray? {
        var rec: AudioRecord? = null
        try {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).let { if (it <= 0) 4096 else it }
            rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, 2048) * 2
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) return null
            activeRecord = rec
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) return null
            val out = ByteArrayOutputStream(SAMPLE_RATE * 2 * (SAMPLE_MS / 1000).toInt())
            val buf = ByteArray(640)
            val start = SystemClock.elapsedRealtime()
            while (!destroyed && SystemClock.elapsedRealtime() - start < SAMPLE_MS) {
                val n = try {
                    rec.read(buf, 0, buf.size)
                } catch (_: Throwable) {
                    -1
                }
                if (n > 0) {
                    out.write(buf, 0, n)
                } else if (n < 0) {
                    break
                }
            }
            val data = out.toByteArray()
            return if (data.size >= SAMPLE_RATE) data else null
        } catch (_: Throwable) {
            return null
        } finally {
            try {
                rec?.stop()
            } catch (_: Throwable) {
            }
            try {
                rec?.release()
            } catch (_: Throwable) {
            }
            if (activeRecord === rec) activeRecord = null
        }
    }

    private fun onSampleCaptured(pcm: ByteArray?) {
        recordThread = null
        if (destroyed) return
        recording = false
        val result = if (pcm == null) {
            null
        } else {
            VoiceGuardian.enrollSample(this, pcm)
        }
        if (result == null) {
            finishMicHold()
            toast("Recording fail — mic busy ho sakta hai. Dobara try karo.")
        } else {
            toast(result.message)
            if (result.ok && result.count >= VoiceGuardian.MIN_SAMPLES && !Prefs.voiceGuardianEnabled(this)) {
                val err = VoiceGuardian.setEnabled(this, true)
                if (err == null) {
                    toast("Voice Guardian ON ho gaya — wake aur live voice dono owner awaaz par chalenge.")
                } else {
                    toast(err)
                }
            }
            finishMicHold()
        }
        refreshUi()
    }

    private fun finishMicHold() {
        gateHeld = false
        GuardianAudioGate.resumeAfterSession()
        if (wakePausedByEnroll) {
            wakePausedByEnroll = false
            if (!VoiceGuardian.awayArmed(this) &&
                Prefs.wakeEnabled(this) &&
                Prefs.apiKey(this).isNotBlank() &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            ) {
                try {
                    if (NovaWakeService.running) NovaWakeService.restart(this)
                    else NovaWakeService.start(this)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun toggleGuardian() {
        if (recording) {
            toast("Pehle recording pura hone do.")
            return
        }
        if (VoiceGuardian.enabled(this)) {
            VoiceGuardian.setEnabled(this, false)
            toast("Voice Guardian OFF — Away Mode bhi band ho gaya")
        } else {
            val err = VoiceGuardian.setEnabled(this, true)
            if (err != null) {
                toast(err)
            } else {
                toast("Voice Guardian ON — live voice me owner verify hone par sensitive tools chalenge")
            }
        }
        if (!recording && NovaWakeService.running) NovaWakeService.restart(this)
        refreshUi()
    }

    private fun confirmRemoveVoice() {
        if (recording) {
            toast("Pehle recording pura hone do.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Voice hatao?")
            .setMessage("Saved voiceprint delete ho jayega aur Voice Guardian + Away Mode OFF ho jayenge.")
            .setPositiveButton("Hatao") { _, _ ->
                VoiceGuardian.removeProfile(this)
                if (NovaWakeService.running) NovaWakeService.restart(this)
                toast("Voiceprint hata diya — Voice Guardian OFF")
                refreshUi()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- Away Mode ----------

    private fun toggleAway() {
        if (recording) {
            toast("Pehle recording pura hone do.")
            return
        }
        if (VoiceGuardian.awayArmed(this)) {
            VoiceGuardian.disarmAway(this)
            toast("Away Mode OFF — monitoring band")
            refreshUi()
            return
        }
        if (!VoiceGuardian.enabled(this)) {
            toast("Pehle ${VoiceGuardian.MIN_SAMPLES} voice samples save karke Voice Guardian ON karo")
            return
        }
        if (!VoiceGuardian.micGranted(this)) {
            pendingAction = "away"
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        if (!NovaAccessibilityService.isEnabled(this)) {
            pendingAwayArm = true
            toast("Away Mode ke liye Nova Accessibility ON karo (Settings > Accessibility > Nova)")
            openAccessibilitySettings()
            return
        }
        val err = VoiceGuardian.armAway(this)
        if (err != null) {
            toast(err)
        } else {
            toast("Away Mode ARMED — anjaan awaaz par 5 second me phone lock hoga")
        }
        refreshUi()
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            try {
                startActivity(
                    Intent(Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
                toast("Settings open nahi hui")
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            val action = pendingAction
            pendingAction = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                when (action) {
                    "record" -> startRecording()
                    "away" -> toggleAway()
                }
            } else {
                toast("Mic permission ke bina Voice Guardian kaam nahi karega")
            }
            refreshUi()
        }
    }

    private fun dp(value: Int): Int = NovaUi.dp(this, value)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
