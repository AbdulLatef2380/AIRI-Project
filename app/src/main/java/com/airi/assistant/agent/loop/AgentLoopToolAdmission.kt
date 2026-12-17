package com.airi.assistant.agent.loop

import com.airi.assistant.agent.loop.tool.AgentLoopSideEffectPolicy
import com.airi.assistant.agent.loop.tool.ToolSchema

/**
 * Pure admission boundary for the AgentLoop tool surface.
 *
 * Keeping this decision independent from model calls makes the safety contract
 * testable: durable side effects cannot enter the loop without their typed
 * execution context, and terminal execution remains explicitly gated.
 */
object AgentLoopToolAdmission {
    /** Built-ins intentionally unavailable until a real runtime route is added. */
    val INTENTIONALLY_BLOCKED_WITHOUT_TYPED_ROUTE: Set<String> = emptySet()

    fun filter(
        tools: List<ToolSchema>,
        hasExecutionContext: Boolean,
        @Suppress("UNUSED_PARAMETER")
        hasCalendarRuntime: Boolean,
        terminalEnabled: Boolean,
        explicitlyRequestedToolNames: Set<String> = emptySet(),
    ): List<ToolSchema> = tools.filter { schema ->
        val typedContextAvailable = when (schema.name) {
            // Calendar creation requires both the caller-owned durable context
            // and a ready native calendar route. A missing adapter must not be
            // converted into an executable tool that will fail later.
            "calendar_create" -> hasExecutionContext && hasCalendarRuntime
            in AgentLoopTaskRuntime.DURABLE_TOOLS -> hasExecutionContext
            // Skill mutations use the skill's own approval gate, but still need
            // the caller-owned execution context so they cannot run outside the
            // durable sandbox route.
            else -> hasExecutionContext && schema.name.startsWith("skill_")
        }
        val explicitMemorySaveOnly = explicitlyRequestedToolNames.any {
            it == ToolSchema.MEMORY_SAVE_TOOL_NAME
        }
        val memorySavePresent = tools.any { it.name == ToolSchema.MEMORY_SAVE_TOOL_NAME }
        // A standalone read-only skill can use its sandbox route without a
        // durable task. When memory-save is also in the candidate set, isolate
        // it so explicit memory admission never broadens to another skill.
        val skillRouteAvailable = !schema.name.startsWith("skill_") ||
            hasExecutionContext ||
            (schema.name.startsWith("skill_") &&
                schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.READ_ONLY &&
                !memorySavePresent) ||
            (schema.name == ToolSchema.MEMORY_SAVE_TOOL_NAME && explicitMemorySaveOnly)
        val memorySaveIsExplicit = schema.name == ToolSchema.MEMORY_SAVE_TOOL_NAME && explicitMemorySaveOnly
        val sideEffectAllowed = !(explicitMemorySaveOnly && schema.name.startsWith("skill_") && !memorySaveIsExplicit) &&
            AgentLoopSideEffectPolicy.decide(
                schema = schema,
                hasDurableExecutionContext = typedContextAvailable,
                explicitlyRequested = schema.name in explicitlyRequestedToolNames,
            ) != AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED
        val terminalAllowed = schema.name != "terminal_execute" || terminalEnabled
        skillRouteAvailable && sideEffectAllowed && terminalAllowed
    }
}
