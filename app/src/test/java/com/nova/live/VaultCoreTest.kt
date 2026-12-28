package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class VaultCoreTest {

    private val now = 1_800_000_000_000L

    private fun add(entries: List<VaultCore.Entry>, draft: VaultCore.Draft, at: Long = now, id: String? = null): List<VaultCore.Entry> {
        val res = if (id != null) VaultCore.add(entries, draft, at, id) else VaultCore.add(entries, draft, at)
        assertTrue("add failed: ${res.error}", res.ok)
        return res.entries
    }

    @Test
    fun normalizeTypeHandlesAliases() {
        assertEquals("login", VaultCore.normalizeType("Password"))
        assertEquals("login", VaultCore.normalizeType("credentials"))
        assertEquals("login", VaultCore.normalizeType(""))
        assertEquals("wifi", VaultCore.normalizeType("Wi-Fi"))
        assertEquals("api", VaultCore.normalizeType("API Key"))
        assertEquals("note", VaultCore.normalizeType("secure note"))
        assertEquals("card", VaultCore.normalizeType("Debit Card"))
        assertEquals("other", VaultCore.normalizeType("banana"))
    }

    @Test
    fun normalizeTagsCleansAndLimits() {
        val tags = VaultCore.normalizeTags(listOf(" Work ", "#Finance", "work,ott", "", "A".repeat(30)))
        assertEquals(listOf("work", "finance", "ott", "a".repeat(VaultCore.MAX_TAG_LEN)), tags)

        val many = VaultCore.normalizeTags((1..15).map { "tag$it" })
        assertEquals(VaultCore.MAX_TAGS, many.size)
        assertEquals("tag1", many.first())
        assertEquals("tag10", many.last())

        assertEquals(listOf("work", "finance"), VaultCore.normalizeTags("work; finance, #work"))
        assertEquals(emptyList<String>(), VaultCore.normalizeTags(" , ; "))
    }

    @Test
    fun addValidatesAndTrims() {
        val missing = VaultCore.add(emptyList(), VaultCore.Draft(title = "   "), now)
        assertFalse(missing.ok)
        assertTrue(missing.error.contains("Title"))

        val res = VaultCore.add(
            emptyList(),
            VaultCore.Draft(
                title = "  Netflix  ",
                type = "password",
                username = "  xyz@gmail.com ",
                password = "  hunter2  ",
                url = " https://netflix.com ",
                notes = " family plan\nprofile 2 ",
                tags = listOf("OTT", " #entertainment ")
            ),
            now,
            "vtest0001"
        )
        assertTrue(res.ok)
        val e = res.entry!!
        assertEquals("vtest0001", e.id)
        assertEquals("login", e.type)
        assertEquals("Netflix", e.title)
        assertEquals("xyz@gmail.com", e.username)
        assertEquals("hunter2", e.password)
        assertEquals("https://netflix.com", e.url)
        assertEquals("family plan\nprofile 2", e.notes)
        assertEquals(listOf("ott", "entertainment"), e.tags)
        assertEquals(now, e.createdAt)
        assertEquals(now, e.updatedAt)
        assertEquals(1, res.entries.size)

        val long = VaultCore.add(emptyList(), VaultCore.Draft(title = "T".repeat(120)), now).entry!!
        assertEquals(VaultCore.MAX_TITLE, long.title.length)
    }

    @Test
    fun addRejectsDuplicateIdAndFullVault() {
        val entries = add(emptyList(), VaultCore.Draft(title = "Netflix"), id = "vdup00001")
        val dup = VaultCore.add(entries, VaultCore.Draft(title = "Another"), now, "vdup00001")
        assertFalse(dup.ok)

        var full = emptyList<VaultCore.Entry>()
        for (i in 0 until VaultCore.MAX_ENTRIES) {
            full = add(full, VaultCore.Draft(title = "Entry $i"), id = "v" + i.toString().padStart(8, '0'))
        }
        assertEquals(VaultCore.MAX_ENTRIES, full.size)
        val overflow = VaultCore.add(full, VaultCore.Draft(title = "One more"), now)
        assertFalse(overflow.ok)
        assertTrue(overflow.error.contains("full"))
    }

    @Test
    fun findByIdTitlePartialAndAmbiguous() {
        var entries = add(emptyList(), VaultCore.Draft(title = "Netflix", username = "xyz@gmail.com"), id = "vnet00001")
        entries = add(entries, VaultCore.Draft(title = "Instagram"), id = "vinst0002")
        entries = add(entries, VaultCore.Draft(title = "Bank", username = "savings"), id = "vbank0001")
        entries = add(entries, VaultCore.Draft(title = "Bank", username = "current"), id = "vbank0002")

        assertTrue(VaultCore.find(entries, "vnet00001").ok)
        assertEquals("Netflix", VaultCore.find(entries, "VNET00001").entry?.title)
        assertEquals("Netflix", VaultCore.find(entries, "netflix").entry?.title)
        assertEquals("Instagram", VaultCore.find(entries, "Insta").entry?.title)
        assertEquals("Bank", VaultCore.find(entries, "vbank0002").entry?.title)
        assertEquals("vbank0002", VaultCore.find(entries, "Bank").candidates.firstOrNull { it.username == "current" }?.id)

        val ambiguous = VaultCore.find(entries, "Bank")
        assertFalse(ambiguous.ok)
        assertEquals(2, ambiguous.candidates.size)
        assertTrue(ambiguous.error.contains("id"))

        val missing = VaultCore.find(entries, "zzz")
        assertFalse(missing.ok)
        assertTrue(missing.error.contains("nahi mila"))
        assertFalse(VaultCore.find(entries, "   ").ok)
    }

    @Test
    fun updateChangesFieldsAndPreservesOthers() {
        val entries = add(
            emptyList(),
            VaultCore.Draft(title = "Netflix", username = "xyz@gmail.com", password = "old", notes = "old note", tags = listOf("ott")),
            id = "vnet00001"
        )
        val res = VaultCore.update(
            entries,
            "netflix",
            VaultCore.Changes(password = "newpass", notes = "new note", tags = listOf("ott", "video")),
            now + 5000
        )
        assertTrue(res.ok)
        val e = res.entry!!
        assertEquals("Netflix", e.title)
        assertEquals("xyz@gmail.com", e.username)
        assertEquals("newpass", e.password)
        assertEquals("new note", e.notes)
        assertEquals(listOf("ott", "video"), e.tags)
        assertEquals(now, e.createdAt)
        assertEquals(now + 5000, e.updatedAt)
        assertEquals("newpass", res.entries.first { it.id == "vnet00001" }.password)

        val cleared = VaultCore.update(res.entries, "vnet00001", VaultCore.Changes(username = "", tags = emptyList()), now + 6000)
        assertTrue(cleared.ok)
        assertEquals("", cleared.entry!!.username)
        assertTrue(cleared.entry!!.tags.isEmpty())
        assertEquals("Netflix", cleared.entry!!.title)

        val renamed = VaultCore.update(cleared.entries, "vnet00001", VaultCore.Changes(title = "Netflix India"), now + 7000)
        assertTrue(renamed.ok)
        assertEquals("Netflix India", renamed.entry!!.title)
        assertEquals(now + 7000, renamed.entry!!.updatedAt)

        val emptyTitle = VaultCore.update(renamed.entries, "vnet00001", VaultCore.Changes(title = "   "), now + 8000)
        assertFalse(emptyTitle.ok)
        assertTrue(emptyTitle.error.contains("Title"))

        val missing = VaultCore.update(renamed.entries, "unknown", VaultCore.Changes(password = "x"), now + 9000)
        assertFalse(missing.ok)
    }

    @Test
    fun deleteRemovesOnlyTarget() {
        var entries = add(emptyList(), VaultCore.Draft(title = "Netflix"), id = "vnet00001")
        entries = add(entries, VaultCore.Draft(title = "Instagram"), id = "vinst0002")
        val res = VaultCore.delete(entries, "Netflix")
        assertTrue(res.ok)
        assertEquals("vnet00001", res.entry?.id)
        assertEquals(listOf("Instagram"), res.entries.map { it.title })
        assertFalse(VaultCore.delete(res.entries, "Netflix").ok)
        val byId = VaultCore.delete(res.entries, "vinst0002")
        assertTrue(byId.ok)
        assertTrue(byId.entries.isEmpty())
    }

    @Test
    fun searchMatchesAllFieldsAndTokens() {
        var entries = add(
            emptyList(),
            VaultCore.Draft(title = "Netflix", username = "xyz@gmail.com", notes = "family plan", tags = listOf("ott", "video")),
            at = now,
            id = "vnet00001"
        )
        entries = add(entries, VaultCore.Draft(title = "HDFC Card", type = "card", notes = "card ending 1234"), at = now + 1000, id = "vcard0001")
        entries = add(entries, VaultCore.Draft(title = "Home WiFi", type = "wifi", password = "wifipass"), at = now + 2000, id = "vwifi0001")

        assertEquals(listOf("Home WiFi"), VaultCore.search(entries, "wifi").map { it.title })
        assertEquals(listOf("HDFC Card"), VaultCore.search(entries, "ending 1234").map { it.title })
        assertEquals(listOf("Netflix"), VaultCore.search(entries, "ott family").map { it.title })
        assertEquals(listOf("Netflix"), VaultCore.search(entries, "xyz@gmail.com").map { it.title })
        assertEquals(listOf("Home WiFi"), VaultCore.search(entries, "vwifi0001").map { it.title })
        assertTrue(VaultCore.search(entries, "zzz").isEmpty())
        assertEquals(listOf("Home WiFi", "HDFC Card", "Netflix"), VaultCore.search(entries, " ").map { it.title })
    }

    @Test
    fun sortedUsesUpdatedThenTitle() {
        var entries = add(emptyList(), VaultCore.Draft(title = "Bravo"), at = now, id = "vb0000001")
        entries = add(entries, VaultCore.Draft(title = "Alpha"), at = now, id = "va0000001")
        entries = add(entries, VaultCore.Draft(title = "Charlie"), at = now + 1000, id = "vc0000001")
        assertEquals(listOf("Charlie", "Alpha", "Bravo"), VaultCore.sorted(entries).map { it.title })
        entries = VaultCore.update(entries, "vb0000001", VaultCore.Changes(password = "x"), now + 2000).entries
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), VaultCore.sorted(entries).map { it.title })
    }

    @Test
    fun maskHidesValue() {
        assertEquals("", VaultCore.mask(""))
        val masked = VaultCore.mask("hunter2")
        assertEquals("••••••", masked)
        assertFalse(masked.contains("hunter2"))
        assertFalse(masked.contains("h"))
    }

    @Test
    fun generatePasswordRespectsOptionsAndLength() {
        val full = VaultCore.generatePassword(20, symbols = true, digits = true, uppercase = true, random = Random(42))
        assertEquals(20, full.length)
        assertTrue(full.any { it in 'a'..'z' })
        assertTrue(full.any { it in 'A'..'Z' })
        assertTrue(full.any { it in '0'..'9' })
        assertTrue(full.any { !it.isLetterOrDigit() })

        val lowerOnly = VaultCore.generatePassword(12, symbols = false, digits = false, uppercase = false, random = Random(7))
        assertEquals(12, lowerOnly.length)
        assertTrue(lowerOnly.all { it in 'a'..'z' })

        val noSymbols = VaultCore.generatePassword(16, symbols = false, digits = true, uppercase = true, random = Random(9))
        assertTrue(noSymbols.all { it.isLetterOrDigit() })
        assertTrue(noSymbols.any { it in 'A'..'Z' })
        assertTrue(noSymbols.any { it in '0'..'9' })

        assertEquals(6, VaultCore.generatePassword(1, random = Random(1)).length)
        assertEquals(64, VaultCore.generatePassword(200, random = Random(1)).length)

        val sortedA = VaultCore.generatePassword(24, random = Random(123)).toCharArray().sorted().joinToString("")
        val sortedB = VaultCore.generatePassword(24, random = Random(123)).toCharArray().sorted().joinToString("")
        assertEquals(sortedA, sortedB)
        assertNotEquals(sortedA, VaultCore.generatePassword(24, random = Random(456)).toCharArray().sorted().joinToString(""))
    }

    @Test
    fun strengthLabels() {
        assertEquals("weak", VaultCore.strength(""))
        assertEquals("weak", VaultCore.strength("abcdefgh"))
        assertEquals("medium", VaultCore.strength("Abcdef12"))
        assertEquals("strong", VaultCore.strength("Abcdef12!xyz"))
        assertEquals("strong", VaultCore.strength(VaultCore.generatePassword(16, random = Random(5))))
    }

    @Test
    fun newIdHasExpectedFormatAndAvoidsExisting() {
        val id = VaultCore.newId()
        assertTrue(id.startsWith("v"))
        assertEquals(9, id.length)
        val existing = listOf(
            VaultCore.Entry(id, "login", "T", "", "", "", "", emptyList(), now, now)
        )
        assertNotEquals(id, VaultCore.newId(existing))
    }
}
