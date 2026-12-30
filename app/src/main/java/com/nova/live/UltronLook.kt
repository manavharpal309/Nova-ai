package com.nova.live

import android.content.Context

object UltronLook {
    private const val KEY_ULTRON_LOOK_ACTIVE = "ultron_look_active"
    private const val KEY_PREV_THEME = "ultron_prev_theme"
    private const val KEY_PREV_SURFACE = "ultron_prev_surface"
    private const val KEY_PREV_FONT = "ultron_prev_font"
    private const val KEY_PREV_ORB_PALETTE = "ultron_prev_orb_palette"
    private const val KEY_PREV_ORB_STYLE = "ultron_prev_orb_style"

    const val THEME_ID = "ultron"
    const val ORB_PALETTE_ID = "ultron_red"
    const val ORB_STYLE_ID = "ultron_core"
    private const val ULTRON_FONT = "rajdhani"
    private const val ULTRON_SURFACE = "glass"

    fun isUltron(ctx: Context): Boolean = Prefs.persona(ctx).id == UltronCore.PERSONA_ID

    fun applyForPersona(ctx: Context, personaId: String) {
        try {
            val prefs = Prefs.get(ctx)
            val ultron = personaId.trim().lowercase() == UltronCore.PERSONA_ID
            val active = prefs.getBoolean(KEY_ULTRON_LOOK_ACTIVE, false)
            if (ultron) {
                if (!active) {
                    prefs.edit()
                        .putString(KEY_PREV_THEME, Theme.palette.id)
                        .putString(KEY_PREV_SURFACE, Theme.surface.id)
                        .putString(KEY_PREV_FONT, Theme.font.id)
                        .putString(KEY_PREV_ORB_PALETTE, Theme.orbPalette.id)
                        .putString(KEY_PREV_ORB_STYLE, Theme.orbStyle.id)
                        .putBoolean(KEY_ULTRON_LOOK_ACTIVE, true)
                        .apply()
                }
                Theme.save(ctx, THEME_ID, ULTRON_SURFACE, ULTRON_FONT, ORB_PALETTE_ID, ORB_STYLE_ID)
            } else if (active) {
                val theme = prefs.getString(KEY_PREV_THEME, null) ?: "glass"
                val surface = prefs.getString(KEY_PREV_SURFACE, null) ?: "glass"
                val font = prefs.getString(KEY_PREV_FONT, null) ?: "inter"
                val orbPalette = prefs.getString(KEY_PREV_ORB_PALETTE, null) ?: "nova_blue"
                val orbStyle = prefs.getString(KEY_PREV_ORB_STYLE, null) ?: "nova2047"
                prefs.edit().putBoolean(KEY_ULTRON_LOOK_ACTIVE, false).apply()
                Theme.save(ctx, theme, surface, font, orbPalette, orbStyle)
            }
        } catch (_: Throwable) {
        }
    }
}
