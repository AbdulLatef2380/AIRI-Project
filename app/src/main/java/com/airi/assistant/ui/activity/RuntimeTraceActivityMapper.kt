package com.airi.assistant.ui.activity

import com.airi.assistant.core.UiProjectionOutcome
import com.airi.assistant.core.UniversalRuntimeTraceEvent
import com.airi.assistant.core.UniversalTraceEventType
import com.airi.assistant.execution.privacy.PrivacyGuard

/** Projects only user-meaningful, redacted runtime milestones into the live activity feed. */
internal object RuntimeTraceActivityMapper {
    fun map(event: UniversalRuntimeTraceEvent): ActivityEvent? {
        val presentation = when (event.eventType) {
            // Admission evidence is diagnostic-only. It must not become a row
            // in the user's activity feed or a fake task in the projection.
            UniversalTraceEventType.REQUEST_RECEIVED -> Presentation(
                category = ActivityCategory.ORCHESTRATION,
                tag = "runtime_request_accepted",
                metadata = ActivityMetadata(phase = ActivityPhase.LIFECYCLE, status = ActivityStatus.COMPLETED),
            )

            UniversalTraceEventType.CAPABILITY_SNAPSHOT_RESOLVED,
            UniversalTraceEventType.CAPABILITY_FILTERED,
            UniversalTraceEventType.CAPABILITY_STAGE_RECORDED,
            UniversalTraceEventType.TOOLS_EXPOSED,
            UniversalTraceEventType.EXECUTION_PATH_RESOLVED,
            UniversalTraceEventType.TOOL_PARSE_COMPLETED -> null

            UniversalTraceEventType.MODEL_REQUEST_BUILT -> Presentation(
                category = ActivityCategory.MODEL,
                tag = "runtime_model_call_started",
                detail = details(event, "model", "provider", "promptTokens", "toolCount"),
                metadata = ActivityMetadata(phase = ActivityPhase.MODEL, status = ActivityStatus.RUNNING),
            )

            UniversalTraceEventType.UI_PROJECTION_COMPLETED -> {
                if (event.component == "GenerativeUiAction") {
                    val rejected = event.outcome == "action_rejected"
                    Presentation(
                        category = ActivityCategory.TOOL,
                        tag = if (rejected) "runtime_genui_action_rejected" else "runtime_genui_action_accepted",
                        severity = if (rejected) ActivitySeverity.ERROR else ActivitySeverity.INFO,
                        detail = details(event, "actionId", "fieldCount", "fieldNames", "sourceMessageId", "parentExecutionId"),
                        metadata = actionMetadata(event, if (rejected) ActivityStatus.FAILED else ActivityStatus.COMPLETED),
                    )
                } else {
                    // The outcome is a typed value (accepted / rejected); a rejection is a
                    // warning-level failed projection, never a successful one.
                    val rejected = event.outcome == UiProjectionOutcome.REJECTED
                    Presentation(
                        category = ActivityCategory.MODEL,
                        tag = "runtime_genui_${event.outcome.take(48)}",
                        severity = if (rejected) ActivitySeverity.WARN else ActivitySeverity.INFO,
                        detail = details(event, "reason", "blockCount", "sourceMessageId"),
                        metadata = ActivityMetadata(
                            phase = ActivityPhase.MODEL,
                            status = if (rejected) ActivityStatus.FAILED else ActivityStatus.COMPLETED,
                        ),
                    )
                }
            }

            UniversalTraceEventType.MEMORY_CONTEXT_RETRIEVED -> Presentation(
                category = ActivityCategory.MODEL,
                tag = "runtime_memory_context",
                detail = details(event, "source", "resultCount", "chars", "fallback"),
                metadata = ActivityMetadata(phase = ActivityPhase.MODEL, status = ActivityStatus.COMPLETED),
            )

            UniversalTraceEventType.MODEL_PROVIDER_RESOLVED -> Presentation(
                category = ActivityCategory.MODEL,
                tag = "runtime_provider_resolved",
                detail = details(event, "requestedProvider", "requestedModel", "resolvedProvider", "resolvedModel", "fallbackReason"),
                metadata = ActivityMetadata(
                    phase = ActivityPhase.MODEL,
                    status = ActivityStatus.COMPLETED,
                ),
            )

            // Only the decision stage is user-meaningful: it says why tools were or were not
            // offered. The other intent stages are constant markers and stay diagnostic-only.
            UniversalTraceEventType.INTENT_STAGE_RECORDED -> if (event.attributes["stage"] == "INTENT_DECISION") {
                Presentation(
                    category = ActivityCategory.ORCHESTRATION,
                    tag = "runtime_intent_decision",
                    detail = details(event, "reason"),
                    metadata = ActivityMetadata(phase = ActivityPhase.MODEL, status = ActivityStatus.COMPLETED),
                )
            } else null

            UniversalTraceEventType.MODEL_CONTEXT_RESOLVED -> Presentation(
                category = ActivityCategory.MODEL,
                tag = "runtime_model_context_resolved",
                detail = details(event, "provider", "model", "executionMode"),
                metadata = ActivityMetadata(
                    phase = ActivityPhase.MODEL,
                    status = ActivityStatus.COMPLETED,
                ),
            )

            // Individual model responses include intermediate tool-call
            // candidates and parser diagnostics. The final, human-safe
            // response-ready milestone comes from execution completion.
            UniversalTraceEventType.MODEL_RESPONSE_RECEIVED -> Presentation(
                category = ActivityCategory.MODEL,
                tag = "runtime_response_produced",
                // Only bounded metadata is displayed; response text is intentionally excluded.
                detail = details(event, "length", "parserInputClassification"),
                metadata = ActivityMetadata(phase = ActivityPhase.MODEL, status = ActivityStatus.COMPLETED),
            )

            UniversalTraceEventType.EXECUTION_TERMINAL_OUTCOME -> {
                val outcome = event.outcome.lowercase()
                val status = when {
                    outcome.contains("cancel") -> ActivityStatus.CANCELLED
                    outcome in setOf("failure", "failed", "error", "timeout") -> ActivityStatus.FAILED
                    else -> ActivityStatus.COMPLETED
                }
                Presentation(
                    category = ActivityCategory.ORCHESTRATION,
                    tag = if (status == ActivityStatus.COMPLETED) "runtime_execution_completed" else "runtime_execution_${status.name.lowercase()}",
                    severity = if (status == ActivityStatus.COMPLETED) ActivitySeverity.INFO else ActivitySeverity.ERROR,
                    detail = details(event, "reason", "terminalState"),
                    metadata = ActivityMetadata(phase = ActivityPhase.LIFECYCLE, status = status),
                )
            }

            UniversalTraceEventType.TOOL_SELECTED -> if (event.outcome == "rejected") {
                Presentation(
                    category = ActivityCategory.TOOL,
                    tag = "runtime_tool_rejected",
                    detail = details(event, "schemaValidation"),
                    metadata = actionMetadata(event, ActivityStatus.FAILED),
                )
            } else null

            UniversalTraceEventType.CONNECTOR_EXECUTION_COMPLETED -> if (event.outcome == "failure") {
                Presentation(
                    category = ActivityCategory.CONNECTOR,
                    tag = "runtime_connector_failed",
                    severity = ActivitySeverity.ERROR,
                    detail = details(event, "durationMs", "errorCategory"),
                    metadata = actionMetadata(event, ActivityStatus.FAILED),
                )
            } else null

            UniversalTraceEventType.RESULT_RETURNED -> Presentation(
                category = ActivityCategory.ORCHESTRATION,
                tag = "runtime_result_returned",
                detail = event.toolNames.take(3).takeIf { it.isNotEmpty() }
                    ?.joinToString(prefix = "tools=", separator = ", "),
                metadata = actionMetadata(event, ActivityStatus.COMPLETED),
            )

            UniversalTraceEventType.MODEL_CONTINUATION_COMPLETED -> Presentation(
                category = ActivityCategory.MODEL,
                tag = "runtime_model_call_completed",
                detail = details(event, "terminalState"),
                metadata = ActivityMetadata(phase = ActivityPhase.MODEL, status = ActivityStatus.COMPLETED),
            )
            else -> null
        } ?: return null

        return ActivityEvent(
            id = "runtime:${event.traceId}:${event.sequence}",
            timestampMs = event.timestampMs,
            message = presentation.tag,
            detail = presentation.detail,
            executionId = event.executionId,
            category = presentation.category,
            severity = presentation.severity,
            machineTag = presentation.tag,
            metadata = presentation.metadata,
        )
    }

    private fun actionMetadata(
        event: UniversalRuntimeTraceEvent,
        status: ActivityStatus,
    ): ActivityMetadata = ActivityMetadata(
        // A GEN-UI action remains an action in the activity timeline even after
        // successful completion; RESULT is reserved for the final tool/model
        // result milestones.
        phase = ActivityPhase.ACTION,
        status = status,
        parentId = event.attributes["parentId"] ?: event.attributes["parentExecutionId"],
        actionId = event.attributes["actionId"]
            ?.takeIf(String::isNotBlank)
            ?: "runtime:${event.executionId}:${event.traceId}",
    )

    private fun details(event: UniversalRuntimeTraceEvent, vararg keys: String): String? =
        keys.mapNotNull { key ->
            event.attributes[key]
                ?.takeIf(String::isNotBlank)
                ?.let { value -> "$key=${PrivacyGuard.redactForTrace(value, maximumChars = 120)}" }
        }.joinToString("; ").ifBlank { null }

    private data class Presentation(
        val category: ActivityCategory,
        val tag: String,
        val severity: ActivitySeverity = ActivitySeverity.INFO,
        val detail: String? = null,
        val metadata: ActivityMetadata = ActivityMetadata(),
    )
}
