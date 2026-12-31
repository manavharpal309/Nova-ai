package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UltronCoreTest {

    @Test
    fun summonPhrasesTurnUltronOn() {
        assertEquals("on", UltronCore.personaCommand("Nova Ultron ko bulao"))
        assertEquals("on", UltronCore.personaCommand("ultron ko bulao"))
        assertEquals("on", UltronCore.personaCommand("Ultron ko bula do please"))
        assertEquals("on", UltronCore.personaCommand("Ultron mode on karo"))
        assertEquals("on", UltronCore.personaCommand("bring ultron"))
        assertEquals("on", UltronCore.personaCommand("summon ultron"))
        assertEquals("on", UltronCore.personaCommand("Ultron aaja"))
    }

    @Test
    fun dismissPhrasesTurnUltronOff() {
        assertEquals("off", UltronCore.personaCommand("Ultron ko band karo"))
        assertEquals("off", UltronCore.personaCommand("ultron off karo"))
        assertEquals("off", UltronCore.personaCommand("deactivate ultron"))
        assertEquals("off", UltronCore.personaCommand("wapas Nova"))
        assertEquals("off", UltronCore.personaCommand("normal mode"))
    }

    @Test
    fun unrelatedPhrasesAreIgnored() {
        assertNull(UltronCore.personaCommand("open Ultron app"))
        assertNull(UltronCore.personaCommand("ultron kya hai"))
        assertNull(UltronCore.personaCommand("time kya hai"))
        assertNull(UltronCore.personaCommand(""))
        assertNull(UltronCore.personaCommand("wapas"))
    }

    @Test
    fun bankingAndPasswordAppsAreBlocked() {
        assertTrue(UltronCore.isBlockedPackage("com.paytm.paytm"))
        assertTrue(UltronCore.isBlockedPackage("com.phonepe.app"))
        assertTrue(UltronCore.isBlockedPackage("com.sbi.litesbi"))
        assertTrue(UltronCore.isBlockedPackage("com.onepassword.android"))
        assertTrue(UltronCore.isBlockedPackage("com.google.android.apps.nbu.paisa.user"))
        assertFalse(UltronCore.isBlockedPackage("com.whatsapp"))
        assertFalse(UltronCore.isBlockedPackage("com.android.settings"))
        assertFalse(UltronCore.isBlockedPackage(null))
    }

    @Test
    fun sensitiveFieldsAreDetected() {
        assertTrue(UltronCore.isSensitiveField("EditText", "password", null, null, true))
        assertTrue(UltronCore.isSensitiveField("EditText", "et_upi_pin", null, null, false))
        assertTrue(UltronCore.isSensitiveField("EditText", null, "Enter OTP", null, false))
        assertTrue(UltronCore.isSensitiveField("EditText", null, null, "CVV", false))
        assertFalse(UltronCore.isSensitiveField("EditText", "search", "Search", "hello", false))
        assertTrue(UltronCore.isSensitiveInputType(0x81))
        assertTrue(UltronCore.isSensitiveInputType(0x10))
        assertFalse(UltronCore.isSensitiveInputType(0x01))
    }

    @Test
    fun riskyActionsNeedConfirmation() {
        assertTrue(UltronCore.isRiskyLabel("Send"))
        assertTrue(UltronCore.isRiskyLabel("Message bhejo"))
        assertTrue(UltronCore.isRiskyLabel("Pay Now"))
        assertTrue(UltronCore.isRiskyLabel("Delete"))
        assertTrue(UltronCore.isRiskyLabel("Place Order"))
        assertFalse(UltronCore.isRiskyLabel("Search"))
        assertFalse(UltronCore.isRiskyLabel("Next"))
        assertFalse(UltronCore.isRiskyLabel(""))
    }

    @Test
    fun pilotPanicStopsOnCommandPhrases() {
        assertTrue(UltronCore.pilotPanic("Ultron stop"))
        assertTrue(UltronCore.pilotPanic("ultron abhi ruko"))
        assertTrue(UltronCore.pilotPanic("Pilot ruko!"))
        assertTrue(UltronCore.pilotPanic("stop ultron"))
        assertTrue(UltronCore.pilotPanic("Ultron freeze"))
        assertFalse(UltronCore.pilotPanic("ultron kya hai"))
        assertFalse(UltronCore.pilotPanic("ultron ko band karo"))
        assertFalse(UltronCore.pilotPanic("ruko"))
        assertFalse(UltronCore.pilotPanic(""))
    }
}
