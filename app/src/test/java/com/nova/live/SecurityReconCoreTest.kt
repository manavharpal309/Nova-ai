package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityReconCoreTest {

    @Test
    fun parsePortsHandlesListsRangesAndDuplicates() {
        val res = SecurityReconCore.parsePorts("80, 443 22-24,80")
        assertTrue(res.error, res.error.isEmpty())
        assertEquals(listOf(80, 443, 22, 23, 24), res.ports)

        val single = SecurityReconCore.parsePorts(" 8080 ")
        assertEquals(listOf(8080), single.ports)
    }

    @Test
    fun parsePortsRejectsInvalidInput() {
        assertTrue(SecurityReconCore.parsePorts("").error.contains("khali"))
        assertTrue(SecurityReconCore.parsePorts("abc").error.contains("galat"))
        assertTrue(SecurityReconCore.parsePorts("0").error.contains("galat"))
        assertTrue(SecurityReconCore.parsePorts("70000").error.contains("galat"))
        assertTrue(SecurityReconCore.parsePorts("100-50").error.contains("ulta"))
        assertTrue(SecurityReconCore.parsePorts("1-200").error.contains("max"))
        assertEquals(emptyList<Int>(), SecurityReconCore.parsePorts("1-200").ports)
        val overLimit = SecurityReconCore.parsePorts("1-5", max = 3)
        assertTrue(overLimit.error.isNotEmpty())
        assertEquals(emptyList<Int>(), overLimit.ports)
        assertEquals(listOf(1, 2, 3), SecurityReconCore.parsePorts("1-3", max = 3).ports)
    }

    @Test
    fun ipAndPrivateDetection() {
        assertTrue(SecurityReconCore.isIpv4("192.168.1.1"))
        assertTrue(SecurityReconCore.isIpv4("0.0.0.0"))
        assertTrue(SecurityReconCore.isIpv4("255.255.255.255"))
        assertFalse(SecurityReconCore.isIpv4("256.1.1.1"))
        assertFalse(SecurityReconCore.isIpv4("1.2.3"))
        assertFalse(SecurityReconCore.isIpv4("a.b.c.d"))
        assertTrue(SecurityReconCore.isIpv4(" 1.2.3.4 "))

        assertTrue(SecurityReconCore.isPrivateIp("localhost"))
        assertTrue(SecurityReconCore.isPrivateIp("LOCALHOST"))
        assertTrue(SecurityReconCore.isPrivateIp("10.0.0.5"))
        assertTrue(SecurityReconCore.isPrivateIp("127.0.0.1"))
        assertTrue(SecurityReconCore.isPrivateIp("169.254.1.2"))
        assertTrue(SecurityReconCore.isPrivateIp("172.16.0.1"))
        assertTrue(SecurityReconCore.isPrivateIp("172.31.255.255"))
        assertTrue(SecurityReconCore.isPrivateIp("192.168.0.1"))
        assertFalse(SecurityReconCore.isPrivateIp("172.32.0.1"))
        assertFalse(SecurityReconCore.isPrivateIp("8.8.8.8"))
        assertFalse(SecurityReconCore.isPrivateIp("example.com"))
    }

    @Test
    fun cidrParsingAndNetworkTargets() {
        assertEquals("192.168.1.5" to 24, SecurityReconCore.parseCidr("192.168.1.5/24"))
        assertEquals("192.168.1.5" to 24, SecurityReconCore.parseCidr(" 192.168.1.5 "))
        assertEquals("10.0.0.1" to 30, SecurityReconCore.parseCidr("10.0.0.1/30"))
        assertNull(SecurityReconCore.parseCidr(""))
        assertNull(SecurityReconCore.parseCidr("192.168.1.5/33"))
        assertNull(SecurityReconCore.parseCidr("192.168.1.5/x"))
        assertNull(SecurityReconCore.parseCidr("300.1.1.1/24"))

        val hosts = SecurityReconCore.networkTargets("192.168.1.0", 24)
        assertEquals(254, hosts.size)
        assertEquals("192.168.1.1", hosts.first())
        assertEquals("192.168.1.254", hosts.last())

        val small = SecurityReconCore.networkTargets("192.168.1.5", 30)
        assertEquals(listOf("192.168.1.5", "192.168.1.6"), small)

        assertEquals(emptyList<String>(), SecurityReconCore.networkTargets("8.8.8.8", 24))
        assertEquals(emptyList<String>(), SecurityReconCore.networkTargets("127.0.0.1", 24))
        assertEquals(emptyList<String>(), SecurityReconCore.networkTargets("192.168.1.0", 16))
        assertEquals(emptyList<String>(), SecurityReconCore.networkTargets("not-an-ip", 24))
    }

    @Test
    fun domainAndUrlNormalization() {
        assertEquals("example.com", SecurityReconCore.normalizeDomain("https://www.Example.com/path?x=1#frag"))
        assertEquals("sub.example.co.in", SecurityReconCore.normalizeDomain("HTTP://user@Sub.Example.co.in:8080/a"))
        assertEquals("example.com", SecurityReconCore.normalizeDomain("example.com."))
        assertNull(SecurityReconCore.normalizeDomain(""))
        assertNull(SecurityReconCore.normalizeDomain("localhost"))
        assertNull(SecurityReconCore.normalizeDomain("bad domain.com"))
        assertNull(SecurityReconCore.normalizeDomain("-bad.com"))
        assertNull(SecurityReconCore.normalizeDomain("example.c"))
        assertNull(SecurityReconCore.normalizeDomain("192.168.1.1"))

        assertEquals("example.com", SecurityReconCore.hostFromUrl("example.com/a/b"))
        assertEquals("example.com", SecurityReconCore.hostFromUrl("http://user@example.com:8080/x"))
        assertEquals("localhost", SecurityReconCore.hostFromUrl("localhost:8080"))
        assertEquals("192.168.1.1", SecurityReconCore.hostFromUrl("192.168.1.1:80"))
        assertNull(SecurityReconCore.hostFromUrl("[::1]:80"))
        assertNull(SecurityReconCore.hostFromUrl("  "))

        assertEquals("https://Example.com/a", SecurityReconCore.normalizeUrl("Example.com/a"))
        assertEquals("http://example.com", SecurityReconCore.normalizeUrl("HTTP://example.com"))
        assertNull(SecurityReconCore.normalizeUrl("ftp://example.com"))
        assertNull(SecurityReconCore.normalizeUrl(""))
    }

    @Test
    fun headerAuditFindsMissingSecurityHeaders() {
        val full = mapOf(
            "Strict-Transport-Security" to "max-age=1",
            "Content-Security-Policy" to "default-src 'self'",
            "X-Frame-Options" to "DENY",
            "X-Content-Type-Options" to "nosniff",
            "Referrer-Policy" to "no-referrer",
            "Permissions-Policy" to "geolocation=()"
        )
        assertTrue(SecurityReconCore.headerFindings(full).isEmpty())

        val partial = mapOf("x-frame-options" to "DENY", "Server" to "nginx")
        val missing = SecurityReconCore.headerFindings(partial)
        assertFalse(missing.contains("x-frame-options"))
        assertTrue(missing.contains("strict-transport-security"))
        assertTrue(missing.contains("content-security-policy"))
        assertEquals(5, missing.size)

        assertTrue(SecurityReconCore.serverDisclosure("nginx"))
        assertFalse(SecurityReconCore.serverDisclosure(""))
        assertFalse(SecurityReconCore.serverDisclosure(null))
    }

    @Test
    fun rootDetectionAndHardening() {
        val found = SecurityReconCore.rootPathsFound(setOf("/system/bin/su", "/data/local/su", "/nope"))
        assertEquals(listOf("/system/bin/su", "/data/local/su"), found)
        assertTrue(SecurityReconCore.rootPathsFound(emptySet()).isEmpty())

        assertTrue(SecurityReconCore.hardeningFindings(false, false, true, false, false).isEmpty())
        val all = SecurityReconCore.hardeningFindings(true, true, false, true, true)
        assertEquals(5, all.size)

        assertEquals(100, SecurityReconCore.hardeningScore(emptyList(), false))
        assertEquals(40, SecurityReconCore.hardeningScore(emptyList(), true))
        val adb = SecurityReconCore.hardeningFindings(true, false, true, false, false)
        assertEquals(80, SecurityReconCore.hardeningScore(adb, false))
        val dev = SecurityReconCore.hardeningFindings(false, true, true, false, false)
        assertEquals(92, SecurityReconCore.hardeningScore(dev, false))
        val lock = SecurityReconCore.hardeningFindings(false, false, false, false, false)
        assertEquals(80, SecurityReconCore.hardeningScore(lock, false))
        val score = SecurityReconCore.hardeningScore(all, true)
        assertTrue(score in 0..40)
        assertEquals(57, SecurityReconCore.hardeningScore(SecurityReconCore.hardeningFindings(true, true, true, false, false, debuggable = true), false))
    }

    @Test
    fun permissionsAndPortRisk() {
        val perms = listOf(
            "android.permission.CAMERA",
            "android.permission.CAMERA",
            " android.permission.READ_SMS ",
            "android.permission.INTERNET"
        )
        assertEquals(
            listOf("android.permission.CAMERA", "android.permission.READ_SMS"),
            SecurityReconCore.riskyPermissions(perms)
        )
        assertTrue(SecurityReconCore.riskyPermissions(listOf("com.example.NORMAL")).isEmpty())

        assertEquals("none", SecurityReconCore.permissionRisk(0))
        assertEquals("low", SecurityReconCore.permissionRisk(1))
        assertEquals("medium", SecurityReconCore.permissionRisk(2))
        assertEquals("medium", SecurityReconCore.permissionRisk(4))
        assertEquals("high", SecurityReconCore.permissionRisk(5))
        assertEquals("high", SecurityReconCore.permissionRisk(20))

        assertEquals("ssh", SecurityReconCore.serviceName(22))
        assertEquals("rdp", SecurityReconCore.serviceName(3389))
        assertEquals("unknown", SecurityReconCore.serviceName(9999))
        assertEquals("high", SecurityReconCore.portRisk(3389))
        assertEquals("high", SecurityReconCore.portRisk(5555))
        assertEquals("medium", SecurityReconCore.portRisk(22))
        assertEquals("medium", SecurityReconCore.portRisk(8080))
        assertEquals("low", SecurityReconCore.portRisk(80))
        assertEquals("low", SecurityReconCore.portRisk(9999))
    }
}
