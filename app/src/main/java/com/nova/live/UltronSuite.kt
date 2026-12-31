package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object UltronSuite {

    private val POWER_TOOLS = setOf(
        "pilot", "mission",
        "screen_text", "screen_vision", "screenshot", "take_photo", "camera_vision",
        "tap", "type_text", "swipe",
        "open_app", "open_site", "app_shortcut", "list_apps",
        "device_info", "device_action", "set_brightness", "volume_exact", "play_media",
        "focus_automation", "floating_bubble", "screen_recorder", "macro_recorder",
        "clipboard", "share_text",
        "read_notifications", "read_sms", "call_log", "location", "screen_time",
        "list_files", "read_file",
        "permission_audit", "phishing_scan", "security_recon",
        "termux_check", "termux_run", "termux_job", "build_apk", "opencode", "pc_control",
        "web_search", "web_fetch", "deep_research", "github",
        "persona"
    )

    fun isPowerTool(name: String): Boolean =
        name in POWER_TOOLS || name.startsWith("custom_") || name.startsWith("mcp_")

    fun powerTools(): Set<String> = POWER_TOOLS

    fun isUltronMode(ctx: Context? = NovaApp.appContext): Boolean =
        ctx != null && Prefs.persona(ctx).id == UltronCore.PERSONA_ID

    fun filter(declarations: JSONArray): JSONArray {
        val out = JSONArray()
        for (i in 0 until declarations.length()) {
            val decl = declarations.optJSONObject(i) ?: continue
            if (isPowerTool(decl.optString("name", ""))) out.put(decl)
        }
        return out
    }

    fun deny(ctx: Context, name: String): JSONObject? {
        if (!isUltronMode(ctx)) return null
        if (isPowerTool(name)) return null
        return JSONObject()
            .put("ok", false)
            .put(
                "error",
                "Ultron normal assistant kaam nahi karta — '$name' Nova-only tool hai aur Ultron mode me disabled hai. Power task do ya 'wapas Nova' bolo."
            )
    }
}
