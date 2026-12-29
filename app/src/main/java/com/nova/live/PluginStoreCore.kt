package com.nova.live

import java.util.Locale

object PluginStoreCore {

    const val CUSTOM_PREFIX = "custom_"
    private val NAME_RE = Regex("[^a-z0-9_]+")
    private val PLACEHOLDER = Regex("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*\\}\\}")

    data class Param(
        val name: String,
        val type: String,
        val description: String,
        val required: Boolean = true
    )

    data class Plugin(
        val id: String,
        val name: String,
        val category: String,
        val type: String,
        val description: String,
        val url: String,
        val method: String = "GET",
        val headers: Map<String, String> = emptyMap(),
        val params: List<Param> = emptyList(),
        val body: String = "",
        val author: String = "Nova",
        val version: String = "1.0",
        val note: String = ""
    )

    val CATALOG: List<Plugin> = listOf(
        Plugin(
            id = "weather",
            name = "Open-Meteo Weather",
            category = "Weather",
            type = "http",
            description = "Kisi bhi lat/lng ka current weather: temperature, humidity aur wind speed (Open-Meteo, no API key).",
            url = "https://api.open-meteo.com/v1/forecast?latitude={{latitude}}&longitude={{longitude}}&current=temperature_2m,relative_humidity_2m,wind_speed_10m&timezone=auto",
            params = listOf(
                Param("latitude", "NUMBER", "Latitude, jaise 28.6139"),
                Param("longitude", "NUMBER", "Longitude, jaise 77.2090")
            )
        ),
        Plugin(
            id = "crypto_price",
            name = "CoinGecko Crypto Price",
            category = "Finance",
            type = "http",
            description = "Crypto coin ka current price kisi bhi currency me (CoinGecko, no API key).",
            url = "https://api.coingecko.com/api/v3/simple/price?ids={{coin}}&vs_currencies={{currency}}",
            params = listOf(
                Param("coin", "STRING", "Coin id, jaise bitcoin, ethereum, solana"),
                Param("currency", "STRING", "Currency code, jaise inr, usd")
            )
        ),
        Plugin(
            id = "fx_rates",
            name = "Frankfurter FX Rates",
            category = "Finance",
            type = "http",
            description = "Currency exchange rates (Frankfurter ECB data, no API key).",
            url = "https://api.frankfurter.app/latest?from={{from}}&to={{to}}",
            params = listOf(
                Param("from", "STRING", "Base currency, jaise USD"),
                Param("to", "STRING", "Target currency, jaise INR")
            )
        ),
        Plugin(
            id = "wikipedia",
            name = "Wikipedia Summary",
            category = "Knowledge",
            type = "http",
            description = "Kisi bhi topic ka Wikipedia summary aur page link.",
            url = "https://en.wikipedia.org/api/rest_v1/page/summary/{{title}}",
            params = listOf(
                Param("title", "STRING", "Wikipedia page title, jaise Artificial_intelligence")
            )
        ),
        Plugin(
            id = "dictionary",
            name = "Dictionary Lookup",
            category = "Knowledge",
            type = "http",
            description = "English word ka meaning, pronunciation aur example (dictionaryapi.dev, no API key).",
            url = "https://api.dictionaryapi.dev/api/v2/entries/en/{{word}}",
            params = listOf(
                Param("word", "STRING", "English word, jaise serendipity")
            )
        ),
        Plugin(
            id = "github_user",
            name = "GitHub User Info",
            category = "Developer",
            type = "http",
            description = "GitHub user ka profile, public repos aur followers count.",
            url = "https://api.github.com/users/{{username}}",
            headers = mapOf(
                "Accept" to "application/vnd.github+json",
                "User-Agent" to "Nova/2.53"
            ),
            params = listOf(
                Param("username", "STRING", "GitHub username, jaise manavharpal309")
            )
        ),
        Plugin(
            id = "ip_geo",
            name = "IP Geolocation",
            category = "Developer",
            type = "http",
            description = "IP address ki city, country, ISP aur timezone (ipwho.is). Khali ip par apna IP.",
            url = "https://ipwho.is/{{ip}}",
            params = listOf(
                Param("ip", "STRING", "IP address, jaise 8.8.8.8 (khali chhodo apne IP ke liye)", required = false)
            )
        ),
        Plugin(
            id = "holidays",
            name = "Public Holidays",
            category = "Utility",
            type = "http",
            description = "Kisi country ke public holidays ek saal ke liye (Nager.Date, no API key).",
            url = "https://date.nager.at/api/v3/PublicHolidays/{{year}}/{{country}}",
            params = listOf(
                Param("year", "NUMBER", "Year, jaise 2026"),
                Param("country", "STRING", "ISO country code, jaise IN, US")
            )
        ),
        Plugin(
            id = "books",
            name = "Open Library Search",
            category = "Knowledge",
            type = "http",
            description = "Books dhundo title ya author se (Open Library, no API key).",
            url = "https://openlibrary.org/search.json?q={{query}}&limit=5",
            params = listOf(
                Param("query", "STRING", "Book title ya author, jaise atomic habits")
            )
        ),
        Plugin(
            id = "mcp_deepwiki",
            name = "DeepWiki MCP",
            category = "MCP",
            type = "mcp",
            description = "GitHub repos ke code/docs ke sawal-jawab ke liye public remote MCP server.",
            url = "https://mcp.deepwiki.com/mcp",
            note = "Install ke baad MCP sync hota hai; tools 'mcp_deepwiki_*' naam se milte hain."
        ),
        Plugin(
            id = "mcp_context7",
            name = "Context7 MCP",
            category = "MCP",
            type = "mcp",
            description = "Libraries aur frameworks ke latest docs ke liye remote MCP server (Context7).",
            url = "https://mcp.context7.com/mcp",
            note = "Sync ke baad docs lookup tools milte hain; kuch cases me Context7 API key optional hoti hai."
        ),
        Plugin(
            id = "mcp_microsoft_learn",
            name = "Microsoft Learn MCP",
            category = "MCP",
            type = "mcp",
            description = "Microsoft, Azure aur .NET docs search ke liye official remote MCP server.",
            url = "https://learn.microsoft.com/api/mcp",
            note = "Public remote MCP server; sync ke baad docs search tools milte hain."
        )
    )

    fun slug(value: String): String {
        val s = value.trim().lowercase(Locale.ROOT).replace(NAME_RE, "_").trim('_')
        return s.ifEmpty { "tool" }
    }

    fun fnNameFor(rawName: String): String {
        val s = slug(rawName)
        return (if (s.startsWith(CUSTOM_PREFIX)) s else CUSTOM_PREFIX + s).take(64)
    }

    fun byId(raw: String): Plugin? {
        val k = raw.trim().lowercase(Locale.ROOT)
        if (k.isEmpty()) return null
        return CATALOG.firstOrNull { it.id == k }
            ?: CATALOG.firstOrNull { it.name.lowercase(Locale.ROOT) == k }
    }

    fun search(query: String): List<Plugin> {
        val tokens = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return CATALOG
        return CATALOG.filter { p ->
            val hay = listOf(p.id, p.name, p.category, p.type, p.description).joinToString("\n").lowercase(Locale.ROOT)
            tokens.all { hay.contains(it) }
        }
    }

    fun filterByCategory(rawCategory: String): List<Plugin> {
        val c = rawCategory.trim().lowercase(Locale.ROOT)
        if (c.isEmpty() || c == "all" || c == "sab") return CATALOG
        return CATALOG.filter { it.category.equals(c, ignoreCase = true) || it.type.equals(c, ignoreCase = true) }
    }

    fun categories(): List<String> = CATALOG.map { it.category }.distinct()

    fun asCatalogName(raw: String): String = raw.trim()

    fun placeholders(text: String): List<String> =
        PLACEHOLDER.findAll(text).map { it.groupValues[1] }.distinct().toList()

    fun matchesInstalledName(plugin: Plugin, installed: String): Boolean {
        val i = installed.trim()
        if (i.isEmpty()) return false
        return i.equals(plugin.name, ignoreCase = true) || i.equals(plugin.id, ignoreCase = true) ||
            slug(i) == slug(plugin.name) || i.equals(fnNameFor(plugin.name), ignoreCase = true)
    }

    fun findPluginForInstalledName(installed: String): Plugin? {
        val i = installed.trim()
        if (i.isEmpty()) return null
        return CATALOG.firstOrNull { matchesInstalledName(it, i) }
    }

    fun helpText(): String =
        "plugin_store actions: list [category=... query=...], info id=<id>, install id=<id>, installed, uninstall name=<tool/server name>, export, import data=<json> (ya url=<https://...json>), status"
}
