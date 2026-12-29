package com.nova.live

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object GeoCore {

    const val EARTH_RADIUS_M = 6371000.0
    const val MIN_RADIUS_M = 25
    const val MAX_RADIUS_M = 10000
    const val DEFAULT_RADIUS_M = 150
    const val DEFAULT_COOLDOWN_MIN = 30

    data class Point(val lat: Double, val lng: Double)

    fun validCoords(lat: Double, lng: Double): Boolean =
        lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0

    fun parseCoords(raw: String?): Point? {
        var text = (raw ?: "").trim()
        if (text.isEmpty()) return null
        if (text.startsWith("geo:", ignoreCase = true)) text = text.substring(4).trim()
        text = text.substringBefore('?').trim()
        val parts = text.trim('(', ')', '[', ']', ' ').split(Regex("[,\\s]+")).filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lng = parts[1].toDoubleOrNull() ?: return null
        if (!validCoords(lat, lng)) return null
        return Point(lat, lng)
    }

    fun formatCoords(lat: Double, lng: Double): String =
        String.format(Locale.US, "%.5f, %.5f", lat, lng)

    fun coordText(lat: Double, lng: Double): String =
        String.format(Locale.US, "%.4f, %.4f", lat, lng)

    fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val r1 = Math.toRadians(lat1)
        val r2 = Math.toRadians(lat2)
        val a = sin(dLat / 2) * sin(dLat / 2) + cos(r1) * cos(r2) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun isInside(lat: Double, lng: Double, targetLat: Double, targetLng: Double, radiusMeters: Int): Boolean =
        haversineMeters(lat, lng, targetLat, targetLng) <= radiusMeters

    fun distanceText(meters: Double): String {
        val m = if (meters.isFinite() && meters > 0) meters else 0.0
        return if (m < 1000) "${m.roundToInt()} m" else String.format(Locale.US, "%.1f km", m / 1000.0)
    }

    fun normalizeRadius(raw: Int): Int {
        val r = if (raw <= 0) DEFAULT_RADIUS_M else raw
        return r.coerceIn(MIN_RADIUS_M, MAX_RADIUS_M)
    }

    fun normalizeEvent(raw: String?): String? {
        return when ((raw ?: "").trim().lowercase(Locale.ROOT).replace('-', '_').replace(' ', '_')) {
            "", "enter", "entering", "entered", "arrive", "arrival", "andar", "pahunchna", "aana" -> "enter"
            "exit", "exiting", "exited", "leave", "leaving", "bahar", "nikalna", "jaana" -> "exit"
            "both", "any", "change", "enter_exit", "transition", "all" -> "both"
            else -> null
        }
    }

    fun shouldFire(event: String?, prevInside: Boolean?, nowInside: Boolean): Boolean {
        return when (normalizeEvent(event) ?: "enter") {
            "enter" -> nowInside && prevInside != true
            "exit" -> !nowInside && prevInside == true
            else -> (prevInside == null && nowInside) || (prevInside != null && prevInside != nowInside)
        }
    }

    fun stateArrow(prevInside: Boolean?, nowInside: Boolean): String = when {
        prevInside == null && nowInside -> "entered"
        prevInside == null -> "outside"
        prevInside && !nowInside -> "exited"
        !prevInside && nowInside -> "entered"
        nowInside -> "inside"
        else -> "still outside"
    }

    fun radiusLabel(radiusMeters: Int): String =
        if (radiusMeters >= 1000) String.format(Locale.US, "%.1f km", radiusMeters / 1000.0) else "$radiusMeters m"
}
