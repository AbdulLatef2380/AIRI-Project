package com.airi.assistant.agent.multiagent

import com.airi.assistant.ui.activity.ActivityCategory
import com.airi.assistant.core.ExecutionTraceGateway
import com.airi.assistant.execution.privacy.PrivacyGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * SharedCognitiveBus — inter-agent communication channel.
 *
 * Agents publish [AgentMessage]s to the bus; other agents subscribe
 * to topics they care about. The bus is the ONLY communication path
 * between agents — no direct references.
 *
 * Integrated with [AgentActivityBus] for user-visible, redacted orchestration feed.
 */
object SharedCognitiveBus {

    private const val MAX_SUMMARY_CHARS = 240
    private fun safeIdentifier(value: String): String = value.trim().take(80)
        .replace(Regex("[^A-Za-z0-9_.:-]"), "_")

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val _messages = MutableSharedFlow<AgentMessage>(
        replay = 64,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val messages: SharedFlow<AgentMessage> = _messages.asSharedFlow()

    fun publish(message: AgentMessage) {
        val correlated = message.copy(
            correlationId = message.correlationId ?: "bus:${UUID.randomUUID()}",
        )
        scope.launch {
            _messages.emit(correlated)
            val safeSummary = PrivacyGuard.redactForTrace(correlated.summary, MAX_SUMMARY_CHARS)
            ExecutionTraceGateway.emit(
                message  = "[${safeIdentifier(correlated.fromAgentId)}→${safeIdentifier(correlated.topic)}] $safeSummary",
                category = ActivityCategory.ORCHESTRATION,
                executionId = correlated.executionId,
                parentId = correlated.parentExecutionId,
                actionId = correlated.correlationId,
            )
        }
    }

    fun publishResult(fromAgentId: String, topic: String, payload: Any?, summary: String) {
        publish(AgentMessage(
            fromAgentId = fromAgentId,
            topic       = topic,
            payload     = payload,
            summary     = summary,
            type        = AgentMessage.Type.RESULT
        ))
    }

    fun publishRequest(fromAgentId: String, toAgentId: String, topic: String, payload: Any?, summary: String) {
        publish(AgentMessage(
            fromAgentId = fromAgentId,
            toAgentId   = toAgentId,
            topic       = topic,
            payload     = payload,
            summary     = summary,
            type        = AgentMessage.Type.REQUEST
        ))
    }

    fun publishError(fromAgentId: String, topic: String, error: String) {
        publish(AgentMessage(
            fromAgentId = fromAgentId,
            topic       = topic,
            payload     = error,
            summary     = "Error: ${error.take(80)}",
            type        = AgentMessage.Type.ERROR
        ))
    }
}

data class AgentMessage(
    val fromAgentId: String,
    val toAgentId:   String?  = null,   // null = broadcast
    val topic:       String,
    val payload:     Any?     = null,
    val summary:     String,
    val type:        Type     = Type.EVENT,
    val timestampMs: Long     = System.currentTimeMillis(),
    val correlationId: String? = null,  // normalized by publish; links requests to responses
    val executionId: String? = null,
    val parentExecutionId: String? = null,
    val taskId: String? = null,
    val taskRunId: String? = null,
    val sourceMessageId: Long? = null,
) {
    enum class Type { REQUEST, RESULT, EVENT, ERROR, CAPABILITY_QUERY }
}
