package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchCoreTest {

    @Test
    fun blankQueryReturnsNothing() {
        assertTrue(SettingsSearchCore.search("").isEmpty())
        assertTrue(SettingsSearchCore.search("   ").isEmpty())
        assertTrue(SettingsSearchCore.search("!!!").isEmpty())
    }

    @Test
    fun normalizeFlattensCaseAndPunctuation() {
        assertEquals("api usage cost guard", SettingsSearchCore.normalize("  API  Usage & Cost-Guard!! "))
        assertEquals("wake word", SettingsSearchCore.normalize("Wake   Word"))
    }

    @Test
    fun searchFindsEntryAndSection() {
        val hits = SettingsSearchCore.search("noise")
        assertTrue(hits.any { it.isSection && it.key == "voice" })
        assertTrue(hits.any { it.entry?.id == "noise-guard-on" })
        assertEquals(hits.size, SettingsSearchCore.search("NOISE").size)
    }

    @Test
    fun exactTitleRanksBeforeOtherMatches() {
        val hits = SettingsSearchCore.search("Font")
        assertFalse(hits.isEmpty())
        assertEquals("font", hits.first().entry?.id)
    }

    @Test
    fun hinglishAliasesWork() {
        assertTrue(SettingsSearchCore.search("paisa").any { it.entry?.id == "expense-budget" })
        assertTrue(SettingsSearchCore.search("paani").any { it.entry?.id == "habits-water" })
        assertTrue(SettingsSearchCore.search("dawai").any { it.entry?.id == "health-agent" })
        assertTrue(SettingsSearchCore.search("ghar").any { it.entry?.id == "smart-home-ha" })
        assertTrue(SettingsSearchCore.search("kapde").any { it.entry?.id == "avatar-outfit" })
    }

    @Test
    fun multipleTokensMustAllMatch() {
        val hits = SettingsSearchCore.search("daily budget")
        assertTrue(hits.any { it.entry?.id == "api-usage-guard" })
        assertTrue(hits.none { it.entry?.id == "font" })
        val wakeBattery = SettingsSearchCore.search("wake battery")
        assertTrue(wakeBattery.any { it.entry?.id == "wake-battery-saver" })
    }

    @Test
    fun sectionSearchFindsCategoryAndItsEntries() {
        val hits = SettingsSearchCore.search("connectors")
        assertTrue(hits.any { it.isSection && it.key == "connectors" })
        assertTrue(hits.any { it.entry?.id == "email-inbox" })
        val perms = SettingsSearchCore.search("permissions")
        assertTrue(perms.any { it.isSection && it.key == "kaam" })
        assertTrue(perms.any { it.entry?.id == "sms-read" })
    }

    @Test
    fun legacySettingsAreSearchable() {
        val hits = SettingsSearchCore.search("system instruction")
        val first = hits.firstOrNull { it.entry?.id == "legacy-system-instruction" }
        assertTrue(first != null)
        assertEquals(SettingsSearchCore.LEGACY, first!!.entry?.categoryKey)
        assertEquals("Full settings", SettingsSearchCore.categoryTitle(SettingsSearchCore.LEGACY))
        assertTrue(SettingsSearchCore.search("barge in").any { it.entry?.id == "legacy-barge-in" })
        assertTrue(SettingsSearchCore.search("quick mode").any { it.entry?.id == "legacy-agent-quick" })
    }

    @Test
    fun everyEntryHasValidCategoryAndUniqueId() {
        val sectionKeys = SettingsSearchCore.sections.map { it.key }.toSet()
        val ids = HashSet<String>()
        for (e in SettingsSearchCore.entries) {
            assertTrue("blank id", e.id.isNotBlank())
            assertTrue("duplicate id: ${e.id}", ids.add(e.id))
            assertTrue("blank title: ${e.id}", e.title.isNotBlank())
            assertTrue("invalid category: ${e.id} -> ${e.categoryKey}", e.categoryKey == SettingsSearchCore.LEGACY || e.categoryKey in sectionKeys)
        }
        assertEquals(
            SettingsSearchCore.sections.size,
            SettingsSearchCore.sections.map { it.key }.toSet().size
        )
    }

    @Test
    fun limitCapsResults() {
        assertTrue(SettingsSearchCore.search("a", limit = 5).size <= 5)
        assertTrue(SettingsSearchCore.search("setting", limit = 3).size <= 3)
        assertTrue(SettingsSearchCore.search("a", limit = 0).isEmpty())
    }

    @Test
    fun categoryTitleReturnsSectionTitle() {
        assertEquals("Themes Studio", SettingsSearchCore.categoryTitle("themes"))
        assertEquals("Agent & Termux", SettingsSearchCore.categoryTitle("agent"))
        assertEquals("Settings", SettingsSearchCore.categoryTitle("unknown"))
    }
}
