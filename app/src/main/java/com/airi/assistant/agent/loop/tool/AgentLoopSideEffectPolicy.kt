package com.airi.assistant.agent.loop.tool

import com.airi.assistant.agent.loop.AgentLoopTaskRuntime

/**
 * Fail-closed admission for AgentLoop tools that can change a user resource or
 * live device state. A chat loop has no durable task/run/step context today,
 * therefore it must not invoke these adapters directly and then mistake an
 * in-memory confirmation string for a replay-safe approval.
 */
internal object AgentLoopSideEffectPolicy {

    enum class Decision {
        ALLOW_READ,
        ALLOW_TYPED_DEVICE_ACTION,
        ALLOW_TYPED_CALENDAR_CREATE,
        ALLOW_TYPED_TERMINAL,
        ALLOW_TYPED_FILE_WRITE,
        ALLOW_TYPED_ARTIFACT_WRITE,
        ALLOW_EXPLICIT_MEMORY_SAVE,
        ALLOW_SKILL,
        DURABLE_CONTEXT_REQUIRED
    }

    /** Canonical admission path for new tools; policy is carried by the schema. */
    fun decide(
        schema: ToolSchema,
        hasDurableExecutionContext: Boolean,
        explicitlyRequested: Boolean = false,
    ): Decision = when {
        // Memory persistence is not made safe by a durable task context alone: the
        // user's current message must explicitly request saving, and only the
        // canonical memory-manager save route receives this exception.
        schema.name == ToolSchema.MEMORY_SAVE_TOOL_NAME ->
            if (schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.REQUIRES_EXPLICIT_REQUEST && explicitlyRequested) {
                Decision.ALLOW_EXPLICIT_MEMORY_SAVE
            } else {
                Decision.DURABLE_CONTEXT_REQUIRED
            }
        schema.name.startsWith("skill_") &&
            (schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.READ_ONLY || hasDurableExecutionContext) ->
            Decision.ALLOW_SKILL
        schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.READ_ONLY -> Decision.ALLOW_READ
        schema.actionClass != ToolSchema.ActionClass.READ && hasDurableExecutionContext &&
            schema.name !in setOf("calendar_create", "terminal_execute", "write_file") ->
            Decision.ALLOW_TYPED_DEVICE_ACTION
        schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION &&
            schema.name == "calendar_create" && hasDurableExecutionContext -> Decision.ALLOW_TYPED_CALENDAR_CREATE
        schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT &&
            schema.name == "terminal_execute" && hasDurableExecutionContext -> Decision.ALLOW_TYPED_TERMINAL
        schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT &&
            schema.name == "write_file" && hasDurableExecutionContext -> Decision.ALLOW_TYPED_FILE_WRITE
        schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT &&
            schema.name in AgentLoopTaskRuntime.ARTIFACT_TOOLS && hasDurableExecutionContext ->
            Decision.ALLOW_TYPED_ARTIFACT_WRITE
        schema.sideEffectPolicy != ToolSchema.SideEffectPolicy.READ_ONLY ->
            Decision.DURABLE_CONTEXT_REQUIRED
        else -> Decision.ALLOW_READ
    }

    /** Compatibility adapter resolves the name through the canonical schema registry. */
    fun decide(toolName: String, hasDurableExecutionContext: Boolean): Decision =
        decide(
            BuiltinTools.ALL.firstOrNull { it.name == toolName }
                ?: ToolSchema(toolName, "Unknown tool", sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT),
            hasDurableExecutionContext,
        )

    /**
     * This value is placed in the model-visible tool history. It must therefore be safe even if
     * the model quotes it verbatim: no internal policy names, implementation details, or
     * "tell the user" instructions may cross this boundary.
     */
    fun blockedMessage(toolName: String): String {
        return if (toolName in AgentLoopTaskRuntime.ARTIFACT_TOOLS) {
            "The requested file or artifact was not created because this request is not running in an approved task context."
        } else {
            "The requested action was not performed because it requires explicit approval."
        }
    }

    private fun technicalBlockedMessage(toolName: String): String = when (toolName) {
        in AgentLoopTaskRuntime.ARTIFACT_TOOLS -> "Artifact creation requires a task-owned execution context before it can run."
        "calendar_create" -> "Calendar creation requires a task-owned approval session before it can run."
        "create_note" -> "Creating a note requires a task-owned approval session before it can run."
        "set_alarm" -> "Setting an alarm requires a task-owned approval session before it can run."
        "open_app" -> "Opening an app requires a task-owned approval session before it can run."
        "type_text" -> "Typing text into another app requires a task-owned approval session before it can run."
        "flashlight" -> "Torch control requires a task-owned approval session before it can run."
        "write_file" -> "Writing a file requires a task-owned approval session before it can run."
        "terminal_execute" -> "Terminal execution requires a task-owned approval session before it can run."
        else -> "This device action requires a task-owned approval session before it can run."
    }

    /** Catalog-level blocks apply only where no typed AgentLoop route exists. */
    fun blockedToolOverrides(): Map<String, RuntimeToolCatalog.StatusOverride> =
        BuiltinTools.ALL
            .filter {
                it.sideEffectPolicy != ToolSchema.SideEffectPolicy.READ_ONLY &&
                    it.actionClass == ToolSchema.ActionClass.READ &&
                    it.name !in AgentLoopTaskRuntime.DURABLE_TOOLS
            }
            .associate { tool ->
                tool.name to
                RuntimeToolCatalog.StatusOverride(
                    readiness = RuntimeToolContract.Readiness.BLOCKED,
                    reason = technicalBlockedMessage(tool.name),
                )
            }
}
