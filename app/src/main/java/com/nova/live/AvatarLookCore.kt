package com.nova.live

object AvatarLookCore {
    val OUTFIT_COLORS = mapOf(
        "purple" to "#C4B5FD",
        "blue" to "#93C5FD",
        "pink" to "#F9A8D4",
        "mint" to "#86EFAC",
        "night" to "#94A3B8"
    )

    val HAIR_COLORS = mapOf(
        "navy" to "#8FA3D9",
        "brown" to "#C68B59",
        "pink" to "#F9A8D4",
        "silver" to "#E2E8F0",
        "blue" to "#7DD3FC"
    )

    val EYE_COLORS = mapOf(
        "violet" to "#A78BFA",
        "sky" to "#38BDF8",
        "emerald" to "#34D399",
        "amber" to "#FBBF24",
        "rose" to "#FB7185"
    )

    data class Look(
        val outfitColor: String,
        val hairColor: String,
        val eyeColor: String
    )

    fun resolve(outfit: String, hair: String, eyes: String): Look {
        val o = OUTFIT_COLORS[outfit.trim().lowercase()] ?: OUTFIT_COLORS.getValue("purple")
        val h = HAIR_COLORS[hair.trim().lowercase()] ?: HAIR_COLORS.getValue("navy")
        val e = EYE_COLORS[eyes.trim().lowercase()] ?: EYE_COLORS.getValue("violet")
        return Look(o, h, e)
    }
}
