package com.airi.assistant.agent.loop.tool

/** Stable machine-readable codes shared by builtins, skills, and connectors. */
object ToolErrorCodes {
    const val INVALID_ARGUMENT = "invalid_argument"
    const val TOOL_NOT_FOUND = "tool_not_found"
    const val PERMISSION_DENIED = "permission_denied"
    const val AUTH_REQUIRED = "auth_required"
    const val NOT_CONNECTED = "not_connected"
    const val NETWORK_UNAVAILABLE = "network_unavailable"
    const val MEMORY_UNAVAILABLE = "memory_unavailable"
    const val MEMORY_SCOPE_UNAVAILABLE = "memory_scope_unavailable"
    const val APPROVAL_REQUIRED = "approval_required"
    const val TIMEOUT = "timeout"
    const val UNSUPPORTED = "unsupported"
    const val EXECUTION_FAILED = "execution_failed"
    const val SKILL_FAILED = "skill_failed"
    const val CONNECTOR_FAILED = "connector_failed"
    const val IMAGE_GENERATION_FAILED = "image_generation_failed"
    const val IMAGE_PROVIDER_AUTH = "image_provider_auth"
    const val IMAGE_QUOTA = "image_quota"
    const val GENERATION_PROVIDER_AUTH = "generation_provider_auth"
    const val GENERATION_QUOTA = "generation_quota"
    const val GENERATION_TIMEOUT = "generation_timeout"
    const val FILE_GENERATION_FAILED = "file_generation_failed"
    const val MEDIA_GENERATION_FAILED = "media_generation_failed"
    const val MEDIA_GENERATION_UNSUPPORTED = "media_generation_unsupported"
    const val MEDIA_GENERATION_CLOUD_DISABLED = "media_generation_cloud_disabled"
    const val MEDIA_GENERATION_KEY_MISSING = "media_generation_key_missing"
    const val DUPLICATE_CALL = "duplicate_call"
    const val REPEATED_CALL_LOOP = "repeated_call_loop"
    const val DEPENDENCY_UNRESOLVED = "dependency_unresolved"
    const val RUNTIME_UNAVAILABLE = "runtime_unavailable"

    /** Maps provider/tool text to a stable code without exposing raw provider bodies. */
    fun generationFailureCode(toolName: String, message: String?): String {
        val safe = message.orEmpty().lowercase()
        if (safe.contains("timeout") || safe.contains("timed out") || safe.contains("deadline")) {
            return GENERATION_TIMEOUT
        }
        if (safe.contains("quota") || safe.contains("rate limit") || safe.contains("too many requests") ||
            safe.contains("credits exhausted") || safe.contains("billing limit")) {
            return if (toolName.contains("image", ignoreCase = true)) IMAGE_QUOTA else GENERATION_QUOTA
        }
        if (safe.contains("unauthorized") || safe.contains("authentication") || safe.contains("api key") ||
            safe.contains("forbidden")) {
            return if (toolName.contains("image", ignoreCase = true)) IMAGE_PROVIDER_AUTH else GENERATION_PROVIDER_AUTH
        }
        if (safe.contains("not available through") || safe.contains("not supported") ||
            safe.contains("unsupported provider") || safe.contains("no media generation route") ||
            safe.contains("selected media provider route is unavailable")) {
            return MEDIA_GENERATION_UNSUPPORTED
        }
        return when {
            toolName.contains("image", ignoreCase = true) -> IMAGE_GENERATION_FAILED
            toolName.contains("audio", ignoreCase = true) || toolName.contains("video", ignoreCase = true) ||
                toolName.contains("music", ignoreCase = true) -> MEDIA_GENERATION_FAILED
            else -> FILE_GENERATION_FAILED
        }
    }

    fun fromConnector(code: String): String = when (code.lowercase()) {
        NOT_CONNECTED, AUTH_REQUIRED, NETWORK_UNAVAILABLE, TIMEOUT,
        INVALID_ARGUMENT, PERMISSION_DENIED, APPROVAL_REQUIRED, UNSUPPORTED -> code.lowercase()
        "not_found" -> TOOL_NOT_FOUND
        "missing_param", "invalid_params", "bad_input" -> INVALID_ARGUMENT
        "unauthorized", "invalid_grant", "authorization_required" -> AUTH_REQUIRED
        "forbidden", "provider_permission_denied" -> PERMISSION_DENIED
        "conflict" -> EXECUTION_FAILED
        "network_error", "api_error" -> CONNECTOR_FAILED
        else -> CONNECTOR_FAILED
    }

    /**
     * Codes that no amount of re-calling can fix: the user must act (connect,
     * re-authorize, approve, or widen the access profile). Retrying them only
     * burns steps and, for side-effecting tools, risks duplicate actions.
     */
    private val USER_ACTION_CODES = setOf(
        AUTH_REQUIRED,
        NOT_CONNECTED,
        PERMISSION_DENIED,
        APPROVAL_REQUIRED,
        UNSUPPORTED,
        MEDIA_GENERATION_UNSUPPORTED,
        MEDIA_GENERATION_CLOUD_DISABLED,
        MEDIA_GENERATION_KEY_MISSING,
    )

    fun isUserActionRequired(code: String): Boolean = code.lowercase() in USER_ACTION_CODES

    /** A connector may claim `retryable`, but a user-action code is never retryable. */
    fun isRetryable(code: String, connectorSaidRetryable: Boolean): Boolean =
        connectorSaidRetryable && !isUserActionRequired(code)

    fun fromSkillFailure(metadata: Map<String, String>, message: String?): String =
        when (metadata["error_code"]?.lowercase()) {
            AUTH_REQUIRED, PERMISSION_DENIED, NOT_CONNECTED, APPROVAL_REQUIRED, RUNTIME_UNAVAILABLE ->
                metadata.getValue("error_code").lowercase()
            else -> when {
                metadata["failure_type"] == "authorization" -> PERMISSION_DENIED
                message?.contains("not connected", ignoreCase = true) == true -> NOT_CONNECTED
                else -> SKILL_FAILED
            }
        }
}

/** Stable approval coordinates preserved from a connector to the AgentLoop. */
data class ToolApprovalContext(
    val approvalId: String,
    val taskId: String = "",
    val runId: String = "",
    val stepId: String = "",
    val expiresAtMs: Long = 0L,
    /** Stable authority domain; UI text and Boolean flags are not authorization. */
    val kind: ApprovalKind = ApprovalKind.CONNECTOR,
    /** Declared action identity, never a free-form model explanation. */
    val actionId: String = "",
    /** Hash-only identity for a device/accessibility target when applicable. */
    val targetFingerprint: String? = null,
)

/** Typed request for a user-facing confirmation; presentation strings are never parsed as protocol. */
data class ToolConfirmationRequest(
    val action: String,
    val details: String,
    val kind: ApprovalKind = ApprovalKind.CONNECTOR,
    val actionId: String = "",
    val targetFingerprint: String? = null,
)

enum class ApprovalKind {
    CONNECTOR,
    PROJECT_FILE_WRITE,
    CALENDAR_CREATE,
    DEVICE_ACTION,
    TERMINAL,
    SKILL,
}

enum class ToolProvenance {
    BUILTIN,
    SKILL,
    CONNECTOR,
    SYSTEM,
}
