package com.nova.live

import java.util.Locale

object UltronCore {
    const val PERSONA_ID = "ultron"
    const val QUIET_TIMEOUT_MS = 5 * 60 * 1000L
    const val MAX_SILENT_STEPS = 40

    private val SUMMON_ON = listOf(
        Regex("""\b(?:nova\s+)?ultron\s+(?:ko\s+)?(?:bulao|bula|bula\s+do|bula\s+de|bulau|bula\s+lo|bulana|lao|la\s+do|jagao|uthao|aao|aa\s+jao|aaja|activate\s+karo|chalu\s+karo|on\s+karo|start\s+karo)\b"""),
        Regex("""\b(?:ultron\s+)?(?:mode|ko)\s+(?:on|chalu|start|activate)\s+karo\b.*\bultron\b"""),
        Regex("""\bultron\s+(?:mode|persona)\b"""),
        Regex("""\b(?:ultron\s+)?mode\s+ultron\b"""),
        Regex("""\b(?:call|bring|summon|activate|wake|start|invoke)\s+ultron\b"""),
        Regex("""\bultron\s+(?:on|activate|start|rise|aaja|aao)\b"""),
        Regex("""\bultron\b.*\b(?:ko\s+)?bulao\b""")
    )

    private val SUMMON_OFF = listOf(
        Regex("""\bultron\s+(?:ko\s+)?(?:band\s+karo|off\s+karo|hatao|hata\s+do|so\s+jao|so\s+jau|deactivate\s+karo|stop\s+karo|band|off)\b"""),
        Regex("""\b(?:deactivate|stop|dismiss|turn\s+off)\s+ultron\b"""),
        Regex("""\bultron\s+ko\s+(?:jana|jao|chhodo|chhod\s+do|wapis\s+bhejo)\b"""),
        Regex("""\b(?:wapas\s+(?:nova|aao|aa\s+jao)|normal\s+mode|nova\s+mode|nova\s+wapas|wapas\s+nova|wapas\s+aa\s+jao)\b""")
    )

    private val BLOCKED_PACKAGE_HINTS = listOf(
        "bank", "paytm", "phonepe", "gpay", "google.android.apps.nbu.paisa",
        "upi", "wallet", "cred", "mobikwik", "freecharge", "bhim",
        "sbi", "hdfc", "icici", "axis", "kotak", "pnb", "baroda", "canara",
        "idbi", "yesbank", "paypal", "payoneer", "razorpay", "westernunion",
        "password", "authenticator", "keepass", "bitwarden", "1password",
        "lastpass", "locker", "enpass", "dashlane", "nordpass", "protonpass",
        "aadhaar", "digilocker", "umang"
    )

    private val SENSITIVE_FIELD_HINTS = listOf(
        "password", "passwd", "passcode", "pin", "otp", "cvv", "cvc",
        "card number", "cardnumber", "credit card", "debit card",
        "aadhaar", "aadhar", "pan number", "seed phrase", "mnemonic",
        "recovery phrase", "security code", "upi pin", "mpin", "passphrase"
    )

    private val RISKY_LABEL_HINTS = listOf(
        "send", "bhej", "pay", "payment", "buy", "purchase", "kharid",
        "order", "checkout", "delete", "remove", "hata", "uninstall",
        "install", "transfer", "submit", "confirm", "proceed", "book",
        "recharge", "withdraw", "place order", "place your order"
    )

    private val PASSWORD_VARIATIONS = setOf(0x80, 0x90, 0xe0, 0x10)

    private val PILOT_PANIC = listOf(
        Regex("""\b(?:ultron|pilot)\s+(?:stop|ruko|ruk|roko|freeze|halt)\b"""),
        Regex("""\b(?:stop|ruko|roko|halt|freeze)\s+(?:ultron|pilot)\b"""),
        Regex("""\bultron\s+abhi\s+(?:ruko|ruk|stop)\b""")
    )

    fun pilotPanic(raw: String): Boolean {
        val text = raw.trim().lowercase(Locale.ROOT)
            .replace(Regex("[?!।,.;:]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.isEmpty() || text.length > 80) return false
        return PILOT_PANIC.any { it.containsMatchIn(text) }
    }

    fun personaCommand(raw: String): String? {
        val text = raw.trim().lowercase(Locale.ROOT)
            .replace(Regex("[?!।,.;:]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.isEmpty() || text.length > 140) return null
        if (SUMMON_OFF.any { it.containsMatchIn(text) }) return "off"
        if (SUMMON_ON.any { it.containsMatchIn(text) }) return "on"
        return null
    }

    fun isBlockedPackage(pkg: String?): Boolean {
        val p = pkg.orEmpty().trim().lowercase(Locale.ROOT)
        if (p.isEmpty()) return false
        return BLOCKED_PACKAGE_HINTS.any { p.contains(it) }
    }

    fun isSensitiveField(
        className: String?,
        viewId: String?,
        hint: String?,
        text: String?,
        isPassword: Boolean
    ): Boolean {
        if (isPassword) return true
        val hay = listOf(className, viewId, hint, text)
            .filterNotNull()
            .joinToString(" ")
            .lowercase(Locale.ROOT)
        if (hay.isBlank()) return false
        return SENSITIVE_FIELD_HINTS.any { hay.contains(it) }
    }

    fun isSensitiveInputType(inputType: Int): Boolean {
        val variation = inputType and 0xff0
        return variation in PASSWORD_VARIATIONS
    }

    fun isRiskyLabel(text: String?): Boolean {
        val t = text.orEmpty().trim().lowercase(Locale.ROOT)
        if (t.isEmpty()) return false
        return RISKY_LABEL_HINTS.any { hint ->
            if (hint.contains(' ')) t.contains(hint)
            else Regex("(^|[^a-z])" + Regex.escape(hint)).containsMatchIn(t)
        }
    }
}
