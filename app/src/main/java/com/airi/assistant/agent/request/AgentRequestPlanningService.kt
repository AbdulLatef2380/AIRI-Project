package com.airi.assistant.agent.request

import com.airi.assistant.agent.loop.tool.ToolSchema

/**
 * Request-boundary service. It owns no UI state and is the only adapter that turns
 * provider/runtime facts into the canonical [RequestPlan] consumed by the loop.
 */
class AgentRequestPlanningService(
    /** True when the loaded on-device model's context can hold a tool block. */
    private val localToolsReady: () -> Boolean = { false },
    private val supportResolver: (String) -> ModelToolSupport = { providerId ->
        ModelToolSupport.resolve(providerId = providerId, localToolsVerified = localToolsReady())
    },
) {
    fun plan(
        text: String,
        providerId: String,
        availableTools: Collection<ToolSchema>,
        requestedSkillToolNames: Set<String> = emptySet(),
        catalogRequiredToolNames: Set<String> = emptySet(),
        requestMode: AgentRequestPlanner.RequestMode = AgentRequestPlanner.RequestMode.STANDARD,
    ): RequestPlan = AgentRequestPlanner.plan(
        text = text,
        support = supportResolver(providerId),
        availableTools = availableTools.mapTo(linkedSetOf()) { it.name },
        requestedSkillToolNames = requestedSkillToolNames,
        catalogRequiredToolNames = catalogRequiredToolNames,
        requestMode = requestMode,
    )
}
