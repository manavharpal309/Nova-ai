package com.nova.live

object ToolSelector {

    private val CORE = setOf(
        "open_app", "open_site", "app_shortcut",
        "set_reminder", "set_alarm", "set_timer",
        "call_contact", "send_sms", "send_whatsapp", "send_whatsapp_file", "whatsapp_call", "whatsapp_read",
        "read_notifications", "reply_notification", "notification_triage",
        "clipboard", "share_text",
        "device_info", "device_action", "set_brightness", "volume_exact", "play_media", "navigate",
        "screen_text", "screen_vision", "translate_screen", "translate_text", "convert_units",
        "tap", "type_text", "swipe", "screenshot", "take_photo", "camera_vision", "live_screen", "whiteboard", "list_apps",
        "permission_audit", "phishing_scan", "secure_vault",
        "save_note", "list_notes", "delete_note",
        "get_weather", "web_search", "web_fetch",
        "memory", "mood", "persona",
        "agent_task", "agent_control", "schedule_agent", "trigger_agent", "routine",
        "morning_briefing", "night_review", "weekly_review", "device_health", "expense_agent", "bill_agent", "health_agent", "relationship_agent", "daily_briefing",
        "clipboard_ai", "macro_recorder", "file_manager", "pdf_image_toolkit", "document_studio",
        "screen_recorder", "screenshot_ai", "focus_automation", "floating_bubble", "share_inbox",
        "deep_research", "price_tracker", "page_monitor", "rss_digest", "summarize_link", "doc_chat",
        "security_recon", "github", "visual_memory", "study", "portfolio", "travel",
        "relationship", "media_cast", "plugin_store", "medication",
        "location",
        "pilot"
    )

    private val GROUPS: List<Pair<Regex, Set<String>>> = listOf(
        Regex("""\b(ultron|pilot|screen control|phone control|screen par tap|screen pe tap|auto(mate)?\s*(?:tap|click|scroll|type)|screen chalao|phone chalao)\b""") to
            setOf("pilot", "tap", "type_text", "swipe", "screen_text", "persona"),
        Regex("""\b(email|e-mail|mail|inbox|gmail|follow[- ]?up)\b""") to setOf("email", "email_agent"),
        Regex("""\b(notification intelligence|notification digest|notifications?.*(?:summary|digest)|(?:summary|digest).*notifications?|important notifications?)\b""") to
            setOf("notification_intelligence", "notification_triage"),
        Regex("""\b(smart reply|reply draft|draft reply|draft.*reply|reply.*draft|suggested repl(?:y|ies)|reply suggest|kya reply|reply kya)\b""") to
            setOf("smart_reply"),
        Regex("""\b(spam calls?|spam numbers?|number spam|unknown calls?|unknown numbers?|ye number|is number|number check|call screening|call screen|caller(?: id)?|block(?:ed)? calls?|report.*spam|screened calls|call log)\b""") to
            setOf("call_screening", "call_log"),
        Regex("""\b(telegram|discord)\b""") to setOf("telegram_discord"),
        Regex("""\b(voice note|voice notes|voice message|voice msg|audio note|transcribe|transcription)\b""") to
            setOf("voice_note_transcribe"),
        Regex("""\b(sms|otp|auto[- ]?reply)\b""") to setOf("read_sms", "auto_reply"),
        Regex("""\b(spam|promo|promotions?|triage|notification summary)\b""") to setOf("notification_triage"),
        Regex("""\b(whatsapp|watsapp|contacts?|call log|missed call|call history|dial|birthdays?|janamdin|wish)\b""") to
            setOf("contacts", "add_contact", "call_log", "birthdays", "auto_reply", "send_whatsapp", "send_whatsapp_file", "whatsapp_call", "whatsapp_read"),
        Regex("""\b(reminders?|alarms?)\b""") to setOf("reminders_manage", "alarms_manage"),
        Regex("""\b(calendar|meeting|appointment|event)\b""") to setOf("calendar", "birthdays"),
        Regex("""\b(news|samachar|khabar|headlines?|briefing|morning|subah)\b""") to setOf("get_news", "daily_briefing", "morning_briefing"),
        Regex("""\b(swarm|council|deep research|research|comparison|compare|brainstorm|essay|article|report|strategy|likho|likh do)\b""") to setOf("swarm", "council"),
        Regex("""\b(health|steps?|sleep|neend|heart rate|workouts?|exercise|dawai|medicine|doctor)\b""") to setOf("health_data", "habits"),
        Regex("""\b(habits?|aadat|paani|water|hydration)\b""") to setOf("habits"),
        Regex("""\b(expenses?|kharcha|paise?|paisa|bill|budget|upi|payment|recharge|receipts?|subscriptions?|subs?|transactions?|renewals?|renew|netflix|spotify|prime|ott|premium)\b""") to setOf("expenses"),
        Regex("""\b(?:(?:payment|upi|transaction|bank)\s+(?:screenshot|receipt)|screenshot\s+(?:se|ka|ki|ko|me|mein)\s+(?:expense|kharcha|payment|transaction|paise)|(?:expense|kharcha)\s+.*\bscreenshot|receipt\s+(?:parse|scan))\b""") to setOf("expenses"),
        Regex("""\b(vault|password manager|passwords?|credentials?|saved (?:logins?|passwords?|notes?)|secure notes?|generate (?:a )?(?:strong |secure |random )*password|strong password|password (?:save|store|banao|bana do|badlo|update|nikalo|batao|dikhao))\b""") to setOf("secure_vault"),
        Regex("""\b(stocks?|share market|crypto|bitcoin|gold|silver|dollar|currency|exchange rate|live rates?)\b""") to setOf("live_rates", "expenses"),
        Regex("""\b(files?|folders?|pdf|documents?|docs?|scan|kagaz)\b""") to setOf("list_files", "read_file", "doc_scan"),
        Regex("""\b(gallery|photos?|videos?|media|pictures?|tasveer)\b""") to setOf("media_gallery", "list_files", "read_file"),
        Regex("""\b(generate|draw|create|make)\b.*\b(image|photo|picture|wallpaper|logo|sticker)\b|\b(image|photo|picture|tasveer|wallpaper|logo|sticker)\b.*\b(banao|bana do|banao|generate|draw|create)\b""") to setOf("generate_image", "media_gallery"),
        Regex("""\b(qr|barcode)\b""") to setOf("qr_code", "scan_qr"),
        Regex("""\b(termux|opencode|apk|gradle|github|repo|ssh|adb|shell|terminal|compile|coding|python|javascript|kotlin)\b""") to
            setOf("termux_check", "termux_run", "termux_job", "build_apk", "opencode", "pc_control"),
        Regex("""\b(pc|laptop|computer)\b|\b(code|build|script|command)\b.*\b(karo|kro|run|chalao|banao|likho|fix|write)\b""") to
            setOf("termux_check", "termux_run", "termux_job", "build_apk", "opencode", "pc_control"),
        Regex("""\b(smart ?home|home assistant|lights?|fan|switch|plug)\b""") to setOf("smart_home"),
        Regex("""\b(backup|webdav|cloud sync|memory sync|export|import)\b""") to setOf("memory_sync"),
        Regex("""\b(voice guardian|away mode|guardian|unknown voice|anjaan awaaz)\b""") to setOf("voice_guardian"),
        Regex("""\b(clipboard|clipboard ai|clipboard history|paste|copy kiya|jo copy)\b""") to setOf("clipboard_ai"),
        Regex("""\b(macros?|record taps|replay taps|automation steps|record (?:my )?steps)\b""") to setOf("macro_recorder"),
        Regex("""\b(file manager|manage files|zip|unzip|compress|extract|mkdir|rename|create folder|free space|storage space|recent files|search files?)\b""") to
            setOf("file_manager", "pdf_image_toolkit"),
        Regex("""\b(pdf|merge pdf|split pdf|pdf.*images|images?.*pdf|compress image|image compress|resize image|image resize|photo resize)\b""") to
            setOf("pdf_image_toolkit"),
        Regex("""\b(word file|word doc|word document|docx|excel|spreadsheet|xlsx|powerpoint|pptx|ppt|presentation|slides|resume|cv|biodata|hindi pdf|pdf banao|pdf bana|document banao|doc banao|report banao|letter banao|application letter|offer letter|leave letter)\b""") to
            setOf("document_studio", "pdf_image_toolkit"),
        Regex("""\b(screen record(?:ing)?|record (?:the )?screen|screen recorder)\b""") to setOf("screen_recorder"),
        Regex("""\b(screenshots?|screen shots?|screen capture|capture screen)\b""") to setOf("screenshot_ai"),
        Regex("""\b(live screen|screen share|screen sharing|game commentary|live commentary|game commentary karo|screen dekhte)\b""") to
            setOf("live_screen", "camera_vision"),
        Regex("""\b(whiteboard|white board|board par|board pe|diagram se|diagram ke saath|diagram banao|draw karke samjhao|visually samjhao)\b""") to
            setOf("whiteboard", "study"),
        Regex("""\b(focus mode|focus automation|do not disturb|dnd|ringer|silent mode|vibrate mode|battery status|battery level|network status|auto[- ]?off timer)\b""") to
            setOf("focus_automation"),
        Regex("""\b(floating bubble|floating button|overlay bubble|screen par bubble|bubble (?:on|off|band|dikhao|chalao))\b""") to
            setOf("floating_bubble"),
        Regex("""\b(share inbox|shared (?:with|to) nova|share sheet|kya share kiya|shared files?)\b""") to setOf("share_inbox"),
        Regex("""\b(deep research|deep-research|research (?:karo|do|kro)|in[- ]depth (?:research|report)|detailed report|research report|web research)\b""") to
            setOf("deep_research"),
        Regex("""\b(price track(?:er|ing)?|track (?:the )?price|price alert|price drop|daam|price check|kab sasta|target price|price (?:kam ho|neeche aaye))\b""") to
            setOf("price_tracker", "live_rates"),
        Regex("""\b(page monitor(?:ing)?|monitor (?:this |the )?(?:page|website|site|url)|website change|page change|web ?page.*watch|watch (?:this |the )?(?:page|website|site)|admission form aaye)\b""") to
            setOf("page_monitor", "web_fetch"),
        Regex("""\b(rss|atom feed|news digest|feed digest|feeds?\b|news summary|samachar digest|latest khabrein)\b""") to
            setOf("rss_digest", "get_news"),
        Regex("""\b(summarize|summarise|summary|tl;?dr|transcript|youtube (?:video|link)|video (?:ka )?summary|article (?:ka )?summary|blog summary|is link|link (?:ka|ko) (?:summary|samjhao)|summarize link)\b""") to
            setOf("summarize_link", "web_fetch", "deep_research"),
        Regex("""\b(doc chat|document chat|pdf chat|chat with (?:this )?(?:pdf|document|file)|(?:pdf|document|file) se (?:sawal|pucho|poocho|baat)|is (?:pdf|document|file) (?:se|ka|ki)|ask (?:the )?(?:pdf|document|file)|(?:pdf|document) ka summary)\b""") to
            setOf("doc_chat", "read_file"),
        Regex("""\b(screen ?time|phone usage|usage stats?)\b""") to setOf("screen_time"),
        Regex("""\b(permission audit|privacy audit|app permissions?|permissions?|kaun se apps?|which apps?|kaun sa app|location access|mic access|camera access|dangerous permissions?|special access|accessibility access|notification access|device admin|overlay access|usage access|install unknown|sideload)\b""") to
            setOf("permission_audit"),
        Regex("""\b(phishing|scam link|fake link|suspicious link|link safe|safe link|link check|check (?:this )?link|is link|ye link|link scan|url scan|scan link|link.*sms|sms.*link|message.*link|link.*message|open karna safe|link ko check|link verify)\b""") to
            setOf("phishing_scan", "read_sms"),
        Regex("""\b(security audit|security check|security recon|device audit|hardening|port scan|network scan|subnet scan|open ports?|dns lookup|dns check|whois|rdap|http headers?|security headers?|apk audit|rooted|root check|usb debugging|sideload|(?:wifi|network).*(?:scan|ports?)|local network)\b""") to
            setOf("security_recon"),
        Regex("""\b(github|git hub|pull requests?|workflow runs?|build fail(?:ed|ure)?|release notes?|changelog|repo info|repos?\b|repository|commit history|star history)\b""") to
            setOf("github", "termux_check", "termux_run", "termux_job", "build_apk", "opencode"),
        Regex("""\b(visual memory|screen yaad|ye screen yaad|isko yaad rakho|is screen ko|screen.*yaad rakho|visual notes?|screenshot yaad|photo yaad rakho|peechhe kya dekha tha)\b""") to
            setOf("visual_memory"),
        Regex("""\b(flash ?cards?|quiz|revision|revise|study|padhai|padhna|decks?|spaced repetition|test lo|sawal jawab)\b""") to
            setOf("study"),
        Regex("""\b(portfolio|holdings?|mutual funds?|shares?|stocks?|investments?|nifty|sensex|bitcoin|crypto|ticker|pnl|kitna profit)\b""") to
            setOf("portfolio", "live_rates"),
        Regex("""\b(trips?|travel|itinerary|packing(?: list)?|ghoomne|ghumne|vacation|holiday|flights?|hotels?|trek|tour)\b""") to
            setOf("travel"),
        Regex("""\b(relationship|rishte?|crm|gift idea|gift|tuhfa|promise|wada|vada|follow[- ]?up|followup|last contact|milna hai|mila tha|interaction)\b""") to
            setOf("relationship", "birthdays"),
        Regex("""\b(dlna|upnp|cast(?:ing)?|chromecast|media renderer|smart tv|tv par|tv pe|tv (?:pause|play|stop|volume)|speaker.*(?:wifi|cast)|(?:volume|mute|pause|play|seek).*\btv\b)\b""") to
            setOf("media_cast"),
        Regex("""\b(plugin store|plugins?|extensions?|add[- ]?ons?|mcp server|mcp|install (?:a )?tool|tool install|naya tool|custom tools? export|marketplace)\b""") to
            setOf("plugin_store"),
        Regex("""\b(dawai|dawa|medicine|medicines|medication|tablet|goli|dose|pill|adherence|(?:dawai|medicine|medication|tablet).*(?:reminder|yaad|time|schedule))\b""") to
            setOf("medication", "health_data"),
        Regex("""\b(repo summary|repository summary|code search|search code|code me|code mein|function kahan|github search)\b""") to
            setOf("github"),
        Regex("""\b(geofence|location trigger|home trigger|ghar pahunch|jab main ghar|location.*trigger|trigger.*location)\b""") to
            setOf("trigger_agent", "location"),
        Regex("""\b(weekly review|week(?:ly)? review|hafte ka review|hafte ka summary|saptah review|weekly report|weekly summary|week summary|pure hafte|is hafte ka)\b""") to
            setOf("weekly_review"),
        Regex("""\b(device health|phone health|battery check|battery health|battery status|battery level|storage check|storage status|storage full|ram check|ram status|free space|jagah bachi|junk files?|cleanup|phone slow|phone garam|memory full)\b""") to
            setOf("device_health", "device_info"),
        Regex("""\b(expense agent|kharcha agent|daily expense|expense update|expense reminder|daily kharcha|kharcha summary|expense report|budget alert|aaj ka kharcha|kharcha summary bhejo)\b""") to
            setOf("expense_agent", "expenses"),
        Regex("""\b(bill agent|bill reminder|subscription agent|subscription reminder|bill alert|bill due|due bill|renewal reminder|bill update|subscription update|bill bhar|bill bach|kaun sa bill|kaunsa bill)\b""") to
            setOf("bill_agent", "expenses"),
        Regex("""\b(health agent|health update|health reminder|weekly health|health report|health summary|mera health|health kitni|dawai.*(?:reminder|yaad|update)|paani.*(?:reminder|yaad|update)|water reminder|workout reminder|sleep reminder|medicine reminder)\b""") to
            setOf("health_agent", "health_data", "medication", "habits"),
        Regex("""\b(relationship agent|follow[- ]?up agent|followup agent|follow[- ]?up reminder|relationship reminder|relationship update|relationship summary|birthday follow[- ]?up|birthday reminder|in logon se baat nahi|baat nahi ki|stale contacts)\b""") to
            setOf("relationship_agent", "relationship", "birthdays")
    )

    fun select(query: String?): Set<String> {
        val out = LinkedHashSet(CORE)
        val q = query?.trim()?.lowercase().orEmpty()
        if (q.isEmpty()) return out
        for ((pattern, tools) in GROUPS) {
            if (pattern.containsMatchIn(q)) out.addAll(tools)
        }
        return out
    }

    fun isDynamic(name: String): Boolean =
        name.startsWith("custom_") || name.startsWith("mcp_")
}
