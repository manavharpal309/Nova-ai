package com.nova.live

object SecurityReconCore {

    const val MAX_PORTS = 128

    val COMMON_PORTS = listOf(
        21, 22, 23, 25, 53, 80, 110, 139, 143, 443, 445, 587, 993, 995,
        1433, 1521, 2049, 2375, 3306, 3389, 5432, 5555, 5900, 6379,
        8080, 8443, 9200, 27017
    )

    val QUICK_PORTS = listOf(22, 53, 80, 443, 445, 3389, 5555, 8080)

    val ROOT_PATHS = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
        "/data/local/su", "/data/local/bin/su", "/data/local/xbin/su",
        "/system/bin/failsafe/su", "/system/sd/xbin/su", "/system/bin/.ext/su",
        "/system/app/Superuser.apk", "/system/app/SuperSU.apk"
    )

    val HIGH_RISK_PERMS = setOf(
        "android.permission.READ_SMS",
        "android.permission.RECEIVE_SMS",
        "android.permission.SEND_SMS",
        "android.permission.RECORD_AUDIO",
        "android.permission.CAMERA",
        "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.READ_CONTACTS",
        "android.permission.CALL_PHONE",
        "android.permission.READ_CALL_LOG",
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.REQUEST_INSTALL_PACKAGES",
        "android.permission.QUERY_ALL_PACKAGES",
        "android.permission.MANAGE_EXTERNAL_STORAGE",
        "android.permission.PACKAGE_USAGE_STATS",
        "android.permission.WRITE_SETTINGS",
        "android.permission.BIND_DEVICE_ADMIN"
    )

    private val SERVICE_NAMES = mapOf(
        21 to "ftp", 22 to "ssh", 23 to "telnet", 25 to "smtp", 53 to "dns",
        80 to "http", 110 to "pop3", 139 to "netbios", 143 to "imap",
        443 to "https", 445 to "smb", 587 to "submission", 993 to "imaps",
        995 to "pop3s", 1433 to "mssql", 1521 to "oracle", 2049 to "nfs",
        2375 to "docker", 3306 to "mysql", 3389 to "rdp", 5432 to "postgres",
        5555 to "adb", 5900 to "vnc", 6379 to "redis", 8080 to "http-alt",
        8443 to "https-alt", 9200 to "elasticsearch", 27017 to "mongodb"
    )

    private val HIGH_RISK_PORTS = setOf(
        21, 23, 135, 139, 445, 1433, 1521, 2375, 3306, 3389, 5432, 5555,
        5900, 6379, 9200, 27017
    )

    private val MEDIUM_RISK_PORTS = setOf(22, 25, 53, 110, 143, 587, 993, 995, 2049, 8080, 8443)

    private val SECURITY_HEADERS = listOf(
        "strict-transport-security",
        "content-security-policy",
        "x-frame-options",
        "x-content-type-options",
        "referrer-policy",
        "permissions-policy"
    )

    data class ParsedPorts(val ports: List<Int>, val error: String = "")

    fun serviceName(port: Int): String = SERVICE_NAMES[port] ?: "unknown"

    fun portRisk(port: Int): String = when {
        port in HIGH_RISK_PORTS -> "high"
        port in MEDIUM_RISK_PORTS -> "medium"
        else -> "low"
    }

    fun parsePorts(spec: String, max: Int = MAX_PORTS): ParsedPorts {
        val limit = max.coerceIn(1, MAX_PORTS)
        val raw = spec.trim()
        if (raw.isEmpty()) return ParsedPorts(emptyList(), "ports spec khali hai")
        val out = LinkedHashSet<Int>()
        for (part in raw.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }) {
            val range = Regex("^(\\d{1,5})\\s*-\\s*(\\d{1,5})$").matchEntire(part)
            if (range != null) {
                val from = range.groupValues[1].toIntOrNull()
                val to = range.groupValues[2].toIntOrNull()
                if (from == null || to == null || from !in 1..65535 || to !in 1..65535) {
                    return ParsedPorts(emptyList(), "Port range galat hai: $part")
                }
                if (from > to) return ParsedPorts(emptyList(), "Port range ulta hai: $part")
                for (p in from..to) {
                    if (out.size >= limit) {
                        return ParsedPorts(emptyList(), "Ek baar me max $limit ports scan kar sakte hain")
                    }
                    out.add(p)
                }
            } else {
                val p = part.toIntOrNull()
                if (p == null || p !in 1..65535) return ParsedPorts(emptyList(), "Port galat hai: $part")
                if (p !in out && out.size >= limit) {
                    return ParsedPorts(emptyList(), "Ek baar me max $limit ports scan kar sakte hain")
                }
                out.add(p)
            }
        }
        if (out.isEmpty()) return ParsedPorts(emptyList(), "Koi port nahi mila")
        return ParsedPorts(out.toList())
    }

    fun isIpv4(raw: String): Boolean {
        val parts = raw.trim().split('.')
        if (parts.size != 4) return false
        return parts.all { p ->
            p.isNotEmpty() && p.all { it.isDigit() } && (p.toIntOrNull() ?: -1) in 0..255
        }
    }

    private fun ipToLong(ip: String): Long {
        val parts = ip.trim().split('.')
        var value = 0L
        for (p in parts) value = (value shl 8) or (p.toLong() and 0xFF)
        return value and 0xFFFFFFFFL
    }

    private fun longToIp(value: Long): String {
        val v = value and 0xFFFFFFFFL
        return "${(v shr 24) and 0xFF}.${(v shr 16) and 0xFF}.${(v shr 8) and 0xFF}.${v and 0xFF}"
    }

    fun isPrivateIp(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h == "localhost") return true
        val clean = h.removePrefix("[").removeSuffix("]")
        if (!isIpv4(clean)) return false
        val parts = clean.split('.').map { it.toInt() }
        val a = parts[0]
        val b = parts[1]
        return when {
            a == 10 -> true
            a == 127 -> true
            a == 169 && b == 254 -> true
            a == 172 && b in 16..31 -> true
            a == 192 && b == 168 -> true
            else -> false
        }
    }

    fun parseCidr(raw: String): Pair<String, Int>? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val slash = text.indexOf('/')
        val ip = (if (slash >= 0) text.substring(0, slash) else text).trim()
        if (!isIpv4(ip)) return null
        val prefix = if (slash >= 0) {
            text.substring(slash + 1).trim().toIntOrNull() ?: return null
        } else {
            24
        }
        if (prefix !in 0..32) return null
        return ip to prefix
    }

    fun networkTargets(ip: String, prefix: Int = 24): List<String> {
        if (!isIpv4(ip) || !isPrivateIp(ip)) return emptyList()
        if (ip.startsWith("127.")) return emptyList()
        if (prefix !in 24..30) return emptyList()
        val ipLong = ipToLong(ip)
        val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val base = ipLong and mask
        val size = 1L shl (32 - prefix)
        val out = mutableListOf<String>()
        var i = 1L
        while (i < size - 1) {
            out.add(longToIp(base + i))
            i++
        }
        return out
    }

    fun normalizeDomain(raw: String): String? {
        var text = raw.trim().lowercase()
        if (text.isEmpty()) return null
        if (text.contains("://")) text = text.substringAfter("://")
        text = text.substringBefore('/').substringBefore('?').substringBefore('#')
        text = text.substringAfter('@').substringBefore(':')
        text = text.trimEnd('.')
        if (text.startsWith("www.")) text = text.removePrefix("www.")
        if (text.length !in 4..253) return null
        val labels = text.split('.')
        if (labels.size < 2) return null
        val labelRe = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
        if (!labels.all { labelRe.matches(it) }) return null
        if (!labels.last().all { it.isLetter() } || labels.last().length < 2) return null
        return text
    }

    fun hostFromUrl(raw: String): String? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        if (!text.contains("://")) text = "https://$text"
        val afterScheme = text.substringAfter("://")
        var host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        host = host.substringAfter('@')
        if (host.startsWith("[")) return null
        host = host.substringBefore(':').lowercase().trimEnd('.')
        if (host.isEmpty()) return null
        if (host == "localhost" || isIpv4(host)) return host
        return normalizeDomain(host)
    }

    fun normalizeUrl(raw: String): String? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        if (!text.contains("://")) text = "https://$text"
        val scheme = text.substringBefore("://").lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host = hostFromUrl(text) ?: return null
        return text.replaceFirst(Regex("^[A-Za-z]+://"), "$scheme://")
    }

    fun headerFindings(headers: Map<String, String>): List<String> {
        val keys = headers.keys.map { it.trim().lowercase() }.toSet()
        return SECURITY_HEADERS.filter { it !in keys }
    }

    fun serverDisclosure(server: String?): Boolean = !server.isNullOrBlank()

    fun rootPathsFound(existing: Set<String>): List<String> =
        ROOT_PATHS.filter { it in existing }

    fun hardeningFindings(
        adbEnabled: Boolean,
        devOptions: Boolean,
        secureLock: Boolean,
        rootFound: Boolean,
        unknownSources: Boolean,
        debuggable: Boolean = false
    ): List<String> {
        val out = mutableListOf<String>()
        if (rootFound) out.add("Root indicators mile (su binary / test-keys): device rooted lag raha hai, banking aur payment apps ke liye risk hai.")
        if (debuggable) out.add("App debuggable build hai: production build install karo.")
        if (adbEnabled) out.add("USB debugging (ADB) ON hai: koi bhi PC phone access kar sakta hai. Zaroorat na ho to OFF karo.")
        if (devOptions) out.add("Developer options ON hain: zaroorat na ho to OFF karo.")
        if (!secureLock) out.add("Screen lock set nahi hai: device unlock hone par data unprotected hai.")
        if (unknownSources) out.add("Unknown sources / sideload ON hai: sirf trusted APK install karo.")
        return out
    }

    fun hardeningScore(findings: List<String>, rootFound: Boolean): Int {
        var score = 100
        for (f in findings) {
            score -= when {
                f.contains("Root", ignoreCase = true) -> 30
                f.contains("ADB", ignoreCase = true) -> 20
                f.contains("Screen lock", ignoreCase = true) -> 20
                f.contains("sideload", ignoreCase = true) -> 12
                f.contains("Developer", ignoreCase = true) -> 8
                f.contains("debuggable", ignoreCase = true) -> 15
                else -> 10
            }
        }
        if (rootFound) score = minOf(score, 40)
        return score.coerceIn(0, 100)
    }

    fun riskyPermissions(permissions: List<String>): List<String> =
        permissions.map { it.trim() }.filter { it in HIGH_RISK_PERMS }.distinct()

    fun permissionRisk(count: Int): String = when {
        count >= 5 -> "high"
        count >= 2 -> "medium"
        count == 1 -> "low"
        else -> "none"
    }
}
