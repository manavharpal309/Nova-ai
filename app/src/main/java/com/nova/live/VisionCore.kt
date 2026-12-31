package com.nova.live

import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure parsing/coordinate logic for Vision Pilot (Gemini screen grounding).
 */
object VisionCore {
    data class Point(
        val found: Boolean,
        val x: Double,
        val y: Double,
        val label: String = ""
    )

    fun parsePoint(raw: String?): Point {
        val text = raw.orEmpty().trim()
        if (text.isEmpty()) return Point(false, 0.0, 0.0)
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        val body = if (start >= 0 && end > start) text.substring(start, end + 1) else text
        val obj = try {
            JSONObject(body)
        } catch (_: Throwable) {
            return Point(false, 0.0, 0.0)
        }
        val hasFound = obj.has("found")
        val found = if (hasFound) obj.optBoolean("found", true) else obj.has("x") && obj.has("y")
        if (!found) return Point(false, 0.0, 0.0)
        val width = number(obj, listOf("width", "screen_width", "image_width"))
        val height = number(obj, listOf("height", "screen_height", "image_height"))
        var x = number(obj, listOf("x", "px", "center_x"))
        var y = number(obj, listOf("y", "py", "center_y"))
        if (x.isNaN() || y.isNaN()) return Point(false, 0.0, 0.0)
        val widthScaled = x > 1.0 && width > 1.0
        val heightScaled = y > 1.0 && height > 1.0
        if (widthScaled) x /= width
        if (heightScaled) y /= height
        if (!widthScaled && !heightScaled && (x > 1.0 || y > 1.0)) {
            // Model returned raw 0-1000 grid without dimensions. Small out-of-range
            // numbers like 3.0 are just invalid normalized values, so only apply the
            // grid heuristic when at least one coordinate is clearly grid-sized.
            val gridLike = x in 0.0..1000.0 && y in 0.0..1000.0 && (x > 10.0 || y > 10.0)
            if (gridLike) {
                x /= 1000.0
                y /= 1000.0
            }
        }
        if (x < 0.0) x = 0.0
        if (x > 1.0) x = 1.0
        if (y < 0.0) y = 0.0
        if (y > 1.0) y = 1.0
        val label = obj.optString("label").ifBlank { obj.optString("text") }
            .ifBlank { obj.optString("target") }
            .replace(Regex("\\s+"), " ").trim().take(80)
        return Point(true, x, y, label)
    }

    private fun number(obj: JSONObject, keys: List<String>): Double {
        for (key in keys) {
            if (!obj.has(key)) continue
            val raw = obj.opt(key)
            val value = when (raw) {
                is Number -> raw.toDouble()
                is String -> parseNumber(raw)
                else -> Double.NaN
            }
            if (!value.isNaN()) return value
        }
        return Double.NaN
    }

    private fun parseNumber(raw: String): Double {
        val s = raw.trim().lowercase(Locale.ROOT).replace("%", "").replace(",", ".")
        if (s.isEmpty()) return Double.NaN
        val pct = raw.trim().endsWith("%")
        val n = s.toDoubleOrNull() ?: return Double.NaN
        return if (pct) n / 100.0 else n
    }

    fun toPixels(point: Point, width: Int, height: Int): Pair<Float, Float> {
        val px = (point.x * width).toFloat().coerceIn(0f, width.toFloat().coerceAtLeast(0f))
        val py = (point.y * height).toFloat().coerceIn(0f, height.toFloat().coerceAtLeast(0f))
        return px to py
    }

    fun pointText(point: Point): String {
        val pctX = (point.x * 100).roundToInt()
        val pctY = (point.y * 100).roundToInt()
        val label = if (point.label.isNotBlank()) " \"${point.label.take(40)}\"" else ""
        return "$label @ ${pctX}%,${pctY}%".trim()
    }
}
