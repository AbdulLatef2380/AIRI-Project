package com.airi.assistant.agent.subagent.impl

import com.airi.assistant.agent.scheduler.ScheduledDispatchPolicy
import com.airi.assistant.agent.subagent.AgentEvent
import com.airi.assistant.agent.subagent.SubAgent
import com.airi.assistant.agent.subagent.SubAgentAuthorization
import com.airi.assistant.agent.subagent.SubAgentCapability
import com.airi.assistant.agent.subagent.SubAgentContext
import com.airi.assistant.agent.subagent.WriteApprovalRequired
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Runs a task the user wrote on the scheduled-tasks screen.
 *
 * It only ever uses the on-device model, including when a tool agent hands work back to
 * "llm_backend": nothing here sends a scheduled task to a cloud model. It has no intent keywords,
 * so chat routing never selects it.
 *
 * @param findAgent        looks a tool agent up by id.
 * @param localModel       (prompt, systemPrompt) → answer, or null when no local model is loaded.
 * @param grantedCalendar  the calendar permissions Android has granted right now.
 */
class ScheduledTaskAgent(
    private val findAgent: (String) -> SubAgent?,
    private val localModel: suspend (String, String) -> String?,
    private val grantedCalendar: () -> List<String>,
) : SubAgent, WriteApprovalRequired {

    override val capability = SubAgentCapability(
        agentId = ScheduledDispatchPolicy.AGENT_ID,
        displayName = "Scheduled Task",
        description = "Runs tasks saved on the scheduled-tasks screen.",
        intentKeywords = emptyList(),
        supportsBackground = true,
    )

    override suspend fun canHandle(input: String, context: SubAgentContext): Boolean = false

    override fun requiresWriteApproval(input: String): Boolean {
        val target = ScheduledDispatchPolicy.toolAgentFor(input) ?: return false
        val agent = findAgent(target) ?: return false
        return (agent as? WriteApprovalRequired)?.requiresWriteApproval(input) == true
    }

    override fun execute(input: String, context: SubAgentContext): Flow<AgentEvent> = flow {
        val start = System.currentTimeMillis()
        val targetId = ScheduledDispatchPolicy.toolAgentFor(input)
        var modelPrompt: String? = input
        var toolText = ""
        val tools = mutableListOf<String>()

        if (targetId != null) {
            val agent = findAgent(targetId) ?: run {
                emit(AgentEvent.Failed("Agent '$targetId' is not available in this build"))
                return@flow
            }
            val scoped = scopeFor(targetId, context)
            val decision = SubAgentAuthorization.evaluate(agent.capability, scoped)
            if (decision is SubAgentAuthorization.Decision.Deny) {
                // "denied" keeps the orchestrator from retrying something a retry cannot change.
                emit(AgentEvent.Failed("Scheduled task denied: ${decision.reason}"))
                return@flow
            }
            modelPrompt = null
            var completeText = ""
            var failed = false
            val partial = StringBuilder()
            agent.execute(input, scoped).collect { event ->
                when (event) {
                    is AgentEvent.Delegate ->
                        if (event.targetAgentId == "llm_backend") modelPrompt = event.subInput
                    is AgentEvent.PartialResult -> partial.append(event.text)
                    is AgentEvent.Complete -> {
                        completeText = event.result
                        tools += event.toolsUsed
                    }
                    is AgentEvent.Failed -> {
                        failed = true
                        emit(event)
                    }
                    else -> emit(event)
                }
            }
            if (failed) return@flow
            toolText = partial.toString().ifBlank { completeText }
        }

        val prompt = modelPrompt
        val result = if (prompt == null) {
            toolText
        } else {
            emit(AgentEvent.Progress("Writing the answer on this device…", 80, "local_model"))
            localModel(prompt, SYSTEM_PROMPT) ?: run {
                emit(AgentEvent.Failed("Local model not found: load a model, then run the task again"))
                return@flow
            }
        }
        emit(AgentEvent.PartialResult(result, isFinal = true))
        emit(AgentEvent.Complete(result, System.currentTimeMillis() - start, tools))
    }

    /** Gives one tool agent exactly what it needs for a task the user authored on this device. */
    private fun scopeFor(targetId: String, context: SubAgentContext): SubAgentContext = when (targetId) {
        ScheduledDispatchPolicy.PRODUCTIVITY_AGENT_ID -> context.copy(
            grantedPermissions = grantedCalendar(),
            privacyLevel = if (context.privacyLevel == SubAgentContext.PRIVACY_MAXIMUM) {
                SubAgentContext.PRIVACY_MAXIMUM
            } else {
                SubAgentContext.PRIVACY_STANDARD
            },
        )
        ScheduledDispatchPolicy.RESEARCH_AGENT_ID -> context.copy(allowedTools = listOf("search_tool"))
        else -> context
    }

    private companion object {
        const val SYSTEM_PROMPT = "You are running a task the user scheduled earlier. " +
            "Answer in the user's language, directly and briefly. You cannot perform actions on the device, " +
            "so never claim that you did."
    }
}
