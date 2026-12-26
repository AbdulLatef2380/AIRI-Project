package com.airi.assistant.ui.generative

import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.ExecutionTraceStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerativeUiActionOutcomePolicyTest {
    private val done = ExecutionTraceKind.COMPLETED

    @Test fun textOnlyAnswerSucceeds() {
        assertTrue(GenerativeUiActionOutcomePolicy.succeeded(done, emptyList(), "answer"))
    }

    @Test fun emptyFailedOrToolFailedTurnsDoNotSucceed() {
        assertFalse(GenerativeUiActionOutcomePolicy.succeeded(done, emptyList(), " "))
        assertFalse(GenerativeUiActionOutcomePolicy.succeeded(ExecutionTraceKind.FAILED, emptyList(), "partial"))
        val toolFailed = listOf(ExecutionTraceKind.TOOL_FAILED to ExecutionTraceStatus.FAILED)
        assertFalse(GenerativeUiActionOutcomePolicy.succeeded(done, toolFailed, "it failed"))
    }
}
