package com.airi.assistant.ui.generative

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerativeUiActionSourceGateTest {
    private val source = GenerativeUiActionSourceIdentity(
        taskId = "task-1", runId = "run-1", messageId = "42",
        executionId = "exec-1", isAssistantMessage = true,
    )
    private val action = GenerativeUiAction(
        id = "submit", sourceExecutionId = "exec-1", sourceMessageId = "42",
        sourceTaskId = "task-1", sourceRunId = "run-1", schemaVersion = 1,
    )

    @Test fun acceptsOnlyExactTrustedAssistantSource() {
        assertTrue(GenerativeUiActionSourceGate.matches(action, source))
        assertFalse(GenerativeUiActionSourceGate.matches(action.copy(sourceTaskId = "task-2"), source))
        assertFalse(GenerativeUiActionSourceGate.matches(action.copy(sourceRunId = "run-2"), source))
        assertFalse(GenerativeUiActionSourceGate.matches(action.copy(sourceMessageId = "43"), source))
        assertFalse(GenerativeUiActionSourceGate.matches(action.copy(sourceExecutionId = "exec-2"), source))
        assertFalse(GenerativeUiActionSourceGate.matches(action, source.copy(isAssistantMessage = false)))
    }

    @Test fun missingOrUnsupportedSourceDataFailsClosed() {
        assertFalse(GenerativeUiActionSourceGate.matches(action, source.copy(taskId = null)))
        assertFalse(GenerativeUiActionSourceGate.matches(action, source.copy(runId = "")))
        assertFalse(GenerativeUiActionSourceGate.matches(action.copy(sourceMessageId = null), source))
        assertFalse(GenerativeUiActionSourceGate.matches(action.copy(sourceKind = GenerativeUiActionSourceKind.ASSISTANT_MESSAGE), source.copy(executionId = null)))
    }

    @Test fun uuidSourceIdsDoNotRequireNumericConversion() {
        val uuid = "7c7d5f19-7ef1-4aa5-9c6b-4e7b0a8e0d11"
        val uuidSource = source.copy(messageId = uuid)
        assertTrue(GenerativeUiActionSourceGate.matches(action.copy(sourceMessageId = uuid), uuidSource))
    }
}
