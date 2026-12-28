package com.nova.live

import android.graphics.Color

object Clay {
    val ROSE: Int get() = Theme.orbAccent()
    val SKY: Int get() = Theme.orbAccent()
    val WHITE: Int = Color.WHITE

    val ORB_LISTEN_TOP: Int get() = Theme.orbColors(OrbView.State.LISTENING).first
    val ORB_LISTEN_BOTTOM: Int get() = Theme.orbColors(OrbView.State.LISTENING).second
    val ORB_THINK_TOP: Int get() = Theme.orbColors(OrbView.State.THINKING).first
    val ORB_THINK_BOTTOM: Int get() = Theme.orbColors(OrbView.State.THINKING).second
    val ORB_SPEAK_TOP: Int get() = Theme.orbColors(OrbView.State.SPEAKING).first
    val ORB_SPEAK_BOTTOM: Int get() = Theme.orbColors(OrbView.State.SPEAKING).second
    val ORB_IDLE_TOP: Int get() = Theme.orbColors(OrbView.State.IDLE).first
    val ORB_IDLE_BOTTOM: Int get() = Theme.orbColors(OrbView.State.IDLE).second
    val ORB_ERROR_TOP: Int get() = Theme.orbColors(OrbView.State.ERROR).first
    val ORB_ERROR_BOTTOM: Int get() = Theme.orbColors(OrbView.State.ERROR).second

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(
            alpha.coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )

    fun mix(from: Int, to: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(from) + (Color.red(to) - Color.red(from)) * f).toInt(),
            (Color.green(from) + (Color.green(to) - Color.green(from)) * f).toInt(),
            (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f).toInt()
        )
    }

    fun lighten(color: Int, amount: Float): Int {
        val f = amount.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(color) + (255 - Color.red(color)) * f).toInt(),
            (Color.green(color) + (255 - Color.green(color)) * f).toInt(),
            (Color.blue(color) + (255 - Color.blue(color)) * f).toInt()
        )
    }

    fun darken(color: Int, amount: Float): Int {
        val f = (1f - amount).coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(color) * f).toInt(),
            (Color.green(color) * f).toInt(),
            (Color.blue(color) * f).toInt()
        )
    }
}
