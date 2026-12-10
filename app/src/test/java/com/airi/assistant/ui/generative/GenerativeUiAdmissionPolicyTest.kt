package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerativeUiAdmissionPolicyTest {
    private val valid = GenerativeUiNormalization.normalize(
        """{"version":1,"blocks":[{"type":"stat","id":"s","value":"ok"}]}""",
    )

    private fun decision(
        task: String? = "task-1",
        run: String? = "run-1",
        execution: String? = "execution-1",
        lane: Boolean = true,
        provider: String? = "openai",
        normalization: GenerativeUiNormalization.Result = valid,
    ) = GenerativeUiAdmissionPolicy.evaluate(
        GenerativeUiAdmissionPolicy.Input(normalization, task, run, execution, lane, provider),
    )

    @Test fun validCloudPayloadIsAdmitted() {
        val result = decision()
        assertTrue(result.accepted)
        assertEquals(GenerativeUiAdmissionReason.ACCEPTED, result.reason)
    }

    @Test fun correlationAndLaneFailuresAreTyped() {
        assertEquals(GenerativeUiAdmissionReason.NO_TASK_ID, decision(task = null).reason)
        assertEquals(GenerativeUiAdmissionReason.NO_RUN_ID, decision(run = null).reason)
        assertEquals(GenerativeUiAdmissionReason.NO_EXECUTION_ID, decision(execution = null).reason)
        assertEquals(GenerativeUiAdmissionReason.UNSUPPORTED_LANE, decision(lane = false).reason)
    }

    @Test fun localCanonicalFallbackIsAdmittedByCapabilityNeutralPolicy() {
        val result = decision(provider = "local")
        assertTrue(result.accepted)
        assertEquals(GenerativeUiAdmissionReason.ACCEPTED, result.reason)
        assertTrue(result.canonical != null)
    }

    @Test fun nonExecutableProjectionDoesNotRequireDurableTaskIdentity() {
        val result = GenerativeUiAdmissionPolicy.evaluate(
            GenerativeUiAdmissionPolicy.Input(
                normalization = valid,
                taskId = null,
                runId = null,
                executionId = null,
                laneSupported = true,
                providerId = "local",
                requiresExecutionContext = false,
            ),
        )

        assertTrue(result.accepted)
        assertEquals(GenerativeUiAdmissionReason.ACCEPTED, result.reason)
    }
}
