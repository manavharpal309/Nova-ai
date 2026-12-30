package com.nova.live

import android.content.Context
import android.graphics.Color

data class ThemePalette(
    val id: String,
    val label: String,
    val desc: String,
    val bg: Int,
    val bgTop: Int,
    val bgEnd: Int,
    val card: Int,
    val cardHi: Int,
    val chat: Int,
    val field: Int,
    val stroke: Int,
    val strokeSoft: Int,
    val accent: Int,
    val accentHi: Int,
    val accentSoft: Int,
    val accentDeep: Int,
    val text: Int,
    val subtext: Int,
    val danger: Int,
    val light: Boolean
)

enum class SurfaceStyle(val id: String, val label: String, val desc: String) {
    FLAT("flat", "Flat", "Solid cards aur patli border. Original wala."),
    GLASS("glass", "Glass", "Aar-paar dikhne wale cards, upar se roshni, gehri shadow."),
    CLAY("clay", "Clay", "Mota aur gol, gehri soft shadow ke saath. Sabse bold."),
    SOFT("soft", "Soft", "Background se ubhra hua. Halka sa — Daylight pe sabse achha.")
}

enum class FontStyle(val id: String, val label: String) {
    INTER("inter", "Inter (Default)"),
    RAJDHANI("rajdhani", "Rajdhani (HUD)"),
    MONO("mono", "JetBrains Mono")
}

data class OrbPalette(val id: String, val label: String, val accent: Int, val deep: Int)

data class OrbStyle(val id: String, val label: String)

object Theme {
    private const val KEY_THEME = "ui_theme_id"
    private const val KEY_SURFACE = "ui_surface_id"
    private const val KEY_FONT = "ui_font_id"
    private const val KEY_ORB_PALETTE = "orb_palette_id"
    private const val KEY_ORB_STYLE = "orb_style_id"
    private const val KEY_GLASS_DEFAULT = "ui_glass_default_v2"

    private fun c(hex: String): Int = Color.parseColor(hex)

    val THEMES: List<ThemePalette> = listOf(
        ThemePalette(
            "glass", "Nova Glass",
            "Realistic 3D glass — gehra navy, cyan glow aur frost cards.",
            c("#0B1030"), c("#0B1338"), c("#070A1E"),
            c("#16245E"), c("#1D2F78"), c("#0B1236"), c("#0E1845"),
            c("#2F47A8"), c("#1B2A66"),
            c("#45D6F5"), c("#8BE9FF"), c("#9FB8FF"), c("#2B49D8"),
            c("#F2F6FF"), c("#9FB0DE"), c("#FF5C8A"),
            false
        ),
        ThemePalette(
            "sky", "Sky",
            "Default. Soft blue aur white — clay cards, saaf Hinglish look.",
            c("#EAF4FF"), c("#F5FAFF"), c("#DFEEFF"),
            c("#FFFFFF"), c("#F3F8FF"), c("#F7FAFF"), c("#EEF5FF"),
            c("#C7DBF7"), c("#DCE8F8"),
            c("#2563EB"), c("#60A5FA"), c("#3E6FD8"), c("#7C3AED"),
            c("#0F1C3F"), c("#64748B"), c("#E0455F"),
            true
        ),
        ThemePalette(
            "lavender", "Lavender",
            "Halka purple aur cream. Soft aur dreamy.",
            c("#F3F0FF"), c("#FAF8FF"), c("#E9E4FF"),
            c("#FFFFFF"), c("#F7F4FF"), c("#FAF8FF"), c("#F1EDFF"),
            c("#D7CFF4"), c("#E5DFF8"),
            c("#7C3AED"), c("#A78BFA"), c("#6D4FD8"), c("#5B21B6"),
            c("#201A3D"), c("#6F6890"), c("#E0455F"),
            true
        ),
        ThemePalette(
            "mint", "Mint",
            "Thanda mint aur sky. Fresh aur calm.",
            c("#EAFBF5"), c("#F4FFFB"), c("#DDF5EC"),
            c("#FFFFFF"), c("#F2FBF8"), c("#F5FFFC"), c("#EBF8F3"),
            c("#BFE6DA"), c("#D6EFE7"),
            c("#0D9488"), c("#2DD4BF"), c("#0F766E"), c("#0369A1"),
            c("#0D2B28"), c("#5C7D78"), c("#E0455F"),
            true
        ),
        ThemePalette(
            "peach", "Peach",
            "Warm peach aur rose. Pyaara aur soft.",
            c("#FFF3EA"), c("#FFF9F5"), c("#FFE7D6"),
            c("#FFFFFF"), c("#FFF6F0"), c("#FFF9F5"), c("#FFF1E8"),
            c("#F3D3BE"), c("#F8E4D7"),
            c("#F97316"), c("#FDBA74"), c("#C2410C"), c("#DB2777"),
            c("#3B2416"), c("#8C6F5E"), c("#E0455F"),
            true
        ),
        ThemePalette(
            "midnight", "Midnight",
            "Original wala. Shaant, lagbhag kaala neela, ek saaf accent.",
            c("#05070D"), c("#0A1220"), c("#03050A"),
            c("#0C1320"), c("#131C2C"), c("#070C15"), c("#0A101B"),
            c("#2A3B54"), c("#1D2A3E"),
            c("#4EA1FF"), c("#8CC8FF"), c("#9DC3EE"), c("#1F5FA8"),
            c("#EAF2FF"), c("#8FA3C0"), c("#FF5C7A"),
            false
        ),
        ThemePalette(
            "rosewood", "Rosewood",
            "Garam plum aur rose. Dark themes me sabse soft.",
            c("#06030A"), c("#150A1B"), c("#030106"),
            c("#170C1D"), c("#221026"), c("#120A17"), c("#150B1B"),
            c("#5C2C49"), c("#3A1F33"),
            c("#FF2D78"), c("#FF6FA5"), c("#FF9AC2"), c("#C2145A"),
            c("#FFF3F8"), c("#C2A6B8"), c("#FF4D6D"),
            false
        ),
        ThemePalette(
            "ember", "Ember",
            "Garam carbon aur amber. High contrast, raat me padhne me aasaan.",
            c("#0A0806"), c("#1A1208"), c("#050403"),
            c("#15110C"), c("#201810"), c("#0C0906"), c("#100C08"),
            c("#4A3620"), c("#2D2215"),
            c("#FF9F43"), c("#FFC078"), c("#E8BC8C"), c("#B35A12"),
            c("#FFF4E8"), c("#B8A188"), c("#FF5C5C"),
            false
        ),
        ThemePalette(
            "nocturne", "Nocturne",
            "Gehra indigo aur violet accent. Thoda warm, phir bhi shaant.",
            c("#06051A"), c("#100D30"), c("#040312"),
            c("#100E26"), c("#181436"), c("#090818"), c("#0C0A1E"),
            c("#352C66"), c("#231D45"),
            c("#9B7BFF"), c("#C4AEFF"), c("#BBA9F0"), c("#5B3DC9"),
            c("#F0ECFF"), c("#A79EC9"), c("#FF5C8A"),
            false
        ),
        ThemePalette(
            "obsidian", "Obsidian",
            "Neutral grey, ek thanda accent. Sabse simple option.",
            c("#08090B"), c("#14161A"), c("#050607"),
            c("#111317"), c("#1A1E24"), c("#0B0D10"), c("#0E1014"),
            c("#333B46"), c("#222830"),
            c("#7FB6D9"), c("#A9D4EE"), c("#A9BDCC"), c("#3F789C"),
            c("#F0F3F6"), c("#9AA5B1"), c("#FF5C7A"),
            false
        ),
        ThemePalette(
            "abyss", "Abyss",
            "Gehra teal aur cyan. Thanda, clinical, bahut dark.",
            c("#02100F"), c("#07201F"), c("#010807"),
            c("#08191A"), c("#0D2527"), c("#041011"), c("#061516"),
            c("#1E4A4D"), c("#123335"),
            c("#2FE0D0"), c("#7FF3E8"), c("#93D9D2"), c("#0F8E85"),
            c("#E9FFFD"), c("#8AB5B2"), c("#FF5C7A"),
            false
        ),
        ThemePalette(
            "daylight", "Daylight",
            "Light background. Saari screens dark ke liye bani thi, to kahin kahin kami dikh sakti hai.",
            c("#F2F5FA"), c("#FFFFFF"), c("#E8EEF7"),
            c("#FFFFFF"), c("#EDF2F9"), c("#F7F9FC"), c("#EEF2F8"),
            c("#C9D4E4"), c("#DCE5F0"),
            c("#2F7DF6"), c("#6FA8FF"), c("#3D6EBA"), c("#1B55B8"),
            c("#121E33"), c("#5F7089"), c("#E0455F"),
            true
        ),
        ThemePalette(
            "ultron", "Ultron",
            "Crimson core — kaala carbon, laal roshni aur steel edges.",
            c("#070406"), c("#1A0A0C"), c("#030203"),
            c("#150A0C"), c("#241013"), c("#0C0506"), c("#110809"),
            c("#5C1B22"), c("#361318"),
            c("#FF2D3D"), c("#FF6B75"), c("#FF9AA2"), c("#B00F22"),
            c("#FFF2F2"), c("#B99A9E"), c("#FF5C5C"),
            false
        )
    )

    val ORB_PALETTES: List<OrbPalette> = listOf(
        OrbPalette("nova_blue", "Nova Blue", c("#4EA1FF"), c("#154A99")),
        OrbPalette("angaara", "Angaara", c("#FF7A3D"), c("#A82A12")),
        OrbPalette("ice", "Ice", c("#9EE6FF"), c("#2B6F9E")),
        OrbPalette("neon", "Neon", c("#FF2D78"), c("#A8124E")),
        OrbPalette("toxic", "Toxic", c("#54FF8A"), c("#0E8F45")),
        OrbPalette("ultron_blue", "Ultron Blue", c("#5C7CFF"), c("#1E2BA8")),
        OrbPalette("ultron_red", "Ultron Red", c("#FF3B3B"), c("#7A0C14")),
        OrbPalette("void", "Void", c("#C45CFF"), c("#5A1DA8"))
    )

    val ORB_STYLES: List<OrbStyle> = listOf(
        OrbStyle("nova2047", "Nova 2047 (Default)"),
        OrbStyle("reactor", "Pulse Reactor"),
        OrbStyle("swarm", "Particle Swarm"),
        OrbStyle("ultron_core", "Ultron Core (Orb)")
    )

    @Volatile
    var palette: ThemePalette = THEMES[0]
        private set

    @Volatile
    var surface: SurfaceStyle = SurfaceStyle.CLAY
        private set

    @Volatile
    var font: FontStyle = FontStyle.INTER
        private set

    @Volatile
    var orbPalette: OrbPalette = ORB_PALETTES[0]
        private set

    @Volatile
    var orbStyle: OrbStyle = ORB_STYLES[0]
        private set

    fun load(ctx: Context) {
        val p = Prefs.get(ctx)
        val savedTheme = p.getString(KEY_THEME, null)
        val migrated = !p.getBoolean(KEY_GLASS_DEFAULT, false)
        var themeId = savedTheme ?: THEMES[0].id
        if (migrated) {
            p.edit()
                .putBoolean(KEY_GLASS_DEFAULT, true)
                .apply()
            themeId = "glass"
            p.edit().putString(KEY_THEME, "glass").putString(KEY_SURFACE, "glass").apply()
        }
        palette = THEMES.firstOrNull { it.id == themeId } ?: THEMES[0]
        surface = SurfaceStyle.values().firstOrNull { it.id == p.getString(KEY_SURFACE, "glass") }
            ?: SurfaceStyle.GLASS
        font = FontStyle.values().firstOrNull { it.id == p.getString(KEY_FONT, "inter") }
            ?: FontStyle.INTER
        orbPalette = ORB_PALETTES.firstOrNull { it.id == p.getString(KEY_ORB_PALETTE, "nova_blue") }
            ?: ORB_PALETTES[0]
        orbStyle = ORB_STYLES.firstOrNull { it.id == p.getString(KEY_ORB_STYLE, "nova2047") }
            ?: ORB_STYLES[0]
    }

    fun save(
        ctx: Context,
        themeId: String,
        surfaceId: String,
        fontId: String,
        orbPaletteId: String,
        orbStyleId: String
    ) {
        Prefs.get(ctx).edit()
            .putString(KEY_THEME, themeId)
            .putString(KEY_SURFACE, surfaceId)
            .putString(KEY_FONT, fontId)
            .putString(KEY_ORB_PALETTE, orbPaletteId)
            .putString(KEY_ORB_STYLE, orbStyleId)
            .apply()
        load(ctx)
    }

    fun orbAccent(): Int = orbPalette.accent

    fun orbDeep(): Int = orbPalette.deep

    fun orbAccentHex(): String = hex(orbPalette.accent)

    fun orbDeepHex(): String = hex(orbPalette.deep)

    fun hex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    fun orbColors(state: OrbView.State): Pair<Int, Int> {
        val a = orbPalette.accent
        val d = orbPalette.deep
        return when (state) {
            OrbView.State.IDLE -> Clay.mix(d, a, 0.45f) to Clay.darken(d, 0.55f)
            OrbView.State.CONNECTING ->
                Clay.lighten(Clay.mix(a, Color.rgb(160, 140, 255), 0.5f), 0.3f) to
                    Clay.mix(d, Color.rgb(80, 56, 190), 0.55f)
            OrbView.State.LISTENING -> Clay.lighten(a, 0.45f) to d
            OrbView.State.THINKING ->
                Clay.lighten(Clay.mix(a, Color.rgb(190, 150, 255), 0.55f), 0.35f) to
                    Clay.mix(d, Color.rgb(110, 60, 210), 0.55f)
            OrbView.State.SPEAKING -> Clay.lighten(a, 0.65f) to a
            OrbView.State.ERROR -> Color.parseColor("#FFB8C2") to Color.parseColor("#E0244C")
        }
    }
}
