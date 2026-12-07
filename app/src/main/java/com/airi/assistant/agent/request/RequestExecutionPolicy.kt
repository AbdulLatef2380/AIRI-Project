package com.airi.assistant.agent.request

import com.airi.assistant.execution.ExecutionRequest.ToolChoice

/** Defense-in-depth rules for request modes that must never cross into runtime execution. */
object RequestExecutionPolicy {
    fun allowsToolDispatch(requestMode: AgentRequestPlanner.RequestMode): Boolean =
        requestMode != AgentRequestPlanner.RequestMode.PROMPT_REVIEW

    fun toolsForDispatch(
        requestMode: AgentRequestPlanner.RequestMode,
        candidates: List<com.airi.assistant.agent.loop.tool.ToolSchema>,
    ): List<com.airi.assistant.agent.loop.tool.ToolSchema> =
        if (allowsToolDispatch(requestMode)) candidates else emptyList()

    fun toolChoice(
        requestMode: AgentRequestPlanner.RequestMode,
        plannedChoice: ToolChoice,
    ): ToolChoice =
        if (allowsToolDispatch(requestMode)) plannedChoice else ToolChoice.NONE

    fun planModeEnabled(
        requestMode: AgentRequestPlanner.RequestMode,
        requested: Boolean,
    ): Boolean = requested && allowsToolDispatch(requestMode)

    fun generativeUiEnabled(
        requestMode: AgentRequestPlanner.RequestMode,
        requested: Boolean,
    ): Boolean = requested && allowsToolDispatch(requestMode)

    fun <T> toolCallsForDispatch(
        requestMode: AgentRequestPlanner.RequestMode,
        parsedCalls: List<T>,
    ): List<T> = if (allowsToolDispatch(requestMode)) parsedCalls else emptyList()
}
