package com.nova.live

import android.Manifest
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.provider.Telephony
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object SecurityTools {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36 Nova/2.53"

    private const val MAX_REDIRECTS = 5
    private const val MAX_SMS_LINKS = 40
    private const val MAX_RESOLVES = 10
    private const val OPSTR_REQUEST_INSTALL_PACKAGES = "android:request_install_packages"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private data class ScanOutcome(
        val combined: SecurityCore.LinkCheck,
        val hops: Int,
        val chain: List<String>,
        val notes: List<String>
    )

    private data class SmsLink(val url: String, val sender: String, val date: Long)

    private data class AppSecurity(
        val packageName: String,
        val label: String,
        val system: Boolean,
        val granted: List<String>,
        val notGranted: List<String>,
        val specials: Set<String>,
        val report: SecurityCore.PermissionReport
    )

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun strArray(items: List<String>): JSONArray {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        return arr
    }

    fun command(ctx: Context, name: String, args: JSONObject): JSONObject = when (name) {
        "permission_audit" -> permissionAudit(ctx, args)
        "phishing_scan" -> phishingScan(ctx, args)
        else -> fail("Unknown security tool: $name")
    }

    fun phishingScan(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "scan" }
        val resolve = args.optBoolean("resolve_redirects", true)
        return when (action) {
            "scan", "link", "url" -> {
                var url = args.optString("url").trim().ifEmpty { args.optString("link").trim() }
                if (url.isEmpty()) {
                    val clip = clipboardText(ctx)
                    if (clip.isNullOrBlank()) {
                        return fail("URL do ya clipboard me link copy karo. Example: phishing_scan action=scan url=https://example.com")
                    }
                    url = SecurityCore.extractUrls(clip).firstOrNull()
                        ?: clip.trim().lineSequence().firstOrNull()?.trim().orEmpty()
                }
                if (url.isEmpty()) return fail("URL khali hai.")
                linkResult(scanDetailed(url, resolve))
            }
            "sms", "messages" -> scanSms(ctx, args, resolve)
            "clipboard", "clip" -> scanClipboard(ctx, resolve)
            else -> fail("Unknown phishing_scan action '$action'. Use scan, sms or clipboard.")
        }
    }

    private fun scanDetailed(raw: String, resolveRedirects: Boolean): ScanOutcome {
        val input = raw.trim()
        val chain = mutableListOf(input)
        val checks = mutableListOf(SecurityCore.scanLink(input))
        val notes = mutableListOf<String>()
        var hops = 0
        if (!resolveRedirects) {
            return ScanOutcome(SecurityCore.combineChain(checks, 0), 0, chain, notes)
        }
        val first = checks.first()
        if (first.scheme != "http" && first.scheme != "https") {
            return ScanOutcome(SecurityCore.combineChain(checks, 0), 0, chain, notes)
        }
        if (first.host.isEmpty() || isPrivateHost(first.host)) {
            notes.add("Redirect check skipped for local or private host.")
            return ScanOutcome(SecurityCore.combineChain(checks, 0), 0, chain, notes)
        }
        var current = first.normalizedUrl
        val visited = HashSet<String>()
        visited.add(current.lowercase(Locale.ROOT))
        var guard = 0
        while (guard < MAX_REDIRECTS) {
            guard++
            var location = ""
            try {
                val request = Request.Builder()
                    .url(current)
                    .header("User-Agent", UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-IN,en;q=0.9,hi;q=0.8")
                    .header("Range", "bytes=0-0")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    val code = response.code
                    val loc = response.header("Location").orEmpty().trim()
                    if (code in 300..399 && loc.isNotEmpty()) location = loc
                }
            } catch (t: Throwable) {
                notes.add("Redirect check failed: ${t.message ?: t.javaClass.simpleName}")
                break
            }
            if (location.isEmpty()) break
            val next = resolveLocation(current, location)
            if (next.isEmpty()) break
            val nextScheme = next.substringBefore(':', "").lowercase(Locale.ROOT)
            if (nextScheme != "http" && nextScheme != "https") {
                notes.add("Redirect goes to non-web scheme '$nextScheme'.")
                break
            }
            val nextKey = next.lowercase(Locale.ROOT)
            if (!visited.add(nextKey)) {
                notes.add("Redirect loop detected.")
                break
            }
            val check = SecurityCore.scanLink(next)
            checks.add(check)
            chain.add(next)
            hops++
            if (isPrivateHost(check.host)) {
                notes.add("Redirect reaches a private host.")
                break
            }
            current = next
        }
        if (guard >= MAX_REDIRECTS) notes.add("Stopped after $MAX_REDIRECTS redirects.")
        return ScanOutcome(SecurityCore.combineChain(checks, hops), hops, chain, notes)
    }

    private fun resolveLocation(base: String, location: String): String {
        return try {
            URI(base).resolve(location.trim()).toString()
        } catch (_: Throwable) {
            val loc = location.trim()
            if (loc.startsWith("http://") || loc.startsWith("https://")) loc else ""
        }
    }

    private fun isPrivateHost(hostRaw: String): Boolean {
        val host = hostRaw.trim().lowercase(Locale.ROOT).trim('[', ']')
        if (host.isEmpty()) return true
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) return true
        if (!host.contains('.') && !host.contains(':')) return true
        if (host.contains(':')) {
            return host == "::1" || host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80")
        }
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
            val a = parts[0].toIntOrNull() ?: return true
            val b = parts[1].toIntOrNull() ?: return true
            if (a == 10 || a == 127 || a == 0) return true
            if (a == 192 && b == 168) return true
            if (a == 172 && b in 16..31) return true
            if (a == 169 && b == 254) return true
            if (a == 100 && b in 64..127) return true
        }
        return false
    }

    private fun linkResult(outcome: ScanOutcome): JSONObject {
        val c = outcome.combined
        val url = outcome.chain.firstOrNull() ?: c.normalizedUrl
        return JSONObject()
            .put("ok", true)
            .put("verdict", c.verdict)
            .put("risk_score", c.score)
            .put("url", url)
            .put("host", c.host)
            .put("registrable_domain", c.registrableDomain)
            .put("final_url", c.normalizedUrl)
            .put("flags", strArray(c.flags))
            .put("redirects", outcome.hops)
            .put("chain", strArray(outcome.chain))
            .put("reasons", strArray(c.reasons))
            .put("result", linkAdvice(c, outcome.hops, outcome.notes))
    }

    private fun linkAdvice(c: SecurityCore.LinkCheck, hops: Int, notes: List<String>): String {
        val sb = StringBuilder()
        when (c.verdict) {
            "dangerous" -> sb.append("DANGER! Ye link bahut risky hai (${c.score}/100). Isko open mat karo aur koi OTP, password ya card detail mat daalo.")
            "suspicious" -> sb.append("Suspicious link (${c.score}/100). Dhyan se — official app ya site se alag se verify karo, tab hi open karo.")
            else -> sb.append("Safe lag raha hai (${c.score}/100). Phir bhi OTP/password sirf official site par daalo.")
        }
        if (hops > 0) sb.append(" Final destination: ${c.normalizedUrl}")
        val reasons = c.reasons.take(5)
        if (reasons.isNotEmpty()) sb.append("\nReasons: ").append(reasons.joinToString("; "))
        if (notes.isNotEmpty()) sb.append("\nNote: ").append(notes.joinToString(" "))
        return sb.toString()
    }

    private fun hasPermission(ctx: Context, perm: String): Boolean = try {
        ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun scanSms(ctx: Context, args: JSONObject, resolve: Boolean): JSONObject {
        if (!hasPermission(ctx, Manifest.permission.READ_SMS)) {
            return JSONObject()
                .put("ok", false)
                .put("error", "SMS read permission is off. Ask the user to allow SMS permission on the prompt that just opened, then try again.")
                .put("needs_read_sms_permission", true)
        }
        val days = args.optInt("days", 7).let { if (it <= 0) 7 else it.coerceIn(1, 90) }
        val since = System.currentTimeMillis() - days * 86_400_000L
        val maxMessages = args.optInt("count", 300).let { if (it <= 0) 300 else it.coerceIn(1, 1000) }
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )
        val cursor = try {
            ctx.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(since.toString()),
                "${Telephony.Sms.DATE} DESC"
            )
        } catch (t: Throwable) {
            return fail("Could not read SMS: ${t.message ?: t.javaClass.simpleName}")
        } ?: return fail("SMS inbox is not available")
        val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
        val found = LinkedHashMap<String, SmsLink>()
        var messages = 0
        cursor.use { c ->
            val iAddr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            while (c.moveToNext() && messages < maxMessages) {
                messages++
                val address = c.getString(iAddr)?.trim().orEmpty()
                val body = c.getString(iBody).orEmpty()
                val date = c.getLong(iDate)
                for (url in SecurityCore.extractUrls(body)) {
                    val key = url.lowercase(Locale.ROOT)
                    if (key !in found && found.size < MAX_SMS_LINKS) {
                        found[key] = SmsLink(url, address, date)
                    }
                }
                if (found.size >= MAX_SMS_LINKS) break
            }
        }
        if (found.isEmpty()) {
            return JSONObject()
                .put("ok", true)
                .put("verdict", "safe")
                .put("risk_score", 0)
                .put("scanned", 0)
                .put("messages", messages)
                .put("links", JSONArray())
                .put("result", "Last $days din ke SMS me koi link nahi mila (checked $messages messages).")
        }
        val entries = found.values.take(MAX_SMS_LINKS)
        val linksArr = JSONArray()
        val risky = mutableListOf<String>()
        var worstScore = 0
        var resolvedCount = 0
        for (entry in entries) {
            val doResolve = resolve && resolvedCount < MAX_RESOLVES
            val outcome = scanDetailed(entry.url, doResolve)
            if (doResolve) resolvedCount++
            val c = outcome.combined
            if (c.score > worstScore) worstScore = c.score
            if (c.verdict != "safe") {
                risky.add(
                    "${c.verdict.uppercase(Locale.ROOT)} ${c.score}/100 — ${entry.url} " +
                        "(${fmt.format(Date(entry.date))}, ${entry.sender.ifEmpty { "Unknown" }})"
                )
            }
            linksArr.put(
                JSONObject()
                    .put("url", entry.url)
                    .put("verdict", c.verdict)
                    .put("risk_score", c.score)
                    .put("host", c.host)
                    .put("final_url", c.normalizedUrl)
                    .put("flags", strArray(c.flags))
                    .put("sender", entry.sender)
                    .put("date_ms", entry.date)
            )
        }
        val sb = StringBuilder()
        sb.append("SMS link scan: checked $messages messages in last $days days, found ${entries.size} link(s).\n")
        if (risky.isEmpty()) {
            sb.append("Koi suspicious link nahi mila — sab safe lag rahe hain.")
        } else {
            sb.append("Risky links (${risky.size}):\n")
            risky.take(12).forEach { sb.append("- ").append(it).append('\n') }
        }
        return JSONObject()
            .put("ok", true)
            .put("verdict", SecurityCore.verdictFor(worstScore))
            .put("risk_score", worstScore)
            .put("scanned", entries.size)
            .put("messages", messages)
            .put("links", linksArr)
            .put("result", sb.toString().trim())
    }

    private fun clipboardText(ctx: Context): String? = try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
    } catch (_: Throwable) {
        null
    }

    private fun scanClipboard(ctx: Context, resolve: Boolean): JSONObject {
        val text = clipboardText(ctx)?.trim().orEmpty()
        if (text.isEmpty()) return fail("Clipboard khali hai ya readable nahi hai. Link copy karke phir try karo.")
        val urls = SecurityCore.extractUrls(text)
        if (urls.isEmpty()) {
            return JSONObject()
                .put("ok", true)
                .put("verdict", "safe")
                .put("risk_score", 0)
                .put("scanned", 0)
                .put("links", JSONArray())
                .put("result", "Clipboard me koi link nahi mila.")
        }
        if (urls.size == 1) {
            return linkResult(scanDetailed(urls[0], resolve))
        }
        val linksArr = JSONArray()
        val lines = mutableListOf<String>()
        var worst = 0
        for ((idx, url) in urls.take(MAX_SMS_LINKS).withIndex()) {
            val outcome = scanDetailed(url, resolve && idx < MAX_RESOLVES)
            val c = outcome.combined
            if (c.score > worst) worst = c.score
            linksArr.put(
                JSONObject()
                    .put("url", url)
                    .put("verdict", c.verdict)
                    .put("risk_score", c.score)
                    .put("flags", strArray(c.flags))
            )
            lines.add("${c.verdict.uppercase(Locale.ROOT)} ${c.score}/100 — $url")
        }
        return JSONObject()
            .put("ok", true)
            .put("verdict", SecurityCore.verdictFor(worst))
            .put("risk_score", worst)
            .put("scanned", urls.size)
            .put("links", linksArr)
            .put("result", "Clipboard links (${urls.size}):\n" + lines.joinToString("\n"))
    }

    fun permissionAudit(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "summary" }
        return when (action) {
            "summary", "overview" -> permSummary(ctx, args)
            "apps", "list" -> permApps(ctx, args)
            "app", "detail", "inspect" -> permApp(ctx, args)
            "permission", "group" -> permByPermission(ctx, args)
            "specials", "special" -> permSpecials(ctx, args)
            else -> fail("Unknown permission_audit action '$action'. Use summary, apps, app, permission or specials.")
        }
    }

    private fun permSummary(ctx: Context, args: JSONObject): JSONObject {
        val includeSystem = args.optBoolean("include_system", false)
        val apps = collectApps(ctx, includeSystem)
        val high = apps.filter { it.report.risk == "high" }
        val medium = apps.filter { it.report.risk == "medium" }
        val low = apps.filter { it.report.risk == "low" }
        val withSpecial = apps.filter { it.specials.isNotEmpty() }
        val top = (high + medium).sortedWith(
            compareByDescending<AppSecurity> { it.report.score }.thenBy { it.label.lowercase(Locale.ROOT) }
        ).take(6)
        val groupCounts = HashMap<String, Int>()
        for (app in apps) {
            for (group in app.report.grantedGroups) {
                groupCounts[group] = (groupCounts[group] ?: 0) + 1
            }
        }
        val topGroups = groupCounts.entries.sortedByDescending { it.value }.take(5)
        val sb = StringBuilder()
        sb.append("Permission audit (${apps.size} ${if (includeSystem) "apps incl. system" else "user apps"}):\n")
        sb.append("High risk: ${high.size} · Medium: ${medium.size} · Low: ${low.size}\n")
        if (withSpecial.isNotEmpty()) {
            sb.append("Special access apps: ${withSpecial.size} — ")
            sb.append(withSpecial.take(6).joinToString(", ") { it.label })
            if (withSpecial.size > 6) sb.append(" +${withSpecial.size - 6} more")
            sb.append('\n')
        }
        if (top.isNotEmpty()) {
            sb.append("Top risky apps:\n")
            top.forEach { a ->
                val extra = if (a.specials.isNotEmpty()) {
                    " · " + a.specials.joinToString(", ") { SecurityCore.SPECIAL_LABELS[it] ?: it }
                } else ""
                sb.append("- ${a.label} (${a.packageName}) — ${a.report.risk.uppercase(Locale.ROOT)} ${a.report.score}/100$extra\n")
            }
        } else {
            sb.append("Koi medium/high risk app nahi mila.\n")
        }
        if (topGroups.isNotEmpty()) {
            sb.append("Most common granted groups: ")
            sb.append(topGroups.joinToString(", ") { "${SecurityCore.groupLabel(it.key)} (${it.value})" })
        }
        val topArr = JSONArray()
        top.forEach { a ->
            topArr.put(
                JSONObject()
                    .put("app", a.label)
                    .put("package", a.packageName)
                    .put("risk", a.report.risk)
                    .put("score", a.report.score)
                    .put("specials", strArray(a.specials.toList()))
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("action", "summary")
            .put("total_apps", apps.size)
            .put("high_risk", high.size)
            .put("medium_risk", medium.size)
            .put("low_risk", low.size)
            .put("special_access_apps", withSpecial.size)
            .put("top_risky", topArr)
            .put("result", sb.toString().trim())
    }

    private fun permApps(ctx: Context, args: JSONObject): JSONObject {
        val includeSystem = args.optBoolean("include_system", false)
        val riskFilter = args.optString("risk").trim().lowercase(Locale.ROOT).ifEmpty { "notable" }
        val limit = args.optInt("limit", 15).let { if (it <= 0) 15 else it.coerceIn(1, 50) }
        val apps = collectApps(ctx, includeSystem)
        val filtered = when (riskFilter) {
            "all" -> apps
            "high" -> apps.filter { it.report.risk == "high" }
            "medium" -> apps.filter { it.report.risk == "medium" }
            "low" -> apps.filter { it.report.risk == "low" }
            "notable" -> apps.filter { it.report.risk != "low" || it.specials.isNotEmpty() }
            else -> return fail("risk must be notable, high, medium, low or all.")
        }.sortedWith(
            compareByDescending<AppSecurity> { it.report.score }
                .thenByDescending { it.specials.size }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
        val sb = StringBuilder()
        if (filtered.isEmpty()) {
            sb.append("No apps matched risk=$riskFilter.")
        } else {
            sb.append("Apps by permission risk (${filtered.size} matched, showing ${minOf(limit, filtered.size)}):\n")
            filtered.take(limit).forEachIndexed { idx, a ->
                val groups = a.report.grantedGroups.filter { it != "other" }.take(4)
                    .joinToString(", ") { SecurityCore.groupLabel(it) }
                val specialText = if (a.specials.isNotEmpty()) {
                    " · " + a.specials.joinToString(", ") { SecurityCore.SPECIAL_LABELS[it] ?: it }
                } else ""
                sb.append("${idx + 1}. ${a.label} (${a.packageName}) — ${a.report.risk.uppercase(Locale.ROOT)} ${a.report.score}/100")
                if (groups.isNotEmpty()) sb.append(" · $groups")
                sb.append(specialText).append('\n')
            }
            if (filtered.size > limit) {
                sb.append("... +${filtered.size - limit} more. Use limit or risk=high, or action=app package=... for details.")
            }
        }
        val arr = JSONArray()
        filtered.take(limit).forEach { a ->
            arr.put(
                JSONObject()
                    .put("app", a.label)
                    .put("package", a.packageName)
                    .put("risk", a.report.risk)
                    .put("score", a.report.score)
                    .put("groups", strArray(a.report.grantedGroups))
                    .put("specials", strArray(a.specials.toList()))
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("action", "apps")
            .put("filter", riskFilter)
            .put("total", filtered.size)
            .put("apps", arr)
            .put("result", sb.toString().trim())
    }

    private fun permApp(ctx: Context, args: JSONObject): JSONObject {
        val includeSystem = args.optBoolean("include_system", true)
        val pkgArg = args.optString("package").trim()
        val nameArg = args.optString("name").trim().ifEmpty { args.optString("app").trim() }
        if (pkgArg.isEmpty() && nameArg.isEmpty()) {
            return fail("package ya name do. Example: permission_audit action=app package=com.whatsapp")
        }
        val apps = collectApps(ctx, includeSystem)
        var matches = if (pkgArg.isNotEmpty()) apps.filter { it.packageName.equals(pkgArg, true) } else emptyList()
        if (matches.isEmpty() && nameArg.isNotEmpty()) {
            matches = apps.filter { it.label.equals(nameArg, true) }
            if (matches.isEmpty()) {
                matches = apps.filter { it.label.contains(nameArg, true) || it.packageName.contains(nameArg, true) }
            }
        }
        if (matches.isEmpty()) {
            return fail("App nahi mila: ${pkgArg.ifEmpty { nameArg }}. permission_audit action=apps risk=all se exact package name dekho.")
        }
        if (matches.size > 1) {
            val list = matches.take(8).joinToString("\n") { "- ${it.label} (${it.packageName})" }
            return fail("Ek se zyada apps mile. Exact package do:\n$list")
        }
        val a = matches.first()
        val sb = StringBuilder()
        sb.append("App: ${a.label} (${a.packageName})\n")
        sb.append("Risk: ${a.report.risk.uppercase(Locale.ROOT)} (${a.report.score}/100)\n")
        if (a.granted.contains(SecurityCore.PERM_INTERNET)) sb.append("Internet: yes\n")
        val grantedByGroup = a.granted
            .filter { SecurityCore.PERMISSION_RULES.containsKey(it) }
            .groupBy { SecurityCore.PERMISSION_RULES[it]!!.group }
        if (grantedByGroup.isNotEmpty()) {
            sb.append("Granted permissions:\n")
            grantedByGroup.entries.sortedByDescending { e ->
                e.value.sumOf { SecurityCore.PERMISSION_RULES[it]?.weight ?: 0 }
            }.forEach { (group, perms) ->
                sb.append("- ${SecurityCore.groupLabel(group)}: ")
                sb.append(perms.joinToString(", ") { SecurityCore.PERMISSION_RULES[it]!!.label }).append('\n')
            }
        }
        val deniedByGroup = a.notGranted
            .filter { SecurityCore.PERMISSION_RULES.containsKey(it) }
            .groupBy { SecurityCore.PERMISSION_RULES[it]!!.group }
        if (deniedByGroup.isNotEmpty()) {
            sb.append("Declared but not granted:\n")
            deniedByGroup.forEach { (group, perms) ->
                sb.append("- ${SecurityCore.groupLabel(group)}: ")
                sb.append(perms.joinToString(", ") { SecurityCore.PERMISSION_RULES[it]!!.label }).append('\n')
            }
        }
        if (a.specials.isNotEmpty()) {
            sb.append("Special access: ")
            sb.append(a.specials.joinToString(", ") { SecurityCore.SPECIAL_LABELS[it] ?: it }).append('\n')
        }
        if (a.report.findings.isNotEmpty()) {
            sb.append("Why / risk factors:\n")
            a.report.findings.forEach { sb.append("- ").append(it).append('\n') }
        }
        return JSONObject()
            .put("ok", true)
            .put("action", "app")
            .put("app", a.label)
            .put("package", a.packageName)
            .put("risk", a.report.risk)
            .put("score", a.report.score)
            .put("granted", strArray(a.granted))
            .put("not_granted", strArray(a.notGranted.filter { SecurityCore.PERMISSION_RULES.containsKey(it) }))
            .put("specials", strArray(a.specials.toList()))
            .put("findings", strArray(a.report.findings))
            .put("result", sb.toString().trim())
    }

    private fun normalizeGroup(raw: String): String? {
        val v = raw.trim().lowercase(Locale.ROOT).replace("-", "_").replace(" ", "_")
        return when (v) {
            "sms", "message", "messages", "text", "texts" -> "sms"
            "call", "calls", "call_log", "phone_call", "phone_calls" -> "call"
            "contact", "contacts" -> "contacts"
            "location", "gps" -> "location"
            "camera" -> "camera"
            "microphone", "mic", "audio", "recorder" -> "microphone"
            "storage", "media", "files", "file", "photos", "gallery" -> "storage"
            "calendar" -> "calendar"
            "sensors", "sensor", "activity", "body_sensors", "health" -> "sensors"
            "phone", "phone_state" -> "phone"
            "overlay", "display_over_other_apps", "draw_over_other_apps", "system_alert_window" -> "overlay"
            "install", "install_packages", "unknown_sources", "sideload", "sideloading" -> "install"
            "usage", "usage_access", "usage_stats" -> "usage"
            "accessibility" -> "accessibility"
            "notification", "notifications", "notification_listener", "notification_access" -> "notifications"
            "device_admin", "deviceadmin", "admin", "device_administrator" -> "device_admin"
            "settings", "write_settings", "system_settings" -> "settings"
            "boot", "startup" -> "boot"
            "apps", "installed_apps", "packages" -> "apps"
            else -> null
        }
    }

    private fun permByPermission(ctx: Context, args: JSONObject): JSONObject {
        val rawGroup = args.optString("permission").trim().ifEmpty { args.optString("group").trim() }
        if (rawGroup.isEmpty()) {
            return fail("permission group do: sms, call, contacts, location, camera, microphone, storage, calendar, accessibility, notifications, device_admin, overlay, install, usage, sensors, phone, settings, apps.")
        }
        val group = normalizeGroup(rawGroup) ?: return fail(
            "Unknown permission group '$rawGroup'. Use: sms, call, contacts, location, camera, microphone, storage, calendar, accessibility, notifications, device_admin, overlay, install, usage, sensors, phone, settings, apps."
        )
        val includeSystem = args.optBoolean("include_system", false)
        val apps = collectApps(ctx, includeSystem)
        val specialTag = when (group) {
            "accessibility" -> "accessibility"
            "notifications" -> "notification_listener"
            "device_admin" -> "device_admin"
            "overlay" -> "overlay"
            "install" -> "install_packages"
            "usage" -> "usage_access"
            else -> ""
        }
        val matched = apps.filter { a ->
            val holdsPerm = a.granted.any { p -> SecurityCore.PERMISSION_RULES[p]?.group == group }
            holdsPerm || (specialTag.isNotEmpty() && specialTag in a.specials)
        }.sortedBy { it.label.lowercase(Locale.ROOT) }
        val sb = StringBuilder()
        if (matched.isEmpty()) {
            sb.append("Koi ${if (includeSystem) "" else "user "}app is group (${SecurityCore.groupLabel(group)}) ka access hold nahi karta.")
        } else {
            sb.append("Apps with ${SecurityCore.groupLabel(group)} access (${matched.size}${if (includeSystem) "" else ", user apps"}):\n")
            matched.take(40).forEach { a ->
                val labels = a.granted
                    .filter { SecurityCore.PERMISSION_RULES[it]?.group == group }
                    .map { SecurityCore.PERMISSION_RULES[it]!!.label }
                    .toMutableList()
                if (specialTag.isNotEmpty() && specialTag in a.specials) {
                    labels.add(SecurityCore.SPECIAL_LABELS[specialTag] ?: specialTag)
                }
                sb.append("- ${a.label} (${a.packageName})")
                if (labels.isNotEmpty()) sb.append(" — ${labels.distinct().joinToString(", ")}")
                sb.append('\n')
            }
            if (matched.size > 40) sb.append("... +${matched.size - 40} more\n")
        }
        val arr = JSONArray()
        matched.take(60).forEach { a ->
            arr.put(
                JSONObject()
                    .put("app", a.label)
                    .put("package", a.packageName)
                    .put("risk", a.report.risk)
                    .put("score", a.report.score)
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("action", "permission")
            .put("group", group)
            .put("total", matched.size)
            .put("apps", arr)
            .put("result", sb.toString().trim())
    }

    private fun permSpecials(ctx: Context, args: JSONObject): JSONObject {
        val includeSystem = args.optBoolean("include_system", true)
        val apps = collectApps(ctx, includeSystem)
        val categories = listOf(
            "accessibility", "notification_listener", "device_admin",
            "overlay", "install_packages", "usage_access"
        )
        val json = JSONObject()
        val sb = StringBuilder("Special access summary:\n")
        for (tag in categories) {
            val names = apps.filter { tag in it.specials }
                .sortedBy { it.label.lowercase(Locale.ROOT) }
                .map { "${it.label} (${it.packageName})" }
            if (names.isEmpty()) {
                sb.append("- ${SecurityCore.SPECIAL_LABELS[tag]}: none\n")
            } else {
                sb.append("- ${SecurityCore.SPECIAL_LABELS[tag]} (${names.size}): ")
                sb.append(names.take(8).joinToString(", "))
                if (names.size > 8) sb.append(" +${names.size - 8} more")
                sb.append('\n')
            }
            json.put(tag, strArray(names))
        }
        return JSONObject()
            .put("ok", true)
            .put("action", "specials")
            .put("specials", json)
            .put("result", sb.toString().trim())
    }

    @Suppress("DEPRECATION")
    private fun collectApps(ctx: Context, includeSystem: Boolean): List<AppSecurity> {
        val pm = ctx.packageManager
        val globalSpecials = globalSpecialMap(ctx)
        val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
        val packages = try {
            pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        } catch (_: Throwable) {
            emptyList()
        }
        val out = ArrayList<AppSecurity>()
        for (pi in packages) {
            val appInfo = pi.applicationInfo ?: continue
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSystem && !includeSystem) continue
            val pkg = pi.packageName ?: continue
            val requested = pi.requestedPermissions ?: emptyArray()
            val flags = pi.requestedPermissionsFlags ?: IntArray(0)
            val perms = ArrayList<Pair<String, Boolean>>()
            val granted = ArrayList<String>()
            val notGranted = ArrayList<String>()
            val seenPerm = HashSet<String>()
            for (i in requested.indices) {
                val name = requested[i] ?: continue
                if (!seenPerm.add(name)) continue
                var isGranted = if (i < flags.size) {
                    (flags[i] and PackageManager.PERMISSION_GRANTED) != 0
                } else {
                    try {
                        pm.checkPermission(name, pkg) == PackageManager.PERMISSION_GRANTED
                    } catch (_: Throwable) {
                        false
                    }
                }
                if (name == SecurityCore.PERM_INTERNET) isGranted = true
                perms.add(name to isGranted)
                if (isGranted) granted.add(name) else notGranted.add(name)
            }
            val specials = LinkedHashSet<String>()
            globalSpecials[pkg]?.let { specials.addAll(it) }
            if (appOps != null) {
                val uid = appInfo.uid
                if (checkOp(appOps, AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, pkg)) specials.add("overlay")
                if (checkOp(appOps, OPSTR_REQUEST_INSTALL_PACKAGES, uid, pkg)) specials.add("install_packages")
                if (checkOp(appOps, AppOpsManager.OPSTR_GET_USAGE_STATS, uid, pkg)) specials.add("usage_access")
            }
            val report = SecurityCore.scorePermissions(perms, specials)
            val label = try {
                pm.getApplicationLabel(appInfo).toString()
            } catch (_: Throwable) {
                pkg
            }
            out.add(AppSecurity(pkg, label, isSystem, granted, notGranted, specials, report))
        }
        return out
    }

    private fun globalSpecialMap(ctx: Context): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        fun add(pkg: String?, tag: String) {
            if (!pkg.isNullOrBlank()) out.getOrPut(pkg) { LinkedHashSet() }.add(tag)
        }
        try {
            val acc = Settings.Secure.getString(
                ctx.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            for (entry in acc.split(':')) {
                val comp = ComponentName.unflattenFromString(entry.trim()) ?: continue
                add(comp.packageName, "accessibility")
            }
        } catch (_: Throwable) {
        }
        try {
            val nl = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty()
            for (entry in nl.split(':')) {
                val comp = ComponentName.unflattenFromString(entry.trim()) ?: continue
                add(comp.packageName, "notification_listener")
            }
        } catch (_: Throwable) {
        }
        try {
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            dpm?.activeAdmins?.forEach { add(it.packageName, "device_admin") }
        } catch (_: Throwable) {
        }
        return out
    }

    @Suppress("DEPRECATION")
    private fun checkOp(appOps: AppOpsManager, op: String, uid: Int, pkg: String): Boolean = try {
        appOps.checkOpNoThrow(op, uid, pkg) == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) {
        false
    }
}
