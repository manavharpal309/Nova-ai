package com.nova.live

object OnboardingCore {

    const val API_KEY_URL = "https://aistudio.google.com/app/apikey"
    const val MIN_KEY_LENGTH = 10

    enum class Step(val id: String) {
        WELCOME("welcome"),
        PERSONA("persona"),
        API_KEY("api_key"),
        PERMISSIONS("permissions"),
        DONE("done")
    }

    val STEPS: List<Step> = listOf(
        Step.WELCOME,
        Step.PERSONA,
        Step.API_KEY,
        Step.PERMISSIONS,
        Step.DONE
    )

    fun shouldShow(onboardingDone: Boolean, hasExistingSetup: Boolean): Boolean =
        !onboardingDone && !hasExistingSetup

    fun stepNumber(step: Step): Int = STEPS.indexOf(step) + 1

    fun totalSteps(): Int = STEPS.size

    fun progressLabel(step: Step): String = "Step ${stepNumber(step)}/${totalSteps()}"

    fun nextStep(step: Step): Step {
        val index = STEPS.indexOf(step)
        if (index < 0 || index >= STEPS.lastIndex) return STEPS.last()
        return STEPS[index + 1]
    }

    fun previousStep(step: Step): Step? {
        val index = STEPS.indexOf(step)
        return if (index > 0) STEPS[index - 1] else null
    }

    fun canSkip(step: Step): Boolean = step == Step.API_KEY

    fun sanitizeKey(raw: String?): String = raw.orEmpty().trim()

    fun isUsableKey(raw: String?): Boolean {
        val key = sanitizeKey(raw)
        return key.length >= MIN_KEY_LENGTH && key.none { it.isWhitespace() }
    }

    fun looksLikeGeminiKey(raw: String?): Boolean = sanitizeKey(raw).startsWith("AIza")

    data class PermissionState(
        val mic: Boolean,
        val notifications: Boolean,
        val battery: Boolean
    ) {
        val grantedCount: Int
            get() = listOf(mic, notifications, battery).count { it }
    }

    fun permissionLabel(granted: Boolean): String = if (granted) "On" else "Allow"

    fun permissionsSummary(state: PermissionState): String =
        "Mic ${if (state.mic) "on" else "off"} · " +
            "Notifications ${if (state.notifications) "on" else "off"} · " +
            "Battery ${if (state.battery) "on" else "off"}"

    fun keyStatus(hasKey: Boolean): String =
        if (hasKey) "Set hai" else "Baad me add karna hai"
}
