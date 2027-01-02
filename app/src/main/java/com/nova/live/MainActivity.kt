package com.nova.live

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.graphics.drawable.RippleDrawable
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        private const val REQ_MIC = 7
        private const val REQ_NOTIF = 8
        private const val REQ_CAMERA = 9
        private const val REQ_WAKE = 10
        private const val REQ_PHONE = 11
        private const val REQ_CALENDAR = 12
        private const val REQ_ASSIST = 12
        private const val REQ_ASSIST_SETTINGS = 13
        private const val REQ_TERMUX = 14
        private const val REQ_SMS_READ = 15
        private const val REQ_WRITE_CONTACTS = 16
        private const val REQ_LOCATION = 17
        private const val REQ_CALL_LOG = 18
        private const val REQ_MEDIA = 19
        private const val REQ_MIC_SETTINGS = 20
        private const val REQ_CALL_ROLE = 22
        private const val REQ_HEALTH = 23
        private const val REQ_FILES = 24
        private const val REQ_ONBOARD_ALL = 25
        const val EXTRA_SETUP_WAKE = "nova_setup_wake"
        const val ACTION_TALK_TO_NOVA = "com.nova.live.action.TALK_TO_NOVA"

        @Volatile
        var foreground: Boolean = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val hudRefresh = Runnable {
        if (overlayKind == "ultron_hud" && resumed && !isFinishing && !isDestroyed) renderUltronHud()
    }

    private lateinit var root: FrameLayout
    private var wakeEdge: WakeEdgeView? = null
    private lateinit var orb: HeroAvatarView
    private lateinit var status: TextView
    private lateinit var messages: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var historyScroll: ScrollView
    private lateinit var historyBox: LinearLayout
    private lateinit var hudScroll: ScrollView
    private lateinit var hudBox: LinearLayout
    private lateinit var agentScroll: ScrollView
    private lateinit var agentBox: LinearLayout
    private lateinit var agentBar: LinearLayout
    private lateinit var agentBarText: TextView
    private var lastAgentRev = -1
    private var agentBarKey = ""
    private lateinit var inputRow: LinearLayout
    private lateinit var chatInput: EditText
    private lateinit var emptyHint: TextView
    private lateinit var diagBanner: TextView
    private lateinit var homePage: HomePage
    private lateinit var yaadeinPage: YaadeinPage
    private lateinit var scanPage: ScanPage
    private lateinit var settingsUi: SettingsUi
    private lateinit var onboardingUi: OnboardingUi
    private var onboardingFromSettings = false
    private lateinit var overlayHost: FrameLayout
    private lateinit var homeView: View
    private lateinit var scanView: View
    private lateinit var yaadeinView: View
    private lateinit var chatPage: View
    private lateinit var voiceFab: FrameLayout
    private lateinit var voiceFabIcon: NovaIconView
    private lateinit var voiceFabLabel: TextView
    private lateinit var voicePulse: VoicePulseView
    private lateinit var drawer: NovaDrawer
    private var audioFocusRequest: AudioFocusRequest? = null
    private val navTabs = mutableListOf<LinearLayout>()
    private val navIcons = mutableListOf<NovaIconView>()
    private val navLabels = mutableListOf<TextView>()
    private var activeTab = 0
    private var overlayKind: String? = null
    private var overlayCategory: String? = null

    @Volatile
    private var audioProblem: String? = null

    @Volatile
    private var micActive = false

    private val diagListener: () -> Unit = { refreshDiag() }

    private val healthTick = object : Runnable {
        override fun run() {
            refreshDiag()
            refreshAgentUi()
            if (resumed) main.postDelayed(this, 1500L)
        }
    }

    @Volatile
    private var session: LiveSession? = null

    @Volatile
    private var audio: AudioEngine? = null

    private var userWantsSession = false
    private var chatOnly = false
    private var sessionToolQuery: String? = null
    private var sessionReady = false
    private var reconnects = 0
    private var liveModelIndex = 0
    private var recoverScheduled = false
    private var sessionGeneration = 0
    private var userBubble: TextView? = null
    private var modelBubble: TextView? = null
    private var resumed = false
    private var startupRecorded = false
    private var appliedThemeId: String = ""
    private var wakeFailed = false
    private var wakeToastShown = false
    private var pendingWake = false
    private var pendingWakeQuery: String? = null
    private var pendingWakeUltron = false
    private var wakeQuery: String? = null
    private var setupWakeRequested = false
    private var pendingWidgetAction: String? = null
    private var pendingSharePrompt: String? = null
    private var batteryHintShown = false
    private var slowNetworkWarned = false

    private val liveListener = object : LiveSession.Listener {
        override fun onOpen() {
            main.post { if (userWantsSession) setStatus("CONNECT HO RAHI HU…") }
        }

        override fun onSetupComplete() {
            main.post {
                if (!userWantsSession) return@post
                reconnects = 0
                sessionReady = true
                Diag.resolve(this@MainActivity, "Connection")
                val query = wakeQuery
                wakeQuery = null
                if (chatOnly) {
                    orb.state = OrbView.State.IDLE
                    setStatus("CHAT MODE")
                } else {
                    orb.state = OrbView.State.LISTENING
                    setStatus("SUN RAHI HU…")
                    NovaWakeService.pause(this@MainActivity)
                    GuardianAudioGate.pauseForSession()
                    ensureAudio().start()
                }
                if (!query.isNullOrBlank()) {
                    appendBubble(query, true)
                    setStatus("SOCH RAHI HU…")
                    session?.sendText(query)
                }
            }
        }

        override fun onAudio(pcm: ByteArray) {
            audio?.queuePcm(pcm)
        }

        override fun onInputText(text: String) {
            main.post {
                if (userWantsSession) appendBubble(text, true)
            }
        }

        override fun onOutputText(text: String) {
            main.post {
                if (!userWantsSession) return@post
                if (chatOnly) setStatus("LIKH RAHI HU…")
                appendBubble(text, false)
            }
        }

        override fun onTurnComplete() {
            main.post {
                val answer = modelBubble?.text?.toString()?.trim().orEmpty()
                if (answer.isNotEmpty()) {
                    HistoryStore.add(this@MainActivity, "Nova", answer, Prefs.persona(this@MainActivity).id)
                }
                userBubble = null
                modelBubble = null
                if (userWantsSession && chatOnly) {
                    orb.state = OrbView.State.IDLE
                    setStatus("CHAT MODE")
                }
            }
        }

        override fun onInterrupted() {
            main.post {
                audio?.interruptPlayback()
                if (!userWantsSession) return@post
                modelBubble = null
                setStatus(if (chatOnly) "CHAT MODE" else "SUN RAHI HU…")
            }
        }

        override fun onGoAway() {
            main.post {
                if (!userWantsSession) return@post
                setStatus("CONNECT HO RAHI HU…")
                handleSocketFailure("goAway — server session closing")
            }
        }

        override fun onToolCalls(calls: List<LiveSession.ToolCall>) {
            main.post {
                if (!userWantsSession) return@post
                for (call in calls) dispatchLiveToolCall(call)
            }
        }

        override fun onClosed(reason: String) {
            main.post { if (userWantsSession) handleSocketFailure(reason) }
        }

        override fun onError(message: String) {
            main.post { if (userWantsSession) handleSocketFailure(message) }
        }

        override fun onSlowNetwork(kbps: Double) {
            main.post {
                if (!userWantsSession || slowNetworkWarned) return@post
                slowNetworkWarned = true
                val rate = kbps.toInt()
                Diag.report(this@MainActivity, "Connection", "Slow network: ~${rate}kbps during Live audio")
                toast("Network slow hai (~${rate}kbps) — voice stutter kar sakti hai, text chat try karo")
            }
        }
    }

    private inner class CurrentLiveListener : LiveSession.Listener {
        lateinit var owner: LiveSession
        private fun isCurrent(): Boolean = session === owner

        override fun onOpen() {
            if (isCurrent()) liveListener.onOpen()
        }

        override fun onSetupComplete() {
            if (isCurrent()) liveListener.onSetupComplete()
        }

        override fun onAudio(pcm: ByteArray) {
            if (isCurrent()) liveListener.onAudio(pcm)
        }

        override fun onInputText(text: String) {
            if (isCurrent()) liveListener.onInputText(text)
        }

        override fun onOutputText(text: String) {
            if (isCurrent()) liveListener.onOutputText(text)
        }

        override fun onTurnComplete() {
            if (isCurrent()) liveListener.onTurnComplete()
        }

        override fun onInterrupted() {
            if (isCurrent()) liveListener.onInterrupted()
        }

        override fun onGoAway() {
            if (isCurrent()) liveListener.onGoAway()
        }

        override fun onToolCalls(calls: List<LiveSession.ToolCall>) {
            if (isCurrent()) liveListener.onToolCalls(calls)
        }

        override fun onClosed(reason: String) {
            if (isCurrent()) liveListener.onClosed(reason)
        }

        override fun onError(message: String) {
            if (isCurrent()) liveListener.onError(message)
        }

        override fun onSlowNetwork(kbps: Double) {
            if (isCurrent()) liveListener.onSlowNetwork(kbps)
        }
    }

    private fun handleToolResult(result: JSONObject) {
        if (result.optBoolean("needs_camera_permission")) {
            Diag.report(this, "Permission", "Camera permission chahiye (take_photo ke liye)")
            ensureCameraPermission()
        }
        if (result.optBoolean("needs_accessibility")) {
            Diag.report(this, "Permission", "Accessibility off hai: Settings → Accessibility → Nova on karo")
            toast("Nova Accessibility on karo: Settings → Accessibility → Nova")
        }
        if (result.optBoolean("needs_write_settings")) {
            Diag.report(this, "Permission", "Modify system settings permission chahiye (brightness ke liye)")
            ensureWriteSettings()
        }
        if (result.optBoolean("needs_notification_access")) {
            Diag.report(this, "Permission", "Notification access chahiye: Settings → Notification access → Nova")
            toast("Nova ko notification access do: Settings → Notification access → Nova")
            openNotificationAccessPage()
        }
        if (result.optBoolean("needs_dnd_access")) {
            Diag.report(this, "Permission", "Do Not Disturb access chahiye")
            toast("Nova ko Do Not Disturb access do")
            openDndAccessPage()
        }
        if (result.optBoolean("needs_calendar_permission")) {
            Diag.report(this, "Permission", "Calendar permission chahiye (calendar tool ke liye)")
            ensureCalendarPermission()
        }
        if (result.optBoolean("needs_read_sms_permission")) {
            Diag.report(this, "Permission", "SMS read permission chahiye (read_sms ke liye)")
            ensureSmsReadPermission()
        }
        if (result.optBoolean("needs_write_contacts_permission")) {
            Diag.report(this, "Permission", "Write contacts permission chahiye (add_contact ke liye)")
            ensureWriteContactsPermission()
        }
        if (result.optBoolean("needs_location_permission")) {
            Diag.report(this, "Permission", "Location permission chahiye (location tool ke liye)")
            ensureLocationPermission()
        }
        if (result.optBoolean("needs_call_log_permission")) {
            Diag.report(this, "Permission", "Call log permission chahiye (call_log ke liye)")
            ensureCallLogPermission()
        }
        if (result.optBoolean("needs_media_permission")) {
            Diag.report(this, "Permission", "Photos/Media permission chahiye (media_gallery ke liye)")
            ensureMediaPermission()
        }
        if (result.optBoolean("needs_files_permission")) {
            Diag.report(this, "Permission", "Files access chahiye (read_file/list_files ke liye)")
            ensureFilesAccess()
        }
        if (result.optBoolean("needs_overlay_permission")) {
            Diag.report(this, "Permission", "Display over other apps permission chahiye (floating_bubble ke liye)")
            toast("Nova ko 'Display over other apps' permission do")
            ensureOverlayPermission()
        }
        if (result.optBoolean("needs_health_permission")) {
            Diag.report(this, "Permission", "Health Connect permission chahiye (health_data ke liye)")
            ensureHealthPermissions()
        }
        if (result.optBoolean("needs_health_connect")) {
            Diag.report(this, "Permission", "Health Connect app installed/available nahi hai")
            openHealthConnectStore()
        }
        if (result.optBoolean("needs_usage_access")) {
            Diag.report(this, "Permission", "Usage access chahiye (screen_time ke liye)")
            ensureUsageAccess()
        }
        if (result.optBoolean("needs_termux_permission")) {
            Diag.report(this, "Permission", "Termux RUN_COMMAND permission chahiye (APK build/commands ke liye)")
            ensureTermuxPermission()
        }
        if (result.optBoolean("needs_termux_install")) {
            toast("Termux install karo, phir Nova se dobara bolo")
        }
        if (result.optBoolean("needs_termux_external_apps")) {
            toast("Termux me allow-external-apps=true karo, phir Termux restart karo")
        }
        ensurePhonePermissions(result)
        if (result.optBoolean("notification_permission_needed")) {
            ensureNotificationPermission()
        }
    }

    private fun dispatchLiveToolCall(call: LiveSession.ToolCall) {
        val guardianBlock = VoiceGuardian.gateTool(this, call.name)
        if (guardianBlock != null) {
            handleToolResult(guardianBlock)
            session?.sendToolResponses(listOf(call to guardianBlock))
            return
        }
        val policy = ToolPolicy.policy(this, call.name)
        if (policy == ToolPolicy.BLOCK) {
            val res = JSONObject().put("ok", false)
                .put("error", "Tool '${call.name}' is blocked by user settings. Do not use it; tell the user it is blocked in Nova settings.")
            handleToolResult(res)
            session?.sendToolResponses(listOf(call to res))
            return
        }
        if (policy == ToolPolicy.CONFIRM) {
            showToolConfirm(call.name, ToolPolicy.argsSummary(call.args)) { allow ->
                main.post {
                    if (!userWantsSession) return@post
                    if (allow) {
                        runLiveToolCall(call)
                    } else {
                        val res = JSONObject().put("ok", false)
                            .put("error", "User denied permission for '${call.name}'. Do not retry; tell the user it was cancelled.")
                        handleToolResult(res)
                        session?.sendToolResponses(listOf(call to res))
                    }
                }
            }
            return
        }
        runLiveToolCall(call)
    }

    private fun runLiveToolCall(call: LiveSession.ToolCall) {
        executeLiveCall(call) { result ->
            if (!userWantsSession) return@executeLiveCall
            handleToolResult(result)
            session?.sendToolResponses(listOf(call to result))
        }
    }

    private fun executeLiveCall(call: LiveSession.ToolCall, onResult: (JSONObject) -> Unit) {
        when (call.name) {
            "take_photo" -> {
                val front = call.args.optString("camera").trim().lowercase() == "front"
                CameraCapture.capture(this, front) { result -> main.post { onResult(result) } }
            }
            "camera_vision" -> {
                val mode = call.args.optString("mode").trim().lowercase().ifEmpty { "look" }
                if (mode == "stop") {
                    val result = CameraVision.stop()
                    toast("Camera band")
                    onResult(result)
                } else if (mode == "start") {
                    val front = call.args.optString("camera").trim().lowercase() == "front"
                    CameraVision.start(
                        this,
                        front,
                        call.args.optInt("duration_seconds", 20),
                        onFrame = { frame -> session?.sendVideoFrame(frame) }
                    ) { result ->
                        main.post {
                            if (userWantsSession && result.optBoolean("ok")) toast("Camera live on — point karo")
                            onResult(result)
                        }
                    }
                } else {
                    ToolRunner.executeAsync(this, call.name, call.args) { result ->
                        main.post { onResult(result) }
                    }
                }
            }
            "live_screen" -> {
                val action = call.args.optString("action").trim().lowercase().ifEmpty { "start" }
                when (action) {
                    "stop" -> onResult(LiveScreenShare.stop(this))
                    "status" -> onResult(LiveScreenShare.statusJson())
                    else -> {
                        val mode = LiveScreenCore.normalizeMode(call.args.optString("mode"))
                        var announced = false
                        val res = LiveScreenShare.start(
                            this,
                            mode,
                            call.args.optInt("duration_seconds", 0),
                            call.args.optInt("fps", 0)
                        ) { frame ->
                            if (!announced) {
                                announced = true
                                session?.sendText(LiveScreenCore.livePrompt(mode))
                            }
                            session?.sendVideoFrame(frame)
                        }
                        if (res.optBoolean("ok") && !res.optBoolean("already")) {
                            main.post { toast("Screen share permission allow karo") }
                        }
                        onResult(res)
                    }
                }
            }
            else -> {
                if (ToolRunner.isAsync(call.name)) {
                    ToolRunner.executeAsync(this, call.name, call.args) { result ->
                        main.post { onResult(result) }
                    }
                } else {
                    onResult(ToolRunner.execute(this, call.name, call.args))
                }
            }
        }
    }

    private fun showToolConfirm(tool: String, summary: String, callback: (Boolean) -> Unit) {
        if (isFinishing || isDestroyed) {
            callback(false)
            return
        }
        val answered = java.util.concurrent.atomic.AtomicBoolean(false)
        val finish: (Boolean) -> Unit = { allow ->
            if (answered.compareAndSet(false, true)) callback(allow)
        }
        try {
            AlertDialog.Builder(this)
                .setTitle("Nova permission maang rahi hai")
                .setMessage("${ToolPolicy.describe(tool)} ($tool)\n\n$summary\n\nAllow karein?")
                .setPositiveButton("Allow") { d, _ ->
                    d.dismiss()
                    finish(true)
                }
                .setNegativeButton("Deny") { d, _ ->
                    d.dismiss()
                    finish(false)
                }
                .setOnCancelListener { finish(false) }
                .show()
        } catch (_: Throwable) {
            finish(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        appliedThemeId = Theme.palette.id
        Prefs.normalizeLanguage(this)
        applyWindowTheme()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContentView(buildUi())
        EmotionStore.onChange = {
            main.post {
                if (isDestroyed) return@post
                if (::homePage.isInitialized) homePage.syncMood()
                if (::orb.isInitialized) orb.mood = EmotionStore.state(this).mood
            }
        }
        Prefs.onPersonaChanged = {
            main.post {
                if (isDestroyed) return@post
                if (::homePage.isInitialized) homePage.applyPersona()
                val newTheme = Theme.palette.id
                if (newTheme != appliedThemeId && !userWantsSession && overlayKind != "onboarding") {
                    appliedThemeId = newTheme
                    try {
                        recreate()
                    } catch (_: Throwable) {
                    }
                }
                val live = session
                if (userWantsSession && !chatOnly && live != null && sessionReady) {
                    val wantVoice = Prefs.get(this).getString(Prefs.KEY_VOICE, Prefs.DEFAULT_VOICE)
                        ?: Prefs.DEFAULT_VOICE
                    if (wantVoice != live.voiceName) {
                        val handle = live.resumptionHandle
                        main.postDelayed({
                            if (isDestroyed || !userWantsSession) return@postDelayed
                            if (session === live && sessionReady) {
                                setStatus("VOICE SWITCH…")
                                connectWebSocket(handle)
                            }
                        }, 900L)
                    }
                }
            }
        }
        registerTalkShortcut()
        Diag.addListener(diagListener)
        Diag.consumeCrash(this)?.let { trace ->
            val first = trace.lineSequence().firstOrNull().orEmpty().take(180)
            if (first.isNotBlank()) {
                Diag.report(this, "Crash", "Pichhli baar app crash hui: $first")
            }
        }
        if (Prefs.apiKey(this).isBlank()) {
            Diag.report(this, "Setup", "Gemini API key set nahi hai")
            setStatus("Settings me Gemini API key set karo")
        } else {
            Diag.resolve(this, "Setup")
            setStatus("STANDBY")
        }
        refreshDiag()
        if (OnboardingCore.shouldShow(Prefs.onboardingDone(this), Prefs.apiKey(this).isNotBlank())) {
            showOnboarding()
        } else if (!Prefs.onboardingDone(this)) {
            Prefs.setOnboardingDone(this, true)
        }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        foreground = false
        ConfirmBus.handler = null
        main.removeCallbacks(healthTick)
        main.removeCallbacks(hudRefresh)
        wakeEdge?.let {
            it.clearFlash()
            it.visibility = View.GONE
        }
        updateAvatarPlayback()
        if (::scanPage.isInitialized) scanPage.onPause()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        foreground = true
        NovaWakeService.stopHeadlessForUi()
        if (!startupRecorded) {
            startupRecorded = true
            val base = NovaApp.processStartElapsed
            if (base > 0L) {
                try {
                    Diag.recordStartup(this, SystemClock.elapsedRealtime() - base)
                } catch (_: Throwable) {
                }
            }
        }
        ConfirmBus.handler = { tool, summary, callback ->
            main.post {
                if (isFinishing || isDestroyed) callback(false) else showToolConfirm(tool, summary, callback)
            }
        }
        wakeFailed = false
        refreshWakeEdge()
        updateAvatarPlayback()
        if (VoiceGuardian.awayArmed(this) && !VoiceGuardianService.running) {
            VoiceGuardianService.start(this)
        }
        if (::homePage.isInitialized) homePage.refresh()
        if (::scanPage.isInitialized) scanPage.onResume()
        if (::onboardingUi.isInitialized) onboardingUi.refreshPermissions()
        maybeAskTermuxPermission()
        handleWakeExtras(intent)
        if (pendingWidgetAction != null) consumePendingWidgetAction()
        if (setupWakeRequested) {
            setupWakeRequested = false
            handleSetupWake()
        }
        if (pendingWake) {
            consumePendingWake()
        } else if (!userWantsSession) {
            val wakeError = NovaWakeService.lastError
            if (wakeError != null) {
                wakeFailed = true
                if (!wakeToastShown) {
                    wakeToastShown = true
                    toast(wakeError)
                }
                setStatus("STANDBY")
            } else if (Prefs.apiKey(this).isBlank()) {
                setStatus("Settings me Gemini API key set karo")
            } else if (!maybeStartWake()) {
                setStatus("STANDBY")
            }
        }
        main.removeCallbacks(healthTick)
        main.post(healthTick)
        refreshDiag()
        lastAgentRev = -1
        refreshAgentUi()
        if (overlayKind == "ultron_hud") renderUltronHud()
    }

    private fun applyWindowTheme() {
        val p = Theme.palette
        window.statusBarColor = p.bg
        window.navigationBarColor = p.bg
        try {
            val flags = window.decorView.systemUiVisibility
            val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = if (p.light) flags or light else flags and light.inv()
        } catch (_: Throwable) {
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWakeExtras(intent)
        if (resumed && pendingWake) {
            main.post { consumePendingWake() }
        }
        if (resumed && pendingWidgetAction != null) {
            main.post { consumePendingWidgetAction() }
        }
    }

    private fun handleWakeExtras(source: Intent?) {
        if (source == null) return
        if (source.action == Intent.ACTION_SEND || source.action == Intent.ACTION_SEND_MULTIPLE) {
            try {
                val shared = ShareInbox.capture(this, source)
                if (shared != null) pendingSharePrompt = shared.prompt
            } catch (_: Throwable) {
            }
            source.action = null
            source.removeExtra(Intent.EXTRA_TEXT)
            source.removeExtra(Intent.EXTRA_STREAM)
            source.removeExtra(Intent.EXTRA_SUBJECT)
            source.removeExtra(Intent.EXTRA_TITLE)
            if (resumed) main.post { consumePendingShare() }
            return
        }
        val wakeExtra = source.getBooleanExtra(NovaWakeService.EXTRA_WAKE, false)
        val action = source.action
        if (action == ACTION_TALK_TO_NOVA || action == Intent.ACTION_ASSIST || wakeExtra) {
            try {
                (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                    ?.cancel(NovaWakeService.TRIGGER_NOTIFICATION_ID)
            } catch (_: Throwable) {
            }
        }
        if (action == ACTION_TALK_TO_NOVA || action == Intent.ACTION_ASSIST) {
            source.action = null
            pendingWake = true
        }
        if (wakeExtra) {
            source.removeExtra(NovaWakeService.EXTRA_WAKE)
            pendingWake = true
        }
        val query = source.getStringExtra(NovaWakeService.EXTRA_WAKE_QUERY)
        if (!query.isNullOrBlank()) {
            source.removeExtra(NovaWakeService.EXTRA_WAKE_QUERY)
            pendingWakeQuery = query.trim()
        }
        if (source.getBooleanExtra(NovaWakeService.EXTRA_WAKE_ULTRON, false)) {
            source.removeExtra(NovaWakeService.EXTRA_WAKE_ULTRON)
            pendingWakeUltron = true
        }
        if (source.getBooleanExtra(EXTRA_SETUP_WAKE, false)) {
            source.removeExtra(EXTRA_SETUP_WAKE)
            setupWakeRequested = true
        }
        when (action) {
            NovaWidgetProvider.ACTION_WIDGET_CHAT,
            NovaWidgetProvider.ACTION_WIDGET_SCAN,
            NovaWidgetProvider.ACTION_WIDGET_AGENT,
            NovaWidgetProvider.ACTION_WIDGET_VOICE -> {
                pendingWidgetAction = action
                source.action = null
            }
        }
        if (pendingSharePrompt != null && resumed) {
            main.post { consumePendingShare() }
        }
    }

    private fun consumePendingShare() {
        val prompt = pendingSharePrompt ?: return
        pendingSharePrompt = null
        if (prompt.isBlank()) return
        if (!::chatInput.isInitialized) {
            pendingSharePrompt = prompt
            main.postDelayed({ consumePendingShare() }, 300L)
            return
        }
        chatWith(prompt, true)
    }

    private fun consumePendingWidgetAction() {
        val action = pendingWidgetAction ?: return
        pendingWidgetAction = null
        if (!::homeView.isInitialized) {
            toast("Thoda ruko…")
            return
        }
        when (action) {
            NovaWidgetProvider.ACTION_WIDGET_CHAT -> selectTab(4)
            NovaWidgetProvider.ACTION_WIDGET_SCAN -> selectTab(1)
            NovaWidgetProvider.ACTION_WIDGET_AGENT -> {
                if (::settingsUi.isInitialized) showAgentPage() else toast("Thoda ruko…")
            }
            NovaWidgetProvider.ACTION_WIDGET_VOICE -> selectTab(2)
        }
    }

    private fun registerTalkShortcut() {
        try {
            val manager = getSystemService(Context.SHORTCUT_SERVICE) as? ShortcutManager ?: return
            if (manager.isRateLimitingActive) return
            val intent = Intent(this, MainActivity::class.java)
                .setAction(ACTION_TALK_TO_NOVA)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val shortcut = ShortcutInfo.Builder(this, "nova_talk")
                .setShortLabel("Talk to Nova")
                .setLongLabel("Talk to Nova — bolo 'Nova'")
                .setIcon(Icon.createWithResource(this, R.drawable.ic_launcher_fg))
                .setIntent(intent)
                .build()
            manager.dynamicShortcuts = listOf(shortcut)
        } catch (_: Throwable) {
        }
    }

    private fun consumePendingWake() {
        if (!pendingWake) return
        pendingWake = false
        flashWakeEdge(pendingWakeUltron)
        handleWakeWord()
    }

    fun refreshWakeEdge() {
        val edge = wakeEdge ?: return
        val on = Prefs.wakeOrb(this)
        edge.idleEnabled = on
        if (on && resumed) {
            edge.visibility = View.VISIBLE
            edge.bringToFront()
        } else {
            edge.visibility = View.GONE
            edge.clearFlash()
        }
    }

    private fun flashWakeEdge(ultron: Boolean) {
        if (!Prefs.wakeOrb(this)) return
        val edge = wakeEdge ?: return
        if (edge.visibility != View.VISIBLE) edge.visibility = View.VISIBLE
        edge.idleEnabled = true
        edge.bringToFront()
        edge.flash(ultron)
    }

    private fun wakePermissionIssues(): Array<String> {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.POST_NOTIFICATIONS)
        return need.toTypedArray()
    }

    private fun handleSetupWake() {
        if (!Prefs.wakeEnabled(this)) Prefs.setWakeEnabled(this, true)
        val ask = wakePermissionIssues()
        if (ask.isNotEmpty()) {
            requestPermissions(ask, REQ_WAKE)
            return
        }
        if (Prefs.apiKey(this).isBlank()) {
            setStatus("Settings me Gemini API key set karo")
            openSettingsUi()
            return
        }
        wakeFailed = false
        if (!maybeStartWake()) setStatus("STANDBY")
    }

    override fun onDestroy() {
        userWantsSession = false
        EmotionStore.onChange = null
        Prefs.onPersonaChanged = null
        sessionGeneration++
        recoverScheduled = false
        ConfirmBus.handler = null
        main.removeCallbacks(healthTick)
        Diag.removeListener(diagListener)
        main.removeCallbacksAndMessages(null)
        if (::scanPage.isInitialized) scanPage.onDestroy()
        CameraVision.stop()
        try {
            LiveScreenShare.stop(this)
        } catch (_: Throwable) {
        }
        session?.disconnect()
        session = null
        VoiceGuardian.endLiveSession()
        audio?.stop()
        audio = null
        GuardianAudioGate.resumeAfterSession()
        exitVoiceCallMode()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try {
            if (Prefs.wakeEnabled(this) && Prefs.apiKey(this).isNotBlank() &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                NovaWakeService.resume(this)
            } else {
                NovaWakeService.stop(this)
            }
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    private fun buildUi(): View {
        root = FrameLayout(this).apply {
            background = NovaBackgroundDrawable(this@MainActivity)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(column, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // top bar: menu, logo, bell
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(2))
        }
        topBar.addView(NovaUi.iconButton(this, "menu", 44, NovaUi.text, NovaUi.card) { openMenu() })
        val logoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
            }
        }
        logoRow.addView(TextView(this).apply {
            text = "Nova"
            setTextColor(NovaUi.text)
            textSize = 25f
            typeface = NovaUi.inter(this@MainActivity, 700)
            letterSpacing = -0.01f
            includeFontPadding = false
        })
        topBar.addView(logoRow)
        topBar.addView(NovaUi.iconButton(this, "bell", 44, NovaUi.text, NovaUi.card) { showBellSheet() })
        column.addView(topBar)

        diagBanner = TextView(this).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER
            textSize = 11.5f
            typeface = NovaUi.inter(this@MainActivity, 500)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            maxLines = 2
            setOnClickListener { showDiagDialog() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(16), dp(2), dp(16), dp(2))
            }
        }
        column.addView(diagBanner)

        val pageHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        column.addView(pageHost)

        // Home page
        homePage = HomePage(
            this,
            onQuick = { handleQuick(it) },
            onVoice = { toggleVoice() },
            onSend = { text -> chatWith(text, true) },
            onAttach = { showAttachSheet() },
            onUltronHud = { showUltronHudPage() }
        )
        orb = homePage.avatar
        homeView = homePage.view()
        status = homePage.status
        pageHost.addView(homeView, pageFrame())

        // Vision Scan page
        scanPage = ScanPage(this)
        scanView = scanPage.view()
        scanView.visibility = View.GONE
        pageHost.addView(scanView, pageFrame())

        // Yaadein page
        yaadeinPage = YaadeinPage(this, onChatPrompt = { prompt -> chatWith(prompt, false) })
        yaadeinView = yaadeinPage.view()
        yaadeinView.visibility = View.GONE
        pageHost.addView(yaadeinView, pageFrame())

        // Chat page
        chatPage = buildChatPage()
        chatPage.visibility = View.GONE
        pageHost.addView(chatPage, pageFrame())

        // bottom dock (SK AI style)
        val navOuter = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(dp(14), dp(6), dp(14), dp(12))
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(10), dp(6), dp(10))
            background = if (Glass.active()) Glass.dock(this@MainActivity)
            else NovaUi.rounded(this@MainActivity, NovaUi.card, 30f, Clay.withAlpha(NovaUi.blue, 28), 1f)
            elevation = dp(if (Glass.active()) 12 else 8).toFloat()
            clipChildren = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        navTabs.clear()
        navIcons.clear()
        navLabels.clear()
        addNavItem(nav, "home", "Home", 0)
        addNavItem(nav, "scan", "Scan", 1)
        val voiceWrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f)
            clipChildren = false
        }
        voicePulse = VoicePulseView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(116), dp(116), Gravity.CENTER)
            translationY = -dp(10).toFloat()
        }
        voiceWrap.addView(voicePulse)
        voiceFab = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER)
            translationY = -dp(10).toFloat()
            setOnClickListener { toggleVoice() }
        }
        voiceFabLabel = TextView(this).apply {
            text = "N"
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = NovaUi.inter(this@MainActivity, 700)
            includeFontPadding = false
            gravity = Gravity.CENTER
        }
        voiceFab.addView(voiceFabLabel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        ))
        voiceFabIcon = NovaIconView(this).apply {
            name = "stop"
            tint = NovaUi.accent
            visibility = View.GONE
        }
        voiceFab.addView(voiceFabIcon, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        voiceWrap.addView(voiceFab)
        nav.addView(voiceWrap)
        addNavItem(nav, "memory", "Yaadein", 3)
        addNavItem(nav, "chat", "Chat", 4)
        navOuter.addView(nav)
        column.addView(navOuter)

        overlayHost = FrameLayout(this).apply {
            visibility = View.GONE
            background = NovaBackgroundDrawable(this@MainActivity)
        }
        root.addView(overlayHost, pageFrame())

        drawer = NovaDrawer(this, root) { action -> handleDrawerAction(action) }

        wakeEdge = WakeEdgeView(this).apply {
            visibility = View.GONE
            idleEnabled = Prefs.wakeOrb(this@MainActivity)
        }
        root.addView(wakeEdge, pageFrame())

        settingsUi = SettingsUi(this, settingsHost)
        onboardingUi = OnboardingUi(
            this,
            onRequestPermission = { kind -> settingsHost.settingsPermission(kind) },
            onRequestAllRuntime = { ensureAllOnboardingRuntimePermissions() },
            onFinish = { finishOnboarding() }
        )
        updateStartButton(userWantsSession)
        selectTab(0)
        return root
    }

    private fun pageFrame(): FrameLayout.LayoutParams = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun addNavItem(nav: LinearLayout, icon: String, label: String, index: Int) {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(2), dp(8), dp(2), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, dp(62), 1f)
            clipToOutline = true
            setOnClickListener { selectTab(index) }
        }
        val ic = NovaIconView(this).apply {
            name = icon
            tint = NovaUi.text
        }
        item.addView(ic, LinearLayout.LayoutParams(dp(23), dp(23)))
        val tv = TextView(this).apply {
            text = label
            setTextColor(NovaUi.text)
            textSize = 11.5f
            typeface = NovaUi.inter(this@MainActivity, 600)
            setPadding(0, dp(4), 0, 0)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        item.addView(tv)
        navTabs.add(item)
        navIcons.add(ic)
        navLabels.add(tv)
        nav.addView(item)
    }

    private fun buildChatPage(): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(4))
        }

        // quick chips
        val chipsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }
        val chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chips = listOf<Pair<String, () -> Unit>>(
            "Open YouTube" to { openAppByName("com.google.android.youtube", "YouTube") },
            "More Music" to { handleQuick("music") },
            "Aaj ka weather" to { chatWith("Aaj ka mausam kaisa hai?", true) },
            "Yaad rakho…" to { chatWith("Yaad rakho: ", false) },
            "Kya kar rahi ho?" to { chatWith("Kya kar rahi ho?", true) }
        )
        for ((label, action) in chips) {
            val chip = NovaUi.chip(this, label, false) { action() }
            chipsRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) })
        }
        chipsScroll.addView(chipsRow)
        page.addView(chipsScroll)

        chatScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
        messages = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        emptyHint = TextView(this).apply {
            text = "Bolo — baaki Nova karegi.\n'Nova' bolo, mic dabao ya niche type karke baat karo."
            setTextColor(NovaUi.subtext)
            textSize = 14.5f
            typeface = NovaUi.inter(this@MainActivity, 400)
            gravity = Gravity.CENTER
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(12), dp(32), dp(12), dp(32))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        messages.addView(emptyHint)
        chatScroll.addView(messages)
        page.addView(chatScroll)

        agentBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(4), dp(6), dp(4))
            background = NovaUi.rounded(this@MainActivity, NovaUi.card, 16f, NovaUi.accent, 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        agentBarText = TextView(this).apply {
            setTextColor(NovaUi.accent)
            textSize = 11.5f
            typeface = NovaUi.inter(this@MainActivity, 600)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        agentBar.addView(agentBarText)
        val stopAgentBtn = NovaUi.softButton(this, "STOP", NovaUi.danger, { stopRunningAgent() }, 34)
        agentBar.addView(stopAgentBtn)
        page.addView(agentBar)

        inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        inputRow.addView(NovaUi.iconButton(this, "smile", 42, NovaUi.subtext, NovaUi.card) { showEmojiPicker() })
        chatInput = EditText(this).apply {
            hint = "Nova se kuch bhi poochho…"
            setTextColor(NovaUi.text)
            setHintTextColor(NovaUi.subtext)
            textSize = 14.5f
            typeface = NovaUi.inter(this@MainActivity, 400)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 4
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = NovaUi.rounded(this@MainActivity, NovaUi.card, 22f, NovaUi.stroke, 1f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(6)
                rightMargin = dp(6)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendChatMessage()
                    true
                } else {
                    false
                }
            }
        }
        inputRow.addView(chatInput)
        inputRow.addView(NovaUi.iconButton(this, "mic", 42, NovaUi.accent, NovaUi.card) { toggleVoice() })
        val sendBtn = NovaUi.iconButton(this, "send", 42, Color.WHITE, NovaUi.accent) { sendChatMessage() }.apply {
            background = NovaUi.ripple(
                this@MainActivity,
                NovaUi.primaryGradient(this@MainActivity, 21f),
                Clay.withAlpha(Color.WHITE, 70)
            )
        }
        inputRow.addView(sendBtn, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(6) })
        page.addView(inputRow)
        return page
    }

    private fun selectTab(index: Int) {
        if (index == 2) {
            toggleVoice()
            return
        }
        if (::overlayHost.isInitialized && overlayHost.visibility == View.VISIBLE) {
            closeOverlay()
        }
        activeTab = index
        if (!::homeView.isInitialized) return
        homeView.visibility = if (index == 0) View.VISIBLE else View.GONE
        scanView.visibility = if (index == 1) View.VISIBLE else View.GONE
        yaadeinView.visibility = if (index == 3) View.VISIBLE else View.GONE
        chatPage.visibility = if (index == 4) View.VISIBLE else View.GONE
        if (index == 1) {
            scanPage.onShown()
        } else {
            scanPage.onHidden()
        }
        when (index) {
            0 -> homePage.refresh()
            3 -> yaadeinPage.refresh()
        }
        refreshNav()
        updateAvatarPlayback()
    }

    private fun updateAvatarPlayback() {
        if (!::homePage.isInitialized) return
        val overlayOpen = ::overlayHost.isInitialized && overlayHost.visibility == View.VISIBLE
        homePage.setVisible(resumed && activeTab == 0 && !overlayOpen)
    }

    private fun refreshNav() {
        val order = intArrayOf(0, 1, 3, 4)
        val glassMode = Glass.active()
        for (i in navTabs.indices) {
            val selected = order.getOrNull(i) == activeTab
            if (selected) {
                navTabs[i].background = if (glassMode) {
                    NovaUi.ripple(
                        this,
                        Glass.activeNav(this),
                        Clay.withAlpha(Color.WHITE, 70)
                    )
                } else {
                    NovaUi.ripple(
                        this,
                        NovaUi.gradient(
                            this,
                            intArrayOf(Color.parseColor("#60A5FA"), Color.parseColor("#2563EB")),
                            20f
                        ),
                        Clay.withAlpha(Color.WHITE, 70)
                    )
                }
                navIcons[i].tint = Color.WHITE
                navLabels[i].setTextColor(Color.WHITE)
                navLabels[i].typeface = NovaUi.inter(this, 700)
            } else {
                navTabs[i].background = NovaUi.ripple(
                    this,
                    NovaUi.rounded(this, Color.TRANSPARENT, 20f)
                )
                val idleTint = if (glassMode) Color.parseColor("#C4D6FF") else NovaUi.text
                navIcons[i].tint = idleTint
                navLabels[i].setTextColor(idleTint)
                navLabels[i].typeface = NovaUi.inter(this, 600)
            }
        }
        if (::drawer.isInitialized) drawer.setActiveTab(activeTab)
    }

    private fun closeOverlay() {
        overlayKind = null
        overlayCategory = null
        main.removeCallbacks(hudRefresh)
        if (::overlayHost.isInitialized) {
            overlayHost.visibility = View.GONE
            overlayHost.removeAllViews()
        }
        updateAvatarPlayback()
    }

    private fun showOverlay(kind: String, view: View) {
        overlayKind = kind
        overlayHost.removeAllViews()
        overlayHost.addView(view, pageFrame())
        overlayHost.visibility = View.VISIBLE
        overlayHost.elevation = dp(6).toFloat()
        updateAvatarPlayback()
    }

    private fun overlayShell(title: String, subtitle: String?, onBack: () -> Unit, content: View): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        header.addView(NovaUi.iconButton(this, "back", 40, NovaUi.text, NovaUi.card) { onBack() })
        val tb = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tb.addView(TextView(this).apply {
            text = title
            setTextColor(NovaUi.text)
            textSize = 20f
            typeface = NovaUi.inter(this@MainActivity, 700)
            includeFontPadding = false
        })
        if (subtitle != null) {
            tb.addView(TextView(this).apply {
                text = subtitle
                setTextColor(NovaUi.subtext)
                textSize = 12f
                typeface = NovaUi.inter(this@MainActivity, 400)
                setPadding(0, dp(2), 0, 0)
            })
        }
        header.addView(tb)
        page.addView(header)
        page.addView(content, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        return page
    }

    private fun showSettingsPage() {
        overlayCategory = null
        showOverlay("settings", settingsUi.mainPage(
            onBack = { closeOverlay() },
            onCategory = { cat -> openSettingsCategory(cat) },
            onSearchResult = { cat, focus -> openSettingsCategory(cat, focus) }
        ))
    }

    private fun openSettingsCategory(cat: String, focus: String? = null) {
        overlayCategory = cat
        showOverlay("settings", settingsUi.categoryPage(cat, onBack = {
            overlayCategory = null
            showSettingsPage()
        }, focus = focus))
    }

    private fun showHistoryPage() {
        historyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        historyScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        historyScroll.addView(historyBox)
        renderHistory()
        showOverlay("history", overlayShell("History", "Nova se hui purani baatein", { closeOverlay() }, historyScroll))
    }

    private fun showAgentPage() {
        agentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        agentScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        agentScroll.addView(agentBox)
        lastAgentRev = -1
        renderAgent()
        showOverlay("agent", overlayShell("Agent", "Tasks, plans aur seekhe hue kaam", { closeOverlay() }, agentScroll))
    }

    private fun openMenu() {
        if (::drawer.isInitialized) drawer.open()
    }

    private fun handleDrawerAction(action: String) {
        when (action) {
            "home" -> selectTab(0)
            "scan" -> selectTab(1)
            "yaadein" -> selectTab(3)
            "chat" -> selectTab(4)
            "history" -> if (::settingsUi.isInitialized) showHistoryPage() else toast("Thoda ruko…")
            "agent" -> if (::settingsUi.isInitialized) showAgentPage() else toast("Thoda ruko…")
            "sketch" -> try {
                startActivity(Intent(this, SketchActivity::class.java))
            } catch (_: Throwable) {
                toast("Sketch open nahi hua")
            }
            "settings" -> if (::settingsUi.isInitialized) showSettingsPage() else showSettings()
            "accessibility" -> openAccessibilityPage()
            "notifications" -> openNotificationAccessPage()
            "diag" -> showDiagDialog()
            "about" -> showAboutDialog()
            "help" -> showTipsDialog()
        }
    }

    private fun showAttachSheet() {
        val items = arrayOf("Scan / Photo", "Emoji", "Yaad rakho…")
        AlertDialog.Builder(this)
            .setTitle("Attach karo")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> selectTab(1)
                    1 -> showEmojiPicker()
                    2 -> chatWith("Yaad rakho: ", false)
                }
            }
            .setNegativeButton("Band karo", null)
            .show()
    }

    private fun showAboutDialog() {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Throwable) {
            "?"
        }
        AlertDialog.Builder(this)
            .setTitle("Nova AI")
            .setMessage(
                "Version $version\n\n" +
                    "Aapki personal AI dost — bolti hai, sunati hai, dekhti hai aur kaam bhi karti hai.\n\n" +
                    "Wake word: \"Nova\"\nBanaya: MANAV"
            )
            .setPositiveButton("Band karo", null)
            .show()
    }

    private fun showTipsDialog() {
        AlertDialog.Builder(this)
            .setTitle("Tips & Help")
            .setMessage(
                "• 'Nova' bolo ya center wala N button dabao — hands-free baat shuru.\n\n" +
                    "• Nova bolte waqt bhi beech me bol sakte ho — barge-in on hai.\n\n" +
                    "• 'Yaad rakho…' se Nova yaad rakhti hai, Yaadein tab me sab dikhega.\n\n" +
                    "• Scan tab se camera se kuch bhi poochho.\n\n" +
                    "• Settings me Noise Guard, barge-in aur API key sambhalo."
            )
            .setPositiveButton("Band karo", null)
            .show()
    }

    private fun showBellSheet() {
        val enabled = try {
            NovaNotificationListenerService.isEnabled(this)
        } catch (_: Throwable) {
            false
        }
        if (!enabled) {
            AlertDialog.Builder(this)
                .setTitle("Notifications")
                .setMessage("Nova notifications dekhne aur unpe reply karne ke liye Notification access on karo. Uske baad yahan latest notifications dikhengi.")
                .setPositiveButton("Access on karo") { _, _ -> openNotificationAccessPage() }
                .setNegativeButton("Baad me", null)
                .show()
            return
        }
        val list = try {
            NovaNotificationListenerService.snapshot()
        } catch (_: Throwable) {
            emptyList()
        }
        if (list.isEmpty()) {
            toast("Abhi koi notification nahi hai")
            return
        }
        val lines = list.take(10).joinToString("\n\n") { e ->
            val title = e.title.ifBlank { e.text }.ifBlank { "(no title)" }
            val body = if (e.title.isNotBlank() && e.text.isNotBlank()) "\n" + e.text.take(140) else ""
            "• " + e.app + " · " + title.take(80) + body
        }
        AlertDialog.Builder(this)
            .setTitle("Notifications (" + list.size + ")")
            .setMessage(lines)
            .setPositiveButton("Band karo", null)
            .setNeutralButton("Notification access") { _, _ -> openNotificationAccessPage() }
            .show()
    }

    private fun handleQuick(action: String) {
        when (action) {
            "music" -> {
                try {
                    val result = ToolRunner.execute(
                        this,
                        "play_media",
                        JSONObject().put("query", "romantic hindi songs").put("app", "auto")
                    )
                    if (!result.optBoolean("ok", false)) {
                        toast(result.optString("error", "Music app open nahi hua"))
                    }
                } catch (_: Throwable) {
                    toast("Music app open nahi hua")
                }
            }
            "study" -> chatWith("Study mode on karo: aaj ke liye 3 short study tasks aur focus tips do.", true)
            "sketch" -> try {
                startActivity(Intent(this, SketchActivity::class.java))
            } catch (_: Throwable) {
                toast("Sketch open nahi hua")
            }
        }
    }

    private fun chatWith(prompt: String, sendNow: Boolean) {
        selectTab(4)
        chatInput.setText(prompt)
        chatInput.setSelection(chatInput.length())
        if (sendNow) {
            if (!LlmRouter.hasAnyProvider(this)) {
                toast("Pehle Settings me AI provider/API key set karo")
                showSettingsPage()
                return
            }
            sendChatMessage()
        } else {
            chatInput.requestFocus()
            try {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.showSoftInput(chatInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Throwable) {
            }
        }
    }

    private fun showEmojiPicker() {
        val emojis = listOf(
            "😊", "😂", "🥰", "😍", "😘", "😎",
            "🤔", "😅", "😭", "😡", "🥺", "😴",
            "👍", "🙏", "❤️", "🔥", "✨", "🎉",
            "💜", "💙", "🌸", "🌙", "☕", "🎵"
        )
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(4))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Emoji")
            .setView(grid)
            .setNegativeButton("Band karo", null)
            .create()
        var row: LinearLayout? = null
        for ((i, e) in emojis.withIndex()) {
            if (i % 6 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(row)
            }
            val cell = TextView(this).apply {
                text = e
                textSize = 22f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
                setOnClickListener {
                    val start = chatInput.selectionStart
                    val pos = (if (start < 0) chatInput.length() else start).coerceIn(0, chatInput.length())
                    chatInput.text.insert(pos, e)
                    dialog.dismiss()
                }
            }
            row?.addView(cell)
        }
        dialog.show()
    }

    private fun openAppByName(pkg: String, label: String) {
        try {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            } else {
                toast("$label install nahi hai")
            }
        } catch (_: Throwable) {
            toast("$label open nahi hua")
        }
    }

    private fun openAccessibilityPage() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            toast("Accessibility settings open nahi hui")
        }
    }

    private val settingsHost = object : SettingsHost {
        override fun settingsRecreate() = recreate()
        override fun settingsOpenFullLegacy() = showSettings()
        override fun settingsOpenApp(pkg: String, label: String) = openAppByName(pkg, label)
        override fun settingsOpenDiag() = showDiagDialog()
        override fun settingsRequestCallRole() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val manager = getSystemService(Context.ROLE_SERVICE) as? RoleManager
                    val role = RoleManager.ROLE_CALL_SCREENING
                    when {
                        manager == null -> toast("Role service available nahi hai")
                        !manager.isRoleAvailable(role) -> toast("Call Screening is phone pe available nahi hai")
                        manager.isRoleHeld(role) -> toast("Nova already Call Screening app hai")
                        else -> startActivityForResult(manager.createRequestRoleIntent(role), REQ_CALL_ROLE)
                    }
                } catch (_: Throwable) {
                    toast("Call Screening role request nahi ho payi")
                }
            } else {
                toast("Call Screening Android 10+ pe milta hai")
            }
        }
        override fun settingsOpenHistory() = showHistoryPage()
        override fun settingsOpenAgent() = showAgentPage()
        override fun settingsOpenOnboarding() = showOnboarding(fromSettings = true)
        override fun settingsPermission(kind: String) {
            when (kind) {
                "termux" -> ensureTermuxPermission()
                "notifications" -> openNotificationAccessPage()
                "notif_perm" -> ensureNotificationPermission()
                "accessibility" -> openAccessibilityPage()
                "battery" -> requestBatteryExemption()
                "camera" -> ensureCameraPermission()
                "sms_read" -> ensureSmsReadPermission()
                "contacts" -> ensureContactsPermission()
                "write_contacts" -> ensureWriteContactsPermission()
                "phone" -> ensurePhoneAccessPermission()
                "call_log" -> ensureCallLogPermission()
                "location" -> ensureLocationPermission()
                "media" -> ensureMediaPermission()
                "usage" -> ensureUsageAccess()
                "calendar" -> ensureCalendarPermission()
                "write_settings" -> ensureWriteSettings()
                "dnd" -> openDndAccessPage()
                "mic" -> ensureMicPermission()
                "files" -> ensureFilesAccess()
                "overlay" -> ensureOverlayPermission()
                "health" -> ensureHealthPermissions()
                "exact_alarm" -> ensureExactAlarmPermission()
                "install" -> ensureInstallPermission()
                else -> toast("Permission: $kind")
            }
        }
        override fun settingsReloadAvatar() {
            if (::orb.isInitialized) orb.reloadStyle()
        }
        override fun settingsToast(msg: String) = toast(msg)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::drawer.isInitialized && drawer.isOpen) {
            drawer.close()
            return
        }
        if (::overlayHost.isInitialized && overlayHost.visibility == View.VISIBLE) {
            if (overlayKind == "onboarding") {
                if (::onboardingUi.isInitialized && onboardingUi.onBack()) return
                if (onboardingFromSettings) {
                    closeOverlay()
                    return
                }
                @Suppress("DEPRECATION")
                super.onBackPressed()
                return
            }
            if (overlayKind == "settings" && overlayCategory != null) {
                overlayCategory = null
                showSettingsPage()
            } else {
                closeOverlay()
            }
            return
        }
        if (activeTab != 0) {
            selectTab(0)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun sectionEmpty(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Clean.SUBTEXT)
        textSize = 14f
        typeface = interFont(400)
        gravity = Gravity.CENTER
        setLineSpacing(dp(4).toFloat(), 1f)
        setPadding(dp(12), dp(28), dp(12), dp(28))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun renderHistory() {
        if (!::historyBox.isInitialized) return
        historyBox.removeAllViews()
        val entries = HistoryStore.all(this)
        if (entries.isEmpty()) {
            historyBox.addView(sectionEmpty("Abhi koi history nahi.\nNova se baat shuru karo."))
            return
        }
        val fmt = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault())
        for (entry in entries.asReversed().take(100)) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = cardDrawable(16f, Clean.CARD, Clean.STROKE, 1f)
                elevation = surfaceElevation()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(TextView(this).apply {
                text = entry.who
                setTextColor(if (entry.who == "Nova") Clean.ROSE else Clean.ROSE_SOFT)
                textSize = 11.5f
                typeface = rajdhaniFont(700)
                letterSpacing = 0.12f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val ultronTag = entry.persona == UltronCore.PERSONA_ID
            head.addView(TextView(this).apply {
                text = (if (ultronTag) "ULTRON · " else "") + fmt.format(Date(entry.time))
                setTextColor(if (ultronTag) Clean.ROSE else Clean.SUBTEXT)
                textSize = 10f
                typeface = monoFont()
            })
            card.addView(head)
            card.addView(TextView(this).apply {
                text = entry.text
                setTextColor(Clean.TEXT)
                textSize = 14f
                typeface = interFont(400)
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(5), 0, 0)
            })
            historyBox.addView(card)
        }
    }

    private fun showUltronHudPage() {
        hudBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        hudScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        hudScroll.addView(hudBox)
        showOverlay(
            "ultron_hud",
            overlayShell("Ultron HUD", "Mission timeline · Ultron chat history", { closeOverlay() }, hudScroll)
        )
        renderUltronHud()
    }

    private fun renderUltronHud() {
        if (overlayKind != "ultron_hud" || !::hudBox.isInitialized || !::hudScroll.isInitialized) return
        main.removeCallbacks(hudRefresh)
        val scrollY = hudScroll.scrollY
        hudBox.removeAllViews()
        val chatEntries = HistoryStore.all(this).filter { it.persona == UltronCore.PERSONA_ID }
        val allMissions = UltronMission.recent(this, 20)
        val missionViews = UltronHudCore.views(
            allMissions,
            UltronMission.activeLiveId(),
            AgentEngine.runningStep,
            AgentEngine.runningMaxSteps,
            limit = 4
        )
        val strip = hudCard()
        strip.addView(hudLabel("ULTRON HUD 2.0", Clean.ROSE, 12.5f))
        strip.addView(TextView(this).apply {
            text = "Wake phrase: \"Ultron jago\"  ·  Voice loop ready\n" +
                "Missions: ${allMissions.size}  ·  Ultron chat turns: ${chatEntries.size}"
            setTextColor(Clean.SUBTEXT)
            textSize = 12f
            typeface = interFont(500)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(4), 0, 0)
        })
        hudBox.addView(strip)

        hudBox.addView(hudSectionHeader("OVERDRIVE MISSION TIMELINE", "REFRESH") { renderUltronHud() })
        if (missionViews.isEmpty()) {
            hudBox.addView(sectionEmpty("Koi Overdrive mission nahi.\nUltron se bolo: mission start karo."))
        } else {
            for (m in missionViews) hudBox.addView(hudMissionCard(m))
        }

        hudBox.addView(hudSectionHeader("ULTRON CHAT HISTORY", "FULL HISTORY") { showHistoryPage() })
        if (chatEntries.isEmpty()) {
            hudBox.addView(sectionEmpty("Ultron se abhi koi baat nahi.\nBolo \"Ultron jago\" aur shuru karo."))
        } else {
            val fmt = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault())
            for (entry in chatEntries.takeLast(20).asReversed()) {
                val card = hudCard()
                val head = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                head.addView(
                    hudLabel(
                        if (entry.who == "You") "YOU" else "ULTRON",
                        if (entry.who == "You") Color.parseColor("#9FC3FF") else Clean.ROSE,
                        11.5f
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
                head.addView(TextView(this).apply {
                    text = fmt.format(Date(entry.time))
                    setTextColor(Clean.SUBTEXT)
                    textSize = 10f
                    typeface = monoFont()
                })
                card.addView(head)
                card.addView(TextView(this).apply {
                    text = entry.text
                    setTextColor(Clean.TEXT)
                    textSize = 13.5f
                    typeface = interFont(400)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, dp(5), 0, 0)
                })
                hudBox.addView(card)
            }
        }
        if (scrollY > 0) hudScroll.post { if (overlayKind == "ultron_hud") hudScroll.scrollTo(0, scrollY) }
        if (missionViews.any { it.status == "running" || it.live }) {
            main.postDelayed(hudRefresh, 1800L)
        }
    }

    private fun hudCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = cardDrawable(16f, Clean.CARD, Clean.STROKE, 1f)
        elevation = surfaceElevation()
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
    }

    private fun hudLabel(text: String, color: Int, size: Float): TextView = TextView(this).apply {
        this.text = text
        setTextColor(color)
        textSize = size
        typeface = rajdhaniFont(700)
        letterSpacing = 0.12f
        includeFontPadding = false
    }

    private fun hudSectionHeader(
        title: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(10), dp(2), dp(6))
        addView(TextView(this@MainActivity).apply {
            text = title
            setTextColor(Clean.ROSE)
            textSize = 13.5f
            typeface = rajdhaniFont(700)
            letterSpacing = 0.14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (actionLabel != null && onAction != null) {
            addView(TextView(this@MainActivity).apply {
                text = actionLabel
                setTextColor(Clean.ROSE_SOFT)
                textSize = 11.5f
                typeface = interFont(600)
                setPadding(dp(10), dp(4), dp(2), dp(4))
                setOnClickListener { onAction() }
            })
        }
    }

    private fun hudButton(label: String, color: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(color)
        textSize = 11.5f
        typeface = rajdhaniFont(700)
        letterSpacing = 0.12f
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = NovaUi.ripple(
            this@MainActivity,
            NovaUi.rounded(
                this@MainActivity,
                Color.argb(30, Color.red(color), Color.green(color), Color.blue(color)),
                14f,
                color,
                1f
            )
        )
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun hudMissionCard(v: UltronHudCore.MissionView): LinearLayout {
        val color = when (v.status) {
            "running" -> Color.parseColor("#FF5A66")
            "paused" -> Color.parseColor("#FFB74D")
            "done" -> Color.parseColor("#66D98C")
            "failed", "cancelled" -> Color.parseColor("#FF7A7A")
            else -> Clean.SUBTEXT
        }
        val card = hudCard()
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(hudLabel(v.statusLabel, color, 11.5f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(TextView(this).apply {
            text = (if (v.id.isNotBlank()) "${v.id} · " else "") +
                SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(v.updatedAt))
            setTextColor(Clean.SUBTEXT)
            textSize = 10f
            typeface = monoFont()
        })
        card.addView(head)
        card.addView(TextView(this).apply {
            text = v.goal.ifBlank { "(no goal)" }
            setTextColor(Clean.TEXT)
            textSize = 14.5f
            typeface = interFont(600)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(5), 0, 0)
        })
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(4)
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(2)
            }
            background = NovaUi.rounded(this@MainActivity, Color.parseColor("#22FF5A66"), 2f)
        }
        val fill = (v.progress * 1000f).toInt().coerceIn(0, 1000)
        if (fill > 0) {
            bar.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    fill.toFloat()
                )
                background = NovaUi.rounded(this@MainActivity, color, 2f)
            })
        }
        if (fill < 1000) {
            bar.addView(
                View(this),
                LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (1000 - fill).toFloat()
                )
            )
        }
        card.addView(bar)
        card.addView(TextView(this).apply {
            text = "STEPS ${v.steps}/${v.maxSteps} · PLAN ${v.planDone}/${v.planTotal}" +
                (if (v.verified) " · SELF-VERIFIED" else "")
            setTextColor(Clean.SUBTEXT)
            textSize = 11f
            typeface = monoFont()
            setPadding(0, dp(4), 0, 0)
        })
        if (v.summary.isNotBlank()) {
            card.addView(TextView(this).apply {
                text = v.summary.take(360)
                setTextColor(Clean.TEXT)
                textSize = 12.5f
                typeface = interFont(400)
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(6), 0, 0)
            })
        }
        for (p in v.plan) {
            card.addView(TextView(this).apply {
                text = "${p.mark} ${p.title}"
                setTextColor(if (p.status == "done") Clean.TEXT else Clean.SUBTEXT)
                textSize = 12f
                typeface = interFont(500)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            })
        }
        for (n in v.notes) {
            card.addView(TextView(this).apply {
                text = "› $n"
                setTextColor(Clean.ROSE_SOFT)
                textSize = 12f
                typeface = interFont(400)
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(4), 0, 0)
            })
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        if (v.canPause) {
            actions.addView(hudButton("PAUSE", Color.parseColor("#FFB74D")) { runMissionAction("pause", v.id) })
            actions.addView(hudButton("ABORT", Color.parseColor("#FF7A7A")) { runMissionAction("abort", v.id) })
        }
        if (v.canResume) {
            actions.addView(hudButton("RESUME", Color.parseColor("#66D98C")) { runMissionAction("resume", v.id) })
        }
        if (actions.childCount > 0) card.addView(actions)
        return card
    }

    private fun runMissionAction(action: String, id: String) {
        Thread({
            val res = try {
                UltronMission.command(
                    applicationContext,
                    JSONObject().put("action", action).put("id", id)
                )
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("error", t.message ?: t.javaClass.simpleName)
            }
            main.post {
                if (isDestroyed) return@post
                val message = if (res.optBoolean("ok", false)) res.optString("result") else res.optString("error")
                toast(message.ifBlank { "Ho gaya." })
                if (overlayKind == "ultron_hud") renderUltronHud()
            }
        }, "ultron-hud-action").start()
    }

    private fun refreshAgentUi() {
        updateAgentBar()
        if (overlayKind != "agent" || !::agentBox.isInitialized) return
        val rev = AgentStore.revision(this)
        if (rev != lastAgentRev) {
            lastAgentRev = rev
            renderAgent()
        }
    }

    private fun updateAgentBar() {
        if (!::agentBar.isInitialized || !::agentBarText.isInitialized) return
        val run = AgentEngine.running
        if (!run) {
            if (agentBar.visibility != View.GONE) agentBar.visibility = View.GONE
            agentBarKey = "idle"
            return
        }
        if (agentBar.visibility != View.VISIBLE) agentBar.visibility = View.VISIBLE
        val step = AgentEngine.runningStep
        val key = "run:${AgentEngine.runningGoal}:$step:${AgentEngine.runningMaxSteps}"
        if (key != agentBarKey) {
            agentBarKey = key
            val goal = AgentEngine.runningGoal.orEmpty().take(34)
            agentBarText.text = "AGENT CHAL RAHI HAI · step ${maxOf(1, step)}/${AgentEngine.runningMaxSteps} · $goal"
        }
    }

    private fun stopRunningAgent() {
        if (AgentEngine.cancel()) {
            toast("Agent ruk rahi hai…")
            main.postDelayed({ refreshAgentUi() }, 400)
            main.postDelayed({ refreshAgentUi() }, 1500)
        } else {
            toast("Koi agent abhi nahi chal raha")
        }
    }

    private fun resumeSavedAgent() {
        if (AgentEngine.running) {
            toast("Agent already chal rahi hai")
            return
        }
        val cp = AgentStore.loadCheckpoint(this)
        if (cp == null) {
            toast("Resume ke liye koi saved task nahi hai")
            return
        }
        val goal = cp.optString("goal")
        toast("Agent resume ho rahi hai…")
        Thread {
            val result = AgentEngine.run(
                applicationContext,
                AgentEngine.Params(goal = goal, resume = true, source = "ui")
            )
            main.post {
                val text = result.optString("result").ifBlank { result.optString("error", "Done") }
                toast(text.lineSequence().firstOrNull().orEmpty().take(120))
                lastAgentRev = -1
                refreshAgentUi()
            }
        }.start()
    }

    private fun planProgressText(plan: JSONArray): String {
        val sb = StringBuilder()
        for (i in 0 until plan.length()) {
            val o = plan.optJSONObject(i) ?: continue
            val mark = when (o.optString("status", "pending")) {
                "done" -> "[x]"
                "skipped" -> "[-]"
                "failed" -> "[!]"
                "in_progress" -> "[~]"
                else -> "[ ]"
            }
            sb.append(mark).append(' ').append(i + 1).append(". ").append(o.optString("title")).append('\n')
        }
        return sb.toString().trim()
    }

    private fun renderAgent() {
        if (!::agentBox.isInitialized) return
        agentBox.removeAllViews()
        val run = AgentEngine.running
        val cp = AgentStore.loadCheckpoint(this)
        val last = AgentStore.lastTrace(this)
        val schedules = AgentStore.schedules(this)
        val triggers = AgentStore.triggers(this)

        fun card(marginTop: Int = 8): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = cardDrawable(16f, Clean.CARD, Clean.STROKE, 1f)
            elevation = surfaceElevation()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(marginTop) }
        }
        fun titleView(text: String, color: Int = Clean.ROSE): TextView = TextView(this).apply {
            this.text = text
            setTextColor(color)
            textSize = 11.5f
            typeface = rajdhaniFont(700)
            letterSpacing = 0.12f
        }
        fun bodyView(
            text: String,
            size: Float = 13f,
            color: Int = Clean.TEXT,
            mono: Boolean = false
        ): TextView = TextView(this).apply {
            this.text = text
            setTextColor(color)
            textSize = size
            typeface = if (mono) monoFont() else interFont(400)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(4), 0, 0)
        }

        if (run || cp != null) {
            val c = card(0)
            val goalText = if (run) AgentEngine.runningGoal.orEmpty() else cp?.optString("goal").orEmpty()
            val state = if (run) "running" else cp?.optString("state", "paused").orEmpty()
            c.addView(titleView("AGENT · " + state.uppercase(), if (run) Clean.ROSE else Clean.ROSE_SOFT))
            c.addView(bodyView(goalText, 14f))
            if (run) {
                c.addView(
                    bodyView(
                        "Step ${maxOf(1, AgentEngine.runningStep)} / ${AgentEngine.runningMaxSteps} — " +
                            "neeche STOP button ya AGENT tab se ruk sakti hai. Progress save hota rehta hai.",
                        12f,
                        Clean.SUBTEXT
                    )
                )
                c.addView(pillButton("STOP AGENT", 13f, Clean.ROSE) { stopRunningAgent() })
            } else if (state == "awaiting_answers") {
                val qs = cp?.optJSONArray("clarifyQuestions")
                val qText = if (qs != null) {
                    (0 until qs.length()).joinToString("\n") { "${it + 1}. ${qs.optString(it)}" }
                } else ""
                if (qText.isNotBlank()) c.addView(bodyView("Sawaal:\n$qText", 13f))
                c.addView(bodyView("Chat me jawab do ya agent_task answers ke saath bulao.", 12f, Clean.SUBTEXT))
            } else {
                val planArr = cp?.optJSONArray("plan")
                if (planArr != null && planArr.length() > 0) {
                    c.addView(bodyView(planProgressText(planArr), 12.5f, Clean.SUBTEXT))
                }
                c.addView(bodyView("Task paused hai — checkpoint saved hai.", 12f, Clean.SUBTEXT))
                c.addView(pillButton("RESUME AGENT", 13f, Clean.ROSE) { resumeSavedAgent() })
            }
            agentBox.addView(c)
        }

        if (last != null) {
            val c = card()
            val status = last.optString("status", "")
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(TextView(this).apply {
                text = "LAST RUN · ${status.uppercase()}"
                setTextColor(
                    when (status) {
                        "completed" -> Clean.ROSE
                        "cancelled", "paused", "needs_input", "running" -> Clean.ROSE_SOFT
                        else -> Clean.DANGER
                    }
                )
                textSize = 11.5f
                typeface = rajdhaniFont(700)
                letterSpacing = 0.12f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            head.addView(TextView(this).apply {
                text = "${last.optInt("steps", 0)} steps · ${last.optLong("elapsedMs", 0) / 1000L}s"
                setTextColor(Clean.SUBTEXT)
                textSize = 10.5f
                typeface = monoFont()
            })
            c.addView(head)
            c.addView(bodyView(last.optString("goal").take(400), 13.5f))
            if (last.optBoolean("verified", false)) {
                c.addView(bodyView("✓ Self-verified", 12f, Clean.ROSE))
            } else if (last.optString("verifyNote").isNotBlank()) {
                c.addView(bodyView("Self-check: " + last.optString("verifyNote").take(200), 12f, Clean.ROSE_SOFT))
            }
            val planArr = last.optJSONArray("plan")
            if (planArr != null && planArr.length() > 0) {
                c.addView(bodyView("PLAN", 11f, Clean.ROSE_SOFT))
                c.addView(bodyView(planProgressText(planArr), 12.5f, Clean.TEXT))
            }
            val summary = last.optString("summary").trim()
            if (summary.isNotBlank()) {
                c.addView(bodyView("SUMMARY", 11f, Clean.ROSE_SOFT))
                c.addView(bodyView(summary.take(700), 12.5f, Clean.TEXT))
            }
            val trace = last.optJSONArray("trace")
            if (trace != null && trace.length() > 0) {
                c.addView(bodyView("TRACE (${trace.length()})", 11f, Clean.ROSE_SOFT))
                val sb = StringBuilder()
                val startIdx = (trace.length() - 40).coerceAtLeast(0)
                for (i in startIdx until trace.length()) {
                    val o = trace.optJSONObject(i) ?: continue
                    val ok = o.optBoolean("ok")
                    val ms = o.optLong("ms", 0)
                    sb.append(if (ok) "✓ " else "✗ ")
                        .append(o.optString("name"))
                        .append(if (o.optString("phase") == "verify") " [verify]" else "")
                        .append(if (ms > 0) " · ${ms}ms" else "")
                        .append('\n')
                    val args = o.optString("args")
                    val res = o.optString("result")
                    if (args.isNotBlank() && args != "(no arguments)") {
                        sb.append("   → ").append(args.take(110)).append('\n')
                    }
                    if (res.isNotBlank()) {
                        sb.append("   ").append(if (ok) "= " else "! ").append(res.take(120)).append('\n')
                    }
                }
                c.addView(bodyView(sb.toString().trim(), 10.5f, Clean.SUBTEXT, mono = true))
            }
            val source = last.optString("source")
            if (source.isNotBlank()) {
                c.addView(bodyView("source: $source", 10.5f, Clean.SUBTEXT, mono = true))
            }
            agentBox.addView(c)
        }

        if (schedules.isNotEmpty()) {
            val c = card()
            c.addView(titleView("SCHEDULES (${schedules.size})"))
            val sb = StringBuilder()
            val fmt = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault())
            for (s in schedules) {
                sb.append(if (s.optBoolean("enabled", true)) "● " else "○ ")
                    .append(s.optString("time")).append(" · ").append(s.optString("repeat"))
                    .append(" · #").append(s.optString("id")).append('\n')
                    .append("  ").append(s.optString("goal").take(160)).append('\n')
                val next = s.optLong("nextAt", 0)
                if (next > 0 && s.optBoolean("enabled", true)) {
                    sb.append("  next: ").append(fmt.format(Date(next))).append('\n')
                }
            }
            c.addView(bodyView(sb.toString().trim(), 12f, Clean.TEXT))
            agentBox.addView(c)
        }

        if (triggers.isNotEmpty()) {
            val c = card()
            c.addView(titleView("TRIGGERS (${triggers.size})"))
            val sb = StringBuilder()
            for (t in triggers) {
                sb.append(if (t.optBoolean("enabled", true)) "● " else "○ ")
                    .append(t.optString("type"))
                if (t.optString("type") == "battery_low") {
                    sb.append(" <= ").append(t.optInt("threshold", 20)).append('%')
                } else {
                    if (t.optString("app").isNotBlank()) sb.append(" · app=").append(t.optString("app"))
                    if (t.optString("keyword").isNotBlank()) sb.append(" · kw=").append(t.optString("keyword"))
                }
                sb.append(" · #").append(t.optString("id")).append('\n')
                    .append("  ").append(t.optString("goal").take(160)).append('\n')
            }
            c.addView(bodyView(sb.toString().trim(), 12f, Clean.TEXT))
            agentBox.addView(c)
        }

        if (!run && cp == null && last == null && schedules.isEmpty() && triggers.isEmpty()) {
            agentBox.addView(
                sectionEmpty(
                    "Abhi koi agent run nahi hui.\nChat me bolo: \"agent banao jo …\" " +
                        "ya schedule banao \"har subah 8 baje news bhejo\"."
                )
            )
        }

        val hint = card()
        hint.addView(titleView("AGENT FEATURES", Clean.ROSE_SOFT))
        hint.addView(
            bodyView(
                "• Planning + progress (update_plan)\n" +
                    "• Long tasks (up to 50 steps) + checkpoint/resume\n" +
                    "• Self-verification with read-only checks\n" +
                    "• Clarification mode for ambiguous goals\n" +
                    "• Quick Mode (planning/verify skip, fast flash-lite) + simple-goal fast path\n" +
                    "• Retry + fallback, parallel read-only tools\n" +
                    "• Multi-turn agent memory\n" +
                    "• Tool confirmation rules (Settings)\n" +
                    "• Scheduled agents + battery/notification triggers\n" +
                    "• STOP anytime — progress saved",
                12f,
                Clean.SUBTEXT
            )
        )
        agentBox.addView(hint)
    }

    private fun surfaceElevation(): Float = when {
        Theme.palette.id == "glass" -> dp(5).toFloat()
        Theme.surface == SurfaceStyle.GLASS -> dp(4).toFloat()
        Theme.surface == SurfaceStyle.SOFT -> dp(2).toFloat()
        else -> dp(6).toFloat()
    }

    private fun cardDrawable(
        radiusDp: Float,
        fill: Int = Clean.CARD,
        stroke: Int = Clean.STROKE,
        strokeDp: Float = 1f
    ): Drawable {
        if (Theme.palette.id == "glass" || Theme.surface == SurfaceStyle.GLASS) {
            return CleanGlassDrawable(
                this,
                Clay.withAlpha(fill, 0xD0),
                radiusDp + 2f,
                Clay.withAlpha(Clean.ROSE_HI, 90),
                90,
                30,
                strokeDp
            )
        }
        return when (Theme.surface) {
            SurfaceStyle.GLASS -> CleanGlassDrawable(
                this,
                Clay.withAlpha(fill, 0xD0),
                radiusDp + 2f,
                Clay.withAlpha(Clean.ROSE_HI, 90),
                90,
                30,
                strokeDp
            )
            SurfaceStyle.CLAY -> rounded(Clay.lighten(fill, 0.07f), radiusDp + 8f, Color.TRANSPARENT, 0f)
            SurfaceStyle.SOFT -> rounded(
                Clay.lighten(fill, 0.04f),
                radiusDp + 2f,
                Clay.withAlpha(stroke, 70),
                strokeDp
            )
            else -> rounded(fill, radiusDp, stroke, strokeDp)
        }
    }

    private fun toggleVoice() {
        if (userWantsSession) {
            stopSession("STANDBY")
            return
        }
        if (Prefs.apiKey(this).isBlank()) {
            Diag.report(this, "Setup", "Gemini API key set nahi hai")
            toast("Set your Gemini API key in Settings first")
            openSettingsUi()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Diag.report(this, "Permission", "Mic permission nahi hai voice ke liye")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        startSession(voiceMode = true)
    }


    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_ONBOARD_ALL) {
            val grantedCount = grantResults.count { it == PackageManager.PERMISSION_GRANTED }
            toast("$grantedCount/${grantResults.size} permissions mil gayi")
        }
        if (requestCode == ScanPage.REQ_CAMERA) {
            scanPage.onPermissionResult(grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
            return
        }
        if (requestCode == REQ_MIC) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Diag.resolve(this, "Permission")
                if (Prefs.apiKey(this).isNotBlank()) startSession(voiceMode = true)
            } else {
                Diag.report(this, "Permission", "Mic permission nahi mili (voice ke liye chahiye)")
                toast("Mic permission chahiye voice ke liye")
            }
        }
        if (requestCode == REQ_CAMERA) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Diag.resolve(this, "Permission")
                toast("Camera permission mil gaya, ab photo bol sakte ho")
            } else {
                Diag.report(this, "Permission", "Camera permission nahi mili (photo ke liye chahiye)")
                toast("Camera permission chahiye photo ke liye")
            }
        }
        if (requestCode == REQ_WAKE) {
            val micIndex = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
            val granted = micIndex < 0 ||
                grantResults.getOrNull(micIndex) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Diag.resolve(this, "Permission")
                wakeFailed = false
                if (!maybeStartWake(forceRestart = true) && !userWantsSession) setStatus("STANDBY")
            } else {
                Prefs.setWakeEnabled(this, false)
                stopWake()
                if (!userWantsSession) setStatus("STANDBY")
                Diag.report(this, "Permission", "Wake word ke liye mic permission nahi mili")
                toast("Wake word ke liye mic permission chahiye")
            }
        }
        if (requestCode == REQ_PHONE) {
            val denied = permissions.filterIndexed { index, _ ->
                grantResults.getOrNull(index) != PackageManager.PERMISSION_GRANTED
            }
            if (denied.isEmpty()) {
                Diag.resolve(this, "Permission")
                toast("Phone permission mil gaya — phir se bolo")
            } else {
                Diag.report(this, "Permission", "Contacts/Call/SMS permission adhuri hai")
                toast("Contacts, Call aur SMS permission chahiye")
            }
        }
        if (requestCode == REQ_CALENDAR) {
            val denied = permissions.filterIndexed { index, _ ->
                grantResults.getOrNull(index) != PackageManager.PERMISSION_GRANTED
            }
            if (denied.isEmpty()) {
                Diag.resolve(this, "Permission")
                toast("Calendar permission mil gaya — phir se bolo")
            } else {
                Diag.report(this, "Permission", "Calendar permission adhuri hai")
                toast("Calendar permission chahiye events ke liye")
            }
        }
        if (requestCode == REQ_TERMUX) {
            val idx = permissions.indexOf(TermuxTool.PERMISSION_RUN_COMMAND)
            val granted = idx >= 0 && grantResults.getOrNull(idx) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Diag.resolve(this, "Permission")
                toast("Termux permission mil gayi — ab Nova se APK build bol sakte ho")
            } else {
                Diag.report(this, "Permission", "Termux RUN_COMMAND permission nahi mili")
                toast("Termux permission chahiye: Settings > Apps > Nova > Permissions > Additional permissions")
            }
        }
        if (requestCode == REQ_MIC_SETTINGS) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Diag.resolve(this, "Permission")
                toast("Mic permission mil gaya")
            } else {
                Diag.report(this, "Permission", "Mic permission nahi mili")
                toast("Mic permission chahiye voice ke liye")
            }
        }
        if (requestCode == REQ_SMS_READ) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Diag.resolve(this, "Permission")
                toast("SMS permission mil gaya — phir se bolo")
            } else {
                Diag.report(this, "Permission", "SMS read permission nahi mili")
                toast("SMS permission chahiye messages padhne ke liye")
            }
        }
        if (requestCode == REQ_WRITE_CONTACTS) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Diag.resolve(this, "Permission")
                toast("Contacts save permission mil gaya — phir se bolo")
            } else {
                Diag.report(this, "Permission", "Write contacts permission nahi mili")
                toast("Contacts permission chahiye contact save karne ke liye")
            }
        }
        if (requestCode == REQ_LOCATION) {
            val denied = permissions.filterIndexed { index, _ ->
                grantResults.getOrNull(index) != PackageManager.PERMISSION_GRANTED
            }
            if (denied.isEmpty()) {
                Diag.resolve(this, "Permission")
                toast("Location permission mil gaya — phir se bolo")
            } else {
                Diag.report(this, "Permission", "Location permission adhuri hai")
                toast("Location permission chahiye current location ke liye")
            }
        }
        if (requestCode == REQ_CALL_LOG) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Diag.resolve(this, "Permission")
                toast("Call log permission mil gaya — phir se bolo")
            } else {
                Diag.report(this, "Permission", "Call log permission nahi mili")
                toast("Call log permission chahiye recent calls ke liye")
            }
        }
        if (requestCode == REQ_MEDIA) {
            val denied = permissions.filterIndexed { index, _ ->
                grantResults.getOrNull(index) != PackageManager.PERMISSION_GRANTED
            }
            if (MediaGalleryTool.hasMediaPermission(this) || denied.isEmpty()) {
                Diag.resolve(this, "Permission")
                toast("Photos/Media permission mil gaya — phir se bolo")
            } else {
                Diag.report(this, "Permission", "Photos/Media permission nahi mili")
                toast("Photos/Media permission chahiye gallery ke liye")
            }
        }
        if (::onboardingUi.isInitialized) onboardingUi.refreshPermissions()
    }

    private fun maybeAskTermuxPermission() {
        if (overlayKind == "onboarding") return
        if (TermuxTool.isInstalled(this) && !TermuxTool.hasPermission(this) && !Prefs.termuxPermAsked(this)) {
            Prefs.setTermuxPermAsked(this, true)
            ensureTermuxPermission()
        }
    }

    private fun ensureTermuxPermission() {
        if (!TermuxTool.isInstalled(this)) {
            toast("Termux install karo, phir Nova APK build kar sakti hai")
            return
        }
        if (TermuxTool.hasPermission(this)) return
        try {
            requestPermissions(arrayOf(TermuxTool.PERMISSION_RUN_COMMAND), REQ_TERMUX)
        } catch (_: Throwable) {
            toast("Settings > Apps > Nova > Permissions > Additional permissions me 'Run commands in Termux environment' on karo")
            openAppDetailsPage()
        }
    }

    private fun openAppDetailsPage() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
        }
    }

    private fun ensureAllOnboardingRuntimePermissions() {
        val need = mutableListOf<String>()
        fun add(permission: String) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED &&
                permission !in need
            ) {
                need.add(permission)
            }
        }
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.WRITE_CONTACTS)
        add(Manifest.permission.CALL_PHONE)
        add(Manifest.permission.ANSWER_PHONE_CALLS)
        add(Manifest.permission.SEND_SMS)
        add(Manifest.permission.READ_SMS)
        add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.READ_CALENDAR)
        add(Manifest.permission.WRITE_CALENDAR)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (need.isEmpty()) {
            toast("Sab runtime permissions already on hain")
            return
        }
        requestPermissions(need.toTypedArray(), REQ_ONBOARD_ALL)
    }

    private fun ensureExactAlarmPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val alarm = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (alarm?.canScheduleExactAlarms() == true) return
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:$packageName")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
                toast("Exact alarm settings open nahi hui")
            }
        }
    }

    private fun ensureInstallPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (packageManager.canRequestPackageInstalls()) return
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            toast("Install permission settings open nahi hui")
        }
    }

    private fun ensureMicPermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_SETTINGS)
        }
    }

    private fun ensureContactsPermission() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_PHONE)
        }
    }

    private fun ensurePhoneAccessPermission() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.CALL_PHONE)
        }
        if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.SEND_SMS)
        }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), REQ_PHONE)
    }

    private fun ensureCalendarPermission() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.READ_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.READ_CALENDAR)
        if (checkSelfPermission(Manifest.permission.WRITE_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.WRITE_CALENDAR)
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), REQ_CALENDAR)
    }

    private fun ensureCameraPermission() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    private fun openWriteSettingsPage() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            toast("System settings page open nahi hua")
        }
    }

    private fun ensureWriteSettings() {
        val canWrite = try {
            Settings.System.canWrite(this)
        } catch (_: Throwable) {
            false
        }
        if (canWrite) return
        toast("Nova ko 'Modify system settings' permission do")
        openWriteSettingsPage()
    }

    private fun openNotificationAccessPage() {
        try {
            startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            toast("Notification access settings open nahi hui")
        }
    }

    private fun openDndAccessPage() {
        try {
            startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            toast("DND access settings open nahi hui")
        }
    }

    private fun isDefaultAssistant(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val manager = getSystemService(Context.ROLE_SERVICE) as? RoleManager ?: return false
            manager.isRoleAvailable(RoleManager.ROLE_ASSISTANT) &&
                manager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        } catch (_: Throwable) {
            false
        }
    }

    private fun requestDefaultAssistant() {
        if (isDefaultAssistant()) {
            toast("Nova already default digital assistant hai")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val manager = getSystemService(Context.ROLE_SERVICE) as? RoleManager
                if (manager != null && manager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                    startActivityForResult(
                        manager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT),
                        REQ_ASSIST
                    )
                    return
                }
            } catch (_: Throwable) {
            }
        }
        openAssistantSettings()
    }

    private fun openAssistantSettings() {
        val candidates = listOf(
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        )
        for (intent in candidates) {
            try {
                startActivityForResult(intent, REQ_ASSIST_SETTINGS)
                return
            } catch (_: Throwable) {
            }
        }
        toast("Digital assistant settings open nahi hui")
    }

    private fun assistantGranted() {
        Diag.resolve(this, "Assistant")
        toast("Nova ab default digital assistant hai")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ASSIST) {
            if (isDefaultAssistant()) {
                assistantGranted()
            } else {
                openAssistantSettings()
            }
            return
        }
        if (requestCode == REQ_ASSIST_SETTINGS) {
            if (isDefaultAssistant()) {
                assistantGranted()
            } else {
                toast("Default assistant settings me Nova choose karo")
            }
        }
        if (requestCode == REQ_CALL_ROLE) {
            val manager = getSystemService(Context.ROLE_SERVICE) as? RoleManager
            val held = try {
                manager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
            } catch (_: Throwable) {
                false
            }
            toast(if (held) "Nova ab Call Screening app hai" else "Call Screening role nahi mila")
            if (::settingsUi.isInitialized && overlayKind == "settings") {
                val cat = overlayCategory
                if (cat != null) showOverlay("settings", settingsUi.categoryPage(cat, onBack = { overlayCategory = null; showSettingsPage() }))
            }
        }
        if (requestCode == REQ_HEALTH) {
            val ok = HealthTool.isAvailable(this)
            toast(if (ok) "Health Connect permissions update ho gaye — Nova se dobara bolo" else "Health Connect permission nahi mili")
            refreshSettingsCategory()
        }
        if (requestCode == REQ_FILES) {
            val ok = FileDocTool.hasFilesAccess(this)
            toast(if (ok) "Files access mil gaya — Nova se dobara bolo" else "Files access nahi mila")
            refreshSettingsCategory()
        }
    }

    private fun refreshSettingsCategory() {
        if (::settingsUi.isInitialized && overlayKind == "settings") {
            val cat = overlayCategory
            if (cat != null) showOverlay("settings", settingsUi.categoryPage(cat, onBack = { overlayCategory = null; showSettingsPage() }))
        }
    }

    private fun ensureFilesAccess() {
        if (FileDocTool.hasFilesAccess(this)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivityForResult(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")
                    ),
                    REQ_FILES
                )
            } catch (_: Throwable) {
                try {
                    startActivityForResult(
                        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        REQ_FILES
                    )
                } catch (_: Throwable) {
                    toast("Files access settings open nahi hui")
                }
            }
        } else {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQ_FILES)
            }
        }
    }

    private fun ensureHealthPermissions() {
        if (!HealthTool.isAvailable(this)) {
            toast("Health Connect app install/update chahiye — Play Store khol rahe hain")
            openHealthConnectStore()
            return
        }
        try {
            startActivityForResult(HealthTool.requestIntent(this), REQ_HEALTH)
        } catch (t: Throwable) {
            toast("Health Connect permission screen open nahi hui: ${t.message ?: "error"}")
            openHealthConnectStore()
        }
    }

    private fun openHealthConnectStore() {
        val pkg = "com.google.android.apps.healthdata"
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=$pkg")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
                toast("Play Store open nahi hua; Health Connect manually install karo")
            }
        }
    }

    private fun ensureSmsReadPermission() {
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_SMS), REQ_SMS_READ)
        }
    }

    private fun ensureWriteContactsPermission() {
        if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_CONTACTS), REQ_WRITE_CONTACTS)
        }
    }

    private fun ensureLocationPermission() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), REQ_LOCATION)
    }

    private fun ensureCallLogPermission() {
        if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG), REQ_CALL_LOG)
        }
    }

    private fun ensureMediaPermission() {
        val need = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) !=
                PackageManager.PERMISSION_GRANTED
            ) need.add(Manifest.permission.READ_MEDIA_IMAGES)
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) !=
                PackageManager.PERMISSION_GRANTED
            ) need.add(Manifest.permission.READ_MEDIA_VIDEO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") !=
                PackageManager.PERMISSION_GRANTED
            ) need.add("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        } else {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
            ) need.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (need.isNotEmpty() && !MediaGalleryTool.hasMediaPermission(this)) {
            requestPermissions(need.toTypedArray(), REQ_MEDIA)
        }
    }

    private fun openUsageAccessPage() {
        try {
            startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {
            }
        }
    }

    private fun ensureUsageAccess() {
        if (ScreenTimeTool.hasAccess(this)) return
        toast("Nova ko Usage access do")
        openUsageAccessPage()
    }

    private fun ensureOverlayPermission() {
        if (FloatingBubble.canDraw(this)) return
        toast("Nova ko 'Display over other apps' permission do")
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun ensurePhonePermissions(result: JSONObject) {
        val needed = mutableListOf<String>()
        if (result.optBoolean("needs_contacts_permission") &&
            checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) needed.add(Manifest.permission.READ_CONTACTS)
        if (result.optBoolean("needs_call_permission") &&
            checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED
        ) needed.add(Manifest.permission.CALL_PHONE)
        if (result.optBoolean("needs_sms_permission") &&
            checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED
        ) needed.add(Manifest.permission.SEND_SMS)
        if (needed.isEmpty()) return
        toast("Nova ko phone permission do")
        requestPermissions(needed.toTypedArray(), REQ_PHONE)
    }

    private fun startSession(voiceMode: Boolean, initialQuery: String? = null) {
        chatOnly = !voiceMode
        VoiceGuardian.beginLiveSession(this, voiceMode) { blocked ->
            main.post { audio?.setOutputBlocked(blocked) }
        }
        wakeQuery = if (voiceMode) initialQuery?.trim()?.takeIf { it.isNotEmpty() } else null
        sessionToolQuery = initialQuery?.trim()?.takeIf { it.isNotEmpty() }
        userWantsSession = true
        reconnects = 0
        liveModelIndex = 0
        recoverScheduled = false
        slowNetworkWarned = false
        sessionReady = false
        userBubble = null
        modelBubble = null
        orb.state = OrbView.State.CONNECTING
        setStatus("CONNECT HO RAHI HU…")
        updateStartButton(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (voiceMode) enterVoiceCallMode()
        connectWebSocket(null)
    }

    private fun connectWebSocket(handle: String?) {
        sessionGeneration++
        session?.disconnect()
        sessionReady = false
        val apiKey = Prefs.apiKey(this)
        val voice = Prefs.get(this).getString(Prefs.KEY_VOICE, Prefs.DEFAULT_VOICE)
            ?: Prefs.DEFAULT_VOICE
        val language = Prefs.get(this).getString(Prefs.KEY_LANG, Prefs.DEFAULT_LANG)
            ?: Prefs.DEFAULT_LANG
        val livePrompt = LivePromptCore.build(this, sessionToolQuery)
        val guarded = CurrentLiveListener()
        val model = LiveSession.MODELS[liveModelIndex.coerceIn(0, LiveSession.MODELS.size - 1)]
        val s = LiveSession(
            apiKey,
            voice,
            language,
            livePrompt,
            guarded,
            onProblem = { msg ->
                if (session === guarded.owner) Diag.report(this@MainActivity, "Connection", msg)
            },
            model = model,
            tools = NovaTools.declarationsFor(sessionToolQuery)
        )
        guarded.owner = s
        session = s
        s.connect(handle)
    }

    private fun ensureAudio(): AudioEngine {
        audio?.let { return it }
        val engine = AudioEngine(
            onMicChunk = { chunk ->
                val out = VoiceGuardian.feedLiveChunk(this@MainActivity, chunk)
                session?.sendAudio(out)
            },
            onMicLevel = { orb.micLevel = it },
            onPlayLevel = { orb.voiceLevel = it },
            onPlayingChanged = { playing ->
                VoiceGuardian.setAssistantSpeaking(playing)
                main.post {
                    if (!userWantsSession || chatOnly) return@post
                    if (playing) {
                        orb.state = OrbView.State.SPEAKING
                        setStatus("BOL RAHI HU…")
                    } else {
                        orb.state = OrbView.State.LISTENING
                        setStatus("SUN RAHI HU…")
                    }
                }
            },
            onProblem = { msg ->
                main.post {
                    audioProblem = msg
                    Diag.report(this@MainActivity, "Audio", msg)
                    refreshDiag()
                }
            },
            onMicState = { active ->
                main.post {
                    micActive = active
                    if (active) {
                        audioProblem = null
                        Diag.resolve(this@MainActivity, "Audio")
                    }
                    refreshDiag()
                }
            }
        )
        engine.setBoost(1.2f)
        engine.setNoiseGuard(Prefs.noiseGuard(this))
        engine.setBargeInEnabled(Prefs.bargeInEnabled(this))
        audio = engine
        return engine
    }

    private fun stopSession(finalStatus: String?, resumeWake: Boolean = true) {
        userWantsSession = false
        sessionGeneration++
        sessionReady = false
        wakeQuery = null
        sessionToolQuery = null
        recoverScheduled = false
        CameraVision.stop()
        try {
            LiveScreenShare.stop(this)
        } catch (_: Throwable) {
        }
        session?.disconnect()
        session = null
        VoiceGuardian.endLiveSession()
        audio?.stop()
        audio = null
        GuardianAudioGate.resumeAfterSession()
        audioProblem = null
        micActive = false
        Diag.resolve(this, "Audio")
        Diag.resolve(this, "Connection")
        exitVoiceCallMode()
        chatOnly = false
        userBubble = null
        modelBubble = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        orb.state = OrbView.State.IDLE
        orb.micLevel = 0f
        orb.voiceLevel = 0f
        setStatus(finalStatus ?: "STANDBY")
        updateStartButton(false)
        refreshDiag()
        if (resumeWake && !maybeStartWake()) {
            setStatus(finalStatus ?: "STANDBY")
        }
        if (!Prefs.wakeEnabled(this)) stopWake()
    }

    private fun maybeStartWake(forceRestart: Boolean = false): Boolean {
        if (userWantsSession || chatOnly || wakeFailed) return false
        if (VoiceGuardian.awayArmed(this)) return false
        if (!Prefs.wakeEnabled(this)) return false
        if (Prefs.apiKey(this).isBlank()) return false
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        val ok = when {
            forceRestart && NovaWakeService.running -> NovaWakeService.restart(this)
            NovaWakeService.running -> NovaWakeService.resume(this)
            else -> NovaWakeService.start(this)
        }
        if (ok) {
            if (resumed && !userWantsSession) setStatus("Sun rahi hai…")
            showBatteryHintOnce()
        }
        return ok
    }

    private fun stopWake() {
        NovaWakeService.stop(this)
    }

    private fun isBatteryExempt(): Boolean = try {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(packageName) ?: true
    } catch (_: Throwable) {
        true
    }

    private fun showBatteryHintOnce() {
        if (batteryHintShown || isBatteryExempt()) return
        batteryHintShown = true
        toast("Background ke liye Settings me 'Allow Background (Battery)' dabao")
    }

    private fun requestBatteryExemption() {
        if (isBatteryExempt()) {
            toast("Battery optimization already off")
            return
        }
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
            try {
                startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
                toast("Battery settings open nahi hui")
            }
        }
    }

    private fun handleWakeWord() {
        if (userWantsSession) {
            pendingWakeQuery = null
            pendingWakeUltron = false
            return
        }
        if (!resumed) {
            pendingWake = true
            return
        }
        val query = pendingWakeQuery
        pendingWakeQuery = null
        val ultronWake = pendingWakeUltron
        pendingWakeUltron = false
        if (Prefs.apiKey(this).isBlank()) {
            Diag.report(this, "Setup", "Gemini API key set nahi hai")
            toast("Set your Gemini API key in Settings first")
            openSettingsUi()
            maybeStartWake()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Diag.report(this, "Permission", "Wake word ke liye mic permission nahi hai")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_WAKE)
            return
        }
        if (ultronWake) {
            if (Prefs.persona(this).id != UltronCore.PERSONA_ID) {
                Prefs.setPersona(this, UltronCore.PERSONA_ID)
            }
        } else if (Prefs.persona(this).id == UltronCore.PERSONA_ID) {
            Prefs.setPersona(this, Prefs.DEFAULT_PERSONA)
        }
        startSession(voiceMode = true, initialQuery = query)
    }

    private fun handleSocketFailure(message: String) {
        if (!userWantsSession || recoverScheduled) return
        val alreadyConnected = message.contains("already connected", ignoreCase = true)
        val goAway = message.contains("goaway", ignoreCase = true)
        val timedOut = message.contains("Setup timeout", ignoreCase = true)
        val expired = !alreadyConnected && (
            message.contains("1008") ||
                message.contains("session not found", ignoreCase = true) ||
                message.contains("expired", ignoreCase = true)
            )
        val networkIssue = isNetworkIssue(message)
        val handle = session?.resumptionHandle
        val maxRetries = when {
            alreadyConnected -> 4
            goAway -> 5
            networkIssue -> 8
            else -> 3
        }
        val canRetry = reconnects < maxRetries &&
            (handle != null || expired || timedOut || !sessionReady || networkIssue || goAway)
        if (canRetry) {
            reconnects++
            recoverScheduled = true
            orb.state = OrbView.State.CONNECTING
            setStatus(if (networkIssue) "NETWORK KA INTEZAAR…" else "CONNECT HO RAHI HU…")
            val first = message.lineSequence().firstOrNull().orEmpty().take(120)
            Diag.report(this, "Connection", "Connection retry $reconnects: $first")
            refreshDiag()
            val generation = sessionGeneration
            val badModel = !networkIssue && (
                message.contains("not found", ignoreCase = true) ||
                    message.contains("not supported", ignoreCase = true) ||
                    message.contains("invalid model", ignoreCase = true)
                )
            if (badModel) liveModelIndex = (liveModelIndex + 1) % LiveSession.MODELS.size
            val nextHandle = if (alreadyConnected) handle else if (expired || timedOut) null else handle
            val delay = when {
                alreadyConnected -> 1000L * reconnects
                goAway -> 700L
                expired || timedOut -> 1500L
                networkIssue -> minOf(5000L, 800L shl (reconnects - 1).coerceAtMost(3))
                else -> 800L
            }
            main.postDelayed({
                recoverScheduled = false
                if (userWantsSession && generation == sessionGeneration) {
                    connectWebSocket(nextHandle)
                }
            }, delay)
        } else {
            failSession(message)
        }
    }

    private fun isNetworkIssue(message: String): Boolean {
        val m = message.lowercase(Locale.US)
        return m.contains("unknownhost") ||
            m.contains("unable to resolve host") ||
            m.contains("no address associated") ||
            m.contains("network is unreachable") ||
            m.contains("no route to host") ||
            m.contains("failed to connect") ||
            m.contains("connection refused") ||
            m.contains("connectexception") ||
            m.contains("sockettimeoutexception") ||
            m.contains("etimedout") ||
            m.contains("eai_again") ||
            (m.contains("internet") && m.contains("disconnect"))
    }

    private fun failSession(raw: String) {
        val retryChatOnly = chatOnly
        stopSession(null, resumeWake = true)
        orb.state = OrbView.State.ERROR
        val first = raw.lineSequence().firstOrNull().orEmpty().take(100)
        setStatus("Error: $first")
        Diag.report(this, "Connection", "Connection fail: $first")
        refreshDiag()
        val resumeAfterDialog = {
            if (resumed && !maybeStartWake() && !userWantsSession) {
                setStatus("STANDBY")
            }
        }
        try {
            AlertDialog.Builder(this)
                .setTitle("Connection error")
                .setMessage(raw.take(4000))
                .setPositiveButton("Retry") { _, _ ->
                    startSession(voiceMode = !retryChatOnly)
                }
                .setNegativeButton("OK") { _, _ -> resumeAfterDialog() }
                .setOnCancelListener { resumeAfterDialog() }
                .show()
        } catch (_: Throwable) {
        }
    }

    private fun sendChatMessage() {
        val text = chatInput.text.toString().trim()
        if (text.isEmpty()) return
        chatInput.setText("")
        appendBubble(text, true)
        if (LocalCommands.tryHandle(this, text) { reply ->
            appendBubble(reply, false)
        }) {
            return
        }
        if (Prefs.apiKey(this).isBlank()) {
            if (LlmRouter.hasAnyProvider(this)) {
                runFallbackChat(text)
                return
            }
            Diag.report(this, "Setup", "Gemini API key set nahi hai")
            toast("Set your Gemini API key in Settings first")
            openSettingsUi()
            return
        }
        if (!userWantsSession) startSession(voiceMode = false, initialQuery = text)
        session?.sendText(text)
        if (sessionReady) setStatus("SOCH RAHI HU…")
    }

    private fun runFallbackChat(goal: String) {
        setStatus("SOCH RAHI HU…")
        Thread {
            val result = try {
                AgentEngine.run(this, AgentEngine.Params(goal = goal, source = "chat"))
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("error", t.message ?: t.javaClass.simpleName)
            }
            val text = if (result.optBoolean("ok", false)) {
                result.optString("result")
            } else {
                result.optString("error")
            }
            runOnUiThread {
                setStatus(if (userWantsSession) "ONLINE" else "STANDBY")
                if (text.isNotBlank()) appendBubble(text, false)
            }
        }.start()
    }

    private fun appendBubble(text: String, user: Boolean) {
        if (emptyHint.parent != null) messages.removeView(emptyHint)
        val existing = if (user) userBubble else modelBubble
        if (existing != null) {
            existing.append(text)
            scrollChat()
            return
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (user) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val bubble = TextView(this).apply {
            this.text = text
            setTextColor(if (user) Color.WHITE else NovaUi.text)
            textSize = 14.5f
            typeface = NovaUi.inter(this@MainActivity, 400)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(15), dp(10), dp(15), dp(11))
            maxWidth = resources.displayMetrics.widthPixels - dp(96)
            val big = dp(20).toFloat()
            val tight = dp(6).toFloat()
            if (user) {
                val bubbleColors = if (Glass.active()) {
                    intArrayOf(Color.parseColor("#22C8F5"), Color.parseColor("#356DFF"), Color.parseColor("#7B4BD8"))
                } else {
                    intArrayOf(NovaUi.accent, NovaUi.accentDeep)
                }
                background = NovaUi.gradient(this@MainActivity, bubbleColors, 20f).apply {
                    cornerRadii = floatArrayOf(big, big, big, big, tight, tight, big, big)
                }
                elevation = NovaUi.dp(this@MainActivity, 1.5f).toFloat()
            } else {
                background = NovaUi.rounded(this@MainActivity, NovaUi.card, 20f, Clay.withAlpha(NovaUi.accent, 46), 1f).apply {
                    cornerRadii = floatArrayOf(big, big, big, big, big, big, tight, tight)
                }
                elevation = NovaUi.dp(this@MainActivity, if (Glass.active()) 3 else 1).toFloat()
            }
        }
        row.addView(bubble)
        messages.addView(row)
        if (user) {
            userBubble = bubble
            HistoryStore.add(this, "You", text, Prefs.persona(this).id)
        } else {
            modelBubble = bubble
        }
        scrollChat()
    }

    private fun scrollChat() {
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun openSettingsUi() {
        if (::settingsUi.isInitialized) showSettingsPage() else showSettings()
    }

    private fun showOnboarding(fromSettings: Boolean = false) {
        if (!::onboardingUi.isInitialized) return
        onboardingFromSettings = fromSettings
        showOverlay("onboarding", onboardingUi.view())
    }

    private fun finishOnboarding() {
        Prefs.setOnboardingDone(this, true)
        onboardingFromSettings = false
        closeOverlay()
        if (Prefs.apiKey(this).isNotBlank()) {
            Diag.resolve(this, "Setup")
            setStatus("STANDBY")
        }
        refreshDiag()
        if (::homePage.isInitialized) homePage.refresh()
        toast("Nova taiyaar hai, Boss")
        if (Theme.palette.id != appliedThemeId) {
            appliedThemeId = Theme.palette.id
            try {
                recreate()
                return
            } catch (_: Throwable) {
            }
        }
        if (Prefs.apiKey(this).isNotBlank() && Prefs.wakeEnabled(this)) maybeStartWake()
    }

    private fun showSettings() {
        val prefs = Prefs.get(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        fun label(text: String) = TextView(this).apply {
            this.text = text
            setTextColor(Clean.ROSE_SOFT)
            textSize = 11.5f
            typeface = rajdhaniFont(600)
            letterSpacing = 0.16f
            setPadding(0, dp(10), 0, dp(4))
        }
        fun addSection(title: String, desc: String): LinearLayout {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = cardDrawable(
                    18f,
                    Clean.CARD,
                    Clean.STROKE,
                    1f
                )
                elevation = surfaceElevation()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            card.addView(TextView(this).apply {
                text = title
                setTextColor(Clean.ROSE)
                textSize = 13f
                typeface = rajdhaniFont(700)
                letterSpacing = 0.09f
            })
            card.addView(TextView(this).apply {
                text = desc
                setTextColor(Clean.SUBTEXT)
                textSize = 12.5f
                typeface = interFont(400)
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(4), 0, dp(6))
            })
            box.addView(card)
            return card
        }
        fun spinnerFor(items: List<String>, selected: Int): Spinner = Spinner(this@MainActivity).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                R.layout.spinner_item,
                items
            ).also { it.setDropDownViewResource(R.layout.spinner_dropdown) }
            setSelection(selected.coerceIn(0, (items.size - 1).coerceAtLeast(0)), false)
        }
        fun descView(text: String): TextView = TextView(this@MainActivity).apply {
            this.text = text
            setTextColor(Clean.SUBTEXT)
            textSize = 12f
            typeface = interFont(400)
            setPadding(0, dp(6), 0, 0)
        }

        val themeCard = addSection(
            "THEME",
            "App ka rang. Default Midnight — shaant, lagbhag kaala neela, ek saaf accent."
        )
        val themeSpinner = spinnerFor(
            Theme.THEMES.map { it.label },
            Theme.THEMES.indexOf(Theme.palette)
        )
        val themeDesc = descView(Theme.palette.desc)
        themeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                themeDesc.text = Theme.THEMES[position.coerceIn(0, Theme.THEMES.size - 1)].desc
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
        themeCard.addView(themeSpinner)
        themeCard.addView(themeDesc)

        val surfaceCard = addSection(
            "SURFACES",
            "Cards aur menus kaise dikhte hain — Flat default wala (solid cards aur patli border)."
        )
        val surfaceSpinner = spinnerFor(
            SurfaceStyle.values().map { it.label },
            Theme.surface.ordinal
        )
        val surfaceDesc = descView(Theme.surface.desc)
        surfaceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                surfaceDesc.text = SurfaceStyle.values()[position.coerceIn(0, SurfaceStyle.values().size - 1)].desc
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
        surfaceCard.addView(surfaceSpinner)
        surfaceCard.addView(surfaceDesc)

        val fontCard = addSection(
            "FONT",
            "Body text ka font — Inter default, isi me app design hua."
        )
        val fontSpinner = spinnerFor(
            FontStyle.values().map { it.label },
            Theme.font.ordinal
        )
        fontCard.addView(fontSpinner)

        val orbCard = addSection(
            "ORB & CHARACTER",
            "Orb ka palette aur style. Free mode me orb ke saath 1 character — Nova Anime (jald aa raha hai)."
        )
        orbCard.addView(label("ORB PALETTE"))
        val orbPaletteSpinner = spinnerFor(
            Theme.ORB_PALETTES.map { it.label },
            Theme.ORB_PALETTES.indexOf(Theme.orbPalette)
        )
        orbCard.addView(orbPaletteSpinner)
        orbCard.addView(label("ORB STYLE"))
        val orbStyleSpinner = spinnerFor(
            Theme.ORB_STYLES.map { it.label },
            Theme.ORB_STYLES.indexOf(Theme.orbStyle)
        )
        orbCard.addView(orbStyleSpinner)
        orbCard.addView(TextView(this@MainActivity).apply {
            text = "CHARACTER: Nova Anime · FREE — coming soon"
            setTextColor(Clean.SUBTEXT)
            textSize = 12.5f
            typeface = interFont(400)
            setPadding(0, dp(8), 0, 0)
        })

        val apiCard = addSection(
            "GEMINI API KEY",
            "Nova ke AI replies ke liye API key. Google AI Studio se free key le kar yahan paste karo."
        )
        val keyInput = EditText(this).apply {
            hint = "AIza..."
            setText(Prefs.apiKey(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setTextColor(Clean.TEXT)
            setHintTextColor(Clean.SUBTEXT)
            textSize = 15f
        }
        apiCard.addView(keyInput)

        val personaCard = addSection(
            "PERSONA",
            "Nova ka andaaz, avatar look aur default voice — turant switch karo."
        )
        val personaSpinner = Spinner(this)
        personaSpinner.adapter = ArrayAdapter(
            this,
            R.layout.spinner_item,
            Prefs.PERSONAS.map { "${it.name} · ${it.tagline}" }
        ).also { it.setDropDownViewResource(R.layout.spinner_dropdown) }
        val savedPersona = Prefs.persona(this)
        personaSpinner.setSelection(Prefs.PERSONAS.indexOf(savedPersona).coerceAtLeast(0))
        personaCard.addView(personaSpinner)

        val voiceCard = addSection(
            "VOICE",
            "Nova kis awaaz me bolega — female ya male voice choose karo. Persona badalne par default voice apne aap set ho jati hai."
        )
        val voiceSpinner = Spinner(this)
        voiceSpinner.adapter = ArrayAdapter(
            this,
            R.layout.spinner_item,
            Prefs.VOICES.map { Prefs.voiceLabel(it) }
        ).also { it.setDropDownViewResource(R.layout.spinner_dropdown) }
        val savedVoice = prefs.getString(Prefs.KEY_VOICE, Prefs.DEFAULT_VOICE)
            ?: Prefs.DEFAULT_VOICE
        voiceSpinner.setSelection(Prefs.VOICES.indexOf(savedVoice).coerceAtLeast(0))
        voiceCard.addView(voiceSpinner)

        val langCard = addSection(
            "LANGUAGE",
            "Nova is language me jawab dega. Aap Hinglish me bol ya likh sakte ho."
        )
        val langSpinner = Spinner(this)
        langSpinner.adapter = ArrayAdapter(
            this,
            R.layout.spinner_item,
            Prefs.LANGUAGES
        ).also { it.setDropDownViewResource(R.layout.spinner_dropdown) }
        val savedLang = prefs.getString(Prefs.KEY_LANG, Prefs.DEFAULT_LANG)
            ?: Prefs.DEFAULT_LANG
        langSpinner.setSelection(Prefs.LANGUAGES.indexOf(savedLang).coerceAtLeast(0))
        langCard.addView(langSpinner)

        val wakeCard = addSection(
            "WAKE WORD",
            "Bina touch kiye bol kar start karo. 'Hey Nova' ya 'Hey Ultron' bolo, ya apna wake word rakh sakte ho. Wake word ab phone par hi local model se sunta hai — pehli baar ~41 MB model download hoga, phir bina internet ke aur bina mic on/off flicker ke chalta rahega."
        )
        val wakeSwitch = Switch(this).apply {
            isChecked = Prefs.wakeEnabled(this@MainActivity)
            text = "Wake word se start karo (background me local model se sunta rahega)"
            setTextColor(Clean.TEXT)
            textSize = 13f
            setPadding(0, dp(4), 0, dp(4))
        }
        wakeCard.addView(wakeSwitch)
        wakeCard.addView(label("CUSTOM WAKE WORD"))
        val wakeWordInput = EditText(this).apply {
            hint = "Nova"
            setText(Prefs.wakeWord(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setTextColor(Clean.TEXT)
            setHintTextColor(Clean.SUBTEXT)
            textSize = 15f
        }
        wakeCard.addView(wakeWordInput)
        wakeCard.addView(label("WAKE SENSITIVITY"))
        val wakeSensitivitySpinner = Spinner(this)
        wakeSensitivitySpinner.adapter = ArrayAdapter(
            this,
            R.layout.spinner_item,
            listOf("Low", "Normal", "High")
        ).also { it.setDropDownViewResource(R.layout.spinner_dropdown) }
        wakeSensitivitySpinner.setSelection(Prefs.wakeSensitivity(this@MainActivity))
        wakeCard.addView(wakeSensitivitySpinner)
        val wakeOwnerSwitch = Switch(this).apply {
            isChecked = Prefs.ownerOnlyVoice(this@MainActivity)
            text = "Sirf owner ki awaaz par wake (Voice Guardian samples chahiye)"
            setTextColor(Clean.TEXT)
            textSize = 13f
            setPadding(0, dp(6), 0, dp(2))
        }
        wakeCard.addView(wakeOwnerSwitch)
        val wakeMediaSwitch = Switch(this).apply {
            isChecked = Prefs.wakeMediaGuard(this@MainActivity)
            text = "Media chalte waqt wake pause (YouTube/video/gaana)"
            setTextColor(Clean.TEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(4))
        }
        wakeCard.addView(wakeMediaSwitch)

        val assistantCard = addSection(
            "DEFAULT DIGITAL ASSISTANT",
            "Nova ko phone ka default digital assistant banao — home button long-press ya swipe karte hi Nova boliya mode me khulega."
        )
        val assistantOk = isDefaultAssistant()
        assistantCard.addView(TextView(this).apply {
            text = if (assistantOk) {
                "Enabled — Nova is the default digital assistant."
            } else {
                "Off — make Nova the default digital assistant so the assist gesture opens Nova directly."
            }
            setTextColor(if (assistantOk) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        assistantCard.addView(pillButton(
            if (assistantOk) "Default Assistant — Open Settings" else "Make Nova Default Assistant",
            13f,
            Clean.ROSE
        ) {
            if (assistantOk) openAssistantSettings() else requestDefaultAssistant()
        })

        val bargeCard = addSection(
            "BARGE-IN (BEECH ME BOLO)",
            "On karne par Nova bolte waqt aap beech me bol kar use rok sakte ho. Echo guard hai, par speaker se apni awaaz pakadne ka risk rehta hai — isliye default Off hai."
        )
        val bargeSwitch = Switch(this).apply {
            isChecked = Prefs.bargeInEnabled(this@MainActivity)
            text = "Barge-in on karo"
            setTextColor(Clean.TEXT)
            textSize = 13f
            setPadding(0, dp(4), 0, dp(4))
        }
        bargeCard.addView(bargeSwitch)

        val promptCard = addSection(
            "SYSTEM INSTRUCTION",
            "Nova ka behaviour aur style — jo yahan likhoge Nova har reply me follow karega."
        )
        val promptInput = EditText(this).apply {
            setText(
                prefs.getString(Prefs.KEY_PROMPT, Prefs.DEFAULT_PROMPT)
                    ?: Prefs.DEFAULT_PROMPT
            )
            setTextColor(Clean.TEXT)
            setHintTextColor(Clean.SUBTEXT)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
        }
        promptCard.addView(promptInput)

        val accCard = addSection(
            "ACCESSIBILITY (TAP, SWIPE, TYPE)",
            "On karne par Nova aapki taraf se screen pe tap, swipe aur type kar sakta hai."
        )
        val accEnabled = NovaAccessibilityService.isEnabled(this)
        accCard.addView(TextView(this).apply {
            text = if (accEnabled) {
                "Enabled — Nova can tap, swipe and type on screen."
            } else {
                "Off — enable Nova so it can tap, swipe and type for you."
            }
            setTextColor(if (accEnabled) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        accCard.addView(pillButton("Open Accessibility Settings", 13f, Clean.ROSE) {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Throwable) {
                toast("Accessibility settings open nahi hui")
            }
        })

        val writeCard = addSection(
            "MODIFY SYSTEM SETTINGS (BRIGHTNESS)",
            "Screen brightness badalne ki permission — brightness commands ke liye zaroori."
        )
        val writeEnabled = try {
            Settings.System.canWrite(this)
        } catch (_: Throwable) {
            false
        }
        writeCard.addView(TextView(this).apply {
            text = if (writeEnabled) {
                "Enabled — Nova can change screen brightness."
            } else {
                "Off — enable Nova so it can change screen brightness."
            }
            setTextColor(if (writeEnabled) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        writeCard.addView(pillButton("Open System Settings Access", 13f, Clean.ROSE) {
            openWriteSettingsPage()
        })

        val phoneCard = addSection(
            "CALL, SMS, CONTACTS & CALL LOG",
            "Contacts, call, SMS aur call log ki permissions — tabhi Nova call laga, message bhej/read kar payega."
        )
        val contactsOk = checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        val callOk = checkSelfPermission(Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val smsOk = checkSelfPermission(Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        val writeContactsOk = checkSelfPermission(Manifest.permission.WRITE_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        val smsReadOk = checkSelfPermission(Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
        val callLogOk = checkSelfPermission(Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED
        val phoneOk = contactsOk && callOk && smsOk && writeContactsOk && smsReadOk && callLogOk
        phoneCard.addView(TextView(this).apply {
            text = if (phoneOk) {
                "Enabled — Nova can call, read/save contacts, send/read SMS and read call log."
            } else {
                "Off — allow Contacts, Write contacts, Phone, SMS, Read SMS and Call log."
            }
            setTextColor(if (phoneOk) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        phoneCard.addView(pillButton("Allow Call, SMS & Contacts Permissions", 13f, Clean.ROSE) {
            val needed = mutableListOf<String>()
            if (!contactsOk) needed.add(Manifest.permission.READ_CONTACTS)
            if (!writeContactsOk) needed.add(Manifest.permission.WRITE_CONTACTS)
            if (!callOk) needed.add(Manifest.permission.CALL_PHONE)
            if (!smsOk) needed.add(Manifest.permission.SEND_SMS)
            if (!smsReadOk) needed.add(Manifest.permission.READ_SMS)
            if (!callLogOk) needed.add(Manifest.permission.READ_CALL_LOG)
            if (needed.isEmpty()) {
                toast("Permissions already granted")
            } else {
                requestPermissions(needed.toTypedArray(), REQ_PHONE)
            }
        })

        val locCard = addSection(
            "LOCATION (GPS)",
            "Location permission — tabhi Nova current location aur address bata payegi."
        )
        val locFineOk = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val locCoarseOk = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val locOk = locFineOk || locCoarseOk
        locCard.addView(TextView(this).apply {
            text = if (locOk) {
                "Enabled — Nova can read your current location."
            } else {
                "Off — allow Location permission so Nova can tell your current location."
            }
            setTextColor(if (locOk) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        locCard.addView(pillButton("Allow Location Permission", 13f, Clean.ROSE) {
            if (locOk) {
                toast("Permission already granted")
            } else {
                ensureLocationPermission()
            }
        })

        val mediaCard = addSection(
            "PHOTOS & MEDIA (GALLERY)",
            "Photos/Media permission — tabhi Nova gallery ki latest photos aur videos dekh payegi."
        )
        val mediaOk = MediaGalleryTool.hasMediaPermission(this)
        mediaCard.addView(TextView(this).apply {
            text = if (mediaOk) {
                "Enabled — Nova can browse photos and videos in your gallery."
            } else {
                "Off — allow Photos/Media permission so Nova can browse your gallery."
            }
            setTextColor(if (mediaOk) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        mediaCard.addView(pillButton("Allow Photos & Media Permission", 13f, Clean.ROSE) {
            if (mediaOk) {
                toast("Permission already granted")
            } else {
                ensureMediaPermission()
            }
        })

        val usageCard = addSection(
            "USAGE ACCESS (SCREEN TIME)",
            "Usage access permission — tabhi Nova screen time aur top apps bata payegi."
        )
        val usageOk = ScreenTimeTool.hasAccess(this)
        usageCard.addView(TextView(this).apply {
            text = if (usageOk) {
                "Enabled — Nova can show your screen time and top apps."
            } else {
                "Off — enable Nova in Usage access so it can show screen time."
            }
            setTextColor(if (usageOk) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        usageCard.addView(pillButton("Open Usage Access Settings", 13f, Clean.ROSE) {
            openUsageAccessPage()
        })

        val calCard = addSection(
            "CALENDAR (EVENTS)",
            "Calendar permission — tabhi Nova events padh aur add kar payega."
        )
        val calReadOk = checkSelfPermission(Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
        val calWriteOk = checkSelfPermission(Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
        val calOk = calReadOk && calWriteOk
        calCard.addView(TextView(this).apply {
            text = if (calOk) {
                "Enabled — Nova can read and add calendar events."
            } else {
                "Off — allow Calendar permission so Nova can read and add events."
            }
            setTextColor(if (calOk) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        calCard.addView(pillButton("Allow Calendar Permission", 13f, Clean.ROSE) {
            if (calOk) {
                toast("Permission already granted")
            } else {
                ensureCalendarPermission()
            }
        })

        val notifCard = addSection(
            "NOTIFICATION ACCESS (READ NOTIFICATIONS)",
            "Nova notifications padh aur reply kar sake iske liye — Notification access me Nova on karo."
        )
        val notifAccess = NovaNotificationListenerService.isEnabled(this)
        notifCard.addView(TextView(this).apply {
            text = if (notifAccess) {
                "Enabled — Nova can read your notifications."
            } else {
                "Off — enable Nova in Notification access so it can read notifications."
            }
            setTextColor(if (notifAccess) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        notifCard.addView(pillButton("Open Notification Access", 13f, Clean.ROSE) {
            openNotificationAccessPage()
        })

        val dndCard = addSection(
            "DO NOT DISTURB ACCESS (DND)",
            "Do Not Disturb on/off karne ki permission — DND commands ke liye zaroori."
        )
        val dndOk = try {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .isNotificationPolicyAccessGranted
        } catch (_: Throwable) {
            false
        }
        dndCard.addView(TextView(this).apply {
            text = if (dndOk) {
                "Enabled — Nova can turn Do Not Disturb on or off."
            } else {
                "Off — enable Nova in Do Not Disturb access so it can toggle DND."
            }
            setTextColor(if (dndOk) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        dndCard.addView(pillButton("Open DND Access", 13f, Clean.ROSE) {
            openDndAccessPage()
        })

        val bgCard = addSection(
            "BACKGROUND WAKE SERVICE",
            "Wake word background me chalu rakhne ke liye battery optimization off karo aur Quick Settings me 'Nova Wake' tile add karo."
        )
        val exempt = isBatteryExempt()
        bgCard.addView(TextView(this).apply {
            text = if (exempt) {
                "Enabled — Nova background me wake word sun sakta hai."
            } else {
                "Off — battery optimization off karo taaki Nova background me na mare."
            }
            setTextColor(if (exempt) Clean.ROSE else Clean.SUBTEXT)
            textSize = 13f
            setPadding(0, dp(2), 0, dp(6))
        })
        bgCard.addView(pillButton("Allow Background (Battery)", 13f, Clean.ROSE) {
            requestBatteryExemption()
        })
        bgCard.addView(pillButton("Open Quick Settings Tile Setup", 13f, Clean.ROSE) {
            toast("Quick Settings me 'Nova Wake' tile add karo")
        })

        val agentCard = addSection(
            "AGENT MODE",
            "Autonomous agent_task ke liye limits. Zyada steps = lambi task; time budget cross hone par agent pause ho jati hai (resume ho sakti hai)."
        )
        val stepsOptions = listOf(10, 20, 30, 50)
        val savedSteps = Prefs.agentMaxSteps(this)
        val stepsSpinner = spinnerFor(
            stepsOptions.map { "$it steps" },
            stepsOptions.indexOf(savedSteps).let { if (it < 0) 1 else it }
        )
        agentCard.addView(label("MAX STEPS"))
        agentCard.addView(stepsSpinner)
        val timeOptions = listOf(90, 150, 240, 300)
        val savedTime = Prefs.agentTimeBudgetSec(this)
        val timeSpinner = spinnerFor(
            timeOptions.map { "$it sec" },
            timeOptions.indexOf(savedTime).let { if (it < 0) 1 else it }
        )
        agentCard.addView(label("TIME BUDGET"))
        agentCard.addView(timeSpinner)
        val verifySwitch = Switch(this).apply {
            isChecked = Prefs.agentVerifyEnabled(this@MainActivity)
            text = "Self-verification — task ke baad read-only check"
            setTextColor(Clean.TEXT)
            textSize = 13f
            setPadding(0, dp(8), 0, dp(4))
        }
        agentCard.addView(verifySwitch)
        val clarifySwitch = Switch(this).apply {
            isChecked = Prefs.agentClarifyEnabled(this@MainActivity)
            text = "Clarification — ambiguous goal par sawaal poochho"
            setTextColor(Clean.TEXT)
            textSize = 13f
            setPadding(0, dp(4), 0, dp(4))
        }
        agentCard.addView(clarifySwitch)
        val quickSwitch = Switch(this).apply {
            isChecked = Prefs.agentQuickMode(this@MainActivity)
            text = "Quick Mode — planning/verification skip, fast flash-lite model"
            setTextColor(Clean.TEXT)
            textSize = 13f
            setPadding(0, dp(4), 0, dp(8))
        }
        agentCard.addView(quickSwitch)
        agentCard.addView(label("OPENCODE MODEL (FREE)"))
        val opencodeModelInput = EditText(this).apply {
            hint = Prefs.DEFAULT_OPENCODE_MODEL
            setText(Prefs.opencodeModel(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setTextColor(Clean.TEXT)
            setHintTextColor(Clean.SUBTEXT)
            textSize = 14f
        }
        agentCard.addView(opencodeModelInput)
        agentCard.addView(TextView(this).apply {
            text = "Free opencode models: " + Prefs.OPENCODE_FREE_MODELS.joinToString(", ") + ". Zero cost, no paid plan."
            setTextColor(Clean.SUBTEXT)
            textSize = 12f
            setPadding(0, dp(4), 0, dp(4))
        })

        val permCard = addSection(
            "TOOL PERMISSIONS",
            "Risky tools ke liye Nova kya kare: Auto = bina poochhe kare; Confirm = har baar Allow/Deny poochhe; Block = tool band."
        )
        val policySpinners = LinkedHashMap<String, Spinner>()
        for (tool in ToolPolicy.RISKY) {
            permCard.addView(label(tool.uppercase()))
            val sp = spinnerFor(
                ToolPolicy.POLICY_LABELS,
                ToolPolicy.indexOf(ToolPolicy.policy(this, tool))
            )
            permCard.addView(sp)
            policySpinners[tool] = sp
        }

        val scroll = ScrollView(this).apply { addView(box) }
        val titleView = TextView(this).apply {
            text = "SETTINGS"
            setTextColor(Clean.TEXT)
            textSize = 25f
            typeface = wordmarkFont()
            letterSpacing = 0.06f
            setPadding(dp(22), dp(20), dp(22), dp(4))
            setShadowLayer(dp(8).toFloat(), 0f, 0f, Clay.withAlpha(Clean.ROSE, 150))
        }
        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(titleView)
            .setView(scroll)
            .setPositiveButton("SAVE", null)
            .setNegativeButton("CANCEL", null)
            .create()
        dialog.setOnShowListener {
            try {
                dialog.window?.setBackgroundDrawable(
                    rounded(Theme.palette.bg, 24f, Clean.STROKE, 1f)
                )
            } catch (_: Throwable) {
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                setTextColor(Clean.ROSE)
                typeface = rajdhaniFont(700)
                letterSpacing = 0.08f
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).apply {
                setTextColor(Clean.SUBTEXT)
                typeface = rajdhaniFont(600)
                letterSpacing = 0.08f
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newTheme = Theme.THEMES[themeSpinner.selectedItemPosition.coerceIn(0, Theme.THEMES.size - 1)]
                val newSurface = SurfaceStyle.values()[surfaceSpinner.selectedItemPosition.coerceIn(0, SurfaceStyle.values().size - 1)]
                val newFont = FontStyle.values()[fontSpinner.selectedItemPosition.coerceIn(0, FontStyle.values().size - 1)]
                val newOrbPalette = Theme.ORB_PALETTES[orbPaletteSpinner.selectedItemPosition.coerceIn(0, Theme.ORB_PALETTES.size - 1)]
                val newOrbStyle = Theme.ORB_STYLES[orbStyleSpinner.selectedItemPosition.coerceIn(0, Theme.ORB_STYLES.size - 1)]
                val visualChanged = newTheme.id != Theme.palette.id ||
                    newSurface != Theme.surface ||
                    newFont != Theme.font ||
                    newOrbPalette.id != Theme.orbPalette.id ||
                    newOrbStyle.id != Theme.orbStyle.id
                Theme.save(
                    this@MainActivity,
                    newTheme.id,
                    newSurface.id,
                    newFont.id,
                    newOrbPalette.id,
                    newOrbStyle.id
                )
                Prefs.saveApiKey(this@MainActivity, keyInput.text.toString())
                val promptText = promptInput.text.toString().trim()
                val wakeOn = wakeSwitch.isChecked
                val wakeWordValue = wakeWordInput.text.toString().trim().ifEmpty { "Nova" }
                val wakeSensitivity = wakeSensitivitySpinner.selectedItemPosition
                val wakeOwnerOnly = wakeOwnerSwitch.isChecked
                val wakeMediaGuard = wakeMediaSwitch.isChecked
                val bargeIn = bargeSwitch.isChecked
                val agentSteps = stepsOptions[stepsSpinner.selectedItemPosition
                    .coerceIn(0, stepsOptions.size - 1)]
                val agentTime = timeOptions[timeSpinner.selectedItemPosition
                    .coerceIn(0, timeOptions.size - 1)]
                val agentVerify = verifySwitch.isChecked
                val agentClarify = clarifySwitch.isChecked
                val agentQuick = quickSwitch.isChecked
                val policyMap = LinkedHashMap<String, String>()
                for ((tool, sp) in policySpinners) {
                    policyMap[tool] = ToolPolicy.POLICY_LABELS[
                        sp.selectedItemPosition.coerceIn(0, ToolPolicy.POLICY_LABELS.size - 1)
                    ].lowercase()
                }
                ToolPolicy.saveAll(this@MainActivity, policyMap)
                val chosenPersona = Prefs.PERSONAS[
                    personaSpinner.selectedItemPosition.coerceIn(0, Prefs.PERSONAS.size - 1)
                ]
                val chosenVoice = if (chosenPersona.id != savedPersona.id) chosenPersona.voice
                    else Prefs.VOICES[
                        voiceSpinner.selectedItemPosition.coerceIn(0, Prefs.VOICES.size - 1)
                    ]
                prefs.edit()
                    .putString(Prefs.KEY_PERSONA, chosenPersona.id)
                    .putString(Prefs.KEY_VOICE, chosenVoice)
                    .putString(Prefs.KEY_LANG, Prefs.LANGUAGES[langSpinner.selectedItemPosition])
                    .putBoolean(Prefs.KEY_WAKE, wakeOn)
                    .putString(Prefs.KEY_WAKE_WORD, wakeWordValue)
                    .putInt(Prefs.KEY_WAKE_SENSITIVITY, wakeSensitivity)
                    .putBoolean(Prefs.KEY_WAKE_OWNER_ONLY, wakeOwnerOnly)
                    .putBoolean(Prefs.KEY_WAKE_MEDIA_GUARD, wakeMediaGuard)
                    .putBoolean(Prefs.KEY_BARGE_IN, bargeIn)
                    .putInt(Prefs.KEY_AGENT_MAX_STEPS, agentSteps)
                    .putInt(Prefs.KEY_AGENT_TIME_BUDGET, agentTime)
                    .putBoolean(Prefs.KEY_AGENT_VERIFY, agentVerify)
                    .putBoolean(Prefs.KEY_AGENT_CLARIFY, agentClarify)
                    .putBoolean(Prefs.KEY_AGENT_QUICK_MODE, agentQuick)
                    .putString(
                        Prefs.KEY_OPENCODE_MODEL,
                        opencodeModelInput.text.toString().trim().ifEmpty { Prefs.DEFAULT_OPENCODE_MODEL }
                    )
                    .putString(
                        Prefs.KEY_PROMPT,
                        if (promptText.isEmpty()) Prefs.DEFAULT_PROMPT else promptText
                    )
                    .apply()
                UltronLook.applyForPersona(this, chosenPersona.id)
                if (::homePage.isInitialized) homePage.applyPersona()
                dialog.dismiss()
                lastAgentRev = -1
                if (userWantsSession) stopSession("STANDBY", resumeWake = false)
                if (!wakeOn) {
                    if (userWantsSession) NovaWakeService.pause(this) else stopWake()
                }
                if (Prefs.apiKey(this@MainActivity).isBlank()) {
                    Diag.report(this@MainActivity, "Setup", "Gemini API key set nahi hai")
                    setStatus("Settings me Gemini API key set karo")
                } else {
                    Diag.resolve(this@MainActivity, "Setup")
                    if (!userWantsSession) {
                        wakeFailed = false
                        val ask = wakePermissionIssues()
                        if (wakeOn && ask.isNotEmpty()) {
                            requestPermissions(ask, REQ_WAKE)
                        } else if (!maybeStartWake(forceRestart = true)) {
                            setStatus("STANDBY")
                        }
                    }
                }
                refreshDiag()
                toast(if (visualChanged) "Theme apply ho gaya" else "Saved")
                if (visualChanged) recreate()
            }
        }
        dialog.show()
    }

    private fun setStatus(text: String) {
        if (!::status.isInitialized) return
        val raw = text.trim()
        val shown = when (raw.uppercase(Locale.getDefault())) {
            "STANDBY", "CHAT MODE", "SUN RAHI HU…", "SUN RAHI HU..." -> "Sun rahi hai…"
            "CONNECT HO RAHI HU…", "CONNECT HO RAHI HU..." -> "Connect ho rahi hu…"
            "SOCH RAHI HU…", "SOCH RAHI HU..." -> "Soch rahi hu…"
            "BOL RAHI HU…", "BOL RAHI HU..." -> "Bol rahi hu…"
            "LIKH RAHI HU…", "LIKH RAHI HU..." -> "Likh rahi hu…"
            else -> raw
        }
        status.text = shown
        status.visibility = View.VISIBLE
    }

    private fun refreshDiag() {
        if (!::diagBanner.isInitialized) return
        val issues = Diag.issues(this)
        micActive = audio?.isMicActive ?: false
        if (issues.isEmpty()) {
            diagBanner.visibility = View.GONE
            diagBanner.text = ""
        } else {
            val latestLine = issues.last()
            val latest = latestLine.substringAfter("] ", latestLine)
            val extra = if (issues.size > 1) " (+${issues.size - 1} aur)" else ""
            diagBanner.visibility = View.VISIBLE
            diagBanner.text = "Problem: $latest$extra · tap karke dekho"
            diagBanner.setTextColor(Clay.lighten(Clean.DANGER, 0.45f))
            diagBanner.background = ripple(
                cardDrawable(
                    18f,
                    Clay.withAlpha(Clean.DANGER, 30),
                    Clean.DANGER,
                    1f
                )
            )
        }
    }

    private fun showDiagDialog() {
        val issues = Diag.issues(this)
        val micState = when {
            audio == null -> "idle (voice session off)"
            micActive -> "ACTIVE"
            else -> "PROBLEM — ${audioProblem ?: "mic start nahi hua"}"
        }
        val wakeError = NovaWakeService.lastError
        val info = buildString {
            appendLine("MIC: $micState")
            appendLine(
                "WAKE: ${NovaWakeService.statusText()}" +
                    (if (wakeError != null) " — $wakeError" else "")
            )
            val grammar = when (WakeTrace.grammarUsed) {
                true -> "on"
                false -> "off (fallback)"
                null -> "not started"
            }
            appendLine("WAKE DEBUG: grammar=$grammar word=\"${WakeTrace.wakeWordUsed}\"")
            if (WakeTrace.lastPartial.isNotBlank()) {
                appendLine("WAKE PARTIAL: ${WakeTrace.lastPartial}")
            }
            val finals = WakeTrace.finalsSummary()
            if (finals.isNotBlank()) appendLine("WAKE HEARD: $finals")
            val hits = WakeTrace.hitsSummary()
            if (hits.isNotBlank()) appendLine("WAKE HITS: $hits")
            val rejects = WakeTrace.rejectsSummary()
            if (rejects.isNotBlank()) appendLine("WAKE REJECTS: $rejects")
            appendLine(
                "SESSION: " + when {
                    !userWantsSession -> "off"
                    sessionReady -> "connected"
                    else -> "connecting"
                }
            )
            appendLine("VOICE: ${Prefs.get(this@MainActivity).getString(Prefs.KEY_LANG, Prefs.DEFAULT_LANG)} / ${Prefs.get(this@MainActivity).getString(Prefs.KEY_VOICE, Prefs.DEFAULT_VOICE)}")
            appendLine("MODEL: ${LiveSession.MODELS[liveModelIndex.coerceIn(0, LiveSession.MODELS.size - 1)].removePrefix("models/")}")
            appendLine("AUDIO: prebuffer ${AudioEngine.lastCushionMs}ms (adaptive)")
            appendLine("STARTUP: ${Diag.startupSummary(this@MainActivity)}")
            batteryAuditLine().takeIf { it.isNotBlank() }?.let { appendLine("BATTERY: $it") }
            val crashes = Diag.crashCount(this@MainActivity)
            if (crashes > 0) appendLine("CRASHES: $crashes recorded")
            appendLine()
            if (issues.isEmpty()) {
                append("Koi problem record nahi hai. Sab theek chal raha hai.")
            } else {
                appendLine("PROBLEMS (${issues.size}):")
                issues.forEach { appendLine(it) }
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Nova Health / Problems")
            .setMessage(info)
            .setPositiveButton("Band karo", null)
            .setNeutralButton("Copy") { _, _ ->
                copyToClipboard(info)
                toast("Problems copy ho gaye")
            }
            .setNegativeButton("Clear") { _, _ ->
                Diag.clear(this)
                refreshDiag()
            }
            .show()
    }

    private fun batteryAuditLine(): String {
        return try {
            val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
            val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            val rawTemp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            val temp = if (rawTemp > 0) rawTemp / 10f else null
            val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus ?: -1
            } else {
                -1
            }
            val summary = AuditCore.batterySummary(pct, charging, temp)
            val thermalText = if (thermal >= 0) " · thermal ${AuditCore.thermalLabel(thermal)}" else ""
            val verdict = AuditCore.batteryVerdict(pct, charging, temp)?.let { " — $it" }.orEmpty()
            summary + thermalText + verdict
        } catch (_: Throwable) {
            ""
        }
    }

    private fun copyToClipboard(text: String) {
        try {
            val manager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return
            manager.setPrimaryClip(ClipData.newPlainText("Nova problems", text))
        } catch (_: Throwable) {
        }
    }

    private fun updateStartButton(running: Boolean) {
        if (!::voiceFab.isInitialized) return
        voiceFab.elevation = dp(8).toFloat()
        voiceFab.clipToOutline = true
        if (running) {
            voiceFab.background = NovaUi.ripple(
                this,
                circleGradient(
                    intArrayOf(
                        Color.parseColor("#22D3EE"),
                        Color.parseColor("#7B4BD8"),
                        Color.parseColor("#EE7FC4")
                    ),
                    Color.WHITE,
                    3
                ),
                Clay.withAlpha(Color.WHITE, 80)
            )
            voiceFabLabel.visibility = View.GONE
            voiceFabIcon.visibility = View.VISIBLE
            voiceFabIcon.name = "stop"
            voiceFabIcon.tint = Color.WHITE
        } else {
            voiceFab.background = NovaUi.ripple(
                this,
                circleGradient(
                    intArrayOf(
                        Color.parseColor("#67E8F9"),
                        Color.parseColor("#3B82F6"),
                        Color.parseColor("#7C3AED")
                    ),
                    Color.WHITE,
                    3
                ),
                Clay.withAlpha(Color.WHITE, 80)
            )
            voiceFabLabel.visibility = View.VISIBLE
            voiceFabIcon.visibility = View.GONE
        }
        if (::voicePulse.isInitialized) voicePulse.active = running
    }

    private fun circleGradient(colors: IntArray, strokeColor: Int, strokeDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            orientation = GradientDrawable.Orientation.TL_BR
            this.colors = colors
            setStroke(dp(strokeDp), strokeColor)
        }

    private fun primaryGradient(radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
            colors = intArrayOf(Clean.ROSE_HI, Clean.ROSE_DEEP)
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setStroke(dp(1), Clay.withAlpha(Clean.ROSE_HI, 140))
        }

    private fun primaryButton(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.WHITE)
        typeface = rajdhaniFont(700)
        letterSpacing = 0.09f
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = ripple(primaryGradient(26f))
        setOnClickListener { onClick() }
    }

    private fun pillButton(
        text: String,
        sizeSp: Float,
        textColor: Int,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(textColor)
        typeface = rajdhaniFont(600)
        letterSpacing = 0.08f
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = ripple(
            rounded(
                Clean.CARD,
                22f,
                Clean.STROKE,
                1f
            )
        )
        setOnClickListener { onClick() }
    }

    private fun ripple(content: Drawable): Drawable =
        RippleDrawable(ColorStateList.valueOf(Clay.withAlpha(Clean.ROSE, 77)), content, null)

    private fun interFont(weight: Int): Typeface = when (Theme.font) {
        FontStyle.RAJDHANI -> rajdhaniFont(weight)
        FontStyle.MONO -> monoFont()
        else -> when (weight) {
            700 -> resources.getFont(R.font.inter_bold)
            600 -> resources.getFont(R.font.inter_semibold)
            500 -> resources.getFont(R.font.inter_medium)
            else -> resources.getFont(R.font.inter_regular)
        }
    }

    private fun rajdhaniFont(weight: Int): Typeface = when (weight) {
        700 -> resources.getFont(R.font.rajdhani_bold)
        600 -> resources.getFont(R.font.rajdhani_semibold)
        else -> resources.getFont(R.font.rajdhani_medium)
    }

    private fun monoFont(): Typeface = resources.getFont(R.font.jetbrains_mono)

    private fun wordmarkFont(): Typeface = resources.getFont(R.font.lilita_one)

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int, strokeDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setColor(fill)
            if (Color.alpha(stroke) > 0) setStroke(dp(strokeDp.toInt()).coerceAtLeast(1), stroke)
        }
    }

    private fun enterVoiceCallMode() {
        val manager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try {
            if (audioFocusRequest == null) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                audioFocusRequest = req
                manager.requestAudioFocus(req)
            }
        } catch (_: Throwable) {
        }
        try {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val speaker = manager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                val routed = speaker != null && manager.setCommunicationDevice(speaker)
                if (!routed) {
                    @Suppress("DEPRECATION")
                    manager.isSpeakerphoneOn = true
                }
            } else {
                @Suppress("DEPRECATION")
                manager.isSpeakerphoneOn = true
            }
            try {
                val maxVolume = manager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
                manager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, maxVolume, 0)
            } catch (_: Throwable) {
            }
        } catch (_: Throwable) {
        }
    }

    private fun exitVoiceCallMode() {
        try {
            val manager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioFocusRequest?.let { req ->
                try {
                    manager.abandonAudioFocusRequest(req)
                } catch (_: Throwable) {
                }
            }
            audioFocusRequest = null
        } catch (_: Throwable) {
        }
        try {
            val manager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                manager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                manager.isSpeakerphoneOn = false
            }
            manager.mode = AudioManager.MODE_NORMAL
        } catch (_: Throwable) {
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
