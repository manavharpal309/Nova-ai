package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginStoreCoreTest {

    @Test
    fun catalogIsWellFormed() {
        assertTrue(PluginStoreCore.CATALOG.size >= 8)
        val ids = PluginStoreCore.CATALOG.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        val names = PluginStoreCore.CATALOG.map { it.name.lowercase() }
        assertEquals(names.size, names.distinct().size)
        for (p in PluginStoreCore.CATALOG) {
            assertTrue(p.id.matches(Regex("^[a-z0-9_]+$")))
            assertTrue(p.name.isNotBlank())
            assertTrue(p.category.isNotBlank())
            assertTrue(p.description.isNotBlank())
            assertTrue("https required: ${p.url}", p.url.startsWith("https://"))
            assertTrue(p.type == "http" || p.type == "mcp")
            if (p.type == "http") {
                assertTrue("GET expected: ${p.id}", p.method == "GET")
                val declared = p.params.map { it.name }.toSet()
                val used = PluginStoreCore.placeholders(p.url) + PluginStoreCore.placeholders(p.body) +
                    p.headers.values.flatMap { PluginStoreCore.placeholders(it) }
                assertTrue("undeclared placeholders in ${p.id}: ${used - declared}", declared.containsAll(used))
                for (param in p.params) {
                    assertTrue(param.name.matches(Regex("[a-zA-Z0-9_]+")))
                    assertTrue(param.type in setOf("STRING", "NUMBER", "INTEGER", "BOOLEAN", "ARRAY", "OBJECT"))
                    assertTrue(param.description.isNotBlank())
                }
            } else {
                assertTrue(p.params.isEmpty())
                assertTrue(p.note.isNotBlank())
            }
        }
    }

    @Test
    fun slugAndFnNameAreStable() {
        assertEquals("open_meteo_weather", PluginStoreCore.slug("Open-Meteo Weather"))
        assertEquals("tool", PluginStoreCore.slug("   "))
        assertEquals("a_b", PluginStoreCore.slug("  A B!! "))
        assertEquals("custom_open_meteo_weather", PluginStoreCore.fnNameFor("Open-Meteo Weather"))
        assertEquals("custom_x", PluginStoreCore.fnNameFor("custom_x"))
        assertTrue(PluginStoreCore.fnNameFor("x".repeat(100)).length <= 64)
    }

    @Test
    fun byIdFindsByIdAndName() {
        assertEquals("weather", PluginStoreCore.byId("weather")?.id)
        assertEquals("weather", PluginStoreCore.byId("  WEATHER ")?.id)
        assertEquals("fx_rates", PluginStoreCore.byId("Frankfurter FX Rates")?.id)
        assertNull(PluginStoreCore.byId("nope"))
        assertNull(PluginStoreCore.byId(""))
    }

    @Test
    fun searchMatchesAllTokens() {
        val weather = PluginStoreCore.search("weather")
        assertEquals("weather", weather.first().id)
        assertTrue(weather.any { it.id == "weather" })

        val finance = PluginStoreCore.search("finance")
        assertEquals(setOf("crypto_price", "fx_rates"), finance.map { it.id }.toSet())

        val mcp = PluginStoreCore.search("mcp")
        assertTrue(mcp.isNotEmpty())
        assertTrue(mcp.all { it.type == "mcp" || it.description.contains("mcp", true) })
        assertEquals(3, mcp.count { it.type == "mcp" })

        assertEquals(listOf("crypto_price"), PluginStoreCore.search("crypto price").map { it.id })
        assertTrue(PluginStoreCore.search("zzzznomatch").isEmpty())
        assertEquals(PluginStoreCore.CATALOG.size, PluginStoreCore.search("").size)
        assertEquals(PluginStoreCore.CATALOG.size, PluginStoreCore.search("   ").size)
    }

    @Test
    fun filterByCategoryAndType() {
        assertEquals(PluginStoreCore.CATALOG.size, PluginStoreCore.filterByCategory("").size)
        assertEquals(PluginStoreCore.CATALOG.size, PluginStoreCore.filterByCategory("all").size)
        assertEquals(PluginStoreCore.CATALOG.size, PluginStoreCore.filterByCategory("sab").size)
        assertEquals(setOf("crypto_price", "fx_rates"), PluginStoreCore.filterByCategory("finance").map { it.id }.toSet())
        assertEquals(3, PluginStoreCore.filterByCategory("mcp").size)
        assertTrue(PluginStoreCore.filterByCategory("does-not-exist").isEmpty())
    }

    @Test
    fun categoriesHaveCounts() {
        val cats = PluginStoreCore.categories()
        assertTrue(cats.contains("MCP"))
        assertEquals(cats.size, cats.distinct().size)
        assertEquals(PluginStoreCore.CATALOG.size, cats.sumOf { c -> PluginStoreCore.CATALOG.count { it.category == c } })
    }

    @Test
    fun placeholdersExtractsDistinctNames() {
        assertEquals(listOf("a", "b"), PluginStoreCore.placeholders("x {{a}} y {{ b }} {{a}}"))
        assertTrue(PluginStoreCore.placeholders("no placeholders").isEmpty())
        assertTrue(PluginStoreCore.placeholders("{{bad-name}}").isEmpty())
    }

    @Test
    fun matchesInstalledNamesAndFindsPlugin() {
        val weather = PluginStoreCore.byId("weather")!!
        assertTrue(PluginStoreCore.matchesInstalledName(weather, "Open-Meteo Weather"))
        assertTrue(PluginStoreCore.matchesInstalledName(weather, "open-meteo weather"))
        assertTrue(PluginStoreCore.matchesInstalledName(weather, "open_meteo_weather"))
        assertTrue(PluginStoreCore.matchesInstalledName(weather, "weather"))
        assertTrue(PluginStoreCore.matchesInstalledName(weather, "custom_open_meteo_weather"))
        assertFalse(PluginStoreCore.matchesInstalledName(weather, "CoinGecko Crypto Price"))
        assertFalse(PluginStoreCore.matchesInstalledName(weather, ""))

        val mcp = PluginStoreCore.byId("mcp_deepwiki")!!
        assertEquals("mcp_deepwiki", PluginStoreCore.findPluginForInstalledName("DeepWiki MCP")?.id)
        assertNull(PluginStoreCore.findPluginForInstalledName("random tool"))
    }

    @Test
    fun helpTextListsMainActions() {
        val help = PluginStoreCore.helpText()
        for (a in listOf("list", "info", "install", "installed", "uninstall", "export", "import", "status")) {
            assertTrue(help.contains(a))
        }
    }
}
