package com.nova.live

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

object MedicationCore {

    const val MAX_MEDS = 40
    const val MAX_LOG = 500
    const val DEFAULT_DOSE = "1 dose"

    private val TIME_FULL = Regex("^(\\d{1,2})(?:[:.](\\d{1,2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?$")
    private val TIME_FIND = Regex("(\\d{1,2})(?:[:.](\\d{1,2}))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?", RegexOption.IGNORE_CASE)

    fun clean(raw: String?, max: Int): String =
        (raw ?: "").trim().replace(Regex("\\s+"), " ").take(max)

    fun normalizeDose(raw: String?): String = clean(raw, 60).ifEmpty { DEFAULT_DOSE }

    fun normalizeTime(raw: String?): String? {
        val m = TIME_FULL.matchEntire((raw ?: "").trim().lowercase(Locale.ROOT)) ?: return null
        var h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
        val ap = m.groupValues[3].replace(".", "")
        if (min !in 0..59) return null
        if (ap == "am" || ap == "pm") {
            if (h !in 1..12) return null
            if (ap == "pm" && h < 12) h += 12
            if (ap == "am" && h == 12) h = 0
        } else if (h !in 0..23) {
            return null
        }
        return String.format(Locale.US, "%02d:%02d", h, min)
    }

    fun parseTimes(raw: String?): List<String>? {
        val text = (raw ?: "").trim()
        if (text.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        for (m in TIME_FIND.findAll(text)) {
            val t = normalizeTime(m.value) ?: continue
            out.add(t)
        }
        if (out.isEmpty()) return null
        return sortTimes(out.toList())
    }

    fun timeMinutes(time: String): Int? {
        val parts = time.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    fun sortTimes(times: List<String>): List<String> =
        times.mapNotNull { normalizeTime(it) }.distinct().sortedBy { timeMinutes(it) ?: 0 }

    fun displayTime(time: String): String {
        val total = timeMinutes(time) ?: return time
        val h = total / 60
        val m = total % 60
        val suffix = if (h < 12) "AM" else "PM"
        val h12 = when {
            h % 12 == 0 -> 12
            else -> h % 12
        }
        return String.format(Locale.US, "%d:%02d %s", h12, m, suffix)
    }

    fun pendingTimes(times: List<String>, doneToday: Set<String>): List<String> =
        sortTimes(times).filter { it !in doneToday }

    fun nextUpcoming(pending: List<String>, nowMinutes: Int): String? =
        pending.firstOrNull { (timeMinutes(it) ?: 0) > nowMinutes }

    fun routineName(medName: String, dose: String): String {
        val n = clean(medName, 40)
        val d = clean(dose, 20)
        return ("Medicine: $n" + (if (d.isNotEmpty()) " ($d)" else "")).take(60)
    }

    fun routineStep(medName: String, dose: String): String {
        val n = clean(medName, 60)
        val d = normalizeDose(dose)
        return "notify|Medicine Reminder|$n ($d) lene ka time ho gaya".take(300)
    }

    fun parseRoutineId(resultText: String?): String? {
        val m = Regex("#(r[0-9A-Za-z]+)").find(resultText ?: "") ?: return null
        return m.groupValues[1]
    }

    fun normalizeLogStatus(raw: String?): String? {
        return when ((raw ?: "").trim().lowercase(Locale.ROOT).replace('-', '_').replace(' ', '_')) {
            "taken", "take", "liya", "le_liya", "leliya", "ok", "done", "ho_gaya" -> "taken"
            "skipped", "skip", "nahi", "nahi_liya", "chhoda", "chhod_diya", "avoid" -> "skipped"
            else -> null
        }
    }

    fun percent(part: Int, total: Int): Double {
        if (total <= 0) return 0.0
        return (part * 1000.0 / total).roundToInt() / 10.0
    }

    fun dateLabel(iso: String): String = try {
        LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
    } catch (_: Throwable) {
        iso
    }

    fun dateHeader(iso: String): String = try {
        LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH))
    } catch (_: Throwable) {
        iso
    }

    fun idFor(seed: Int): String = "m" + String.format(Locale.US, "%08d", seed)
}
