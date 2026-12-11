package com.airi.assistant.core

import com.airi.assistant.agent.loop.tool.ToolSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalRuntimeTraceTest {

    @Test
    fun recordsOrderedIntentAdmissionStages() {
        val recorder = UniversalRuntimeTraceRecorder()
        val executionId = "execution-1"
        val sessionId = "session-1"
        recorder.begin(executionId, sessionId, "model", "provider", "test", "hello", emptyList())
        recorder.intentStage(executionId, sessionId, "INTENT_RAW", "received")
        recorder.intentStage(executionId, sessionId, "INTENT_RESOLVED", "resolved")
        recorder.intentStage(executionId, sessionId, "TOOL_ADMITTED", "admitted", "web_search")

        val stages = recorder.events
            .filter { it.eventType == UniversalTraceEventType.INTENT_STAGE_RECORDED }
            .map { it.attributes["stage"] }
        assertEquals(listOf("INTENT_RAW", "INTENT_RESOLVED", "TOOL_ADMITTED"), stages)
    }

    @Test
    fun begin_recordsGenericCapabilitySnapshotAndToolExposure() {
        val recorder = UniversalRuntimeTraceRecorder()
        val tool = ToolSchema(
            name = "connector_read",
            description = "Read a connector resource",
            parameters = mapOf("id" to ToolSchema.Param("string"))
        )

        val traceId = recorder.begin(
            executionId = "exec-1",
            sessionId = "session-1",
            modelId = "model-1",
            providerId = "provider-1",
            executionMode = "cloud",
            input = "read safely",
            tools = listOf(tool),
        )

        assertTrue(traceId.isNotBlank())
        val snapshot = recorder.events.first { it.eventType == UniversalTraceEventType.CAPABILITY_SNAPSHOT_RESOLVED }
        assertEquals(true, snapshot.capabilities.single().exists)
        assertEquals(true, snapshot.capabilities.single().registered)
        assertEquals(true, snapshot.capabilities.single().exposed)
        assertEquals(null, snapshot.capabilities.single().connected)
        assertTrue(recorder.events.any { it.eventType == UniversalTraceEventType.TOOLS_EXPOSED })
        assertTrue(recorder.events.any {
            it.eventType == UniversalTraceEventType.CAPABILITY_STAGE_RECORDED &&
                it.attributes["stage"] == CapabilityRuntimeStage.EXPOSED_TO_MODEL.name
        })
    }

    @Test
    fun beginPreservesCallerTraceIdForCrossLayerCorrelation() {
        val recorder = UniversalRuntimeTraceRecorder()
        val traceId = recorder.begin(
            executionId = "exec-correlated",
            sessionId = "session-correlated",
            modelId = "model",
            providerId = "provider",
            executionMode = "test",
            input = "hello",
            tools = emptyList(),
            requestedTraceId = "trace-correlated",
        )

        assertEquals("trace-correlated", traceId)
        assertTrue(recorder.events.all { it.traceId == "trace-correlated" })
        assertTrue(recorder.events.all { it.executionId == "exec-correlated" })
        assertTrue(recorder.events.all { it.sessionId == "session-correlated" })
    }

    @Test
    fun modelResponseStoresOnlyMetadataAndNeverPersistsResponseContentOrFingerprint() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-1", "", "model", "provider", "cloud", "input", emptyList())
        recorder.modelResponse(
            executionId = "exec-1",
            sessionId = "",
            response = "Bearer secret-token user@example.com tool_call",
            containsToolCallCandidate = true,
            parserInputClassification = "agent_step",
        )

        val event = recorder.events.last { it.eventType == UniversalTraceEventType.MODEL_RESPONSE_RECEIVED }
        assertEquals("46", event.attributes.getValue("length"))
        assertFalse(event.attributes.containsKey("redactedPreview"))
        assertFalse(event.attributes.containsKey("sha256"))
        assertEquals("true", event.attributes.getValue("containsToolCallCandidate"))
        assertFalse(event.attributes.values.any { it.contains("secret-token") || it.contains("user@example.com") })
    }

    @Test
    fun modelRequestBuiltStoresOnlyBoundedRequestMetadata() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-1", "session-1", "model", "provider", "cloud", "private input", emptyList())
        recorder.modelRequestBuilt(
            executionId = "exec-1",
            sessionId = "session-1",
            modelId = "gemini-2.0-flash",
            providerId = "google",
            promptTokens = 120,
            historyTurns = 4,
            toolCount = 3,
            requiresToolCalling = true,
            requiresLongContext = false,
        )

        val event = recorder.events.last { it.eventType == UniversalTraceEventType.MODEL_REQUEST_BUILT }
        assertEquals("exec-1", event.executionId)
        assertEquals("session-1", event.sessionId)
        assertEquals("AgentLoop", event.component)
        assertEquals("built", event.outcome)
        assertEquals("gemini-2.0-flash", event.attributes["model"])
        assertEquals("google", event.attributes["provider"])
        assertEquals("gemini-2.0-flash", event.attributes["requestedModel"])
        assertEquals("google", event.attributes["requestedProvider"])
        assertEquals("120", event.attributes["promptTokens"])
        assertEquals("4", event.attributes["historyTurns"])
        assertEquals("3", event.attributes["toolCount"])
        assertEquals("true", event.attributes["requiresToolCalling"])
        assertFalse(event.attributes.values.any { it.contains("private input") })
    }

    @Test
    fun redactedTelemetryCorrelatesToolCycleIntoNextModelRequest() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-cycle", "session-cycle", "model", "provider", "cloud", "private input", emptyList())
        recorder.modelRequestBuilt("exec-cycle", "session-cycle", "model-a", "provider-a", 10, 1, 1, true, false)
        recorder.modelResponse("exec-cycle", "session-cycle", "Bearer secret-token", true, "tool_candidate")
        recorder.parser("exec-cycle", "session-cycle", parsed = true, toolName = "connector_read")
        recorder.selected("exec-cycle", "session-cycle", "connector_read", valid = true)
        recorder.dispatched("exec-cycle", "session-cycle", "connector_read", "tool_dispatcher")
        recorder.executionCompleted("exec-cycle", "session-cycle", "connector_read", true, 12, 24)
        recorder.resultReturned("exec-cycle", "session-cycle", "connector_read")
        recorder.continuation("exec-cycle", "session-cycle", continued = true, terminalState = "TOOL_RESULT_RETURNED")
        recorder.modelRequestBuilt("exec-cycle", "session-cycle", "model-b", "provider-b", 20, 3, 1, true, false)

        val cycleTypes = recorder.events
            .filter { it.eventType in setOf(
                UniversalTraceEventType.MODEL_REQUEST_BUILT,
                UniversalTraceEventType.MODEL_RESPONSE_RECEIVED,
                UniversalTraceEventType.TOOL_PARSE_COMPLETED,
                UniversalTraceEventType.TOOL_SELECTED,
                UniversalTraceEventType.TOOL_DISPATCHED,
                UniversalTraceEventType.TOOL_FINISHED,
                UniversalTraceEventType.RESULT_RETURNED,
                UniversalTraceEventType.MODEL_CONTINUATION_COMPLETED,
            ) }
            .map { it.eventType }
        assertEquals(
            listOf(
                UniversalTraceEventType.MODEL_REQUEST_BUILT,
                UniversalTraceEventType.MODEL_RESPONSE_RECEIVED,
                UniversalTraceEventType.TOOL_PARSE_COMPLETED,
                UniversalTraceEventType.TOOL_SELECTED,
                UniversalTraceEventType.TOOL_DISPATCHED,
                UniversalTraceEventType.TOOL_FINISHED,
                UniversalTraceEventType.RESULT_RETURNED,
                UniversalTraceEventType.MODEL_CONTINUATION_COMPLETED,
                UniversalTraceEventType.MODEL_REQUEST_BUILT,
            ),
            cycleTypes,
        )
        val cycle = recorder.events.filter { it.eventType in setOf(
            UniversalTraceEventType.MODEL_REQUEST_BUILT,
            UniversalTraceEventType.MODEL_RESPONSE_RECEIVED,
            UniversalTraceEventType.TOOL_PARSE_COMPLETED,
            UniversalTraceEventType.TOOL_SELECTED,
            UniversalTraceEventType.TOOL_DISPATCHED,
            UniversalTraceEventType.TOOL_FINISHED,
            UniversalTraceEventType.RESULT_RETURNED,
            UniversalTraceEventType.MODEL_CONTINUATION_COMPLETED,
        ) }
        assertFalse(cycle.flatMap { it.attributes.values }.any { it.contains("secret-token") })
        assertFalse(cycle.flatMap { it.attributes.values }.any { it.contains("private input") })
        val responseEvent = recorder.events.single { it.eventType == UniversalTraceEventType.MODEL_RESPONSE_RECEIVED }
        assertFalse(responseEvent.attributes.containsKey("sha256"))
        assertFalse(responseEvent.attributes.containsKey("redactedPreview"))
        assertFalse(recorder.events.first().attributes.containsKey("inputSha256"))
        assertEquals("model-b", cycle.last().attributes["model"])
    }


    @Test
    fun toolLifecycleEventsHaveUniqueIdsCorrelationAndNoRawArguments() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-lifecycle", "session-lifecycle", "model", "provider", "cloud", "private prompt", emptyList())
        val requested = recorder.toolCallRequested("exec-lifecycle", "session-lifecycle", "browser_search", "action-1", "run-1", "step-1")
        val duplicateRequest = recorder.toolCallRequested("exec-lifecycle", "session-lifecycle", "browser_search", "action-1", "run-1", "step-1")
        assertEquals(requested.eventId, duplicateRequest.eventId)
        recorder.dispatched("exec-lifecycle", "session-lifecycle", "browser_search", "dispatcher", "action-1", "run-1", "step-1")
        recorder.toolStarted("exec-lifecycle", "session-lifecycle", "browser_search", "action-1", "run-1", "step-1")
        recorder.executionCompleted("exec-lifecycle", "session-lifecycle", "browser_search", true, 18, 120,
            actionId = "action-1", runId = "run-1", stepId = "step-1")
        recorder.resultReturned("exec-lifecycle", "session-lifecycle", "browser_search", "action-1", "run-1", "step-1")
        recorder.nextModelRequest("exec-lifecycle", "session-lifecycle", runId = "run-1", stepId = "step-1")

        val events = recorder.events.takeLast(6)
        assertEquals(listOf(UniversalTraceEventType.TOOL_CALL_REQUESTED, UniversalTraceEventType.TOOL_DISPATCHED,
            UniversalTraceEventType.TOOL_STARTED, UniversalTraceEventType.TOOL_FINISHED,
            UniversalTraceEventType.RESULT_RETURNED, UniversalTraceEventType.NEXT_MODEL_REQUEST),
            events.map { it.eventType })
        assertEquals(events.size, events.map { it.eventId }.toSet().size)
        assertTrue(events.all { it.executionId == "exec-lifecycle" && it.sessionId == "session-lifecycle" })
        assertTrue(events.take(5).all { it.actionId == "action-1" && it.runId == "run-1" && it.stepId == "step-1" })
        assertEquals(TraceFieldClassification.PUBLIC, events[3].fieldClassifications["durationMs"])
        assertFalse(events.flatMap { it.attributes.values }.any { it.contains("private prompt") || it.contains("secret") })
    }

    @Test
    fun terminalOutcomePreservesLifecycleClassificationAndRedactsReason() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-terminal", "session-1", "model", "provider", "test", "input", emptyList())

        recorder.terminalOutcome(
            executionId = "exec-terminal",
            sessionId = "session-1",
            outcome = "TIMEOUT",
            reason = "Bearer secret-token timed out",
        )

        val event = recorder.events.last()
        assertEquals(UniversalTraceEventType.EXECUTION_TERMINAL_OUTCOME, event.eventType)
        assertEquals("TIMEOUT", event.outcome)
        assertFalse(event.attributes.getValue("reason").contains("secret-token"))
    }

    @Test
    fun uiProjectionKeepsExecutionAndSessionCorrelationWithoutPayload() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-ui", "session-ui", "model", "provider", "test", "private input", emptyList())

        recorder.uiProjection("exec-ui", "session-ui", "schema_candidate")

        val event = recorder.events.last { it.eventType == UniversalTraceEventType.UI_PROJECTION_COMPLETED }
        assertEquals("exec-ui", event.executionId)
        assertEquals("session-ui", event.sessionId)
        assertEquals("ChatViewModel", event.component)
        assertEquals("schema_candidate", event.outcome)
        assertFalse(event.attributes.values.any { it.contains("private input") })
    }

    @Test
    fun uiInteractionKeepsParentAndFieldNamesButNeverFieldValues() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-child", "session-ui", "model", "provider", "test", "input", emptyList())

        recorder.uiInteraction(
            executionId = "exec-child",
            sessionId = "session-ui",
            actionId = "compare",
            sourceMessageId = "message-42",
            parentExecutionId = "exec-parent",
            accepted = true,
            fieldNames = setOf("choice", "privateValue"),
        )

        val event = recorder.events.last { it.component == "GenerativeUiAction" }
        assertEquals("action_accepted", event.outcome)
        assertEquals("exec-parent", event.attributes["parentExecutionId"])
        assertEquals("2", event.attributes["fieldCount"])
        assertTrue(event.attributes.getValue("fieldNames").contains("choice"))
        assertFalse(event.attributes.values.any { it.contains("secret") || it.contains("private input") })
    }

    @Test
    fun genUiLifecycleCarriesStableExecutionIdentityAndDocumentMetadata() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-genui", "session-genui", "model", "provider", "test", "input", emptyList())

        recorder.genUiLifecycle(
            stage = GenUiLifecycleStage.ACTION_REQUESTED,
            executionId = "exec-genui",
            sessionId = "session-genui",
            taskId = "task-1",
            taskRunId = "run-1",
            stepId = "step-1",
            actionId = "approve",
            messageId = 42L,
            genUiDocumentId = "42:genui",
            schemaVersion = 1,
            artifactRefs = listOf("artifact-1"),
        )

        val event = recorder.events.last { it.eventType == UniversalTraceEventType.GENUI_ACTION_REQUESTED }
        assertEquals("task-1", event.taskId)
        assertEquals("run-1", event.runId)
        assertEquals("step-1", event.stepId)
        assertEquals(42L, event.messageId)
        assertEquals("42:genui", event.genUiDocumentId)
        assertEquals(1, event.schemaVersion)
        assertEquals(listOf("artifact-1"), event.artifactRefs)
        assertEquals(TraceFieldClassification.PUBLIC, event.fieldClassifications["taskId"])
    }

    @Test
    fun duplicateGenUiActionCallbackIsIdempotentPerStage() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-genui-duplicate", "session-genui", "model", "provider", "test", "input", emptyList())

        repeat(2) {
            recorder.genUiLifecycle(
                stage = GenUiLifecycleStage.ACTION_REQUESTED,
                executionId = "exec-genui-duplicate",
                sessionId = "session-genui",
                taskId = "task-1",
                taskRunId = "run-1",
                stepId = "step-1",
                actionId = "action-1",
                messageId = 42L,
                genUiDocumentId = "42:genui",
                schemaVersion = 1,
            )
        }

        assertEquals(
            1,
            recorder.events.count { it.eventType == UniversalTraceEventType.GENUI_ACTION_REQUESTED },
        )
    }

    @Test
    fun memoryAndProviderEvidenceStoresCountsAndRedactsFallbackReason() {
        val recorder = UniversalRuntimeTraceRecorder()
        recorder.begin("exec-evidence", "session-evidence", "model", "provider", "test", "input", emptyList())
        recorder.memoryContext("exec-evidence", "session-evidence", "rag", 2, 480, fallback = false)
        recorder.providerResolution(
            executionId = "exec-evidence",
            sessionId = "session-evidence",
            requestedProvider = "google",
            requestedModel = "gemini",
            resolvedProvider = "openai-compatible",
            resolvedModel = "fallback-model",
            fallbackReason = "Bearer secret-token was unavailable",
        )

        val memory = recorder.events.last { it.eventType == UniversalTraceEventType.MEMORY_CONTEXT_RETRIEVED }
        assertEquals("2", memory.attributes["resultCount"])
        assertEquals("480", memory.attributes["chars"])
        val provider = recorder.events.last { it.eventType == UniversalTraceEventType.MODEL_PROVIDER_RESOLVED }
        assertEquals("fallback", provider.outcome)
        assertFalse(provider.attributes.getValue("fallbackReason").contains("secret-token"))
    }

    @Test
    fun toolSchemaHashIsStableAndDoesNotContainDescriptionOrArguments() {
        val tool = ToolSchema(
            name = "safe_read",
            description = "private user content must not be logged",
            parameters = mapOf("query" to ToolSchema.Param("string"))
        )
        val hash = RuntimeTraceRedaction.schemaHash(tool)
        assertEquals(64, hash.length)
        assertFalse(hash.contains("private"))
        assertTrue(RuntimeTraceRedaction.schemaSize(tool) > 0)
    }
}
