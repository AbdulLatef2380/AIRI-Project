package com.airi.assistant.ui.generative

import com.airi.assistant.memory.entity.FinalMessagePart
import com.airi.assistant.memory.entity.GenUiMessagePart
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerativeUiMessageProjectionPolicyTest {
    private val compiled = requireNotNull(
        GenerativeUiCompiler.compile(
            "```airi-ui\n{\"version\":1,\"blocks\":[{\"type\":\"stat\",\"id\":\"s\",\"value\":\"1\"}]}\n```",
        ),
    )

    private fun part(
        schemaVersion: Int = 1,
        messageId: String = "42",
        taskId: String = "task-1",
        runId: String = "run-1",
        id: String = "genui",
    ) = GenUiMessagePart(
        id = id,
        order = 0,
        schemaVersion = schemaVersion,
        sourceMessageId = messageId,
        sourceTaskId = taskId,
        sourceRunId = runId,
    )

    @Test
    fun acceptsOnlyAnExactMessageTaskRunAndSchemaMatch() {
        assertTrue(GenerativeUiMessageProjectionPolicy.mayPresent(listOf(part()), compiled, "42", "task-1", "run-1"))
        assertFalse(GenerativeUiMessageProjectionPolicy.mayPresent(listOf(part(messageId = "43")), compiled, "42", "task-1", "run-1"))
        assertFalse(GenerativeUiMessageProjectionPolicy.mayPresent(listOf(part(taskId = "other")), compiled, "42", "task-1", "run-1"))
        assertFalse(GenerativeUiMessageProjectionPolicy.mayPresent(listOf(part(runId = "other")), compiled, "42", "task-1", "run-1"))
        assertFalse(GenerativeUiMessageProjectionPolicy.mayPresent(listOf(part(schemaVersion = 2)), compiled, "42", "task-1", "run-1"))
    }

    @Test
    fun duplicateTypedProjectionsAreRejected() {
        assertFalse(
            GenerativeUiMessageProjectionPolicy.mayPresent(
                listOf(part(), part(id = "genui-duplicate").copy(order = 1)),
                compiled,
                "42",
                "task-1",
                "run-1",
            ),
        )
    }

    @Test
    fun markerlessLegacyMessageKeepsTextParsingCompatibility() {
        assertTrue(
            GenerativeUiMessageProjectionPolicy.mayPresent(
                listOf(FinalMessagePart("final", 0, "legacy")),
                compiled,
                "42",
                "task-1",
                "run-1",
            ),
        )
    }

    @Test
    fun executionCorrelationRejectsAProjectionFromAnotherRun() {
        val owned = part().copy(sourceExecutionId = "exec-1")
        assertTrue(
            GenerativeUiMessageProjectionPolicy.mayPresent(
                listOf(owned), compiled, "42", "task-1", "run-1", executionId = "exec-1",
            ),
        )
        assertFalse(
            GenerativeUiMessageProjectionPolicy.mayPresent(
                listOf(owned), compiled, "42", "task-1", "run-1", executionId = "exec-2",
            ),
        )
    }

    @Test
    fun uuidMessageIdsAreValidCorrelationKeysAndExposeTypedReason() {
        val uuid = "7c7d5f19-7ef1-4aa5-9c6b-4e7b0a8e0d11"
        val decision = GenerativeUiMessageProjectionPolicy.evaluate(
            listOf(part(messageId = uuid)), compiled, uuid, "task-1", "run-1",
        )
        assertTrue(decision.accepted)
        assertTrue(decision.reason == GenerativeUiMessageProjectionPolicy.RejectionReason.ACCEPTED)
        val rejected = GenerativeUiMessageProjectionPolicy.evaluate(
            listOf(part(messageId = "other")), compiled, uuid, "task-1", "run-1",
        )
        assertFalse(rejected.accepted)
        assertTrue(rejected.reason == GenerativeUiMessageProjectionPolicy.RejectionReason.MESSAGE_MISMATCH)
    }
}
