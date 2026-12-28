package com.nova.live

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

object UpiCore {

    data class Parsed(
        val ok: Boolean,
        val status: String,
        val amount: Double,
        val type: String,
        val merchant: String,
        val vpa: String,
        val ref: String,
        val app: String,
        val atMs: Long,
        val dateFound: Boolean,
        val timeFound: Boolean,
        val dedupeKey: String,
        val error: String = "",
        val sourceText: String = ""
    )

    private const val MONTH_RX =
        "Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?"

    private val FAIL_RX = Regex(
        """(?i)\b(?:payment|transaction|txn|transfer|upi)\s+(?:has\s+)?(?:failed|unsuccessful|declined|cancelled|canceled|rejected|reversed)\b|""" +
            """\b(?:status|payment status|transaction status)\s*[:\-]\s*(?:failed|unsuccessful|declined|cancelled|canceled|rejected)\b|""" +
            """\b(?:could not|couldn't|cannot|can't)\s+be\s+(?:completed|processed|transferred)\b|""" +
            """\bdid not go through\b|\bnot completed\b"""
    )
    private val PENDING_RX = Regex(
        """(?i)\b(?:payment|transaction|txn|transfer|refund|upi)\s+(?:is\s+)?(?:pending|processing|in progress|initiated|requested|awaiting)\b|""" +
            """\b(?:status|payment status|transaction status)\s*[:\-]\s*(?:pending|processing|in progress|initiated|requested)\b|""" +
            """\bwill be (?:debited|deducted)\b|\b(?:payment|collect|money)\s+request\b|""" +
            """\brequest\s+(?:has been\s+)?(?:sent|pending)\b|\bawaiting\s+(?:payment|confirmation|approval)\b"""
    )
    private val SUCCESS_RX = Regex(
        """(?i)\b(?:payment|transaction|txn|transfer|refund|bill payment)\s+(?:was\s+|is\s+|has been\s+)?(?:successful|success|completed|complete|done|approved|credited|debited)\b|""" +
            """\b(?:paid|sent|received|transferred|completed|refund(?:ed)?)\s+successfully\b|""" +
            """\bsuccessfully\s+(?:paid|sent|received|transferred|completed|debited|credited)\b|""" +
            """\b(?:has|have|was|is)\s+been\s+(?:successfully\s+)?(?:debited|credited|paid|sent|received|transferred)\b|""" +
            """\bwas successful\b|\bis successful\b|\bpayment done\b"""
    )
    private val TXN_VERB_RX = Regex(
        """(?i)\b(?:paid|sent|received|debited|credited|transferred|withdrawn|spent|purchased|refunded)\b"""
    )
    private val PENDING_LINES = setOf("pending", "processing", "in progress", "payment pending", "transaction pending")
    private val FAILED_LINES = setOf("failed", "unsuccessful", "declined", "payment failed", "transaction failed")

    private val AMOUNT_AFTER = Regex(
        """(?<![A-Za-z])(?:₹|rs\.?|inr)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val AMOUNT_BEFORE = Regex(
        """(?<![\d.,])([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(?:rs\.?|inr|₹)(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )
    private val HARD_RX = Regex(
        """(?i)(?<![a-z])(?:balance|bal|avl bal|available|avail|limit|credit limit|cashback|cash back|reward|rewards|points|offer|offers|coupon|discount|saved|saving|savings|earn|earned|won|scratch|voucher|gift card|outstanding|closing bal)\b"""
    )
    private val PRIMARY_RX = Regex(
        """(?i)(?<![a-z])(?:paid|sent|received|debited|credited|transferred|spent|withdrawn|purchase|purchased|amount|total|payment|towards|txn|transaction|money)\b"""
    )
    private val SOFT_RX = Regex(
        """(?i)(?<![a-z])(?:fee|fees|charges|charge|gst|tax|convenience|penalty|service charge|processing fee)\b"""
    )

    private val VPA_CANDIDATE = Regex(
        """(?<![A-Za-z0-9._%+\-])([A-Za-z0-9][A-Za-z0-9._\-]{1,45}@[A-Za-z][A-Za-z0-9\-]{1,30})(?![A-Za-z0-9\-]|\.[A-Za-z])"""
    )
    private val VPA_ONLY = Regex("""^([A-Za-z0-9][A-Za-z0-9._\-]{1,45})@([A-Za-z][A-Za-z0-9\-]{1,30})$""")
    private val KNOWN_HANDLES = setOf(
        "ybl", "okhdfcbank", "okicici", "oksbi", "okaxis", "paytm", "upi", "apl", "axl", "ibl",
        "airtel", "naviaxis", "sliceaxis", "waaxis", "waicici", "wahdfcbank", "wasbi", "yesbank",
        "yesg", "ybi", "jupiteraxis", "fam", "indus", "idfcbank", "idfcfirst", "rbl", "barodampay",
        "kotak", "pnb", "cboi", "unionbank", "cnrb", "uco", "aubank", "bandhan", "federal", "imepay",
        "freecharge", "mobikwik", "fbl", "axisbank", "hdfcbank", "icici", "sbi", "postbank", "payu",
        "razorpay", "cashfree", "jiopay", "dbs", "sc", "hsbc", "citi", "citibank", "amazonpay", "slice"
    )
    private val GENERIC_VPA_LOCALS = setOf(
        "support", "help", "care", "customercare", "customer.care", "noreply", "no-reply", "no.reply",
        "info", "admin", "contact", "notification", "notifications", "alerts", "alert", "mail", "email",
        "feedback", "hello", "team", "billing", "payments", "payment", "pay", "service", "services",
        "bank", "update", "updates", "news", "security", "office", "sales", "marketing", "privacy",
        "legal", "grievance", "complaints", "careers", "hr", "jobs", "press", "media", "webmaster",
        "postmaster", "abuse", "phishing", "upi", "vpa", "user", "test", "demo", "example",
        "serviceprovider", "merchant"
    )

    private val MERCHANT_DEBIT_PATTERNS = listOf(
        Regex("""(?im)\b(?:paid to|sent to|transferred to|payment to|pay to|money sent to|money paid to|towards)\b[ \t]*[:\-]?[ \t]*(?:\n[ \t]*)?([^\n]+)"""),
        Regex("""(?im)\b(?:paid|payment of|sent|transferred)\b[^\n]{0,40}?\bto\b[ \t]*[:\-]?[ \t]*(?:\n[ \t]*)?([^\n]+)"""),
        Regex("""(?im)\b(?:merchant|payee|beneficiary|receiver)\s*[:\-][ \t]*(?:\n[ \t]*)?([^\n]+)"""),
        Regex("""(?im)^[ \t]*to[ \t]*[:\-]?[ \t]*(?:\n[ \t]*)?([^\n]+)""")
    )
    private val MERCHANT_CREDIT_PATTERNS = listOf(
        Regex("""(?im)\b(?:received from|received money from|money received from|credited by|refund(?:ed)? from|sent by|paid by|transferred from)\b[ \t]*[:\-]?[ \t]*(?:\n[ \t]*)?([^\n]+)"""),
        Regex("""(?im)\b(?:received|credited|refund(?:ed)?)\b[^\n]{0,40}?\bfrom\b[ \t]*[:\-]?[ \t]*(?:\n[ \t]*)?([^\n]+)"""),
        Regex("""(?im)\bfrom\s*[:\-][ \t]*(?:\n[ \t]*)?([^\n]+)"""),
        Regex("""(?im)^[ \t]*from[ \t]+([^\n]+)""")
    )
    private val MERCHANT_CUT = Regex(
        """(?i)\s+(?:on|via|using|from|for|ref|txn|utr|upi|info|if|at|by|through|towards|with|note|purpose|transaction|id|amount|successfully|completed|done|failed|pending)\b.*"""
    )
    private val GENERIC_MERCHANTS = setOf(
        "your", "you", "your account", "your bank", "your bank account", "account", "a/c", "ac",
        "bank", "the", "rs", "inr", "amount", "payment", "transaction", "successful", "success",
        "completed", "done", "pending", "failed", "upi", "upi id", "vpa", "self", "own account",
        "wallet", "phonepe wallet", "paytm wallet", "google pay", "gpay", "phonepe", "paytm", "bhim",
        "amazon pay", "saved account", "card", "debit card", "credit card", "bank account", "xxxx",
        "xxxxxxxx", "null", "none", "na", "n/a", "recipient", "sender", "payee", "merchant"
    )
    private val ACTION_FIRST_WORDS = setOf(
        "pay", "make", "view", "check", "know", "see", "get", "download", "share", "save", "add",
        "send", "transfer", "open", "click", "tap", "learn", "report", "raise", "dispute", "contact",
        "call", "visit", "track"
    )
    private val GENERIC_PREFIXES = listOf("your ", "a/c ", "account ", "upi id", "vpa ", "saved ", "the ")

    private val REF_PATTERNS = listOf(
        Regex("""(?im)\bUTR\s*(?:No\.?|Number|ID|Ref(?:erence)?)?\s*[:\-]?[ \t]*(?:\n[ \t]*)?([A-Za-z0-9]{6,30})\b"""),
        Regex("""(?im)\b(?:UPI\s+)?(?:transaction|txn|trn|ref(?:erence)?|rrn)\s*(?:id|no\.?|number|ref|#)?\s*[:\-]?[ \t]*(?:\n[ \t]*)?([A-Za-z0-9]{6,30})\b"""),
        Regex("""(?im)\border\s*(?:id|no\.?|number)?\s*[:\-][ \t]*([A-Za-z0-9]{6,30})\b""")
    )
    private val REF_STOP = setOf(
        "successful", "success", "failed", "pending", "completed", "complete", "payment", "transaction",
        "transactions", "reference", "number", "details", "status", "today", "upi", "txn", "order",
        "ref", "utr", "amount", "info", "googlepay", "phonepe", "paytm", "bhim", "history", "receipt",
        "download", "share", "help", "more", "view", "money", "transfer", "transferred", "sent",
        "received", "paid", "credited", "debited", "processing", "cancelled", "canceled", "declined",
        "unknown", "null", "none", "failed."
    )

    private val PRIMARY_APPS = listOf(
        "Google Pay" to Regex("""(?i)\b(?:google\s*pay|gpay|googlepay|tez)\b"""),
        "PhonePe" to Regex("""(?i)\bphone[\s-]?pe\b"""),
        "Paytm" to Regex("""(?i)\bpaytm\b"""),
        "BHIM" to Regex("""(?i)\bbhim\b"""),
        "Amazon Pay" to Regex("""(?i)\bamazon\s*pay\b"""),
        "WhatsApp Pay" to Regex("""(?i)\bwhatsapp\s*pay\b""")
    )
    private val SECONDARY_APPS = listOf(
        "CRED" to Regex("""(?i)\bcred\b"""),
        "Navi" to Regex("""(?i)\bnavi\b"""),
        "Slice" to Regex("""(?i)\bslice\b"""),
        "Jupiter" to Regex("""(?i)\bjupiter\b"""),
        "MobiKwik" to Regex("""(?i)\bmobikwik\b"""),
        "FreeCharge" to Regex("""(?i)\bfreecharge\b"""),
        "JioPay" to Regex("""(?i)\b(?:jiopay|jio\s*pay|jiofinance)\b"""),
        "Airtel Payments Bank" to Regex("""(?i)\b(?:airtel\s*pay|airtel\s*payments?\s*bank|airtel\s*thanks)\b"""),
        "Fi Money" to Regex("""(?i)\bfi\s*money\b""")
    )
    private val BANK_APPS = listOf(
        "HDFC Bank" to Regex("""(?i)\bhdfc\b"""),
        "SBI" to Regex("""(?i)\b(?:state\s*bank\s*of\s*india|sbi)\b"""),
        "ICICI Bank" to Regex("""(?i)\bicici\b"""),
        "Axis Bank" to Regex("""(?i)\baxis(?:\s*bank)?\b"""),
        "Kotak" to Regex("""(?i)\bkotak\b"""),
        "PNB" to Regex("""(?i)\b(?:pnb|punjab\s*national\s*bank)\b"""),
        "Bank of Baroda" to Regex("""(?i)\b(?:bank\s*of\s*baroda|baroda)\b"""),
        "Canara Bank" to Regex("""(?i)\bcanara\b"""),
        "Union Bank" to Regex("""(?i)\bunion\s*bank\b"""),
        "IDFC FIRST" to Regex("""(?i)\bidfc\b"""),
        "IndusInd Bank" to Regex("""(?i)\bindusind\b"""),
        "Yes Bank" to Regex("""(?i)\byes\s*bank\b"""),
        "Federal Bank" to Regex("""(?i)\bfederal\s*bank\b"""),
        "AU Bank" to Regex("""(?i)\b(?:au\s*small\s*finance|au\s*bank)\b"""),
        "RBL Bank" to Regex("""(?i)\brbl\b"""),
        "Bandhan Bank" to Regex("""(?i)\bbandhan\b""")
    )

    private val DATE_DMY = Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)?\s+($MONTH_RX)\.?,?\s+(\d{4})\b""")
    private val DATE_MDY = Regex("""(?i)\b($MONTH_RX)\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})\b""")
    private val DATE_DM = Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)?\s+($MONTH_RX)\.?\b""")
    private val DATE_ISO = Regex("""(?i)\b(\d{4})-(\d{1,2})-(\d{1,2})\b""")
    private val DATE_NUM = Regex("""(?<![\d/.\-])(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{2,4})(?![\d/.\-])""")
    private val TIME_COLON = Regex("""(?i)(?<![\d:])(\d{1,2}):(\d{2})(?::\d{2})?\s*(am|pm|a\.m\.|p\.m\.)?(?![\d:])""")
    private val TIME_DOT = Regex("""(?i)(?<![\d.:])(\d{1,2})\.(\d{2})\s*(am|pm|a\.m\.|p\.m\.)(?!\w)""")

    fun parse(
        rawText: String,
        fallbackMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        nowMs: Long = System.currentTimeMillis()
    ): Parsed {
        val normalized = rawText
            .replace('\u00A0', ' ')
            .replace('\u202F', ' ')
            .replace('\u200B', ' ')
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val lines = normalized.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val lower = normalized.lowercase(Locale.ROOT)
        val compact = lower.replace(Regex("\\s+"), " ").trim()
        val source = compact.take(200)

        fun fail(status: String, message: String) = Parsed(
            ok = false, status = status, amount = 0.0, type = "debit", merchant = "", vpa = "",
            ref = "", app = "", atMs = fallbackMs, dateFound = false, timeFound = false,
            dedupeKey = "", error = message, sourceText = source
        )

        if (rawText.isBlank()) return fail("unknown", "Receipt text khali hai. Payment screenshot ya text do.")

        val lineSet = lines.map { it.lowercase(Locale.ROOT) }.toSet()
        val pending = PENDING_RX.containsMatchIn(compact) || lineSet.any { it in PENDING_LINES }
        val failed = FAIL_RX.containsMatchIn(compact) || lineSet.any { it in FAILED_LINES }
        if (failed) return fail("failed", "Payment failed dikh raha hai, isliye expense add nahi kiya.")
        if (pending) return fail("pending", "Payment pending/processing dikh raha hai. Complete hone ke baad add karo.")
        val success = SUCCESS_RX.containsMatchIn(compact) || TXN_VERB_RX.containsMatchIn(compact)
        if (!success) {
            return fail("unknown", "Payment status detect nahi hua. Clear payment receipt (successful/paid) ka screenshot ya text do.")
        }

        val amount = extractAmount(lines)
            ?: return fail("unknown", "Payment screenshot me amount detect nahi hua. Saaf screenshot ya receipt ka text `text` arg me do.")
        val type = detectType(compact)
        val vpa = findVpa(normalized)
        val merchant = extractMerchant(normalized, type, vpa)
        val ref = findRef(normalized)
        val app = detectApp(normalized)

        val refDate = Instant.ofEpochMilli(fallbackMs).atZone(zone).toLocalDate()
        val clockDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val parsedDate = findDate(normalized, refDate, clockDate)
        val parsedTime = findTime(normalized)
        val dateFound = parsedDate != null
        val timeFound = parsedTime != null
        val finalDate = parsedDate ?: refDate
        val atMs = when {
            parsedTime != null -> finalDate.atTime(parsedTime).atZone(zone).toInstant().toEpochMilli()
            parsedDate != null && parsedDate == refDate -> fallbackMs
            parsedDate != null -> parsedDate.atStartOfDay(zone).toInstant().toEpochMilli()
            else -> fallbackMs
        }

        val amountKey = String.format(Locale.US, "%.2f", amount)
        val key = if (ref.isNotEmpty()) {
            "upi|ref:${ref.lowercase(Locale.ROOT)}|$amountKey|$type"
        } else {
            "upi|txt:${compact.hashCode()}|$amountKey|$type"
        }

        return Parsed(
            ok = true, status = "success", amount = amount, type = type, merchant = merchant,
            vpa = vpa, ref = ref, app = app, atMs = atMs, dateFound = dateFound,
            timeFound = timeFound, dedupeKey = key, error = "", sourceText = source
        )
    }

    private fun extractAmount(lines: List<String>): Double? {
        var firstPrimary: Double? = null
        var firstNeutral: Double? = null
        for ((i, rawLine) in lines.withIndex()) {
            val line = rawLine.lowercase(Locale.ROOT)
            val prev = if (i > 0) lines[i - 1].lowercase(Locale.ROOT) else ""
            val matches = mutableListOf<MatchResult>()
            matches.addAll(AMOUNT_AFTER.findAll(line))
            matches.addAll(AMOUNT_BEFORE.findAll(line))
            matches.sortBy { it.range.first }
            for (m in matches) {
                val value = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
                if (value <= 0.0 || value > 10_000_000.0) continue
                val remainder = line.removeRange(m.range)
                    .replace("₹", "")
                    .replace(Regex("""(?i)(?:rs\.?|inr)"""), "")
                    .replace(Regex("""[\s,.:;\-–—()/]+"""), "")
                val standalone = remainder.isEmpty()
                val lineHard = HARD_RX.containsMatchIn(line)
                val linePrimary = PRIMARY_RX.containsMatchIn(line)
                val lineSoft = SOFT_RX.containsMatchIn(line)
                val prevHard = HARD_RX.containsMatchIn(prev)
                val prevPrimary = PRIMARY_RX.containsMatchIn(prev)
                val prevSoft = SOFT_RX.containsMatchIn(prev)
                val tier: Int = if (standalone) {
                    if ((prevHard && !prevPrimary) || (prevSoft && !prevPrimary)) continue
                    if (prevPrimary) 0 else 1
                } else {
                    if ((lineHard && !linePrimary) || (lineSoft && !linePrimary)) continue
                    if (linePrimary) 0 else 1
                }
                if (tier == 0 && firstPrimary == null) firstPrimary = value
                if (tier == 1 && firstNeutral == null) firstNeutral = value
            }
        }
        return firstPrimary ?: firstNeutral
    }

    private fun detectType(compactLower: String): String {
        val debit = Regex("""(?i)\b(?:paid to|sent to|transferred to|payment to|pay to|debited|withdrawn|spent|purchase[ds]?|you paid)\b""").containsMatchIn(compactLower)
        val credit = Regex("""(?i)\b(?:received from|received money from|money received from|credited by|credited to|you received|money received|sent by|paid by|credited|refund(?:ed)?)\b""").containsMatchIn(compactLower)
        if (debit) return "debit"
        if (credit) return "credit"
        if (Regex("""(?i)\breceived\b""").containsMatchIn(compactLower)) return "credit"
        return "debit"
    }

    private fun findVpa(text: String): String {
        val candidates = mutableListOf<String>()
        for (m in VPA_CANDIDATE.findAll(text)) {
            val vpa = m.groupValues[1]
            val local = vpa.substringBefore('@').lowercase(Locale.ROOT)
            if (local.isEmpty() || local in GENERIC_VPA_LOCALS) continue
            if (vpa !in candidates) candidates.add(vpa)
        }
        if (candidates.isEmpty()) return ""
        return candidates.firstOrNull { it.substringAfter('@').lowercase(Locale.ROOT) in KNOWN_HANDLES }
            ?: candidates.first()
    }

    private fun cleanMerchant(raw: String): String {
        var s = raw.trim()
        s = s.replace(Regex("""^[•\-–—*>\s]+"""), "")
        s = s.replace(Regex("""(?i)^(?:merchant|payee|beneficiary|receiver|to|from)\s*[:\-]\s*"""), "")
        s = s.replace(Regex("""(?i)^(?:vpa|upi\s*id)\s*[:\-]?\s*"""), "")
        s = s.replace(Regex("""\s*[\(\[][^)\]]*@[^)\]]*[\)\]]"""), "")
        s = s.replace(Regex("""(?i)\s+(?:₹|rs\.?|inr)\s*[0-9][0-9,]*(?:\.[0-9]{1,2})?.*"""), "")
        val cut = MERCHANT_CUT.find(s)
        if (cut != null) s = s.substring(0, cut.range.first)
        s = s.trim().trim('.', ',', '-', ':', ';', '|', '/', '(', ')', '•')
        s = s.replace(Regex("""\s+"""), " ").trim()
        if (s.length > 40) s = s.take(40).trim()
        if (s.isEmpty()) return ""
        val lower = s.lowercase(Locale.ROOT)
        if (lower in GENERIC_MERCHANTS) return ""
        if (GENERIC_PREFIXES.any { lower == it.trim() || lower.startsWith(it) }) return ""
        if (Regex("""^[xX*•\d\s\-]+$""").matches(s)) return ""
        if (lower.split(" ").firstOrNull() in ACTION_FIRST_WORDS) return ""
        val vpaMatch = VPA_ONLY.matchEntire(s)
        if (vpaMatch != null) {
            val local = vpaMatch.groupValues[1].lowercase(Locale.ROOT)
            if (local in GENERIC_VPA_LOCALS) return ""
            val name = vpaMatch.groupValues[1].replace(Regex("""[._\-]+"""), " ").trim()
            return if (name.length >= 2) name.take(40) else ""
        }
        return s
    }

    private fun extractMerchant(text: String, type: String, vpa: String): String {
        val patterns = if (type == "credit") MERCHANT_CREDIT_PATTERNS + MERCHANT_DEBIT_PATTERNS else MERCHANT_DEBIT_PATTERNS
        for (pattern in patterns) {
            for (m in pattern.findAll(text)) {
                val candidate = cleanMerchant(m.groupValues[1])
                if (candidate.isNotEmpty()) return candidate
            }
        }
        if (vpa.isNotEmpty()) return cleanMerchant(vpa)
        return ""
    }

    private fun findRef(text: String): String {
        for (pattern in REF_PATTERNS) {
            for (m in pattern.findAll(text)) {
                val token = m.groupValues[1].trim().trim('.', ',', ':', ';', '-')
                if (token.length < 6 || token.length > 30) continue
                if (token.none { it.isDigit() }) continue
                if (token.lowercase(Locale.ROOT) in REF_STOP) continue
                return token
            }
        }
        return ""
    }

    private fun detectApp(text: String): String {
        for ((name, rx) in PRIMARY_APPS) if (rx.containsMatchIn(text)) return name
        for ((name, rx) in SECONDARY_APPS) if (rx.containsMatchIn(text)) return name
        for ((name, rx) in BANK_APPS) if (rx.containsMatchIn(text)) return name
        return ""
    }

    private fun monthNumber(word: String): Int = when (word.take(3).lowercase(Locale.ROOT)) {
        "jan" -> 1
        "feb" -> 2
        "mar" -> 3
        "apr" -> 4
        "may" -> 5
        "jun" -> 6
        "jul" -> 7
        "aug" -> 8
        "sep" -> 9
        "oct" -> 10
        "nov" -> 11
        "dec" -> 12
        else -> 0
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? =
        try {
            LocalDate.of(year, month, day)
        } catch (_: Throwable) {
            null
        }

    private fun numberedDate(year: Int, month: Int, day: Int, clockDate: LocalDate): LocalDate? {
        val date = safeDate(year, month, day) ?: return null
        val adjusted = if (date.isAfter(clockDate.plusDays(2))) safeDate(year - 1, month, day) ?: return null else date
        return adjusted
    }

    private fun findDate(text: String, refDate: LocalDate, clockDate: LocalDate): LocalDate? {
        DATE_DMY.find(text)?.let { m ->
            val d = m.groupValues[1].toIntOrNull()
            val mo = monthNumber(m.groupValues[2])
            val y = m.groupValues[3].toIntOrNull()
            if (d != null && mo > 0 && y != null) safeDate(y, mo, d)?.let { return it }
        }
        DATE_MDY.find(text)?.let { m ->
            val mo = monthNumber(m.groupValues[1])
            val d = m.groupValues[2].toIntOrNull()
            val y = m.groupValues[3].toIntOrNull()
            if (d != null && mo > 0 && y != null) safeDate(y, mo, d)?.let { return it }
        }
        DATE_ISO.find(text)?.let { m ->
            val y = m.groupValues[1].toIntOrNull()
            val mo = m.groupValues[2].toIntOrNull()
            val d = m.groupValues[3].toIntOrNull()
            if (y != null && mo != null && d != null) safeDate(y, mo, d)?.let { return it }
        }
        DATE_NUM.find(text)?.let { m ->
            val a = m.groupValues[1].toIntOrNull()
            val b = m.groupValues[2].toIntOrNull()
            var y = m.groupValues[3].toIntOrNull()
            if (a != null && b != null && y != null) {
                if (y < 100) y += 2000
                val candidates = mutableListOf<Pair<Int, Int>>()
                if (a > 12 && b <= 12) candidates.add(a to b)
                else if (b > 12 && a <= 12) candidates.add(b to a)
                else {
                    candidates.add(a to b)
                    candidates.add(b to a)
                }
                for ((d, mo) in candidates) {
                    if (mo in 1..12 && d in 1..31) safeDate(y, mo, d)?.let { return it }
                }
            }
        }
        DATE_DM.find(text)?.let { m ->
            val d = m.groupValues[1].toIntOrNull()
            val mo = monthNumber(m.groupValues[2])
            if (d != null && mo > 0) numberedDate(clockDate.year, mo, d, clockDate)?.let { return it }
        }
        if (Regex("""(?i)\b(?:yesterday|kal|beeta\s+kal)\b""").containsMatchIn(text)) return refDate.minusDays(1)
        if (Regex("""(?i)\b(?:today|aaj)\b""").containsMatchIn(text)) return refDate
        return null
    }

    private fun toLocalTime(hourRaw: String, minuteRaw: String, ampmRaw: String): LocalTime? {
        var hour = hourRaw.toIntOrNull() ?: return null
        val minute = minuteRaw.toIntOrNull() ?: return null
        val ampm = ampmRaw.lowercase(Locale.ROOT).replace(".", "")
        if (ampm.isNotEmpty()) {
            if (hour !in 1..12) return null
            if (ampm == "pm" && hour < 12) hour += 12
            if (ampm == "am" && hour == 12) hour = 0
        }
        if (hour !in 0..23 || minute !in 0..59) return null
        return try {
            LocalTime.of(hour, minute)
        } catch (_: Throwable) {
            null
        }
    }

    private fun findTime(text: String): LocalTime? {
        for (m in TIME_COLON.findAll(text)) {
            val t = toLocalTime(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            if (t != null) return t
        }
        for (m in TIME_DOT.findAll(text)) {
            val t = toLocalTime(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            if (t != null) return t
        }
        return null
    }
}
