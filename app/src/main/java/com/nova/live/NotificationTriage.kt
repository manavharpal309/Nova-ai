package com.nova.live

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object NotificationTriage {

    const val NOTIF_ID = 4308
    private const val URGENT_ALERT_ID = 4310

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needAccess(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", "Notification access is off. Nova Settings > Notification access me Nova ko ON karo, phir try karo.")
            .put("needs_notification_access", true)

    private val URGENT_KEYWORDS = listOf(
        "otp", "one time password", "verification code", "urgent", "emergency",
        "missed call", "incoming call", "call back", "due today", "overdue", "payment failed",
        "payment declined", "transaction failed", "expires today", "expiring today", "last date today",
        "account blocked", "account suspended", "suspicious", "fraud", "unauthorized"
    )

    private val IMPORTANT_KEYWORDS = listOf(
        "out for delivery", "delivered", "arriving", "shipped", "shipment", "track your", "pickup",
        "appointment", "booking confirmed", "ticket confirmed", "flight", "train", "boarding",
        "order confirmed", "dispatched", "bill due", "payment due", "due date", "statement ready",
        "debited", "credited", "withdrawn", "deposited", "account balance", "transaction", "a/c",
        "neft", "imps", "interview", "admit card", "exam", "result declared", "deadline"
    )

    private val PROMO_KEYWORDS = listOf(
        "sale", "offer", "discount", "% off", "flat ", "buy now", "shop now", "limited time",
        "limited period", "deal", "coupon", "cashback", "mega", "festive", "clearance",
        "lowest price", "best price", "win ", "prize", "free ", "subscribe", "unsubscribe",
        "promo", "sponsored", "advertisement", "personal loan", "loan offer", "recharge offer",
        "trending", "watch now", "download now", "install now", "new episode", "live now",
        "recommended for you", "exclusive offer", "special offer", "grab now", "hurry",
        "last chance", "don't miss", "credit card offer", "limited stock"
    )

    private val IMPORTANT_PACKAGES = setOf(
        "com.google.android.gm", "com.google.android.calendar", "com.google.android.deskclock",
        "com.google.android.dialer", "com.android.dialer", "com.android.deskclock",
        "com.samsung.android.dialer", "com.samsung.android.calendar", "com.samsung.android.app.clockpack",
        "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail", "ru.yandex.mail"
    )

    private val recentAlerts = ConcurrentHashMap<String, Long>()

    private fun normalizeTime(raw: String): String? {
        val parts = raw.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    private fun pretty(ts: Long): String =
        SimpleDateFormat("EEE dd MMM, h:mm a", Locale.US).format(Date(ts))

    private fun ago(ts: Long): String {
        val diff = System.currentTimeMillis() - ts
        return when {
            diff in 0 until 60_000L -> "abhi"
            diff in 0 until 3_600_000L -> "${diff / 60_000L}m pehle"
            diff in 0 until 86_400_000L -> "${diff / 3_600_000L}h pehle"
            else -> SimpleDateFormat("d MMM, h:mm a", Locale.US).format(Date(ts))
        }
    }

    private fun hay(e: NovaNotificationListenerService.Entry): String =
        (e.title + " " + e.text).lowercase(Locale.US)

    private fun categoryFor(e: NovaNotificationListenerService.Entry): String {
        val h = hay(e)
        if (URGENT_KEYWORDS.any { h.contains(it) }) return "urgent"
        if (e.hasReply) return "important"
        if (IMPORTANT_KEYWORDS.any { h.contains(it) }) return "important"
        if (PROMO_KEYWORDS.any { h.contains(it) }) return "promo"
        if (e.pkg in IMPORTANT_PACKAGES) return "important"
        return "other"
    }

    private fun rawLine(title: String, text: String): String {
        val t = title.trim().replace('\n', ' ')
        val b = text.trim().replace('\n', ' ')
        return when {
            t.isNotEmpty() && b.isNotEmpty() && !b.equals(t, ignoreCase = true) -> "$t: $b"
            t.isNotEmpty() -> t
            else -> b
        }.take(130)
    }

    private fun line(e: NovaNotificationListenerService.Entry): String =
        "• ${e.app} — ${rawLine(e.title, e.text)} (${ago(e.time)})"

    private fun summarize(list: List<NovaNotificationListenerService.Entry>): String {
        if (list.isEmpty()) return "Abhi koi active notification nahi hai."
        val urgent = list.filter { categoryFor(it) == "urgent" }.sortedByDescending { it.time }
        val important = list.filter { categoryFor(it) == "important" }.sortedByDescending { it.time }
        val promo = list.filter { categoryFor(it) == "promo" }.sortedByDescending { it.time }
        val other = list.filter { categoryFor(it) == "other" }.sortedByDescending { it.time }

        val sb = StringBuilder("Notification Triage: ${list.size} active")
        sb.append(" (${urgent.size} urgent, ${important.size} important, ${promo.size} promo/spam, ${other.size} other)")

        if (urgent.isNotEmpty()) {
            sb.append("\n\nURGENT\n")
            for (e in urgent.take(5)) sb.append(line(e)).append('\n')
        }
        if (important.isNotEmpty()) {
            sb.append("\n\nIMPORTANT\n")
            for (e in important.take(6)) sb.append(line(e)).append('\n')
        }
        if (promo.isNotEmpty()) {
            val byApp = promo.groupBy { it.app }
                .map { it.key to it.value.size }
                .sortedByDescending { it.second }
                .joinToString(" · ") { "${it.first} x${it.second}" }
            sb.append("\n\nPROMO / SPAM (${promo.size})\n")
            sb.append(byApp.take(220)).append('\n')
            sb.append("Saaf karne ke liye bolo: 'notification triage clean'")
        }
        if (other.isNotEmpty()) {
            sb.append("\n\nOTHER (${other.size})\n")
            for (e in other.take(3)) sb.append(line(e)).append('\n')
        }
        return sb.toString().trim()
    }

    fun summary(ctx: Context): String {
        val list = NovaNotificationListenerService.snapshot()
            .filter { it.pkg != ctx.packageName }
        return summarize(list)
    }

    private fun draftFor(e: NovaNotificationListenerService.Entry): String {
        val h = hay(e)
        return when {
            Regex("\\b(happy birthday|janamdin|bday)\\b").containsMatchIn(h) -> "Thank you so much!"
            Regex("\\b(congrat|congrats|badhai|selected|promotion|passed)\\b").containsMatchIn(h) -> "Thank you!"
            Regex("\\b(thanks|thank you|shukriya)\\b").containsMatchIn(h) -> "Welcome!"
            Regex("\\b(kab|when|kitne baje|time kya)\\b").containsMatchIn(h) -> "Haan, main check karke batata hoon."
            Regex("\\b(pay|paise|money|send|bhej|transfer|upi)\\b").containsMatchIn(h) -> "Main dekh kar batata hoon."
            Regex("\\b(aa rahe|coming|meet|milte|milna|free ho)\\b").containsMatchIn(h) -> "Haan, main aa raha hoon."
            e.text.contains("?") -> "Haan bolo, kya hua?"
            Regex("\\b(ok|okay|done|theek|thik)\\b").containsMatchIn(h) -> "Theek hai!"
            else -> "Haan bolo, main abhi busy hoon — thodi der me baat karta hoon."
        }
    }

    fun drafts(ctx: Context): String {
        val replyable = NovaNotificationListenerService.snapshot()
            .filter { it.hasReply }
            .sortedByDescending { it.time }
            .take(5)
        if (replyable.isEmpty()) return "Koi replyable message notification nahi mila."
        val sb = StringBuilder("Reply drafts (${replyable.size}):")
        for (e in replyable) {
            sb.append("\n\n• ").append(e.app).append(" — ").append(e.title.ifBlank { "Message" })
            if (e.text.isNotBlank()) sb.append(": ").append(e.text.replace('\n', ' ').take(120))
            sb.append("\n  Draft: \"").append(draftFor(e)).append('"')
        }
        sb.append("\n\nBhejne ke liye bolo: 'reply karo <naam> ko <message>'.")
        return sb.toString()
    }

    private fun dismissPromos(ctx: Context): Int {
        val promos = NovaNotificationListenerService.snapshot()
            .filter { it.pkg != ctx.packageName && categoryFor(it) == "promo" }
        var removed = 0
        for (e in promos) {
            if (NovaNotificationListenerService.dismiss(e.key)) removed++
        }
        return removed
    }

    fun clean(ctx: Context): JSONObject {
        if (!NovaNotificationListenerService.isEnabled(ctx)) return needAccess()
        val promos = NovaNotificationListenerService.snapshot()
            .filter { it.pkg != ctx.packageName && categoryFor(it) == "promo" }
        if (promos.isEmpty()) return ok("Koi promo/spam notification nahi hai. Sab clean hai.")
        var removed = 0
        for (e in promos) {
            if (NovaNotificationListenerService.dismiss(e.key)) removed++
        }
        if (removed == 0) {
            return fail("Promo notifications mile (${promos.size}) par dismiss nahi ho paye. Nova app ek baar kholkar dobara try karo.")
        }
        val rest = if (removed < promos.size) " (${promos.size - removed} remove nahi ho paye)" else ""
        return ok("$removed promo/spam notification(s) hata diye.$rest")
    }

    private fun items(ctx: Context): List<JSONObject> =
        AgentStore.schedules(ctx).filter { it.optString("kind") == "notification_triage" }

    fun configuredTime(ctx: Context): String =
        Prefs.get(ctx).getString(Prefs.KEY_TRIAGE_TIME, "20:00")
            ?.takeIf { normalizeTime(it) != null } ?: "20:00"

    fun weekdaysOnly(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_TRIAGE_WEEKDAYS, false)

    fun autoDismiss(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_TRIAGE_AUTO_DISMISS, false)

    fun urgentAlerts(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_TRIAGE_URGENT_ALERTS, true)

    fun isEnabled(ctx: Context): Boolean =
        items(ctx).any { it.optBoolean("enabled", true) }

    fun enable(
        ctx: Context,
        time: String,
        weekdays: Boolean,
        autoDismissPromo: Boolean,
        alertOnUrgent: Boolean
    ): JSONObject {
        val t = normalizeTime(time) ?: return fail("time HH:MM (24-hour, e.g. 20:00) chahiye.")
        Prefs.get(ctx).edit()
            .putString(Prefs.KEY_TRIAGE_TIME, t)
            .putBoolean(Prefs.KEY_TRIAGE_WEEKDAYS, weekdays)
            .putBoolean(Prefs.KEY_TRIAGE_AUTO_DISMISS, autoDismissPromo)
            .putBoolean(Prefs.KEY_TRIAGE_URGENT_ALERTS, alertOnUrgent)
            .apply()
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "notification_triage" }
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "notification_triage" }
        val repeat = if (weekdays) "weekdays" else "daily"
        val now = System.currentTimeMillis()
        val nextAt = Proactive.nextTriggerMillis(t, repeat, now)
        val item = JSONObject()
            .put("id", "t" + UUID.randomUUID().toString().take(4))
            .put("kind", "notification_triage")
            .put("time", t)
            .put("repeat", repeat)
            .put("goal", "Notification Triage")
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        val access = if (NovaNotificationListenerService.isEnabled(ctx)) "on" else "OFF — Settings me on karo"
        return ok(
            "Notification Triage ON: ${if (weekdays) "Mon-Fri" else "roz"} $t · auto-clean=${if (autoDismissPromo) "on" else "off"} · urgent alert=${if (alertOnUrgent) "on" else "off"} · notification access=$access.\n" +
                "Next triage: ${pretty(nextAt)}. Triage ON rehte urgent notifications par turant alert bhi milega."
        )
    }

    fun disable(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "notification_triage" }
        if (old.isEmpty()) return ok("Notification Triage pehle se OFF hai.")
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "notification_triage" }
        AgentStore.saveSchedules(ctx, list)
        return ok("Notification Triage OFF ho gaya.")
    }

    fun status(ctx: Context): JSONObject {
        val all = items(ctx)
        val item = all.firstOrNull { it.optBoolean("enabled", true) } ?: all.firstOrNull()
        val t = configuredTime(ctx)
        val access = if (NovaNotificationListenerService.isEnabled(ctx)) "on" else "off"
        val flags = "auto-clean=${if (autoDismiss(ctx)) "on" else "off"} · urgent alert=${if (urgentAlerts(ctx)) "on" else "off"} · notification access=$access"
        if (item == null || !item.optBoolean("enabled", true)) {
            return ok(
                "Notification Triage OFF hai ($flags). On karne ke liye bolo: 'notification triage on karo 8 baje' " +
                    "ya Nova Settings > Advanced > Notification Triage Agent se set karo. (saved time $t)"
            )
        }
        val nextAt = item.optLong("nextAt", 0)
        return ok(
            "Notification Triage ON · ${item.optString("repeat", "daily")} ${item.optString("time", t)} · $flags" +
                (if (nextAt > 0) "\nNext: ${pretty(nextAt)}" else "")
        )
    }

    fun onIncoming(ctx: Context, app: String, pkg: String, title: String, text: String) {
        try {
            if (pkg == ctx.packageName) return
            if (!isEnabled(ctx) || !urgentAlerts(ctx)) return
            val h = (title + " " + text).lowercase(Locale.US)
            if (URGENT_KEYWORDS.none { h.contains(it) }) return
            val sig = (app + "|" + title + "|" + text).take(300)
            val now = System.currentTimeMillis()
            val last = recentAlerts[sig] ?: 0L
            if (now - last < 10 * 60_000L) return
            recentAlerts[sig] = now
            if (recentAlerts.size > 120) {
                val cutoff = now - 10 * 60_000L
                recentAlerts.entries.removeAll { it.value < cutoff }
            }
            val body = rawLine(title, text).take(240)
            NovaNotify.notify(ctx, URGENT_ALERT_ID, "Urgent — $app", body, false)
        } catch (_: Throwable) {
        }
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "summary" }
        return when (action) {
            "summary", "run", "show", "triage" -> {
                if (!NovaNotificationListenerService.isEnabled(ctx)) needAccess()
                else ok(summary(ctx))
            }
            "clean", "dismiss", "dismiss_spam", "clear_spam" -> clean(ctx)
            "drafts", "draft", "suggest", "replies" -> {
                if (!NovaNotificationListenerService.isEnabled(ctx)) needAccess()
                else ok(drafts(ctx))
            }
            "status" -> status(ctx)
            "on", "enable", "add", "set" -> {
                val time = args.optString("time").trim().ifEmpty { configuredTime(ctx) }
                val repeatArg = args.optString("repeat").trim().lowercase()
                val weekdays = when (repeatArg) {
                    "weekdays", "weekday", "mon-fri" -> true
                    "daily", "everyday", "every day" -> false
                    else -> weekdaysOnly(ctx)
                }
                val auto = if (args.has("auto_dismiss")) args.optBoolean("auto_dismiss", false) else autoDismiss(ctx)
                val urgent = if (args.has("urgent_alerts")) args.optBoolean("urgent_alerts", true) else urgentAlerts(ctx)
                enable(ctx, time, weekdays, auto, urgent)
            }
            "off", "disable", "stop", "remove" -> disable(ctx)
            "test", "now" -> {
                if (NotificationTriageService.start(ctx)) {
                    ok("Triage summary bana raha hoon — notification check karo.")
                } else {
                    fail("Triage service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown notification_triage action: $action. Use summary, clean, drafts, status, on, off or test.")
        }
    }

    fun deliver(ctx: Context): String {
        if (!NovaNotificationListenerService.isEnabled(ctx)) {
            val text = "Notification access OFF hai. Nova Settings > Notification access me Nova ko ON karo, phir triage chalega."
            NovaNotify.notify(ctx, NOTIF_ID, "Notification Triage", text, false)
            return text
        }
        var cleaned = 0
        if (autoDismiss(ctx)) {
            cleaned = dismissPromos(ctx)
        }
        val text = summary(ctx)
        val finalText = if (cleaned > 0) "$cleaned promo/spam auto-clear kiye.\n\n$text" else text
        NovaNotify.notify(ctx, NOTIF_ID, "Notification Triage", finalText.take(1800), false)
        try {
            HistoryStore.add(ctx, "Nova", "Notification Triage:\n" + finalText.take(1700))
        } catch (_: Throwable) {
        }
        return finalText
    }
}

class NotificationTriageService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.NOTIFICATION_TRIAGE_RUN"
        private const val ONGOING_ID = 4309
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context): Boolean {
            return try {
                val intent = Intent(ctx, NotificationTriageService::class.java)
                    .setAction(ACTION_RUN)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val appCtx = applicationContext
        try {
            val notif: Notification = NovaNotify.build(
                appCtx,
                "Notification Triage chal raha hai…",
                "Notifications classify ho rahi hain",
                true
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(ONGOING_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(ONGOING_ID, notif)
            }
        } catch (_: Throwable) {
            try {
                startForeground(
                    ONGOING_ID,
                    NovaNotify.build(appCtx, "Notification Triage chal raha hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                NotificationTriage.deliver(appCtx)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        NotificationTriage.NOTIF_ID,
                        "Notification Triage",
                        "Triage me problem aayi: ${t.message ?: t.javaClass.simpleName}",
                        false
                    )
                } catch (_: Throwable) {
                }
            }
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}
