package com.nova.live

import java.util.Locale

object SettingsSearchCore {

    const val LEGACY = "legacy"

    data class Section(val key: String, val title: String, val desc: String)

    data class Entry(
        val id: String,
        val title: String,
        val desc: String,
        val categoryKey: String,
        val keywords: String = ""
    )

    data class Hit(
        val section: Section?,
        val entry: Entry?,
        val score: Int
    ) {
        val isSection: Boolean get() = section != null
        val key: String get() = section?.key ?: entry?.categoryKey.orEmpty()
        val title: String get() = section?.title ?: entry?.title.orEmpty()
        val desc: String get() = section?.desc ?: entry?.desc.orEmpty()
    }

    val sections = listOf(
        Section("themes", "Themes Studio", "Avatar, theme, surface aur font customize karo"),
        Section("call", "AI Call Assistant", "Call screening, spam aur unknown calls"),
        Section("assistant", "Assistant", "Sub-agents: Gemini + DeepSeek aur API keys"),
        Section("voice", "Voice & Noise Guard", "Voice, language, wake word aur noise guard"),
        Section("agent", "Agent & Termux", "OpenCode, Termux, APK build aur autonomous agents"),
        Section("kaam", "Permissions & Kaam", "SMS, contacts, location, media, system aur Termux permissions"),
        Section("social", "Social & Connectors", "Apps aur connectors ke shortcuts"),
        Section("connectors", "Connectors & Sync", "Email, Auto-reply, Birthdays, Habits, Smart Home, PC aur Cloud Sync"),
        Section("advanced", "Advanced features", "History, agent, diagnostics aur full settings"),
        Section("safety", "Look & Safety", "Themes, memory aur privacy controls")
    )

    val entries = listOf(
        entry("persona", "Persona", "Nova ka andaaz, avatar look aur default voice — Nova, Pro, Rogue, Ultron mode switch karo", "themes", "persona mode character avatar voice nova pro rogue ultron"),
        entry("avatar-outfit", "Outfit", "Avatar ke kapde aur outfit style badlo", "themes", "outfit kapde clothes avatar look"),
        entry("avatar-hair", "Hair", "Avatar ka hairstyle badlo", "themes", "hair baal avatar style"),
        entry("avatar-eyes", "Eyes", "Avatar ki aankhon ka rang badlo", "themes", "eyes aankh avatar look"),
        entry("avatar-bg", "Background", "Avatar ka background style badlo", "themes", "background bg avatar"),
        entry("app-theme", "App Theme", "Light soft themes ya dark themes — app ka rang turant apply hota hai", "themes", "theme rang colour color light dark clay glass"),
        entry("surface-style-themes", "Surface Style", "Cards aur menus ka surface style — glass ya clay", "themes", "surface glass clay style"),
        entry("font", "Font", "App ka font style badlo", "themes", "font text likhai"),

        entry("call-screening-on", "Call screening on rakho", "Nova calls screen kare jab Call Screening role mila ho", "call", "call screening phone filter unknown"),
        entry("spam-calls-flag", "Spam calls flag karo", "Unknown ya spam jaise numbers ko Nova spam mark karegi", "call", "spam calls flag fraud"),
        entry("unknown-numbers-screen", "Unknown numbers screen karo", "Jo contact me nahi hai unhe bhi screen karo", "call", "unknown numbers contact"),
        entry("spam-calls-reject", "Spam calls auto-reject karo", "Spam-marked ya spam list wale calls Nova reject kar degi (default OFF)", "call", "spam block reject calls auto"),
        entry("call-screening-role", "Call Screening Role", "Android me Nova ko Call Screening app banao", "call", "call screening role permission"),
        entry("screened-calls", "Screened Calls", "Screened calls ka record aur log", "call", "screened calls log history"),

        entry("gemini-key", "Gemini API Key", "AIza Gemini API key — live voice, screen vision, camera analysis; extra Gemini keys bhi", "assistant", "gemini api key aiza live voice vision camera extra keys"),
        entry("deepseek-key", "DeepSeek API Key", "DeepSeek sub-agent on/off aur sk API key", "assistant", "deepseek api key sub agent coding reasoning"),
        entry("openrouter-fallback", "OpenRouter Fallback (free models)", "OpenRouter fallback on/off, sk-or API key aur model ID", "assistant", "openrouter fallback free models key model"),
        entry("api-usage-guard", "API Usage & Cost Guard", "Free models only toggle, daily paid token budget, usage stats refresh aur reset", "assistant", "usage cost guard api budget tokens daily paid free models only stats reset"),
        entry("image-generation", "Image Generation", "generate_image — Gemini image model aur Pollinations fallback", "assistant", "image generation photo banao generate picture"),
        entry("custom-tools-mcp", "Custom Tools & MCP", "Custom HTTP tools aur MCP servers JSON add, save aur sync karo", "assistant", "custom tools mcp http server json api"),
        entry("assistant-legacy", "Poori assistant settings kholo", "Legacy assistant panel kholo", "assistant", "poori assistant settings legacy"),

        entry("noise-guard-on", "Noise Guard on", "Voice sunte waqt background noise filter karo", "voice", "noise guard shor background awaaz filter mic"),
        entry("custom-wake-word", "Custom Wake Word", "Nova ko kis naam se bulaoge (default Nova) — offline local wake model", "voice", "wake word custom bulao naam jadoo nova"),
        entry("wake-sensitivity", "Wake Sensitivity", "Low, Normal ya High wake sensitivity", "voice", "wake sensitivity low normal high"),
        entry("wake-battery-saver", "Wake battery saver on", "Lambe silence me wake decoder pause karke battery bachao", "voice", "wake battery saver background battery"),
        entry("wake-owner-only", "Sirf owner ki awaaz par wake", "Doosre logon ki awaaz par wake block karo (Voice Guardian voiceprint chahiye)", "voice", "owner awaaz voiceprint wake doosre log guardian"),
        entry("wake-media-guard", "Media chalte waqt wake pause", "YouTube, video ya gaana chalte waqt wake word pause rakho", "voice", "media youtube video gaana music wake pause"),
        entry("voice-settings", "Voice settings", "Voice aur language chuno", "voice", "voice settings language bhasha awaaz"),
        entry("wake-word-settings", "Wake word settings", "Nova ko bulaane par sunna shuru kare", "voice", "wake word settings"),
        entry("mic-permission", "Mic permission", "Voice aur wake word sunne ke liye microphone permission", "voice", "mic microphone permission voice"),
        entry("notification-access-voice", "Notification access", "Nova notifications sun sake", "voice", "notification access read notifications"),

        entry("termux-permission", "Termux permission", "Nova ko Termux me commands chalane do (RUN_COMMAND)", "agent", "termux permission run command shell"),
        entry("termux-app-open", "Termux app kholo", "allow-external-apps check karo", "agent", "termux app kholo open external apps"),
        entry("opencode-model", "OpenCode model", "Free OpenCode models (10) aur custom model — tap = instant save", "agent", "opencode model free deepseek flint hy4 iceman mimo muse nemotron crux big pickle coding agent"),
        entry("agent-tasks", "Agent / Tasks", "agent_task, agent_control aur saved checkpoints", "agent", "agent tasks checkpoint autonomous"),
        entry("agent-limits-rules", "Agent limits & rules", "Max steps, time budget, verification aur tool policy", "agent", "agent limits rules max steps time budget verification tool policy"),

        entry("sms-read", "SMS read", "read_sms — recent SMS aur OTP padhna", "kaam", "sms read otp message"),
        entry("phone-sms", "Phone & SMS", "call, send_sms aur WhatsApp message ke liye", "kaam", "phone call sms whatsapp permission"),
        entry("call-log", "Call log", "call_log — recent aur missed calls dekho", "kaam", "call log missed calls history"),
        entry("contacts-read", "Contacts padho", "contacts — naam, number, email search karo", "kaam", "contacts padho search number email"),
        entry("contact-save", "Contact save karo", "add_contact — naya contact save karna", "kaam", "contact save add naya"),
        entry("location", "Location", "location — current GPS address aur coordinates", "kaam", "location gps address coordinates"),
        entry("camera", "Camera", "take_photo, vision aur scan_qr", "kaam", "camera photo take vision qr scan"),
        entry("document-scanner", "Document scanner", "doc_scan — multi-page scan, OCR aur PDF (Downloads/Nova)", "kaam", "document scanner scan ocr pdf doc"),
        entry("photos-media", "Photos & Media", "media_gallery — latest photos aur videos dhoondo", "kaam", "photos media gallery video photo"),
        entry("usage-access", "Usage access", "screen_time — aaj ka app usage aur screen time", "kaam", "usage access screen time app usage"),
        entry("accessibility-service", "Accessibility service", "Screen padhna aur tap/swipe karna, clipboard history, macros", "kaam", "accessibility service screen read tap swipe macro clipboard"),
        entry("files-access", "Files access", "file_manager, pdf_image_toolkit, read_file, list_files — shared storage", "kaam", "files access storage file manager pdf images"),
        entry("display-over-other-apps", "Display over other apps", "floating_bubble — draggable Nova bubble", "kaam", "display over other apps overlay floating bubble"),
        entry("floating-bubble", "Floating bubble", "Floating Nova bubble on ya off karo", "kaam", "floating bubble on off"),
        entry("clipboard-history", "Clipboard history", "clipboard_ai — copied text, search aur AI actions", "kaam", "clipboard history copy text paste"),
        entry("phone-automation-tools", "Phone Automation tools", "clipboard_ai, macro_recorder, file_manager, pdf_image_toolkit, screen_recorder, screenshot_ai, focus_automation, floating_bubble, share_inbox", "kaam", "phone automation macro recorder screen recorder screenshot focus share inbox"),
        entry("notification-access-kaam", "Notification access", "Notifications padh ke reply kar sake", "kaam", "notification access notifications read reply"),
        entry("notification-permission", "Notification permission", "Nova ke apne alerts dikhane ke liye", "kaam", "notification permission alerts"),
        entry("modify-system-settings", "Modify system settings", "Brightness aur system settings badalna", "kaam", "modify system settings brightness write"),
        entry("dnd-access", "Do Not Disturb access", "Ringer mode silent, vibrate ya normal — DND", "kaam", "dnd do not disturb silent vibrate ringer"),
        entry("battery-optimization", "Battery optimization", "Background me Nova band na ho", "kaam", "battery optimization background"),
        entry("health-connect", "Health Connect", "health_data — steps, sleep, heart rate, workouts", "kaam", "health connect steps sleep heart rate workout"),
        entry("expense-tracker-sms", "Expense tracker (SMS scan)", "expenses — bank aur UPI SMS se kharch track karo", "kaam", "expense tracker kharcha paisa sms bank upi"),
        entry("calendar", "Calendar", "Events padhna aur add karna", "kaam", "calendar events"),
        entry("history", "History", "Pichhli baatein aur purani baaton ka record dekho", "advanced", "history pichhli baatein chat record"),
        entry("shortcut-agent-tasks", "Agent / Tasks", "Chal rahe aur seekhe hue kaam", "kaam", "agent tasks shortcuts"),

        entry("whatsapp", "WhatsApp", "WhatsApp app kholo", "social", "whatsapp app chat message"),
        entry("youtube", "YouTube", "YouTube app kholo", "social", "youtube video app"),
        entry("instagram", "Instagram", "Instagram app kholo", "social", "instagram app reels"),
        entry("gmail", "Gmail", "Gmail app kholo", "social", "gmail email app"),
        entry("google-maps", "Google Maps", "Google Maps app kholo", "social", "maps google location navigation"),
        entry("spotify", "Spotify", "Spotify app kholo", "social", "spotify music gaana song"),

        entry("email-inbox", "Email Inbox (IMAP + SMTP)", "Email address, App Password, IMAP host aur SMTP host — Nova inbox padh aur mail bhej sakti hai", "connectors", "email inbox imap smtp gmail app password mail"),
        entry("smart-home-ha", "Smart Home (Home Assistant)", "Home Assistant URL aur long-lived access token — lights, AC, switches on/off", "connectors", "smart home home assistant ghar lights ac switch url token"),
        entry("pc-control", "PC Control (SSH / SCP / ADB)", "PC host/IP, username, SSH port, password aur ADB commands", "connectors", "pc control laptop ssh scp adb host username port"),
        entry("cloud-sync", "Cloud Sync (WebDAV Backup)", "WebDAV URL, username, password aur Sync Passphrase — encrypted backup", "connectors", "cloud sync webdav backup yaadein notes expenses settings passphrase"),
        entry("expense-budget", "Expense Budget", "Monthly kharch ki limit (0 = off) aur subscriptions", "connectors", "expense budget monthly kharch paisa subscription limit"),
        entry("auto-reply", "Auto-Reply (WhatsApp, SMS & Calls)", "Busy auto-reply mode Off, DND Only, Always; known contacts calls aur auto-reply message", "connectors", "auto reply whatsapp sms calls busy dnd always message"),
        entry("notif-speak", "Notification Read-Aloud & Caller Announce", "Incoming notifications bol kar sunao, locked screen only, caller ka naam bolo, TTS test", "connectors", "notification read aloud bol kar sunao tts caller naam announce call"),
        entry("birthdays", "Birthdays & Anniversaries", "Contacts se birthdays aur anniversaries wishes aur daily reminder time", "connectors", "birthday anniversary wishes reminder contacts"),
        entry("habits-water", "Habits & Water Tracker", "Water goal ml, daily check-in time aur habits", "connectors", "habits water tracker paani goal ml check in reminder"),
        entry("voice-guardian", "Voice Guardian & Away Mode", "Voiceprint security, owner awaaz, sensitivity aur Away Mode switch", "connectors", "voice guardian away mode voiceprint security owner sample"),

        entry("morning-briefing", "Morning Briefing Agent", "Roz set time par weather, calendar, reminders, habits aur news notification", "advanced", "morning briefing subah weather news calendar reminders time city weekdays"),
        entry("night-review", "Night Review Agent", "Raat ko din ka summary — habits, reminders, calendar, kharcha, screen time aur battery", "advanced", "night review raat summary din"),
        entry("weekly-review", "Weekly Review Agent", "Har hafte summary — kharcha, habits, reminders, subscriptions aur device health", "advanced", "weekly review hafte summary"),
        entry("device-health-agent", "Device Health Agent", "Battery, storage aur RAM health score aur cleanup suggestions", "advanced", "device health battery storage ram cleanup"),
        entry("expense-agent", "Expense Agent", "Roz set time par kharcha update aur saving suggestions", "advanced", "expense agent kharcha paisa daily update"),
        entry("bill-agent", "Bill & Subscription Agent", "Overdue aur aane wale bills ke reminders, due window days", "advanced", "bill subscription agent due overdue reminder"),
        entry("health-agent", "Health Agent", "Dawai, paani, habits, Health Connect steps, sleep aur workouts update", "advanced", "health agent dawai medicine paani habits sleep workout"),
        entry("relationship-agent", "Relationship Follow-up Agent", "Overdue aur aane wale follow-ups, promises, birthdays aur stale contacts", "advanced", "relationship follow up agent promises birthdays contacts"),
        entry("notification-triage-agent", "Notification Triage Agent", "Notifications urgent, important, promo classify; promo auto-clean aur urgent alerts", "advanced", "notification triage summary promo auto clean urgent alerts"),
        entry("app-updater", "App Updater", "Update feed URL, Check update, APK install aur home screen widget", "advanced", "app updater update check apk version feed url widget"),
        entry("setup-wizard", "Setup Wizard", "Onboarding, persona, API key aur permissions dobara chalao", "advanced", "setup wizard onboarding persona api key permissions"),
        entry("diagnostics", "Health / Problems", "Diagnostics aur missing permissions", "advanced", "health problems diagnostics missing permissions"),
        entry("original-full-settings", "Original full settings", "Saari detailed settings ek jagah (legacy full settings)", "advanced", "original full settings legacy detailed"),
        entry("about-nova", "About Nova", "Nova AI version, features aur info", "advanced", "about nova version info"),

        entry("theme-look", "Theme (Look)", "Soft light themes ya dark themes", "safety", "theme look rang colour"),
        entry("memory-enabled", "Yaadein yaad rakho", "Off karne par Nova naye personal details save nahi karegi (memory)", "safety", "yaadein memory remember personal details"),
        entry("noise-guard-safety", "Noise Guard", "Voice ke waqt background noise filter karo", "safety", "noise guard shor filter"),

        entry("legacy-orb-palette", "Orb Palette", "Orb ka color palette — legacy full settings", LEGACY, "orb palette color style"),
        entry("legacy-orb-style", "Orb Style", "Orb ka style — legacy full settings", LEGACY, "orb style animation"),
        entry("legacy-voice", "Voice", "Nova ki awaaz chuno (voice selection)", LEGACY, "voice awaaz chuno"),
        entry("legacy-language", "Language", "Nova is language me jawab dega — Hinglish, English, Hindi", LEGACY, "language bhasha hinglish english hindi"),
        entry("legacy-wake-toggle", "Wake word on/off", "Wake word se start karo — background me local model se sunta rahega", LEGACY, "wake word on off background start"),
        entry("legacy-default-assistant", "Default Digital Assistant", "Nova ko phone ka default digital assistant banao", LEGACY, "default digital assistant assistant home button"),
        entry("legacy-barge-in", "Barge-in (beech me bolo)", "Nova bolte waqt beech me bol kar rok sakte ho", LEGACY, "barge in beech me bolo interrupt"),
        entry("legacy-system-instruction", "System Instruction", "Nova ka behaviour aur style — custom prompt", LEGACY, "system instruction prompt behaviour style"),
        entry("legacy-agent-max-steps", "Agent Mode — Max Steps", "Autonomous agent_task ke liye max steps (10, 20, 30, 50)", LEGACY, "agent mode max steps limits"),
        entry("legacy-agent-time-budget", "Agent Mode — Time Budget", "Agent time budget seconds (90, 150, 240, 300)", LEGACY, "agent time budget seconds"),
        entry("legacy-agent-verify", "Self-verification", "Task ke baad read-only check", LEGACY, "self verification check"),
        entry("legacy-agent-clarify", "Clarification", "Ambiguous goal par sawaal poochho", LEGACY, "clarification ambiguous goal sawaal"),
        entry("legacy-agent-quick", "Quick Mode", "Planning aur verification skip, fast flash-lite model", LEGACY, "quick mode fast planning skip"),
        entry("legacy-tool-permissions", "Tool Permissions", "Risky tools ke liye Auto, Confirm ya Block policy", LEGACY, "tool permissions risky auto confirm block policy"),
        entry("legacy-background-wake", "Background Wake Service", "Battery optimization aur Quick Settings Nova Wake tile", LEGACY, "background wake service battery quick settings tile")
    )

    private val sectionTitles: Map<String, String> = sections.associate { it.key to it.title } +
        (LEGACY to "Full settings")

    private fun entry(
        id: String,
        title: String,
        desc: String,
        categoryKey: String,
        keywords: String = ""
    ): Entry = Entry(id, title, desc, categoryKey, keywords)

    fun categoryTitle(key: String): String = sectionTitles[key] ?: "Settings"

    fun normalize(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    fun search(query: String, limit: Int = 100): List<Hit> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        for (s in sections) {
            val title = normalize(s.title)
            val desc = normalize(s.desc)
            val hay = "$title $desc section settings"
            if (!tokens.all { hay.contains(it) }) continue
            hits.add(Hit(s, null, score(q, tokens, title, desc, "", "section settings")))
        }
        for (e in entries) {
            val title = normalize(e.title)
            val desc = normalize(e.desc)
            val keys = normalize(e.keywords)
            val cat = normalize(categoryTitle(e.categoryKey))
            val hay = "$title $desc $keys $cat"
            if (!tokens.all { hay.contains(it) }) continue
            hits.add(Hit(null, e, score(q, tokens, title, desc, keys, cat)))
        }
        return hits.sortedWith(
            compareByDescending<Hit> { it.score }
                .thenBy { it.title.length }
                .thenBy { it.title.lowercase(Locale.ROOT) }
                .thenBy { it.entry?.id ?: it.section?.key ?: "" }
        ).take(limit.coerceAtLeast(0))
    }

    private fun score(
        q: String,
        tokens: List<String>,
        title: String,
        desc: String,
        keywords: String,
        category: String
    ): Int {
        var score = 0
        when {
            title == q -> score += 140
            title.startsWith(q) -> score += 95
            title.contains(q) -> score += 75
        }
        if (keywords.isNotEmpty() && keywords.contains(q)) score += 50
        if (category.contains(q)) score += 40
        if (desc.contains(q)) score += 30
        if (tokens.all { title.contains(it) }) {
            score += 25
        } else if (keywords.isNotEmpty() && tokens.all { keywords.contains(it) }) {
            score += 10
        }
        if (score == 0) score = 15
        return score
    }
}
