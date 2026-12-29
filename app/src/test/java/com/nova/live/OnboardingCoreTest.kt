package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingCoreTest {

    @Test
    fun shouldShowOnlyForFreshInstall() {
        assertTrue(OnboardingCore.shouldShow(onboardingDone = false, hasExistingSetup = false))
        assertFalse(OnboardingCore.shouldShow(onboardingDone = false, hasExistingSetup = true))
        assertFalse(OnboardingCore.shouldShow(onboardingDone = true, hasExistingSetup = false))
        assertFalse(OnboardingCore.shouldShow(onboardingDone = true, hasExistingSetup = true))
    }

    @Test
    fun stepsFlowInOrder() {
        assertEquals(
            listOf("welcome", "persona", "api_key", "permissions", "done"),
            OnboardingCore.STEPS.map { it.id }
        )
        assertEquals(5, OnboardingCore.totalSteps())
        assertEquals("Step 1/5", OnboardingCore.progressLabel(OnboardingCore.Step.WELCOME))
        assertEquals("Step 5/5", OnboardingCore.progressLabel(OnboardingCore.Step.DONE))

        assertEquals(OnboardingCore.Step.PERSONA, OnboardingCore.nextStep(OnboardingCore.Step.WELCOME))
        assertEquals(OnboardingCore.Step.DONE, OnboardingCore.nextStep(OnboardingCore.Step.DONE))
        assertNull(OnboardingCore.previousStep(OnboardingCore.Step.WELCOME))
        assertEquals(
            OnboardingCore.Step.PERMISSIONS,
            OnboardingCore.previousStep(OnboardingCore.Step.DONE)
        )
    }

    @Test
    fun onlyApiKeyStepCanBeSkipped() {
        assertTrue(OnboardingCore.canSkip(OnboardingCore.Step.API_KEY))
        assertFalse(OnboardingCore.canSkip(OnboardingCore.Step.WELCOME))
        assertFalse(OnboardingCore.canSkip(OnboardingCore.Step.PERSONA))
        assertFalse(OnboardingCore.canSkip(OnboardingCore.Step.PERMISSIONS))
        assertFalse(OnboardingCore.canSkip(OnboardingCore.Step.DONE))
    }

    @Test
    fun apiKeySanitizeAndValidation() {
        assertEquals("AIzaSyABC123456789", OnboardingCore.sanitizeKey("  AIzaSyABC123456789\n"))
        assertEquals("", OnboardingCore.sanitizeKey(null))
        assertEquals("", OnboardingCore.sanitizeKey("   "))

        assertTrue(OnboardingCore.isUsableKey("AIzaSyABC123456789"))
        assertFalse(OnboardingCore.isUsableKey(""))
        assertFalse(OnboardingCore.isUsableKey(" short "))
        assertFalse(OnboardingCore.isUsableKey("AIza key with spaces 123"))
        assertFalse(OnboardingCore.isUsableKey("123456789")) // 9 chars, below minimum

        assertTrue(OnboardingCore.looksLikeGeminiKey(" AIzaSyABC123456789 "))
        assertFalse(OnboardingCore.looksLikeGeminiKey("sk-1234567890abcdef"))
        assertFalse(OnboardingCore.looksLikeGeminiKey(null))
    }

    @Test
    fun permissionStateHelpers() {
        val state = OnboardingCore.PermissionState(mic = true, notifications = false, battery = true)
        assertEquals(2, state.grantedCount)
        assertEquals("On", OnboardingCore.permissionLabel(true))
        assertEquals("Allow", OnboardingCore.permissionLabel(false))
        assertEquals(
            "Mic on · Notifications off · Battery on",
            OnboardingCore.permissionsSummary(state)
        )
        assertEquals(0, OnboardingCore.PermissionState(false, false, false).grantedCount)
    }

    @Test
    fun keyStatusText() {
        assertEquals("Set hai", OnboardingCore.keyStatus(true))
        assertEquals("Baad me add karna hai", OnboardingCore.keyStatus(false))
    }
}
