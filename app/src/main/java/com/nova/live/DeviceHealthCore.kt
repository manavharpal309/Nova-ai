package com.nova.live

import java.util.Locale

object DeviceHealthCore {

    data class Snapshot(
        val batteryPct: Int,
        val charging: Boolean,
        val storageFreeBytes: Long,
        val storageTotalBytes: Long,
        val ramAvailBytes: Long,
        val ramTotalBytes: Long
    )

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble() / 1024.0
        var idx = 0
        while (value >= 1024.0 && idx < units.size - 1) {
            value /= 1024.0
            idx++
        }
        return if (value >= 100.0) {
            String.format(Locale.US, "%.0f %s", value, units[idx])
        } else {
            String.format(Locale.US, "%.1f %s", value, units[idx])
        }
    }

    fun freePct(free: Long, total: Long): Int =
        if (total <= 0L) 0 else ((free.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)

    fun storageFreePct(free: Long, total: Long): Int = freePct(free, total)

    fun ramFreePct(avail: Long, total: Long): Int = freePct(avail, total)

    fun storageLow(free: Long, total: Long): Boolean =
        total > 0L && storageFreePct(free, total) < 10

    fun ramLow(avail: Long, total: Long): Boolean =
        total > 0L && ramFreePct(avail, total) < 12

    fun batteryLow(batteryPct: Int, charging: Boolean): Boolean =
        !charging && batteryPct in 1..20

    fun score(s: Snapshot): Int {
        var score = 100
        if (!s.charging) {
            score -= when {
                s.batteryPct in 1..15 -> 30
                s.batteryPct in 16..30 -> 15
                s.batteryPct in 31..45 -> 5
                else -> 0
            }
        }
        if (s.storageTotalBytes > 0L) {
            score -= when {
                storageFreePct(s.storageFreeBytes, s.storageTotalBytes) < 5 -> 35
                storageFreePct(s.storageFreeBytes, s.storageTotalBytes) < 10 -> 20
                storageFreePct(s.storageFreeBytes, s.storageTotalBytes) < 15 -> 10
                storageFreePct(s.storageFreeBytes, s.storageTotalBytes) < 20 -> 5
                else -> 0
            }
        }
        if (s.ramTotalBytes > 0L) {
            score -= when {
                ramFreePct(s.ramAvailBytes, s.ramTotalBytes) < 8 -> 25
                ramFreePct(s.ramAvailBytes, s.ramTotalBytes) < 12 -> 15
                ramFreePct(s.ramAvailBytes, s.ramTotalBytes) < 20 -> 5
                else -> 0
            }
        }
        return score.coerceIn(0, 100)
    }

    fun verdict(score: Int): String = when {
        score >= 85 -> "Healthy"
        score >= 65 -> "Theek hai"
        score >= 40 -> "Dhyan do"
        else -> "Critical"
    }

    fun suggestions(s: Snapshot): List<String> {
        val out = mutableListOf<String>()
        if (storageLow(s.storageFreeBytes, s.storageTotalBytes)) {
            out.add(
                "Storage kam hai (" + storageFreePct(s.storageFreeBytes, s.storageTotalBytes) +
                    "% free) — purane APK, Downloads/Nova files aur cache delete karo."
            )
        }
        if (ramLow(s.ramAvailBytes, s.ramTotalBytes)) {
            out.add(
                "RAM kam hai (" + ramFreePct(s.ramAvailBytes, s.ramTotalBytes) +
                    "% free) — background apps band karo aur phone restart karo."
            )
        }
        if (s.batteryPct in 1..20 && !s.charging) {
            out.add("Battery ${s.batteryPct}% hai — charging lagao aur heavy apps pause karo.")
        } else if (s.charging && s.batteryPct >= 90) {
            out.add("Battery ${s.batteryPct}% charge ho gayi — charger nikal do, battery health achi rahegi.")
        } else if (s.batteryPct in 21..35 && !s.charging) {
            out.add("Battery thodi kam hai (${s.batteryPct}%) — power saving mode on kar sakte ho.")
        }
        if (out.isEmpty()) {
            out.add("Device health theek hai — koi urgent cleanup ya charging issue nahi.")
        }
        return out.take(4)
    }

    fun composeReport(s: Snapshot): String {
        val sb = StringBuilder()
        sb.append("DEVICE HEALTH — ").append(verdict(score(s))).append(" (").append(score(s)).append("/100)\n")
        sb.append("Battery: ").append(s.batteryPct).append('%')
        if (s.charging) sb.append(" (charging)")
        sb.append('\n')
        sb.append("Storage: ").append(formatBytes(s.storageFreeBytes)).append(" free of ")
            .append(formatBytes(s.storageTotalBytes)).append(" (")
            .append(storageFreePct(s.storageFreeBytes, s.storageTotalBytes)).append("% free)\n")
        sb.append("RAM: ").append(formatBytes(s.ramAvailBytes)).append(" free of ")
            .append(formatBytes(s.ramTotalBytes)).append(" (")
            .append(ramFreePct(s.ramAvailBytes, s.ramTotalBytes)).append("% free)\n")
        sb.append("\nSUGGESTIONS\n")
        for (line in suggestions(s)) sb.append("• ").append(line).append('\n')
        return sb.toString().trim()
    }
}
