package com.nova.live

import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TelegramDiscordTool {

    private val TELEGRAM_PACKAGES = setOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.telegram.messenger.beta",
        "org.telegram.plus",
        "org.telegram.BifToGram",
        "org.thunderdog.challegram",
        "tw.nekomimi.nekogram"
    )
    private val DISCORD_PACKAGES = setOf("com.discord")

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun platform(e: NovaNotificationListenerService.Entry): String {
        if (e.pkg in TELEGRAM_PACKAGES || e.app.contains("Telegram", ignoreCase = true)) return "telegram"
        if (e.pkg in DISCORD_PACKAGES || e.app.contains("Discord", ignoreCase = true)) return "discord"
        return ""
    }

    private fun matchesPlatform(e: NovaNotificationListenerService.Entry, want: String): Boolean {
        if (want.isEmpty() || want == "all") return platform(e).isNotEmpty()
        return platform(e) == want
    }

    private fun installed(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private fun installedPackages(ctx: Context): Pair<String?, String?> {
        val tg = TELEGRAM_PACKAGES.firstOrNull { installed(ctx, it) }
        val dc = DISCORD_PACKAGES.firstOrNull { installed(ctx, it) }
        return tg to dc
    }

    private fun ago(ts: Long): String {
        val diff = System.currentTimeMillis() - ts
        return when {
            diff in 0 until 60_000L -> "abhi"
            diff in 0 until 3_600_000L -> "${diff / 60_000L}m pehle"
            diff in 0 until 86_400_000L -> "${diff / 3_600_000L}h pehle"
            else -> SimpleDateFormat("d MMM, h:mm a", Locale.US).format(Date(ts))
        }
    }

    private fun describe(e: NovaNotificationListenerService.Entry): String {
        val body = if (e.title.isNotBlank() && e.text.isNotBlank()) {
            "${e.title}: ${e.text.replace('\n', ' ').take(140)}"
        } else e.title.ifBlank { e.text.replace('\n', ' ').take(140) }
        return "${e.app} — $body (${ago(e.time)})"
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        return try {
            val action = args.optString("action").trim().lowercase(Locale.US).ifEmpty { "read" }
            val platformArg = args.optString("platform").trim().lowercase(Locale.US).ifEmpty { "all" }
            val want = when {
                platformArg == "tg" || platformArg == "telegram" -> "telegram"
                platformArg == "dc" || platformArg == "discord" -> "discord"
                else -> "all"
            }
            if (action == "status") {
                val (tg, dc) = installedPackages(ctx)
                val access = NovaNotificationListenerService.isEnabled(ctx)
                val entries = NovaNotificationListenerService.snapshot().filter { platform(it).isNotEmpty() }
                return ok(
                    "Telegram: ${if (tg != null) "installed ($tg)" else "not installed"} · " +
                        "Discord: ${if (dc != null) "installed ($dc)" else "not installed"}\n" +
                        "Notification access: ${if (access) "on" else "off"} · " +
                        "Recent Telegram/Discord notifications: ${entries.size}"
                )
            }
            if (!NovaNotificationListenerService.isEnabled(ctx)) {
                return JSONObject()
                    .put("ok", false)
                    .put("needs_notification_access", true)
                    .put("error", "Notification access is off. Nova Settings > Notification access me Nova ko ON karo, phir try karo.")
            }
            when (action) {
                "read", "list", "inbox" -> {
                    val count = args.optInt("count", 10).coerceIn(1, 30)
                    val keyword = args.optString("keyword").trim().ifEmpty { args.optString("query").trim() }
                    val entries = NovaNotificationListenerService.snapshot()
                        .filter { matchesPlatform(it, want) }
                        .filter { e ->
                            keyword.isEmpty() ||
                                e.title.contains(keyword, ignoreCase = true) ||
                                e.text.contains(keyword, ignoreCase = true)
                        }
                        .sortedByDescending { it.time }
                        .take(count)
                    if (entries.isEmpty()) {
                        return ok("Koi Telegram/Discord notification nahi mili. Unread message aane par notification honi chahiye (notification access on ho).")
                    }
                    val label = when (want) {
                        "telegram" -> "Telegram"
                        "discord" -> "Discord"
                        else -> "Telegram/Discord"
                    }
                    val lines = entries.map { e ->
                        val r = if (e.hasReply) " [reply possible]" else ""
                        "• ${describe(e)}$r"
                    }
                    ok("$label notifications (${entries.size}):\n" + lines.joinToString("\n"))
                }
                "reply", "send" -> {
                    val text = args.optString("text").trim()
                    if (text.isEmpty()) return fail("text (reply message) chahiye.")
                    val sender = args.optString("sender").trim()
                    val replyable = NovaNotificationListenerService.snapshot()
                        .filter { it.hasReply && matchesPlatform(it, want) }
                        .sortedByDescending { it.time }
                    if (replyable.isEmpty()) {
                        return fail("Koi replyable Telegram/Discord notification nahi mili. Notification me reply action hona chahiye.")
                    }
                    val matches = replyable.filter { e ->
                        sender.isEmpty() ||
                            e.title.contains(sender, ignoreCase = true) ||
                            e.text.contains(sender, ignoreCase = true)
                    }
                    if (matches.isEmpty()) return fail("Sender \"$sender\" wali replyable notification nahi mili.")
                    if (matches.size > 1 && sender.isEmpty()) {
                        val names = matches.take(4).joinToString("; ") { describe(it) }
                        return fail("Multiple messages mile: $names. Sender ka naam do.")
                    }
                    val target = matches.first()
                    if (NovaNotificationListenerService.sendReply(ctx, target.key, text)) {
                        ok("Replied to ${target.title.ifBlank { target.app }} (${target.app}): $text")
                    } else {
                        fail("Reply bhejne me problem aayi.")
                    }
                }
                "open", "launch" -> {
                    val pkg = when (want) {
                        "telegram" -> installedPackages(ctx).first
                        "discord" -> installedPackages(ctx).second
                        else -> installedPackages(ctx).first ?: installedPackages(ctx).second
                    } ?: return fail("Telegram/Discord install nahi hai.")
                    val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
                        ?: return fail("App launch intent nahi mila.")
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(launch)
                    ok("Opened $pkg")
                }
                else -> fail("Unknown telegram_discord action: $action. Use read, reply, open or status.")
            }
        } catch (t: Throwable) {
            fail("Telegram/Discord tool failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
