package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAutoReplyCoreTest {

    private fun decide(
        enabled: Boolean = true,
        mode: String = "always",
        dnd: Boolean = false,
        known: Boolean = true,
        sms: Boolean = true,
        number: String = "+91 98765 43210",
        now: Long = 1_000_000L,
        last: Map<String, Long> = emptyMap()
    ) = CallAutoReplyCore.decide(enabled, mode, dnd, known, sms, number, now, last)

    @Test
    fun disabledOrOffModeSkips() {
        assertEquals("disabled", decide(enabled = false).reason)
        assertEquals("mode_off", decide(mode = "off").reason)
        assertFalse(decide(mode = "off").reply)
    }

    @Test
    fun alwaysModeRepliesToKnownContact() {
        val d = decide(mode = "always")
        assertTrue(d.reply)
        assertEquals("reply", d.reason)
        assertEquals(1_000_000L, d.state["9876543210"])
    }

    @Test
    fun dndModeNeedsDndActive() {
        assertFalse(decide(mode = "dnd", dnd = false).reply)
        assertEquals("not_dnd", decide(mode = "dnd", dnd = false).reason)
        assertTrue(decide(mode = "dnd", dnd = true).reply)
    }

    @Test
    fun unknownContactAndMissingSmsPermissionSkip() {
        assertEquals("unknown", decide(known = false).reason)
        assertFalse(decide(known = false).reply)
        assertEquals("sms_permission", decide(sms = false).reason)
        assertFalse(decide(sms = false).reply)
    }

    @Test
    fun blankNumberSkips() {
        assertEquals("invalid_number", decide(number = "   ").reason)
    }

    @Test
    fun cooldownBlocksRepeatAndAllowsAfter() {
        val first = decide(now = 1_000_000L)
        assertTrue(first.reply)
        val blocked = decide(now = 1_300_000L, last = first.state)
        assertFalse(blocked.reply)
        assertEquals("cooldown", blocked.reason)
        val later = decide(now = 1_000_000L + CallAutoReplyCore.COOLDOWN_MS, last = first.state)
        assertTrue(later.reply)
    }

    @Test
    fun numberNormalizationMatchesCountryFormats() {
        assertEquals("9876543210", CallAutoReplyCore.normalize("+91 98765 43210"))
        assertEquals("9876543210", CallAutoReplyCore.normalize("98765-43210"))
        assertEquals("112", CallAutoReplyCore.normalize("112"))
    }
}
