package com.airi.assistant.agent.loop

import android.content.Context
import android.content.ContextWrapper
import com.airi.assistant.ai.QueryType
import com.airi.assistant.agent.loop.tool.BuiltinTools
import com.airi.assistant.agent.loop.tool.ToolDispatcher
import com.airi.assistant.agent.loop.tool.ToolSchema
import com.airi.assistant.connector.Connector
import com.airi.assistant.connector.ConnectorAgentAction
import com.airi.assistant.connector.ConnectorMeta
import com.airi.assistant.connector.ConnectorOutput
import com.airi.assistant.connector.ConnectorPermissionLevel
import com.airi.assistant.connector.ConnectorRegistry
import com.airi.assistant.connector.ConnectorRuntimeManager
import com.airi.assistant.connector.ConnectorState
import com.airi.assistant.connector.ConnectorType
import com.airi.assistant.connector.ConnectorInput
import com.airi.assistant.connector.ConnectorToolBridge
import com.airi.assistant.connector.ConnectorAccessProfile
import com.airi.assistant.connector.InMemoryConnectorAccessProfileStore
import com.airi.assistant.core.ExecutionStatusBus
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.UniversalRuntimeTraceRecorder
import com.airi.assistant.core.UniversalTraceEventType
import com.airi.assistant.execution.AgentOrchestrator
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.ExecOrigin
import com.airi.assistant.execution.ExecutionFailure
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.security.AgentSandbox
import com.airi.assistant.security.ExecutionFirewall
import com.airi.assistant.security.ScopedPermissionRegistry
import com.airi.assistant.ui.generative.GenerativeUiAction
import com.airi.assistant.ui.generative.GenerativeUiCompiler
import com.airi.assistant.ui.generative.PendingGenerativeUiActionGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ArrayDeque

/**
 * End-to-end JVM coverage for the real AgentLoop -> ToolDispatcher ->
 * ConnectorToolBridge -> ConnectorRuntimeManager path.
 */
class AgentLoopVerticalIntegrationTest {
    private val testContext: Context = ContextWrapper(null)

    @Test
    fun connectorToolCallReturnsNormalizedResultAndPreservesAllIdentityCoordinates() = runBlocking {
        val connector = RecordingConnector()
        val fixture = fixture(connector)
        val orchestrator = ScriptedOrchestrator(
            "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{}}}",
            "The connector result was received.",
        )
        val result = fixture.loop(orchestrator).run(
            input = "Read the connected source",
            systemPrompt = "You are AIRI.",
            tools = listOf(fixture.readSchema),
            queryType = QueryType.UNKNOWN,
            sessionId = "session-vertical",
            requestedExecutionId = "execution-vertical",
            messageId = "message-vertical",
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
        assertEquals("The connector result was received.", result.finalAnswer)
        assertEquals(listOf("connector_vertical_read"), result.toolsInvoked)
        assertEquals(
            "Connector tool result: " + orchestrator.requests[1].conversationHistory
                .filter { it.kind == "tool_result" }.joinToString { it.content },
            1,
            connector.executeCalls,
        )
        assertEquals("execution-vertical", connector.lastInput?.executionId)
        assertEquals("trace-execution-vertical", connector.lastInput?.traceId)
        assertEquals("session-vertical", connector.lastInput?.sessionId)
        assertEquals("message-vertical", connector.lastInput?.messageId)
        assertTrue(connector.lastInput?.actionId?.startsWith("tool_") == true)
        assertEquals(2, orchestrator.requests.size)
        assertTrue(orchestrator.requests[1].conversationHistory.any { it.kind == "tool_result" })
    }

    @Test
    fun generativeUiControlClickClaimRunsAgentLoopFakeConnectorAndPublishesFinalStatus() = runBlocking {
        ExecutionStatusBus.reset()
        try {
            val connector = RecordingConnector()
            val fixture = fixture(connector)
            val source = "```airi-ui\n" +
                "{\"version\":1,\"blocks\":[{\"type\":\"actions\",\"id\":\"controls\",\"options\":[" +
                "{\"id\":\"read\",\"label\":\"Read\",\"prompt\":\"Read the connected source\"}]}]}\n```"
            requireNotNull(GenerativeUiCompiler.compile(source))
            val clicked = GenerativeUiAction(
                id = "read",
                fields = mapOf("prompt" to "forged text"),
                sourceExecutionId = "execution-genui",
                sourceMessageId = "message-genui",
            )
            val verified = requireNotNull(GenerativeUiCompiler.rebuildAction(source, clicked))
            assertEquals("[AIRI_UI_ACTION:read] prompt=Read the connected source", verified.prompt)

            // This is the renderer callback boundary followed by the same
            // single-use claim used by ChatViewModel before dispatch.
            val gate = PendingGenerativeUiActionGate()
            gate.stage(verified)
            val claimed = requireNotNull(gate.claim(verified.prompt))
            assertEquals(verified, claimed)
            assertTrue(gate.claim(verified.prompt) == null)

            val orchestrator = ScriptedOrchestrator(
                "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{}}}",
                "The connected source was read successfully.",
            )
            val result = fixture.loop(orchestrator).run(
                input = claimed.prompt,
                systemPrompt = "You are AIRI.",
                tools = listOf(fixture.readSchema),
                sessionId = "session-genui",
                requestedExecutionId = "execution-genui",
                messageId = "message-genui",
                onToken = {},
            )

            assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
            assertEquals("The connected source was read successfully.", result.finalAnswer)
            assertEquals(listOf("connector_vertical_read"), result.toolsInvoked)
            assertEquals(1, connector.executeCalls)
            assertEquals("execution-genui", connector.lastInput?.executionId)
            assertEquals("session-genui", connector.lastInput?.sessionId)
            assertEquals("message-genui", connector.lastInput?.messageId)
            assertTrue(connector.lastInput?.actionId?.startsWith("tool_") == true)
            assertTrue(ExecutionStatusBus.traceSnapshot("execution-genui").any {
                it.kind == ExecutionTraceKind.COMPLETED
            })
        } finally {
            ExecutionStatusBus.reset()
        }
    }

    @Test
    fun deterministicBuiltinToolPublishesCompleteTraceLifecycle() = runBlocking {
        ExecutionStatusBus.reset()
        try {
            val orchestrator = ScriptedOrchestrator("The current time was read.")
            val loop = AgentLoop(
                orchestrator = orchestrator,
                dispatcher = ToolDispatcher(),
                appContext = ContextWrapper(null),
                agentSandbox = builtinTestSandbox(),
            )

            val result = loop.run(
                input = "What time is it right now?",
                systemPrompt = "You are AIRI.",
                tools = listOf(com.airi.assistant.agent.loop.tool.BuiltinTools.CURRENT_TIME),
                requestedExecutionId = "execution-native-lifecycle",
                onToken = {},
            )

            assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
            val trace = ExecutionStatusBus.traceSnapshot("execution-native-lifecycle")
            assertTrue(trace.any { it.kind == ExecutionTraceKind.TOOL_REQUESTED })
            assertTrue(trace.any { it.kind == ExecutionTraceKind.TOOL_STARTED })
            assertTrue(trace.any { it.kind == ExecutionTraceKind.TOOL_OUTPUT })
            assertTrue(trace.any { it.kind == ExecutionTraceKind.VERIFICATION_STARTED })
            assertTrue(trace.any { it.kind == ExecutionTraceKind.VERIFICATION_PASSED })
            assertTrue(trace.any { it.kind == ExecutionTraceKind.TOOL_COMPLETED })
            assertEquals(
                1,
                trace.count { it.kind == ExecutionTraceKind.TOOL_COMPLETED && it.actionId == "tool_deterministic_current_time" },
            )
        } finally {
            ExecutionStatusBus.reset()
        }
    }

    @Test
    fun deterministicBuiltinToolFailsClosedWhenSandboxIsMissing() = runBlocking {
        ExecutionStatusBus.reset()
        try {
            val orchestrator = ScriptedOrchestrator("The deterministic tool was blocked safely.")
            val result = AgentLoop(
                orchestrator = orchestrator,
                dispatcher = ToolDispatcher(),
                appContext = ContextWrapper(null),
            ).run(
                input = "What time is it right now?",
                systemPrompt = "You are AIRI.",
                tools = listOf(BuiltinTools.CURRENT_TIME),
                requestedExecutionId = "execution-time-without-sandbox",
                onToken = {},
            )

            assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
            assertTrue(orchestrator.requests.single().conversationHistory.any {
                it.kind == "tool_result" && it.content.contains("Sandbox is required")
            })
            val trace = ExecutionStatusBus.traceSnapshot("execution-time-without-sandbox")
            assertTrue(trace.any { it.kind == ExecutionTraceKind.TOOL_FAILED })
            assertTrue(trace.none { it.kind == ExecutionTraceKind.TOOL_COMPLETED })
        } finally {
            ExecutionStatusBus.reset()
        }
    }

    @Test
    fun invalidArgumentsStopBeforeConnectorRuntimeAndReturnStructuredErrorToNextTurn() = runBlocking {
        val connector = RecordingConnector()
        val fixture = fixture(connector)
        val schema = fixture.readSchema.copy(
            parameters = mapOf(
                "query" to ToolSchema.Param(type = "string", required = true),
            ),
        )
        val orchestrator = ScriptedOrchestrator(
            "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{}}}",
            "I could not call the tool with those arguments.",
        )

        val result = fixture.loop(orchestrator).run(
            input = "Read the source",
            systemPrompt = "You are AIRI.",
            tools = listOf(schema),
            requestedExecutionId = "execution-invalid-verification",
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
        assertEquals(0, connector.executeCalls)
        assertTrue(orchestrator.requests[1].conversationHistory.any {
            it.kind == "tool_result" && it.content.contains("invalid_argument")
        })
        val trace = ExecutionStatusBus.traceSnapshot("execution-invalid-verification")
        assertTrue(trace.any { it.kind == ExecutionTraceKind.VERIFICATION_FAILED })
        assertTrue(trace.none { it.kind == ExecutionTraceKind.TOOL_COMPLETED })
    }

    @Test
    fun unknownToolNeverReachesDispatcherAndIsReturnedAsToolNotFound() = runBlocking {
        val connector = RecordingConnector()
        val fixture = fixture(connector)
        val orchestrator = ScriptedOrchestrator(
            "{\"tool_call\":{\"name\":\"connector_missing_action\",\"args\":{}}}",
            "The requested action is unavailable.",
        )

        val result = fixture.loop(orchestrator).run(
            input = "Use the missing action",
            systemPrompt = "You are AIRI.",
            tools = listOf(fixture.readSchema),
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
        assertEquals(0, connector.executeCalls)
        assertTrue(orchestrator.requests[1].conversationHistory.any {
            it.kind == "tool_result" && it.content.contains("tool_not_found")
        })
    }

    @Test
    fun duplicateReadCallsInOneBatchDispatchOnlyOnce() = runBlocking {
        ExecutionStatusBus.reset()
        try {
            val connector = RecordingConnector()
            val fixture = fixture(connector)
            val orchestrator = ScriptedOrchestrator(
                "{\"tool_calls\":[" +
                    "{\"id\":\"first\",\"name\":\"connector_vertical_read\",\"args\":{}} ," +
                    "{\"id\":\"second\",\"name\":\"connector_vertical_read\",\"args\":{}}]}",
                "Duplicate work was suppressed.",
            )

            val result = fixture.loop(orchestrator).run(
                input = "Read the source once",
                systemPrompt = "You are AIRI.",
                tools = listOf(fixture.readSchema),
                requestedExecutionId = "execution-batch-trace",
                onToken = {},
            )

            assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
            assertEquals(
                "Batch connector tool results: " + orchestrator.requests[1].conversationHistory
                    .filter { it.kind == "tool_result" }.joinToString { it.content },
                1,
                connector.executeCalls,
            )
            assertEquals(2, orchestrator.requests.size)
            assertTrue(orchestrator.requests[1].conversationHistory.count { it.kind == "tool_result" } == 2)
            val batchTrace = ExecutionStatusBus.traceSnapshot("execution-batch-trace")
            val started = batchTrace.filter { it.kind == ExecutionTraceKind.TOOL_STARTED }
            val terminal = batchTrace.filter {
                it.kind == ExecutionTraceKind.TOOL_COMPLETED || it.kind == ExecutionTraceKind.TOOL_FAILED
            }
            assertEquals(setOf("tool_1_batch_1", "tool_1_batch_2"), started.mapNotNull { it.actionId }.toSet())
            assertEquals(2, terminal.size)
            assertEquals(
                setOf(ExecutionTraceKind.TOOL_COMPLETED, ExecutionTraceKind.TOOL_FAILED),
                terminal.map { it.kind }.toSet(),
            )
            assertTrue(started.all { it.parentId == "step_1" })
            assertTrue(terminal.all { it.durationMs != null })
        } finally {
            ExecutionStatusBus.reset()
        }
    }

    @Test
    fun modelCanIssueSequentialToolCallsAcrossTurnsAndSeesEarlierResult() = runBlocking {
        ExecutionStatusBus.reset()
        try {
            val connector = RecordingConnector()
            val fixture = fixture(connector)
            val orchestrator = ScriptedOrchestrator(
                "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{}}}",
                "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{}}}",
                "Both sequential connector results were received.",
            )

            val result = fixture.loop(orchestrator).run(
                input = "Read the connected source twice, one step at a time",
                systemPrompt = "You are AIRI.",
                tools = listOf(fixture.readSchema),
                requestedExecutionId = "execution-sequential-tools",
                onToken = {},
            )

            assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
            assertEquals("Both sequential connector results were received.", result.finalAnswer)
            assertEquals(listOf("connector_vertical_read", "connector_vertical_read"), result.toolsInvoked)
            assertEquals(2, connector.executeCalls)
            assertEquals(3, orchestrator.requests.size)
            assertEquals(1, orchestrator.requests[1].conversationHistory.count { it.kind == "tool_result" })
            assertTrue(orchestrator.requests[1].conversationHistory.any {
                it.kind == "tool_result" && it.content.contains("vertical-result")
            })
            assertEquals(2, orchestrator.requests[2].conversationHistory.count { it.kind == "tool_result" })
            assertTrue(orchestrator.requests[2].conversationHistory
                .filter { it.kind == "tool_result" }
                .all { it.content.contains("vertical-result") })
        } finally {
            ExecutionStatusBus.reset()
        }
    }

    @Test
    fun connectorApprovalIsNormalizedAndRecordedAsWaitingTrace() = runBlocking {
        ExecutionStatusBus.reset()
        try {
            val connector = RecordingConnector().apply {
                output = ConnectorOutput.ApprovalRequired(
                    approvalId = "approval-vertical",
                    taskId = "task-vertical",
                    runId = "run-vertical",
                    stepId = "step-vertical",
                    expiresAtMs = 123L,
                    message = "Approval is required",
                )
            }
            val fixture = fixture(connector)
            val orchestrator = ScriptedOrchestrator(
                "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{}}}",
                "Waiting state was recorded.",
            )
            val runtimeTrace = UniversalRuntimeTraceRecorder()

            val result = fixture.loop(orchestrator, runtimeTrace).run(
                input = "Read the screen with the approval-gated action",
                systemPrompt = "You are AIRI.",
                tools = listOf(fixture.readSchema),
                sessionId = "session-approval",
                requestedExecutionId = "execution-approval",
                onToken = {},
            )

            assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
            assertEquals(
                "Approval connector tool result: " + orchestrator.requests[1].conversationHistory
                    .filter { it.kind == "tool_result" }.joinToString { it.content },
                1,
                connector.executeCalls,
            )
            val approvalTrace = ExecutionStatusBus.traceSnapshot("execution-approval")
            val waiting = approvalTrace.single {
                it.kind == ExecutionTraceKind.WAITING_FOR_APPROVAL && !it.actionId.isNullOrBlank()
            }
            assertEquals("step_1", waiting.parentId)
            assertTrue(approvalTrace.none {
                it.actionId == waiting.actionId &&
                    it.kind in setOf(ExecutionTraceKind.TOOL_COMPLETED, ExecutionTraceKind.TOOL_FAILED)
            })
            assertTrue(runtimeTrace.eventsFor("execution-approval").none {
                it.eventType == UniversalTraceEventType.CONNECTOR_EXECUTION_COMPLETED && it.outcome == "success"
            })
        } finally {
            ExecutionStatusBus.reset()
        }
    }

    @Test
    fun parallelToolCallsFailClosedWhenSandboxIsMissing() = runBlocking {
        val connector = RecordingConnector()
        val fixture = fixture(connector)
        val orchestrator = ScriptedOrchestrator(
            "{\"tool_calls\":[" +
                "{\"id\":\"first\",\"name\":\"connector_vertical_read\",\"args\":{}} ," +
                "{\"id\":\"second\",\"name\":\"connector_vertical_read\",\"args\":{}}]}",
            "The parallel request was blocked safely.",
        )

        val result = fixture.loop(orchestrator, sandbox = null).run(
            input = "Read the source twice",
            systemPrompt = "You are AIRI.",
            tools = listOf(fixture.readSchema),
            requestedExecutionId = "execution-parallel-no-sandbox",
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
        assertEquals(0, connector.executeCalls)
        val toolResults = orchestrator.requests[1].conversationHistory.filter { it.kind == "tool_result" }
        assertEquals(2, toolResults.size)
        assertTrue(toolResults.all { it.content.startsWith("Error [") })
        assertTrue(toolResults.any { it.content.contains("Sandbox is required") })
    }

    @Test
    fun unauthenticatedConnectorIsRejectedBeforeProviderInvocation() = runBlocking {
        val connector = RecordingConnector()
        val fixture = fixture(connector, granted = false)
        val orchestrator = ScriptedOrchestrator(
            "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{}}}",
            "The connector was not authenticated.",
        )

        val result = fixture.loop(orchestrator).run(
            input = "Read the connected source",
            systemPrompt = "You are AIRI.",
            tools = listOf(fixture.readSchema),
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
        assertEquals(0, connector.executeCalls)
        val toolResults = orchestrator.requests[1].conversationHistory.filter { it.kind == "tool_result" }
        assertTrue("Expected permission_denied, got: ${toolResults.map { it.content }}", toolResults.any {
            it.content.contains("permission_denied")
        })
    }

    @Test
    fun cancellationAtModelBoundaryProducesCancelledTerminalState() = runBlocking {
        val fixture = fixture(RecordingConnector())
        val result = fixture.loop(CancellingOrchestrator()).run(
            input = "Answer this request",
            systemPrompt = "You are AIRI.",
            tools = emptyList(),
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.CANCELLED, result.terminalState)
    }

    @Test
    fun cancellationAfterFirstTokenProducesCancelledTerminalStateWithoutSuccess() = runBlocking {
        ExecutionStatusBus.reset()
        try {
            val fixture = fixture(RecordingConnector())
            val result = fixture.loop(TokenThenCancellingOrchestrator()).run(
                input = "Read my GitHub repositories",
                systemPrompt = "You are AIRI.",
                tools = listOf(fixture.readSchema),
                requestedExecutionId = "execution-cancel-after-token",
                onToken = {},
            )

            assertEquals(AgentLoop.TerminalState.CANCELLED, result.terminalState)
            assertTrue(result.finalAnswer.isBlank())
            assertEquals(
                ExecutionTraceKind.CANCELLED,
                ExecutionStatusBus.traceSnapshot("execution-cancel-after-token").last().kind,
            )
        } finally {
            ExecutionStatusBus.reset()
        }
    }

    @Test
    fun cancellationDuringConnectorExecutionDoesNotPublishSuccessOrCompleteTool() = runBlocking {
        val connector = RecordingConnector().apply { cancelOnExecute = true }
        val fixture = fixture(connector)
        val orchestrator = ScriptedOrchestrator(
            "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{}}}",
        )

        val result = fixture.loop(orchestrator).run(
            input = "Read the connected source",
            systemPrompt = "You are AIRI.",
            tools = listOf(fixture.readSchema),
            requestedExecutionId = "execution-cancel-during-tool",
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.CANCELLED, result.terminalState)
        val trace = ExecutionStatusBus.traceSnapshot("execution-cancel-during-tool")
        assertTrue(trace.any { it.kind == ExecutionTraceKind.TOOL_CANCELLED })
        assertTrue(trace.none { it.kind == ExecutionTraceKind.TOOL_COMPLETED })
        ExecutionStatusBus.reset()
    }

    @Test
    fun malformedToolCallIsRepairedBeforeConnectorExecution() = runBlocking {
        val connector = RecordingConnector()
        val fixture = fixture(connector)
        val orchestrator = ScriptedOrchestrator(
            "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{",
            "{\"tool_call\":{\"name\":\"connector_vertical_read\",\"args\":{}}}",
            "The repaired connector call completed.",
        )

        val result = fixture.loop(orchestrator).run(
            input = "Read the connected source",
            systemPrompt = "You are AIRI.",
            tools = listOf(fixture.readSchema),
            requestedExecutionId = "execution-malformed-repair",
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
        assertEquals("The repaired connector call completed.", result.finalAnswer)
        assertEquals(1, connector.executeCalls)
        assertTrue(orchestrator.requests.size >= 3)
        ExecutionStatusBus.reset()
    }

    @Test
    fun successfulContinuationIsConsumedAsResultAndNeverRequestsASecondDispatch() {
        val completed = continuationOutcomeAsToolResult(
            AgentLoop.ConfirmationOutcome(
                decision = AgentLoop.ConfirmationDecision.APPROVED,
                toolResult = "already executed",
                toolSucceeded = true,
            ),
            toolName = "terminal_execute",
            untrusted = true,
        )
        assertTrue(completed is ToolDispatcher.ToolResult.Success)
        assertTrue((completed as ToolDispatcher.ToolResult.Success).evidence.untrusted)
        assertEquals("already executed", completed.output)
        assertEquals(null, continuationOutcomeAsToolResult(
            AgentLoop.ConfirmationOutcome(AgentLoop.ConfirmationDecision.APPROVED),
            "terminal_execute",
        ))
    }

    @Test
    fun artifactToolFailureIsTypedAndDoesNotCallSelfHealingOrSynthesis() = runBlocking {
        val fixture = fixture(RecordingConnector(), artifactWriteGranted = true)
        val orchestrator = ScriptedOrchestrator(
            "{\"tool_call\":{\"name\":\"generate_image_from_prompt\",\"args\":{\"prompt\":\"a blue flower\"}}}",
            "This synthesis response must never be requested.",
        )
        val sessionId = "session-artifact-failure"
        val result = fixture.loop(orchestrator).run(
            input = "Generate an image of a blue flower",
            systemPrompt = "You are AIRI.",
            tools = listOf(BuiltinTools.GENERATE_IMAGE_FROM_PROMPT),
            sessionId = sessionId,
            requestedExecutionId = "execution-artifact-failure",
            messageId = "message-artifact-failure",
            requiredToolNames = setOf("generate_image_from_prompt"),
            executionContextFactory = AgentLoopExecutionContextFactory { toolName ->
                AgentLoopExecutionContext(
                    taskId = "task-artifact-test",
                    missionId = "mission-artifact-test",
                    projectId = null,
                    runId = "run-artifact-test",
                    stepId = toolName,
                    agentId = AgentLoopExecutionContext.AGENT_LOOP_PRINCIPAL,
                    sourceSessionId = sessionId,
                )
            },
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.FAILURE, result.terminalState)
        assertEquals(1, orchestrator.requests.size)
        assertEquals(ExecutionFailure.Type.ARTIFACT_FAILED, result.executionFailure?.type)
        assertEquals("generate_image_from_prompt", result.executionFailure?.toolName)
        assertEquals(ExecutionFailure.SideEffectState.UNKNOWN, result.executionFailure?.sideEffectState)
        assertEquals(ExecutionFailure.RecoveryAction.VERIFY_BEFORE_RETRY, result.executionFailure?.recoveryAction)
        assertEquals(1, result.toolFailures.size)
        assertEquals("generate_image_from_prompt", result.toolFailures.single().toolName)
        assertEquals(result.executionFailure?.toolCode, result.toolFailures.single().code)
    }

    @Test
    fun timeoutBeforeFirstTokenReturnsTypedTerminalFailureWithoutSuccess() = runBlocking {
        val orchestrator = SilentSlowOrchestrator()
        val loop = AgentLoop(
            orchestrator = orchestrator,
            dispatcher = builtinTestDispatcher(),
            appContext = testContext,
            timeoutMs = 50L,
        )
        var visibleTokens = 0

        val result = loop.run(
            input = "Answer without delay",
            systemPrompt = "You are AIRI.",
            tools = emptyList(),
            requestedExecutionId = "execution-first-token-timeout",
            onToken = { visibleTokens++ },
        )

        assertEquals(AgentLoop.TerminalState.TIMEOUT, result.terminalState)
        assertEquals(ExecutionFailure.Type.AGENT_TIMEOUT, result.executionFailure?.type)
        assertEquals("timeout_before_first_token", result.executionFailure?.code)
        assertEquals(false, result.executionFailure?.partialOutputExists)
        assertEquals(0, visibleTokens)
        assertEquals(1, orchestrator.calls)
    }

    private fun fixture(
        connector: RecordingConnector,
        granted: Boolean = true,
        artifactWriteGranted: Boolean = false,
    ): Fixture {
        val registry = ConnectorRegistry().apply { register(connector) }
        val profiles = InMemoryConnectorAccessProfileStore().apply {
            if (granted) set("vertical", ConnectorAccessProfile.READ_ONLY)
        }
        val bridge = ConnectorToolBridge(registry, ConnectorRuntimeManager(registry, profiles), profiles)
        val permissions = ScopedPermissionRegistry().apply {
            grant("agent_loop", ScopedPermissionRegistry.AgentPermission.CALL_CONNECTOR_API)
            if (artifactWriteGranted) grant("agent_loop", ScopedPermissionRegistry.AgentPermission.WRITE_FILES)
        }
        val firewall = ExecutionFirewall(permissions)
        return Fixture(
            dispatcher = ToolDispatcher(connectorToolBridge = bridge),
            readSchema = bridge.asToolSchemas().singleOrNull()
                ?: ToolSchema("connector_vertical_read", "Read vertical fixture"),
            sandbox = AgentSandbox(firewall, permissions),
        )
    }

    private fun builtinTestSandbox(): AgentSandbox {
        val permissions = ScopedPermissionRegistry().apply {
            grant("agent_loop", ScopedPermissionRegistry.AgentPermission.READ_DEVICE_INFO)
        }
        return AgentSandbox(ExecutionFirewall(permissions), permissions)
    }

    private data class Fixture(
        val dispatcher: ToolDispatcher,
        val readSchema: ToolSchema,
        val sandbox: AgentSandbox,
    ) {
        fun loop(
            orchestrator: AgentOrchestrator,
            runtimeTrace: UniversalRuntimeTraceRecorder? = null,
            sandbox: AgentSandbox? = this.sandbox,
        ) = AgentLoop(
            orchestrator = orchestrator,
            dispatcher = dispatcher,
            appContext = ContextWrapper(null),
            agentSandbox = sandbox,
            runtimeTrace = runtimeTrace,
        )
    }

    private class ScriptedOrchestrator(vararg responses: String) : AgentOrchestrator {
        private val responses = ArrayDeque(responses.toList())
        val requests = mutableListOf<ExecutionRequest>()

        override suspend fun executeStream(
            request: ExecutionRequest,
            context: Context,
            onToken: suspend (String) -> Unit,
            onComplete: suspend (String, Long, ExecOrigin, CompletionMetadata) -> Unit,
            onError: suspend (String, ExecOrigin) -> Unit,
        ) {
            requests += request
            onComplete(responses.removeFirst(), 1L, ExecOrigin.LOCAL, CompletionMetadata())
        }
    }

    private class CancellingOrchestrator : AgentOrchestrator {
        override suspend fun executeStream(
            request: ExecutionRequest,
            context: Context,
            onToken: suspend (String) -> Unit,
            onComplete: suspend (String, Long, ExecOrigin, CompletionMetadata) -> Unit,
            onError: suspend (String, ExecOrigin) -> Unit,
        ) {
            throw CancellationException("test cancellation")
        }
    }

    private class TokenThenCancellingOrchestrator : AgentOrchestrator {
        override suspend fun executeStream(
            request: ExecutionRequest,
            context: Context,
            onToken: suspend (String) -> Unit,
            onComplete: suspend (String, Long, ExecOrigin, CompletionMetadata) -> Unit,
            onError: suspend (String, ExecOrigin) -> Unit,
        ) {
            onToken("partial")
            throw CancellationException("cancel after first token")
        }
    }

    private class SilentSlowOrchestrator : AgentOrchestrator {
        var calls = 0

        override suspend fun executeStream(
            request: ExecutionRequest,
            context: Context,
            onToken: suspend (String) -> Unit,
            onComplete: suspend (String, Long, ExecOrigin, CompletionMetadata) -> Unit,
            onError: suspend (String, ExecOrigin) -> Unit,
        ) {
            calls++
            delay(300L)
            onComplete("Too late", 300L, ExecOrigin.LOCAL, CompletionMetadata())
        }
    }

    private class RecordingConnector : Connector {
        override val id = "vertical"
        override val name = "Vertical fixture"
        override val description = "Vertical integration fixture"
        override val type = ConnectorType.APP
        private val state = MutableStateFlow(ConnectorState(connected = true, healthy = true))
        var executeCalls = 0
        var lastInput: ConnectorInput? = null
        var cancelOnExecute = false
        var output: ConnectorOutput = ConnectorOutput.Success("vertical-result")

        override fun meta() = ConnectorMeta(id, name, description, type)
        override fun state() = state
        override suspend fun connect() = state.value
        override suspend fun disconnect() { state.value = ConnectorState(false, false) }
        override fun agentActions() = listOf(
            ConnectorAgentAction("read", "Read vertical fixture", ConnectorPermissionLevel.READ),
        )
        override suspend fun execute(input: ConnectorInput): ConnectorOutput {
            executeCalls++
            lastInput = input
            if (cancelOnExecute) throw CancellationException("connector cancelled")
            return output
        }
    }
}
