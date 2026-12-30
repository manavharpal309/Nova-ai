package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmRouteCoreTest {

    private fun providers(
        gemini: Boolean = true,
        deepseek: Boolean = true,
        openrouter: Boolean = true,
        model: String = "openrouter/free"
    ) = LlmRouteCore.Providers(gemini, deepseek, openrouter, model)

    @Test
    fun freeOpenRouterModelsDetected() {
        assertTrue(LlmRouteCore.isFreeOpenRouterModel("openrouter/free"))
        assertTrue(LlmRouteCore.isFreeOpenRouterModel("meta-llama/llama-3.3-70b-instruct:free"))
        assertTrue(LlmRouteCore.isFreeOpenRouterModel("opencode/deepseek-v4.1-flash-free"))
        assertTrue(LlmRouteCore.isFreeOpenRouterModel("  OPENROUTER/FREE  "))
        assertFalse(LlmRouteCore.isFreeOpenRouterModel(""))
        assertFalse(LlmRouteCore.isFreeOpenRouterModel(null))
        assertFalse(LlmRouteCore.isFreeOpenRouterModel("openai/gpt-4o"))
        assertFalse(LlmRouteCore.isFreeOpenRouterModel("anthropic/claude-3.5-sonnet"))
    }

    @Test
    fun textTaskPrefersGeminiAndAgentPrefersDeepSeek() {
        val all = providers()
        val text = LlmRouteCore.route(LlmRouteCore.TASK_TEXT, all, freeOnly = false, paidBudgetExhausted = false)
        assertEquals(
            listOf(LlmRouteCore.GEMINI, LlmRouteCore.DEEPSEEK, LlmRouteCore.OPENROUTER),
            text.order
        )
        assertEquals(emptyList<String>(), text.skipped)

        val agent = LlmRouteCore.route(LlmRouteCore.TASK_AGENT, all, freeOnly = false, paidBudgetExhausted = false)
        assertEquals(
            listOf(LlmRouteCore.DEEPSEEK, LlmRouteCore.GEMINI, LlmRouteCore.OPENROUTER),
            agent.order
        )
        assertEquals(emptyList<String>(), agent.skipped)
    }

    @Test
    fun agentFallsBackToGeminiWithoutDeepSeek() {
        val noDs = providers(deepseek = false)
        val agent = LlmRouteCore.route(LlmRouteCore.TASK_AGENT, noDs, freeOnly = false, paidBudgetExhausted = false)
        assertEquals(listOf(LlmRouteCore.GEMINI, LlmRouteCore.OPENROUTER), agent.order)
    }

    @Test
    fun freeOnlySkipsDeepSeekAndPaidOpenRouter() {
        val paidOr = providers(model = "openai/gpt-4o")
        val decision = LlmRouteCore.route(LlmRouteCore.TASK_AGENT, paidOr, freeOnly = true, paidBudgetExhausted = false)
        assertEquals(listOf(LlmRouteCore.GEMINI), decision.order)
        assertTrue(decision.skipped.any { it.contains("DeepSeek") && it.contains("free-only") })
        assertTrue(decision.skipped.any { it.contains("OpenRouter") && it.contains("free-only") })

        val freeOr = providers()
        val freeDecision = LlmRouteCore.route(LlmRouteCore.TASK_AGENT, freeOr, freeOnly = true, paidBudgetExhausted = false)
        assertEquals(listOf(LlmRouteCore.GEMINI, LlmRouteCore.OPENROUTER), freeDecision.order)
        assertTrue(freeDecision.skipped.any { it.contains("DeepSeek") })
    }

    @Test
    fun budgetExhaustedSkipsPaidProvidersButKeepsFree() {
        val decision = LlmRouteCore.route(
            LlmRouteCore.TASK_AGENT,
            providers(model = "openai/gpt-4o"),
            freeOnly = false,
            paidBudgetExhausted = true
        )
        assertEquals(listOf(LlmRouteCore.GEMINI), decision.order)
        assertTrue(decision.skipped.any { it.contains("DeepSeek") && it.contains("budget") })
        assertTrue(decision.skipped.any { it.contains("OpenRouter") && it.contains("budget") })

        val free = LlmRouteCore.route(
            LlmRouteCore.TASK_TEXT,
            providers(),
            freeOnly = false,
            paidBudgetExhausted = true
        )
        assertEquals(listOf(LlmRouteCore.GEMINI, LlmRouteCore.OPENROUTER), free.order)
        assertTrue(free.skipped.any { it.contains("DeepSeek") })
    }

    @Test
    fun paidTokensCountOnlyPaidProviders() {
        assertEquals(200L, LlmRouteCore.paidTokensToday(200L, 300L, "openrouter/free"))
        assertEquals(200L, LlmRouteCore.paidTokensToday(200L, 300L, "meta/llama:free"))
        assertEquals(800L, LlmRouteCore.paidTokensToday(200L, 600L, "openai/gpt-4o"))
        assertEquals(0L, LlmRouteCore.paidTokensToday(-5L, -3L, "openai/gpt-4o"))
    }

    @Test
    fun budgetZeroMeansUnlimited() {
        assertFalse(LlmRouteCore.budgetExhausted(10_000_000L, 0L))
        assertFalse(LlmRouteCore.budgetExhausted(199_999L, 200_000L))
        assertTrue(LlmRouteCore.budgetExhausted(200_000L, 200_000L))
        assertTrue(LlmRouteCore.budgetExhausted(250_000L, 200_000L))
    }

    @Test
    fun noProviderAvailableReturnsEmptyOrder() {
        val none = LlmRouteCore.Providers(false, false, false, "")
        val decision = LlmRouteCore.route(LlmRouteCore.TASK_AGENT, none, freeOnly = false, paidBudgetExhausted = false)
        assertEquals(emptyList<String>(), decision.order)
        assertEquals(emptyList<String>(), decision.skipped)
    }

    @Test
    fun guardSummaryShowsLimitAndReachedState() {
        val unlimited = LlmRouteCore.guardSummary(false, 1200L, 0L)
        assertTrue(unlimited.contains("paid allowed"))
        assertTrue(unlimited.contains("no daily limit"))
        val within = LlmRouteCore.guardSummary(false, 1200L, 200_000L)
        assertTrue(within.contains("1200 / 200000"))
        assertFalse(within.contains("reached"))
        val reached = LlmRouteCore.guardSummary(true, 200_000L, 200_000L)
        assertTrue(reached.contains("free-only ON"))
        assertTrue(reached.contains("budget reached"))
    }
}
