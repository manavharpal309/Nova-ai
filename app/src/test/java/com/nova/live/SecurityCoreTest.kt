package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityCoreTest {

    @Test
    fun registrableDomainHandlesCommonSuffixes() {
        assertEquals("example.com", SecurityCore.registrableDomain("sub.example.com"))
        assertEquals("example.co.in", SecurityCore.registrableDomain("a.b.example.co.in"))
        assertEquals("paytm-kyc.xyz", SecurityCore.registrableDomain("paytm-kyc.xyz"))
        assertEquals("google.com", SecurityCore.registrableDomain("WWW.Google.COM."))
        assertEquals("uidai.gov.in", SecurityCore.registrableDomain("uidai.gov.in"))
        assertEquals("localhost", SecurityCore.registrableDomain("localhost"))
        assertEquals("192.168.1.1", SecurityCore.registrableDomain("192.168.1.1"))
    }

    @Test
    fun verdictThresholds() {
        assertEquals("safe", SecurityCore.verdictFor(0))
        assertEquals("safe", SecurityCore.verdictFor(27))
        assertEquals("suspicious", SecurityCore.verdictFor(28))
        assertEquals("suspicious", SecurityCore.verdictFor(59))
        assertEquals("dangerous", SecurityCore.verdictFor(60))
        assertEquals("dangerous", SecurityCore.verdictFor(100))
    }

    @Test
    fun officialBrandLinksAreSafe() {
        val google = SecurityCore.scanLink("https://www.google.com")
        assertEquals("safe", google.verdict)
        assertEquals("google.com", google.registrableDomain)
        assertTrue(google.flags.contains("official_brand"))
        assertEquals(0, google.score)

        val paytm = SecurityCore.scanLink("https://paytm.com")
        assertEquals("safe", paytm.verdict)
        assertTrue(paytm.flags.contains("official_brand"))

        val sbi = SecurityCore.scanLink("https://onlinesbi.sbi/login")
        assertEquals("safe", sbi.verdict)
        assertTrue(sbi.flags.contains("official_brand"))
    }

    @Test
    fun fakeBrandDomainIsDangerous() {
        val check = SecurityCore.scanLink("http://paytm-kyc-update.xyz/login")
        assertEquals("dangerous", check.verdict)
        assertEquals(100, check.score)
        assertTrue(check.flags.contains("brand_impersonation"))
        assertTrue(check.flags.contains("suspicious_tld"))
        assertTrue(check.flags.contains("many_hyphens"))
        assertTrue(check.flags.contains("sensitive_host_keywords"))
        assertTrue(check.flags.contains("sensitive_path_keywords"))
    }

    @Test
    fun shortenerIsSuspicious() {
        val check = SecurityCore.scanLink("https://bit.ly/abc")
        assertEquals("suspicious", check.verdict)
        assertEquals(30, check.score)
        assertTrue(check.flags.contains("shortener"))
    }

    @Test
    fun danglingDangerousSchemes() {
        val js = SecurityCore.scanLink("javascript:alert(1)")
        assertEquals("dangerous", js.verdict)
        assertTrue(js.flags.contains("dangerous_scheme"))
        assertEquals("javascript", js.scheme)

        val data = SecurityCore.scanLink("data:text/html,<h1>hi</h1>")
        assertEquals("dangerous", data.verdict)
        assertTrue(data.flags.contains("dangerous_scheme"))
    }

    @Test
    fun ipAndUnicodeHostsAreFlagged() {
        val ip = SecurityCore.scanLink("http://192.168.1.1/login")
        assertEquals("dangerous", ip.verdict)
        assertTrue(ip.flags.contains("ip_host"))

        val uni = SecurityCore.scanLink("https://xn--pytm-kyc.com/")
        assertEquals("dangerous", uni.verdict)
        assertTrue(uni.flags.contains("punycode_or_unicode"))
    }

    @Test
    fun userinfoDisguiseIsDangerous() {
        val check = SecurityCore.scanLink("https://paytm.com@evil.xyz/login")
        assertEquals("dangerous", check.verdict)
        assertTrue(check.flags.contains("userinfo"))
        assertTrue(check.flags.contains("brand_in_userinfo"))
        assertEquals("evil.xyz", check.host)
    }

    @Test
    fun amazonPhishAndExecutableAreDangerous() {
        val phish = SecurityCore.scanLink("https://amazon-offer.xyz/claim")
        assertEquals("dangerous", phish.verdict)
        assertTrue(phish.flags.contains("brand_impersonation"))

        val apk = SecurityCore.scanLink("https://example.com/app.apk")
        assertEquals("dangerous", apk.verdict)
        assertTrue(apk.flags.contains("dangerous_file"))
    }

    @Test
    fun ambiguousBrandsDoNotFalsePositive() {
        val check = SecurityCore.scanLink("https://pineapple.com")
        assertEquals("safe", check.verdict)
        assertFalse(check.flags.contains("brand_impersonation"))

        val cred = SecurityCore.scanLink("https://cred-kyc.xyz")
        assertEquals("dangerous", cred.verdict)
        assertTrue(cred.flags.contains("brand_impersonation"))
    }

    @Test
    fun noSchemeLinkIsNormalized() {
        val check = SecurityCore.scanLink("paytm-kyc.xyz/login")
        assertEquals("dangerous", check.verdict)
        assertTrue(check.flags.contains("no_scheme"))
        assertEquals("https://paytm-kyc.xyz/login", check.normalizedUrl)
        assertEquals("https", check.scheme)
    }

    @Test
    fun extractUrlsFromMixedText() {
        val text = "KYC update karo: http://paytm-kyc-update.xyz/login aur bhejo Rs.500, " +
            "details https://example.com/a?b=1. Email test@example.com par. " +
            "File photo.jpg dekho. Short bit.ly/abc!"
        val urls = SecurityCore.extractUrls(text)
        assertEquals(
            listOf(
                "http://paytm-kyc-update.xyz/login",
                "https://example.com/a?b=1",
                "bit.ly/abc"
            ),
            urls
        )
    }

    @Test
    fun combineChainAddsRedirectFlags() {
        val first = SecurityCore.scanLink("https://bit.ly/abc")
        val second = SecurityCore.scanLink("https://example.com")
        val combined = SecurityCore.combineChain(listOf(first, second), 1)
        assertEquals("suspicious", combined.verdict)
        assertEquals(32, combined.score)
        assertTrue(combined.flags.contains("redirect_chain"))
        assertTrue(combined.flags.contains("shortener"))
        assertEquals("example.com", combined.host)

        val dangerous = SecurityCore.scanLink("https://paytm-kyc.xyz/login")
        val worst = SecurityCore.combineChain(listOf(first, dangerous), 1)
        assertEquals("dangerous", worst.verdict)
        assertEquals(88, worst.score)
    }

    @Test
    fun cleanAppIsLowRisk() {
        val report = SecurityCore.scorePermissions(
            listOf(
                SecurityCore.PERM_INTERNET to true,
                "android.permission.ACCESS_NETWORK_STATE" to true,
                "android.permission.VIBRATE" to true
            )
        )
        assertEquals("low", report.risk)
        assertTrue(report.score < 10)
    }

    @Test
    fun smsPlusInternetIsMediumRisk() {
        val report = SecurityCore.scorePermissions(
            listOf(
                SecurityCore.PERM_INTERNET to true,
                "android.permission.READ_SMS" to true
            )
        )
        assertEquals("medium", report.risk)
        assertEquals(44, report.score)
        assertTrue(report.grantedGroups.contains("sms"))
        assertTrue(report.findings.any { it.contains("SMS") })
    }

    @Test
    fun declaredButNotGrantedWeighsLess() {
        val notGranted = SecurityCore.scorePermissions(
            listOf("android.permission.CAMERA" to false)
        )
        assertEquals(8, notGranted.score)
        assertEquals("low", notGranted.risk)

        val granted = SecurityCore.scorePermissions(
            listOf("android.permission.CAMERA" to true)
        )
        assertEquals(20, granted.score)
        assertTrue(granted.grantedGroups.contains("camera"))
    }

    @Test
    fun highRiskSmsSpywareScoresHigh() {
        val report = SecurityCore.scorePermissions(
            listOf(
                SecurityCore.PERM_INTERNET to true,
                "android.permission.READ_SMS" to true,
                "android.permission.RECEIVE_SMS" to true,
                "android.permission.SEND_SMS" to true,
                "android.permission.READ_CONTACTS" to true,
                "android.permission.CAMERA" to true,
                "android.permission.RECORD_AUDIO" to true,
                "android.permission.ACCESS_FINE_LOCATION" to true
            ),
            setOf("accessibility", "notification_listener")
        )
        assertEquals("high", report.risk)
        assertEquals(100, report.score)
        assertTrue(report.findings.any { it.contains("Accessibility") })
        assertTrue(report.findings.any { it.contains("OTP") })
    }

    @Test
    fun specialAccessOnlyScoring() {
        val low = SecurityCore.scorePermissions(emptyList(), setOf("accessibility"))
        assertEquals(20, low.score)
        assertEquals("low", low.risk)

        val high = SecurityCore.scorePermissions(
            emptyList(),
            setOf("accessibility", "notification_listener", "device_admin", "install_packages")
        )
        assertEquals("high", high.risk)
        assertEquals(67, high.score)

        val combo = SecurityCore.scorePermissions(
            listOf(SecurityCore.PERM_INTERNET to true),
            setOf("accessibility")
        )
        assertEquals("medium", combo.risk)
        assertEquals(30, combo.score)
    }
}
