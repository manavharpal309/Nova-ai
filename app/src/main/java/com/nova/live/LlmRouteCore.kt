package com.nova.live

object LlmRouteCore {

    const val TASK_TEXT = "text"
    const val TASK_AGENT = "agent"

    const val GEMINI = "Gemini"
    const val DEEPSEEK = "DeepSeek"
    const val OPENROUTER = "OpenRouter"

    const val DEFAULT_DAILY_PAID_TOKENS = 200_000

    data class Providers(
        val gemini: Boolean,
        val deepseek: Boolean,
        val openrouter: Boolean,
        val openRouterModel: String
    )

    data class Decision(
        val order: List<String>,
        val skipped: List<String>
    )

    fun normalizeTask(task: String?): String =
        if (task?.trim()?.lowercase() == TASK_AGENT) TASK_AGENT else TASK_TEXT

    fun isFreeOpenRouterModel(model: String?): Boolean {
        val m = model?.trim()?.lowercase().orEmpty()
        if (m.isEmpty()) return false
        return m == "openrouter/free" || m.endsWith(":free") || m.endsWith("-free") ||
            m.contains("/free")
    }

    fun paidTokensToday(
        deepseekTokens: Long,
        openrouterTokens: Long,
        openRouterModel: String?
    ): Long {
        val ds = deepseekTokens.coerceAtLeast(0L)
        val or = if (isFreeOpenRouterModel(openRouterModel)) 0L else openrouterTokens.coerceAtLeast(0L)
        return ds + or
    }

    fun budgetExhausted(paidTokens: Long, dailyTokenBudget: Long): Boolean =
        dailyTokenBudget > 0L && paidTokens.coerceAtLeast(0L) >= dailyTokenBudget

    fun route(
        task: String?,
        providers: Providers,
        freeOnly: Boolean,
        paidBudgetExhausted: Boolean
    ): Decision {
        val available = mutableListOf<String>()
        if (providers.gemini) available.add(GEMINI)
        if (providers.deepseek) available.add(DEEPSEEK)
        if (providers.openrouter) available.add(OPENROUTER)

        val skipped = mutableListOf<String>()
        val allowed = available.filter { p ->
            when (p) {
                DEEPSEEK -> when {
                    freeOnly -> {
                        skipped.add("$DEEPSEEK (free-only mode)")
                        false
                    }
                    paidBudgetExhausted -> {
                        skipped.add("$DEEPSEEK (daily paid token budget reached)")
                        false
                    }
                    else -> true
                }
                OPENROUTER -> {
                    if ((freeOnly || paidBudgetExhausted) && !isFreeOpenRouterModel(providers.openRouterModel)) {
                        val why = if (freeOnly) "free-only mode" else "daily paid token budget reached"
                        skipped.add("$OPENROUTER (paid model blocked: $why)")
                        false
                    } else {
                        true
                    }
                }
                else -> true
            }
        }

        val priority = if (normalizeTask(task) == TASK_AGENT) {
            listOf(DEEPSEEK, GEMINI, OPENROUTER)
        } else {
            listOf(GEMINI, DEEPSEEK, OPENROUTER)
        }
        return Decision(priority.filter { it in allowed }, skipped)
    }

    fun guardSummary(
        freeOnly: Boolean,
        paidTokensToday: Long,
        dailyTokenBudget: Long
    ): String {
        val parts = mutableListOf<String>()
        parts.add(if (freeOnly) "free-only ON" else "paid allowed")
        if (dailyTokenBudget > 0L) {
            val reached = budgetExhausted(paidTokensToday, dailyTokenBudget)
            parts.add(
                "paid tokens today $paidTokensToday / $dailyTokenBudget" +
                    if (reached) " (budget reached)" else ""
            )
        } else {
            parts.add("paid tokens today $paidTokensToday (no daily limit)")
        }
        return parts.joinToString(" · ")
    }
}
