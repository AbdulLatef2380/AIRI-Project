package com.airi.assistant.ui.generative

/** Reasons exposed to metrics and trace without coupling them to provider names. */
enum class GenerativeUiAdmissionReason {
    ACCEPTED,
    NO_FENCE,
    INVALID_SCHEMA,
    NO_TASK_ID,
    NO_RUN_ID,
    NO_EXECUTION_ID,
    UNSUPPORTED_LANE,
    LOCAL_PROVIDER,
}

/**
 * Central admission contract. Native structured transport and canonical JSON
 * fallback use the same validation boundary; the renderer never decides based
 * on a provider name.
 */
object GenerativeUiAdmissionPolicy {
    data class Input(
        val normalization: GenerativeUiNormalization.Result,
        val taskId: String?,
        val runId: String?,
        val executionId: String?,
        val laneSupported: Boolean,
        val providerId: String?,
    )

    data class Decision(
        val accepted: Boolean,
        val reason: GenerativeUiAdmissionReason,
        val canonical: GenerativeUiNormalization.CanonicalGenerativeUiDocument? = null,
    )

    fun evaluate(input: Input): Decision {
        val canonical = when (val result = input.normalization) {
            is GenerativeUiNormalization.Result.Accepted -> result.value
            is GenerativeUiNormalization.Result.Rejected -> {
                val reason = if (result.reason == GenerativeUiRejectReason.NO_FENCE) {
                    GenerativeUiAdmissionReason.NO_FENCE
                } else {
                    GenerativeUiAdmissionReason.INVALID_SCHEMA
                }
                return Decision(false, reason)
            }
        }
        if (input.taskId.isNullOrBlank()) return Decision(false, GenerativeUiAdmissionReason.NO_TASK_ID)
        if (input.runId.isNullOrBlank()) return Decision(false, GenerativeUiAdmissionReason.NO_RUN_ID)
        if (input.executionId.isNullOrBlank()) return Decision(false, GenerativeUiAdmissionReason.NO_EXECUTION_ID)
        if (!input.laneSupported) return Decision(false, GenerativeUiAdmissionReason.UNSUPPORTED_LANE)
        // Local runtimes use canonical fenced JSON rather than an unproven native
        // JSON-Schema transport. This is a distinct, observable admission result.
        if (input.providerId.equals("local", ignoreCase = true)) {
            return Decision(false, GenerativeUiAdmissionReason.LOCAL_PROVIDER, canonical)
        }
        return Decision(true, GenerativeUiAdmissionReason.ACCEPTED, canonical)
    }
}
