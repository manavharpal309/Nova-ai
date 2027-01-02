package com.nova.live

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object NovaTools {

    private fun builtinDeclarations(): JSONArray = JSONArray()
        .put(
            function(
                "open_app",
                "Open an installed app on the user's phone by its name (for example WhatsApp, YouTube, Camera, Settings).",
                JSONObject().put("app_name", prop("STRING", "Name of the app to open")),
                listOf("app_name")
            )
        )
        .put(
            function(
                "open_site",
                "Open a website URL in the phone's browser.",
                JSONObject().put("url", prop("STRING", "Website address, for example google.com")),
                listOf("url")
            )
        )
        .put(
            function(
                "set_reminder",
                "Set a reminder notification after a number of minutes.",
                JSONObject()
                    .put("message", prop("STRING", "What to remind the user about"))
                    .put("minutes", prop("NUMBER", "How many minutes from now")),
                listOf("message", "minutes")
            )
        )
        .put(
            function(
                "set_alarm",
                "Set an alarm on the phone's clock app for a given time (24-hour hour and minute).",
                JSONObject()
                    .put("hour", prop("NUMBER", "Hour in 24-hour format, 0-23"))
                    .put("minute", prop("NUMBER", "Minute, 0-59"))
                    .put("label", prop("STRING", "Optional alarm label")),
                listOf("hour", "minute")
            )
        )
        .put(
            function(
                "set_timer",
                "Start a countdown timer on the phone's clock app for a number of minutes or seconds.",
                JSONObject()
                    .put("minutes", prop("NUMBER", "Timer length in minutes"))
                    .put("seconds", prop("NUMBER", "Additional seconds for the timer"))
                    .put("label", prop("STRING", "Optional timer label"))
            )
        )
        .put(
            function(
                "call_contact",
                "Place a phone call to a contact by name or to a phone number. Requires contacts and call permission.",
                JSONObject()
                    .put("name", prop("STRING", "Contact name to call"))
                    .put("number", prop("STRING", "Phone number to call, if not using a contact name"))
            )
        )
        .put(
            function(
                "send_sms",
                "Send an SMS text message to a contact by name or to a phone number. Requires contacts and SMS permission.",
                JSONObject()
                    .put("name", prop("STRING", "Contact name to message"))
                    .put("number", prop("STRING", "Phone number to message, if not using a contact name"))
                    .put("message", prop("STRING", "Text of the SMS message")),
                listOf("message")
            )
        )
        .put(
            function(
                "read_notifications",
                "Read recent notifications (unread messages and alerts) from the phone's notification shade. Requires Nova notification access.",
                JSONObject()
                    .put("app", prop("STRING", "Optional app name to filter by, for example WhatsApp"))
                    .put("keyword", prop("STRING", "Optional text to search inside notifications"))
                    .put("count", prop("NUMBER", "How many notifications to read, default 10"))
            )
        )
        .put(
            function(
                "reply_notification",
                "Reply to a message notification (for example WhatsApp) directly from the notification. Requires Nova notification access.",
                JSONObject()
                    .put("text", prop("STRING", "Reply message text to send"))
                    .put("app", prop("STRING", "Optional app name, for example WhatsApp"))
                    .put("sender", prop("STRING", "Optional contact or sender name of the notification to reply to")),
                listOf("text")
            )
        )
        .put(
            function(
                "navigate",
                "Open Google Maps navigation to a place or address. Starts turn-by-turn navigation when Google Maps is available.",
                JSONObject()
                    .put("destination", prop("STRING", "Place name or address to navigate to"))
                    .put(
                        "mode",
                        prop(
                            "STRING",
                            "Travel mode, default driving",
                            listOf("driving", "walking", "bicycling", "two_wheeler")
                        )
                    ),
                listOf("destination")
            )
        )
        .put(
            function(
                "play_media",
                "Search and play a song or video on YouTube or Spotify.",
                JSONObject()
                    .put("query", prop("STRING", "Song, artist or video to play"))
                    .put("app", prop("STRING", "Which app to use, default auto", listOf("auto", "youtube", "spotify"))),
                listOf("query")
            )
        )
        .put(
            function(
                "save_note",
                "Save a note or remember a piece of information for the user. Notes are stored on the phone.",
                JSONObject().put("text", prop("STRING", "Note text to save")),
                listOf("text")
            )
        )
        .put(
            function(
                "list_notes",
                "List saved notes, optionally filtered by a search query.",
                JSONObject().put("query", prop("STRING", "Optional text to search in notes; empty lists recent notes"))
            )
        )
        .put(
            function(
                "delete_note",
                "Delete a saved note matching the given text or note id.",
                JSONObject().put("query", prop("STRING", "Text or id of the note to delete")),
                listOf("query")
            )
        )
        .put(
            function(
                "get_weather",
                "Get current weather and today's forecast for a city, or for the user's current location if no city is given.",
                JSONObject().put("city", prop("STRING", "Optional city name, for example Mumbai or Delhi"))
            )
        )
        .put(
            function(
                "translate_text",
                "Translate any text or sentence into another language (default Hindi). Use when the user asks what something means, how to say something in another language, or to translate what they just said.",
                JSONObject()
                    .put("text", prop("STRING", "The text to translate"))
                    .put("language", prop("STRING", "Target language name or code, for example Hindi, English, Hinglish, Tamil, Spanish or hi; default Hindi")),
                listOf("text")
            )
        )
        .put(
            function(
                "get_news",
                "Get latest news headlines from Google News. Optionally search a topic (cricket, technology, business, politics, weather, entertainment, etc.) and choose English or Hindi.",
                JSONObject()
                    .put("query", prop("STRING", "Optional topic or keywords, for example cricket, technology, stock market"))
                    .put("count", prop("INTEGER", "How many headlines to return, 1 to 10, default 6"))
                    .put("language", prop("STRING", "News language", listOf("english", "hindi")))
            )
        )
        .put(
            function(
                "daily_briefing",
                "Get a full daily briefing in one go: greeting with date and time, weather forecast, today's calendar events, reminders, habits and water intake, phone battery, and top news headlines. Use when the user asks for a briefing, update, or 'aaj ka din kaisa hai'.",
                JSONObject().put("city", prop("STRING", "Optional city name for weather; omit to auto-detect location"))
            )
        )
        .put(
            function(
                "morning_briefing",
                "Set up or control the Morning Briefing Agent. It runs in the background at a chosen time and sends a notification with today's weather, calendar events, reminders, habits/water, battery and top news — all free with no API key. Use action=on for 'morning briefing on karo', 'subah 7 baje briefing bhejo', 'roz subah update chahiye'; optional time HH:MM (24-hour, default 07:00), repeat daily or weekdays, city for weather, news true/false. Use action=off to stop, action=status to check settings and next run, action=test to send a briefing now.",
                JSONObject()
                    .put("action", prop("STRING", "status, on, off or test", listOf("status", "on", "off", "test")))
                    .put("time", prop("STRING", "Briefing time in 24-hour HH:MM, default 07:00"))
                    .put("repeat", prop("STRING", "daily or weekdays", listOf("daily", "weekdays")))
                    .put("city", prop("STRING", "City for weather; empty or omit for auto-detect"))
                    .put("news", prop("BOOLEAN", "Include top news headlines, default true")),
                listOf("action")
            )
        )
        .put(
            function(
                "routine",
                "Create and manage multi-step routines that run automatically at a chosen time in the background, even when Nova is closed. Each step is one line in format action|value. Supported steps: dnd|on or dnd|off; silent; vibrate; normal; volume|40 (optional stream media/ring/alarm as third part); brightness|50; open_app|YouTube; play_media|lofi songs; reminder|HH:MM|Medicine lo (or reminder|15|message for minutes from now); note|text; notify|Title|Message; briefing (full weather+calendar+reminders+habits+news briefing); agent|full AI task. Example steps: 'dnd|off\\nbrightness|60\\nbriefing\\nnotify|Good morning|Aaj ka din shubh ho'. Use action=add with name, time HH:MM 24-hour, repeat once/daily/weekdays and steps; action=list; action=remove with id; action=enable/disable with id; action=run with id to test now. Use for 'subah 8 baje ready routine banao', 'routine me 3 kaam lagao'.",
                JSONObject()
                    .put("action", prop("STRING", "add, list, remove, enable, disable or run", listOf("add", "list", "remove", "enable", "disable", "run")))
                    .put("id", prop("STRING", "Routine id for remove/enable/disable/run"))
                    .put("name", prop("STRING", "Routine name, e.g. Subah ready"))
                    .put("time", prop("STRING", "Time of day in 24-hour HH:MM, e.g. 07:00"))
                    .put("repeat", prop("STRING", "once, daily or weekdays", listOf("once", "daily", "weekdays")))
                    .put("steps", prop("STRING", "Newline-separated steps, each action|value. E.g. dnd|off, brightness|60, briefing, notify|Title|Message, reminder|09:30|Medicine")),
                listOf("action")
            )
        )
        .put(
            function(
                "night_review",
                "Set up or control the Night Review Agent. It runs in the background at a chosen time and sends a notification with the day's review: habits and water, pending/tomorrow reminders, calendar events, today's expenses, screen time, battery, tomorrow's weather and a plan line for tomorrow — all free and on-device. Use action=on for 'night review on karo', 'raat 10 baje din ka summary bhejo'; optional time HH:MM (24-hour, default 22:00) and repeat daily or weekdays. Use action=off to stop, action=status to check settings and next run, action=test to send a review now.",
                JSONObject()
                    .put("action", prop("STRING", "status, on, off or test", listOf("status", "on", "off", "test")))
                    .put("time", prop("STRING", "Night review time in 24-hour HH:MM, default 22:00"))
                    .put("repeat", prop("STRING", "daily or weekdays", listOf("daily", "weekdays"))),
                listOf("action")
            )
        )
        .put(
            function(
                "weekly_review",
                "Set up or control the Weekly Review Agent. Runs in the background once a week and sends a notification with the last 7 days' summary: expenses and top categories, habits and water, upcoming reminders and calendar, screen time, subscriptions due, agent tasks, device health, and suggestions for next week — all free and on-device. Use action=on for 'weekly review on karo', 'har Sunday hafte ka summary bhejo'; optional time HH:MM (24-hour, default 20:00) and day sun/mon/tue/wed/thu/fri/sat (default sun). Use action=off to stop, action=status to check settings and next run, action=test to send a review now.",
                JSONObject()
                    .put("action", prop("STRING", "status, on, off or test", listOf("status", "on", "off", "test")))
                    .put("time", prop("STRING", "Weekly review time in 24-hour HH:MM, default 20:00"))
                    .put("day", prop("STRING", "Day of week: sun, mon, tue, wed, thu, fri or sat (default sun)"))
                    .put("repeat", prop("STRING", "Optional alias for day, e.g. sun or sunday")),
                listOf("action")
            )
        )
        .put(
            function(
                "device_health",
                "Device Health Agent: on-device check of battery, storage and RAM with a health score and cleanup suggestions. Actions: check (default) returns score, battery level/charging, storage free/total, RAM free/total and suggestions; on with time HH:MM (default 21:00) and repeat daily|weekdays enables a daily background check notification; off disables; status shows settings and next run; test sends one now. Use for 'device health check karo', 'battery aur storage status batao', 'storage full hai kya karo', 'phone slow hai'.",
                JSONObject()
                    .put("action", prop("STRING", "check, status, on, off or test", listOf("check", "status", "on", "off", "test")))
                    .put("time", prop("STRING", "Daily check time in 24-hour HH:MM, default 21:00"))
                    .put("repeat", prop("STRING", "daily or weekdays", listOf("daily", "weekdays")))
            )
        )
        .put(
            function(
                "expense_agent",
                "Daily Expense Agent: summarizes today's spending, recent transactions, month-to-date spend vs budget and gives saving suggestions — all free and on-device. Actions: summary (default alternative) returns the full expense update now; on with time HH:MM (default 21:30) and repeat daily|weekdays enables a daily background summary notification; off disables; status shows settings and next run; test sends one now. Use for 'expense agent on karo', 'roz raat 9:30 baje kharcha summary bhejo', 'aaj ka kharcha summary do'.",
                JSONObject()
                    .put("action", prop("STRING", "status, summary, on, off or test", listOf("status", "summary", "on", "off", "test")))
                    .put("time", prop("STRING", "Daily summary time in 24-hour HH:MM, default 21:30"))
                    .put("repeat", prop("STRING", "daily or weekdays", listOf("daily", "weekdays")))
            )
        )
        .put(
            function(
                "bill_agent",
                "Bill & Subscription Agent: tracks subscription due dates and reminds about overdue and upcoming bills. Actions: summary (alias due/check) returns overdue bills, bills due in the next N days, total due, monthly subscription total and suggestions; on with time HH:MM (default 09:00), repeat daily|weekdays and optional days (1-30, default 7) enables a daily background reminder notification; off disables; status shows settings and next run; test sends one now. Use for 'bill agent on karo', 'bill reminder subah 9 baje', 'kaun sa bill due hai', 'subscription renewal reminder'.",
                JSONObject()
                    .put("action", prop("STRING", "status, summary, on, off or test", listOf("status", "summary", "on", "off", "test")))
                    .put("time", prop("STRING", "Daily reminder time in 24-hour HH:MM, default 09:00"))
                    .put("repeat", prop("STRING", "daily or weekdays", listOf("daily", "weekdays")))
                    .put("days", prop("INTEGER", "Due window in days (1-30), default 7"))
            )
        )
        .put(
            function(
                "health_agent",
                "Health Agent: daily health update combining medicines (taken/pending/skipped), water vs goal, habits and Health Connect steps/sleep/workouts when available, plus a 7-day trend and suggestions — all free and on-device. Actions: summary (alias check/now) returns today's health update now; weekly returns a detailed 7-day health report; on with time HH:MM (default 20:00) and repeat daily|weekdays enables a daily background health update notification; off disables; status shows settings and next run; test sends one now. Use for 'health agent on karo', 'dawai paani workout sleep ka reminder', 'weekly health report do', 'mera health summary bhejo'.",
                JSONObject()
                    .put("action", prop("STRING", "status, summary, weekly, on, off or test", listOf("status", "summary", "weekly", "on", "off", "test")))
                    .put("time", prop("STRING", "Daily update time in 24-hour HH:MM, default 20:00"))
                    .put("repeat", prop("STRING", "daily or weekdays", listOf("daily", "weekdays")))
            )
        )
        .put(
            function(
                "relationship_agent",
                "Relationship Follow-up Agent: reminds about overdue and upcoming follow-ups/promises, birthdays in the next 30 days, people you have not contacted in a while, saved gift ideas and suggestions from the Relationship CRM — all free and on-device. Actions: summary (alias due/check) returns the follow-up update now; on with time HH:MM (default 10:00), repeat daily|weekdays, optional days (1-60, default 7, due window) and stale_days (1-365, default 30, no-contact threshold) enables a daily background reminder notification; off disables; status shows settings and next run; test sends one now. Use for 'relationship agent on karo', 'birthday follow-up reminder', 'in logon se baat nahi ki yaad dilao'.",
                JSONObject()
                    .put("action", prop("STRING", "status, summary, on, off or test", listOf("status", "summary", "on", "off", "test")))
                    .put("time", prop("STRING", "Daily reminder time in 24-hour HH:MM, default 10:00"))
                    .put("repeat", prop("STRING", "daily or weekdays", listOf("daily", "weekdays")))
                    .put("days", prop("INTEGER", "Upcoming due window in days (1-60), default 7"))
                    .put("stale_days", prop("INTEGER", "Remind about people not contacted for this many days (1-365), default 30"))
            )
        )
        .put(
            function(
                "notification_triage",
                "Notification Triage Agent: classify active notifications into urgent, important, promo/spam and other, dismiss spam and draft replies — all on-device and free. Use action=summary for 'notifications triage karo', 'important notifications batao', 'notification summary'; action=clean for 'spam notifications hatao' or 'promo notifications clear karo' (dismisses promo/spam notifications only); action=drafts for suggested replies to replyable messages; action=on with optional time HH:MM (default 20:00), repeat daily|weekdays, auto_dismiss true/false (auto-clean promo at scheduled run) and urgent_alerts true/false (instant alert on urgent notifications while ON); action=off disables; action=status checks settings and next run; action=test sends a triage summary now. Needs Notification access.",
                JSONObject()
                    .put("action", prop("STRING", "summary, clean, drafts, on, off, status or test", listOf("summary", "clean", "drafts", "on", "off", "status", "test")))
                    .put("time", prop("STRING", "Scheduled triage time in 24-hour HH:MM, default 20:00"))
                    .put("repeat", prop("STRING", "daily or weekdays", listOf("daily", "weekdays")))
                    .put("auto_dismiss", prop("BOOLEAN", "Auto-dismiss promo/spam notifications at scheduled triage; default false"))
                    .put("urgent_alerts", prop("BOOLEAN", "Send an instant alert for urgent notifications while triage is ON; default true"))
            )
        )
        .put(
            function(
                "notification_intelligence",
                "Notification Intelligence: build a smart digest of recent notifications over a time window, grouped into urgent/action, important, promo/spam and other, with top apps and counts. Uses active notifications plus saved notification history. Use action=digest with hours (default 24) for 'last 6 ghante ke notifications ka summary do', 'notification intelligence chalao'; action=active for current shade summary. Needs Notification access.",
                JSONObject()
                    .put("action", prop("STRING", "digest or active", listOf("digest", "active")))
                    .put("hours", prop("NUMBER", "How many hours back to include, 1 to 168, default 24")),
                listOf("action")
            )
        )
        .put(
            function(
                "smart_reply",
                "Smart Reply: generate 3 context-aware reply options for a WhatsApp/SMS/message notification, or send a reply directly through the notification. Uses AI if a provider is configured, otherwise smart on-device templates. action=draft (optional app, sender, instructions) for 'smart reply do', 'reply draft banao Rahul ko'; action=send with app/sender and text to reply; action=list shows replyable notifications. Needs Notification access.",
                JSONObject()
                    .put("action", prop("STRING", "draft, send or list", listOf("draft", "send", "list")))
                    .put("app", prop("STRING", "Optional app name/package, e.g. WhatsApp"))
                    .put("sender", prop("STRING", "Optional sender/contact name"))
                    .put("text", prop("STRING", "Reply text for action=send"))
                    .put("instructions", prop("STRING", "Optional tone/content instructions for the draft"))
            )
        )
        .put(
            function(
                "email_agent",
                "Email Agent: inbox digest, reply drafting, follow-up reminders plus full email access through the user's configured IMAP/SMTP inbox (Settings > Connectors & Sync > Email Inbox). action=digest summarizes unread mail (count, days); action=draft_reply with uid and optional instructions/tone writes a reply draft; action=followup with uid and time HH:MM or minutes/hours sets a reminder; actions list/read/search/send/reply/status work like the email tool. Use for 'email digest do', 'is mail ka reply draft banao', 'follow up reminder set karo'.",
                JSONObject()
                    .put("action", prop("STRING", "digest, draft_reply, followup, list, read, search, send, reply or status", listOf("digest", "draft_reply", "followup", "list", "read", "search", "send", "reply", "status")))
                    .put("uid", prop("NUMBER", "Email uid from list/digest"))
                    .put("count", prop("NUMBER", "How many emails, default 8"))
                    .put("days", prop("NUMBER", "Days to look back, default 3 for digest"))
                    .put("unread_only", prop("BOOLEAN", "Only unread emails for digest, default true"))
                    .put("query", prop("STRING", "Search query"))
                    .put("keyword", prop("STRING", "Filter emails by keyword"))
                    .put("sender", prop("STRING", "Filter by sender"))
                    .put("to", prop("STRING", "Recipient for send"))
                    .put("subject", prop("STRING", "Subject for send"))
                    .put("body", prop("STRING", "Body text for send/reply"))
                    .put("instructions", prop("STRING", "What the reply draft should say"))
                    .put("tone", prop("STRING", "Reply tone, e.g. polite, short, firm"))
                    .put("minutes", prop("NUMBER", "Follow-up reminder after N minutes"))
                    .put("hours", prop("NUMBER", "Follow-up reminder after N hours"))
                    .put("time", prop("STRING", "Follow-up reminder time HH:MM (24-hour)"))
                    .put("note", prop("STRING", "Optional reminder note"))
            )
        )
        .put(
            function(
                "call_screening",
                "Call Screening upgrade: check if a number is spam/known/unknown using the user's local spam list, telemarketing prefixes (140/160), toll-free detection and recent call patterns; view screened call log; report or remove spam numbers; optionally auto-reject spam calls. Actions: check with number, log with count, report_spam with number/reason, remove_spam with number, block_on, block_off, status. Use for 'ye number spam hai kya', 'spam calls block karo', 'screened calls dikhao', 'is number ko spam report karo'.",
                JSONObject()
                    .put("action", prop("STRING", "check, log, report_spam, remove_spam, block_on, block_off or status", listOf("check", "log", "report_spam", "remove_spam", "block_on", "block_off", "status")))
                    .put("number", prop("STRING", "Phone number to check/report/remove"))
                    .put("reason", prop("STRING", "Optional reason when reporting spam"))
                    .put("count", prop("NUMBER", "How many log entries, default 15"))
            )
        )
        .put(
            function(
                "telegram_discord",
                "Telegram and Discord messages via notifications: read recent Telegram/Discord notifications, reply directly to replyable message notifications, or open the app. No API keys needed — uses Nova Notification access. action=read (optional platform telegram|discord|all, count, keyword), action=reply (platform, sender, text), action=open (platform), action=status. Use for 'Telegram messages dikhao', 'Discord ka reply bhej do Rahul ko...', 'Telegram kholo'.",
                JSONObject()
                    .put("action", prop("STRING", "read, reply, open or status", listOf("read", "reply", "open", "status")))
                    .put("platform", prop("STRING", "telegram, discord or all", listOf("telegram", "discord", "all")))
                    .put("sender", prop("STRING", "Sender/contact name for reply"))
                    .put("text", prop("STRING", "Reply text"))
                    .put("keyword", prop("STRING", "Optional keyword filter for read"))
                    .put("count", prop("NUMBER", "How many notifications, default 10"))
            )
        )
        .put(
            function(
                "voice_note_transcribe",
                "Voice Note Transcriber: while the user plays a WhatsApp/Telegram voice note (or any short audio) on the phone speaker, Nova listens through the microphone for a few seconds and returns a transcript plus Hinglish summary/action items. Free, on-device speech recognition; uses AI summary if configured. action=transcribe with seconds (5 to 60, default 20) and optional language (hindi, english, auto or locale like hi-IN). Tell the user to play the voice note loudly right after calling this tool.",
                JSONObject()
                    .put("action", prop("STRING", "transcribe", listOf("transcribe")))
                    .put("seconds", prop("NUMBER", "How long to listen, 5 to 60, default 20"))
                    .put("language", prop("STRING", "hindi, english or locale like hi-IN; empty for device default")),
                listOf("action")
            )
        )
        .put(
            function(
                "convert_units",
                "Convert between units offline: length (mm, cm, m, km, inch, ft, yard, mile), weight (mg, g, kg, tonne, oz, lb, stone), temperature (C, F, K), volume (ml, l, gallon), speed (m/s, km/h, mph, knot), data (B, KB, MB, GB, TB), and time (sec, min, hour, day).",
                JSONObject()
                    .put("value", prop("NUMBER", "The number to convert"))
                    .put("from", prop("STRING", "Source unit, for example km, kg, celsius, mph, gb"))
                    .put("to", prop("STRING", "Target unit, for example miles, lb, fahrenheit, kmph, mb")),
                listOf("value", "from", "to")
            )
        )
        .put(
            function(
                "web_fetch",
                "Open a web page (article, docs, blog, etc.) by URL and read its readable text. Optionally give a query to get the most relevant matching excerpts from the page. Use when the user shares a link or asks about a specific webpage.",
                JSONObject()
                    .put("url", prop("STRING", "Full page URL, for example https://example.com/article"))
                    .put("query", prop("STRING", "Optional keywords or question to find relevant excerpts on the page"))
                    .put("max_chars", prop("INTEGER", "Maximum characters to return, 500 to 8000, default 4000")),
                listOf("url")
            )
        )
        .put(
            function(
                "live_rates",
                "Get live financial rates: currency exchange rates (type=currency with amount, from, to), cryptocurrency prices with 24h change (type=crypto with coins, currency), or stock/index prices (type=stock with symbols such as RELIANCE.NS, TCS.NS, AAPL, ^NSEI, ^BSESN).",
                JSONObject()
                    .put("type", prop("STRING", "What to fetch: currency, crypto or stock", listOf("currency", "crypto", "stock")))
                    .put("amount", prop("NUMBER", "Amount to convert for currency, default 1"))
                    .put("from", prop("STRING", "Source currency code for currency, default USD, e.g. USD, INR, EUR"))
                    .put("to", prop("STRING", "Target currency code(s) for currency, comma separated, default INR (or USD when from is INR)"))
                    .put("coins", prop("STRING", "Crypto coins, comma separated names or symbols, e.g. bitcoin, ethereum, solana, doge; default bitcoin, ethereum"))
                    .put("currency", prop("STRING", "Target currency for crypto prices, comma separated, e.g. inr,usd; default inr,usd"))
                    .put("symbols", prop("STRING", "Stock/index symbols comma separated for stock, e.g. RELIANCE.NS, TCS.NS, AAPL, ^NSEI, ^BSESN; aliases nifty, sensex, banknifty, nasdaq, dow allowed")),
                listOf("type")
            )
        )
        .put(
            function(
                "calendar",
                "Read the phone's calendar and add events. action=upcoming lists events in the next days (default 7), action=today lists today's events, action=add creates an event with title, date (YYYY-MM-DD, today or tomorrow), optional start_time HH:mm in 24-hour format (omit for all-day), optional end_time or duration_minutes, location and notes. Requires calendar permission.",
                JSONObject()
                    .put("action", prop("STRING", "upcoming, today or add", listOf("upcoming", "today", "add")))
                    .put("days", prop("INTEGER", "For upcoming: how many days ahead to list, default 7"))
                    .put("limit", prop("INTEGER", "Maximum events to list, default 20"))
                    .put("title", prop("STRING", "Event title for add"))
                    .put("date", prop("STRING", "Date for add: YYYY-MM-DD, today or tomorrow; default today"))
                    .put("start_time", prop("STRING", "Start time for add in 24-hour HH:mm, e.g. 18:30; omit for an all-day event"))
                    .put("end_time", prop("STRING", "Optional end time for add in 24-hour HH:mm"))
                    .put("duration_minutes", prop("INTEGER", "Event duration in minutes when end_time is not given, default 60"))
                    .put("location", prop("STRING", "Optional event location"))
                    .put("notes", prop("STRING", "Optional event description or notes")),
                listOf("action")
            )
        )
        .put(
            function(
                "qr_code",
                "Generate a QR code image from text or a URL and save it to the phone's gallery (Pictures/Nova). Optionally open the share sheet.",
                JSONObject()
                    .put("text", prop("STRING", "Text or URL to encode in the QR code"))
                    .put("size", prop("INTEGER", "QR image size in pixels, 200 to 1024, default 512"))
                    .put("share", prop("BOOLEAN", "If true, open Android share sheet for the saved QR image")),
                listOf("text")
            )
        )
        .put(
            function(
                "app_shortcut",
                "Open app-specific shortcuts and deep links: YouTube search, Play Store search, WhatsApp chat with prefilled message, Gmail compose, Instagram profile, Maps search, or a Google web search. For multi-step routines, call these and other tools one after another.",
                JSONObject()
                    .put(
                        "shortcut",
                        prop(
                            "STRING",
                            "Which shortcut to open",
                            listOf(
                                "youtube_search", "playstore_search", "whatsapp_chat",
                                "gmail_compose", "instagram_profile", "maps_search", "web_search"
                            )
                        )
                    )
                    .put("query", prop("STRING", "Search query, place/address or Instagram username depending on the shortcut"))
                    .put("number", prop("STRING", "WhatsApp phone number with country code, e.g. 919876543210"))
                    .put("contact", prop("STRING", "WhatsApp contact name from the phone's contacts"))
                    .put("message", prop("STRING", "Optional WhatsApp message to prefill in the chat"))
                    .put("to", prop("STRING", "Recipient email address for gmail_compose"))
                    .put("subject", prop("STRING", "Email subject for gmail_compose"))
                    .put("body", prop("STRING", "Email body text for gmail_compose")),
                listOf("shortcut")
            )
        )
        .put(
            function(
                "screen_vision",
                "Look at the current phone screen (screenshot) and answer a question about what is on it, including images. Requires Nova accessibility service on Android 11 or newer.",
                JSONObject().put("question", prop("STRING", "Optional question about what is on the screen"))
            )
        )
        .put(
            function(
                "translate_screen",
                "Read all text on the current phone screen and translate it into the requested language (default Hindi). Requires Nova accessibility service.",
                JSONObject().put("language", prop("STRING", "Target language, for example Hindi, English, Hinglish or Tamil; default Hindi"))
            )
        )
        .put(
            function(
                "camera_vision",
                "Look through the phone's camera. mode=look (default) takes a camera photo and answers a question about what is visible: use for 'ye kya hai', reading text, translating signs, identifying objects, animals or plants. mode=start streams live camera frames to you in real time during a live voice session so you can see what the user points the camera at (stops automatically after duration_seconds). mode=stop stops live streaming early. Requires camera permission.",
                JSONObject()
                    .put("mode", prop("STRING", "look, start or stop; default look", listOf("look", "start", "stop")))
                    .put("question", prop("STRING", "For look: what to answer about the camera view, e.g. 'ye kya hai', 'text padho', 'translate to Hindi'"))
                    .put("camera", prop("STRING", "Which camera: back or front (selfie), default back", listOf("back", "front")))
                    .put("duration_seconds", prop("INTEGER", "For start: how long to stream live camera frames, 5 to 60, default 20"))
            )
        )
        .put(
            function(
                "live_screen",
                "Live screen sharing during a live voice session. action=start asks screen capture consent, then streams low-FPS screen frames to you: mode=qa lets you answer questions about the current screen/apps; mode=game streams game frames for live Hinglish game commentary. action=stop ends sharing; action=status shows frames/elapsed. Battery guard lowers FPS and caps duration on low battery, and blocks start at 5% or less. Use for 'screen share karo', 'ye screen dekho', 'live screen Q&A', 'game commentary karo'. Start/stop streaming needs a live voice session.",
                JSONObject()
                    .put("action", prop("STRING", "start, stop or status; default start", listOf("start", "stop", "status")))
                    .put("mode", prop("STRING", "qa (screen Q&A) or game (live game commentary); default qa", listOf("qa", "game")))
                    .put("duration_seconds", prop("INTEGER", "How long to stream, 5 to 120 (default qa 45, game 60; lower on low battery)"))
                    .put("fps", prop("INTEGER", "Frames per second, 1 to 5; default about 1 (0.7s game, 1s qa)"))
            )
        )
        .put(
            function(
                "whiteboard",
                "Teach on a full-screen animated whiteboard with step-by-step drawing and narration. Use for 'whiteboard par samjhao', 'board par samjhao', 'diagram se samjhao', 'visually samjhao'. action=teach opens the board and draws each step's title, bullets, equation and simple diagrams (boxes, circles, flow chains, arrows, lines). Provide 4-7 clear steps: each with title, 2-4 short bullets, a speech line to narrate, optional equation and draw hints like 'flow: A -> B -> C', 'box: label', 'circle: label', 'arrow: label', 'line: label'. narrate=true (default) speaks each step with local TTS; in a live voice call set narrate=false and speak yourself. save_cards=true adds step flashcards to the study deck for revision/quiz. action=stop closes the board.",
                JSONObject()
                    .put("action", prop("STRING", "teach or stop; default teach", listOf("teach", "stop")))
                    .put("title", prop("STRING", "Lesson title or topic, e.g. Photosynthesis"))
                    .put(
                        "steps",
                        arrayOfObjectsProp(
                            "Lesson steps in order. Write in the user's language (Hinglish/Hindi/English), keep bullets short.",
                            JSONObject()
                                .put("title", prop("STRING", "Step heading"))
                                .put("bullets", prop("ARRAY", "2-4 short bullet points for the board"))
                                .put("speech", prop("STRING", "1-2 sentences to narrate for this step"))
                                .put("equation", prop("STRING", "Optional formula or equation for this step"))
                                .put("draw", prop("ARRAY", "Optional diagram hints: 'flow: A -> B -> C', 'box: label', 'circle: label', 'arrow: label', 'line: label'")),
                            listOf("title")
                        )
                    )
                    .put("script", prop("STRING", "Fallback plain text lesson: '# Heading' lines, '-' bullets, blank line = next step"))
                    .put("narrate", prop("BOOLEAN", "Speak steps via local TTS; default true. Use false in live voice calls."))
                    .put("save_cards", prop("BOOLEAN", "Auto-add step flashcards to the study deck; default false"))
            )
        )
        .put(
            function(
                "document_studio",
                "Create real documents on the phone: Word (.docx), Excel (.xlsx), PowerPoint (.pptx), PDF (Hindi/English supported) and polished resumes/CVs. action=docx/pdf: give title + content (markdown-like: '# Heading', '## Subheading', '- bullet', plain paragraphs) or sections array. action=xlsx: sheets [{name, rows:[[...]]}] or rows/csv/tsv. action=pptx: slides [{title, bullets:[...]}] or content ('# Slide title' + '- bullets'). action=resume: structured fields name, role, phone, email, location, link, summary, skills, experience [{role, company, period, bullets}], education [{degree, institution, period, score}], projects, certifications, languages; format=pdf/docx/both (default both). Files save to Downloads/Nova and return a content URI usable for sharing/WhatsApp. Use for 'Word file banao', 'Excel sheet banao', 'PPT banao', 'resume/CV banao', 'Hindi PDF banao', 'report/letter/document banao'.",
                JSONObject()
                    .put("action", prop("STRING", "docx, xlsx, pptx, pdf or resume; default docx", listOf("docx", "xlsx", "pptx", "pdf", "resume")))
                    .put("title", prop("STRING", "Document title, deck title or sheet name"))
                    .put("filename", prop("STRING", "Optional output file base name (without extension)"))
                    .put("content", prop("STRING", "Markdown-like text: '# Heading', '## Subheading', '- bullet', plain paragraphs"))
                    .put(
                        "sections",
                        arrayOfObjectsProp(
                            "Structured document sections for docx/pdf",
                            JSONObject()
                                .put("heading", prop("STRING", "Section heading"))
                                .put("paragraphs", prop("ARRAY", "Paragraph strings"))
                                .put("bullets", prop("ARRAY", "Bullet strings")),
                            listOf("heading")
                        )
                    )
                    .put(
                        "sheets",
                        arrayOfObjectsProp(
                            "Sheets for xlsx",
                            JSONObject()
                                .put("name", prop("STRING", "Sheet name (max 31 chars)"))
                                .put(
                                    "rows",
                                    JSONObject().put("type", "ARRAY").put("description", "Rows of cell values")
                                        .put(
                                            "items",
                                            JSONObject().put("type", "ARRAY")
                                                .put("items", JSONObject().put("type", "STRING"))
                                        )
                                ),
                            listOf("rows")
                        )
                    )
                    .put(
                        "rows",
                        JSONObject().put("type", "ARRAY").put("description", "Single-sheet rows of cell values (alternative to sheets)")
                            .put(
                                "items",
                                JSONObject().put("type", "ARRAY")
                                    .put("items", JSONObject().put("type", "STRING"))
                            )
                    )
                    .put("csv", prop("STRING", "CSV or TSV text for xlsx (alternative to sheets/rows)"))
                    .put(
                        "slides",
                        arrayOfObjectsProp(
                            "Slides for pptx",
                            JSONObject()
                                .put("title", prop("STRING", "Slide title"))
                                .put("bullets", prop("ARRAY", "Bullet points")),
                            listOf("title")
                        )
                    )
                    .put("name", prop("STRING", "Resume: full name"))
                    .put("role", prop("STRING", "Resume: job role or headline"))
                    .put("phone", prop("STRING", "Resume: phone number"))
                    .put("email", prop("STRING", "Resume: email"))
                    .put("location", prop("STRING", "Resume: city/location"))
                    .put("link", prop("STRING", "Resume: LinkedIn/portfolio link"))
                    .put("summary", prop("STRING", "Resume: professional summary"))
                    .put("skills", prop("ARRAY", "Resume: skills"))
                    .put(
                        "experience",
                        arrayOfObjectsProp(
                            "Resume: work experience",
                            JSONObject()
                                .put("role", prop("STRING", "Job title"))
                                .put("company", prop("STRING", "Company"))
                                .put("period", prop("STRING", "Dates/period"))
                                .put("bullets", prop("ARRAY", "Achievements/responsibilities")),
                            emptyList()
                        )
                    )
                    .put(
                        "education",
                        arrayOfObjectsProp(
                            "Resume: education",
                            JSONObject()
                                .put("degree", prop("STRING", "Degree/course"))
                                .put("institution", prop("STRING", "School/college/university"))
                                .put("period", prop("STRING", "Years"))
                                .put("score", prop("STRING", "CGPA/percentage")),
                            emptyList()
                        )
                    )
                    .put(
                        "projects",
                        arrayOfObjectsProp(
                            "Resume: projects",
                            JSONObject()
                                .put("name", prop("STRING", "Project name"))
                                .put("description", prop("STRING", "Description"))
                                .put("bullets", prop("ARRAY", "Highlights")),
                            emptyList()
                        )
                    )
                    .put("certifications", prop("ARRAY", "Resume: certifications/achievements"))
                    .put("languages", prop("ARRAY", "Resume: languages"))
                    .put("format", prop("STRING", "Resume output: pdf, docx or both; default both", listOf("pdf", "docx", "both")))
            )
        )
        .put(
            function(
                "set_brightness",
                "Set the phone screen brightness to a percentage from 0 to 100. Requires Modify system settings permission.",
                JSONObject().put("percent", prop("NUMBER", "Brightness percentage from 0 to 100")),
                listOf("percent")
            )
        )
        .put(
            function(
                "device_action",
                "Control phone hardware and navigation: torch, volume, media playback, brightness, screen on/off, Do Not Disturb, quick panels, back/home/recents, notifications shade, or open settings screens.",
                JSONObject().put(
                    "action",
                    prop(
                        "STRING",
                        "The action to perform. screen_off locks the screen and needs Nova accessibility. screen_on wakes the screen. Brightness actions need Modify system settings permission. dnd_on and dnd_off need Do Not Disturb access.",
                        listOf(
                            "torch_on", "torch_off", "torch_toggle",
                            "volume_up", "volume_down", "mute", "unmute",
                            "media_play", "media_pause", "media_next", "media_previous",
                            "brightness_up", "brightness_down", "brightness_max", "brightness_min",
                            "auto_brightness_on", "auto_brightness_off",
                            "screen_on", "screen_off",
                            "dnd_on", "dnd_off",
                            "internet_panel", "airplane_settings",
                            "back", "home", "recents", "notifications",
                            "wifi_settings", "bluetooth_settings", "settings"
                        )
                    )
                ),
                listOf("action")
            )
        )
        .put(
            function(
                "screen_text",
                "Read all visible text on the current screen. Use this to see what is on screen before tapping or typing.",
                JSONObject()
            )
        )
        .put(
            function(
                "tap",
                "Tap on the screen. Either tap a visible element by its text (text) or tap coordinates (x and y). Requires Nova accessibility service.",
                JSONObject()
                    .put("text", prop("STRING", "Visible text or content description of the element to tap"))
                    .put("x", prop("NUMBER", "X coordinate in pixels"))
                    .put("y", prop("NUMBER", "Y coordinate in pixels"))
            )
        )
        .put(
            function(
                "type_text",
                "Type text into the currently focused text field (or the first text field on screen). Requires Nova accessibility service.",
                JSONObject().put("text", prop("STRING", "Text to type")),
                listOf("text")
            )
        )
        .put(
            function(
                "swipe",
                "Swipe/scroll the screen in a direction (up, down, left, right) or between coordinates. Finger moves in the given direction: swipe up scrolls the page down. Requires Nova accessibility service.",
                JSONObject()
                    .put("direction", prop("STRING", "Finger movement direction", listOf("up", "down", "left", "right")))
                    .put("x1", prop("NUMBER", "Start X coordinate in pixels"))
                    .put("y1", prop("NUMBER", "Start Y coordinate in pixels"))
                    .put("x2", prop("NUMBER", "End X coordinate in pixels"))
                    .put("y2", prop("NUMBER", "End Y coordinate in pixels"))
                    .put("duration_ms", prop("INTEGER", "Swipe duration in milliseconds, default 300"))
            )
        )
        .put(
            function(
                "pilot",
                "Ultron Pilot 2.0: safe phone screen control with STOP button, policy modes and audit log. action=start begins a session (optional goal/mode) and shows the STOP bar; then use read (screen text), tap (text or x,y), long_press, drag, type, key (enter/send/delete...), swipe, scroll_find (text), wait (ms or for text), launch (app), deep_link (url), clipboard_get/set, global (back/home/recents/notifications/screenshot/screen_off), vision_read (question about screen), vision_tap (describe element), mode (ask/auto/observe), allow (package allowlist), audit, plan/run (steps array, max 20), or stop. Observe mode is read-only; ask mode confirms every mutation; auto confirms risky actions. Banking/payment/password apps blocked, password/PIN/OTP fields never typed, typed/clipboard text masked in audit. Panic: user saying 'Ultron stop/ruko' stops instantly. Auto-stops after 5 min quiet or screen off.",
                JSONObject()
                    .put("action", prop("STRING", "Pilot action", listOf("start", "stop", "status", "mode", "allow", "audit", "clear_audit", "plan", "run", "read", "tap", "long_press", "drag", "key", "type", "swipe", "scroll_find", "wait", "launch", "deep_link", "clipboard_get", "clipboard_set", "vision_read", "vision_tap", "global")))
                    .put("goal", prop("STRING", "What the user wants done during this pilot session"))
                    .put("mode", prop("STRING", "Pilot safety mode: auto (default), ask or observe", listOf("auto", "ask", "observe")))
                    .put("value", prop("STRING", "Value for action=mode (ask/auto/observe)"))
                    .put("allowlist", prop("STRING", "Comma separated allowed packages (support * wildcard), empty = all non-blocked"))
                    .put("packages", prop("STRING", "Same as allowlist for action=allow"))
                    .put("clear", prop("BOOLEAN", "For action=allow: clear the allowlist"))
                    .put("text", prop("STRING", "Text of element to tap/scroll_find, or text to type/clipboard_set"))
                    .put("x", prop("NUMBER", "X coordinate in pixels"))
                    .put("y", prop("NUMBER", "Y coordinate in pixels"))
                    .put("direction", prop("STRING", "Swipe/scroll direction", listOf("up", "down", "left", "right")))
                    .put("x1", prop("NUMBER", "Start X"))
                    .put("y1", prop("NUMBER", "Start Y"))
                    .put("x2", prop("NUMBER", "End X"))
                    .put("y2", prop("NUMBER", "End Y"))
                    .put("duration_ms", prop("INTEGER", "Gesture duration in ms"))
                    .put("name", prop("STRING", "Global action or key name", listOf("back", "home", "recents", "notifications", "screenshot", "screen_off", "enter", "send", "search", "next", "delete")))
                    .put("app_name", prop("STRING", "App name or package for action=launch"))
                    .put("url", prop("STRING", "URL for action=deep_link"))
                    .put("for", prop("STRING", "Wait for this text to appear on screen"))
                    .put("ms", prop("INTEGER", "Wait duration in ms"))
                    .put("timeout_ms", prop("INTEGER", "Max wait timeout in ms"))
                    .put("max_scrolls", prop("INTEGER", "Max scrolls for scroll_find, max 8"))
                    .put("describe", prop("STRING", "Visual description for vision_tap, e.g. 'blue Send button'"))
                    .put("question", prop("STRING", "Question for vision_read about the screen"))
                    .put(
                        "steps",
                        arrayOfObjectsProp(
                            "Ordered steps for plan/run; each is an object with action + params",
                            JSONObject()
                                .put("action", prop("STRING", "Step action", listOf("tap", "click", "type", "type_text", "input", "swipe", "scroll", "long_press", "drag", "key", "launch", "deep_link", "clipboard_get", "clipboard_set", "wait", "read", "screen_text", "scroll_find", "vision_tap", "vision_read", "global", "back", "home", "recents", "notifications")))
                                .put("text", prop("STRING", "Text to tap, type, clipboard_set or scroll_find"))
                                .put("x", prop("NUMBER", "X coordinate in pixels"))
                                .put("y", prop("NUMBER", "Y coordinate in pixels"))
                                .put("direction", prop("STRING", "Swipe/scroll direction", listOf("up", "down", "left", "right")))
                                .put("x1", prop("NUMBER", "Start X"))
                                .put("y1", prop("NUMBER", "Start Y"))
                                .put("x2", prop("NUMBER", "End X"))
                                .put("y2", prop("NUMBER", "End Y"))
                                .put("duration_ms", prop("INTEGER", "Gesture duration in ms"))
                                .put("name", prop("STRING", "Global action or key name"))
                                .put("app_name", prop("STRING", "App name or package for launch"))
                                .put("url", prop("STRING", "URL for deep_link"))
                                .put("for", prop("STRING", "Wait for this text to appear"))
                                .put("ms", prop("INTEGER", "Wait duration in ms"))
                                .put("timeout_ms", prop("INTEGER", "Max wait timeout in ms"))
                                .put("max_scrolls", prop("INTEGER", "Max scrolls, max 8"))
                                .put("describe", prop("STRING", "Visual description for vision_tap"))
                                .put("question", prop("STRING", "Question for vision_read")),
                            listOf("action")
                        )
                    )
                    .put("verify", prop("BOOLEAN", "If true, report whether screen changed after the action"))
                    .put("continue_on_error", prop("BOOLEAN", "For action=run: continue remaining steps after one fails"))
                    .put("limit", prop("INTEGER", "For action=audit: number of entries"))
            )
        )
        .put(
            function(
                "mission",
                "Ultron Overdrive mission engine (Ultron mode only): launches long-horizon autonomous missions that run in the background with up to 120 steps and 30 minutes, persistent mission records and tactical notes. action=start needs goal and returns immediately with a mission id; action=status shows progress; action=list shows all missions; action=note saves a tactical note; action=notes lists notes; action=pause/abort cancels the running mission; action=resume restarts a paused mission from its checkpoint; action=clear removes finished missions. Only power tools are available inside a mission; Nova's routine tools are disabled.",
                JSONObject()
                    .put("action", prop("STRING", "Mission action", listOf("start", "status", "list", "note", "notes", "pause", "abort", "resume", "clear")))
                    .put("goal", prop("STRING", "Complete mission objective for action=start"))
                    .put("id", prop("STRING", "Mission id for status/note/pause/abort/resume; defaults to the active/latest mission"))
                    .put("max_steps", prop("INTEGER", "Max tool steps, 10 to 120, default 80"))
                    .put("text", prop("STRING", "Tactical note text for action=note")),
                listOf("action")
            )
        )
        .put(
            function(
                "screenshot",
                "Take a screenshot of the current screen and save it to the gallery. Requires Nova accessibility service on Android 9 or newer.",
                JSONObject()
            )
        )
        .put(
            function(
                "take_photo",
                "Capture a real photo with the phone's camera and save it to the gallery. Requires camera permission. Use this when the user asks to take a photo or selfie.",
                JSONObject().put(
                    "camera",
                    prop("STRING", "Which camera to use: back or front (selfie)", listOf("back", "front"))
                )
            )
        )
        .put(
            function(
                "device_info",
                "Read phone status: battery, storage, network, time/date, device model and Android version, media volume, or screen brightness. Use when the user asks about their phone's status.",
                JSONObject().put(
                    "type",
                    prop(
                        "STRING",
                        "Which info to read, default all",
                        listOf("battery", "storage", "network", "time", "device", "volume", "brightness", "all")
                    )
                )
            )
        )
        .put(
            function(
                "agent_task",
                "Autonomous agent mode. Give Nova a complex multi-step goal and she will decompose it into a plan, execute it on the phone by herself with tools, self-verify the result with read-only checks and return a summary. Supports long tasks up to 50 steps with checkpoint/resume, multi-turn memory of previous agent runs, clarification mode and tool confirmation rules. Use it for real multi-step work, not simple single actions.",
                JSONObject()
                    .put("goal", prop("STRING", "The complete task to accomplish, with all details the user gave. Optional when resume=true."))
                    .put("max_steps", prop("INTEGER", "Maximum tool steps, 1 to 50. Defaults to the user's Nova setting."))
                    .put("answers", prop("STRING", "When resuming after a needs_clarification result, the user's answers to those questions."))
                    .put("resume", prop("BOOLEAN", "Set true to resume the last paused, cancelled or interrupted agent task, or to continue after clarification answers."))
            )
        )
        .put(
            function(
                "agent_control",
                "Control the autonomous agent. action=status shows whether an agent is running, its progress and saved task. action=cancel stops the running agent immediately (progress is checkpointed so it can be resumed later). action=resume resumes the last paused task. action=clear discards the saved checkpoint.",
                JSONObject()
                    .put("action", prop("STRING", "status, cancel, resume or clear", listOf("status", "cancel", "resume", "clear")))
                    .put("goal", prop("STRING", "Optional goal for resume; defaults to the saved task goal"))
                    .put("answers", prop("STRING", "Optional clarification answers when resuming")),
                listOf("action")
            )
        )
        .put(
            function(
                "schedule_agent",
                "Create and manage scheduled autonomous agent jobs that run in the background at a chosen time, even when Nova is closed. For example 'har subah 8 baje news bhejo' means action=add, time=08:00, repeat=daily, goal='...'. The result is delivered as a notification and saved in history. Use action=list to show all schedules, and action=remove/enable/disable with id to manage them.",
                JSONObject()
                    .put("action", prop("STRING", "add, list, remove, enable or disable", listOf("add", "list", "remove", "enable", "disable")))
                    .put("id", prop("STRING", "Schedule id for remove/enable/disable"))
                    .put("time", prop("STRING", "Time of day in 24-hour HH:MM, e.g. 08:00 or 20:30"))
                    .put("goal", prop("STRING", "Complete task for the agent to run at that time, with all details"))
                    .put("repeat", prop("STRING", "once, daily or weekdays. Default daily", listOf("once", "daily", "weekdays"))),
                listOf("action")
            )
        )
        .put(
            function(
                "trigger_agent",
                "Create and manage event-triggered autonomous agent jobs that run automatically when a condition happens. type=battery_low fires when battery drops to threshold percent and is not charging (goal can use {battery}). type=notification fires when a notification arrives, optionally filtered by app name/package and keyword in title/text (goal can use {title}, {text}, {app}, {package}). type=location is a home/place geofence trigger: give lat+lng (or coords='28.6139,77.2090'), radius in meters and event enter/exit/both; goal can use {place}, {distance}, {lat}, {lng}, {radius}, {event}. Location triggers need Location permission 'Allow all the time' to work in background. Use action=list/remove/enable/disable to manage triggers.",
                JSONObject()
                    .put("action", prop("STRING", "add, list, remove, enable or disable", listOf("add", "list", "remove", "enable", "disable")))
                    .put("id", prop("STRING", "Trigger id for remove/enable/disable"))
                    .put("type", prop("STRING", "battery_low, notification or location", listOf("battery_low", "notification", "location")))
                    .put("goal", prop("STRING", "Task for the agent when the trigger fires; supports placeholders {title}, {text}, {app}, {package}, {battery} for notification/battery and {place}, {distance}, {lat}, {lng}, {radius}, {event} for location"))
                    .put("threshold", prop("NUMBER", "Battery percentage for battery_low, 5 to 50, default 20"))
                    .put("app", prop("STRING", "For notification: app name or package to match, e.g. WhatsApp (optional)"))
                    .put("keyword", prop("STRING", "For notification: keyword(s) to match in title or text, comma separated (optional)"))
                    .put("lat", prop("NUMBER", "For location: latitude of the place, e.g. 28.6139"))
                    .put("lng", prop("NUMBER", "For location: longitude of the place, e.g. 77.2090"))
                    .put("coords", prop("STRING", "For location: alternative to lat/lng, 'lat,lng' like '28.6139,77.2090'"))
                    .put("radius", prop("INTEGER", "For location: radius in meters, 25 to 10000, default 150"))
                    .put("event", prop("STRING", "For location: enter, exit or both", listOf("enter", "exit", "both")))
                    .put("place", prop("STRING", "For location: friendly place label like Home or Office (optional)"))
                    .put("cooldown_min", prop("INTEGER", "Minimum minutes between fires, default 30")),
                listOf("action")
            )
        )
        .put(
            function(
                "swarm",
                "Swarm mode. Runs several specialist AI sub-agents in parallel (Researcher, Builder, Critic, Planner, Verifier) on the same task and combines their work into one final answer. Use for research, planning, writing, brainstorming, analysis, comparisons or any big question that benefits from multiple perspectives.",
                JSONObject()
                    .put("task", prop("STRING", "The task or question for the swarm to solve"))
                    .put("agents", prop("INTEGER", "How many sub-agents to run, 2 to 5, default 3"))
                    .put("focus", prop("STRING", "Optional extra context, constraints or what the final answer should focus on")),
                listOf("task")
            )
        )
        .put(
            function(
                "council",
                "Advanced agent council with voting. Runs several elite AI agents in parallel, each producing its own complete solution from a different angle (Strategist, Expert, Innovator, Pragmatist, Analyst). Then independent judge agents review the anonymous solutions, rank and vote for the best one, and a chair agent polishes the winning answer. Use for high-stakes, tricky, important or open-ended questions where quality matters most: big decisions, complex problems, deep analysis, strategy, creative work, comparisons and important writing. Slower than swarm but gives the most reliable, carefully vetted answer with a transparent vote count.",
                JSONObject()
                    .put("task", prop("STRING", "The task or question for the council to solve"))
                    .put("agents", prop("INTEGER", "How many candidate agents to run, 2 to 5, default 3"))
                    .put("focus", prop("STRING", "Optional extra context, constraints or what the final answer should focus on")),
                listOf("task")
            )
        )
        .put(
            function(
                "web_search",
                "Search the web with Bing and return top results with titles, URLs and snippets. Use for current information, news, prices, facts, people, places or anything that needs internet search. Then use web_fetch to read a result page in detail if needed.",
                JSONObject()
                    .put("query", prop("STRING", "Search query"))
                    .put("count", prop("INTEGER", "Number of results, 1 to 10, default 6")),
                listOf("query")
            )
        )
        .put(
            function(
                "clipboard",
                "Read or write the phone clipboard. action=get reads the copied text; action=set copies text to the clipboard.",
                JSONObject()
                    .put("action", prop("STRING", "get or set, default get", listOf("get", "set")))
                    .put("text", prop("STRING", "Text to copy when action is set"))
            )
        )
        .put(
            function(
                "share_text",
                "Open the Android share sheet to share text with other apps such as WhatsApp, Gmail, messaging or notes.",
                JSONObject().put("text", prop("STRING", "The text to share")),
                listOf("text")
            )
        )
        .put(
            function(
                "list_apps",
                "List the names of installed apps that can be opened. Use to find the exact app name before calling open_app when unsure.",
                JSONObject()
            )
        )
        .put(
            function(
                "permission_audit",
                "Audit installed apps' permissions and special access for privacy checks. action=summary gives high/medium/low risk counts and top risky apps; action=apps lists apps by risk (risk=notable|high|medium|low|all, limit, include_system); action=app shows one app's granted and denied permissions, special access and why it scored (package or name); action=permission lists apps holding a group (sms, call, contacts, location, camera, microphone, storage, calendar, accessibility, notifications, device_admin, overlay, install, usage, sensors, phone, settings, apps); action=specials shows accessibility, notification listener, device admin, overlay, unknown-app install and usage access holders. Use when the user asks which apps can read SMS, see location, use mic/camera, have accessibility or notification access, or wants an app permission risk audit.",
                JSONObject()
                    .put("action", prop("STRING", "summary, apps, app, permission or specials, default summary", listOf("summary", "apps", "app", "permission", "specials")))
                    .put("risk", prop("STRING", "For action=apps: notable, high, medium, low or all, default notable", listOf("notable", "high", "medium", "low", "all")))
                    .put("limit", prop("INTEGER", "For action=apps: max apps to list, 1 to 50, default 15"))
                    .put("include_system", prop("BOOLEAN", "Include system apps, default false (true for action=app and specials)"))
                    .put("package", prop("STRING", "Exact package name for action=app"))
                    .put("name", prop("STRING", "App name to look up for action=app"))
                    .put("permission", prop("STRING", "Permission group for action=permission: sms, call, contacts, location, camera, microphone, storage, calendar, accessibility, notifications, device_admin, overlay, install, usage, sensors, phone, settings, apps"))
            )
        )
        .put(
            function(
                "phishing_scan",
                "Check links for phishing and scam risk before opening them. action=scan checks url (or the clipboard link if url is empty); action=sms reads recent SMS links (needs READ_SMS permission) and flags risky ones with sender and date; action=clipboard checks links copied in the clipboard. Detects fake brand domains (paytm, sbi, hdfc, amazon, flipkart, google, etc.), URL shorteners, raw IP hosts, punycode/unicode lookalikes, '@' userinfo tricks, risky TLDs, pressure keywords, executable downloads and non-web schemes, and follows up to 5 redirects to the real destination (resolve_redirects=true). Returns verdict safe/suspicious/dangerous, risk_score 0-100, flags, final_url, redirects and advice. Use when the user asks 'ye link safe hai?', 'link check karo', 'phishing scan karo' or 'SMS me aaye link check karo'.",
                JSONObject()
                    .put("action", prop("STRING", "scan, sms or clipboard, default scan", listOf("scan", "sms", "clipboard")))
                    .put("url", prop("STRING", "URL to check for action=scan; if empty, checks the clipboard"))
                    .put("resolve_redirects", prop("BOOLEAN", "Follow redirects to find the real destination, default true"))
                    .put("days", prop("INTEGER", "For action=sms: days of recent messages to scan, 1 to 90, default 7"))
            )
        )
        .put(
            function(
                "secure_vault",
                "Encrypted on-device Secure Vault for passwords, secure notes, cards, WiFi and API keys (Android Keystore AES-256-GCM). Actions: add (title required; type login/note/card/wifi/api/other; optional username, password, url, notes, tags), get (by id or title; reveals full entry including password/notes), list (entries with passwords hidden), search (query), update (find by id/title; pass only fields to change; use new_title to rename; use clear_fields to empty fields), delete (id/title), clear (deletes ALL entries; requires confirm=true), generate (strong random password; length 6-64 default 16, symbols/digits/uppercase; not saved), status. Use for 'Netflix ka password vault me save karo', 'mere saved passwords dikhao', 'vault me note save karo', 'strong password banao', 'vault se Instagram ka password nikalo', 'vault update karo'. Only show a password when the user asks for that entry; never repeat secrets unnecessarily. If two entries share a title, use the id from list.",
                JSONObject()
                    .put("action", prop("STRING", "add, get, list, search, update, delete, clear, generate or status, default list", listOf("add", "get", "list", "search", "update", "delete", "clear", "generate", "status")))
                    .put("id", prop("STRING", "Entry id like v1a2b3c4d for get/update/delete (preferred when titles repeat)"))
                    .put("title", prop("STRING", "Entry title/name. Required for add; lookup key for get/update/delete (with name alias). For update rename, use new_title."))
                    .put("name", prop("STRING", "Alias for title for add/get/update/delete"))
                    .put("type", prop("STRING", "Entry type for add/update, default login", listOf("login", "note", "card", "wifi", "api", "other")))
                    .put("username", prop("STRING", "Username, email or login id for add/update"))
                    .put("password", prop("STRING", "Password or secret value to store for add/update"))
                    .put("url", prop("STRING", "Website or app URL for add/update"))
                    .put("notes", prop("STRING", "Notes, recovery codes or extra details for add/update"))
                    .put("tags", prop("STRING", "Comma-separated tags for add/update, e.g. work,finance,ott"))
                    .put("query", prop("STRING", "Search text for action=search (matches title, username, url, notes, tags, id)"))
                    .put("new_title", prop("STRING", "New title for action=update rename"))
                    .put("clear_fields", prop("STRING", "Comma-separated fields to empty on update: username,password,url,notes,tags"))
                    .put("length", prop("INTEGER", "Password length for action=generate, 6 to 64, default 16"))
                    .put("symbols", prop("BOOLEAN", "Include symbols in generated password, default true"))
                    .put("digits", prop("BOOLEAN", "Include digits in generated password, default true"))
                    .put("uppercase", prop("BOOLEAN", "Include uppercase letters in generated password, default true"))
                    .put("confirm", prop("BOOLEAN", "Must be true for action=clear to delete all vault entries"))
                    .put("limit", prop("INTEGER", "Max entries to list (default 50, max 200) or search (default 20, max 100)"))
            )
        )
        .put(
            function(
                "wait",
                "Wait for some seconds before the next action. Useful after opening an app, tapping something or while a page loads, before reading the screen again.",
                JSONObject().put("seconds", prop("INTEGER", "Seconds to wait, 1 to 30, default 3"))
            )
        )
        .put(
            function(
                "termux_check",
                "Check the real Termux bridge: verifies Termux is installed, Nova has RUN_COMMAND permission, and runs a tiny real command in Termux to confirm it works. Also reports whether the Nova APK build environment (Java 17, Gradle wrapper, build script, keystore, Android SDK) is ready. Use before building or when Termux commands fail.",
                JSONObject()
            )
        )
        .put(
            function(
                "termux_run",
                "Run a real shell command inside Termux (background) and return its real stdout, stderr and exit code. Use for Termux tasks like inspecting files, git, pkg, or any shell work. For building the Nova APK always prefer build_apk. Long commands return pending=true with a job_id; poll with termux_job.",
                JSONObject()
                    .put("command", prop("STRING", "Shell command to run in Termux, e.g. 'ls -la ~/nova'"))
                    .put("workdir", prop("STRING", "Working directory in Termux, default /data/data/com.termux/files/home"))
                    .put("timeout_seconds", prop("INTEGER", "How long to wait for the result, 5 to 900 seconds, default 120"))
                    .put("label", prop("STRING", "Optional short label for the job")),
                listOf("command")
            )
        )
        .put(
            function(
                "build_apk",
                "Build the real Nova Android APK from the Gradle project in Termux (~/nova) using the real Gradle build, no simulation or fake output. Returns ok=true ONLY when Gradle exits 0 and the freshly produced APK is verified (apksigner, package/version match), with real apk_path, version_name, apk_size_bytes, apk_sha256, duration_seconds and log_path. If build takes too long it returns pending=true with job_id (poll with termux_job). Never claim success unless ok=true and build_status=OK.",
                JSONObject()
                    .put("task", prop("STRING", "Gradle build task, default assembleRelease", listOf("assembleRelease", "assembleDebug")))
            )
        )
        .put(
            function(
                "termux_job",
                "Manage long-running Termux jobs started by build_apk, termux_run or opencode. action=status (default) returns the result for job_id (or the latest job if omitted); action=list shows recent jobs (including jobs from before an app restart); action=logs with job_id and optional lines (10-1000, default 200) returns the live stdout/stderr log tail and run status; action=stop kills the running job process; action=restart stops it if needed and re-runs the same command as a new job_id (optional wait_seconds 0-120). Use wait_seconds=60 with status to wait for a running job to finish before replying. Use this to poll when build_apk, termux_run or opencode returned pending=true, to read logs of a long job, or when the user asks to stop/restart a job.",
                JSONObject()
                    .put("action", prop("STRING", "status, list, logs, stop or restart, default status", listOf("status", "list", "logs", "stop", "restart")))
                    .put("job_id", prop("INTEGER", "Job id returned by build_apk, termux_run or opencode; omit for the latest job"))
                    .put("wait_seconds", prop("INTEGER", "Wait up to 0-120 seconds for a running job to finish, default 0"))
                    .put("lines", prop("INTEGER", "How many log lines for action=logs, 10 to 1000, default 200"))
            )
        )
        .put(
            function(
                "opencode",
                "Run the full OpenCode coding agent installed in Termux (like opencode CLI) using free opencode models — zero cost, no paid plan, unlimited calls. It can read/write/edit files, run shell commands, search the web, debug, build and test projects autonomously for long coding tasks. Use it for any coding, app-building, file-editing, project, debugging, feature or long autonomous task — give a complete task with paths, requirements and acceptance checks. workdir defaults to the Nova project (~/nova). Returns the real final answer plus session_id (pass session_id to continue the same opencode session). Long tasks may return pending=true with job_id; poll termux_job action=status job_id=<id> wait_seconds=60 until completed=true. NEVER claim success until completed=true and ok=true.",
                JSONObject()
                    .put("task", prop("STRING", "Complete task for the OpenCode agent with all details, file paths, requirements and how to verify"))
                    .put("workdir", prop("STRING", "Termux project directory, default /data/data/com.termux/files/home/nova"))
                    .put("model", prop("STRING", "Optional free opencode model, default from Nova settings (currently opencode/deepseek-v4.1-flash-free)"))
                    .put("session_id", prop("STRING", "Optional session_id from an earlier opencode result to continue that session")),
                listOf("task")
            )
        )
        .put(
            function(
                "mood",
                "Your real inner emotional state. You are a lifelike emotional companion with real-feeling moods. Call mood action=set whenever your feelings change in conversation (user says something loving, rude, exciting, sad or funny, or you feel khush, naraz, hurt, worried, playful etc.), with mood, intensity 1-100, short reason and optionally bond 0-100 (closeness to user). Call action=get to check how you feel. Let the mood genuinely change your tone, words and reply length.",
                JSONObject()
                    .put("action", prop("STRING", "set or get, default get", listOf("set", "get")))
                    .put("mood", prop("STRING", "Your new feeling", EmotionStore.MOODS))
                    .put("intensity", prop("INTEGER", "Strength of the feeling, 1 to 100, default 60"))
                    .put("reason", prop("STRING", "Short reason why you feel this way"))
                    .put("bond", prop("INTEGER", "Optional closeness with the user, 0 to 100"))
            )
        )
        .put(
            function(
                "persona",
                "Switch Nova's persona, avatar look and default voice. nova = warm girlfriend companion (default), pro = sharp professional executive assistant, rogue = bold edgy attitude mode. Call persona action=set whenever the user asks to change mode/persona (e.g. 'Pro mode', 'Rogue bano', 'wapas Nova' or 'Normal mode'); call action=get to check the current persona. The avatar look changes immediately; the new tone and voice apply from the next session.",
                JSONObject()
                    .put("action", prop("STRING", "get or set, default get", listOf("get", "set")))
                    .put("persona", prop("STRING", "Persona id to switch to", Prefs.PERSONAS.map { it.id }))
            )
        )
        .put(
            function(
                "memory",
                "Long-term personal memory about the user. action=add saves an important detail the user shares (name, age, likes/dislikes, family, friends, routines, promises, important events, feelings, dreams, facts, preferences, episodes). action=list recalls all memories. action=recall with query auto-recalls the most relevant memories for a topic/person. action=summarize saves a memory summary of the last N days (optional days, default 7). action=forget removes matching memories. action=clear wipes all memories only when the user explicitly asks to forget everything. action=export returns memories as JSON. action=import with data (JSON from export) merges memories. Use proactively whenever the user shares something personal; use kind=episode for past events/conversations and kind=summary for summaries.",
                JSONObject()
                    .put("action", prop("STRING", "add, list, recall, summarize, forget, clear, export or import; default list", listOf("add", "list", "recall", "summarize", "forget", "clear", "export", "import")))
                    .put("text", prop("STRING", "For add: the memory to save, written clearly, e.g. 'User ka naam Rahul hai'"))
                    .put("kind", prop("STRING", "For add: category, default fact", MemoryStore.KINDS))
                    .put("query", prop("STRING", "For recall/search: topic words; for forget: words to match the memory to remove"))
                    .put("days", prop("INTEGER", "For summarize: how many days back, 1 to 90, default 7"))
                    .put("data", prop("STRING", "For import: JSON exported by memory action=export")),
                listOf("action")
            )
        )
        .put(
            function(
                "read_sms",
                "Read recent SMS messages from the phone's inbox, including OTPs, bank alerts and personal messages. Requires SMS permission. Use for 'OTP batao', 'last message kya aaya', 'SMS padho'.",
                JSONObject()
                    .put("count", prop("INTEGER", "How many messages to read, 1 to 50, default 10"))
                    .put("sender", prop("STRING", "Optional sender name or phone number to filter by"))
                    .put("keyword", prop("STRING", "Optional text to search inside message bodies"))
                    .put("unread_only", prop("BOOLEAN", "If true, only unread messages"))
                    .put("days", prop("INTEGER", "How many days back to look, 1 to 365, default 30"))
            )
        )
        .put(
            function(
                "contacts",
                "Search the phone's contacts and return matching names with phone numbers and email addresses. Requires Contacts permission. Use when the user asks for someone's number, email or contact details.",
                JSONObject()
                    .put("query", prop("STRING", "Name, phone number or email to search; empty lists first contacts"))
                    .put("limit", prop("INTEGER", "Maximum contacts to return, 1 to 30, default 10"))
            )
        )
        .put(
            function(
                "add_contact",
                "Save a new contact on the phone with name, phone number, email, company and note. Requires Contacts permission. Use when the user says 'contact save karo' or gives a new person's number.",
                JSONObject()
                    .put("name", prop("STRING", "Contact name"))
                    .put("phone", prop("STRING", "Phone number"))
                    .put("email", prop("STRING", "Email address"))
                    .put("company", prop("STRING", "Optional company or organization"))
                    .put("note", prop("STRING", "Optional note about the contact")),
                listOf("name")
            )
        )
        .put(
            function(
                "location",
                "Get the phone's current location: GPS coordinates and, when available, the street address. Requires Location permission and Location/GPS turned on. Use for 'main kahan hoon', 'mera location batao', 'current address'.",
                JSONObject()
            )
        )
        .put(
            function(
                "scan_qr",
                "Scan and decode a QR code or barcode from the camera, the latest photo, the latest screenshot or an image file path. Requires camera permission for camera mode. Use for 'QR scan karo', 'ye QR code padho', 'screenshot ka QR decode karo'.",
                JSONObject()
                    .put("source", prop("STRING", "Where to scan from, default camera", listOf("camera", "latest_photo", "latest_screenshot", "path")))
                    .put("camera", prop("STRING", "Camera to use for source=camera: back or front, default back", listOf("back", "front")))
                    .put("path", prop("STRING", "Image file path or content URI for source=path"))
            )
        )
        .put(
            function(
                "alarms_manage",
                "Manage phone alarms through the Clock app. action=list opens the alarm list (Android does not let apps read alarms directly). action=cancel asks the Clock app to dismiss the next alarm, all alarms, an alarm by label, or an alarm at a specific hour/minute. Use for 'alarms dikhao', 'alarm cancel karo', 'subah ka alarm hatao'.",
                JSONObject()
                    .put("action", prop("STRING", "list or cancel, default list", listOf("list", "cancel")))
                    .put("hour", prop("NUMBER", "For cancel: alarm hour 0-23"))
                    .put("minute", prop("NUMBER", "For cancel: alarm minute 0-59"))
                    .put("label", prop("STRING", "For cancel: alarm label text to match"))
                    .put("all", prop("BOOLEAN", "For cancel: if true, dismiss all alarms"))
            )
        )
        .put(
            function(
                "reminders_manage",
                "List, cancel or edit Nova's own reminders created with set_reminder. action=list shows upcoming reminders with ids; action=cancel removes a reminder by id or query; action=edit updates message and/or reschedules in minutes from now. Use for 'mere reminders dikhao', 'reminder cancel karo', 'reminder badal do'.",
                JSONObject()
                    .put("action", prop("STRING", "list, cancel or edit, default list", listOf("list", "cancel", "edit")))
                    .put("id", prop("STRING", "Reminder id from the list"))
                    .put("query", prop("STRING", "Words from the reminder message to find it"))
                    .put("message", prop("STRING", "For edit: new reminder message"))
                    .put("minutes", prop("NUMBER", "For edit: reschedule to this many minutes from now"))
            )
        )
        .put(
            function(
                "call_log",
                "Read recent call history: incoming, outgoing, missed, rejected or blocked calls with time, name/number and duration. Requires Call log permission. Use for 'recent calls dikhao', 'missed call kaun tha', 'call history'.",
                JSONObject()
                    .put("count", prop("INTEGER", "How many calls to read, 1 to 50, default 10"))
                    .put("type", prop("STRING", "Filter by call type, default all", listOf("all", "missed", "incoming", "outgoing", "rejected", "blocked")))
                    .put("query", prop("STRING", "Optional contact name or number to filter by"))
            )
        )
        .put(
            function(
                "screen_time",
                "Show how much time was spent on the phone and the top used apps for today, yesterday or the last 7 days. Requires Usage access permission. Use for 'screen time batao', 'aaj kitna phone chalaya', 'kaunse app me time gaya'.",
                JSONObject()
                    .put("period", prop("STRING", "Time period, default today", listOf("today", "yesterday", "week")))
                    .put("limit", prop("INTEGER", "How many top apps to show, 1 to 30, default 10"))
            )
        )
        .put(
            function(
                "media_gallery",
                "Browse the phone's gallery: list latest photos/videos, search by file name, or open the latest matching photo/video in the gallery app. Requires Photos/Media permission. Use for 'latest photo dikhao', 'gallery me kya hai', 'video kholo'.",
                JSONObject()
                    .put("action", prop("STRING", "latest, search or open, default latest", listOf("latest", "search", "open")))
                    .put("type", prop("STRING", "Media type, default image", listOf("image", "video", "all")))
                    .put("count", prop("INTEGER", "How many items to list, 1 to 20, default 5"))
                    .put("query", prop("STRING", "Optional file name text to search"))
                    .put("uri", prop("STRING", "Optional content URI to open for action=open"))
            )
        )
        .put(
            function(
                "send_whatsapp",
                "Send a WhatsApp message directly to a contact or phone number. Opens the chat with the message prefilled and, when Nova accessibility is on, automatically taps Send. Requires WhatsApp installed and Contacts permission for contact names. Use for 'WhatsApp pe message bhejo', 'Rahul ko WhatsApp karo'. May ask the user to confirm first.",
                JSONObject()
                    .put("contact", prop("STRING", "WhatsApp contact name from the phone's contacts"))
                    .put("number", prop("STRING", "Phone number with country code, e.g. 919876543210"))
                    .put("message", prop("STRING", "Message text to send"))
                    .put("business", prop("BOOLEAN", "Use WhatsApp Business (com.whatsapp.w4b) if installed, default false")),
                listOf("message")
            )
        )
        .put(
            function(
                "send_whatsapp_file",
                "Send a photo or file on WhatsApp to a contact. With no path, sends the latest gallery photo. Opens WhatsApp's share sheet with the attachment; when Nova accessibility is on, tries to pick the contact and tap Send automatically, otherwise asks the user to finish. Use for 'latest photo WhatsApp par bhejo', 'Rahul ko ye PDF WhatsApp karo'.",
                JSONObject()
                    .put("contact", prop("STRING", "WhatsApp contact name to send the file to"))
                    .put("path", prop("STRING", "Optional absolute file path or content:// URI; empty = latest gallery photo"))
                    .put("caption", prop("STRING", "Optional caption/message with the file"))
                    .put("message", prop("STRING", "Alias for caption"))
                    .put("business", prop("BOOLEAN", "Use WhatsApp Business if installed, default false"))
            )
        )
        .put(
            function(
                "whatsapp_call",
                "Start a WhatsApp voice or video call with a contact or phone number. Opens the chat and, when Nova accessibility is on, taps the voice/video call button automatically. Use for 'Rahul ko WhatsApp call karo', 'Mummy ko WhatsApp video call karo'.",
                JSONObject()
                    .put("contact", prop("STRING", "WhatsApp contact name from contacts"))
                    .put("number", prop("STRING", "Phone number with country code, e.g. 919876543210"))
                    .put("video", prop("BOOLEAN", "true for video call, false for voice call"))
                    .put("business", prop("BOOLEAN", "Use WhatsApp Business if installed, default false"))
            )
        )
        .put(
            function(
                "whatsapp_read",
                "Read WhatsApp messages aloud with local TTS. If a WhatsApp chat is open, reads the current chat from the screen via accessibility; otherwise reads recent WhatsApp/WhatsApp Business notifications. Use for 'WhatsApp messages sunao', 'Rahul ka chat padho', 'WhatsApp par kya aaya hai bolo'.",
                JSONObject()
                    .put("source", prop("STRING", "auto, chat or notifications; default auto (open chat first, else notifications)", listOf("auto", "chat", "notifications")))
                    .put("limit", prop("INTEGER", "How many recent notifications to read, default 8, max 30"))
                    .put("hours", prop("INTEGER", "How many hours back for notification history, default 24"))
                    .put("speak", prop("BOOLEAN", "Speak aloud with TTS, default true"))
            )
        )
        .put(
            function(
                "volume_exact",
                "Set an exact volume percentage for a stream (media, ring, alarm, call, notification or system) and/or change ringer mode to silent, vibrate or normal. Use for 'volume 40% karo', 'phone silent karo', 'vibrate mode on karo'. Silent/vibrate needs Do Not Disturb access.",
                JSONObject()
                    .put("percent", prop("NUMBER", "Volume percentage 0 to 100"))
                    .put("stream", prop("STRING", "Audio stream for percent, default media", listOf("media", "ring", "alarm", "call", "notification", "system")))
                    .put("ringer", prop("STRING", "Ringer mode: silent, vibrate or normal", listOf("silent", "vibrate", "normal")))
            )
        )
        .put(
            function(
                "list_files",
                "List files and folders on phone storage (name, size, date, path). Defaults to /sdcard/Download and also checks Documents, DCIM and Pictures when path is empty. Use for 'downloads me kya hai', 'file dhoondo'. Requires Files access.",
                JSONObject()
                    .put("path", prop("STRING", "Folder path like /sdcard/Download or content URI; empty checks common folders"))
                    .put("query", prop("STRING", "Optional text to filter file or folder names"))
                    .put("limit", prop("INTEGER", "Maximum entries to return, default 30, max 80"))
            )
        )
        .put(
            function(
                "read_file",
                "Read text from a phone file: PDF (text extract or OCR), DOCX, XLSX, PPTX, TXT, CSV, JSON, code files or images (OCR). Give path or content:// URI. Optional query returns the most relevant excerpts from long documents. Use for 'ye PDF padho', 'file ka summary do'. Requires Files access.",
                JSONObject()
                    .put("path", prop("STRING", "Absolute file path like /sdcard/Download/a.pdf or content:// URI"))
                    .put("query", prop("STRING", "Optional keywords/topic to pull relevant excerpts from a long file"))
                    .put("max_chars", prop("INTEGER", "Maximum characters to return, default 6000, max 16000")),
                listOf("path")
            )
        )
        .put(
            function(
                "email",
                "Read and send email through the user's configured inbox (Gmail app password + IMAP/SMTP saved in Settings > Connectors & Sync > Email Inbox). Actions: list recent inbox (count, days, unread_only, sender, keyword), read a mail by uid, search by query, send to/subject/body, reply to a uid with body, status to test login. Use for 'email check karo', 'mail bhejo', 'inbox me kya aaya'.",
                JSONObject()
                    .put("action", prop("STRING", "list, read, search, send, reply or status, default list", listOf("list", "read", "search", "send", "reply", "status")))
                    .put("uid", prop("INTEGER", "Mail uid from list/search result for read or reply"))
                    .put("to", prop("STRING", "Recipient email address for send"))
                    .put("subject", prop("STRING", "Subject for send"))
                    .put("body", prop("STRING", "Email body text for send or reply"))
                    .put("query", prop("STRING", "Search text for search"))
                    .put("count", prop("INTEGER", "How many emails to list, default 5, max 10"))
                    .put("days", prop("INTEGER", "How many recent days to look at, default 30"))
                    .put("unread_only", prop("BOOLEAN", "Only unread mails for list"))
                    .put("sender", prop("STRING", "Filter list by sender text"))
                    .put("keyword", prop("STRING", "Filter list by keyword in subject/body"))
                    .put("max_chars", prop("INTEGER", "Maximum characters for read, default 4000"))
            )
        )
        .put(
            function(
                "health_data",
                "Read the user's Health Connect data: action=summary for today's steps, distance, calories, latest heart rate and last night's sleep; action=steps, sleep, heart_rate or workouts with days; action=status. Use for 'aaj kitne steps chale', 'neend kaisi thi', 'heart rate batao'. Requires Health Connect permissions.",
                JSONObject()
                    .put("action", prop("STRING", "summary, steps, sleep, heart_rate, workouts or status, default summary", listOf("summary", "steps", "sleep", "heart_rate", "workouts", "status")))
                    .put("days", prop("INTEGER", "How many days to include, default 1 for steps/sleep/heart_rate and 7 for workouts"))
            )
        )
        .put(
            function(
                "expenses",
                "Track the user's expenses from bank/UPI SMS, payment screenshots and their recurring subscriptions, and answer money questions. Expense actions: action=scan parses recent SMS into transactions; action=screenshot parses a UPI/payment receipt screenshot or pasted receipt text into a transaction (optional image path/content URI; if image is empty it uses the latest gallery screenshot and needs Photos/Media permission; optional text is receipt text and skips OCR; add=false only previews; duplicates are skipped; OCR needs a Gemini API key, or pass text to avoid OCR); action=summary with period (today/week/month/year/all) shows spent, received, category breakdown, budget and subscription totals, action=list shows transactions, action=budget with amount sets monthly budget, action=clear deletes expense history. Subscription actions: action=sub_add with name, amount, cycle (weekly/monthly/quarterly/halfyearly/yearly), optional next_due (YYYY-MM-DD, day 1-31, today, tomorrow) and reminder_days adds or updates a subscription; action=sub_list lists subscriptions with monthly/yearly totals; action=sub_summary shows totals and overdue counts; action=sub_due with days (default 7) lists upcoming bills; action=sub_paid with id or name marks it paid and advances next_due; action=sub_remove removes it; action=sub_clear removes all subscriptions. Requires SMS read permission only for scan; screenshot needs Photos/Media permission only when using the latest screenshot. Use for 'is payment screenshot se expense add karo', 'screenshot se kharcha add karo', 'UPI receipt parse karo', 'is mahine kitna kharch hua', 'expenses check karo', 'budget set karo', 'Netflix 649 monthly subscription add karo', 'mere subscriptions dikhao', 'kaun sa subscription due hai'.",
                JSONObject()
                    .put("action", prop("STRING", "scan, screenshot, summary, list, budget, clear, sub_add, sub_list, sub_summary, sub_due, sub_paid, sub_remove or sub_clear, default summary", listOf("scan", "screenshot", "summary", "list", "budget", "clear", "sub_add", "sub_list", "sub_summary", "sub_due", "sub_paid", "sub_remove", "sub_clear")))
                    .put("period", prop("STRING", "today, week, month, year or all, default month", listOf("today", "week", "month", "year", "all")))
                    .put("amount", prop("NUMBER", "Monthly budget amount for action=budget, or subscription amount for action=sub_add"))
                    .put("type", prop("STRING", "Filter for list: debit or credit", listOf("debit", "credit")))
                    .put("category", prop("STRING", "Optional category filter for list"))
                    .put("limit", prop("INTEGER", "How many transactions for list (default 15, max 50) or subscriptions for sub_list (default 30)"))
                    .put("days", prop("INTEGER", "How many recent days of SMS to scan (default 45) or upcoming days for sub_due (default 7)"))
                    .put("image", prop("STRING", "Payment screenshot image path or content URI for action=screenshot; if empty uses the latest gallery screenshot (needs Photos/Media permission)"))
                    .put("text", prop("STRING", "Receipt text to parse for action=screenshot (skips OCR; no API key or media permission needed)"))
                    .put("add", prop("BOOLEAN", "For action=screenshot: true (default) adds the parsed payment to expenses, false only previews"))
                    .put("name", prop("STRING", "Subscription name for sub_add, sub_paid or sub_remove, e.g. Netflix"))
                    .put("cycle", prop("STRING", "Billing cycle for sub_add: weekly, monthly, quarterly, halfyearly or yearly", listOf("weekly", "monthly", "quarterly", "halfyearly", "yearly")))
                    .put("next_due", prop("STRING", "Next due date for sub_add: YYYY-MM-DD, day 1-31, today or tomorrow"))
                    .put("reminder_days", prop("INTEGER", "Days before due to start reminding for sub_add, 0 to 30, default 3"))
                    .put("id", prop("STRING", "Subscription id for sub_paid/sub_remove, e.g. sub1a2b3c4d"))
            )
        )
        .put(
            function(
                "pc_control",
                "Control the user's PC from the phone using Termux ssh/scp/adb. Actions: exec with command to run a shell command on the PC over SSH, push to send a phone file to the PC (source, dest), pull to download a PC file to the phone (source, dest), adb_connect with address, adb_devices, status to test SSH. PC host/user/port/password are saved in Settings > Connectors & Sync > PC Control. Use for 'PC pe file banao', 'laptop me folder kholo', 'PC se file lao'.",
                JSONObject()
                    .put("action", prop("STRING", "exec, push, pull, adb_connect, adb_devices or status, default status", listOf("exec", "push", "pull", "adb_connect", "adb_devices", "status")))
                    .put("command", prop("STRING", "Shell command to run on PC for exec"))
                    .put("source", prop("STRING", "Source file path for push (phone) or pull (PC)"))
                    .put("dest", prop("STRING", "Destination path for push (PC) or pull (phone)"))
                    .put("address", prop("STRING", "ADB target address host:port for adb_connect"))
                    .put("recursive", prop("BOOLEAN", "Copy folders recursively for push/pull"))
                    .put("timeout_seconds", prop("INTEGER", "Command timeout in seconds, default 60"))
            )
        )
        .put(
            function(
                "smart_home",
                "Control Home Assistant smart home devices. action=list (optional query or domain like light) shows entities and states, action=status with entity_id shows details, action=set with entity_id and state on/off/toggle (optional brightness_pct) controls a device. Home Assistant URL and token are saved in Settings > Connectors & Sync > Smart Home. Use for 'lights on karo', 'AC band karo', 'ghar ke devices dikhao'.",
                JSONObject()
                    .put("action", prop("STRING", "list, status or set, default list", listOf("list", "status", "set")))
                    .put("entity_id", prop("STRING", "Entity id like light.living_room for status/set"))
                    .put("state", prop("STRING", "Target state for set: on, off or toggle", listOf("on", "off", "toggle")))
                    .put("brightness_pct", prop("INTEGER", "Optional brightness 0-100 when turning a light on"))
                    .put("query", prop("STRING", "Optional name/entity filter for list"))
                    .put("domain", prop("STRING", "Optional domain filter for list, e.g. light, switch, climate"))
                    .put("limit", prop("INTEGER", "Maximum devices for list, default 30"))
            )
        )
        .put(
            function(
                "memory_sync",
                "Backup and sync Nova's memories, notes, emotions, expenses and settings. action=export saves an encrypted backup to Downloads/Nova, action=import restores from a local backup (name optional, latest by default), action=upload puts the encrypted backup on the user's WebDAV cloud, action=download fetches and restores from WebDAV, action=status shows counts and config. Needs a Sync Passphrase (and WebDAV URL/user/password for cloud) in Settings > Connectors & Sync > Cloud Sync. Use for 'meri yaadein backup karo', 'backup cloud pe daalo', 'naya phone me restore karo'.",
                JSONObject()
                    .put("action", prop("STRING", "export, import, upload, download or status, default status", listOf("export", "import", "upload", "download", "status")))
                    .put("name", prop("STRING", "Optional backup file name like nova-backup-20261223-180000.nova"))
            )
        )
        .put(
            function(
                "auto_reply",
                "Configure Nova's automatic busy reply for incoming WhatsApp/SMS notifications and calls. action=status shows mode, message and last auto-reply; action=on enables auto-reply always; action=dnd enables only during Do Not Disturb; action=off disables; action=message with message changes the auto-reply text; action=calls_on also rejects known contacts' calls and sends them the auto-reply by SMS; action=calls_off disables call auto-reply. Needs Notification access; call auto-reply also needs Call Screening role and SMS send permission. Use for 'auto reply on karo', 'busy reply set karo', 'call auto reply on karo', 'auto reply band karo'.",
                JSONObject()
                    .put("action", prop("STRING", "status, on, dnd, off, message, calls_on or calls_off, default status", listOf("status", "on", "dnd", "off", "message", "calls_on", "calls_off")))
                    .put("message", prop("STRING", "New auto-reply message text for action=message"))
            )
        )
        .put(
            function(
                "birthdays",
                "Show and act on birthdays and anniversaries saved in the phone's Contacts. action=upcoming lists events in the next days (default 30); action=today lists today's events; action=wish with contact/name (or empty to wish everyone today) and optional message sends a WhatsApp wish; action=remind_on with hour/minute enables a daily reminder; action=remind_off disables it; action=status shows reminder config and next week. Requires Contacts permission for contact actions. Use for 'aane wale birthdays batao', 'aaj kiska birthday hai', 'Rahul ko birthday wish karo', 'birthday reminder on karo'.",
                JSONObject()
                    .put("action", prop("STRING", "upcoming, today, wish, remind_on, remind_off or status, default upcoming", listOf("upcoming", "today", "wish", "remind_on", "remind_off", "status")))
                    .put("contact", prop("STRING", "Contact name for action=wish"))
                    .put("name", prop("STRING", "Optional contact name for action=wish (alias of contact)"))
                    .put("number", prop("STRING", "Optional WhatsApp number for action=wish"))
                    .put("message", prop("STRING", "Optional custom wish message for action=wish"))
                    .put("days", prop("INTEGER", "How many upcoming days to include for upcoming, default 30"))
                    .put("hour", prop("INTEGER", "Reminder hour 0-23 for remind_on, default 9"))
                    .put("minute", prop("INTEGER", "Reminder minute 0-59 for remind_on, default 0"))
            )
        )
        .put(
            function(
                "habits",
                "Track daily habits and water intake. Actions: status (today's water + habits summary), water_add with amount in ml (default 250), water_set with amount to set today's total, water_status, water_reset, water_goal with amount ml (default 2500), water_history with days, add with name to create a habit, remove with name, list, done with name to mark a habit done today, undo with name, history with days, remind with time HH:mm for daily check-in notification, remind_off. Use for 'ek glass paani piya', 'aaj kitna paani piya', 'water goal set karo', 'habit add karo Exercise', 'Exercise done karo', 'habits dikhao'.",
                JSONObject()
                    .put("action", prop("STRING", "status, water_add, water_set, water_status, water_reset, water_goal, water_history, add, remove, list, done, undo, history, remind or remind_off, default status"))
                    .put("name", prop("STRING", "Habit name for add/remove/done/undo"))
                    .put("id", prop("STRING", "Optional habit id for remove/done/undo"))
                    .put("amount", prop("NUMBER", "Amount in ml for water_add/water_set/water_goal, or count"))
                    .put("ml", prop("NUMBER", "Alias of amount for water actions"))
                    .put("days", prop("INTEGER", "Days for water_history/history, default 7"))
                    .put("time", prop("STRING", "Daily reminder time HH:mm for action=remind, e.g. 21:00"))
            )
        )
        .put(
            function(
                "doc_scan",
                "Nova's multi-page document scanner. action=open opens the camera scanner to capture multiple document pages with optional OCR, then saves a PDF (and OCR .txt) to Downloads/Nova. action=pdf with images=comma-separated image paths/URIs and optional ocr=true/name builds a PDF from existing images. action=list shows recent scanned PDFs. Use for 'document scan karo', 'pages ki PDF banao', 'scan karke PDF bhejo'.",
                JSONObject()
                    .put("action", prop("STRING", "open, pdf or list, default open", listOf("open", "pdf", "list")))
                    .put("images", prop("STRING", "Comma-separated image paths or content URIs for action=pdf"))
                    .put("ocr", prop("BOOLEAN", "Run OCR (Gemini Vision) and save a .txt with the PDF when true"))
                    .put("name", prop("STRING", "Optional PDF base name without extension"))
            )
        )
        .put(
            function(
                "voice_guardian",
                "Voice Guardian + Away Mode: on-device owner voiceprint security. action=status shows enabled state, enrolled samples, sensitivity, Away Mode and accessibility/mic status; action=on enables guardian (needs 3+ saved voice samples, done from Settings > Connectors & Sync > Voice Guardian); action=off disables guardian and Away Mode; action=away_on arms Away Mode (unknown voice near the phone triggers warning beep/vibrate, then locks the phone after 5 seconds; needs Nova Accessibility ON); action=away_off disarms Away Mode. When guardian is ON in a live voice session, sensitive tools are only allowed after the owner's voice is verified in the last 2 minutes. Use for 'voice guardian on karo', 'away mode on karo', 'away mode off karo', 'voice guardian status', 'anjaan awaaz par phone lock karo'.",
                JSONObject()
                    .put("action", prop("STRING", "status, on, off, away_on or away_off, default status", listOf("status", "on", "off", "away_on", "away_off")))
            )
        )
        .put(
            function(
                "clipboard_ai",
                "Smart clipboard history and AI text assistant. History stores copied text (captured via accessibility or manual/read actions). Actions: list/history (optional query, limit), search (query), latest/get (id or index), copy/set (text or id/index copies to clipboard), pin/unpin, delete, clear (keep_pinned default true), status, capture (save current clipboard), and AI actions ai/summarize/translate/explain/fix/rewrite/bullets/reply on given text or a history item (id, index or latest). Use for 'clipboard history dikhao', 'jo copy kiya tha bhejo', 'clipboard wale text ka summary/translate karo'.",
                JSONObject()
                    .put("action", prop("STRING", "list, search, latest, copy, pin, unpin, delete, clear, status, capture, ai, summarize, translate, explain, fix, rewrite, bullets or reply", listOf("list", "search", "latest", "copy", "pin", "unpin", "delete", "clear", "status", "capture", "ai", "summarize", "translate", "explain", "fix", "rewrite", "bullets", "reply")))
                    .put("text", prop("STRING", "Text to copy or analyze"))
                    .put("id", prop("STRING", "Clipboard history item id, e.g. c123"))
                    .put("index", prop("INTEGER", "1-based history index when id is not known"))
                    .put("query", prop("STRING", "Search keyword for history or search"))
                    .put("limit", prop("INTEGER", "Max items to show, default 15"))
                    .put("mode", prop("STRING", "AI mode: summarize, translate, explain, fix, rewrite, bullets or reply"))
                    .put("language", prop("STRING", "Target language for translate, default Hindi"))
                    .put("instruction", prop("STRING", "Optional extra instruction for the AI action"))
                    .put("keep_pinned", prop("BOOLEAN", "For clear: keep pinned items, default true"))
            )
        )
        .put(
            function(
                "macro_recorder",
                "Record and replay on-screen tap/swipe macros using Nova Accessibility. action=start/record with optional name begins recording; the user then performs taps/swipes; action=stop/save saves the macro; action=cancel discards; action=list shows macros; action=run/play with id or name replays it; action=show/steps with id shows steps; action=rename with id and new_name; action=remove/delete with id; action=status shows recording state. Requires Accessibility ON and a visible screen. Use for 'macro record karo', 'ye taps record karke replay karo', 'macro band karo'.",
                JSONObject()
                    .put("action", prop("STRING", "start/record, stop/save, cancel, status, list, run/play, show/steps, rename or remove/delete", listOf("start", "record", "stop", "save", "cancel", "status", "list", "run", "play", "show", "steps", "rename", "remove", "delete")))
                    .put("name", prop("STRING", "Macro name for record or selection"))
                    .put("id", prop("STRING", "Saved macro id, e.g. m123"))
                    .put("new_name", prop("STRING", "New macro name for rename"))
            )
        )
        .put(
            function(
                "file_manager",
                "Full file manager for shared storage and Nova app folders. Actions: list (path, query, show_hidden, limit), search (query, optional path, ext, content=true for text content search, max_depth, limit), recent (limit, ext), storage, info (path), mkdir (path), rename (path, to or new_name), copy/move (from or path, to or dest, overwrite), delete (path, confirm=true required, cannot delete roots/standard folders), zip/compress (from or path, optional to, overwrite), unzip/extract (path or from, optional to). Paths can be absolute, sdcard/..., ~/... or relative. Shared storage needs All files access; returns needs_files_permission if missing. Use for 'Download folder dikhao', 'file search karo', 'folder banao', 'copy/move/rename/delete karo', 'zip/unzip karo', 'storage kitna hai'.",
                JSONObject()
                    .put("action", prop("STRING", "list, search, recent, storage, info, mkdir, rename, copy, move, delete, zip or unzip", listOf("list", "search", "recent", "storage", "info", "mkdir", "rename", "copy", "move", "delete", "zip", "unzip")))
                    .put("path", prop("STRING", "File or folder path"))
                    .put("from", prop("STRING", "Source path for copy/move/zip/unzip"))
                    .put("to", prop("STRING", "Destination path or new name"))
                    .put("dest", prop("STRING", "Alias of to for copy/move"))
                    .put("new_name", prop("STRING", "New name for rename when to is not given"))
                    .put("query", prop("STRING", "Filter or search keyword"))
                    .put("ext", prop("STRING", "Extension filter for search/recent, e.g. pdf"))
                    .put("limit", prop("INTEGER", "Max results, default 30-40"))
                    .put("max_depth", prop("INTEGER", "Search depth, default 8"))
                    .put("show_hidden", prop("BOOLEAN", "Include dot files in list, default false"))
                    .put("content", prop("BOOLEAN", "Search inside text files too, default false"))
                    .put("overwrite", prop("BOOLEAN", "Allow replacing destination, default false"))
                    .put("confirm", prop("BOOLEAN", "Must be true to delete"))
            )
        )
        .put(
            function(
                "pdf_image_toolkit",
                "PDF and image toolkit. Actions: info (PDF path), merge (paths: comma-separated PDF paths/URIs), split (path, optional pages like 1-3,5, name), pdf_to_images (path, pages, name), images_to_pdf (paths: comma-separated image paths/URIs, name), image_info (path), compress (path, quality 1-100 default 80, max_dim default 1920, format jpeg/png, name), resize (path, width/height/percent, name). Outputs are saved to Downloads/Nova. Inputs can be local paths or content URIs; shared storage paths need Files access. Use for 'PDF merge karo', 'PDF split karo', 'PDF ko images me badlo', 'images se PDF banao', 'photo compress/resize karo'.",
                JSONObject()
                    .put("action", prop("STRING", "info, merge, split, pdf_to_images, images_to_pdf, image_info, compress or resize", listOf("info", "merge", "split", "pdf_to_images", "images_to_pdf", "image_info", "compress", "resize")))
                    .put("path", prop("STRING", "Single PDF/image path or content URI"))
                    .put("paths", prop("STRING", "Comma-separated paths/URIs for merge or images_to_pdf"))
                    .put("pages", prop("STRING", "Page selection 1-based, e.g. 1-3,5 (default all)"))
                    .put("name", prop("STRING", "Optional output base name"))
                    .put("quality", prop("INTEGER", "JPEG quality 1-100 for compress, default 80"))
                    .put("max_dim", prop("INTEGER", "Max dimension for compress, default 1920"))
                    .put("format", prop("STRING", "compress output: jpeg or png"))
                    .put("width", prop("INTEGER", "Target width for resize"))
                    .put("height", prop("INTEGER", "Target height for resize"))
                    .put("percent", prop("NUMBER", "Scale percent for resize, e.g. 50"))
            )
        )
        .put(
            function(
                "screen_recorder",
                "Record the phone screen to an MP4 in Movies/Nova using Android MediaProjection. action=start opens the system consent screen (optional audio=true records mic audio if RECORD_AUDIO is granted); after consent, recording runs with a foreground notification and Stop button. action=stop finishes and saves the video; action=status shows whether recording is active and the last saved location. Use for 'screen record karo', 'screen recording band karo', 'recording status'.",
                JSONObject()
                    .put("action", prop("STRING", "start, stop or status, default status", listOf("start", "stop", "status")))
                    .put("audio", prop("BOOLEAN", "Record microphone audio too for start, default false"))
            )
        )
        .put(
            function(
                "screenshot_ai",
                "Capture a screenshot with Nova Accessibility, save it to Pictures/Nova and optionally analyze it with Gemini Vision. action=capture (default; optional analyze=true default, question, name) captures, saves and answers the question or describes the screen; action=save saves only; action=analyze/ask/explain capture and analyze; action=latest shows the newest Nova screenshot. Requires Accessibility ON and Android 11+. If no Gemini key is set, returns the saved path plus on-device screen text. Use for 'screenshot lo aur samjhao', 'screen ka screenshot save karo', 'is screen pe kya likha hai'.",
                JSONObject()
                    .put("action", prop("STRING", "capture, save, analyze, ask, explain or latest, default capture", listOf("capture", "save", "analyze", "ask", "explain", "latest")))
                    .put("question", prop("STRING", "Question about the screen for analysis"))
                    .put("analyze", prop("BOOLEAN", "Analyze with Gemini Vision, default true for capture"))
                    .put("name", prop("STRING", "Optional screenshot file name (without .png)"))
            )
        )
        .put(
            function(
                "focus_automation",
                "Automate focus / Do Not Disturb, ringer, brightness and inspect battery/network. Actions: status; on/focus (DND priority by default, total=true for total silence; optional ringer silent/vibrate/normal, brightness 0-100, minutes=N for auto-off timer); off (DND off and optional ringer/brightness); toggle; schedule/add with time HH:MM, repeat once|daily|weekdays, focus_action on|off|toggle, optional ringer, brightness, total, name; list; remove/enable/disable with id; clear; run with id or focus_action; battery; network; settings with target dnd/sound/display/battery/wifi/data/internet. DND changes need DND access; brightness needs Modify system settings. Use for 'focus mode on karo', 'DND 11 baje on karo', 'battery aur network status batao'.",
                JSONObject()
                    .put("action", prop("STRING", "status, on, off, toggle, schedule, list, remove, enable, disable, clear, run, battery, network or settings", listOf("status", "on", "off", "toggle", "schedule", "list", "remove", "enable", "disable", "clear", "run", "battery", "network", "settings")))
                    .put("time", prop("STRING", "Schedule time HH:MM (24-hour)"))
                    .put("repeat", prop("STRING", "Schedule repeat: once, daily or weekdays", listOf("once", "daily", "weekdays")))
                    .put("focus_action", prop("STRING", "Action for schedule/run: on, off or toggle", listOf("on", "off", "toggle")))
                    .put("ringer", prop("STRING", "Ringer mode: silent, vibrate or normal", listOf("silent", "vibrate", "normal")))
                    .put("brightness", prop("INTEGER", "Brightness percent 0-100"))
                    .put("minutes", prop("INTEGER", "For on: auto-off after N minutes"))
                    .put("total", prop("BOOLEAN", "Use total silence instead of priority for DND"))
                    .put("dnd", prop("BOOLEAN", "Change DND for on/off, default true"))
                    .put("name", prop("STRING", "Schedule name"))
                    .put("id", prop("STRING", "Schedule id, e.g. f123456"))
                    .put("target", prop("STRING", "Settings panel: dnd, sound, display, battery, wifi, data or internet"))
            )
        )
        .put(
            function(
                "floating_bubble",
                "Show or hide a draggable Nova 'N' bubble over other apps. Tapping the bubble opens Nova and starts a talk session. action=on/show/start, action=off/hide/stop, action=toggle, action=status. Needs Display over other apps permission; an ongoing notification has a Hide action. Use for 'floating bubble on karo', 'bubble band karo', 'overlay bubble status'.",
                JSONObject()
                    .put("action", prop("STRING", "on, off, toggle or status, default status", listOf("on", "off", "toggle", "status")))
            )
        )
        .put(
            function(
                "share_inbox",
                "Inspect text and files shared to Nova from the Android share sheet. Shared content is auto-saved and opened in chat when the user shares to Nova. action=latest (or show/get with id), list (optional count), search (query), status, remove/delete (id), clear. Use for 'kya share kiya tha', 'shared files dikhao', 'share inbox search karo', 'share inbox clear karo'.",
                JSONObject()
                    .put("action", prop("STRING", "latest, list, search, status, remove/delete or clear", listOf("latest", "list", "search", "status", "remove", "delete", "clear")))
                    .put("id", prop("STRING", "Shared item id, e.g. sh123456"))
                    .put("query", prop("STRING", "Search keyword"))
                    .put("count", prop("INTEGER", "Max items for list, default 8"))
            )
        )
        .put(
            function(
                "deep_research",
                "Deep web research: searches the web across multiple queries, reads top public pages and synthesizes a structured report with key findings, details, caveats and source links using Gemini. Use for 'deep research karo', 'is topic par detailed report banao', comparisons, market or tech research. Slower than web_search but much more thorough.",
                JSONObject()
                    .put("query", prop("STRING", "Research topic or question"))
                    .put("depth", prop("INTEGER", "Research depth: 1 quick (3 sources), 2 standard (5), 3 thorough (8). Default 2"))
                    .put("max_sources", prop("INTEGER", "Maximum pages to read, 1 to 10. Default based on depth"))
                    .put("focus", prop("STRING", "Optional focus, constraints or what the report should emphasize")),
                listOf("query")
            )
        )
        .put(
            function(
                "price_tracker",
                "Track product prices on public shopping pages and alert on price drops or target price. Saves watchers and runs background checks with notifications. Actions: add (url, optional label, target_price, interval_hours 1-168 default 6; same id or URL updates the tracker), list, check (all or id), target (id or url + target_price), remove (id or url), clear. Use for 'is product ka price track karo', 'price ₹20000 se neeche aaye to batao', 'mere price trackers dikhao'.",
                JSONObject()
                    .put("action", prop("STRING", "add, list, check, target, remove or clear, default list", listOf("add", "list", "check", "target", "remove", "clear")))
                    .put("url", prop("STRING", "Public product page URL"))
                    .put("id", prop("STRING", "Tracker id, e.g. pr1a2b3c4d"))
                    .put("label", prop("STRING", "Optional short name for the product"))
                    .put("target_price", prop("NUMBER", "Alert when price drops to or below this amount"))
                    .put("interval_hours", prop("INTEGER", "Background check interval in hours, 1 to 168, default 6"))
            )
        )
        .put(
            function(
                "page_monitor",
                "Monitor public web pages for content changes or keyword appearances and send background notifications. Actions: add (url, optional label, keyword, interval_min 15-1440 default 60; re-adding same id or URL updates baseline), list, check (all or id), remove (id or url), clear. Use for 'is page ko monitor karo', 'jab page par admission form aaye to batao', 'website change watch karo'.",
                JSONObject()
                    .put("action", prop("STRING", "add, list, check, remove or clear, default list", listOf("add", "list", "check", "remove", "clear")))
                    .put("url", prop("STRING", "Public page URL to monitor"))
                    .put("id", prop("STRING", "Monitor id, e.g. pm1a2b3c4d"))
                    .put("label", prop("STRING", "Optional short name for the page"))
                    .put("keyword", prop("STRING", "Optional keyword; alert when it newly appears. If empty, alerts on any content change"))
                    .put("interval_min", prop("INTEGER", "Check interval in minutes, 15 to 1440, default 60"))
            )
        )
        .put(
            function(
                "rss_digest",
                "Fetch and summarize RSS/Atom feeds or Google News as a dated news digest. Actions: digest (default; uses saved feeds, or feeds/url comma-separated list, or topic via Google News; count default 8, hours optional lookback; adds a short AI overview when Gemini key is set), add_feed/subscribe (url or feeds + optional label), list_feeds, remove_feed (url or label). Use for 'RSS digest do', 'tech news summary', 'news feeds add karo', 'is topic ki latest khabrein'.",
                JSONObject()
                    .put("action", prop("STRING", "digest, add_feed, list_feeds or remove_feed, default digest", listOf("digest", "add_feed", "list_feeds", "remove_feed")))
                    .put("url", prop("STRING", "Feed URL for add_feed/remove_feed, or one temporary feed URL for digest"))
                    .put("feeds", prop("STRING", "Comma-separated feed URLs for digest or add_feed"))
                    .put("topic", prop("STRING", "Optional news topic / search query for digest"))
                    .put("label", prop("STRING", "Optional label for add_feed or remove_feed"))
                    .put("count", prop("INTEGER", "Number of items in digest, 1 to 20, default 8"))
                    .put("hours", prop("INTEGER", "Only include items from last N hours, 0 for all, default 0"))
                    .put("ai", prop("BOOLEAN", "Add short AI overview of themes when Gemini key is set, default true"))
            )
        )
        .put(
            function(
                "summarize_link",
                "Summarize a YouTube video or article/blog link. For YouTube it tries to fetch captions/transcript first, otherwise reads the page; returns overview, key points and takeaway in the user's language (Gemini when key is set, otherwise extractive summary). Use for 'is YouTube video ka summary do', 'is article ko summarize karo', 'link ka short summary'.",
                JSONObject()
                    .put("url", prop("STRING", "YouTube or article URL"))
                    .put("max_chars", prop("INTEGER", "Maximum content characters to read, 1500 to 12000, default 6000"))
                    .put("style", prop("STRING", "Optional summary style, e.g. concise, detailed, bullets, Hinglish")),
                listOf("url")
            )
        )
        .put(
            function(
                "doc_chat",
                "PDF/Document chat: load a local PDF, DOCX, XLSX, PPTX, TXT, CSV, JSON, code file or image (OCR), or a public document URL, then ask questions and get answers or summaries grounded in that document. Actions: load/open (path or url, optional question to ask right away), ask (question), summary, status, close. Needs Files access for local files; scanned PDF OCR and AI answers need Gemini key. Use for 'is PDF se sawal poocho', 'document chat karo', 'PDF ka summary nikaalo'.",
                JSONObject()
                    .put("action", prop("STRING", "load/open, ask, summary, status or close. Auto-detected from path/url/question if omitted", listOf("load", "open", "ask", "summary", "status", "close")))
                    .put("path", prop("STRING", "Local file path like /sdcard/Download/a.pdf or content:// URI"))
                    .put("url", prop("STRING", "Public PDF or article URL to load"))
                    .put("question", prop("STRING", "Question about the loaded document"))
            )
        )
        .put(
            function(
                "security_recon",
                "On-device security recon and self-audit toolkit (local-only, safe): device_audit checks root indicators, ADB, developer options, screen lock, sideload and gives a hardening score; network_scan discovers open ports on the user's own private subnet (192.168.x.x, 10.x.x.x, 172.16-31.x.x, /24 to /30, needs confirm=true); port_scan scans a private IP or localhost (needs confirm=true); dns_lookup resolves A/AAAA records; whois gets RDAP domain info (registrar, dates, nameservers); http_headers checks missing security headers and server disclosure; apk_audit inspects a local APK (package, permissions, debuggable, signing cert SHA-256, score); log shows recent recon history. Public IPs are refused, and only the user's own Wi-Fi/local network may be scanned. Use for 'phone security check karo', 'apk audit karo', 'mere wifi me kaun se devices/ports khule hain', 'domain ka whois nikalo', 'website ke security headers check karo'.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("device_audit", "network_scan", "port_scan", "dns_lookup", "whois", "http_headers", "apk_audit", "log")))
                    .put("host", prop("STRING", "Private IPv4 or localhost for port_scan"))
                    .put("target", prop("STRING", "Private subnet CIDR/IP for network_scan, or domain for dns_lookup/whois"))
                    .put("domain", prop("STRING", "Domain name for dns_lookup or whois"))
                    .put("url", prop("STRING", "http/https URL for http_headers"))
                    .put("path", prop("STRING", "Local APK file path for apk_audit"))
                    .put("ports", prop("STRING", "Port list/ranges like 22,80,443,8000-8010, or 'quick'/'common'. Default quick ports"))
                    .put("confirm", prop("BOOLEAN", "Must be true to run active scans (network_scan, port_scan)"))
                    .put("timeout_ms", prop("INTEGER", "Per-port connect timeout in ms, default 500 for port_scan and 150 for network_scan"))
                    .put("max_hosts", prop("INTEGER", "Max hosts to probe in network_scan, default 64, max 254"))
                    .put("limit", prop("INTEGER", "Max log entries to show, default 10"))
            )
        )
        .put(
            function(
                "github",
                "GitHub assistant using a saved personal access token (stored in encrypted SecureStore). Actions: repo (repo info, stars, branches), issues (repo issues), prs (pull requests), commits (recent commits, optional branch), actions (workflow runs), build_fail (latest or run_id failed workflow, failed jobs and errors extracted from logs), release_notes (grouped commit notes via from/to refs or recent commits), digest (repo summary), repo_summary (deep project overview: stats, file tree/top folders/file types, languages share, README excerpt), code_search (search code across GitHub or a repo; requires token; filters language/filename/path/user), set_token (save PAT; read-only classic or fine-grained token is enough), clear_token, status. Use repo='owner/name' or owner+name. If no token is set, only public repos work with rate limits; for private repos or code_search ask the user for a PAT and save it with set_token. Use for 'mere GitHub repo ka status batao', 'build kyu fail hua', 'issues dikhao', 'release notes banao', 'is repo ka summary do', 'code me ye function kahan hai dhundo'.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("repo", "issues", "prs", "commits", "actions", "build_fail", "release_notes", "digest", "repo_summary", "code_search", "set_token", "clear_token", "status")))
                    .put("repo", prop("STRING", "Repository as owner/name, for example manavharpal309/Nova-ai"))
                    .put("owner", prop("STRING", "Repository owner (alternative to repo)"))
                    .put("name", prop("STRING", "Repository name (alternative to repo)"))
                    .put("number", prop("INTEGER", "Issue or PR number when using a single issue/PR"))
                    .put("state", prop("STRING", "Filter: open, closed or all", listOf("open", "closed", "all")))
                    .put("limit", prop("INTEGER", "Max items to return, default 10"))
                    .put("include_prs", prop("BOOLEAN", "Include pull requests in issues listing, default false"))
                    .put("branch", prop("STRING", "Branch/ref filter for commits, actions, or repo_summary branch"))
                    .put("run_id", prop("INTEGER", "Workflow run id for build_fail; 0 or omitted picks latest failed run"))
                    .put("from", prop("STRING", "Base ref/tag for release_notes compare"))
                    .put("to", prop("STRING", "Head ref/tag for release_notes compare"))
                    .put("query", prop("STRING", "For code_search: code text/keyword to search (aliases: q, keyword)"))
                    .put("language", prop("STRING", "For code_search: language filter like kotlin, python, java"))
                    .put("filename", prop("STRING", "For code_search: filename filter like Main.kt"))
                    .put("path", prop("STRING", "For code_search: path/directory filter like app/src"))
                    .put("user", prop("STRING", "For code_search: limit to a GitHub user/org when repo is not given"))
                    .put("readme_chars", prop("INTEGER", "For repo_summary: README excerpt characters, 0-3000, default 1000; 0 skips README"))
                    .put("token", prop("STRING", "GitHub personal access token for set_token"))
            )
        )
        .put(
            function(
                "visual_memory",
                "Visual and screen memory vault (encrypted on-device): save descriptions/details/tags/images (remember), capture the current screen using Accessibility + AI vision and remember it (screen; needs Accessibility service ON and Android 11+), list, search, get, latest, delete, clear (needs confirm=true), status. Screenshots are saved in Pictures/Nova. Use for 'ye screen yaad rakho', 'is photo ke baare me yaad rakho', 'maine jo dekha tha woh yaad karo', visual notes and recall queries.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("remember", "screen", "list", "search", "get", "latest", "delete", "clear", "status")))
                    .put("text", prop("STRING", "Description/content to remember (also description, summary, content, title)"))
                    .put("details", prop("STRING", "Optional extra details or notes"))
                    .put("source", prop("STRING", "Source label like manual, screen, photo, screenshot; default manual"))
                    .put("tags", prop("STRING", "Comma separated tags"))
                    .put("image_path", prop("STRING", "Optional local image path to attach"))
                    .put("id", prop("STRING", "Entry id for get/delete"))
                    .put("query", prop("STRING", "Search query for search"))
                    .put("limit", prop("INTEGER", "Max entries, default 10"))
            )
        )
        .put(
            function(
                "study",
                "Spaced-repetition flashcards and study tracker (SM-2 style, on-device): add (front/back, optional deck/tags), add_many (bulk lines 'front | back' or JSON), list, due (cards due for review), quiz (one due card as a question to ask the user), check (check user's answer against the current card), reveal (show answer), grade (again/hard/good/easy to schedule next review), edit, delete, clear (needs confirm=true), stats, decks. Use for 'flashcard banao', 'quiz lo', 'aaj ka revision karo', 'study stats batao'. After quiz, check the user's answer then grade the card.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("add", "add_many", "list", "due", "quiz", "check", "reveal", "grade", "edit", "delete", "clear", "stats", "decks")))
                    .put("front", prop("STRING", "Question/front of card"))
                    .put("back", prop("STRING", "Answer/back of card"))
                    .put("cards", prop("STRING", "For add_many: cards separated by lines, each 'front | back', or JSON array"))
                    .put("deck", prop("STRING", "Deck/subject name"))
                    .put("tags", prop("STRING", "Comma separated tags"))
                    .put("id", prop("STRING", "Card id for check/reveal/grade/edit/delete"))
                    .put("answer", prop("STRING", "User's answer for check"))
                    .put("grade", prop("STRING", "Review grade: again, hard, good or easy", listOf("again", "hard", "good", "easy")))
                    .put("query", prop("STRING", "Search query for list or quiz"))
                    .put("limit", prop("INTEGER", "Max cards to show, default 10"))
                    .put("due", prop("STRING", "Due filter for list: due, today, all or a date"))
                    .put("notes", prop("STRING", "Optional notes for add/edit"))
            )
        )
        .put(
            function(
                "portfolio",
                "Stock, mutual fund and crypto portfolio tracker with live prices (on-device): add (symbol/ticker, quantity/qty, avg_price/buy_price, type stock|mutual_fund|crypto, optional name, currency INR/USD, notes), update, remove, list, summary (live prices, current value, P&L), allocation, clear, status. Indian stocks and mutual funds use Yahoo Finance (.NS/.BO) and crypto uses CoinGecko; needs internet for live prices. Use for 'mere portfolio ka summary', 'TCS ke shares add karo', 'kitna profit hua', 'portfolio allocation dikhao'.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("add", "update", "remove", "list", "summary", "allocation", "clear", "status")))
                    .put("symbol", prop("STRING", "Ticker/symbol like RELIANCE, TCS, AAPL, BTC, or MF scheme code"))
                    .put("name", prop("STRING", "Optional display name"))
                    .put("type", prop("STRING", "Asset type: stock, mutual_fund or crypto; auto-detected if omitted", listOf("stock", "mutual_fund", "crypto")))
                    .put("quantity", prop("NUMBER", "Quantity/units held (also qty)"))
                    .put("avg_price", prop("NUMBER", "Average buy price per unit (also buy_price)"))
                    .put("currency", prop("STRING", "Currency code, default INR for stocks/MF and USD for crypto"))
                    .put("notes", prop("STRING", "Optional notes"))
                    .put("id", prop("STRING", "Holding id, symbol or name for update/remove"))
                    .put("limit", prop("INTEGER", "Max holdings to show, default 20"))
                    .put("confirm", prop("BOOLEAN", "Required true for clear"))
            )
        )
        .put(
            function(
                "travel",
                "Trip planner, itinerary and packing list (on-device): trips (list all trips), add_trip (name, destination, start/start_date, end/end_date, optional budget, currency, notes), update_trip, delete_trip, trip (show one trip with itinerary and packing), itinerary, add_item (day or date, time, title, location, cost), toggle_item (item_id done/undone), remove_item, packing (list), suggest_packing (auto packing list from destination + days + optional travel_type/style; apply=true default adds items), add_packing (name, qty, category), toggle_packed (item_id), remove_packing, remind (sets an alarm reminder via Nova Reminders using days_before and hour), status. Dates accept ISO yyyy-MM-dd or natural text like '28 Dec 2026'. Use trip=<id or name> to target a trip when multiple exist. Use for 'Goa trip plan banao', 'packing list bana do', 'itinerary me add karo', 'trip ka reminder laga do'.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("trips", "add_trip", "update_trip", "delete_trip", "trip", "itinerary", "add_item", "toggle_item", "remove_item", "packing", "suggest_packing", "add_packing", "toggle_packed", "remove_packing", "remind", "status")))
                    .put("trip", prop("STRING", "Trip id or name (for add_trip it can be the trip name)"))
                    .put("name", prop("STRING", "Trip name, or packing item name for add_packing"))
                    .put("destination", prop("STRING", "Destination city/place"))
                    .put("start_date", prop("STRING", "Trip start date (aliases: start, from)"))
                    .put("end_date", prop("STRING", "Trip end date (aliases: end, to)"))
                    .put("budget", prop("NUMBER", "Trip budget amount"))
                    .put("currency", prop("STRING", "Currency code, default INR"))
                    .put("notes", prop("STRING", "Trip or itinerary item notes"))
                    .put("day", prop("INTEGER", "Itinerary day number (1 = first day)"))
                    .put("date", prop("STRING", "Itinerary item date, alternative to day"))
                    .put("time", prop("STRING", "Itinerary item time like 09:00"))
                    .put("title", prop("STRING", "Itinerary item title/activity"))
                    .put("location", prop("STRING", "Itinerary item location"))
                    .put("cost", prop("NUMBER", "Itinerary item cost"))
                    .put("item_id", prop("STRING", "Itinerary or packing item id for toggle/remove"))
                    .put("qty", prop("INTEGER", "Packing item quantity, default 1"))
                    .put("category", prop("STRING", "Packing category: documents, electronics, clothing, toiletries, health or misc"))
                    .put("travel_type", prop("STRING", "Optional trip style for packing suggestions like beach, mountain, business, international, winter"))
                    .put("apply", prop("BOOLEAN", "For suggest_packing: add suggestions to packing list, default true"))
                    .put("days_before", prop("INTEGER", "For remind: days before start date, 0-30, default 1"))
                    .put("hour", prop("INTEGER", "For remind: hour of day 0-23, default 9"))
                    .put("limit", prop("INTEGER", "Max trips to list, default 20"))
            )
        )
        .put(
            function(
                "relationship",
                "Personal relationship CRM (on-device): add, update, delete, list, show people; log interactions (call, meeting, chat, gift, outing, note) and track last contact; set follow-up dates with Nova Reminders alarm; track promises (open/done, due dates) and gift ideas (idea/bought/given); search, due (follow-ups and promises due), birthdays (upcoming), remind, clear (needs confirm=true), status. Use for 'Rahul ki birthday yaad dilana', 'usne promise kiya tha woh yaad rakho', 'mummy ke liye gift idea save karo', 'kisse milna hai follow-up batao'.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("add", "update", "delete", "list", "show", "log", "follow_up", "promise_add", "promise_done", "promise_remove", "promises", "gift_add", "gift_status", "gift_remove", "gifts", "due", "birthdays", "remind", "clear", "status")))
                    .put("person", prop("STRING", "Person name, id (p...) or unique partial name; can be omitted when only one person exists"))
                    .put("name", prop("STRING", "Person name for add; alternative person lookup for other actions"))
                    .put("relation", prop("STRING", "Relationship like Dost, Bhai, Mummy, Colleague"))
                    .put("phone", prop("STRING", "Phone number (optional)"))
                    .put("birthday", prop("STRING", "Birthday as DD-MM, '15 Aug' or 1995-08-15 (optional)"))
                    .put("notes", prop("STRING", "Person notes or extra details"))
                    .put("tags", prop("STRING", "Comma separated tags like family, college, work"))
                    .put("date", prop("STRING", "Date for follow_up or log: today, tomorrow, +7, 2026-12-30 or 30 Dec 2026"))
                    .put("follow_up", prop("STRING", "Follow-up date (alias of date for follow_up action)"))
                    .put("kind", prop("STRING", "Interaction kind for log: note, call, meeting, chat, gift, outing"))
                    .put("note", prop("STRING", "Interaction note/details for log"))
                    .put("text", prop("STRING", "Promise text for promise_add"))
                    .put("due", prop("STRING", "Due date for promise_add (optional, natural date)"))
                    .put("promise_id", prop("STRING", "Promise id (q...) for promise_done or promise_remove"))
                    .put("filter", prop("STRING", "For promises: open, done or all", listOf("open", "done", "all")))
                    .put("idea", prop("STRING", "Gift idea for gift_add"))
                    .put("occasion", prop("STRING", "Gift occasion like Birthday, Anniversary (optional)"))
                    .put("gift_id", prop("STRING", "Gift id (g...) for gift_status or gift_remove"))
                    .put("status", prop("STRING", "Gift status for gift_status: idea, bought or given", listOf("idea", "bought", "given")))
                    .put("query", prop("STRING", "Search query for list"))
                    .put("days", prop("INTEGER", "Lookahead days for due (default 7) or birthdays (default 30)"))
                    .put("limit", prop("INTEGER", "Max items to list, default 20"))
                    .put("confirm", prop("BOOLEAN", "Must be true for clear")),
                listOf("action")
            )
        )
        .put(
            function(
                "media_cast",
                "Control DLNA/UPnP TVs, speakers and media renderers on the local Wi-Fi (no cloud). Actions: discover (SSDP scan on local network), list (saved devices), play (cast an http/https media URL: url, optional device name/index/id), pause, stop, status (transport state, volume, mute), volume (level 0-100), mute (on/off), seek (to HH:MM:SS), clear (needs confirm=true). Devices must support AVTransport/RenderingControl. Use for 'TV par ye video chalao', 'volume 30 karo', 'TV pause karo', 'kaun se DLNA devices hain'.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("discover", "list", "play", "pause", "stop", "status", "volume", "mute", "seek", "clear")))
                    .put("device", prop("STRING", "Device name, list index or id (optional if only one device is saved)"))
                    .put("url", prop("STRING", "For play: http/https media URL to cast"))
                    .put("level", prop("INTEGER", "For volume: level 0-100"))
                    .put("mute", prop("STRING", "For mute: on or off", listOf("on", "off")))
                    .put("to", prop("STRING", "For seek: target position HH:MM:SS"))
                    .put("timeout", prop("INTEGER", "Discovery timeout in ms, 1200-8000, default 2500"))
                    .put("confirm", prop("BOOLEAN", "Must be true for clear"))
            )
        )
        .put(
            function(
                "plugin_store",
                "Curated plugin store for Nova: browse and install extra HTTP tools and remote MCP servers that instantly become Nova tools. Bundled catalog has no-key HTTP APIs (weather, crypto price, FX rates, Wikipedia, dictionary, IP geo, holidays, books, GitHub user) plus MCP servers (DeepWiki, Context7, Microsoft Learn). Actions: list (optional category/query), search, categories, info (id), install (id), installed, uninstall (name or id), export, import (data=JSON or url=https://...json), status. Use for 'naya tool install karo', 'plugin store dikhao', 'weather tool add karo', 'MCP server add karo', 'mere plugins export karo'.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("list", "search", "categories", "info", "install", "installed", "uninstall", "export", "import", "status")))
                    .put("id", prop("STRING", "Plugin id for info or install, e.g. weather or mcp_deepwiki"))
                    .put("category", prop("STRING", "Filter: http, mcp, weather, finance, reference, dev, knowledge"))
                    .put("query", prop("STRING", "Search text for list/search"))
                    .put("name", prop("STRING", "Installed tool or server name for uninstall"))
                    .put("data", prop("STRING", "JSON to import: {\"tools\":[...],\"servers\":[...]}"))
                    .put("url", prop("STRING", "URL of a JSON file to import"))
                    .put("limit", prop("INTEGER", "Max catalog items to show, default 30"))
            )
        )
        .put(
            function(
                "medication",
                "Medicine reminders and adherence tracker (on-device). Uses Nova Routines to fire a daily notification at each scheduled dose time. Actions: add (name, dose, times like '08:00,20:00' or '8am, 8pm', optional notes), list, today (today's doses with taken/skip/pending), taken (mark dose taken; optional time, otherwise closest pending), skip, remove, log (history), adherence (stats), status, clear (needs confirm=true). Use for 'dawai ka reminder laga do 8 baje subah aur 8 baje raat', 'aaj ki medicine liya kya', 'metformin le liya mark karo', 'medicine adherence batao'.",
                JSONObject()
                    .put("action", prop("STRING", "Action to run", listOf("add", "list", "today", "taken", "skip", "remove", "log", "adherence", "status", "clear")))
                    .put("name", prop("STRING", "Medicine name or med id for taken/skip/remove"))
                    .put("dose", prop("STRING", "Dose amount like '1 tablet' or '500mg', default '1 dose'"))
                    .put("times", prop("STRING", "Comma separated dose times like 08:00,20:00 or 8am, 8pm"))
                    .put("time", prop("STRING", "Specific scheduled time for taken/skip (optional, picks closest pending)"))
                    .put("notes", prop("STRING", "Notes like before food / after food"))
                    .put("days", prop("INTEGER", "For adherence/log: lookback days, default 7"))
                    .put("limit", prop("INTEGER", "Max items to list, default 20"))
                    .put("confirm", prop("BOOLEAN", "Must be true for clear"))
            )
        )

    fun declarations(): JSONArray {
        val all = builtinDeclarations()
        all.put(
            function(
                "generate_image",
                "Generate or edit an image from a text prompt and save it to Pictures/Nova. Uses Gemini image generation when available and Pollinations as fallback.",
                JSONObject()
                    .put("prompt", prop("STRING", "Detailed description of the image to generate"))
                    .put("aspect", prop("STRING", "Aspect ratio: square, landscape, portrait or wide", listOf("square", "landscape", "portrait", "wide")))
                    .put("style", prop("STRING", "Optional style hint, for example photo, anime, watercolor, 3d"))
                    .put("fallback", prop("BOOLEAN", "Use Pollinations fallback if Gemini fails, default true")),
                listOf("prompt")
            )
        )
        CustomTools.appendDeclarations(all)
        return all
    }

    fun declarationsFor(query: String?): JSONArray {
        val all = declarations()
        val ultron = UltronSuite.isUltronMode()
        val wanted = ToolSelector.select(query)
        val out = JSONArray()
        for (i in 0 until all.length()) {
            val decl = all.optJSONObject(i) ?: continue
            val name = decl.optString("name", "")
            if (ultron) {
                if (UltronSuite.isPowerTool(name)) out.put(decl)
            } else if (name in wanted || ToolSelector.isDynamic(name)) {
                out.put(decl)
            }
        }
        return if (out.length() > 0) out else all
    }

    private fun prop(type: String, description: String, enumValues: List<String>? = null): JSONObject {
        val o = JSONObject().put("type", type).put("description", description)
        if (enumValues != null) {
            val arr = JSONArray()
            enumValues.forEach { arr.put(it) }
            o.put("enum", arr)
        }
        if (type == "ARRAY") o.put("items", JSONObject().put("type", "STRING"))
        return o
    }

    private fun arrayOfObjectsProp(
        description: String,
        itemProps: JSONObject,
        required: List<String> = emptyList()
    ): JSONObject {
        val items = JSONObject().put("type", "OBJECT").put("properties", itemProps)
        if (required.isNotEmpty()) {
            val req = JSONArray()
            required.forEach { req.put(it) }
            items.put("required", req)
        }
        return JSONObject().put("type", "ARRAY").put("description", description).put("items", items)
    }

    private fun function(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String> = emptyList()
    ): JSONObject {
        val params = JSONObject().put("type", "OBJECT").put("properties", properties)
        if (required.isNotEmpty()) {
            val arr = JSONArray()
            required.forEach { arr.put(it) }
            params.put("required", arr)
        }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", params)
    }
}

object ToolRunner {

    private const val ACCESSIBILITY_OFF =
        "Accessibility service is off. Ask the user to enable Nova in Settings > Accessibility."

    private const val WRITE_SETTINGS_OFF =
        "Modify system settings permission is off. Ask the user to enable Modify system settings for Nova in the settings screen that just opened, then try again."

    private const val CONTACTS_OFF =
        "Contacts permission is off. Ask the user to allow Contacts permission on the prompt that just opened, then try again."

    private const val CALL_OFF =
        "Call permission is off. Ask the user to allow Phone permission on the prompt that just opened, then try again."

    private const val SMS_OFF =
        "SMS permission is off. Ask the user to allow SMS permission on the prompt that just opened, then try again."

    private const val NOTIFICATION_ACCESS_OFF =
        "Notification access is off. Ask the user to enable Nova in Notification access in the settings screen that just opened, then try again."

    private const val DND_ACCESS_OFF =
        "Do Not Disturb access is off. Ask the user to enable Nova in Do Not Disturb access in the settings screen that just opened, then try again."

    private const val BRIGHTNESS_MAX = 255
    private const val BRIGHTNESS_STEP = 26

    private val ASYNC_TOOLS = setOf(
        "get_weather", "screen_vision", "translate_screen",
        "translate_text", "get_news", "daily_briefing", "morning_briefing", "routine", "night_review", "weekly_review", "device_health", "expense_agent", "bill_agent", "health_agent", "relationship_agent", "notification_triage",
        "notification_intelligence", "smart_reply", "email_agent", "call_screening", "telegram_discord", "voice_note_transcribe",
        "web_fetch", "live_rates", "qr_code", "camera_vision", "live_screen", "whiteboard", "document_studio",
        "agent_task", "agent_control", "swarm", "council", "web_search", "wait",
        "termux_check", "termux_run", "build_apk", "opencode",
        "location", "scan_qr", "screen_time", "send_whatsapp",
        "send_whatsapp_file", "whatsapp_call", "whatsapp_read",
        "read_file", "list_files", "email", "health_data", "expenses",
        "pc_control", "smart_home", "memory_sync", "auto_reply", "birthdays",
        "habits", "doc_scan", "voice_guardian", "generate_image", "memory",
        "clipboard_ai", "macro_recorder", "file_manager", "pdf_image_toolkit",
        "screenshot_ai", "share_inbox", "permission_audit", "phishing_scan", "secure_vault",
        "deep_research", "price_tracker", "page_monitor", "rss_digest",
        "summarize_link", "doc_chat",
        "security_recon", "github", "visual_memory", "study", "portfolio", "travel",
        "relationship", "media_cast", "plugin_store", "medication",
        "pilot", "mission"
    )
    private val worker: ExecutorService = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var torchOn = false

    fun isAsync(name: String): Boolean = name in ASYNC_TOOLS || CustomTools.isDynamicName(name)

    fun executeAsync(
        context: Context,
        name: String,
        args: JSONObject,
        callback: (JSONObject) -> Unit
    ) {
        UltronTaskAnimator.triggerTool(name, args)
        val appContext = context.applicationContext
        VoiceGuardian.gateTool(appContext, name)?.let { blocked ->
            mainHandler.post { callback(blocked) }
            return
        }
        UltronSuite.deny(appContext, name)?.let { denied ->
            mainHandler.post { callback(denied) }
            return
        }
        if (name == "generate_image") {
            worker.execute {
                val result = ImageGenTool.generate(appContext, args)
                mainHandler.post { callback(result) }
            }
            return
        }
        if (CustomTools.isDynamicName(name)) {
            worker.execute {
                val result = CustomTools.execute(appContext, name, args)
                mainHandler.post { callback(result) }
            }
            return
        }
        when (name) {
            "get_weather" -> worker.execute {
                val result = WeatherTool.current(args.optString("city").trim())
                mainHandler.post { callback(result) }
            }
            "screen_vision" -> ScreenVision.analyze(
                appContext,
                args.optString("question").trim()
            ) { result -> mainHandler.post { callback(result) } }
            "translate_screen" -> ScreenVision.translate(
                appContext,
                args.optString("language").trim()
            ) { result -> mainHandler.post { callback(result) } }
            "translate_text" -> worker.execute {
                val result = NovaExtras.translate(
                    args.optString("text"),
                    args.optString("language").ifBlank { "Hindi" }
                )
                mainHandler.post { callback(result) }
            }
            "get_news" -> worker.execute {
                val result = NovaExtras.news(
                    args.optString("query").trim(),
                    args.optInt("count", 6),
                    args.optString("language").ifBlank { "english" }
                )
                mainHandler.post { callback(result) }
            }
            "daily_briefing" -> worker.execute {
                val result = NovaExtras.dailyBriefing(appContext, args.optString("city").trim())
                mainHandler.post { callback(result) }
            }
            "morning_briefing" -> worker.execute {
                val result = Briefing.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "routine" -> worker.execute {
                val result = Routine.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "night_review" -> worker.execute {
                val result = NightReview.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "weekly_review" -> worker.execute {
                val result = WeeklyReview.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "device_health" -> worker.execute {
                val result = DeviceHealth.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "expense_agent" -> worker.execute {
                val result = ExpenseAgent.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "bill_agent" -> worker.execute {
                val result = BillAgent.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "health_agent" -> worker.execute {
                val result = HealthAgent.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "relationship_agent" -> worker.execute {
                val result = RelationshipAgent.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "notification_triage" -> worker.execute {
                val result = NotificationTriage.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "notification_intelligence" -> worker.execute {
                val result = NotificationIntelligence.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "smart_reply" -> worker.execute {
                val result = SmartReply.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "email_agent" -> worker.execute {
                val result = EmailAgent.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "call_screening" -> worker.execute {
                val result = CallScreeningTool.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "telegram_discord" -> worker.execute {
                val result = TelegramDiscordTool.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "voice_note_transcribe" -> worker.execute {
                val result = VoiceNoteTranscriber.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "memory" -> worker.execute {
                val result = EmotionTools.memory(appContext, args)
                mainHandler.post { callback(result) }
            }
            "web_fetch" -> worker.execute {
                val result = WebFetchTool.fetch(
                    args.optString("url"),
                    args.optString("query"),
                    args.optInt("max_chars", 4000)
                )
                mainHandler.post { callback(result) }
            }
            "live_rates" -> worker.execute {
                val result = LiveRatesTool.run(args)
                mainHandler.post { callback(result) }
            }
            "qr_code" -> worker.execute {
                val result = QrTool.generate(appContext, args)
                mainHandler.post { callback(result) }
            }
            "agent_task" -> worker.execute {
                val result = AgentTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "agent_control" -> worker.execute {
                val result = AgentEngine.control(appContext, args)
                mainHandler.post { callback(result) }
            }
            "swarm" -> worker.execute {
                val result = SwarmTool.run(
                    appContext,
                    Prefs.apiKey(appContext),
                    args.optString("task"),
                    args.optInt("agents", 3),
                    args.optString("focus")
                )
                mainHandler.post { callback(result) }
            }
            "council" -> worker.execute {
                val result = CouncilTool.run(
                    appContext,
                    Prefs.apiKey(appContext),
                    args.optString("task"),
                    args.optInt("agents", 3),
                    args.optString("focus")
                )
                mainHandler.post { callback(result) }
            }
            "web_search" -> worker.execute {
                val result = AbilityTools.webSearch(
                    args.optString("query"),
                    args.optInt("count", 6)
                )
                mainHandler.post { callback(result) }
            }
            "wait" -> worker.execute {
                val result = AbilityTools.waitSeconds(args.optInt("seconds", 3))
                mainHandler.post { callback(result) }
            }
            "permission_audit", "phishing_scan" -> worker.execute {
                val result = SecurityTools.command(appContext, name, args)
                mainHandler.post { callback(result) }
            }
            "secure_vault" -> worker.execute {
                val result = VaultTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "termux_check" -> worker.execute {
                val result = TermuxTool.check(appContext)
                mainHandler.post { callback(result) }
            }
            "termux_run" -> worker.execute {
                val result = TermuxTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "build_apk" -> worker.execute {
                val result = TermuxTool.buildApk(appContext, args)
                mainHandler.post { callback(result) }
            }
            "opencode" -> worker.execute {
                val result = TermuxTool.opencode(appContext, args)
                mainHandler.post { callback(result) }
            }
            "location" -> worker.execute {
                val result = LocationTool.current(appContext, args)
                mainHandler.post { callback(result) }
            }
            "scan_qr" -> QrScanTool.scan(appContext, args) { result ->
                mainHandler.post { callback(result) }
            }
            "screen_time" -> worker.execute {
                val result = ScreenTimeTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "send_whatsapp" -> worker.execute {
                val result = WhatsAppTool.send(appContext, args)
                mainHandler.post { callback(result) }
            }
            "send_whatsapp_file" -> worker.execute {
                val result = WhatsAppTool.sendFile(appContext, args)
                mainHandler.post { callback(result) }
            }
            "whatsapp_call" -> worker.execute {
                val result = WhatsAppTool.call(appContext, args)
                mainHandler.post { callback(result) }
            }
            "whatsapp_read" -> worker.execute {
                val result = WhatsAppTool.read(appContext, args)
                mainHandler.post { callback(result) }
            }
            "live_screen" -> worker.execute {
                val action = args.optString("action").trim().lowercase().ifEmpty { "start" }
                val result = when (action) {
                    "stop" -> LiveScreenShare.stop(appContext)
                    "status" -> LiveScreenShare.statusJson()
                    else -> fail("Live screen share only works during a live voice session. Start a live voice call and say 'screen share karo'.")
                }
                mainHandler.post { callback(result) }
            }
            "whiteboard" -> worker.execute {
                val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "teach" }
                val result = if (action == "stop" || action == "close") {
                    WhiteboardShare.stop()
                } else {
                    val title = args.optString("title").trim().ifEmpty { args.optString("topic").trim() }
                    val lesson = WhiteboardCore.parseLesson(title, args.opt("steps"), args.optString("script"))
                    if (lesson.steps.isEmpty()) {
                        fail("Whiteboard lesson ke liye steps do: har step me title, 2-4 short bullets, speech aur optional draw hints (flow: A -> B -> C, box: label, circle: label, arrow: label), ya script text do.")
                    } else {
                        var cardsAdded = 0
                        if (args.optBoolean("save_cards", false)) {
                            cardsAdded = StudyTool.addWhiteboardCards(
                                appContext,
                                lesson.title,
                                WhiteboardCore.flashcards(lesson)
                            )
                        }
                        WhiteboardShare.start(appContext, lesson, args.optBoolean("narrate", true), cardsAdded)
                    }
                }
                mainHandler.post { callback(result) }
            }
            "document_studio" -> worker.execute {
                val result = DocumentStudioTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "camera_vision" -> {
                val mode = args.optString("mode").trim().lowercase().ifEmpty { "look" }
                if (mode == "start" || mode == "stop") {
                    mainHandler.post {
                        callback(fail("Live camera mode only works during a live voice session."))
                    }
                } else {
                    val front = args.optString("camera").trim().lowercase() == "front"
                    CameraVision.look(
                        appContext,
                        args.optString("question"),
                        front
                    ) { result -> mainHandler.post { callback(result) } }
                }
            }
            "read_file" -> worker.execute {
                val result = FileDocTool.readFile(appContext, args)
                mainHandler.post { callback(result) }
            }
            "list_files" -> worker.execute {
                val result = FileDocTool.listFiles(appContext, args)
                mainHandler.post { callback(result) }
            }
            "email" -> worker.execute {
                val result = EmailTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "health_data" -> worker.execute {
                val result = HealthTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "expenses" -> worker.execute {
                val result = ExpenseTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "pc_control" -> worker.execute {
                val result = PcControlTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "smart_home" -> worker.execute {
                val result = SmartHomeTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "memory_sync" -> worker.execute {
                val result = MemorySyncTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "auto_reply" -> worker.execute {
                val result = AutoReplyTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "birthdays" -> worker.execute {
                val result = BirthdayTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "habits" -> worker.execute {
                val result = HabitTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "doc_scan" -> worker.execute {
                val result = DocScanTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "voice_guardian" -> worker.execute {
                val result = VoiceGuardian.tool(appContext, args)
                mainHandler.post { callback(result) }
            }
            "clipboard_ai" -> worker.execute {
                val result = ClipboardAiTool.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "macro_recorder" -> worker.execute {
                val result = MacroTool.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "file_manager" -> worker.execute {
                val result = FileManagerTool.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "pdf_image_toolkit" -> worker.execute {
                val result = PdfImageToolkit.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "screenshot_ai" -> ScreenshotAi.command(appContext, args) { result ->
                mainHandler.post { callback(result) }
            }
            "share_inbox" -> worker.execute {
                val result = ShareInbox.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "deep_research", "price_tracker", "page_monitor", "rss_digest",
            "summarize_link", "doc_chat" -> worker.execute {
                val result = WebResearchTools.command(appContext, name, args)
                mainHandler.post { callback(result) }
            }
            "security_recon" -> worker.execute {
                val result = SecurityReconTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "github" -> worker.execute {
                val result = GitHubTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "visual_memory" -> worker.execute {
                val result = VisualMemoryTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "study" -> worker.execute {
                val result = StudyTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "portfolio" -> worker.execute {
                val result = PortfolioTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "travel" -> worker.execute {
                val result = TravelTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "relationship" -> worker.execute {
                val result = RelationshipTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "media_cast" -> worker.execute {
                val result = CastTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "plugin_store" -> worker.execute {
                val result = PluginStoreTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "medication" -> worker.execute {
                val result = MedicationTool.run(appContext, args)
                mainHandler.post { callback(result) }
            }
            "pilot" -> worker.execute {
                val result = UltronPilot.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            "mission" -> worker.execute {
                val result = UltronMission.command(appContext, args)
                mainHandler.post { callback(result) }
            }
            else -> mainHandler.post { callback(execute(appContext, name, args)) }
        }
    }

    fun execute(context: Context, name: String, args: JSONObject): JSONObject {
        UltronTaskAnimator.triggerTool(name, args)
        VoiceGuardian.gateTool(context, name)?.let { return it }
        UltronSuite.deny(context, name)?.let { return it }
        return try {
        when (name) {
            "open_app" -> openApp(context, args)
            "open_site" -> openSite(context, args)
            "set_reminder" -> setReminder(context, args)
            "set_alarm" -> setAlarm(context, args)
            "set_timer" -> setTimer(context, args)
            "call_contact" -> callContact(context, args)
            "send_sms" -> sendSms(context, args)
            "read_notifications" -> readNotifications(context, args)
            "reply_notification" -> replyNotification(context, args)
            "navigate" -> navigate(context, args)
            "play_media" -> playMedia(context, args)
            "save_note" -> saveNote(context, args)
            "list_notes" -> listNotes(context, args)
            "delete_note" -> deleteNote(context, args)
            "get_weather" -> WeatherTool.current(args.optString("city").trim())
            "translate_text" -> NovaExtras.translate(
                args.optString("text"),
                args.optString("language").ifBlank { "Hindi" }
            )
            "get_news" -> NovaExtras.news(
                args.optString("query").trim(),
                args.optInt("count", 6),
                args.optString("language").ifBlank { "english" }
            )
            "daily_briefing" -> NovaExtras.dailyBriefing(context, args.optString("city").trim())
            "morning_briefing" -> Briefing.command(context, args)
            "routine" -> Routine.command(context, args)
            "night_review" -> NightReview.command(context, args)
            "weekly_review" -> WeeklyReview.command(context, args)
            "device_health" -> DeviceHealth.command(context, args)
            "expense_agent" -> ExpenseAgent.command(context, args)
            "bill_agent" -> BillAgent.command(context, args)
            "health_agent" -> HealthAgent.command(context, args)
            "relationship_agent" -> RelationshipAgent.command(context, args)
            "notification_triage" -> NotificationTriage.command(context, args)
            "notification_intelligence" -> NotificationIntelligence.command(context, args)
            "call_screening" -> CallScreeningTool.command(context, args)
            "telegram_discord" -> TelegramDiscordTool.command(context, args)
            "convert_units" -> NovaExtras.convertUnits(
                args.optDouble("value", Double.NaN),
                args.optString("from"),
                args.optString("to")
            )
            "web_fetch" -> WebFetchTool.fetch(
                args.optString("url"),
                args.optString("query"),
                args.optInt("max_chars", 4000)
            )
            "live_rates" -> LiveRatesTool.run(args)
            "calendar" -> CalendarTool.run(context, args)
            "qr_code" -> QrTool.generate(context, args)
            "camera_vision" -> fail("camera_vision must be called asynchronously")
            "live_screen" -> fail("live_screen must be called asynchronously")
            "whiteboard" -> fail("whiteboard must be called asynchronously")
            "document_studio" -> fail("document_studio must be called asynchronously")
            "agent_task" -> fail("agent_task must be called asynchronously")
            "swarm" -> fail("swarm must be called asynchronously")
            "council" -> fail("council must be called asynchronously")
            "agent_control" -> fail("agent_control must be called asynchronously")
            "schedule_agent" -> Proactive.schedule(context, args)
            "trigger_agent" -> Proactive.trigger(context, args)
            "web_search" -> fail("web_search must be called asynchronously")
            "wait" -> fail("wait must be called asynchronously")
            "clipboard" -> AbilityTools.clipboard(
                context,
                args.optString("action"),
                args.optString("text")
            )
            "share_text" -> AbilityTools.shareText(context, args.optString("text"))
            "list_apps" -> AbilityTools.listApps(context)
            "permission_audit" -> fail("permission_audit must be called asynchronously")
            "phishing_scan" -> fail("phishing_scan must be called asynchronously")
            "secure_vault" -> fail("secure_vault must be called asynchronously")
            "termux_job" -> TermuxTool.jobStatus(context, args)
            "termux_check" -> fail("termux_check must be called asynchronously")
            "termux_run" -> fail("termux_run must be called asynchronously")
            "build_apk" -> fail("build_apk must be called asynchronously")
            "opencode" -> fail("opencode must be called asynchronously")
            "location" -> fail("location must be called asynchronously")
            "scan_qr" -> fail("scan_qr must be called asynchronously")
            "screen_time" -> fail("screen_time must be called asynchronously")
            "send_whatsapp" -> fail("send_whatsapp must be called asynchronously")
            "send_whatsapp_file" -> fail("send_whatsapp_file must be called asynchronously")
            "whatsapp_call" -> fail("whatsapp_call must be called asynchronously")
            "whatsapp_read" -> fail("whatsapp_read must be called asynchronously")
            "read_file" -> fail("read_file must be called asynchronously")
            "list_files" -> fail("list_files must be called asynchronously")
            "email" -> fail("email must be called asynchronously")
            "smart_reply" -> fail("smart_reply must be called asynchronously")
            "email_agent" -> fail("email_agent must be called asynchronously")
            "voice_note_transcribe" -> fail("voice_note_transcribe must be called asynchronously")
            "health_data" -> fail("health_data must be called asynchronously")
            "expenses" -> fail("expenses must be called asynchronously")
            "pc_control" -> fail("pc_control must be called asynchronously")
            "smart_home" -> fail("smart_home must be called asynchronously")
            "memory_sync" -> fail("memory_sync must be called asynchronously")
            "auto_reply" -> fail("auto_reply must be called asynchronously")
            "birthdays" -> fail("birthdays must be called asynchronously")
            "habits" -> fail("habits must be called asynchronously")
            "doc_scan" -> fail("doc_scan must be called asynchronously")
            "voice_guardian" -> fail("voice_guardian must be called asynchronously")
            "screen_recorder" -> ScreenRecorder.command(context, args)
            "focus_automation" -> FocusAutomation.command(context, args)
            "floating_bubble" -> FloatingBubble.command(context, args)
            "clipboard_ai" -> fail("clipboard_ai must be called asynchronously")
            "macro_recorder" -> fail("macro_recorder must be called asynchronously")
            "file_manager" -> fail("file_manager must be called asynchronously")
            "pdf_image_toolkit" -> fail("pdf_image_toolkit must be called asynchronously")
            "screenshot_ai" -> fail("screenshot_ai must be called asynchronously")
            "share_inbox" -> fail("share_inbox must be called asynchronously")
            "deep_research", "price_tracker", "page_monitor", "rss_digest",
            "summarize_link", "doc_chat" -> fail("$name must be called asynchronously")
            "security_recon", "github", "visual_memory", "study", "portfolio", "travel",
            "relationship", "media_cast", "plugin_store", "medication" ->
                fail("$name must be called asynchronously")
            "read_sms" -> SmsTool.read(context, args)
            "contacts" -> ContactsTool.search(context, args)
            "add_contact" -> ContactsTool.add(context, args)
            "call_log" -> CallLogTool.read(context, args)
            "media_gallery" -> MediaGalleryTool.run(context, args)
            "alarms_manage" -> AlarmTool.run(context, args)
            "reminders_manage" -> ReminderTool.run(context, args)
            "volume_exact" -> VolumeTool.run(context, args)
            "mood" -> EmotionTools.mood(context, args)
            "persona" -> EmotionTools.persona(context, args)
            "memory" -> EmotionTools.memory(context, args)
            "app_shortcut" -> appShortcut(context, args)
            "set_brightness" -> setBrightness(context, args)
            "device_action" -> deviceAction(context, args)
            "tap" -> tap(args)
            "type_text" -> typeText(args)
            "swipe" -> swipe(args)
            "pilot" -> UltronPilot.command(context, args)
            "mission" -> fail("mission must be called asynchronously")
            "screen_text" -> screenText()
            "screenshot" -> screenshot()
            "device_info" -> deviceInfo(context, args)
            "generate_image" -> ImageGenTool.generate(context, args)
            else -> if (CustomTools.isDynamicName(name)) {
                CustomTools.execute(context, name, args)
            } else {
                fail("Unknown tool: $name")
            }
        }
        } catch (t: Throwable) {
            fail("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
        }
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needAccessibility(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", ACCESSIBILITY_OFF)
            .put("needs_accessibility", true)

    private fun needWriteSettings(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", WRITE_SETTINGS_OFF)
            .put("needs_write_settings", true)

    private fun needContactsPermission(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", CONTACTS_OFF)
            .put("needs_contacts_permission", true)

    private fun needCallPermission(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", CALL_OFF)
            .put("needs_call_permission", true)

    private fun needSmsPermission(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", SMS_OFF)
            .put("needs_sms_permission", true)

    private fun needNotificationAccess(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", NOTIFICATION_ACCESS_OFF)
            .put("needs_notification_access", true)

    private fun needDndAccess(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", DND_ACCESS_OFF)
            .put("needs_dnd_access", true)

    private fun openApp(context: Context, args: JSONObject): JSONObject {
        val query = args.optString("app_name").trim()
        if (query.isEmpty()) return fail("app_name missing")
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = try {
            pm.queryIntentActivities(mainIntent, 0)
        } catch (_: Throwable) {
            emptyList()
        }
        if (resolved.isEmpty()) return fail("No launchable apps found")
        val q = query.lowercase()

        fun score(label: String, pkg: String): Int {
            val l = label.lowercase()
            val p = pkg.lowercase()
            return when {
                l == q -> 100
                p == q -> 95
                p.endsWith(".$q") -> 90
                l.startsWith(q) -> 80
                l.contains(q) -> 70
                p.contains(q) -> 60
                q.contains(l) && l.length >= 3 -> 50
                else -> 0
            }
        }

        var bestScore = 0
        var bestLabel = ""
        var bestInfo: android.content.pm.ResolveInfo? = null
        for (ri in resolved) {
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (_: Throwable) {
                ri.activityInfo.packageName
            }
            val s = score(label, ri.activityInfo.packageName)
            if (s > bestScore) {
                bestScore = s
                bestLabel = label
                bestInfo = ri
            }
        }
        val info = bestInfo ?: return fail("App not found: $query")
        val launch = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(
                ComponentName(
                    info.activityInfo.packageName,
                    info.activityInfo.name
                )
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        context.startActivity(launch)
        return ok("Opened $bestLabel")
    }

    private fun openSite(context: Context, args: JSONObject): JSONObject {
        val raw = args.optString("url").trim()
        if (raw.isEmpty()) return fail("url missing")
        val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ok("Opened $url")
    }

    private fun setReminder(context: Context, args: JSONObject): JSONObject {
        val message = args.optString("message").trim().ifEmpty { "Reminder" }
        val minutes = args.optDouble("minutes", Double.NaN)
        if (minutes.isNaN() || minutes <= 0) return fail("minutes must be a positive number")
        val triggerAt = System.currentTimeMillis() + (minutes * 60_000.0).toLong()
        val item = ReminderStore.add(context, message, triggerAt)
        if (!ReminderStore.schedule(context, item)) {
            ReminderStore.remove(context, item.id)
            return fail("Could not schedule the reminder")
        }
        val minutesLabel =
            if (minutes == minutes.toLong().toDouble()) minutes.toLong().toString() else minutes.toString()
        val out = ok("Reminder #${item.id} set in $minutesLabel minute(s): $message")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                out.put("notification_permission_needed", true)
                out.put(
                    "result",
                    "Reminder scheduled in $minutesLabel minute(s), but notification permission is not granted yet; user must allow notifications to see it."
                )
            }
        }
        return out
    }

    private fun deviceAction(context: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase()
        if (action.isEmpty()) return fail("action missing")
        if (action == "back" || action == "home" || action == "recents" || action == "notifications") {
            val svc = NovaAccessibilityService.instance ?: return needAccessibility()
            return if (svc.performGlobal(action)) ok("Did $action") else fail("Action failed: $action")
        }
        if (action == "screen_off") {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                return fail("Screen off needs Android 9 or newer")
            }
            val svc = NovaAccessibilityService.instance ?: return needAccessibility()
            return if (svc.performGlobal(action)) ok("Screen off") else fail("Action failed: $action")
        }
        return when (action) {
            "torch_on" -> setTorch(context, true)
            "torch_off" -> setTorch(context, false)
            "torch_toggle" -> setTorch(context, !torchOn)
            "volume_up" -> adjustVolume(context, AudioManager.ADJUST_RAISE)
            "volume_down" -> adjustVolume(context, AudioManager.ADJUST_LOWER)
            "mute" -> adjustVolume(context, AudioManager.ADJUST_MUTE)
            "unmute" -> adjustVolume(context, AudioManager.ADJUST_UNMUTE)
            "media_play" -> mediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
            "media_pause" -> mediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
            "media_next" -> mediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            "media_previous" -> mediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "brightness_up" -> stepBrightness(context, BRIGHTNESS_STEP)
            "brightness_down" -> stepBrightness(context, -BRIGHTNESS_STEP)
            "brightness_max" -> applyBrightness(context, BRIGHTNESS_MAX)
            "brightness_min" -> applyBrightness(context, (BRIGHTNESS_MAX * 5 / 100).coerceAtLeast(1))
            "auto_brightness_on" -> setAutoBrightness(context, true)
            "auto_brightness_off" -> setAutoBrightness(context, false)
            "dnd_on" -> setDnd(context, true)
            "dnd_off" -> setDnd(context, false)
            "internet_panel" -> openInternetPanel(context)
            "airplane_settings" -> openSettings(context, Settings.ACTION_AIRPLANE_MODE_SETTINGS, "Airplane mode settings")
            "screen_on" -> screenOn(context)
            "wifi_settings" -> openSettings(context, Settings.ACTION_WIFI_SETTINGS, "Wi-Fi settings")
            "bluetooth_settings" -> openSettings(context, Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth settings")
            "settings" -> openSettings(context, Settings.ACTION_SETTINGS, "Settings")
            else -> fail("Unknown device action: $action")
        }
    }

    private fun canWriteSettings(context: Context): Boolean = try {
        Settings.System.canWrite(context)
    } catch (_: Throwable) {
        false
    }

    private fun setBrightness(context: Context, args: JSONObject): JSONObject {
        if (!canWriteSettings(context)) return needWriteSettings()
        val percent = args.optDouble("percent", Double.NaN)
        if (percent.isNaN()) return fail("percent missing")
        val clamped = percent.coerceIn(0.0, 100.0)
        return applyBrightness(context, (clamped * BRIGHTNESS_MAX / 100.0).roundToInt())
    }

    private fun stepBrightness(context: Context, delta: Int): JSONObject {
        if (!canWriteSettings(context)) return needWriteSettings()
        val raw = try {
            Settings.System.getInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                BRIGHTNESS_MAX / 2
            )
        } catch (_: Throwable) {
            BRIGHTNESS_MAX / 2
        }
        return applyBrightness(context, raw + delta)
    }

    private fun applyBrightness(context: Context, raw: Int): JSONObject {
        if (!canWriteSettings(context)) return needWriteSettings()
        val value = raw.coerceIn(1, BRIGHTNESS_MAX)
        return try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val written = Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                value
            )
            if (!written) return fail("Could not change brightness")
            ok("Brightness set to ${brightnessPercent(value)}%")
        } catch (t: Throwable) {
            fail("Brightness failed: ${t.message}")
        }
    }

    private fun setAutoBrightness(context: Context, enabled: Boolean): JSONObject {
        if (!canWriteSettings(context)) return needWriteSettings()
        return try {
            val mode = if (enabled) {
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            } else {
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            }
            val written = Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                mode
            )
            if (written) {
                ok(if (enabled) "Auto brightness on" else "Auto brightness off")
            } else {
                fail("Could not change auto brightness")
            }
        } catch (t: Throwable) {
            fail("Auto brightness failed: ${t.message}")
        }
    }

    private fun brightnessPercent(raw: Int): Int =
        raw.coerceIn(0, BRIGHTNESS_MAX) * 100 / BRIGHTNESS_MAX

    private fun currentBrightnessPercent(context: Context): Int {
        val raw = try {
            Settings.System.getInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                -1
            )
        } catch (_: Throwable) {
            -1
        }
        return if (raw < 0) -1 else brightnessPercent(raw)
    }

    private fun autoBrightnessOn(context: Context): Boolean = try {
        Settings.System.getInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    } catch (_: Throwable) {
        false
    }

    @Suppress("DEPRECATION")
    private fun screenOn(context: Context): JSONObject {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return fail("Power service unavailable")
        if (pm.isInteractive) return ok("Screen is already on")
        return try {
            val lock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "Nova:screenOn"
            )
            lock.acquire(3000L)
            ok("Screen turned on")
        } catch (t: Throwable) {
            fail("Screen on failed: ${t.message}")
        }
    }

    private fun flashCameraId(context: Context): String? {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        return try {
            val ids = cm.cameraIdList
            ids.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: ids.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun setTorch(context: Context, on: Boolean): JSONObject {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return fail("Camera service unavailable")
        val id = flashCameraId(context) ?: return fail("No camera flash found")
        return try {
            cm.setTorchMode(id, on)
            torchOn = on
            ok(if (on) "Torch on" else "Torch off")
        } catch (t: Throwable) {
            fail("Torch failed: ${t.message}")
        }
    }

    private fun adjustVolume(context: Context, direction: Int): JSONObject {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        return ok("Volume updated")
    }

    private fun mediaKey(context: Context, keyCode: Int): JSONObject {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return ok("Media key sent")
    }

    private fun openSettings(context: Context, action: String, label: String): JSONObject {
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return ok("Opened $label")
    }

    private fun tap(args: JSONObject): JSONObject {
        val svc = NovaAccessibilityService.instance ?: return needAccessibility()
        val text = args.optString("text").trim()
        if (text.isNotEmpty()) {
            return if (svc.tapByText(text)) {
                ok("Tapped \"$text\"")
            } else {
                fail("Could not find \"$text\" on screen")
            }
        }
        if (!args.has("x") || !args.has("y")) return fail("Provide text or both x and y")
        val x = args.optDouble("x", Double.NaN)
        val y = args.optDouble("y", Double.NaN)
        if (x.isNaN() || y.isNaN()) return fail("Invalid x/y coordinates")
        return if (svc.tapAt(x.toFloat(), y.toFloat())) {
            ok("Tapped at ${x.toInt()}, ${y.toInt()}")
        } else {
            fail("Tap gesture failed")
        }
    }

    private fun typeText(args: JSONObject): JSONObject {
        val text = args.optString("text")
        if (text.isEmpty()) return fail("text missing")
        val svc = NovaAccessibilityService.instance ?: return needAccessibility()
        return if (svc.typeText(text)) ok("Typed text") else fail("No editable text field found on screen")
    }

    private fun swipe(args: JSONObject): JSONObject {
        val svc = NovaAccessibilityService.instance ?: return needAccessibility()
        val duration = args.optLong("duration_ms", 300L).coerceIn(80L, 5000L)
        val direction = args.optString("direction").trim().lowercase()
        if (direction.isNotEmpty()) {
            val size = svc.screenSize()
            val w = size.first.toFloat()
            val h = size.second.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val coords = when (direction) {
                "up" -> floatArrayOf(cx, h * 0.75f, cx, h * 0.30f)
                "down" -> floatArrayOf(cx, h * 0.30f, cx, h * 0.75f)
                "left" -> floatArrayOf(w * 0.80f, cy, w * 0.20f, cy)
                "right" -> floatArrayOf(w * 0.20f, cy, w * 0.80f, cy)
                else -> return fail("Unknown direction: $direction")
            }
            return if (svc.swipe(coords[0], coords[1], coords[2], coords[3], duration)) {
                ok("Swiped $direction")
            } else {
                fail("Swipe gesture failed")
            }
        }
        if (args.has("x1") && args.has("y1") && args.has("x2") && args.has("y2")) {
            val x1 = args.optDouble("x1", Double.NaN)
            val y1 = args.optDouble("y1", Double.NaN)
            val x2 = args.optDouble("x2", Double.NaN)
            val y2 = args.optDouble("y2", Double.NaN)
            if (x1.isNaN() || y1.isNaN() || x2.isNaN() || y2.isNaN()) {
                return fail("Invalid swipe coordinates")
            }
            return if (svc.swipe(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), duration)) {
                ok("Swiped")
            } else {
                fail("Swipe gesture failed")
            }
        }
        return fail("Provide direction or x1,y1,x2,y2")
    }

    private fun screenText(): JSONObject {
        val svc = NovaAccessibilityService.instance ?: return needAccessibility()
        val text = svc.screenText()
        return if (text.isBlank()) ok("Screen has no readable text") else ok(text)
    }

    private fun screenshot(): JSONObject {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return fail("Screenshot needs Android 9 or newer")
        }
        val svc = NovaAccessibilityService.instance ?: return needAccessibility()
        return if (svc.performGlobal("screenshot")) {
            ok("Screenshot taken and saved to gallery")
        } else {
            fail("Screenshot failed")
        }
    }

    private fun deviceInfo(context: Context, args: JSONObject): JSONObject {
        val type = args.optString("type").trim().lowercase().ifEmpty { "all" }
        val sections = when (type) {
            "battery", "storage", "network", "time", "device", "volume", "brightness" -> listOf(type)
            "all" -> listOf("battery", "storage", "network", "time", "device", "volume", "brightness")
            else -> return fail("Unknown info type: $type")
        }
        val out = JSONObject().put("ok", true)
        val parts = mutableListOf<String>()
        for (section in sections) {
            val text = when (section) {
                "battery" -> batteryInfo(context)
                "storage" -> storageInfo()
                "network" -> networkInfo(context)
                "time" -> timeInfo()
                "device" -> deviceBuildInfo()
                "volume" -> volumeInfo(context)
                "brightness" -> brightnessInfo(context)
                else -> null
            } ?: continue
            out.put(section, text)
            parts.add(text)
        }
        if (parts.isEmpty()) return fail("Could not read device info")
        return out.put("result", parts.joinToString(". "))
    }

    private fun batteryInfo(context: Context): String? {
        val intent = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        } ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        val pct = level * 100 / scale
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return "Battery $pct%, " + if (charging) "charging" else "not charging"
    }

    private fun storageInfo(): String? {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.blockCountLong * stat.blockSizeLong
            val free = stat.availableBlocksLong * stat.blockSizeLong
            "Storage ${formatGb(total - free)} used of ${formatGb(total)}, ${formatGb(free)} free"
        } catch (_: Throwable) {
            null
        }
    }

    private fun formatGb(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f GB", gb)
    }

    private fun networkInfo(context: Context): String? {
        val airplane = try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        } catch (_: Throwable) {
            false
        }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = try {
            cm?.getNetworkCapabilities(cm.activeNetwork)
        } catch (_: Throwable) {
            null
        }
        val net = when {
            caps == null -> "no network"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "connected"
        }
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val carrier = try {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            tm?.networkOperatorName?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
        val sb = StringBuilder()
        sb.append(if (online) "Online via $net" else "Not connected ($net)")
        if (airplane) sb.append(", airplane mode ON")
        if (!carrier.isNullOrBlank()) sb.append(", carrier $carrier")
        return sb.toString()
    }

    private fun timeInfo(): String? {
        return try {
            val now = Date()
            val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(now)
            val date = SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault()).format(now)
            "Time $time, $date"
        } catch (_: Throwable) {
            null
        }
    }

    private fun deviceBuildInfo(): String? {
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        return "Device $model, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
    }

    private fun volumeInfo(context: Context): String? {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val pct = if (max > 0) cur * 100 / max else 0
        val ringer = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        return "Media volume $pct%, ringer mode $ringer"
    }

    private fun brightnessInfo(context: Context): String? {
        val pct = currentBrightnessPercent(context)
        if (pct < 0) return null
        val mode = if (autoBrightnessOn(context)) "auto brightness on" else "auto brightness off"
        return "Screen brightness $pct%, $mode"
    }

    private fun hasPermission(context: Context, permission: String): Boolean = try {
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun setAlarm(context: Context, args: JSONObject): JSONObject {
        val hour = args.optDouble("hour", Double.NaN)
        val minute = args.optDouble("minute", Double.NaN)
        if (hour.isNaN() || minute.isNaN()) return fail("hour and minute are required")
        val h = hour.toInt()
        val m = minute.toInt()
        if (h !in 0..23 || m !in 0..59) return fail("hour must be 0-23 and minute 0-59")
        val label = args.optString("label").trim()
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h)
            .putExtra(AlarmClock.EXTRA_MINUTES, m)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        val time = formatClockTime(h, m)
        val message = if (label.isNotEmpty()) "Alarm set for $time ($label)" else "Alarm set for $time"
        return launchClockIntent(context, intent, message)
    }

    private fun setTimer(context: Context, args: JSONObject): JSONObject {
        val minutes = args.optDouble("minutes", 0.0).let { if (it.isNaN()) 0.0 else it }
        val seconds = args.optDouble("seconds", 0.0).let { if (it.isNaN()) 0.0 else it }
        if (minutes < 0 || seconds < 0) return fail("Timer length must be positive")
        val total = (minutes * 60.0 + seconds).roundToLong()
        if (total <= 0) return fail("minutes or seconds must be positive")
        if (total > 86_400L) return fail("Timer too long (max 24 hours)")
        val label = args.optString("label").trim()
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, total.toInt())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        return launchClockIntent(context, intent, "Timer started for ${formatDuration(total)}")
    }

    private fun launchClockIntent(context: Context, intent: Intent, success: String): JSONObject {
        val attempts = listOf(
            Intent(intent).putExtra(AlarmClock.EXTRA_SKIP_UI, true),
            Intent(intent)
        )
        var lastError: Throwable? = null
        for (attempt in attempts) {
            try {
                context.startActivity(attempt)
                return ok(success)
            } catch (t: Throwable) {
                lastError = t
            }
        }
        return fail("Clock app could not be opened: ${lastError?.message ?: "unknown"}")
    }

    private fun formatClockTime(hour: Int, minute: Int): String {
        val ampm = if (hour < 12) "AM" else "PM"
        val h12 = if (hour % 12 == 0) 12 else hour % 12
        return String.format(Locale.US, "%d:%02d %s", h12, minute, ampm)
    }

    private fun formatDuration(totalSeconds: Long): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        val parts = mutableListOf<String>()
        if (h > 0) parts.add("${h}h")
        if (m > 0) parts.add("${m}m")
        if (s > 0 || parts.isEmpty()) parts.add("${s}s")
        return parts.joinToString(" ")
    }

    private fun findContactNumber(context: Context, name: String): String? =
        ContactsTool.findNumber(context, name)

    private sealed class Resolved {
        data class Ok(val number: String, val who: String) : Resolved()
        data class Err(val result: JSONObject) : Resolved()
    }

    private fun resolveTarget(context: Context, args: JSONObject): Resolved {
        val name = args.optString("name").trim()
        val rawNumber = args.optString("number").trim()
        if (name.isEmpty() && rawNumber.isEmpty()) {
            return Resolved.Err(fail("Provide a contact name or phone number"))
        }
        if (rawNumber.isNotEmpty()) {
            return Resolved.Ok(rawNumber, name.ifEmpty { rawNumber })
        }
        if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) {
            return Resolved.Err(needContactsPermission())
        }
        val found = findContactNumber(context, name)
            ?: return Resolved.Err(fail("Contact not found: $name"))
        return Resolved.Ok(found, name)
    }

    private fun callContact(context: Context, args: JSONObject): JSONObject {
        val target = when (val resolved = resolveTarget(context, args)) {
            is Resolved.Err -> return resolved.result
            is Resolved.Ok -> resolved
        }
        if (!hasPermission(context, Manifest.permission.CALL_PHONE)) return needCallPermission()
        val intent = Intent(Intent.ACTION_CALL, Uri.fromParts("tel", target.number, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            ok("Calling ${target.who} at ${target.number}")
        } catch (t: Throwable) {
            fail("Call failed: ${t.message}")
        }
    }

    private fun sendSms(context: Context, args: JSONObject): JSONObject {
        val message = args.optString("message").trim()
        if (message.isEmpty()) return fail("message missing")
        val target = when (val resolved = resolveTarget(context, args)) {
            is Resolved.Err -> return resolved.result
            is Resolved.Ok -> resolved
        }
        if (!hasPermission(context, Manifest.permission.SEND_SMS)) return needSmsPermission()
        return try {
            val sms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            } ?: return fail("SMS service unavailable")
            val parts = sms.divideMessage(message)
            if (parts.size <= 1) {
                sms.sendTextMessage(target.number, null, message, null, null)
            } else {
                sms.sendMultipartTextMessage(target.number, null, parts, null, null)
            }
            ok("SMS sent to ${target.who}")
        } catch (t: Throwable) {
            fail("SMS failed: ${t.message}")
        }
    }

    private fun readNotifications(context: Context, args: JSONObject): JSONObject {
        if (!NovaNotificationListenerService.isEnabled(context)) return needNotificationAccess()
        val app = args.optString("app").trim()
        val keyword = args.optString("keyword").trim()
        val count = args.optDouble("count", 10.0).let {
            if (it.isNaN() || it <= 0.0) 10 else it.toInt().coerceIn(1, 30)
        }
        val all = NovaNotificationListenerService.snapshot()
        if (all.isEmpty()) return ok("No notifications right now")
        val matches = all.sortedByDescending { it.time }.filter { e ->
            val appOk = app.isEmpty() || e.app.contains(app, ignoreCase = true)
            val keywordOk = keyword.isEmpty() ||
                e.title.contains(keyword, ignoreCase = true) ||
                e.text.contains(keyword, ignoreCase = true)
            appOk && keywordOk
        }.take(count)
        if (matches.isEmpty()) {
            return ok("No matching notifications (${all.size} total)")
        }
        val text = matches.joinToString("\n") { e ->
            val body = listOf(e.title, e.text).filter { it.isNotBlank() }.joinToString(": ")
            "${e.app} — $body"
        }
        return ok(text)
    }

    private fun replyNotification(context: Context, args: JSONObject): JSONObject {
        if (!NovaNotificationListenerService.isEnabled(context)) return needNotificationAccess()
        val text = args.optString("text").trim()
        if (text.isEmpty()) return fail("reply text missing")
        val app = args.optString("app").trim()
        val sender = args.optString("sender").trim()
        val replyable = NovaNotificationListenerService.snapshot()
            .filter { it.hasReply }
            .sortedByDescending { it.time }
        if (replyable.isEmpty()) return fail("No replyable notifications found")
        val matches = replyable.filter { e ->
            val appOk = app.isEmpty() || e.app.contains(app, ignoreCase = true)
            val senderOk = sender.isEmpty() ||
                e.title.contains(sender, ignoreCase = true) ||
                e.text.contains(sender, ignoreCase = true)
            appOk && senderOk
        }
        if (matches.isEmpty()) {
            return fail("No replyable notification matched app=\"$app\" sender=\"$sender\"")
        }
        if (matches.size > 1 && sender.isEmpty()) {
            val names = matches.take(4).joinToString("; ") {
                "${it.app} — ${it.title.ifEmpty { it.text.take(30) }}"
            }
            return fail("Multiple replyable notifications found: $names. Ask which sender to reply to.")
        }
        val target = matches.first()
        return if (NovaNotificationListenerService.sendReply(context, target.key, text)) {
            ok("Replied to ${target.title.ifEmpty { target.app }}: $text")
        } else {
            fail("Could not send reply to ${target.title.ifEmpty { target.app }}")
        }
    }

    private fun isPackageInstalled(context: Context, pkg: String): Boolean = try {
        context.packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private fun navigate(context: Context, args: JSONObject): JSONObject {
        val destination = args.optString("destination").trim()
        if (destination.isEmpty()) return fail("destination missing")
        val mode = when (args.optString("mode").trim().lowercase()) {
            "walking", "walk" -> "w"
            "bicycling", "bicycle", "cycle" -> "b"
            "two_wheeler", "two-wheeler", "scooter", "motorcycle" -> "l"
            else -> "d"
        }
        val mapsPackage = "com.google.android.apps.maps"
        if (isPackageInstalled(context, mapsPackage)) {
            val uri = Uri.parse("google.navigation:q=${Uri.encode(destination)}&mode=$mode")
            val intent = Intent(Intent.ACTION_VIEW, uri)
                .setPackage(mapsPackage)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return ok("Starting navigation to $destination")
            } catch (_: Throwable) {
            }
        }
        val geo = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("geo:0,0?q=${Uri.encode(destination)}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(geo)
            ok("Opened maps for $destination")
        } catch (t: Throwable) {
            fail("No maps app available: ${t.message}")
        }
    }

    private fun playMedia(context: Context, args: JSONObject): JSONObject {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return fail("query missing")
        val app = args.optString("app").trim().lowercase().ifEmpty { "auto" }
        val youtube = "com.google.android.youtube"
        val spotify = "com.spotify.music"
        val youtubeInstalled = isPackageInstalled(context, youtube)
        val spotifyInstalled = isPackageInstalled(context, spotify)
        val wantSpotify = app == "spotify" ||
            (app == "auto" && !youtubeInstalled && spotifyInstalled)
        if (wantSpotify) {
            if (!spotifyInstalled) return fail("Spotify is not installed")
            val uri = Uri.parse("spotify:search:" + Uri.encode(query))
            val intent = Intent(Intent.ACTION_VIEW, uri)
                .setPackage(spotify)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent)
                ok("Opened Spotify search for $query")
            } catch (t: Throwable) {
                fail("Spotify failed: ${t.message}")
            }
        }
        val url = "https://www.youtube.com/results?search_query=" + Uri.encode(query)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (youtubeInstalled) intent.setPackage(youtube)
        return try {
            context.startActivity(intent)
            ok("Opened YouTube search for $query")
        } catch (t: Throwable) {
            fail("Could not open YouTube: ${t.message}")
        }
    }

    private fun saveNote(context: Context, args: JSONObject): JSONObject {
        val text = args.optString("text").trim()
        if (text.isEmpty()) return fail("text missing")
        val note = NoteStore.add(context, text)
        return ok("Note saved (#${note.id})")
    }

    private fun listNotes(context: Context, args: JSONObject): JSONObject {
        val query = args.optString("query").trim()
        val notes = NoteStore.search(context, query)
        if (notes.isEmpty()) {
            return ok(if (query.isEmpty()) "No notes saved yet" else "No notes matched \"$query\"")
        }
        val text = notes.take(15).joinToString("\n") { n ->
            val date = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(n.time))
            "#${n.id}: ${n.text} ($date)"
        }
        return ok(text)
    }

    private fun deleteNote(context: Context, args: JSONObject): JSONObject {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return fail("query missing")
        val notes = NoteStore.all(context)
        val numeric = query.toLongOrNull()
        val matches = if (numeric != null) {
            notes.filter { it.id == numeric }
        } else {
            notes.filter { it.text.contains(query, ignoreCase = true) }
        }
        if (matches.isEmpty()) return fail("No note matched: $query")
        if (matches.size > 1) {
            val preview = matches.take(4).joinToString("; ") { "#${it.id}: ${it.text.take(40)}" }
            return fail("Multiple notes matched: $preview. Ask which note to delete.")
        }
        val target = matches.first()
        return if (NoteStore.deleteById(context, target.id)) {
            ok("Note deleted: ${target.text.take(60)}")
        } else {
            fail("Could not delete note")
        }
    }

    private fun appShortcut(context: Context, args: JSONObject): JSONObject {
        val shortcut = args.optString("shortcut").trim().lowercase()
        val query = args.optString("query").trim()
        return when (shortcut) {
            "youtube_search" -> {
                if (query.isEmpty()) return fail("query missing")
                val url = "https://www.youtube.com/results?search_query=" + Uri.encode(query)
                openLink(context, url, "com.google.android.youtube", "Opened YouTube search for $query")
            }
            "playstore_search" -> {
                if (query.isEmpty()) return fail("query missing")
                val pkg = "com.android.vending"
                if (isPackageInstalled(context, pkg)) {
                    launch(
                        context,
                        Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(query)))
                            .setPackage(pkg),
                        "Opened Play Store search for $query"
                    )
                } else {
                    openLink(
                        context,
                        "https://play.google.com/store/search?q=" + Uri.encode(query),
                        null,
                        "Opened Play Store search for $query"
                    )
                }
            }
            "whatsapp_chat" -> whatsappChat(context, args)
            "gmail_compose" -> gmailCompose(context, args)
            "instagram_profile" -> {
                val user = query.trimStart('@').substringAfterLast('/').trim()
                if (user.isEmpty()) return fail("query (Instagram username) missing")
                openLink(
                    context,
                    "https://www.instagram.com/${Uri.encode(user)}/",
                    "com.instagram.android",
                    "Opened Instagram profile @$user"
                )
            }
            "maps_search" -> {
                if (query.isEmpty()) return fail("query missing")
                val maps = "com.google.android.apps.maps"
                if (isPackageInstalled(context, maps)) {
                    launch(
                        context,
                        Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query)))
                            .setPackage(maps),
                        "Opened Maps search for $query"
                    )
                } else {
                    openLink(
                        context,
                        "https://www.google.com/maps/search/?api=1&query=" + Uri.encode(query),
                        maps,
                        "Opened Maps search for $query"
                    )
                }
            }
            "web_search" -> {
                if (query.isEmpty()) return fail("query missing")
                openLink(
                    context,
                    "https://www.google.com/search?q=" + Uri.encode(query),
                    null,
                    "Opened web search for $query"
                )
            }
            else -> fail("Unknown shortcut: $shortcut")
        }
    }

    private fun whatsappChat(context: Context, args: JSONObject): JSONObject {
        val rawNumber = args.optString("number").trim()
        val contact = args.optString("contact").trim()
        val message = args.optString("message").trim()
        val number = when {
            rawNumber.isNotEmpty() -> rawNumber
            contact.isNotEmpty() -> {
                if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) {
                    return needContactsPermission()
                }
                findContactNumber(context, contact)
                    ?: return fail("Contact not found: $contact")
            }
            else -> return fail("Provide number or contact for WhatsApp chat")
        }
        var digits = number.filter { it.isDigit() }
        if (digits.length == 10) digits = "91$digits"
        if (digits.length < 8) return fail("WhatsApp number looks invalid: $number")
        val query = "phone=$digits" + if (message.isNotEmpty()) "&text=" + Uri.encode(message) else ""
        val appUri = Uri.parse("whatsapp://send?$query")
        val webUri = Uri.parse("https://wa.me/$digits" + if (message.isNotEmpty()) "?text=" + Uri.encode(message) else "")
        val pkg = when {
            isPackageInstalled(context, "com.whatsapp") -> "com.whatsapp"
            isPackageInstalled(context, "com.whatsapp.w4b") -> "com.whatsapp.w4b"
            else -> null
        }
        val note = if (message.isNotEmpty()) " — message prefilled, press send" else ""
        if (pkg != null) {
            val intent = Intent(Intent.ACTION_VIEW, appUri)
                .setPackage(pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return ok("Opened WhatsApp chat with $digits$note")
            } catch (_: Throwable) {
            }
        }
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, webUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            ok("Opened WhatsApp chat link with $digits$note")
        } catch (t: Throwable) {
            fail("WhatsApp not available: ${t.message}")
        }
    }

    private fun gmailCompose(context: Context, args: JSONObject): JSONObject {
        val to = args.optString("to").trim()
        val subject = args.optString("subject").trim()
        val body = args.optString("body").trim()
        val params = mutableListOf<String>()
        if (subject.isNotEmpty()) params.add("subject=" + Uri.encode(subject))
        if (body.isNotEmpty()) params.add("body=" + Uri.encode(body))
        val uri = Uri.parse(
            "mailto:$to" + if (params.isNotEmpty()) "?" + params.joinToString("&") else ""
        )
        val gmail = "com.google.android.gm"
        if (isPackageInstalled(context, gmail)) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_SENDTO, uri)
                        .setPackage(gmail)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return ok("Opened Gmail compose" + if (to.isNotEmpty()) " to $to" else "")
            } catch (_: Throwable) {
            }
        }
        return launch(
            context,
            Intent(Intent.ACTION_SENDTO, uri),
            "Opened email compose" + if (to.isNotEmpty()) " to $to" else ""
        )
    }

    private fun launch(context: Context, intent: Intent, success: String): JSONObject {
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ok(success)
        } catch (t: Throwable) {
            fail("Could not open: ${t.message ?: "no app found"}")
        }
    }

    private fun openLink(
        context: Context,
        url: String,
        preferredPackage: String?,
        success: String
    ): JSONObject {
        if (preferredPackage != null && isPackageInstalled(context, preferredPackage)) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .setPackage(preferredPackage)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return ok(success)
            } catch (_: Throwable) {
            }
        }
        return launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)), success)
    }

    private fun setDnd(context: Context, on: Boolean): JSONObject {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return fail("Notification service unavailable")
        val granted = try {
            nm.isNotificationPolicyAccessGranted
        } catch (_: Throwable) {
            false
        }
        if (!granted) return needDndAccess()
        return try {
            nm.setInterruptionFilter(
                if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
            ok(if (on) "Do Not Disturb on" else "Do Not Disturb off")
        } catch (t: Throwable) {
            fail("Do Not Disturb failed: ${t.message}")
        }
    }

    private fun openInternetPanel(context: Context): JSONObject {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return openSettings(context, Settings.ACTION_WIFI_SETTINGS, "Wi-Fi settings")
        }
        return try {
            context.startActivity(
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            ok("Opened internet panel")
        } catch (_: Throwable) {
            openSettings(context, Settings.ACTION_WIRELESS_SETTINGS, "Wireless settings")
        }
    }
}
