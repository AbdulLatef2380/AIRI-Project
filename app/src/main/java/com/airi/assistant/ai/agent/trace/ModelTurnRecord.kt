package com.airi.assistant.ai.agent.trace

/**
 * Part 5 §3.4: what one model call of an agent run did. [AgentLoop][com.airi.assistant.agent.loop.AgentLoop]
 * records one per provider request (not for tool calls replayed from its own queue), and the
 * trace mapper turns each into an [AgentStepType.MODEL_TURN] step so it travels through the same
 * trace pipeline (live bridge, final record, Room) as every other step.
 *
 * All text fields are short identifiers (never prompts, replies or credentials). Token counts are
 * exact when the provider reports usage and explicitly marked estimated otherwise.
 */
data class ModelTurnRecord(
    /** 1-based position among the run's model calls. */
    val turn: Int,
    val timestampMs: Long,
    /** Request dispatch to the end of the streamed reply. */
    val durationMs: Long,
    val providerId: String,
    val modelId: String,
    val requestedProviderId: String = "",
    val requestedModelId: String = "",
    /** "auto" or "required": what the loop asked of the provider for this turn. */
    val toolChoice: String = TOOL_CHOICE_AUTO,
    /** Normalized completion reason name, e.g. "STOP" or "TOOL_CALLS"; "UNKNOWN" when unreported. */
    val finishReason: String = "UNKNOWN",
    val promptTokens: Int = 0,
    val outputTokens: Int = 0,
    val usageSource: String = "unavailable",
    val fallbackReason: String? = null,
    val cost: CostRecord = CostRecord.unavailable("cost_not_calculated", usageSource),
    val modelTurnId: String = "",
    val taskId: String? = null,
    val taskRunId: String? = null,
    val stepId: String? = null,
    val runtimeType: String = "UNKNOWN",
    val requestStartedAtMs: Long = timestampMs,
    val responseStartedAtMs: Long? = null,
    val completedAtMs: Long = timestampMs + durationMs.coerceAtLeast(0L),
    val attempt: Int = 1,
    val errorCode: String? = null,
) {
    companion object {
        const val TOOL_CHOICE_AUTO = "auto"
        const val TOOL_CHOICE_REQUIRED = "required"
    }
}

/** Reading side of a turn, rebuilt from a stored step; every field optional. */
data class ModelTurnView(
    val turn: Int?,
    val provider: String?,
    val model: String?,
    val requestedProvider: String?,
    val requestedModel: String?,
    val toolChoice: String?,
    val finishReason: String?,
    val promptTokens: Int?,
    val outputTokens: Int?,
    val usageSource: String?,
    val durationMs: Long?,
    val fallbackReason: String?,
    val cost: CostRecord? = null,
    val modelTurnId: String? = null,
    val taskId: String? = null,
    val taskRunId: String? = null,
    val stepId: String? = null,
    val runtimeType: String? = null,
    val requestStartedAtMs: Long? = null,
    val responseStartedAtMs: Long? = null,
    val completedAtMs: Long? = null,
    val attempt: Int? = null,
    val errorCode: String? = null,
) {
    /** True when a different provider or model than the requested one served this turn. */
    val switched: Boolean
        get() {
            val askedProvider = requestedProvider?.takeIf { it.isNotBlank() }
            val askedModel = requestedModel?.takeIf { it.isNotBlank() }
            if (askedProvider == null && askedModel == null) return false
            return (askedProvider != null && provider != null && askedProvider != provider) ||
                (askedModel != null && model != null && askedModel != model)
        }
}

/** Step encoding of a [ModelTurnRecord]; the keys are stable because Room and the JSON store keep them. */
object ModelTurnSteps {
    const val NAME = "model_turn"
    /** Bounded protection for unusually long runs; execution summaries report truncation explicitly. */
    const val MAX_TURNS = 4_096

    private const val K_TURN = "turn"
    private const val K_PROVIDER = "provider"
    private const val K_MODEL = "model"
    private const val K_REQ_PROVIDER = "requested_provider"
    private const val K_REQ_MODEL = "requested_model"
    private const val K_TOOL_CHOICE = "tool_choice"
    private const val K_FINISH = "finish_reason"
    private const val K_PROMPT = "prompt_tokens"
    private const val K_OUTPUT = "output_tokens"
    private const val K_USAGE_SOURCE = "usage_source"
    private const val K_FALLBACK = "fallback_reason"
    private const val K_COST_STATE = "cost_state"
    private const val K_COST_AMOUNT = "cost_amount"
    private const val K_COST_CURRENCY = "cost_currency"
    private const val K_COST_RATE_SOURCE = "cost_rate_source"
    private const val K_COST_RATE_VERSION = "cost_rate_version"
    private const val K_COST_REASON = "cost_reason"
    private const val K_TURN_ID = "model_turn_id"
    private const val K_TASK_ID = "task_id"
    private const val K_TASK_RUN_ID = "task_run_id"
    private const val K_STEP_ID = "step_id"
    private const val K_RUNTIME = "runtime_type"
    private const val K_REQUEST_STARTED = "request_started_at_ms"
    private const val K_RESPONSE_STARTED = "response_started_at_ms"
    private const val K_COMPLETED = "completed_at_ms"
    private const val K_ATTEMPT = "attempt"
    private const val K_ERROR = "error_code"

    fun isModelTurn(step: AgentStep): Boolean = step.type == AgentStepType.MODEL_TURN

    private const val MAX_PARAM_CHARS = 160

    /**
     * Parameters of a stored model turn after the final privacy boundary. The keys are fixed and the
     * values are identifiers, counters and enum names; the only free text (fallback reason, error)
     * goes through the redactor again and everything is length-bounded.
     */
    fun redactedParams(step: AgentStep): Map<String, String> = step.inputParams.mapValues { (key, value) ->
        val bounded = value.take(MAX_PARAM_CHARS)
        if (key == K_FALLBACK || key == K_ERROR) {
            com.airi.assistant.execution.privacy.PrivacyGuard.redactForTrace(bounded, MAX_PARAM_CHARS)
        } else bounded
    }

    fun toStep(record: ModelTurnRecord, redact: (String) -> String = { it }): AgentStep {
        val params = linkedMapOf(
            K_TURN to record.turn.toString(),
            K_PROVIDER to record.providerId.take(60),
            K_MODEL to record.modelId.take(80),
            K_TOOL_CHOICE to record.toolChoice,
            K_FINISH to record.finishReason,
            K_PROMPT to record.promptTokens.coerceAtLeast(0).toString(),
            K_OUTPUT to record.outputTokens.coerceAtLeast(0).toString(),
            K_USAGE_SOURCE to record.usageSource.take(40),
        )
        if (record.requestedProviderId.isNotBlank()) params[K_REQ_PROVIDER] = record.requestedProviderId.take(60)
        if (record.requestedModelId.isNotBlank()) params[K_REQ_MODEL] = record.requestedModelId.take(80)
        record.fallbackReason?.takeIf { it.isNotBlank() }?.let { params[K_FALLBACK] = redact(it).take(160) }
        params[K_COST_STATE] = record.cost.state.name
        params["cost_usage_source"] = record.cost.usageSource.take(40)
        record.cost.amount?.let { params[K_COST_AMOUNT] = it.take(40) }
        record.cost.currency?.let { params[K_COST_CURRENCY] = it.take(8) }
        record.cost.rateSource?.let { params[K_COST_RATE_SOURCE] = it.take(80) }
        record.cost.rateVersion?.let { params[K_COST_RATE_VERSION] = it.take(80) }
        record.cost.reasonCode?.let { params[K_COST_REASON] = it.take(64) }
        if (record.modelTurnId.isNotBlank()) params[K_TURN_ID] = record.modelTurnId.take(120)
        record.taskId?.takeIf { it.isNotBlank() }?.let { params[K_TASK_ID] = it.take(120) }
        record.taskRunId?.takeIf { it.isNotBlank() }?.let { params[K_TASK_RUN_ID] = it.take(120) }
        record.stepId?.takeIf { it.isNotBlank() }?.let { params[K_STEP_ID] = it.take(120) }
        params[K_RUNTIME] = record.runtimeType.take(16).uppercase()
        params[K_REQUEST_STARTED] = record.requestStartedAtMs.coerceAtLeast(0L).toString()
        record.responseStartedAtMs?.let { params[K_RESPONSE_STARTED] = it.coerceAtLeast(0L).toString() }
        params[K_COMPLETED] = record.completedAtMs.coerceAtLeast(record.requestStartedAtMs).toString()
        params[K_ATTEMPT] = record.attempt.coerceAtLeast(1).toString()
        record.errorCode?.takeIf { it.isNotBlank() }?.let { params[K_ERROR] = redact(it).take(80) }
        return AgentStep(
            stepIndex = 0,
            type = AgentStepType.MODEL_TURN,
            name = NAME,
            inputParams = params,
            outputSummary = "",
            success = true,
            durationMs = record.durationMs.coerceAtLeast(0L),
            timestampMs = record.timestampMs,
        )
    }

    fun view(step: AgentStep): ModelTurnView? {
        if (!isModelTurn(step)) return null
        val p = step.inputParams
        fun s(key: String) = p[key]?.takeIf { it.isNotBlank() }
        val costState = s(K_COST_STATE)?.let { runCatching { CostState.valueOf(it) }.getOrNull() }
        val cost = when (costState) {
            CostState.BILLED, CostState.ESTIMATED -> s(K_COST_AMOUNT)?.let { amount ->
                val currency = s(K_COST_CURRENCY) ?: return null
                runCatching {
                    CostRecord(
                        state = costState,
                        amount = amount,
                        currency = currency,
                        usageSource = s("cost_usage_source") ?: s(K_USAGE_SOURCE) ?: "unavailable",
                        rateSource = s(K_COST_RATE_SOURCE),
                        rateVersion = s(K_COST_RATE_VERSION),
                    )
                }.getOrNull()
            }
            CostState.UNAVAILABLE -> CostRecord.unavailable(s(K_COST_REASON) ?: "legacy_unavailable", s("cost_usage_source") ?: s(K_USAGE_SOURCE) ?: "unavailable")
            null -> null
        }
        return ModelTurnView(
            turn = s(K_TURN)?.toIntOrNull(),
            provider = s(K_PROVIDER),
            model = s(K_MODEL),
            requestedProvider = s(K_REQ_PROVIDER),
            requestedModel = s(K_REQ_MODEL),
            toolChoice = s(K_TOOL_CHOICE),
            finishReason = s(K_FINISH),
            promptTokens = s(K_PROMPT)?.toIntOrNull(),
            outputTokens = s(K_OUTPUT)?.toIntOrNull(),
            usageSource = s(K_USAGE_SOURCE),
            durationMs = step.durationMs.takeIf { it > 0 },
            fallbackReason = s(K_FALLBACK),
            cost = cost,
            modelTurnId = s(K_TURN_ID),
            taskId = s(K_TASK_ID),
            taskRunId = s(K_TASK_RUN_ID),
            stepId = s(K_STEP_ID),
            runtimeType = s(K_RUNTIME),
            requestStartedAtMs = s(K_REQUEST_STARTED)?.toLongOrNull(),
            responseStartedAtMs = s(K_RESPONSE_STARTED)?.toLongOrNull(),
            completedAtMs = s(K_COMPLETED)?.toLongOrNull(),
            attempt = s(K_ATTEMPT)?.toIntOrNull(),
            errorCode = s(K_ERROR),
        )
    }
}
