package com.nova.live

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

object SmartHomeTool {

    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "list" }
        val base = Prefs.haUrl(ctx).trimEnd('/')
        val token = Prefs.haToken(ctx)
        if (base.isEmpty() || token.isEmpty()) {
            return JSONObject().put("ok", false)
                .put("needs_ha_config", true)
                .put("error", "Smart Home set nahi hai. Nova Settings > Connectors & Sync > Smart Home me Home Assistant URL aur long-lived access token save karo.")
        }
        return try {
            when (action) {
                "list", "states", "devices" -> list(base, token, args)
                "status", "get" -> status(base, token, args)
                "set", "control" -> set(base, token, args)
                else -> fail("action must be list, status or set")
            }
        } catch (t: Throwable) {
            fail("Smart home failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun list(base: String, token: String, args: JSONObject): JSONObject {
        val query = args.optString("query").trim().lowercase(Locale.ROOT)
        val domain = args.optString("domain").trim().lowercase(Locale.ROOT)
        val limit = args.optInt("limit", 30).coerceIn(1, 60)
        val request = Request.Builder()
            .url("$base/api/states")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) return fail("Home Assistant HTTP ${response.code}: ${raw.take(200)}")
            val all = JSONArray(raw)
            val lines = mutableListOf<String>()
            var total = 0
            for (i in 0 until all.length()) {
                val o = all.optJSONObject(i) ?: continue
                val id = o.optString("entity_id")
                val attrs = o.optJSONObject("attributes")
                val name = attrs?.optString("friendly_name", "").orEmpty()
                if (domain.isNotEmpty() && !id.startsWith("$domain.")) continue
                if (query.isNotEmpty() && !id.lowercase(Locale.ROOT).contains(query) &&
                    !name.lowercase(Locale.ROOT).contains(query)
                ) continue
                total++
                if (lines.size >= limit) continue
                val unit = attrs?.optString("unit_of_measurement", "").orEmpty()
                val state = o.optString("state")
                lines.add("$id — ${name.ifBlank { id }}: $state${if (unit.isNotEmpty()) " $unit" else ""}")
            }
            if (lines.isEmpty()) return ok("No matching Home Assistant devices found.")
            val header = if (total > lines.size) {
                "Home Assistant devices (${lines.size} of $total):\n"
            } else {
                "Home Assistant devices (${lines.size}):\n"
            }
            ok(header + lines.joinToString("\n"))
        }
    }

    private fun status(base: String, token: String, args: JSONObject): JSONObject {
        val entity = args.optString("entity_id").trim()
        if (entity.isEmpty()) return fail("entity_id is required, for example light.living_room")
        val request = Request.Builder()
            .url("$base/api/states/$entity")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) return fail("Home Assistant HTTP ${response.code}: ${raw.take(200)}")
            val o = JSONObject(raw)
            val attrs = o.optJSONObject("attributes") ?: JSONObject()
            val state = o.optString("state")
            val unit = attrs.optString("unit_of_measurement", "")
            val sb = StringBuilder()
            sb.append(entity).append(" — ").append(attrs.optString("friendly_name", entity)).append("\n")
            sb.append("State: ").append(state).append(if (unit.isNotEmpty()) " $unit" else "").append("\n")
            val interesting = listOf(
                "device_class", "brightness", "color_mode", "color_temp_kelvin",
                "current_temperature", "temperature", "hvac_mode", "hvac_action",
                "target_temp", "humidity", "battery_level", "media_title", "source"
            )
            for (key in interesting) {
                if (attrs.has(key) && !attrs.isNull(key)) {
                    sb.append(key.replace('_', ' ')).append(": ").append(attrs.opt(key)).append("\n")
                }
            }
            return ok(sb.toString().trim())
        }
    }

    private fun set(base: String, token: String, args: JSONObject): JSONObject {
        val entity = args.optString("entity_id").trim()
        val state = (args.optString("state").ifEmpty { args.optString("set_action") }).trim().lowercase(Locale.ROOT)
        if (entity.isEmpty()) return fail("entity_id is required")
        if (!entity.contains('.')) return fail("entity_id must look like domain.name, for example light.living_room")
        if (state !in setOf("on", "off", "toggle")) return fail("state must be on, off or toggle")
        val domain = entity.substringBefore('.')
        val service = when {
            domain == "cover" -> when (state) { "on" -> "open_cover"; "off" -> "close_cover"; else -> "toggle" }
            else -> when (state) { "on" -> "turn_on"; "off" -> "turn_off"; else -> "toggle" }
        }
        val payload = JSONObject().put("entity_id", entity)
        val brightnessPct = args.optInt("brightness_pct", -1)
        if (state == "on" && brightnessPct >= 0) {
            payload.put("brightness", (brightnessPct.coerceIn(0, 100) * 255 / 100))
        }
        val request = Request.Builder()
            .url("$base/api/services/$domain/$service")
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) return fail("Home Assistant HTTP ${response.code}: ${raw.take(200)}")
            val label = when (state) { "on" -> "on"; "off" -> "off"; else -> "toggled" }
            return ok("$entity ko $label kar diya ($service)")
        }
    }
}
