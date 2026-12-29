package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionCatalogTest {

    @Test
    fun allPermissionKindsAreUnique() {
        val kinds = PermissionCatalog.all.map { it.kind }
        assertEquals(kinds.size, kinds.toSet().size)
        assertEquals(23, kinds.size)
    }

    @Test
    fun includesEveryPermissionNovaNeeds() {
        val required = listOf(
            "mic", "notif_perm", "battery", "exact_alarm", "install",
            "sms_read", "phone", "call_log", "contacts", "write_contacts",
            "camera", "media", "location", "files",
            "calendar", "health",
            "notifications", "accessibility", "usage", "overlay",
            "write_settings", "dnd", "termux"
        )
        assertEquals(required.toSet(), PermissionCatalog.all.map { it.kind }.toSet())
        for (kind in required) {
            assertNotNull(PermissionCatalog.byKind(kind))
        }
        assertNull(PermissionCatalog.byKind("unknown"))
    }

    @Test
    fun groupsAreNonEmptyAndTitlesAreUnique() {
        assertEquals(5, PermissionCatalog.groups.size)
        val titles = PermissionCatalog.groups.map { it.title }
        assertEquals(titles.size, titles.toSet().size)
        for (group in PermissionCatalog.groups) {
            assertTrue(group.title.isNotBlank())
            assertTrue(group.items.isNotEmpty())
            assertTrue(group.items.all { it.title.isNotBlank() && it.desc.isNotBlank() })
        }
    }
}
