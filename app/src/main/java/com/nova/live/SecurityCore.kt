package com.nova.live

import java.util.Locale
import kotlin.math.roundToInt

object SecurityCore {

    data class LinkCheck(
        val normalizedUrl: String,
        val host: String,
        val registrableDomain: String,
        val scheme: String,
        val score: Int,
        val verdict: String,
        val flags: List<String>,
        val reasons: List<String>
    )

    data class PermissionRule(val label: String, val group: String, val weight: Int)

    data class PermissionReport(
        val score: Int,
        val risk: String,
        val findings: List<String>,
        val grantedGroups: List<String>
    )

    const val PERM_INTERNET = "android.permission.INTERNET"

    private val DANGEROUS_SCHEMES = setOf(
        "javascript", "data", "vbscript", "file", "intent", "content", "blob",
        "about", "chrome", "android-app", "shell", "jar"
    )

    private val SUSPICIOUS_TLDS = setOf(
        "xyz", "top", "club", "site", "online", "live", "icu", "vip", "buzz",
        "monster", "cfd", "sbs", "cyou", "rest", "quest", "bond", "hair",
        "beauty", "skin", "makeup", "cam", "date", "download", "stream", "gq",
        "ml", "ga", "cf", "tk", "work", "click", "link", "info", "pro", "best",
        "life", "world", "today", "space", "website", "fun", "store", "shop",
        "ltd", "gold", "ink", "rules", "loan", "mom", "dad", "win", "bid",
        "racing", "party", "trade", "science", "review", "country", "cricket",
        "faith", "dance", "men", "webcam", "kim", "fit", "host", "press", "uno",
        "support", "help", "security", "verify", "bank", "pay", "money",
        "finance", "capital", "credit", "cash", "exchange"
    )

    private val TWO_LEVEL_SUFFIXES = setOf(
        "co.in", "net.in", "org.in", "gov.in", "ac.in", "nic.in", "res.in",
        "edu.in", "co.uk", "org.uk", "ac.uk", "gov.uk", "co.jp", "ne.jp",
        "com.au", "net.au", "org.au", "com.br", "com.pk", "com.bd", "com.np",
        "co.za", "com.sg", "com.my", "co.id", "com.sa", "com.ae", "co.kr",
        "com.mx", "com.tr", "com.ng", "co.ke", "com.ph", "com.vn", "com.ar"
    )

    private val BRAND_DOMAINS: Map<String, Set<String>> = mapOf(
        "paytm" to setOf("paytm.com", "paytmbank.com", "paytmmall.com", "paytminsider.com"),
        "phonepe" to setOf("phonepe.com"),
        "google" to setOf(
            "google.com", "google.co.in", "google.co.uk", "google.de", "google.fr",
            "google.ca", "google.com.au", "google.co.jp", "google.ae",
            "google.com.sg", "google.co.za", "google.com.br", "google.com.mx",
            "gmail.com", "youtube.com", "youtu.be", "android.com"
        ),
        "gmail" to setOf("gmail.com", "google.com", "google.co.in"),
        "youtube" to setOf("youtube.com", "youtu.be"),
        "amazon" to setOf(
            "amazon.in", "amazon.com", "amazon.co.uk", "amazon.de", "amazon.fr",
            "amazon.it", "amazon.es", "amazon.ca", "amazon.com.au", "amazon.co.jp",
            "amazon.sg", "amazon.ae", "amazon.sa", "amazon.eg", "amazon.nl",
            "amazon.se", "amazon.pl", "amazonpay.in", "amzn.to", "a.co",
            "primevideo.com", "audible.in", "audible.com"
        ),
        "flipkart" to setOf("flipkart.com", "fkrt.it", "myntra.com"),
        "netflix" to setOf("netflix.com"),
        "spotify" to setOf("spotify.com", "spoti.fi"),
        "instagram" to setOf("instagram.com", "instagr.am"),
        "facebook" to setOf("facebook.com", "fb.com", "fb.me", "messenger.com", "m.me"),
        "whatsapp" to setOf("whatsapp.com", "wa.me", "whatsapp.net"),
        "telegram" to setOf("telegram.org", "t.me", "telegram.me", "telegram.dog"),
        "twitter" to setOf("twitter.com", "x.com", "t.co"),
        "linkedin" to setOf("linkedin.com", "lnkd.in"),
        "microsoft" to setOf(
            "microsoft.com", "live.com", "office.com", "outlook.com", "msn.com",
            "bing.com", "microsoftonline.com", "xbox.com", "skype.com",
            "onedrive.com", "sharepoint.com"
        ),
        "apple" to setOf("apple.com", "icloud.com", "apple.co", "itunes.com", "me.com"),
        "sbi" to setOf("onlinesbi.sbi", "onlinesbi.com", "sbi.co.in", "sbicard.com", "sbisecurities.in"),
        "hdfc" to setOf("hdfcbank.com", "hdfc.com", "hdfclife.com", "hdfcsec.com", "hdfcergo.com"),
        "icici" to setOf("icicibank.com", "icicidirect.com", "icicilombard.com", "iciciprulife.com"),
        "axis" to setOf("axisbank.com", "axismf.com"),
        "kotak" to setOf("kotak.com", "kotakbank.com", "kotaksecurities.com", "kotaklife.com", "kotakmf.com"),
        "pnb" to setOf("pnbindia.in", "pnb.bank.in"),
        "bankofbaroda" to setOf("bankofbaroda.in", "bankofbaroda.com"),
        "irctc" to setOf("irctc.co.in", "irctc.com", "indianrail.gov.in"),
        "zerodha" to setOf("zerodha.com", "kite.trade"),
        "groww" to setOf("groww.in"),
        "upstox" to setOf("upstox.com"),
        "cred" to setOf("cred.club"),
        "uidai" to setOf("uidai.gov.in"),
        "aadhaar" to setOf("uidai.gov.in"),
        "digilocker" to setOf("digilocker.gov.in"),
        "epfo" to setOf("epfindia.gov.in", "epfindia.com"),
        "incometax" to setOf("incometax.gov.in", "incometaxindia.gov.in"),
        "indiapost" to setOf("indiapost.gov.in", "indiapost.com"),
        "lic" to setOf("licindia.in", "licindia.com"),
        "swiggy" to setOf("swiggy.com", "swiggy.in"),
        "zomato" to setOf("zomato.com"),
        "ola" to setOf("olacabs.com", "ola.com"),
        "uber" to setOf("uber.com"),
        "myntra" to setOf("myntra.com"),
        "meesho" to setOf("meesho.com"),
        "nykaa" to setOf("nykaa.com"),
        "ajio" to setOf("ajio.com"),
        "tataneu" to setOf("tataneu.com"),
        "tata" to setOf(
            "tata.com", "tatamotors.com", "tatacliq.com", "tatasky.com",
            "tatapower.com", "tatasteel.com", "tcs.com", "tatadigital.com"
        ),
        "reliance" to setOf("ril.com", "relianceretail.com"),
        "mobikwik" to setOf("mobikwik.com"),
        "freecharge" to setOf("freecharge.in"),
        "policybazaar" to setOf("policybazaar.com"),
        "bigbasket" to setOf("bigbasket.com"),
        "blinkit" to setOf("blinkit.com"),
        "zepto" to setOf("zepto.co.in"),
        "dmart" to setOf("dmart.in", "dmartready.com"),
        "urbancompany" to setOf("urbancompany.com"),
        "github" to setOf("github.com"),
        "discord" to setOf("discord.com", "discord.gg", "discordapp.com"),
        "steam" to setOf("steampowered.com", "steamcommunity.com", "steamgames.com"),
        "paypal" to setOf("paypal.com", "paypal.me"),
        "binance" to setOf("binance.com"),
        "coinbase" to setOf("coinbase.com"),
        "visa" to setOf("visa.com"),
        "mastercard" to setOf("mastercard.com"),
        "jio" to setOf("jio.com", "jiomart.com", "myjio.com"),
        "airtel" to setOf("airtel.in", "airtel.com"),
        "vodafone" to setOf("vodafone.in", "vodafoneidea.com", "vi.in"),
        "bsnl" to setOf("bsnl.co.in", "bsnl.in"),
        "snapchat" to setOf("snapchat.com"),
        "reddit" to setOf("reddit.com"),
        "pinterest" to setOf("pinterest.com"),
        "adobe" to setOf("adobe.com"),
        "dropbox" to setOf("dropbox.com"),
        "booking" to setOf("booking.com"),
        "makemytrip" to setOf("makemytrip.com"),
        "indigo" to setOf("goindigo.in"),
        "dhl" to setOf("dhl.com"),
        "fedex" to setOf("fedex.com"),
        "bluedart" to setOf("bluedart.com"),
        "truecaller" to setOf("truecaller.com"),
        "samsung" to setOf("samsung.com"),
        "oneplus" to setOf("oneplus.in", "oneplus.com"),
        "xiaomi" to setOf("mi.com", "mi.co.in", "xiaomi.com")
    )

    private val AMBIGUOUS_BRANDS = setOf(
        "apple", "visa", "axis", "cred", "ola", "uber", "steam", "booking",
        "dhl", "tata", "lic"
    )

    private val SHORTENERS = setOf(
        "bit.ly", "tinyurl.com", "cutt.ly", "rb.gy", "shorturl.at", "is.gd",
        "ow.ly", "buff.ly", "rebrand.ly", "tiny.cc", "s.id", "t.ly", "v.gd",
        "qps.ru", "clck.ru", "shorte.st", "adf.ly", "bl.ink", "soo.gd",
        "shrtco.de", "bit.do", "mcaf.ee", "x.co", "u.nu", "su.pr", "snip.ly",
        "short.link", "shorturl.com", "tinyurl.in", "tinu.be", "goo.gl"
    )

    private val HOST_KEYWORDS = setOf(
        "login", "signin", "verify", "verification", "secure", "security",
        "account", "update", "kyc", "otp", "bank", "banking", "wallet", "pay",
        "payment", "refund", "prize", "reward", "winner", "lottery", "free",
        "gift", "offer", "claim", "support", "helpdesk", "customer", "care",
        "alert", "blocked", "suspend", "suspended", "unlock", "recharge",
        "billing", "invoice", "netbanking", "password", "pin", "aadhaar", "pan",
        "debit", "credit", "card", "loan", "emi", "cashback", "lucky", "bonus",
        "income", "tax", "safe", "help"
    )

    private val PATH_KEYWORDS = setOf(
        "login", "signin", "sign", "verify", "verification", "kyc", "otp",
        "account", "update", "bank", "banking", "wallet", "pay", "payment",
        "upi", "refund", "prize", "reward", "offer", "gift", "claim", "support",
        "helpdesk", "secure", "password", "pin", "netbanking", "aadhaar", "pan",
        "card", "loan", "emi", "cashback", "lucky", "bonus", "invoice",
        "billing", "wp-admin"
    )

    private val DANGEROUS_EXT = setOf(
        "apk", "apks", "xapk", "exe", "msi", "bat", "cmd", "scr", "jar", "vbs",
        "ps1", "hta", "pif", "cpl", "msc", "lnk", "dll", "xll", "dmg", "iso"
    )

    private val ARCHIVE_EXT = setOf("zip", "rar", "7z", "tar", "gz")

    private val BARE_TLDS = setOf(
        "com", "in", "org", "net", "co", "io", "ai", "app", "dev", "me",
        "info", "biz", "us", "uk", "xyz", "online", "site", "club", "top",
        "live", "icu", "vip", "buzz", "monster", "shop", "store", "link",
        "click", "work", "pro", "life", "world", "today", "space", "website",
        "fun", "win", "bid", "gq", "ml", "ga", "cf", "tk", "ly", "gl", "be",
        "to", "cc", "tv", "ru", "cn", "de", "fr", "jp", "au", "ca", "sg",
        "ae", "sa", "pk", "bd", "np", "lk", "id", "my", "ph", "vn", "za",
        "ng", "ke", "br", "mx", "es", "it", "nl", "se", "no", "fi", "dk",
        "pl", "tr", "ir", "gov", "edu", "mil", "xxx", "sbs", "cfd", "cyou",
        "rest", "quest", "bond", "cam", "date", "download", "stream", "loan",
        "mom", "dad", "racing", "party", "trade", "science", "review",
        "country", "cricket", "faith", "dance", "men", "webcam", "kim", "fit",
        "host", "press", "uno", "support", "help", "security", "bank", "pay",
        "money", "finance", "capital", "credit", "cash", "exchange", "tech",
        "cloud", "digital", "agency", "solutions", "services", "email", "one"
    )

    private val URL_REGEX = Regex(
        "(?i)(?:https?://|www\\.)[^\\s<>\"'`,;\\[\\]{}|\\\\^]+|" +
            "(?:[a-z0-9](?:[a-z0-9\\-]{0,61}[a-z0-9])?\\.)+[a-z]{2,24}(?:/[^\\s<>\"'`,;\\[\\]{}|\\\\^]*)?"
    )

    private val TRUST_SUFFIXES = listOf(
        ".gov", ".gov.in", ".nic.in", ".ac.in", ".res.in", ".edu.in", ".edu",
        ".mil", ".mil.in", ".gov.uk", ".ac.uk", ".gov.au", ".edu.au"
    )

    private fun tokensOf(text: String): List<String> =
        text.lowercase(Locale.ROOT).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    private fun isTrustedDomain(reg: String): Boolean {
        if (reg.isEmpty()) return false
        return TRUST_SUFFIXES.any { reg == it.trimStart('.') || reg.endsWith(it) }
    }

    fun registrableDomain(hostRaw: String): String {
        val host = hostRaw.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty()) return ""
        if (host == "localhost" || host.contains(':')) return host
        val labels = host.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return labels.joinToString(".")
        if (labels.size == 4 && labels.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }) return host
        val suffix = labels.takeLast(2).joinToString(".")
        return if (suffix in TWO_LEVEL_SUFFIXES) labels.takeLast(3).joinToString(".")
        else labels.takeLast(2).joinToString(".")
    }

    fun verdictFor(score: Int): String = when {
        score >= 60 -> "dangerous"
        score >= 28 -> "suspicious"
        else -> "safe"
    }

    fun scanLink(raw: String): LinkCheck {
        val input = raw.trim()
        if (input.isEmpty()) {
            return LinkCheck("", "", "", "", 0, "safe", emptyList(), listOf("Empty URL"))
        }
        val lower = input.lowercase(Locale.ROOT)
        val flags = LinkedHashSet<String>()
        val reasons = mutableListOf<String>()
        var score = 0

        var scheme = ""
        val schemeMatch = Regex("^([a-z][a-z0-9+.\\-]*):").find(lower)
        if (schemeMatch != null) {
            val cand = schemeMatch.groupValues[1]
            val after = lower.substring(schemeMatch.range.last + 1)
            if (after.startsWith("//") || (!cand.contains('.') && cand != "localhost")) {
                scheme = cand
            }
        }

        if (scheme.isNotEmpty() && scheme != "http" && scheme != "https") {
            val dangerous = scheme in DANGEROUS_SCHEMES
            if (dangerous) {
                score += 85
                flags.add("dangerous_scheme")
                reasons.add("Dangerous '$scheme:' scheme can run code or open local content")
            } else {
                score += 40
                flags.add("non_web_scheme")
                reasons.add("Non-web '$scheme:' scheme is not a normal website link")
            }
            score = score.coerceIn(0, 100)
            return LinkCheck(input, "", "", scheme, score, verdictFor(score), flags.toList(), reasons)
        }

        val withoutScheme = when {
            scheme.isNotEmpty() -> lower.substringAfter(':', "").trimStart('/')
            lower.startsWith("//") -> lower.drop(2)
            else -> lower
        }
        if (scheme == "http") {
            score += 12
            flags.add("http_only")
            reasons.add("Uses unencrypted http:// instead of https://")
        } else if (scheme.isEmpty()) {
            score += 5
            flags.add("no_scheme")
            reasons.add("No http/https scheme in the link")
        }

        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val rest = if (withoutScheme.length > authority.length) withoutScheme.substring(authority.length) else ""
        val pathOnly = rest.substringBefore('#').substringBefore('?')

        var hostPort = authority
        var userinfo = ""
        val at = authority.lastIndexOf('@')
        if (at >= 0) {
            userinfo = authority.substring(0, at)
            hostPort = authority.substring(at + 1)
            score += 55
            flags.add("userinfo")
            reasons.add("Text before '@' disguises the real website host")
        }

        var host = hostPort
        var portText = ""
        if (hostPort.startsWith("[")) {
            val end = hostPort.indexOf(']')
            if (end > 0) {
                host = hostPort.substring(1, end)
                val afterBracket = hostPort.substring(end + 1)
                if (afterBracket.startsWith(":")) portText = afterBracket.drop(1)
            }
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon > 0) {
                val maybePort = hostPort.substring(colon + 1)
                if (maybePort.isNotEmpty() && maybePort.all { it.isDigit() }) {
                    host = hostPort.substring(0, colon)
                    portText = maybePort
                }
            }
        }
        host = host.trim().trimEnd('.')

        val labels = host.split('.').filter { it.isNotEmpty() }
        val isIpv4 = labels.size == 4 && labels.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }
        val isIpv6 = host.contains(':')
        val isIp = isIpv4 || isIpv6
        val reg = registrableDomain(host)

        if (host.isEmpty()) {
            score += 30
            flags.add("no_host")
            reasons.add("No website host found in the link")
        } else {
            if (host == "localhost" || host.endsWith(".localhost")) {
                score += 30
                flags.add("local_host")
                reasons.add("Link points to localhost")
            } else if (isIp) {
                score += 35
                flags.add("ip_host")
                reasons.add("Uses a raw IP address instead of a domain name")
            } else if (!host.contains('.')) {
                score += 30
                flags.add("local_host")
                reasons.add("Host '$host' has no domain ending")
            }
        }

        if (host.contains("xn--") || host.any { it.code > 127 }) {
            score += 40
            flags.add("punycode_or_unicode")
            reasons.add("Domain uses encoded or non-English characters (lookalike risk)")
        }

        val port = portText.toIntOrNull()
        if (port != null && port > 0 && port != 80 && port != 443) {
            score += 15
            flags.add("unusual_port")
            reasons.add("Uses unusual port $port")
        }
        if (host.contains('_')) {
            score += 10
            flags.add("underscore_host")
            reasons.add("Host contains an underscore")
        }

        if (reg.isNotEmpty() && reg in SHORTENERS) {
            score += 30
            flags.add("shortener")
            reasons.add("URL shortener hides the real destination")
        }

        val hostTokens = tokensOf(host)
        val hostCompact = host.replace("-", "").replace("_", "")
        val pathTokens = tokensOf(rest)
        val userinfoTokens = tokensOf(userinfo)
        val pathCompact = rest.replace("-", "").replace("_", "")

        var officialBrand: String? = null
        var impersonated: String? = null
        var impersonatedOfficial = ""
        for ((brand, domains) in BRAND_DOMAINS) {
            if (reg in domains) {
                officialBrand = brand
                break
            }
            val ambiguous = brand in AMBIGUOUS_BRANDS
            val inHost = if (ambiguous) brand in hostTokens else hostCompact.contains(brand)
            val inPath = if (ambiguous) brand in pathTokens
            else brand in pathTokens || pathCompact.contains(brand)
            if ((inHost || inPath) && impersonated == null) {
                impersonated = brand
                impersonatedOfficial = domains.first()
            }
        }

        if (officialBrand != null) {
            flags.add("official_brand")
            reasons.add("Official $officialBrand domain ($reg)")
        } else if (impersonated != null) {
            score += 45
            flags.add("brand_impersonation")
            reasons.add("Uses brand '$impersonated' on non-official domain '$reg' (official: $impersonatedOfficial)")
        }

        if (impersonated == null && userinfo.isNotEmpty()) {
            val uiCompact = userinfo.replace("-", "").replace("_", "").replace(".", "")
            for (brand in BRAND_DOMAINS.keys) {
                val hit = if (brand in AMBIGUOUS_BRANDS) brand in userinfoTokens else uiCompact.contains(brand)
                if (hit) {
                    score += 25
                    flags.add("brand_in_userinfo")
                    reasons.add("Brand '$brand' appears before '@' to look trustworthy")
                    break
                }
            }
        }

        if (officialBrand == null) {
            val tld = reg.substringAfterLast('.', "")
            if (tld in SUSPICIOUS_TLDS) {
                score += 18
                flags.add("suspicious_tld")
                reasons.add("Uncommon or abuse-prone domain ending '.$tld'")
            }
            val hostHits = hostTokens.filter { it in HOST_KEYWORDS && it != tld }.distinct().take(4)
            if (hostHits.isNotEmpty()) {
                score += 15
                flags.add("sensitive_host_keywords")
                reasons.add("Host uses pressure words: ${hostHits.joinToString(", ")}")
            }
            val pathHits = pathTokens.filter { it in PATH_KEYWORDS }.distinct().take(4)
            if (pathHits.isNotEmpty()) {
                score += 8
                flags.add("sensitive_path_keywords")
                reasons.add("Link path uses sensitive words: ${pathHits.joinToString(", ")}")
            }
            if (reg.isNotEmpty()) {
                val hyphenCount = host.count { it == '-' }
                if (hyphenCount >= 2) {
                    score += 12
                    flags.add("many_hyphens")
                    reasons.add("Host has $hyphenCount hyphens (often used in fake domains)")
                }
            }
            val digitCount = host.count { it.isDigit() }
            if (digitCount >= 3) {
                score += 8
                flags.add("many_digits")
                reasons.add("Host has many digits")
            }
            if (host.length > 28) {
                score += 8
                flags.add("long_host")
                reasons.add("Host name is unusually long")
            }
            val regLabelCount = reg.split('.').count { it.isNotEmpty() }
            if (labels.size - regLabelCount >= 3) {
                score += 10
                flags.add("many_subdomains")
                reasons.add("Uses many subdomains to look legitimate")
            }
            if (input.length > 90) {
                score += 6
                flags.add("long_url")
                reasons.add("Link is unusually long")
            }
            if (isTrustedDomain(reg)) {
                score -= 12
                flags.add("trusted_domain")
                reasons.add("Government or education domain")
            }
        }

        val lastSegment = pathOnly.substringAfterLast('/')
        val ext = if (lastSegment.contains('.')) lastSegment.substringAfterLast('.').lowercase(Locale.ROOT) else ""
        if (ext in DANGEROUS_EXT) {
            score += 60
            flags.add("dangerous_file")
            reasons.add("Link downloads an executable file (.$ext)")
        } else if (ext in ARCHIVE_EXT) {
            score += 25
            flags.add("archive_download")
            reasons.add("Link downloads an archive file (.$ext)")
        }

        score = score.coerceIn(0, 100)
        val normalizedUrl = when {
            scheme == "http" || scheme == "https" -> {
                if (input.substringAfter(':', "").startsWith("//")) input else "$scheme://$withoutScheme"
            }
            scheme.isNotEmpty() -> input
            host.isEmpty() -> input
            input.startsWith("//") -> "https:$input"
            else -> "https://$input"
        }
        return LinkCheck(
            normalizedUrl = normalizedUrl,
            host = host,
            registrableDomain = reg,
            scheme = scheme.ifEmpty { if (host.isEmpty()) "" else "https" },
            score = score,
            verdict = verdictFor(score),
            flags = flags.toList(),
            reasons = reasons
        )
    }

    fun extractUrls(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (m in URL_REGEX.findAll(text)) {
            val start = m.range.first
            val raw = m.value
                .trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '>', '"', '\'', '।', '|')
            if (raw.isEmpty()) continue
            if (start > 0) {
                val prev = text[start - 1]
                if (prev == '@' || prev == '_' || prev == '/' || prev.isLetterOrDigit()) continue
            }
            val hasScheme = raw.startsWith("http://", true) ||
                raw.startsWith("https://", true) ||
                raw.startsWith("www.", true)
            if (!hasScheme) {
                val hostPart = raw.substringBefore('/').substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
                val tld = hostPart.substringAfterLast('.', "")
                if (tld.isEmpty() || tld !in BARE_TLDS) continue
            }
            out.add(raw)
        }
        return out.toList()
    }

    fun combineChain(checks: List<LinkCheck>, hops: Int): LinkCheck {
        if (checks.isEmpty()) {
            return LinkCheck("", "", "", "", 0, "safe", emptyList(), listOf("No URLs to check"))
        }
        val totalHops = maxOf(hops, checks.size - 1)
        val flags = LinkedHashSet<String>()
        val reasons = mutableListOf<String>()
        var score = 0
        for (check in checks) {
            if (check.score > score) score = check.score
            for (flag in check.flags) flags.add(flag)
            for (reason in check.reasons) if (reason !in reasons) reasons.add(reason)
        }
        if (totalHops > 0) {
            flags.add("redirect_chain")
            score += 2
            reasons.add("Link redirects $totalHops time(s) before reaching the final destination")
        }
        score = score.coerceIn(0, 100)
        val last = checks.last()
        return LinkCheck(
            normalizedUrl = last.normalizedUrl,
            host = last.host,
            registrableDomain = last.registrableDomain,
            scheme = last.scheme,
            score = score,
            verdict = verdictFor(score),
            flags = flags.toList(),
            reasons = reasons
        )
    }

    val PERMISSION_RULES: Map<String, PermissionRule> = mapOf(
        "android.permission.SEND_SMS" to PermissionRule("Send SMS", "sms", 28),
        "android.permission.READ_SMS" to PermissionRule("Read SMS", "sms", 28),
        "android.permission.RECEIVE_SMS" to PermissionRule("Receive SMS", "sms", 25),
        "android.permission.RECEIVE_MMS" to PermissionRule("Receive MMS", "sms", 15),
        "android.permission.RECEIVE_WAP_PUSH" to PermissionRule("Receive WAP push", "sms", 12),
        "android.permission.READ_CALL_LOG" to PermissionRule("Read call log", "call", 22),
        "android.permission.WRITE_CALL_LOG" to PermissionRule("Write call log", "call", 22),
        "android.permission.CALL_PHONE" to PermissionRule("Make calls", "call", 18),
        "android.permission.PROCESS_OUTGOING_CALLS" to PermissionRule("Process outgoing calls", "call", 15),
        "android.permission.ANSWER_PHONE_CALLS" to PermissionRule("Answer calls", "call", 15),
        "android.permission.ADD_VOICEMAIL" to PermissionRule("Add voicemail", "call", 8),
        "android.permission.USE_SIP" to PermissionRule("Use SIP", "call", 5),
        "android.permission.READ_PHONE_STATE" to PermissionRule("Phone state & number", "phone", 8),
        "android.permission.READ_PHONE_NUMBERS" to PermissionRule("Read phone numbers", "phone", 10),
        "android.permission.READ_CONTACTS" to PermissionRule("Read contacts", "contacts", 15),
        "android.permission.WRITE_CONTACTS" to PermissionRule("Modify contacts", "contacts", 12),
        "android.permission.GET_ACCOUNTS" to PermissionRule("Find accounts", "contacts", 5),
        "android.permission.ACCESS_FINE_LOCATION" to PermissionRule("Precise location", "location", 20),
        "android.permission.ACCESS_COARSE_LOCATION" to PermissionRule("Approximate location", "location", 8),
        "android.permission.ACCESS_BACKGROUND_LOCATION" to PermissionRule("Background location", "location", 20),
        "android.permission.FOREGROUND_SERVICE_LOCATION" to PermissionRule("Foreground location service", "location", 10),
        "android.permission.CAMERA" to PermissionRule("Camera", "camera", 20),
        "android.permission.FOREGROUND_SERVICE_CAMERA" to PermissionRule("Foreground camera service", "camera", 8),
        "android.permission.RECORD_AUDIO" to PermissionRule("Microphone", "microphone", 25),
        "android.permission.FOREGROUND_SERVICE_MICROPHONE" to PermissionRule("Foreground microphone service", "microphone", 10),
        "android.permission.MANAGE_EXTERNAL_STORAGE" to PermissionRule("All files access", "storage", 22),
        "android.permission.READ_EXTERNAL_STORAGE" to PermissionRule("Read storage", "storage", 6),
        "android.permission.WRITE_EXTERNAL_STORAGE" to PermissionRule("Write storage", "storage", 6),
        "android.permission.READ_MEDIA_IMAGES" to PermissionRule("Read photos", "storage", 4),
        "android.permission.READ_MEDIA_VIDEO" to PermissionRule("Read videos", "storage", 4),
        "android.permission.READ_MEDIA_AUDIO" to PermissionRule("Read audio", "storage", 5),
        "android.permission.BODY_SENSORS" to PermissionRule("Body sensors", "sensors", 12),
        "android.permission.BODY_SENSORS_BACKGROUND" to PermissionRule("Background body sensors", "sensors", 15),
        "android.permission.ACTIVITY_RECOGNITION" to PermissionRule("Activity recognition", "sensors", 8),
        "android.permission.READ_CALENDAR" to PermissionRule("Read calendar", "calendar", 6),
        "android.permission.WRITE_CALENDAR" to PermissionRule("Modify calendar", "calendar", 6),
        "android.permission.POST_NOTIFICATIONS" to PermissionRule("Post notifications", "notifications", 1),
        "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE" to PermissionRule("Notification access", "notifications", 25),
        "android.permission.SYSTEM_ALERT_WINDOW" to PermissionRule("Display over other apps", "overlay", 15),
        "android.permission.REQUEST_INSTALL_PACKAGES" to PermissionRule("Install unknown apps", "install", 22),
        "android.permission.PACKAGE_USAGE_STATS" to PermissionRule("Usage access", "usage", 10),
        "android.permission.BIND_ACCESSIBILITY_SERVICE" to PermissionRule("Accessibility service", "accessibility", 30),
        "android.permission.BIND_DEVICE_ADMIN" to PermissionRule("Device admin", "device_admin", 30),
        "android.permission.WRITE_SETTINGS" to PermissionRule("Modify system settings", "settings", 10),
        "android.permission.RECEIVE_BOOT_COMPLETED" to PermissionRule("Start at boot", "boot", 2),
        "android.permission.SCHEDULE_EXACT_ALARM" to PermissionRule("Exact alarms", "alarms", 2),
        "android.permission.USE_EXACT_ALARM" to PermissionRule("Exact alarms", "alarms", 2),
        "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" to PermissionRule("Ignore battery optimization", "battery", 4),
        "android.permission.FOREGROUND_SERVICE" to PermissionRule("Foreground service", "background", 2),
        "android.permission.BLUETOOTH_CONNECT" to PermissionRule("Use nearby Bluetooth", "nearby", 4),
        "android.permission.BLUETOOTH_SCAN" to PermissionRule("Scan nearby Bluetooth", "nearby", 4),
        "android.permission.QUERY_ALL_PACKAGES" to PermissionRule("See all installed apps", "apps", 3),
        "android.permission.GET_TASKS" to PermissionRule("See running apps", "apps", 5)
    )

    val GROUP_LABELS: Map<String, String> = mapOf(
        "sms" to "SMS & messages",
        "call" to "Calls & call log",
        "contacts" to "Contacts",
        "location" to "Location",
        "camera" to "Camera",
        "microphone" to "Microphone",
        "storage" to "Storage & media",
        "calendar" to "Calendar",
        "sensors" to "Sensors & activity",
        "phone" to "Phone state",
        "overlay" to "Display over other apps",
        "install" to "Install apps",
        "usage" to "Usage access",
        "accessibility" to "Accessibility",
        "notifications" to "Notifications",
        "device_admin" to "Device admin",
        "settings" to "System settings",
        "boot" to "Start at boot",
        "alarms" to "Alarms",
        "battery" to "Battery",
        "background" to "Background",
        "nearby" to "Nearby devices",
        "apps" to "Installed apps",
        "other" to "Other"
    )

    val SPECIAL_LABELS: Map<String, String> = mapOf(
        "accessibility" to "Accessibility service",
        "notification_listener" to "Notification access",
        "device_admin" to "Device admin",
        "overlay" to "Display over other apps",
        "install_packages" to "Install unknown apps",
        "usage_access" to "Usage access"
    )

    fun permissionLabel(permission: String): String =
        PERMISSION_RULES[permission]?.label ?: permission.removePrefix("android.permission.").lowercase(Locale.ROOT)

    fun groupLabel(group: String): String = GROUP_LABELS[group] ?: group

    fun riskLevel(score: Int): String = when {
        score >= 60 -> "high"
        score >= 30 -> "medium"
        else -> "low"
    }

    fun scorePermissions(
        perms: List<Pair<String, Boolean>>,
        special: Set<String> = emptySet()
    ): PermissionReport {
        var score = 0.0
        var internet = false
        val grantedGroups = LinkedHashMap<String, Double>()
        val seen = HashSet<String>()
        val notable = mutableListOf<PermissionRule>()
        for ((name, granted) in perms) {
            if (!seen.add(name)) continue
            if (name == PERM_INTERNET) {
                if (granted) internet = true
                continue
            }
            val rule = PERMISSION_RULES[name]
            if (rule == null) {
                if (!name.startsWith("android.permission.")) continue
                if (granted) {
                    score += 1.5
                    grantedGroups["other"] = (grantedGroups["other"] ?: 0.0) + 1.5
                }
                continue
            }
            if (granted) {
                score += rule.weight.toDouble()
                grantedGroups[rule.group] = (grantedGroups[rule.group] ?: 0.0) + rule.weight.toDouble()
                notable.add(rule)
            } else {
                score += rule.weight * 0.4
            }
        }
        val findings = mutableListOf<String>()
        notable.distinctBy { it.label to it.group }
            .sortedByDescending { it.weight }
            .take(6)
            .forEach { findings.add("${it.label} granted (${groupLabel(it.group)})") }

        val sensitiveGroups = setOf("sms", "call", "contacts", "location", "camera", "microphone", "storage")
        val grantedSensitive = grantedGroups.keys.filter { it in sensitiveGroups }
        if (internet && grantedSensitive.isNotEmpty()) {
            score += 6.0
            findings.add("Internet access plus ${grantedSensitive.joinToString(", ") { groupLabel(it) }} permissions")
        }
        if (internet && "sms" in grantedGroups) {
            score += 10.0
            findings.add("Internet access plus SMS permissions (OTP and banking fraud risk)")
        }
        if (internet && "accessibility" in special) {
            score += 10.0
            findings.add("Internet access plus Accessibility service (can read screen and send data)")
        }
        if ("accessibility" in special) {
            score += 20.0
            findings.add("Accessibility service enabled (can read screen and control other apps)")
        }
        if ("notification_listener" in special) {
            score += 15.0
            findings.add("Notification access enabled (can read all notifications)")
        }
        if ("device_admin" in special) {
            score += 20.0
            findings.add("Device admin active (can lock, wipe or change device settings)")
        }
        if ("overlay" in special) {
            score += 10.0
            findings.add("Can display over other apps (overlay / tapjacking risk)")
        }
        if ("install_packages" in special) {
            score += 12.0
            findings.add("Can install unknown apps (sideloading risk)")
        }
        if ("usage_access" in special) {
            score += 8.0
            findings.add("Usage access enabled (can see app usage history)")
        }
        val finalScore = score.roundToInt().coerceIn(0, 100)
        return PermissionReport(
            score = finalScore,
            risk = riskLevel(finalScore),
            findings = findings,
            grantedGroups = grantedGroups.keys.toList()
        )
    }
}
