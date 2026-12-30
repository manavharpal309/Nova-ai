package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarLookCoreTest {

    @Test
    fun resolvesKnownLooks() {
        val look = AvatarLookCore.resolve("pink", "silver", "emerald")
        assertEquals("#F9A8D4", look.outfitColor)
        assertEquals("#E2E8F0", look.hairColor)
        assertEquals("#34D399", look.eyeColor)
    }

    @Test
    fun defaultsMatchPrefsDefaults() {
        val look = AvatarLookCore.resolve("purple", "navy", "violet")
        assertEquals("#C4B5FD", look.outfitColor)
        assertEquals("#8FA3D9", look.hairColor)
        assertEquals("#A78BFA", look.eyeColor)
    }

    @Test
    fun unknownAndCaseInsensitiveValuesFallback() {
        val fallback = AvatarLookCore.resolve("unknown", "", "???")
        assertEquals("#C4B5FD", fallback.outfitColor)
        assertEquals("#8FA3D9", fallback.hairColor)
        assertEquals("#A78BFA", fallback.eyeColor)
        assertEquals("#93C5FD", AvatarLookCore.resolve(" BLUE ", "PINK", "SKY").outfitColor)
    }
}
