package com.nova.live

import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

object WeatherTool {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private data class Place(val name: String, val lat: Double, val lon: Double)

    fun current(city: String): JSONObject {
        return try {
            val place = if (city.isNotBlank()) {
                geocode(city) ?: return fail("City not found: $city")
            } else {
                ipPlace() ?: return fail(
                    "Could not detect your location. Ask the user which city to check weather for."
                )
            }
            ok(forecast(place))
        } catch (t: Throwable) {
            fail("Weather failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun get(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Nova/1.77")
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}")
            }
            return JSONObject(body)
        }
    }

    private fun geocode(city: String): Place? {
        val url = "https://geocoding-api.open-meteo.com/v1/search" +
            "?name=${Uri.encode(city)}&count=1&language=en&format=json"
        val json = get(url)
        val results = json.optJSONArray("results") ?: return null
        val first = results.optJSONObject(0) ?: return null
        val lat = first.optDouble("latitude", Double.NaN)
        val lon = first.optDouble("longitude", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return null
        val name = first.optString("name").ifBlank { city }
        val region = first.optString("admin1")
        val country = first.optString("country")
        val label = listOf(name, region, country)
            .filter { it.isNotBlank() && it != name }
            .joinToString(", ")
            .let { if (it.isEmpty()) name else "$name, $it" }
        return Place(label, lat, lon)
    }

    private fun ipPlace(): Place? {
        for (url in listOf("https://ipwho.is/", "https://ipapi.co/json/")) {
            try {
                val json = get(url)
                val lat: Double
                val lon: Double
                val label: String
                if (url.contains("ipwho")) {
                    if (!json.optBoolean("success", true)) continue
                    lat = json.optDouble("latitude", Double.NaN)
                    lon = json.optDouble("longitude", Double.NaN)
                    label = listOf("city", "region", "country")
                        .map { json.optString(it) }
                        .filter { it.isNotBlank() }
                        .joinToString(", ")
                } else {
                    if (json.has("error")) continue
                    lat = json.optDouble("latitude", Double.NaN)
                    lon = json.optDouble("longitude", Double.NaN)
                    label = listOf("city", "region", "country_name")
                        .map { json.optString(it) }
                        .filter { it.isNotBlank() }
                        .joinToString(", ")
                }
                if (!lat.isNaN() && !lon.isNaN()) {
                    return Place(label.ifBlank { "your location" }, lat, lon)
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun forecast(place: Place): String {
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${place.lat}&longitude=${place.lon}" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,precipitation,weather_code,wind_speed_10m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=auto&forecast_days=2"
        val json = get(url)
        val current = json.optJSONObject("current")
            ?: throw IllegalStateException("No current weather data")
        val code = current.optInt("weather_code", -1)
        val temp = current.optDouble("temperature_2m", Double.NaN)
        val feels = current.optDouble("apparent_temperature", Double.NaN)
        val humidity = current.optDouble("relative_humidity_2m", Double.NaN)
        val wind = current.optDouble("wind_speed_10m", Double.NaN)
        val unit = json.optJSONObject("current_units")?.optString("temperature_2m")
            .orEmpty().ifBlank { "°C" }

        val parts = mutableListOf<String>()
        parts.add("${place.name}: ${condition(code)}, ${num(temp)}$unit")
        if (!feels.isNaN()) parts.add("feels like ${num(feels)}$unit")
        if (!humidity.isNaN()) parts.add("humidity ${humidity.roundToInt()}%")
        if (!wind.isNaN()) parts.add("wind ${num(wind)} km/h")

        json.optJSONObject("daily")?.let { daily ->
            val today = dailySummary(daily, 0, unit)
            if (today.isNotEmpty()) parts.add("Today: $today")
            val tomorrow = dailySummary(daily, 1, unit)
            if (tomorrow.isNotEmpty()) parts.add("Tomorrow: $tomorrow")
        }
        return parts.joinToString(". ")
    }

    private fun dailySummary(daily: JSONObject, index: Int, unit: String): String {
        val codes = daily.optJSONArray("weather_code")
        val maxs = daily.optJSONArray("temperature_2m_max")
        val mins = daily.optJSONArray("temperature_2m_min")
        val rains = daily.optJSONArray("precipitation_probability_max")
        val code = codes?.optInt(index, -1) ?: -1
        val max = maxs?.optDouble(index, Double.NaN) ?: Double.NaN
        val min = mins?.optDouble(index, Double.NaN) ?: Double.NaN
        val rain = rains?.optDouble(index, Double.NaN) ?: Double.NaN
        if (code < 0 && max.isNaN() && min.isNaN()) return ""
        val out = mutableListOf<String>()
        if (code >= 0) out.add(condition(code))
        if (!min.isNaN() && !max.isNaN()) out.add("${num(min)}–${num(max)}$unit")
        if (!rain.isNaN()) out.add("rain chance ${rain.roundToInt()}%")
        return out.joinToString(", ")
    }

    private fun num(value: Double): String {
        if (value.isNaN()) return "?"
        val rounded = (value * 10.0).roundToInt() / 10.0
        return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
    }

    private fun condition(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing rain"
        71, 73, 75 -> "Snowfall"
        77 -> "Snow grains"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Weather code $code"
    }
}
