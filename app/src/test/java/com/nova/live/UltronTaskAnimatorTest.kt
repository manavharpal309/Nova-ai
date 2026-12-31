package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UltronTaskAnimatorTest {

    @Test
    fun elevenCategoriesWithExpectedLabels() {
        assertEquals(11, UltronTaskAnimator.categories.size)
        assertEquals(11, UltronTaskAnimator.specs.size)
        val labels = UltronTaskAnimator.specs.associate { it.category to it.label }
        assertEquals("CORE SYNC", labels[UltronTaskAnimator.CORE])
        assertEquals("SCANNING", labels[UltronTaskAnimator.SCAN])
        assertEquals("EXECUTING", labels[UltronTaskAnimator.EXECUTE])
        assertEquals("SEARCHING", labels[UltronTaskAnimator.SEARCH])
        assertEquals("MEMORY ACCESS", labels[UltronTaskAnimator.MEMORY])
        assertEquals("NETWORK UPLINK", labels[UltronTaskAnimator.NETWORK])
        assertEquals("DEVICE CONTROL", labels[UltronTaskAnimator.DEVICE])
        assertEquals("VOICE MATRIX", labels[UltronTaskAnimator.VOICE])
        assertEquals("SENTRY PROTOCOL", labels[UltronTaskAnimator.SECURITY])
        assertEquals("SWARM TELEMETRY", labels[UltronTaskAnimator.SWARM])
        assertEquals("PROJECT PROMETHEUS", labels[UltronTaskAnimator.EVOLVE])
    }

    @Test
    fun representativeToolsMapToCategories() {
        assertEquals(UltronTaskAnimator.SCAN, UltronTaskAnimator.categoryForTool("screen_vision"))
        assertEquals(UltronTaskAnimator.SCAN, UltronTaskAnimator.categoryForTool("screenshot_ai"))
        assertEquals(UltronTaskAnimator.EXECUTE, UltronTaskAnimator.categoryForTool("open_app"))
        assertEquals(UltronTaskAnimator.EXECUTE, UltronTaskAnimator.categoryForTool("tap"))
        assertEquals(UltronTaskAnimator.SEARCH, UltronTaskAnimator.categoryForTool("web_search"))
        assertEquals(UltronTaskAnimator.SEARCH, UltronTaskAnimator.categoryForTool("deep_research"))
        assertEquals(UltronTaskAnimator.MEMORY, UltronTaskAnimator.categoryForTool("memory"))
        assertEquals(UltronTaskAnimator.MEMORY, UltronTaskAnimator.categoryForTool("save_note"))
        assertEquals(UltronTaskAnimator.NETWORK, UltronTaskAnimator.categoryForTool("get_weather"))
        assertEquals(UltronTaskAnimator.NETWORK, UltronTaskAnimator.categoryForTool("smart_home"))
        assertEquals(UltronTaskAnimator.DEVICE, UltronTaskAnimator.categoryForTool("device_action"))
        assertEquals(UltronTaskAnimator.DEVICE, UltronTaskAnimator.categoryForTool("alarms_manage"))
        assertEquals(UltronTaskAnimator.VOICE, UltronTaskAnimator.categoryForTool("voice_guardian"))
        assertEquals(UltronTaskAnimator.SECURITY, UltronTaskAnimator.categoryForTool("permission_audit"))
        assertEquals(UltronTaskAnimator.SECURITY, UltronTaskAnimator.categoryForTool("phishing_scan"))
        assertEquals(UltronTaskAnimator.SWARM, UltronTaskAnimator.categoryForTool("swarm"))
        assertEquals(UltronTaskAnimator.SWARM, UltronTaskAnimator.categoryForTool("council"))
        assertEquals(UltronTaskAnimator.EVOLVE, UltronTaskAnimator.categoryForTool("build_apk"))
        assertEquals(UltronTaskAnimator.EVOLVE, UltronTaskAnimator.categoryForTool("termux_run"))
        assertEquals(UltronTaskAnimator.CORE, UltronTaskAnimator.categoryForTool("wait"))
    }

    @Test
    fun pilotAndDynamicToolsMapCorrectly() {
        assertEquals(UltronTaskAnimator.SCAN, UltronTaskAnimator.categoryForTool("pilot", "read"))
        assertEquals(UltronTaskAnimator.SCAN, UltronTaskAnimator.categoryForTool("pilot", "status"))
        assertEquals(UltronTaskAnimator.CORE, UltronTaskAnimator.categoryForTool("pilot", "start"))
        assertEquals(UltronTaskAnimator.CORE, UltronTaskAnimator.categoryForTool("pilot", "stop"))
        assertEquals(UltronTaskAnimator.EXECUTE, UltronTaskAnimator.categoryForTool("pilot", "tap"))
        assertEquals(UltronTaskAnimator.EXECUTE, UltronTaskAnimator.categoryForTool("pilot", "type"))
        assertEquals(UltronTaskAnimator.EVOLVE, UltronTaskAnimator.categoryForTool("custom_my_tool"))
        assertEquals(UltronTaskAnimator.EVOLVE, UltronTaskAnimator.categoryForTool("mcp_remote"))
        assertEquals(UltronTaskAnimator.EXECUTE, UltronTaskAnimator.categoryForTool("unknown_tool"))
    }

    @Test
    fun triggerSanitizesLabelAndClampsDuration() {
        val t = UltronTaskAnimator.trigger(
            category = "scan",
            label = "  scan|mode\n ",
            ms = 50L,
            source = "test",
            now = 1000L
        )
        assertEquals("scan", t.category)
        assertEquals("SCAN MODE", t.label)
        assertEquals(300L, t.ms)
        assertEquals(1000L, t.startedAt)
        assertEquals("test", t.source)
    }

    @Test
    fun activeTaskExpiresAndBridgeValueCarriesRemaining() {
        UltronTaskAnimator.clear()
        UltronTaskAnimator.trigger(UltronTaskAnimator.SEARCH, now = 5000L)
        val active = UltronTaskAnimator.active(5100L)
        assertNotNull(active)
        assertEquals("SEARCHING", active!!.label)
        assertEquals("search|SEARCHING|1400", UltronTaskAnimator.bridgeValue(5100L))
        assertNull(UltronTaskAnimator.active(6500L))
        assertEquals("", UltronTaskAnimator.bridgeValue(6500L))
    }

    @Test
    fun latestTriggerWins() {
        UltronTaskAnimator.clear()
        UltronTaskAnimator.trigger(UltronTaskAnimator.CORE, now = 100L)
        UltronTaskAnimator.trigger(UltronTaskAnimator.SECURITY, "LOCKDOWN", now = 200L)
        val v = UltronTaskAnimator.bridgeValue(200L)
        assertTrue(v.startsWith("security|LOCKDOWN|"))
    }
}
