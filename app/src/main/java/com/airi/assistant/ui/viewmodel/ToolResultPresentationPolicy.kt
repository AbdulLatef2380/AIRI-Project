package com.airi.assistant.ui.viewmodel

import android.content.Context
import com.airi.assistant.execution.privacy.PrivacyGuard
import java.util.Locale

/**
 * Boundary between tool/model output and user-facing chat surfaces.
 *
 * The AgentLoop continues to receive the original result. Only this projection is
 * allowed to cross into AssistantToolOutput, attachment metadata, and the tool card.
 */
object ToolResultPresentationPolicy {
    private const val MAX_VISIBLE_EVIDENCE_CHARS = 4_000

    private val internalInstructionMarkers = Regex(
        "(?is)(tell\\s+the\\s+user|do\\s+not\\s+quote|permission_denied|" +
            "stack\\s*trace|provider\\s+response|internal\\s+error|raw\\s+tool)",
    )

    fun present(context: Context, toolName: String, rawResult: String): String {
        val normalized = rawResult.trim()
        val errorCode = ToolErrorPresentationPolicy.resolve(toolName, normalized)?.code
            ?: classifyErrorCode(normalized)
        if (errorCode != null) {
            val presentation = ToolErrorPresentationPolicy.resolveCode(errorCode, toolName)
            return context.getString(
                presentation.messageResId,
                *presentation.formatArgs.toTypedArray(),
            )
        }

        if (normalized.isBlank()) return context.getString(com.airi.assistant.R.string.tool_error_generic)
        if (internalInstructionMarkers.containsMatchIn(normalized)) {
            return context.getString(com.airi.assistant.R.string.tool_error_output_unavailable)
        }

        return PrivacyGuard.redactForTrace(normalized, MAX_VISIBLE_EVIDENCE_CHARS)
    }

    /** Pure projection used by unit tests and non-Android callers. */
    internal fun safeEvidence(rawResult: String): String {
        val normalized = rawResult.trim()
        return if (normalized.isBlank() || internalInstructionMarkers.containsMatchIn(normalized)) {
            "[TOOL_OUTPUT_REDACTED]"
        } else {
            PrivacyGuard.redactForTrace(normalized, MAX_VISIBLE_EVIDENCE_CHARS)
        }
    }

    internal fun classifyErrorCode(value: String): String? {
        val lower = value.lowercase(Locale.ROOT)
        return when {
            "permission_denied" in lower -> "permission_denied"
            "approval_required" in lower -> "approval_required"
            "auth_required" in lower -> "auth_required"
            "network_unavailable" in lower -> "network_unavailable"
            "not_connected" in lower -> "not_connected"
            "tool_not_found" in lower -> "tool_not_found"
            "unsupported" in lower -> "unsupported"
            "memory_scope_unavailable" in lower -> "memory_scope_unavailable"
            "memory_unavailable" in lower -> "memory_unavailable"
            "generation_timeout" in lower -> "generation_timeout"
            "generation_provider_auth" in lower -> "generation_provider_auth"
            "generation_quota" in lower -> "generation_quota"
            "image_provider_auth" in lower -> "image_provider_auth"
            "image_quota" in lower -> "image_quota"
            "image_generation_failed" in lower -> "image_generation_failed"
            "media_generation_failed" in lower -> "media_generation_failed"
            "file_generation_failed" in lower -> "file_generation_failed"
            value.startsWith("Error [", ignoreCase = true) -> "unknown_tool_error"
            else -> null
        }
    }
}
