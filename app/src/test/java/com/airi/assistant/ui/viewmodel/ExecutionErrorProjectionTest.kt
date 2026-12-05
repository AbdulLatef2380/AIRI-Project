package com.airi.assistant.ui.viewmodel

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
}
