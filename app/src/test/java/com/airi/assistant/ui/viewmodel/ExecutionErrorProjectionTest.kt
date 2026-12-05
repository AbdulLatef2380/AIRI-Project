package com.airi.assistant.ui.viewmodel

import com.airi.assistant.R
import com.airi.assistant.agent.loop.AgentLoop
import com.airi.assistant.execution.ExecutionFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionErrorProjectionTest {
    @Test
    fun scopedProjectionAppearsOnlyUnderItsOriginatingMessage() {
        val projection = ExecutionErrorProjection(
            executionId = "execution-1",
            requestId = "request-1",
            message = "Generation failed",
            replyToMessageId = 100L,
        )

        assertTrue(projection.belongsToMessage(messageId = 100L, latestUserMessageId = 200L))
        assertFalse(projection.belongsToMessage(messageId = 200L, latestUserMessageId = 200L))
    }

    @Test
    fun requestScopedProjectionWithoutMessageIdentityNeverFallsBackToLatestMessage() {
        val projection = ExecutionErrorProjection(
            executionId = "execution-1",
            requestId = "request-1",
            message = "Generation failed",
        )

        assertFalse(projection.belongsToMessage(messageId = 200L, latestUserMessageId = 200L))
    }

    @Test
    fun legacyUnscopedProjectionMayUseLatestMessageFallback() {
        val projection = ExecutionErrorProjection(
            executionId = "legacy-execution",
            message = "Legacy failure",
        )

        assertTrue(projection.belongsToMessage(messageId = 200L, latestUserMessageId = 200L))
        assertFalse(projection.belongsToMessage(messageId = 100L, latestUserMessageId = 200L))
    }

    @Test
    fun providerTimeoutProjectionPreservesMessageIdentityAndTypedRetryMetadata() {
        val failure = ExecutionFailure(
            type = ExecutionFailure.Type.PROVIDER_TIMEOUT,
            stage = ExecutionFailure.Stage.PROVIDER,
            code = "provider_timeout",
            retryable = true,
            retryAfterMs = 12_500L,
            recoveryAction = ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY,
        )
        val toolFailure = AgentLoop.ToolFailureDetails(
            toolName = "search",
            code = "upstream_timeout",
            retryable = false,
            provenance = "provider",
            sideEffectState = ExecutionFailure.SideEffectState.NOT_APPLICABLE,
            recoveryAction = ExecutionFailure.RecoveryAction.CHANGE_PROVIDER,
        )
        val projection = ExecutionErrorProjectionFactory.fromFailure(
            failure = failure,
            executionId = "generation-7",
            requestId = "generation-7",
            sessionId = "session-2",
            replyToMessageId = 100L,
            partialResponseSaved = true,
            toolFailures = listOf(toolFailure),
            resolveMessage = { "localized:$it" },
        )

        assertEquals(R.string.err_cloud_timeout, projection.messageResId)
        assertEquals("localized:${R.string.err_cloud_timeout}", projection.message)
        assertEquals("generation-7", projection.requestId)
        assertEquals("session-2", projection.sessionId)
        assertEquals(100L, projection.replyToMessageId)
        assertTrue(projection.belongsToMessage(messageId = 100L, latestUserMessageId = 200L))
        assertFalse(projection.belongsToMessage(messageId = 200L, latestUserMessageId = 200L))
        assertEquals(ExecutionFailureStage.PROVIDER, projection.stage)
        assertEquals(ExecutionFailure.Type.PROVIDER_TIMEOUT, projection.failureType)
        assertEquals(ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY, projection.recoveryAction)
        assertTrue(projection.retryable)
        assertEquals(12_500L, projection.retryAfterMs)
        assertEquals(listOf(toolFailure), projection.toolFailures)
        assertTrue(projection.partialResponseSaved)
    }

    @Test
    fun timeoutWithoutTypedFailureUsesAgentTimeoutFallbackAndLocalizedAgentMessage() {
        val failure = ExecutionErrorProjectionFactory.timeoutFailureOrFallback(
            failure = null,
            partialOutputExists = true,
        )
        val projection = ExecutionErrorProjectionFactory.fromFailure(
            failure = failure,
            executionId = "generation-8",
            requestId = "generation-8",
            sessionId = "session-3",
            replyToMessageId = 101L,
            partialResponseSaved = false,
            toolFailures = emptyList(),
            resolveMessage = { "localized:$it" },
        )

        assertEquals(ExecutionFailure.Type.AGENT_TIMEOUT, failure.type)
        assertEquals(ExecutionFailure.Stage.AGENT_LOOP, failure.stage)
        assertEquals("timeout_without_metadata", failure.code)
        assertTrue(failure.partialOutputExists)
        assertEquals(ExecutionFailure.RecoveryAction.START_NEW_REQUEST, failure.recoveryAction)
        assertEquals(R.string.err_agent_loop_timeout, projection.messageResId)
        assertEquals(ExecutionFailureStage.AGENT_LOOP, projection.stage)
        assertEquals(ExecutionFailure.Type.AGENT_TIMEOUT, projection.failureType)
        assertEquals(101L, projection.replyToMessageId)
    }
}
