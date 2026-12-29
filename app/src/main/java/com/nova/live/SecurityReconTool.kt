package com.nova.live

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

object SecurityReconTool {

    private const val PREFS = "nova_security_recon"
    private const val LOG_KEY = "log_v1"
    private const val LOG_MAX = 50
    private const val UA = "Nova/2.53 (Android)"
    private val TIME_FMT = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)
        .withZone(ZoneId.systemDefault())

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun provided(args: JSONObject, vararg names: String): String {
        for (n in names) {
            val v = args.optString(n).trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun addLog(ctx: Context, action: String, target: String, summary: String) {
        try {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val old = try {
                JSONArray(prefs.getString(LOG_KEY, "[]") ?: "[]")
            } catch (_: Throwable) {
                JSONArray()
            }
            val out = JSONArray()
            out.put(
                JSONObject()
                    .put("at", System.currentTimeMillis())
                    .put("action", action)
                    .put("target", target)
                    .put("summary", summary)
            )
            var i = 0
            while (i < old.length() && out.length() < LOG_MAX) {
                old.optJSONObject(i)?.let { out.put(it) }
                i++
            }
            prefs.edit().putString(LOG_KEY, out.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    private fun probe(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "device_audit" }
        return try {
            when (action) {
                "device_audit", "audit", "device", "status" -> deviceAudit(ctx)
                "network_scan", "network", "subnet_scan" -> networkScan(ctx, args)
                "port_scan", "ports", "scan_ports" -> portScan(ctx, args)
                "dns_lookup", "dns", "lookup" -> dnsLookup(ctx, args)
                "whois", "rdap", "domain_info" -> whois(ctx, args)
                "http_headers", "headers", "http_header", "security_headers" -> httpHeaders(ctx, args)
                "apk_audit", "apk", "apk_check" -> apkAudit(ctx, args)
                "log", "history", "logs" -> log(ctx, args)
                else -> fail("Unknown security_recon action: $action. Use device_audit, network_scan, port_scan, dns_lookup, whois, http_headers, apk_audit or log.")
            }
        } catch (t: Throwable) {
            fail("Security recon failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun deviceAudit(ctx: Context): JSONObject {
        val appCtx = ctx.applicationContext
        val foundPaths = SecurityReconCore.rootPathsFound(SecurityReconCore.ROOT_PATHS.filter { File(it).exists() }.toSet())
        val testKeys = (Build.TAGS ?: "").contains("test-keys")
        val rootFound = foundPaths.isNotEmpty() || testKeys
        val resolver = appCtx.contentResolver
        val adbEnabled = try {
            Settings.Global.getInt(resolver, Settings.Global.ADB_ENABLED, 0) == 1
        } catch (_: Throwable) {
            false
        }
        val devOptions = try {
            Settings.Global.getInt(resolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        } catch (_: Throwable) {
            false
        }
        val secureLock = try {
            (appCtx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure
        } catch (_: Throwable) {
            false
        }
        val unknownSources = try {
            Settings.Secure.getInt(resolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 0) == 1
        } catch (_: Throwable) {
            false
        }
        val debuggable = (appCtx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val findings = SecurityReconCore.hardeningFindings(
            adbEnabled = adbEnabled,
            devOptions = devOptions,
            secureLock = secureLock,
            rootFound = rootFound,
            unknownSources = unknownSources,
            debuggable = debuggable
        )
        val score = SecurityReconCore.hardeningScore(findings, rootFound)
        val rootText = when {
            foundPaths.isNotEmpty() -> "mile (${foundPaths.joinToString(", ")})"
            testKeys -> "mile (build test-keys ke saath hai)"
            else -> "nahi mile"
        }
        val lines = mutableListOf<String>()
        lines.add("Device security audit (on-device heuristics):")
        lines.add("Root indicators: $rootText")
        lines.add("USB debugging (ADB): ${if (adbEnabled) "ON" else "OFF"}")
        lines.add("Developer options: ${if (devOptions) "ON" else "OFF"}")
        lines.add("Screen lock: ${if (secureLock) "set hai" else "set nahi hai"}")
        lines.add("Unknown sources / sideload: ${if (unknownSources) "ON" else "OFF"}")
        lines.add("App build: ${if (debuggable) "debuggable (debug build)" else "release"}")
        lines.add("Hardening score: $score/100")
        if (findings.isEmpty()) {
            lines.add("Koi major issue nahi mila. Basic hardening theek lag raha hai.")
        } else {
            lines.add("Findings:")
            findings.forEach { lines.add("- $it") }
        }
        lines.add("Note: ye basic checks hain, full antivirus/malware scan nahi.")
        addLog(appCtx, "device_audit", "this device", "score $score/100, ${findings.size} findings")
        return ok(lines.joinToString("\n")) {
            put("score", score)
            put("rooted", rootFound)
            put("root_paths", JSONArray(foundPaths))
            put("test_keys", testKeys)
            put("adb_enabled", adbEnabled)
            put("developer_options", devOptions)
            put("secure_lock", secureLock)
            put("unknown_sources", unknownSources)
            put("debuggable", debuggable)
            put("findings", JSONArray(findings))
        }
    }

    private fun portSpec(args: JSONObject, fallback: List<Int>): String {
        val raw = provided(args, "ports", "port")
        return when (raw.lowercase(Locale.ROOT)) {
            "" -> fallback.joinToString(",")
            "common" -> SecurityReconCore.COMMON_PORTS.joinToString(",")
            "quick" -> SecurityReconCore.QUICK_PORTS.joinToString(",")
            else -> raw
        }
    }

    private fun networkScan(ctx: Context, args: JSONObject): JSONObject {
        val raw = provided(args, "target", "host", "network", "cidr", "ip")
        if (raw.isEmpty()) {
            return fail("Target ka private subnet ya IP do, jaise target=192.168.1.0/24 (ya 192.168.1.0).")
        }
        val cidr = SecurityReconCore.parseCidr(raw)
            ?: return fail("'$raw' valid IPv4/CIDR nahi hai. Jaise 192.168.1.0/24 ya 192.168.1.10 do.")
        val ip = cidr.first
        val prefix = cidr.second
        if (!SecurityReconCore.isPrivateIp(ip)) {
            return fail("Sirf apne local/private network (192.168.x.x, 10.x.x.x, 172.16-31.x.x) scan kar sakte hain. '$ip' public IP hai, isliye allowed nahi.")
        }
        if (prefix !in 24..30) {
            return fail("Network scan ke liye /24 se /30 tak ka CIDR do (jaise 192.168.1.0/24). /16 jaise bade range allowed nahi.")
        }
        val parsed = SecurityReconCore.parsePorts(portSpec(args, SecurityReconCore.QUICK_PORTS), SecurityReconCore.MAX_PORTS)
        if (parsed.error.isNotEmpty()) return fail(parsed.error)
        if (!args.optBoolean("confirm", false)) {
            return fail("network_scan ek active local network scan hai (${ip}/${prefix}, ports: ${parsed.ports.size}). Confirm karo to dobara call karo confirm=true ke saath.")
        }
        val allTargets = SecurityReconCore.networkTargets(ip, prefix)
        if (allTargets.isEmpty()) {
            return fail("Is target ke liye scan hosts nahi bane. Apne local subnet ka CIDR use karo, jaise 192.168.1.0/24.")
        }
        val maxHosts = args.optInt("max_hosts", 64).coerceIn(1, 254)
        val targets = allTargets.take(maxHosts)
        val timeoutMs = args.optInt("timeout_ms", 150).coerceIn(50, 1500)
        val poolSize = minOf(48, maxOf(2, targets.size * parsed.ports.size))
        val pool = Executors.newFixedThreadPool(poolSize)
        val tasks = mutableListOf<Callable<String?>>()
        for (host in targets) {
            for (port in parsed.ports) {
                tasks.add(
                    Callable {
                        if (probe(host, port, timeoutMs)) "$host|$port" else null
                    }
                )
            }
        }
        val found = mutableListOf<Pair<String, Int>>()
        try {
            val futures = pool.invokeAll(tasks)
            for (f in futures) {
                val r = try {
                    f.get()
                } catch (_: Throwable) {
                    null
                }
                if (r != null) {
                    val parts = r.split('|')
                    if (parts.size == 2) {
                        val p = parts[1].toIntOrNull()
                        if (p != null) found.add(parts[0] to p)
                    }
                }
            }
        } finally {
            pool.shutdownNow()
        }
        fun ipKey(h: String): Long = h.split('.').fold(0L) { acc, s -> (acc shl 8) + (s.toIntOrNull() ?: 0) }
        val grouped = found.groupBy({ it.first }, { it.second })
            .toSortedMap(compareBy { ipKey(it) })
        val lines = mutableListOf<String>()
        lines.add("Network scan: $ip/$prefix — ${targets.size} hosts scanned, ${parsed.ports.size} ports each, timeout ${timeoutMs}ms")
        if (allTargets.size > targets.size) {
            lines.add("Note: ${allTargets.size - targets.size} hosts skip kiye (max_hosts=$maxHosts; badhana ho to max_hosts do).")
        }
        if (grouped.isEmpty()) {
            lines.add("Koi open port nahi mila (scanned ports: ${parsed.ports.joinToString(",")}).")
            lines.add("Host reachable hai ya nahi ye confirm karne ke liye port_scan ya device ke network settings check karo.")
        } else {
            for ((host, ports) in grouped) {
                val desc = ports.sorted().joinToString(", ") { p ->
                    "$p (${SecurityReconCore.serviceName(p)}, risk: ${SecurityReconCore.portRisk(p)})"
                }
                lines.add("$host: $desc")
            }
            lines.add("Total: ${found.size} open ports on ${grouped.size} hosts.")
            val high = found.count { SecurityReconCore.portRisk(it.second) == "high" }
            if (high > 0) lines.add("Warning: $high high-risk service(s) mile (jaise ADB, SMB, RDP, DB ports) — inhe turant band/secure karo.")
        }
        lines.add("Sirf private/local network scan kiya gaya; public IP scan allowed nahi.")
        val arr = JSONArray()
        for ((host, ports) in grouped) {
            for (p in ports.sorted()) {
                arr.put(
                    JSONObject()
                        .put("host", host).put("port", p)
                        .put("service", SecurityReconCore.serviceName(p))
                        .put("risk", SecurityReconCore.portRisk(p))
                )
            }
        }
        addLog(ctx.applicationContext, "network_scan", "$ip/$prefix", "${found.size} open ports on ${grouped.size} hosts (${targets.size} scanned)")
        return ok(lines.joinToString("\n")) {
            put("subnet", "$ip/$prefix")
            put("hosts_scanned", targets.size)
            put("hosts_total", allTargets.size)
            put("port_count", parsed.ports.size)
            put("open_count", found.size)
            put("open_ports", arr)
        }
    }

    private fun portScan(ctx: Context, args: JSONObject): JSONObject {
        val raw = provided(args, "host", "target", "ip", "address")
        if (raw.isEmpty()) return fail("Host do, jaise host=192.168.1.1 (ya localhost).")
        val host = if (raw.equals("localhost", ignoreCase = true)) "127.0.0.1" else raw
        if (!SecurityReconCore.isIpv4(host)) {
            return fail("Host IPv4 ya localhost hona chahiye, jaise 192.168.1.1, 10.0.0.5 ya localhost. Domain names port_scan me allowed nahi.")
        }
        if (!SecurityReconCore.isPrivateIp(host)) {
            return fail("Sirf local/private network hosts scan kar sakte hain (127.x, 10.x, 192.168.x, 172.16-31.x, 169.254.x). '$host' public IP hai, isliye allowed nahi.")
        }
        val fallback = if (args.optBoolean("common", false)) SecurityReconCore.COMMON_PORTS else SecurityReconCore.QUICK_PORTS
        val parsed = SecurityReconCore.parsePorts(portSpec(args, fallback), SecurityReconCore.MAX_PORTS)
        if (parsed.error.isNotEmpty()) return fail(parsed.error)
        if (!args.optBoolean("confirm", false)) {
            return fail("port_scan ek active scan hai (host $host, ${parsed.ports.size} ports). Confirm karo to dobara call karo confirm=true ke saath.")
        }
        val timeoutMs = args.optInt("timeout_ms", 500).coerceIn(100, 3000)
        val poolSize = minOf(48, maxOf(2, parsed.ports.size))
        val pool = Executors.newFixedThreadPool(poolSize)
        val open = mutableListOf<Int>()
        try {
            val futures = parsed.ports.map { p ->
                pool.submit(Callable { if (probe(host, p, timeoutMs)) p else null })
            }
            for (f in futures) {
                val p = try {
                    f.get()
                } catch (_: Throwable) {
                    null
                }
                if (p != null) open.add(p)
            }
        } finally {
            pool.shutdownNow()
        }
        open.sort()
        val lines = mutableListOf<String>()
        lines.add("Port scan: $host — ${parsed.ports.size} ports scanned, timeout ${timeoutMs}ms")
        if (open.isEmpty()) {
            lines.add("Koi open port nahi mila in ports par: ${parsed.ports.joinToString(",")}")
        } else {
            lines.add("Open ports (${open.size}):")
            for (p in open) {
                lines.add("- $p/${SecurityReconCore.serviceName(p)} · risk: ${SecurityReconCore.portRisk(p)}")
            }
            val high = open.count { SecurityReconCore.portRisk(it) == "high" }
            if (high > 0) lines.add("Warning: $high high-risk service(s) exposed hain — zaroorat na ho to inhe band karo.")
        }
        val arr = JSONArray()
        for (p in open) {
            arr.put(
                JSONObject()
                    .put("port", p)
                    .put("service", SecurityReconCore.serviceName(p))
                    .put("risk", SecurityReconCore.portRisk(p))
            )
        }
        addLog(ctx.applicationContext, "port_scan", host, "${open.size}/${parsed.ports.size} ports open")
        return ok(lines.joinToString("\n")) {
            put("host", host)
            put("scanned", parsed.ports.size)
            put("open_count", open.size)
            put("open_ports", arr)
        }
    }

    private fun dnsLookup(ctx: Context, args: JSONObject): JSONObject {
        val raw = provided(args, "domain", "host", "name", "target")
        if (raw.isEmpty()) return fail("Domain ya hostname do, jaise domain=example.com.")
        val domain = SecurityReconCore.normalizeDomain(raw)
            ?: return fail("'$raw' valid domain nahi lagta. Jaise example.com ya https://example.com do.")
        val addrs = try {
            InetAddress.getAllByName(domain)
        } catch (_: UnknownHostException) {
            return fail("DNS resolve nahi hua: '$domain' ka koi A/AAAA record nahi mila. Spelling check karo ya internet connection dekho.")
        } catch (t: Throwable) {
            return fail("DNS lookup fail hua: ${t.message ?: t.javaClass.simpleName}")
        }
        val v4 = addrs.map { it.hostAddress ?: "" }.filter { it.isNotEmpty() && !it.contains(':') }.distinct().sorted()
        val v6 = addrs.map { it.hostAddress ?: "" }.filter { it.contains(':') }.distinct().sorted()
        val lines = mutableListOf<String>()
        lines.add("DNS lookup: $domain (${v4.size + v6.size} address${if (v4.size + v6.size == 1) "" else "es"})")
        if (v4.isNotEmpty()) {
            lines.add("IPv4 (A):")
            v4.forEach { lines.add("- $it") }
        }
        if (v6.isNotEmpty()) {
            lines.add("IPv6 (AAAA):")
            v6.forEach { lines.add("- $it") }
        }
        val arr = JSONArray()
        (v4 + v6).forEach { arr.put(it) }
        addLog(ctx.applicationContext, "dns_lookup", domain, "${v4.size} IPv4, ${v6.size} IPv6")
        return ok(lines.joinToString("\n")) {
            put("domain", domain)
            put("ipv4", JSONArray(v4))
            put("ipv6", JSONArray(v6))
            put("addresses", arr)
        }
    }

    private fun eventsSummary(events: JSONArray?): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (events == null) return out
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            val action = e.optString("eventAction").lowercase(Locale.ROOT)
            val date = e.optString("eventDate")
            if (action.isEmpty() || date.isEmpty()) continue
            val label = when (action) {
                "registration" -> "registered"
                "expiration" -> "expires"
                "last changed" -> "last_changed"
                "last update of rdap database" -> "rdap_updated"
                else -> action.replace(' ', '_')
            }
            val pretty = if (date.length >= 10) date.substring(0, 10) else date
            out.putIfAbsent(label, pretty)
        }
        return out
    }

    private fun whois(ctx: Context, args: JSONObject): JSONObject {
        val raw = provided(args, "domain", "host", "name", "target", "url")
        if (raw.isEmpty()) return fail("Domain do, jaise domain=example.com.")
        val domain = SecurityReconCore.normalizeDomain(raw)
            ?: return fail("'$raw' valid domain nahi lagta. Jaise example.com do.")
        val conn = try {
            URL("https://rdap.org/domain/$domain").openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return fail("RDAP connection ban nahi paya: ${t.message ?: t.javaClass.simpleName}")
        }
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept", "application/rdap+json")
            conn.setRequestProperty("User-Agent", UA)
            val code = conn.responseCode
            if (code != 200) {
                return fail("RDAP/WHOIS lookup fail hua for '$domain' (HTTP $code). Domain valid TLD ke saath hona chahiye, jaise example.com.")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val obj = try {
                JSONObject(body)
            } catch (_: Throwable) {
                return fail("RDAP response parse nahi hua for '$domain'.")
            }
            val ldh = obj.optString("ldhName").substringBefore('.').ifEmpty { domain }
            val statuses = obj.optJSONArray("status")
            val statusList = mutableListOf<String>()
            if (statuses != null) for (i in 0 until statuses.length()) statusList.add(statuses.optString(i))
            val events = eventsSummary(obj.optJSONArray("events"))
            var registrar = ""
            val entities = obj.optJSONArray("entities")
            if (entities != null) {
                for (i in 0 until entities.length()) {
                    val ent = entities.optJSONObject(i) ?: continue
                    val roles = ent.optJSONArray("roles")
                    var isRegistrar = false
                    if (roles != null) for (j in 0 until roles.length()) {
                        if (roles.optString(j).equals("registrar", ignoreCase = true)) isRegistrar = true
                    }
                    if (!isRegistrar) continue
                    val vcard = ent.optJSONArray("vcardArray")
                    val props = vcard?.optJSONArray(1)
                    if (props != null) {
                        for (k in 0 until props.length()) {
                            val prop = props.optJSONArray(k) ?: continue
                            if (prop.optString(0).equals("fn", ignoreCase = true)) {
                                val v = prop.optString(3)
                                if (v.isNotEmpty()) {
                                    registrar = v
                                    break
                                }
                            }
                        }
                    }
                    if (registrar.isNotEmpty()) break
                }
            }
            val nameservers = mutableListOf<String>()
            val nsArr = obj.optJSONArray("nameservers")
            if (nsArr != null) {
                for (i in 0 until nsArr.length()) {
                    val n = nsArr.optJSONObject(i) ?: continue
                    val name = n.optString("ldhName").lowercase(Locale.ROOT)
                    if (name.isNotEmpty()) nameservers.add(name)
                }
            }
            val secureDns = obj.optJSONObject("secureDNS")
            val signed = secureDns?.optBoolean("zoneSigned", false) == true
            val lines = mutableListOf<String>()
            lines.add("WHOIS/RDAP: ${ldh.lowercase(Locale.ROOT)}")
            lines.add("Registrar: ${registrar.ifEmpty { "unknown" }}")
            if (events["registered"] != null) lines.add("Registered: ${events["registered"]}")
            if (events["expires"] != null) lines.add("Expires: ${events["expires"]}")
            if (events["last_changed"] != null) lines.add("Last changed: ${events["last_changed"]}")
            if (statusList.isNotEmpty()) lines.add("Status: ${statusList.joinToString(", ")}")
            lines.add("Nameservers: ${if (nameservers.isEmpty()) "unknown" else nameservers.joinToString(", ")}")
            lines.add("DNSSEC: ${if (signed) "signed" else "unsigned/unknown"}")
            lines.add("Source: RDAP (rdap.org)")
            addLog(ctx.applicationContext, "whois", ldh.lowercase(Locale.ROOT), "registrar: ${registrar.ifEmpty { "unknown" }}, ${statusList.size} statuses")
            return ok(lines.joinToString("\n")) {
                put("domain", ldh.lowercase(Locale.ROOT))
                put("registrar", registrar)
                put("registered", events["registered"] ?: "")
                put("expires", events["expires"] ?: "")
                put("last_changed", events["last_changed"] ?: "")
                put("statuses", JSONArray(statusList))
                put("nameservers", JSONArray(nameservers))
                put("dnssec_signed", signed)
            }
        } catch (t: Throwable) {
            return fail("WHOIS/RDAP lookup fail hua: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            try {
                conn.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    private fun httpHeaders(ctx: Context, args: JSONObject): JSONObject {
        val raw = provided(args, "url", "target", "host")
        if (raw.isEmpty()) return fail("URL do, jaise url=https://example.com.")
        val url = SecurityReconCore.normalizeUrl(raw)
            ?: return fail("'$raw' valid http/https URL nahi hai. Jaise https://example.com do.")
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return fail("URL open nahi hua: ${t.message ?: t.javaClass.simpleName}")
        }
        try {
            conn.connectTimeout = 12000
            conn.readTimeout = 12000
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            val code = conn.responseCode
            val headers = LinkedHashMap<String, String>()
            for ((k, values) in conn.headerFields) {
                if (k == null || values.isEmpty()) continue
                val key = k.trim().lowercase(Locale.ROOT)
                if (key == "null") continue
                headers[key] = values.joinToString(", ")
            }
            val finalUrl = conn.url?.toString() ?: url
            val missing = SecurityReconCore.headerFindings(headers)
            val presentCount = (6 - missing.size).coerceIn(0, 6)
            val server = headers["server"]
            val serverShown = SecurityReconCore.serverDisclosure(server)
            val cookie = headers["set-cookie"]
            val lines = mutableListOf<String>()
            lines.add("HTTP headers: $finalUrl")
            lines.add("Status: $code")
            lines.add("Server header: ${server?.takeIf { it.isNotBlank() } ?: "hidden"}")
            lines.add("Security headers: $presentCount/6 present")
            if (missing.isEmpty()) {
                lines.add("Sab recommended security headers present hain.")
            } else {
                lines.add("Missing headers: ${missing.joinToString(", ")}")
            }
            if (serverShown) {
                lines.add("Note: Server header version disclose kar raha hai; production me hide/clean karna better hai.")
            }
            if (cookie != null) {
                val c = cookie.lowercase(Locale.ROOT)
                val flags = mutableListOf<String>()
                if (!c.contains("secure")) flags.add("Secure")
                if (!c.contains("httponly")) flags.add("HttpOnly")
                if (!c.contains("samesite")) flags.add("SameSite")
                if (flags.isNotEmpty()) lines.add("Cookie note: Set-Cookie me ${flags.joinToString("/")} flag missing lag rahe hain.")
            }
            if (finalUrl.startsWith("http://", ignoreCase = true)) {
                lines.add("Warning: site HTTP par hai (HTTPS nahi); traffic encrypt nahi hota. HTTPS enable karo.")
            }
            val arr = JSONArray()
            missing.forEach { arr.put(it) }
            addLog(ctx.applicationContext, "http_headers", finalUrl, "HTTP $code, $presentCount/6 security headers")
            return ok(lines.joinToString("\n")) {
                put("url", finalUrl)
                put("status", code)
                put("security_headers_present", presentCount)
                put("missing_headers", arr)
                put("server", server ?: "")
                put("server_disclosed", serverShown)
            }
        } catch (t: Throwable) {
            return fail("URL fetch fail hua: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            try {
                conn.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    private fun apkAudit(ctx: Context, args: JSONObject): JSONObject {
        val path = provided(args, "path", "apk", "file")
        if (path.isEmpty()) return fail("APK ka full path do, jaise path=/storage/emulated/0/Download/app.apk.")
        val file = File(path)
        if (!file.exists() || !file.isFile) return fail("APK file nahi mili: $path")
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_PERMISSIONS
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES or PackageManager.GET_PERMISSIONS
        }
        val info = try {
            pm.getPackageArchiveInfo(file.absolutePath, flags)
        } catch (t: Throwable) {
            return fail("APK parse nahi hua: ${t.message ?: t.javaClass.simpleName}")
        } ?: return fail("APK parse nahi hua — file corrupt hai ya valid APK nahi hai.")
        val appInfo = info.applicationInfo
            ?: return fail("APK me application info nahi mili — valid APK nahi lagta.")
        val pkg = info.packageName ?: "unknown"
        val versionName = info.versionName ?: "?"
        val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        val debuggable = (appInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val requested = info.requestedPermissions?.filterNotNull()?.toList() ?: emptyList()
        val risky = SecurityReconCore.riskyPermissions(requested)
        val risk = SecurityReconCore.permissionRisk(risky.size)
        val findings = SecurityReconCore.hardeningFindings(
            adbEnabled = false,
            devOptions = false,
            secureLock = true,
            rootFound = false,
            unknownSources = false,
            debuggable = debuggable
        )
        val score = SecurityReconCore.hardeningScore(findings, false)
        val certSha = try {
            val bytes: ByteArray? = if (Build.VERSION.SDK_INT >= 28) {
                val si = info.signingInfo
                when {
                    si == null -> null
                    si.hasMultipleSigners() -> si.apkContentsSigners?.firstOrNull()?.toByteArray()
                    else -> si.signingCertificateHistory?.lastOrNull()?.toByteArray()
                }
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            bytes?.let { raw ->
                MessageDigest.getInstance("SHA-256").digest(raw)
                    .joinToString(":") { b -> "%02X".format(b) }
            }
        } catch (_: Throwable) {
            null
        }
        val lines = mutableListOf<String>()
        lines.add("APK audit: $pkg v$versionName (versionCode $versionCode)")
        lines.add("File: ${file.name} (${file.length() / 1024} KB)")
        lines.add("Debuggable: ${if (debuggable) "HAAN — release build me debuggable nahi hona chahiye" else "nahi"}")
        lines.add("Permissions: ${requested.size} total, ${risky.size} high-risk (risk: $risk)")
        if (risky.isEmpty()) {
            lines.add("Koi high-risk permission nahi mila.")
        } else {
            lines.add("High-risk permissions:")
            risky.forEach { lines.add("- $it") }
        }
        lines.add("Signing cert SHA-256: ${certSha ?: "archive se nahi mila"}")
        lines.add("APK security score: $score/100")
        if (findings.isNotEmpty()) {
            lines.add("Findings:")
            findings.forEach { lines.add("- $it") }
        }
        val arr = JSONArray()
        risky.forEach { arr.put(it) }
        addLog(ctx.applicationContext, "apk_audit", pkg, "v$versionName, ${risky.size} high-risk perms, score $score/100")
        return ok(lines.joinToString("\n")) {
            put("package", pkg)
            put("version_name", versionName)
            put("version_code", versionCode)
            put("debuggable", debuggable)
            put("permissions_total", requested.size)
            put("risky_permissions", arr)
            put("permission_risk", risk)
            put("score", score)
            put("cert_sha256", certSha ?: "")
        }
    }

    private fun log(ctx: Context, args: JSONObject): JSONObject {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(LOG_KEY, "[]") ?: "[]")
        } catch (_: Throwable) {
            JSONArray()
        }
        if (arr.length() == 0) {
            return ok("Abhi tak koi security recon run nahi hua. 'security_recon action=device_audit' se shuru karo.") {
                put("count", 0)
                put("entries", JSONArray())
            }
        }
        val limit = args.optInt("limit", 10).coerceIn(1, LOG_MAX)
        val lines = mutableListOf<String>()
        lines.add("Security recon history (recent ${minOf(limit, arr.length())} of ${arr.length()}):")
        val out = JSONArray()
        for (i in 0 until minOf(limit, arr.length())) {
            val e = arr.optJSONObject(i) ?: continue
            val at = e.optLong("at", 0L)
            val whenText = if (at > 0) TIME_FMT.format(Instant.ofEpochMilli(at)) else "?"
            lines.add("${i + 1}. $whenText — ${e.optString("action")} · ${e.optString("target")} · ${e.optString("summary")}")
            out.put(e)
        }
        return ok(lines.joinToString("\n")) {
            put("count", arr.length())
            put("entries", out)
        }
    }
}
