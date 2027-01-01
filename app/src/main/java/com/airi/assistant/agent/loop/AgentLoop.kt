package com.airi.assistant.agent.loop

import android.content.Context
import com.airi.assistant.domain.logging.LoggingService
import com.airi.assistant.ai.agent.SelfHealingExecutor
import com.airi.assistant.agent.calendar.CalendarCreateRuntime
import com.airi.assistant.agent.loop.tool.AgentLoopSideEffectPolicy
import com.airi.assistant.agent.loop.tool.ToolErrorCodes
import com.airi.assistant.agent.loop.tool.ToolDispatcher
import com.airi.assistant.agent.loop.tool.ToolSchema
import com.airi.assistant.agent.loop.tool.ToolSpecAdapter
import com.airi.assistant.agent.loop.tool.ToolResultVerifier
import com.airi.assistant.agent.loop.tool.toCapabilityExecutionResult
import com.airi.assistant.accessibility.security.AccessibilityPolicyGuard
import com.airi.assistant.ai.OutputBudgetPolicy
import com.airi.assistant.ai.QueryType
import com.airi.assistant.agent.request.RequestPlan
import com.airi.assistant.ai.ResponseDepth
import com.airi.assistant.ai.ResponseDepthPolicy
import com.airi.assistant.ai.ResponseOptimizer
import com.airi.assistant.ai.context.ContextBudget
import com.airi.assistant.core.ExecutionStatusBus
import com.airi.assistant.core.UniversalRuntimeTraceRecorder
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.CompletionReason
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.AgentPromptTokenEstimator
import com.airi.assistant.execution.ExecutionIdentity
import com.airi.assistant.execution.ChatExecutionIdentityContract
import com.airi.assistant.execution.ConversationRequestPolicy
import com.airi.assistant.execution.ToolCallFingerprint
import com.airi.assistant.execution.ToolCallLedger
import com.airi.assistant.execution.stableArgumentsHash
import com.airi.assistant.execution.ExecOrigin
import com.airi.assistant.execution.CancellationToken
import com.airi.assistant.execution.ExecutionFailure
import com.airi.assistant.execution.ExecutionFailureException
import com.airi.assistant.execution.AgentOrchestrator
import com.airi.assistant.domain.tool.StrictArgumentValidator
import com.airi.assistant.domain.execution.TerminalOutcomeAdapter
import com.airi.assistant.domain.execution.TerminalStatus
import com.airi.assistant.agent.durable.BudgetPauseReason
import com.airi.assistant.agent.durable.ExecutionBudget
import com.airi.assistant.agent.durable.ExecutionBudgetTracker
import com.airi.assistant.agent.durable.ExecutionClock
import com.airi.assistant.agent.durable.ExecutionUsage
import com.airi.assistant.agent.durable.SystemExecutionClock
import com.airi.assistant.agent.durable.InferencePhase
import com.airi.assistant.agent.durable.ProgressWatchdog
import com.airi.assistant.ui.viewmodel.AgentState
import com.airi.assistant.ui.viewmodel.ExecutionStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.UUID
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/** Maps a durable continuation outcome to its already-executed tool result. Null means no effect was executed. */
internal fun continuationOutcomeAsToolResult(
    outcome: AgentLoop.ConfirmationOutcome,
    toolName: String,
    untrusted: Boolean = false,
): ToolDispatcher.ToolResult? = when (outcome.toolSucceeded) {
    true -> ToolDispatcher.ToolResult.Success(
        output = outcome.toolResult ?: "Approved action completed through its durable continuation.",
        evidence = ToolDispatcher.ToolResult.Evidence(
            kind = if (toolName == "terminal_execute") ToolDispatcher.ToolResult.Evidence.Kind.TERMINAL
                else ToolDispatcher.ToolResult.Evidence.Kind.FILE_DIFF,
            untrusted = untrusted,
            semanticVerified = true,
            semanticReference = toolName,
        ),
    )
    false -> ToolDispatcher.ToolResult.Error(
        outcome.toolResult ?: "Approved continuation failed safely.",
        code = outcome.errorCode ?: ToolErrorCodes.EXECUTION_FAILED,
    )
    null -> null
}

/**
 * AgentLoop — the real iterative LLM tool-calling loop.
 *
 * Architecture:
 *   1. Build system prompt with tool schemas injected.
 *   2. Call LLM via HybridOrchestrator (single inference entry point).
 *   3. Parse response: is it a tool_call JSON block or a final answer?
 *   4. If tool_call → ToolDispatcher.execute() → append result → go to 2.
 *   5. If final answer → done.
 *   6. Budget limits (maxSteps, timeoutMs) prevent infinite loops.
 *
 * The LLM is the planner. No regex. No pre-planned 20-step lists.
 * Every action is decided after observing the result of the previous one.
 *
 * SPRINT 1: [contextBudgetProvider] replaces the hardcoded 8_192 token threshold
 * for long-context routing. The threshold now scales with the loaded model:
 *   1536-token model  → routes cloud when prompt > 768  tokens
 *   8192-token model  → routes cloud when prompt > 4096 tokens
 *   32K-token model   → routes cloud when prompt > 16K  tokens
 *
 * Default is [ContextBudget.UNLOADED] (1536-token budget) so existing callers
 * that don't pass a provider behave conservatively rather than breaking.
 */
class AgentLoop(
    private val orchestrator:          AgentOrchestrator,
    private val dispatcher:            ToolDispatcher,
    private val appContext:            Context,
    private val contextBudgetProvider: () -> ContextBudget = { ContextBudget.UNLOADED },
    /**
     * Sandbox wrapper for tool execution. It remains nullable for legacy test
     * construction, but sensitive terminal/filesystem/read paths fail closed
     * when it is absent; they never fall back to direct dispatch.
     */
    private val agentSandbox: com.airi.assistant.security.AgentSandbox? = null,
    /** Builds per-invocation skill capabilities from the active sandbox context. */
    private val skillRuntimeBridgeProvider: ((com.airi.assistant.security.AgentSandbox.SandboxContext) -> com.airi.assistant.ai.skills.SkillRuntimeBridge?)? = null,
    /** Typed local proposal runtime; only calendar creation is eligible today. */
    private val calendarCreateRuntime: CalendarCreateRuntime? = null,
    /** PHASE 0 diagnostics; null keeps existing callers behaviorally unchanged. */
    private val runtimeTrace: UniversalRuntimeTraceRecorder? = null,
    /** Generic runtime capability provider; it is diagnostic-only and connector-agnostic. */
    private val capabilitySnapshotProvider: () -> List<com.airi.assistant.core.CapabilitySnapshotEntry> = { emptyList() },
    private val timeoutMs: Long = TIMEOUT_MS,
    executionBudget: ExecutionBudget = ExecutionBudget(),
    executionUsage: ExecutionUsage = ExecutionUsage(),
    private val executionClock: ExecutionClock = SystemExecutionClock,
    /** User persona settings (audit 3.1); null keeps the fixed 0.3 decision temperature. */
    private val generationSettingsProvider: () -> com.airi.assistant.domain.prompt.GenerationSettings.Snapshot? = { null },
) {
    // Reserve one decision inside the hard run ceiling for a final, tool-free
    // synthesis after the tool-cycle limit is reached. It remains budgeted.
    private val maxDecisionCycles = executionBudget.decisionCycles
        .coerceAtMost(executionBudget.hardDecisionCycleCeiling - 1)
    private val budgetTracker = ExecutionBudgetTracker(
        executionBudget.copy(decisionCycles = maxDecisionCycles + 1), executionClock, executionUsage,
    )
    // The configurable execution budget is the source of truth for model
    // decision cycles; tools are accounted for separately by the tracker.
    companion object {
        private const val TAG              = "AIRI_AgentLoop"
        // Timeout increased from 60s to 120s. Agent loops with tool calls
        // (file ops, web search, code execution) can easily exceed 60s on
        // local inference, especially with retries and multi-step reasoning.
        //
        // Report 1 / stage 8: this is now a *stall* timeout, not a wall-clock
        // limit on the whole answer. It is measured from the last sign of
        // progress (a streamed token, or a finished tool call), so a long but
        // healthy answer is no longer cut at 120s. Time to the first token is
        // allowed twice this long because on-device prefill is slow.
        private const val TIMEOUT_MS       = 120_000L
        // Doubled before the first token: 330s, above the Gemini tool read timeout (300s).
        private const val SILENT_TOOL_CALL_STALL_MS = 165_000L
        /** Absolute ceiling for one request, however much progress it makes. */
        private const val HARD_CAP_MS      = 15 * 60_000L
        private const val MAX_PLATFORM_SNAPSHOT_CHARS = 12_000
        /**
         * : Stable principal registered in [ScopedPermissionRegistry] for the
         * agent loop's tool-dispatch sandbox context. All tool calls on behalf of
         * the user-facing loop share this identity — permissions are granted to
         * "agent_loop" via [ServiceLocator.agentSandbox] setup, not per-tool.
         */
        const val SANDBOX_AGENT_ID = "agent_loop"
        private val NATIVE_DEVICE_RUNTIME_TOOLS = setOf("open_app", "prepare_message", "calendar_create")

        // Small, easily undone actions on the user's own device: no dialog, unless this
        // request has already read web or connector content.
        private val NO_PROMPT_DEVICE_TOOLS = setOf("flashlight", "set_alarm", "create_note")

        // Sentinel that tells the LLM how to emit tool calls.
        // Kept as a string constant so it appears verbatim in every prompt.
        private const val TOOL_CALL_INSTRUCTION = """
When you need to use a tool, respond ONLY with this exact JSON (no markdown, no prose):
{"tool_call":{"name":"<tool_name>","args":{"<param>":"<value>"}}}
When independent tools are required in the same step, use one ordered envelope:
{"tool_calls":[{"id":"call-1","name":"<tool_name>","args":{}},{"id":"call-2","name":"<tool_name>","args":{}}]}

When you have a complete answer for the user, respond normally in plain text.
Do not mix tool_call JSON with prose in the same message.
To talk to the user while working, put it inside args, never outside the JSON:
- "step_label": on every call, a few words saying the purpose of this call (not the tool name).
- "step_note": when you start, and whenever a result changes what you do next, one or two
  sentences: what you found and what you will do now. Omit it for routine calls.
Write both in the user's language. Never state a result you have not received.
When you finish, your answer says what was done, what was found and what remains.
When a tool is present in the tool list, use it to verify the capability before
claiming that the capability is unavailable. Only report it as unavailable after
the tool returns an actual error.
"""
    }

    private fun ToolSchema.Param.toExecutionParameter(name: String): ExecutionRequest.ToolParameter =
        ExecutionRequest.ToolParameter(
            name = name,
            type = type,
            description = description,
            required = required,
            enumValues = allowedValues.toList(),
            items = items?.toExecutionParameter(name = "item"),
            properties = properties.map { (propertyName, property) ->
                property.toExecutionParameter(propertyName)
            },
        )

    data class LoopResult(
        val finalAnswer:  String,
        val stepsUsed:    Int,
        val toolsInvoked: List<String>,
        val terminalState: TerminalState = TerminalState.SUCCESS,
        val failureMessage: String? = null,
        /** Stable machine code for diagnostics; never derived from localized prose. */
        val failureCode: String? = null,
        /** Safe exception identity and bounded message; stack trace remains in Logcat only. */
        val failureCause: String? = null,
        val completionMetadata: CompletionMetadata = CompletionMetadata(),
        val executionFailure: ExecutionFailure? = null,
        val toolFailures: List<ToolFailureDetails> = emptyList(),
    )

    data class ToolFailureDetails(
        val toolName: String,
        val code: String,
        val retryable: Boolean,
        val provenance: String,
        val sideEffectState: ExecutionFailure.SideEffectState,
        val recoveryAction: ExecutionFailure.RecoveryAction,
    )

    enum class TerminalState { SUCCESS, FAILURE, TIMEOUT, CANCELLED, NO_RESPONSE, PAUSED_BUDGET }

    data class ConfirmationRequest(
        val action: String,
        val details: String,
        val executionId: String = "",
        val actionId: String = "",
        val taskId: String = "",
        val runId: String = "",
        val stepId: String = "",
        val kind: com.airi.assistant.agent.loop.tool.ApprovalKind = com.airi.assistant.agent.loop.tool.ApprovalKind.CONNECTOR,
        /** Exact bounded action identity and arguments; device payloads are encrypted before persistence. */
        val toolName: String? = null,
        val arguments: Map<String, String> = emptyMap(),
    )

    enum class ConfirmationDecision { APPROVED, DENIED, TIMED_OUT, UNAVAILABLE, EXPIRED, FAILED }

    /** Result of a consent flow. A durable device handoff returns its execution result so AgentLoop does not replay it. */
    data class ConfirmationOutcome(
        val decision: ConfirmationDecision,
        val toolResult: String? = null,
        val toolSucceeded: Boolean? = null,
        val errorCode: String? = null,
    )

    private class BudgetPauseException(val reason: BudgetPauseReason) :
        CancellationException("Execution budget paused: $reason")

    /** Raised inside a model call that produced no progress for too long. */
    private class StallTimeoutException(
        stallMs: Long,
        val partialOutputExists: Boolean,
    ) : CancellationException("No progress for ${stallMs}ms")

    /**
     * Run the agent loop for a user [input].
     *
     * @param input          Raw user message.
     * @param systemPrompt   Base system prompt (persona, memory, etc.) — tool schemas appended.
     * @param tools          Tools available for this session. If empty, runs single-turn LLM.
     * @param queryType      Classified intent from [QueryClassifier], forwarded into every
     *                       [ExecutionRequest] so [OpenRouterAdapter.selectModel] can apply
     *                       task-based model routing (ANALYTICAL → DeepSeek R1, etc.).
     * @param onToken        Called with each streaming token (for live UI updates).
     * @param onStepComplete Called after each completed tool step. A non-null String may replace
     *                       the model-visible result for legacy presentation-only workflows.
     * @param onApprovalRequested Receives typed consent requests and returns a structured outcome;
     *                       no display string is interpreted as authorization.
     */
    suspend fun run(
        input:          String,
        systemPrompt:   String,
        tools:          List<ToolSchema>,
        queryType:     QueryType              = QueryType.UNKNOWN,
        modelId:      String              = "",
        providerId:   String              = "",
        sessionId:      String                 = "",
        priorConversation: List<ExecutionRequest.ConversationTurn> = emptyList(),
        visionParts:    List<com.airi.assistant.execution.ExecutionRequest.ImagePart> = emptyList(),
        attachmentParts: List<com.airi.assistant.execution.ExecutionRequest.InlineDataPart> = emptyList(),
        attachmentTrace: com.airi.assistant.execution.AttachmentDeliveryTrace? = null,
        onToken:        suspend (String) -> Unit,
        onStepComplete: suspend (StepEvent) -> String? = { null },
        onApprovalRequested: suspend (ConfirmationRequest) -> ConfirmationOutcome = { ConfirmationOutcome(ConfirmationDecision.DENIED) },
        executionContextFactory: AgentLoopExecutionContextFactory? = null,
        /** Request-scoped capability state produced by the canonical runtime catalog. */
        runtimeCapabilities: List<com.airi.assistant.core.CapabilitySnapshotEntry> = emptyList(),
        /** A model turn is about to stream through [onToken]. */
        onModelTurnStarted: suspend () -> Unit = {},
        /** That turn asked for tools: its text was narration for the activity panel, not the reply. */
        onToolTurn: suspend () -> Unit = {},
        /** Redacted platform snapshot rendered into every agent-turn system prompt. */
        platformCapabilitySnapshot: String = "",
        /** Stable caller-owned identity used to join agent, runtime, and UI traces. */
        requestedExecutionId: String? = null,
        /** Optional message coordinate used by connector and artifact runtimes. */
        messageId: String = "",
        /** When enabled, a plan-only first turn must be followed by an execution turn. */
        planMode: Boolean = false,
        /**
         * Code tasks: force a tool call on the first model turn so the program is written with
         * write_file instead of being pasted as chat text. Only honoured when write_file is in
         * the admitted tool list; later turns return to AUTO so the model can give its summary.
         */
        requireToolOnFirstStep: Boolean = false,
        /** Tools the request cannot work without; same list ChatViewModel used for its budget selection. */
        requiredToolNames: Set<String>? = null,
        /** Canonical request decision produced once at the request boundary. */
        requestPlan: RequestPlan? = null,
        /** Explicit cooperative cancellation shared with adapters and tools. */
        cancellationToken: CancellationToken = CancellationToken(),
        /**
         * Durable task that owns this execution, forwarded to ExecutionStatusBus so trace events carry
         * the task identity. Null for executions without a task; never derived from [requestedExecutionId].
         */
        durableTaskId: String? = null,
        /** Run of [durableTaskId] (DurableTask.currentRunId). Only meaningful together with [durableTaskId]. */
        durableTaskRunId: String? = null,
    ): LoopResult {
        val startMs      = executionClock.nowMs()
        coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { cancellationToken.cancel() }
        val requestMode = requestPlan?.requestMode
            ?: com.airi.assistant.agent.request.AgentRequestPlanner.RequestMode.STANDARD
        val promptReviewOnly = !com.airi.assistant.agent.request.RequestExecutionPolicy
            .allowsToolDispatch(requestMode)
        val effectivePlanMode = com.airi.assistant.agent.request.RequestExecutionPolicy
            .planModeEnabled(requestMode, planMode)
        val effectiveRequireToolOnFirstStep = requireToolOnFirstStep && !promptReviewOnly
        // Last sign of progress; see TIMEOUT_MS. Streaming tokens and finished tool calls bump it.
        val progressMs   = AtomicLong(startMs)
        val toolPromptBudget = com.airi.assistant.ai.prompt.budget.ContributorBudgetPolicy
            .toolCharsCapFor(providerId, contextBudgetProvider().availableForContent)
        // Report ب-2: one shared pipeline (also used by ChatViewModel) with the same inputs,
        // including the code-task flag and the required-tool list the loop used to ignore.
        val canonicalRequiredTools = requestPlan?.requiredTools ?: requiredToolNames
        val explicitMemorySaveRequested = !promptReviewOnly && com.airi.assistant.ai.CapabilityIntentDetector.detect(input)
            .requires(com.airi.assistant.ai.CapabilityIntentDetector.Capability.MEMORY_WRITE)
        val explicitRequestToolNames = if (explicitMemorySaveRequested) {
            setOf(ToolSchema.MEMORY_SAVE_TOOL_NAME)
        } else emptySet()
        // A bare confirmation ("yes", "نعم") continues the previous GenUI request, so the recent
        // user turns are part of the intent decision.
        val priorUserInputsForGenUi = priorConversation
            .filter { it.role.equals("user", ignoreCase = true) }
            .takeLast(4)
            .map { it.content }
        val generativeUiRequested = com.airi.assistant.agent.request.RequestExecutionPolicy.generativeUiEnabled(
            requestMode,
            com.airi.assistant.product.GenerativeUiIntent.suggestsStructuredOutput(input, priorUserInputsForGenUi),
        )
        // render_ui is an optional presentation tool: it is kept visible under the prompt budget
        // when it is on offer, but its absence must never fail an otherwise answerable request.
        val genUiToolOffered = generativeUiRequested && tools.any { it.name == "render_ui" }
        val canonicalCodeTask = !promptReviewOnly &&
            (requestPlan?.kind == RequestPlan.Kind.CODE_TASK || effectiveRequireToolOnFirstStep)
        val effectiveRequiredTools = if (promptReviewOnly) emptySet() else (canonicalRequiredTools.orEmpty() +
            (if (genUiToolOffered) setOf("render_ui") else emptySet()) +
            (if (canonicalCodeTask) setOf("write_file") else emptySet()))
            .takeIf { it.isNotEmpty() }
        val toolExposure = com.airi.assistant.agent.loop.tool.ToolExposurePipeline.resolve(
            candidates = com.airi.assistant.agent.request.RequestExecutionPolicy.toolsForDispatch(requestMode, tools),
            queryType = if (promptReviewOnly) com.airi.assistant.ai.QueryType.SIMPLE else queryType,
            modelId = modelId,
            providerId = providerId,
            codeTask = canonicalCodeTask,
            promptBudgetChars = toolPromptBudget,
            requiredToolNames = effectiveRequiredTools,
            admission = { permitted ->
                AgentLoopToolAdmission.filter(
                    tools = permitted,
                    hasExecutionContext = executionContextFactory != null,
                    hasCalendarRuntime = calendarCreateRuntime != null,
                    terminalEnabled = com.airi.assistant.agent.sandbox.SandboxIsolationPolicy
                        .mayExecuteShell(isDebugBuild = com.airi.assistant.BuildConfig.DEBUG),
                    explicitlyRequestedToolNames = explicitRequestToolNames,
                )
            },
        )
        val permissionProfile = toolExposure.profile
        val permissionFilteredTools = toolExposure.permitted
        val toolSelection = toolExposure.selection
        // Schemas omitted by the context budget are not dispatcher-eligible.
        val effectiveTools = toolSelection.tools
        if (toolSelection.omittedToolNames.isNotEmpty()) {
            LoggingService.warn(
                TAG,
                "TOOL_BLOCK_TRIMMED kept=${effectiveTools.map { it.name }} omitted=${toolSelection.omittedToolNames} budgetChars=$toolPromptBudget"
            )
        }
        val requiredTools = buildSet {
            addAll(effectiveRequiredTools.orEmpty() - "render_ui")
            if (canonicalCodeTask && tools.any { it.name == "write_file" }) add("write_file")
        }
        val missingRequiredTools = requiredTools.filterNot { required ->
            effectiveTools.any { it.name == required }
        }
        val unavailableNotice: String? = if (missingRequiredTools.isNotEmpty()) {
            val diagnostics = missingRequiredTools.map { toolName ->
                val registered = tools.any { it.name == toolName }
                val ready = permissionFilteredTools.any { it.name == toolName }
                val omitted = toolSelection.requiredButOmittedToolNames.contains(toolName)
                val durableContextMissing = toolName in AgentLoopTaskRuntime.DURABLE_TOOLS &&
                    executionContextFactory == null
                com.airi.assistant.agent.loop.tool.ToolAdmissionDiagnostic(
                    toolName = toolName,
                    registered = registered,
                    ready = ready,
                    exposed = false,
                    blockedReason = when {
                        !registered -> "required tool is not registered"
                        omitted -> "$toolName was omitted by the context budget"
                        durableContextMissing -> "durable execution context is not available"
                        !ready -> "tool was not admitted by runtime or permission policy"
                        else -> "tool was not selected for this execution"
                    },
                    nextAction = when {
                        !registered -> "enable_${toolName}_capability"
                        omitted -> "shorten_request_or_use_larger_context"
                        durableContextMissing -> "start_durable_execution_context"
                        !ready -> "review_runtime_admission"
                        else -> "review_request_admission"
                    },
                )
            }
            val arabic = input.any { it in '\u0600'..'\u06FF' }
            val diagnostic = diagnostics.joinToString("\n") { it.machineLine() }
            val userDiagnostic = diagnostics.joinToString("\n") { it.userSafeLine(arabic) }
            LoggingService.warn(
                TAG,
                "REQUIRED_TOOL_ADMISSION_FAILED tools=${missingRequiredTools.joinToString(",")} diagnostics=$diagnostic",
            )
            if (arabic) {
                "تنبيه: أداة مطلوبة غير متاحة في هذه الجلسة، لذا لم يُنفَّذ الإجراء الذي يعتمد عليها.\n$userDiagnostic"
            } else {
                "Note: a required tool is not available in this session, so the action that depends on it was not performed.\n$userDiagnostic"
            }
        } else if (requestPlan?.unfulfillable != null &&
            requestPlan.capabilities.any { it.name.startsWith("CONNECTOR_") } &&
            effectiveTools.none { it.name.startsWith("connector_") }
        ) {
            if (input.any { it in '\u0600'..'\u06FF' }) {
                "تنبيه: الموصل أو القدرة المطلوبة غير متصلة، لذا لم يُنفَّذ الإجراء. فعّلها من شاشة التكاملات ثم أعد المحاولة."
            } else {
                "Note: the required connector or capability is not connected, so the action was not performed. Enable it in Integrations and try again."
            }
        } else null
        val toolsInvoked = mutableListOf<String>()
        val toolsSucceeded = mutableListOf<String>()
        val toolFailures = mutableListOf<ToolFailureDetails>()
        var partialResponseDelivered = false
        // Code tasks only: verifies that a file was saved and passed the syntax check before a
        // plain-text reply is accepted as the final answer.
        val codeGate = if (canonicalCodeTask && effectiveTools.any { it.name == "write_file" }) {
            // PLAN phase: the user's named requirements are extracted once and recorded; the gate
            // later asks for evidence of each one in the saved files before releasing the answer.
            com.airi.assistant.agent.loop.verification.CodeTaskGate(
                requirements = com.airi.assistant.agent.loop.plan.RequirementExtractor.extract(input),
            ).also { gate ->
                LoggingService.info(
                    TAG,
                    "AIRI PLAN phase=${gate.phase.current} requirements=${gate.requirements.size} " +
                        "ids=${gate.requirements.joinToString(",") { it.id }}",
                )
            }
        } else null
        var forceToolNextTurn = false
        // Report 3, S8: set once third-party content has entered this loop's context.
        var untrustedContentSeen = false
        var completionMetadata = CompletionMetadata()
        val history      = priorConversation.mapNotNull { turn ->
            when (turn.role.lowercase()) {
                "user" -> ConversationTurn.User(turn.content)
                "assistant" -> ConversationTurn.Assistant(turn.content)
                else -> null
            }
        }.toMutableList()
        val priorHistoryCount = history.size
        var stepsUsed    = 0
        var modelCalls = 0
        var repairAttempts = 0
        // Artifact tools that failed and have not succeeded since, the ones barred from another
        // attempt in this run, and the typed failure reported if no answer can be produced.
        val unresolvedArtifacts = linkedMapOf<String, String>()
        val blockedArtifactTools = mutableSetOf<String>()
        val artifactFailureCounts = mutableMapOf<String, Int>()
        var artifactExecutionFailure: ExecutionFailure? = null
        val maxRepairAttempts = 2
        val executionId   = requestedExecutionId?.takeIf(String::isNotBlank) ?: UUID.randomUUID().toString()
        // Every consent prompt of this run is timed, so tool durations can leave the wait out.
        val timedApproval: suspend (ConfirmationRequest) -> ConfirmationOutcome = { request ->
            com.airi.assistant.core.ApprovalClock.timed(executionId) { onApprovalRequested(request) }
        }
        val traceId = "trace-$executionId"
        val terminal = TerminalOutcomeAdapter { outcome ->
            runtimeTrace?.terminalOutcome(executionId, sessionId, outcome.status.name, outcome.reason)
            when (outcome.status) {
                TerminalStatus.SUCCESS -> ExecutionStatusBus.onGraphCompleted(true, executionId)
                TerminalStatus.FAILURE -> ExecutionStatusBus.onGraphCompleted(false, executionId, outcome.reason ?: "INTERNAL_ERROR")
                TerminalStatus.TIMEOUT -> ExecutionStatusBus.onGraphTimedOut(executionId, outcome.reason ?: "Agent execution timed out.")
                TerminalStatus.CANCELLED -> ExecutionStatusBus.onGraphCancelled(executionId)
            }
        }
        val requestIdentity = ChatExecutionIdentityContract.create(sessionId, executionId)
        runtimeTrace?.begin(
            executionId = executionId,
            sessionId = sessionId,
            modelId = modelId,
            providerId = providerId,
            executionMode = if (providerId.isBlank()) "local_or_default" else "cloud_or_routed",
            input = input,
            tools = effectiveTools,
            additionalCapabilities = runtimeCapabilities.ifEmpty {
                runCatching { capabilitySnapshotProvider() }.getOrDefault(emptyList())
            },
            permissionProfile = permissionProfile,
            requestedTraceId = traceId,
        )
        if (generativeUiRequested) {
            runtimeTrace?.genUiLifecycle(
                stage = com.airi.assistant.core.GenUiLifecycleStage.REQUESTED,
                executionId = executionId,
                sessionId = sessionId,
                taskId = durableTaskId,
                taskRunId = durableTaskRunId,
                stepId = null,
                actionId = null,
                messageId = messageId.toLongOrNull(),
                genUiDocumentId = "$executionId:genui",
                schemaVersion = 1,
            )
        }
        requestPlan?.let { plan ->
            com.airi.assistant.core.AgentEventBus.emit(
                com.airi.assistant.core.AgentEvent(
                    eventId = "$executionId:plan:intent",
                    executionId = executionId,
                    sessionId = sessionId,
                    sequence = 0L,
                    timestampMs = System.currentTimeMillis(),
                    type = com.airi.assistant.core.AgentEvent.Type.INTENT_RESOLVED,
                    title = "Intent resolved",
                    detail = plan.reason.take(400),
                ),
            )
            com.airi.assistant.core.AgentEventBus.emit(
                com.airi.assistant.core.AgentEvent(
                    eventId = "$executionId:plan:tools",
                    executionId = executionId,
                    sessionId = sessionId,
                    sequence = 0L,
                    timestampMs = System.currentTimeMillis(),
                    type = com.airi.assistant.core.AgentEvent.Type.TOOLS_EXPOSED,
                    title = "Tools exposed",
                    detail = effectiveTools.joinToString(",") { it.name }.take(400),
                ),
            )
            runtimeTrace?.intentStage(
                executionId = executionId,
                sessionId = sessionId,
                stage = "STRUCTURED_TASK_UNDERSTOOD",
                outcome = plan.understanding.taskType.name.lowercase(),
                reason = "goal=${plan.understanding.userGoal}; outcome=${plan.understanding.requestedOutcome}; " +
                    "confidence=${plan.understanding.confidence}; entities=" +
                    plan.understanding.entities.keys.sorted().joinToString(",").ifBlank { "none" },
            )
        }
        runtimeTrace?.intentStage(executionId, sessionId, "INTENT_RAW", "received")
        if (codeGate != null && codeGate.requirements.isNotEmpty()) {
            ExecutionStatusBus.onDecisionStep(
                executionId, "plan",
                summary = "Plan: ${codeGate.requirements.size} requirement(s)",
                detail = codeGate.planSummary(arabic = false).take(300),
            )
        }
        runtimeTrace?.intentStage(executionId, sessionId, "INTENT_NORMALIZED", "normalized")
        runtimeTrace?.intentStage(executionId, sessionId, "INTENT_DETECTED", "capability_detector")
        runtimeTrace?.intentStage(executionId, sessionId, "INTENT_RESOLVED", "agent_loop")
        runtimeTrace?.intentStage(executionId, sessionId, "CAPABILITY_REQUESTED", if (tools.isEmpty()) "none" else "requested")
        runtimeTrace?.intentStage(executionId, sessionId, "CATALOG_ASSEMBLED", if (effectiveTools.isEmpty()) "empty" else "assembled")
        effectiveTools.forEach { tool ->
            runtimeTrace?.intentStage(executionId, sessionId, "TOOL_EXPOSED", "exposed", capabilityId = tool.name)
            runtimeTrace?.intentStage(executionId, sessionId, "TOOL_ADMITTED", "admitted", capabilityId = tool.name)
        }
        val toolLedger = ToolCallLedger()
        val loopGuard = com.airi.assistant.agent.durable.ExecutionLoopGuard()
        val dependencyResolver = com.airi.assistant.agent.loop.tool.ToolCallDependencyResolver()
        var isPlanPublished = false
        var durableExecutionContext: AgentLoopExecutionContext? = null
        var activeToolTrace: ActiveToolTrace? = null
        val pendingToolCalls = ArrayDeque<com.airi.assistant.ai.intent.ToolCall>()
        var toolResultAwaitingModelRequest = false
        if (requestPlan != null && !promptReviewOnly && !effectivePlanMode) {
            DirectMediaDispatch.toolCall(
                input = input,
                requiredTools = requiredTools,
                exposedTools = effectiveTools.map { it.name }.toSet(),
                hasPriorConversation = priorConversation.isNotEmpty(),
                hasAttachments = visionParts.isNotEmpty() || attachmentParts.isNotEmpty(),
            )?.let(pendingToolCalls::add)
        }

        // Cloud only: the local prompt keeps 500 chars per result, so a page could not be read there.
        val resultReaderOffered = !promptReviewOnly && effectiveTools.isNotEmpty() &&
            providerId.isNotBlank() && providerId != "local"

        // ChatViewModel supplies the broad registry snapshot, but this loop is
        // the final authority for request permission, runtime admission, and
        // context-budget exposure. Always append that final decision so direct
        // callers and the normal UI path receive the same truthful turn facts.
        val turnExposureBlock = com.airi.assistant.agent.loop.tool.PlatformCapabilitySnapshot(
            entries = emptyList(),
        )
            .turnExposureBlock(
                candidateToolNames = tools.map { it.name },
                permittedToolNames = permissionFilteredTools.map { it.name },
                exposedToolNames = effectiveTools.map { it.name } +
                    listOfNotNull(ToolResultPaging.TOOL_NAME.takeIf { resultReaderOffered }),
                omittedToolNames = toolSelection.omittedToolNames,
            )
        val platformBlock = listOf(
            turnExposureBlock,
            platformCapabilitySnapshot.trim(),
        ).filter { it.isNotBlank() }.joinToString("\n\n").take(MAX_PLATFORM_SNAPSHOT_CHARS)
        val platformPromptAddition = if (systemPrompt.contains("AIRI PLATFORM CAPABILITY SNAPSHOT")) {
            turnExposureBlock
        } else {
            platformBlock
        }
        // Read once per turn: the model can plan around the connection before a tool fails.
        val connectionLine = com.airi.assistant.execution.network.ConnectionPolicy.promptLine(
            online = runCatching {
                com.airi.assistant.execution.network.ConnectivityMonitor.isOnline(appContext)
            }.getOrDefault(true),
        )
        val promptWithPlatformSnapshot = (if (turnExposureBlock.isBlank()) systemPrompt else
            systemPrompt + "\n\n" + platformPromptAddition) + "\n\n" + connectionLine
        // Fixed for the whole run, so the cached prompt prefix does not change mid-task.
        val modelTools = if (resultReaderOffered) effectiveTools + ToolResultPaging.SCHEMA else effectiveTools
        val fullSystemPrompt = promptWithPlatformSnapshot + "\n\n" + toolSelection.promptBlock +
            (if (resultReaderOffered) ToolResultPaging.PROMPT_LINE else "") + TOOL_CALL_INSTRUCTION +
            (unavailableNotice?.let {
                "\n\n[SYSTEM] $it Never claim that action was done. Still help as far as possible: " +
                    "use the available tools, or give the content or code directly in your reply."
            } ?: "")
        history.add(ConversationTurn.User(input))
        val capabilityIntent = com.airi.assistant.ai.CapabilityIntentDetector.detect(input)
        // Report أ-2: non-code requests that ask for an action must not end on a text-only reply.
        val actionGuard = if (codeGate == null) {
            com.airi.assistant.agent.loop.verification.ActionCompletionGuard(
                required = capabilityIntent.capabilities
                    .intersect(com.airi.assistant.agent.loop.verification.ActionCompletionGuard.ENFORCED),
                exposedTools = effectiveTools.map { it.name }.toSet(),
            )
        } else null
        val admission = ExecutionAdmissionPolicy.decide(
            input = input,
            queryType = queryType,
            effectiveTools = effectiveTools,
            attachmentCount = visionParts.size + attachmentParts.size,
        )
        // Report ج-3/ج-4: record WHAT was decided (not just that the stages ran), so the log can
        // explain why a tool was or was not offered. Values only: no user text.
        runtimeTrace?.intentStage(
            executionId, sessionId, "INTENT_DECISION",
            outcome = queryType.name.lowercase(),
            reason = "capabilities=" + capabilityIntent.capabilities.joinToString("+") { it.name.lowercase() }.ifBlank { "none" } +
                " admission=${admission.reason} tools=${effectiveTools.size}" +
                " names=" + effectiveTools.joinToString(",") { it.name }.take(120).ifBlank { "none" },
        )
        if (capabilityIntent.requiresTools) {
            ExecutionStatusBus.onDecisionStep(
                executionId, "intent",
                summary = "Request needs: " + capabilityIntent.capabilities.joinToString(", ") { it.name.lowercase() },
                detail = "admission=${admission.reason}; tools offered=" +
                    effectiveTools.joinToString(",") { it.name }.take(160).ifBlank { "none" },
            )
        }
        // A direct response must not create a visible plan. For admitted work,
        // publish only the real known count; 0 means "not declared" rather than
        // a fabricated estimate based on the loop ceiling or tool catalog size.
        if (admission.admitted) {
            ExecutionStatusBus.onGraphStarted(
                goalDescription = input.take(80),
                totalNodes = admission.plannedStepCount,
                executionId = executionId,
                sessionId = sessionId,
                messageId = messageId.toLongOrNull(),
                taskId = durableTaskId,
                runId = durableTaskId?.let { durableTaskRunId },
            )
            isPlanPublished = true
        }
        // Device time/date is a deterministic system fact. Execute it before
        // the first model turn so a short question cannot degrade into a
        // hallucinated refusal merely because the model did not emit a tool
        // call. The result is still returned through the normal conversation
        // context so the model formats the answer naturally.
        if (capabilityIntent.requires(
                com.airi.assistant.ai.CapabilityIntentDetector.Capability.CURRENT_TIME
        ) && effectiveTools.any { it.name == "current_time" }
        ) {
            val actionId = "tool_deterministic_current_time"
            val startedAtMs = executionClock.nowMs()
            activeToolTrace = ActiveToolTrace(executionId, actionId, "current_time", startedAtMs, "tool_deterministic_current_time")
            runtimeTrace?.toolCallRequested(executionId, sessionId, "current_time", actionId, traceId, "tool_deterministic_current_time")
            ExecutionStatusBus.onToolRequested(
                executionId = executionId,
                actionId = actionId,
                toolName = "current_time",
                detail = "Selected deterministic device-clock tool.",
            )
            runtimeTrace?.dispatched(executionId, sessionId, "current_time", "intent_gated_deterministic_builtin", actionId, traceId, "tool_deterministic_current_time")
            ExecutionStatusBus.onToolStarted(
                executionId = executionId,
                actionId = actionId,
                toolName = "current_time",
                detail = "Reading the device clock.",
                inputParams = emptyMap(),
            )
            runtimeTrace?.toolStarted(executionId, sessionId, "current_time", actionId, traceId, "tool_deterministic_current_time")
            val timeSchema = effectiveTools.first { it.name == "current_time" }
            val timeValidation = StrictArgumentValidator.validate(
                spec = ToolSpecAdapter.fromSchema(timeSchema),
                raw = emptyMap(),
            )
            val timeWasDispatched = timeValidation.isValid
            if (timeWasDispatched) {
                budgetTracker.beforeTool()?.let { throw BudgetPauseException(it) }
            }
            val timeResult = if (!timeValidation.isValid) {
                ToolDispatcher.ToolResult.Error(
                    timeValidation.failure?.message ?: "Invalid current_time arguments",
                    code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.INVALID_ARGUMENT,
                )
            } else try {
                runtimeTrace?.pathResolved(
                    executionId = executionId,
                    sessionId = sessionId,
                    route = com.airi.assistant.core.UniversalExecutionPathResolver.resolve(
                        tool = timeSchema,
                        runtimePath = com.airi.assistant.core.RuntimeExecutionPath.TOOL_DISPATCHER,
                    ),
                )
                dispatcher.execute("current_time", timeValidation.arguments!!.canonical, appContext, executionId, SANDBOX_AGENT_ID, actionId = actionId, traceId = traceId, sessionId = sessionId, messageId = messageId, cancellationToken = cancellationToken)
            } catch (cancelled: CancellationException) {
                runtimeTrace?.toolCancelled(executionId, sessionId, "current_time", actionId,
                    executionClock.nowMs() - startedAtMs, traceId, "tool_deterministic_current_time")
                ExecutionStatusBus.onToolCancelled(
                    executionId = executionId,
                    actionId = actionId,
                    toolName = "current_time",
                    durationMs = executionClock.nowMs() - startedAtMs,
                    detail = "Time lookup was cancelled.",
                )
                activeToolTrace = null
                terminal.publish(TerminalStatus.CANCELLED)
                throw cancelled
            } catch (error: Exception) {
                ToolDispatcher.ToolResult.Error(
                    "Unable to read device time: ${error.message ?: "unknown error"}",
                    code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.EXECUTION_FAILED,
                )
            }
            val timeText = when (timeResult) {
                is ToolDispatcher.ToolResult.Success -> timeResult.output
                is ToolDispatcher.ToolResult.Error -> "Error: ${timeResult.message}"
            }
            val durationMs = executionClock.nowMs() - startedAtMs
            val timeSucceeded = timeResult is ToolDispatcher.ToolResult.Success
            runtimeTrace?.executionCompleted(
                    executionId = executionId,
                    sessionId = sessionId,
                    toolName = "current_time",
                    success = timeSucceeded,
                    durationMs = durationMs,
                    resultLength = timeText.length,
                    errorCategory = (timeResult as? ToolDispatcher.ToolResult.Error)?.code,
                    actionId = actionId,
                    runId = traceId,
                    stepId = "tool_deterministic_current_time",
                )
            if (timeWasDispatched) {
                runtimeTrace?.capabilityStage(
                    executionId,
                    sessionId,
                    "current_time",
                    com.airi.assistant.core.CapabilityRuntimeStage.EXECUTED,
                    if (timeSucceeded) "deterministic_success" else "deterministic_failure",
                )
            }
            ExecutionStatusBus.onToolOutput(
                executionId = executionId,
                actionId = actionId,
                toolName = "current_time",
                outputSummary = timeText,
                provenance = "device_clock",
            )
            when (timeResult) {
                is ToolDispatcher.ToolResult.Success -> {
                    ExecutionStatusBus.onVerificationStarted(
                        executionId,
                        actionId,
                        "Checking device time result before completion.",
                    )
                    val verified = timeResult.output.isNotBlank()
                    ExecutionStatusBus.onVerificationCompleted(
                        executionId,
                        actionId,
                        passed = verified,
                        detail = if (verified) "Device time result is present." else "Device time result was empty.",
                        errorCode = if (verified) null else "verification_failed",
                    )
                    if (verified) {
                        ExecutionStatusBus.onToolCompleted(
                            executionId, actionId, "current_time", durationMs, "Device time read completed.",
                        )
                    } else {
                        ExecutionStatusBus.onToolFailed(
                            executionId, actionId, "current_time", durationMs, "Device time result was not verified.",
                            errorCode = "verification_failed",
                        )
                    }
                }
                is ToolDispatcher.ToolResult.Error -> {
                    ExecutionStatusBus.onVerificationStarted(
                        executionId,
                        actionId,
                        "Checking device time result before completion.",
                    )
                    ExecutionStatusBus.onVerificationCompleted(
                        executionId,
                        actionId,
                        passed = false,
                        detail = "Device time result returned an error.",
                        errorCode = timeResult.code,
                    )
                    ExecutionStatusBus.onToolFailed(
                        executionId, actionId, "current_time", durationMs, "Device time read failed.", timeResult.code,
                    )
                }
            }
            activeToolTrace = null
            toolsInvoked += "current_time"
            history.add(ConversationTurn.ToolResult("current_time", timeText))
            runtimeTrace?.resultReturned(executionId, sessionId, "current_time", actionId, traceId, "tool_deterministic_current_time")
            toolResultAwaitingModelRequest = true
            if (timeWasDispatched) {
                runtimeTrace?.capabilityStage(
                    executionId,
                    sessionId,
                    "current_time",
                    com.airi.assistant.core.CapabilityRuntimeStage.RESULT_RETURNED,
                    "returned_to_model_context",
                )
            }
            LoggingService.info(TAG, "AIRI DETERMINISTIC_TOOL tool=current_time success=${timeResult is ToolDispatcher.ToolResult.Success}")
        }
        try {
            // Stall timeout is checked against progressMs inside the loop;
            // this outer timeout is the absolute request ceiling. maxOf()
            // would let a caller bypass the hard cap with a larger timeout.
            return withTimeout(HARD_CAP_MS) {
            // If no tools provided, single-pass inference.
            if (effectiveTools.isEmpty()) {
                val turnStartedMs = executionClock.nowMs()
                var turnPromptEstimate = 0
                var turnMetadata: CompletionMetadata? = null
                if (toolResultAwaitingModelRequest) {
                    ExecutionStatusBus.onNextModelRequest(executionId, actionId = null)
                    runtimeTrace?.nextModelRequest(executionId, sessionId, runId = traceId)
                    toolResultAwaitingModelRequest = false
                }
                val response = callLLM(
                    prompt = input,
                    systemPrompt = promptWithPlatformSnapshot,
                    history = history,
                    tools = effectiveTools,
                    queryType = queryType,
                    modelId = modelId,
                    providerId = providerId,
                    visionParts = visionParts,
                    attachmentParts = attachmentParts,
                    attachmentTrace = attachmentTrace,
                    onToken = { token ->
                        if (token.isNotEmpty()) partialResponseDelivered = true
                        onToken(token)
                    },
                    identity = requestIdentity,
                    localHistoryStartIndex = priorHistoryCount,
                    onCompletionMetadata = { completionMetadata = it; turnMetadata = it },
                    onPromptEstimate = { turnPromptEstimate = it },
                    progress = progressMs,
                    stallMs = timeoutMs,
                    cancellationToken = cancellationToken,
                )
                modelCalls++
                recordModelTurn(
                    executionId = executionId,
                    turn = modelCalls,
                    startedMs = turnStartedMs,
                    requestedProviderId = providerId,
                    requestedModelId = modelId,
                    toolChoice = ExecutionRequest.ToolChoice.AUTO,
                    metadata = turnMetadata,
                    promptTokens = turnPromptEstimate,
                    reply = response,
                    taskId = durableTaskId,
                    taskRunId = durableTaskRunId,
                    stepId = "model-turn-$modelCalls",
                )
                budgetTracker.recordModelUsage(((response.length + 3) / 4).coerceAtLeast(1).toLong())
                    ?.let { throw BudgetPauseException(it) }
                runtimeTrace?.modelResponse(
                    executionId = executionId,
                    sessionId = sessionId,
                    response = response,
                    containsToolCallCandidate = response.contains("tool_call"),
                    parserInputClassification = "single_pass"
                )
                runtimeTrace?.continuation(executionId, sessionId, continued = false, terminalState = if (response.isBlank()) "NO_RESPONSE" else "SUCCESS")
                return@withTimeout if (response.isBlank()) {
                    terminal.publish(TerminalStatus.FAILURE)
                    LoopResult("", 1, emptyList(), terminalState = TerminalState.NO_RESPONSE, completionMetadata = completionMetadata)
                } else {
                    terminal.publish(TerminalStatus.SUCCESS)
                    LoopResult(response, 1, emptyList(), terminalState = TerminalState.SUCCESS, completionMetadata = completionMetadata)
                }
            }

            while (stepsUsed < maxDecisionCycles && coroutineContext.isActive) {
                cancellationToken.throwIfCancelled()
                if (executionClock.nowMs() - progressMs.get() >= timeoutMs) {
                    LoggingService.warn(TAG, "AgentLoop stalled after ${stepsUsed} steps")
                    val failure = ExecutionFailure(
                        type = ExecutionFailure.Type.AGENT_TIMEOUT,
                        stage = ExecutionFailure.Stage.AGENT_LOOP,
                        code = "agent_progress_timeout",
                        partialOutputExists = partialResponseDelivered,
                        recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
                    )
                    terminal.publish(TerminalStatus.TIMEOUT, failure.code)
                    return@withTimeout LoopResult(
                        "", stepsUsed, toolsInvoked,
                        terminalState = TerminalState.TIMEOUT,
                        failureMessage = failure.code,
                        executionFailure = failure,
                    )
                }

                stepsUsed++

                val tokenBuffer = StringBuilder()
                val queuedToolCall = pendingToolCalls.removeFirstOrNull()
                // Part 5 §3.4: what this one model call asked for and how it ended.
                val turnToolChoice = if (promptReviewOnly) ExecutionRequest.ToolChoice.NONE else if (unavailableNotice == null && ((requestPlan?.toolChoice == ExecutionRequest.ToolChoice.REQUIRED) || effectiveRequireToolOnFirstStep) &&
                    (stepsUsed == 1 || forceToolNextTurn) &&
                    effectiveTools.any { it.name in canonicalRequiredTools.orEmpty() || it.name == "write_file" }
                ) ExecutionRequest.ToolChoice.REQUIRED else ExecutionRequest.ToolChoice.AUTO
                val turnStartedMs = System.currentTimeMillis()
                var turnPromptEstimate = 0
                var turnMetadata: CompletionMetadata? = null
                if (queuedToolCall == null && toolResultAwaitingModelRequest) {
                    ExecutionStatusBus.onNextModelRequest(executionId, actionId = null)
                    runtimeTrace?.nextModelRequest(executionId, sessionId, runId = traceId, stepId = "step_${stepsUsed - 1}")
                    toolResultAwaitingModelRequest = false
                    (history.lastOrNull() as? ConversationTurn.ToolResult)?.let { last ->
                        history[history.lastIndex] = last.copy(
                            note = TaskRecitation.append("", input, toolsInvoked, toolsSucceeded),
                        )
                    }
                }
                // Guidance typed in the AIRI Computer reaches the model with its next call.
                if (queuedToolCall == null) {
                    val guidance = com.airi.assistant.core.RunControl.drain(executionId)
                    if (guidance.isNotEmpty()) {
                        val message = "[Guidance from the user during this task] " + guidance.joinToString("\n")
                        val last = history.lastOrNull()
                        if (last is ConversationTurn.ToolResult) {
                            history[history.lastIndex] =
                                last.copy(note = listOf(last.note, message).filter(String::isNotBlank).joinToString("\n"))
                        } else {
                            history.add(ConversationTurn.User(message))
                        }
                    }
                }
                if (queuedToolCall == null) onModelTurnStarted()
                var rawResponse = queuedToolCall?.let {
                    com.airi.assistant.agent.loop.tool.TextToolCallProtocol.encode(it)
                } ?: callLLM(
                    prompt       = "", // history carries the full context
                    systemPrompt = fullSystemPrompt,
                    history      = history,
                    tools        = modelTools,
                    toolChoice   = turnToolChoice,
                    queryType    = queryType,
                    modelId = modelId,
                    providerId = providerId,
                    visionParts = visionParts,
                    attachmentParts = attachmentParts,
                    attachmentTrace = attachmentTrace,
                    onToken       = { tok ->
                        if (tok.isNotEmpty()) partialResponseDelivered = true
                        tokenBuffer.append(tok)
                        onToken(tok)
                    },
                    identity      = requestIdentity,
                    localHistoryStartIndex = priorHistoryCount,
                    onCompletionMetadata = {
                        completionMetadata = it
                        turnMetadata = it
                    },
                    onPromptEstimate = { turnPromptEstimate = it },
                    progress = progressMs,
                    stallMs = timeoutMs,
                    cancellationToken = cancellationToken,
                )

                if (!promptReviewOnly && queuedToolCall == null &&
                    com.airi.assistant.product.GenerativeUiIntent.suggestsStructuredOutput(input, priorUserInputsForGenUi)
                ) {
                    com.airi.assistant.ui.generative.GenerativeUiNormalization.normalize(rawResponse).let { result ->
                        if (result is com.airi.assistant.ui.generative.GenerativeUiNormalization.Result.Accepted) {
                            rawResponse = result.value.fencedText
                        }
                    }
                }

                if (queuedToolCall == null) {
                    modelCalls++
                    recordModelTurn(
                        executionId = executionId,
                        turn = modelCalls,
                        startedMs = turnStartedMs,
                        requestedProviderId = providerId,
                        requestedModelId = modelId,
                        toolChoice = turnToolChoice,
                        metadata = turnMetadata,
                        promptTokens = turnPromptEstimate,
                        reply = rawResponse,
                        taskId = durableTaskId,
                        taskRunId = durableTaskRunId,
                        stepId = "model-turn-$modelCalls",
                    )
                    val estimatedOutputTokens = ((rawResponse.length + 3) / 4).coerceAtLeast(1)
                    budgetTracker.recordModelUsage(
                        tokens = turnPromptEstimate.toLong() + estimatedOutputTokens.toLong(),
                    )?.let { throw BudgetPauseException(it) }
                }
                forceToolNextTurn = false
                LoggingService.debug(TAG, "Agent step completed: step=$stepsUsed responseChars=${rawResponse.length}")
                runtimeTrace?.modelResponse(
                    executionId = executionId,
                    sessionId = sessionId,
                    response = rawResponse,
                    containsToolCallCandidate = rawResponse.contains("tool_call"),
                    parserInputClassification = "agent_step"
                )
                if (rawResponse.isBlank()) {
                    runtimeTrace?.continuation(executionId, sessionId, continued = false, terminalState = "NO_RESPONSE")
                    terminal.publish(TerminalStatus.FAILURE)
                    return@withTimeout LoopResult("", stepsUsed, toolsInvoked, terminalState = TerminalState.NO_RESPONSE, completionMetadata = completionMetadata)
                }

                if (!loopGuard.observeTurn(rawResponse.trim())) {
                    terminal.publish(TerminalStatus.FAILURE, "LOOP_STAGNATION")
                    return@withTimeout LoopResult(
                        "", stepsUsed, toolsInvoked,
                        terminalState = TerminalState.PAUSED_BUDGET,
                        failureMessage = com.airi.assistant.agent.durable.BudgetPauseReason.LOOP_STAGNATION.name,
                        completionMetadata = completionMetadata,
                    )
                }

                // Parse: tool_call block or final answer?
                val nativeEnvelope = if (queuedToolCall == null) {
                    com.airi.assistant.execution.cloud.NativeToolCallWire.decode(rawResponse)
                } else emptyList()
                var parseResult = if (queuedToolCall != null) {
                    com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Call(
                        queuedToolCall.toolName, queuedToolCall.params, queuedToolCall.id, queuedToolCall.label,
                        queuedToolCall.note,
                    )
                } else {
                    if (nativeEnvelope.isNotEmpty()) {
                        com.airi.assistant.agent.loop.tool.TextToolCallProtocol.parse(
                            com.airi.assistant.execution.cloud.NativeToolCallWire.encode(nativeEnvelope)
                        )
                    } else {
                        com.airi.assistant.agent.loop.tool.TextToolCallProtocol.parse(rawResponse)
                    }
                }
                // A native call whose arguments were cut off or are not a JSON object must not run
                // with empty arguments: it becomes a malformed call, which the retry below handles.
                if (nativeEnvelope.any { !it.argumentsValid }) {
                    LoggingService.warn(TAG, "AIRI NATIVE_TOOL_ARGS_INVALID step=$stepsUsed — arguments were not valid JSON (possibly truncated)")
                    parseResult = com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Invalid(
                        com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseFailureReason.INVALID_ARGS_OBJECT
                    )
                }
                val parsedCallsFromModel = when (parseResult) {
                    is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Call -> listOf(parseResult.toolCall)
                    is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Calls -> parseResult.calls
                    else -> emptyList()
                }
                var parsedToolCalls = com.airi.assistant.agent.request.RequestExecutionPolicy
                    .toolCallsForDispatch(requestMode, parsedCallsFromModel)
                // On-screen only, memory only: what the model said before acting.
                if (queuedToolCall == null && parsedToolCalls.isNotEmpty()) {
                    com.airi.assistant.core.LiveStepStore.setNarration(
                        executionId,
                        com.airi.assistant.execution.privacy.PrivacyGuard.redactForStorage(
                            parsedToolCalls.firstNotNullOfOrNull { it.note }
                                ?: com.airi.assistant.core.narrationBeforeToolCall(tokenBuffer.toString()),
                            com.airi.assistant.core.LiveStepStore.MAX_CHARS,
                        ),
                    )
                    // Prompt review suppresses the call and shows its own text instead.
                    if (!promptReviewOnly) onToolTurn()
                }
                val promptReviewToolCallSuppressed = promptReviewOnly && (
                    parsedCallsFromModel.isNotEmpty() ||
                        (parseResult is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Invalid &&
                            rawResponse.contains("tool_call", ignoreCase = true))
                    )
                if (promptReviewToolCallSuppressed) {
                    parsedToolCalls = emptyList()
                    pendingToolCalls.clear()
                    parseResult = com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.NotAToolCall
                    rawResponse = if (input.any { it in '\u0600'..'\u06FF' }) {
                        "وضع مراجعة البرومبت نصّي فقط. رُصد طلب أداة غير متوقع، فحجبه AIRI ولم ينفّذ أي إجراء. اطلب مراجعة نصية للبرومبت."
                    } else {
                        "Prompt review is text-only. AIRI suppressed an unexpected tool call; no action was executed. Please request a written prompt review."
                    }
                    tokenBuffer.setLength(0)
                    tokenBuffer.append(rawResponse)
                }
                // P2: execute only independent read-only batches concurrently.
                // Writes and dependency-bearing calls continue through the
                // existing single-tool path below, preserving confirmation and
                // durable-context guarantees.
                val batchSchemas = parsedToolCalls.map { call ->
                    call to effectiveTools.firstOrNull { it.name == call.toolName }
                }
                val batchCallsHaveStableIds = parsedToolCalls.all { it.id.isNotBlank() } &&
                    parsedToolCalls.map { it.id }.distinct().size == parsedToolCalls.size
                if (batchSchemas.size > 1 && batchCallsHaveStableIds &&
                    batchSchemas.all { it.second?.sideEffectPolicy == ToolSchema.SideEffectPolicy.READ_ONLY }
                ) {
                    val batchRequests = batchSchemas.map { (call, schema) ->
                        com.airi.assistant.agent.loop.tool.ToolCallBatchExecutor.Request(
                            id = call.id,
                            toolName = call.toolName,
                            arguments = call.params,
                            schema = schema!!,
                        )
                    }
                    val batchActionIds = batchRequests.mapIndexed { index, request ->
                        request.id to "tool_${stepsUsed}_batch_${index + 1}"
                    }.toMap()
                    val batchFingerprints = batchRequests.associate { request ->
                        request.id to ToolCallFingerprint(
                            executionId = executionId,
                            toolName = request.toolName,
                            argumentsHash = stableArgumentsHash(
                                request.arguments.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }
                            ),
                            parentStepId = "step_$stepsUsed",
                        )
                    }
                    parsedToolCalls.forEach { call ->
                        com.airi.assistant.core.LiveStepStore.putLabel(
                            executionId, batchActionIds.getValue(call.id), redactedStepLabel(call.label),
                        )
                    }
                    val verifiedBatchToolCallIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                    val batchStepId = "step_$stepsUsed"
                    if (!isPlanPublished) {
                        ExecutionStatusBus.onGraphStarted(
                            goalDescription = input.take(80),
                            totalNodes = 0,
                            executionId = executionId,
                            sessionId = sessionId,
                            messageId = messageId.toLongOrNull(),
                            taskId = durableTaskId,
                            runId = durableTaskId?.let { durableTaskRunId },
                        )
                        isPlanPublished = true
                    }
                    ExecutionStatusBus.onWaveStarted(
                        nodeIds = listOf(batchStepId),
                        nodeActions = listOf(batchRequests.joinToString(", ") { it.toolName }),
                        executionId = executionId,
                    )
                    repeat(batchRequests.size) {
                        budgetTracker.beforeTool()?.let { throw BudgetPauseException(it) }
                    }
                    val batchResults = com.airi.assistant.agent.loop.tool.ToolCallBatchExecutor.execute(batchRequests) { request ->
                        when (val dependency = dependencyResolver.resolve(request.arguments)) {
                            is com.airi.assistant.agent.loop.tool.ToolCallDependencyResolver.Resolution.Unresolved ->
                                return@execute ToolDispatcher.ToolResult.Error(
                                    "Tool dependency '${dependency.reference}' could not be resolved.",
                                    code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.DEPENDENCY_UNRESOLVED,
                                )
                            is com.airi.assistant.agent.loop.tool.ToolCallDependencyResolver.Resolution.Resolved -> Unit
                        }
                        val actionId = batchActionIds.getValue(request.id)
                        val startedAtMs = executionClock.nowMs()
                        runtimeTrace?.toolCallRequested(executionId, sessionId, request.toolName, actionId, traceId, batchStepId)
                        runtimeTrace?.dispatched(executionId, sessionId, request.toolName, "parallel_read_batch", actionId, traceId, batchStepId)
                        ExecutionStatusBus.onToolRequested(
                            executionId = executionId,
                            actionId = actionId,
                            toolName = request.toolName,
                            detail = "Selected from model tool call.",
                            inputParams = request.arguments,
                        )
                        ExecutionStatusBus.onToolStarted(
                            executionId = executionId,
                            actionId = actionId,
                            toolName = request.toolName,
                            detail = "Agent step $stepsUsed",
                            inputParams = request.arguments,
                            parentId = batchStepId,
                        )
                        runtimeTrace?.toolStarted(executionId, sessionId, request.toolName, actionId, traceId, batchStepId)
                        val result = try {
                            val validation = StrictArgumentValidator.validate(
                                spec = ToolSpecAdapter.fromSchema(request.schema),
                                raw = request.arguments,
                            )
                            when {
                                !validation.isValid -> ToolDispatcher.ToolResult.Error(
                                    validation.failure?.message ?: "Invalid tool arguments.",
                                    code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.INVALID_ARGUMENT,
                                )
                                batchFingerprints[request.id]?.let { !toolLedger.tryClaim(it) } == true ->
                                    ToolDispatcher.ToolResult.Error(
                                        "Duplicate tool call blocked for this execution step.",
                                        code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.DUPLICATE_CALL,
                                    )
                                else -> {
                                    val sandbox = agentSandbox
                                    if (sandbox == null) {
                                        ToolDispatcher.ToolResult.Error(
                                            "Sandbox is required before parallel tool execution",
                                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                                            provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                                        )
                                    } else {
                                        sandbox.execute(agentId = SANDBOX_AGENT_ID) { ctx ->
                                            ctx.guardTool(request.toolName)
                                            dispatcher.execute(
                                                request.toolName,
                                                validation.arguments?.canonical ?: request.arguments,
                                                appContext,
                                                executionId,
                                                SANDBOX_AGENT_ID,
                                                actionId = actionId,
                                                traceId = traceId,
                                                sessionId = sessionId,
                                                messageId = messageId,
                                                cancellationToken = cancellationToken,
                                            )
                                        }
                                    }
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            runtimeTrace?.toolCancelled(executionId, sessionId, request.toolName, actionId,
                                executionClock.nowMs() - startedAtMs, traceId, batchStepId)
                            ExecutionStatusBus.onToolCancelled(
                                executionId = executionId,
                                actionId = actionId,
                                toolName = request.toolName,
                                durationMs = executionClock.nowMs() - startedAtMs,
                                detail = "Parallel tool action was cancelled.",
                            )
                            throw cancelled
                        } catch (error: Exception) {
                            LoggingService.warn(TAG, "Batched tool ${request.toolName} failed type=${error.javaClass.simpleName}")
                            ToolDispatcher.ToolResult.Error(
                                "Tool failed: ${error.message}",
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.EXECUTION_FAILED,
                            )
                        }
                        val resultText = when (result) {
                            is ToolDispatcher.ToolResult.Success -> result.output
                            is ToolDispatcher.ToolResult.Error -> "Error [${result.code}]: ${result.message}"
                        }
                        ExecutionStatusBus.onToolOutput(
                            executionId = executionId,
                            actionId = actionId,
                            toolName = request.toolName,
                            outputSummary = resultText,
                            parentId = batchStepId,
                        )
                        ExecutionStatusBus.onVerificationStarted(
                            executionId = executionId,
                            actionId = actionId,
                            detail = "Checking parallel tool result before completion.",
                        )
                        val verification = ToolResultVerifier.verify(
                            request.toolName,
                            request.schema,
                            result,
                        )
                        val verificationPassed = verification.passed
                        if (verificationPassed && result is ToolDispatcher.ToolResult.Success) {
                            verifiedBatchToolCallIds.add(request.id)
                        }
                        ExecutionStatusBus.onVerificationCompleted(
                            executionId = executionId,
                            actionId = actionId,
                            passed = verificationPassed,
                            detail = if (verificationPassed) "Tool result is present." else "Tool result was not verified.",
                            errorCode = if (verificationPassed) null else verification.code
                                ?: (result as? ToolDispatcher.ToolResult.Error)?.code ?: "verification_failed",
                        )
                        val durationMs = executionClock.nowMs() - startedAtMs
                        runtimeTrace?.executionCompleted(
                            executionId = executionId,
                            sessionId = sessionId,
                            toolName = request.toolName,
                            success = verificationPassed,
                            durationMs = durationMs,
                            resultLength = resultText.length,
                            errorCategory = (result as? ToolDispatcher.ToolResult.Error)?.code,
                            actionId = actionId,
                            runId = traceId,
                            stepId = batchStepId,
                        )
                        val traceDetail = when (result) {
                            is ToolDispatcher.ToolResult.Success ->
                                "Source: ${result.provenance.name.lowercase()}; result length: ${resultText.length} chars."
                            is ToolDispatcher.ToolResult.Error ->
                                "Source: ${result.provenance.name.lowercase()}; operation returned an error."
                        }
                        when {
                            verificationPassed -> ExecutionStatusBus.onToolCompleted(
                                executionId, actionId, request.toolName, durationMs, traceDetail,
                            )
                            else -> ExecutionStatusBus.onToolFailed(
                                executionId,
                                actionId,
                                request.toolName,
                                durationMs,
                                traceDetail,
                                (result as? ToolDispatcher.ToolResult.Error)?.code ?: "verification_failed",
                            )
                        }
                        result
                    }
                    history.add(ConversationTurn.Assistant(rawResponse))
                    var renderedUiFinal: String? = null
                    batchResults.forEach { outcome ->
                        val result = outcome.value
                        val resultText = when (result) {
                            is ToolDispatcher.ToolResult.Success -> result.output
                            is ToolDispatcher.ToolResult.Error -> "Error [${result.code}]: ${result.message}"
                        }
                        toolsInvoked += outcome.request.toolName
                        if (outcome.request.id in verifiedBatchToolCallIds) {
                            toolsSucceeded += outcome.request.toolName
                        }
                        batchFingerprints[outcome.request.id]?.let { fingerprint ->
                            if (result is ToolDispatcher.ToolResult.Success) {
                                toolLedger.markCompleted(fingerprint)
                            } else if ((result as? ToolDispatcher.ToolResult.Error)?.code !=
                                com.airi.assistant.agent.loop.tool.ToolErrorCodes.DUPLICATE_CALL
                            ) {
                                toolLedger.release(fingerprint)
                            }
                        }
                        val confirmation = (result as? ToolDispatcher.ToolResult.Error)?.confirmationRequest
                        val effectiveResultText = if (confirmation != null) {
                            val decision = timedApproval(
                                ConfirmationRequest(
                                    action = confirmation.action,
                                    details = confirmation.details,
                                    executionId = executionId,
                                    actionId = batchActionIds.getValue(outcome.request.id),
                                    taskId = durableExecutionContext?.taskId.orEmpty(),
                                    runId = durableExecutionContext?.runId.orEmpty(),
                                    stepId = durableExecutionContext?.stepId.orEmpty(),
                                    kind = confirmation.kind,
                                )
                            )
                            approvalOutcomeText(
                                decision = decision,
                                action = confirmation.action,
                            )
                        } else {
                            onStepComplete(StepEvent.ToolExecuted(outcome.request.toolName, outcome.request.arguments, resultText, stepsUsed))
                                ?: resultText
                        }
                        if (outcome.request.toolName == "render_ui" && result is ToolDispatcher.ToolResult.Success) {
                            renderedUiFinal = effectiveResultText
                            val genUiActionId = batchActionIds.getValue(outcome.request.id)
                            val genUiDocumentId = "${messageId.ifBlank { executionId }}:genui"
                            runtimeTrace?.genUiLifecycle(
                                stage = com.airi.assistant.core.GenUiLifecycleStage.SPEC_PROPOSED,
                                executionId = executionId,
                                sessionId = sessionId,
                                taskId = durableTaskId,
                                taskRunId = durableTaskRunId,
                                stepId = batchStepId,
                                actionId = genUiActionId,
                                messageId = messageId.toLongOrNull(),
                                genUiDocumentId = genUiDocumentId,
                                schemaVersion = 1,
                            )
                            runtimeTrace?.genUiLifecycle(
                                stage = com.airi.assistant.core.GenUiLifecycleStage.SPEC_VALIDATED,
                                executionId = executionId,
                                sessionId = sessionId,
                                taskId = durableTaskId,
                                taskRunId = durableTaskRunId,
                                stepId = batchStepId,
                                actionId = genUiActionId,
                                messageId = messageId.toLongOrNull(),
                                genUiDocumentId = genUiDocumentId,
                                schemaVersion = 1,
                            )
                            runtimeTrace?.genUiLifecycle(
                                stage = com.airi.assistant.core.GenUiLifecycleStage.RENDERED,
                                executionId = executionId,
                                sessionId = sessionId,
                                taskId = durableTaskId,
                                taskRunId = durableTaskRunId,
                                stepId = batchStepId,
                                actionId = genUiActionId,
                                messageId = messageId.toLongOrNull(),
                                genUiDocumentId = genUiDocumentId,
                                schemaVersion = 1,
                            )
                        }
                        if (result is ToolDispatcher.ToolResult.Success &&
                            AccessibilityPolicyGuard.isExternalContentTool(outcome.request.toolName)
                        ) {
                            untrustedContentSeen = true
                        }
                        history.add(
                            ConversationTurn.ToolResult(
                                outcome.request.toolName,
                                untrustedAwareToolText(outcome.request.toolName, effectiveResultText, result is ToolDispatcher.ToolResult.Success),
                                outcome.request.id,
                            )
                        )
                        dependencyResolver.registerResult(outcome.request.id, effectiveResultText)
                        ExecutionStatusBus.onToolResultReturned(
                            executionId = executionId,
                            actionId = batchActionIds.getValue(outcome.request.id),
                            toolName = outcome.request.toolName,
                        )
                        runtimeTrace?.resultReturned(executionId, sessionId, outcome.request.toolName, batchActionIds.getValue(outcome.request.id), traceId, batchStepId)
                        toolResultAwaitingModelRequest = true
                    }
                    ExecutionStatusBus.onNodeCompleted(batchStepId, stepsUsed, executionId)
                    progressMs.set(executionClock.nowMs())
                    if (renderedUiFinal != null) {
                        runtimeTrace?.continuation(executionId, sessionId, continued = false, terminalState = "GENUI_RENDERED")
                        terminal.publish(TerminalStatus.SUCCESS)
                        return@withTimeout LoopResult(
                            renderedUiFinal!!,
                            stepsUsed,
                            toolsInvoked,
                            completionMetadata = completionMetadata,
                            toolFailures = toolFailures.toList(),
                        )
                    }
                    runtimeTrace?.continuation(executionId, sessionId, continued = stepsUsed < maxDecisionCycles, terminalState = "PARALLEL_READ_BATCH")
                    continue
                }
                if (parsedToolCalls.isNotEmpty()) {
                    pendingToolCalls.addAll(parsedToolCalls.drop(1))
                }
                var toolCall = parsedToolCalls.firstOrNull()
                runtimeTrace?.parser(
                    executionId = executionId,
                    sessionId = sessionId,
                    parsed = toolCall != null,
                    toolName = toolCall?.toolName,
                    reason = when (parseResult) {
                        is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Invalid -> parseResult.reason.name
                        com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.NotAToolCall -> "NO_CANDIDATE"
                        is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Call -> null
                        is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Calls -> null
                    },
                    parserKind = if (nativeEnvelope.isNotEmpty()) "native_tool_envelope" else "text_json_tool_call",
                )

                // Retry: if the response looks like a malformed tool call (contains
                // "tool_call" text but JSON parsing failed), ask the model to re-emit
                // only the JSON. This handles cases where the model wraps the JSON in
                // prose or uses a slightly wrong format on the first attempt.
                if (!promptReviewOnly && parseResult is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Invalid &&
                    rawResponse.contains("tool_call") && stepsUsed < maxDecisionCycles
                ) {
                    budgetTracker.beforeRetry()?.let { throw BudgetPauseException(it) }
                    LoggingService.warn(TAG, "AIRI TOOL_CALL_PARSE_RETRY step=$stepsUsed — response had 'tool_call' text but parse failed; retrying")
                    val retryPrompt = "[SYSTEM] Your previous response contained a tool_call but the JSON was malformed. " +
                        "Reply with ONLY a valid JSON object in this exact format, no other text:\n" +
                        "{\"tool_call\":{\"name\":\"<tool_name>\",\"args\":{\"param\":\"value\"}}}"
                    val retryHistory = history.toMutableList().also {
                        it.add(ConversationTurn.Assistant(rawResponse))
                        it.add(ConversationTurn.User(retryPrompt))
                    }
                    val retryStartedMs = executionClock.nowMs()
                    var retryPromptEstimate = 0
                    var retryMetadata: CompletionMetadata? = null
                    val retryResponse = try {
                        callLLM(
                            prompt       = "",
                            systemPrompt = fullSystemPrompt,
                            history      = retryHistory,
                            tools        = modelTools,
                            queryType      = queryType,
                            modelId = modelId,
                            providerId = providerId,
                            visionParts = visionParts,
                            attachmentParts = attachmentParts,
                            attachmentTrace = attachmentTrace,
                            onToken        = {},   // don't stream retry to UI
                            identity       = requestIdentity,
                            localHistoryStartIndex = priorHistoryCount,
                            onCompletionMetadata = { completionMetadata = it; retryMetadata = it },
                            onPromptEstimate = { retryPromptEstimate = it },
                            progress       = progressMs,
                            stallMs        = timeoutMs,
                            cancellationToken = cancellationToken,
                        )
                    } catch (e: ExecutionFailureException) {
                        throw e
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LoggingService.warn(TAG, "Tool call retry failed type=${e.javaClass.simpleName}")
                        ""
                    }
                    modelCalls++
                    recordModelTurn(
                        executionId = executionId,
                        turn = modelCalls,
                        startedMs = retryStartedMs,
                        requestedProviderId = providerId,
                        requestedModelId = modelId,
                        toolChoice = turnToolChoice,
                        metadata = retryMetadata,
                        promptTokens = retryPromptEstimate,
                        reply = retryResponse,
                        taskId = durableTaskId,
                        taskRunId = durableTaskRunId,
                        stepId = "model-turn-$modelCalls",
                    )
                    if (retryResponse.isNotBlank()) {
                        val nativeRetryCalls = com.airi.assistant.execution.cloud.NativeToolCallWire.decode(retryResponse)
                        parseResult = if (nativeRetryCalls.isNotEmpty()) {
                            com.airi.assistant.agent.loop.tool.TextToolCallProtocol.parse(
                                com.airi.assistant.execution.cloud.NativeToolCallWire.encode(nativeRetryCalls)
                            )
                        } else {
                            com.airi.assistant.agent.loop.tool.TextToolCallProtocol.parse(retryResponse)
                        }
                        parsedToolCalls = when (parseResult) {
                            is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Call -> listOf(parseResult.toolCall)
                            is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Calls -> parseResult.calls
                            else -> emptyList()
                        }
                        pendingToolCalls.addAll(parsedToolCalls)
                        toolCall = pendingToolCalls.removeFirstOrNull()
                        runtimeTrace?.modelResponse(
                            executionId = executionId,
                            sessionId = sessionId,
                            response = retryResponse,
                            containsToolCallCandidate = retryResponse.contains("tool_call"),
                            parserInputClassification = "tool_call_retry",
                        )
                        runtimeTrace?.parser(
                            executionId = executionId,
                            sessionId = sessionId,
                            parsed = toolCall != null,
                            toolName = toolCall?.toolName,
                            reason = when (parseResult) {
                                is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Invalid ->
                                    "RETRY_${parseResult.reason.name}"
                                com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.NotAToolCall ->
                                    "RETRY_NO_CANDIDATE"
                                is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Call -> null
                                is com.airi.assistant.agent.loop.tool.TextToolCallProtocol.ParseResult.Calls -> null
                            },
                        )
                        if (toolCall != null) {
                            LoggingService.info(TAG, "AIRI TOOL_CALL_RETRY_OK step=$stepsUsed tool=${toolCall.toolName}")
                        }
                    }
                }

                if (toolCall == null) {
                    if (effectivePlanMode && PlanModePolicy.requiresExecutionContinuation(rawResponse, stepsUsed)) {
                        history.add(ConversationTurn.Assistant(rawResponse))
                        history.add(ConversationTurn.User(PlanModePolicy.EXECUTION_CONTINUATION_PROMPT))
                        runtimeTrace?.continuation(
                            executionId,
                            sessionId,
                            continued = true,
                            terminalState = "PLAN_REQUIRES_EXECUTION",
                        )
                        LoggingService.info(TAG, "AIRI PLAN_CONTINUATION_REQUIRED step=$stepsUsed")
                        continue
                    }
                    var gateNotice: String? = null
                    if (codeGate != null) {
                        when (val verdict = codeGate.onFinalText(
                            canContinue = stepsUsed < maxDecisionCycles,
                            preferArabic = com.airi.assistant.agent.loop.verification.CodeTaskGate.looksArabic(rawResponse + input),
                        )) {
                            is com.airi.assistant.agent.loop.verification.CodeTaskGate.Verdict.Correct -> {
                                ExecutionStatusBus.onDecisionStep(
                                    executionId, "verify", "Verification: correction needed (${verdict.reason.name.lowercase()})",
                                    detail = codeGate.requirementStatus(), success = false,
                                )
                                history.add(ConversationTurn.Assistant(rawResponse))
                                history.add(ConversationTurn.User(verdict.prompt))
                                forceToolNextTurn = true
                                runtimeTrace?.continuation(executionId, sessionId, continued = true, terminalState = verdict.reason.name)
                                LoggingService.info(TAG, "AIRI CODE_TASK_GATE_CORRECTION reason=${verdict.reason} step=$stepsUsed")
                                continue
                            }
                            is com.airi.assistant.agent.loop.verification.CodeTaskGate.Verdict.Reject -> {
                                gateNotice = verdict.notice
                                runtimeTrace?.continuation(executionId, sessionId, continued = false, terminalState = verdict.reason.name)
                                LoggingService.warn(TAG, "AIRI CODE_TASK_GATE_REJECTED reason=${verdict.reason} step=$stepsUsed")
                            }
                            com.airi.assistant.agent.loop.verification.CodeTaskGate.Verdict.Accept ->
                                ExecutionStatusBus.onDecisionStep(
                                    executionId, "verify", "Verification passed", detail = codeGate.requirementStatus(),
                                )
                        }
                    }
                    // An on-device model often writes the deck or document as text instead of calling
                    // the tool, whether or not the tool fitted its window. Build the file from that
                    // text, but never after a tool ran or failed (a denied approval stays denied).
                    val localWroteFileAsText = !promptReviewOnly && toolsInvoked.isEmpty() && toolFailures.isEmpty() &&
                        com.airi.assistant.ai.prompt.budget.ContributorBudgetPolicy.isLocalProvider(providerId) &&
                        capabilityIntent.capabilities.any { it.name == "PRESENTATION_GENERATE" || it.name == "DOCUMENT_GENERATE" }
                    val modelHasNoTools =
                        requestPlan?.unfulfillable == com.airi.assistant.agent.request.RequestPlan.Unfulfillable.MODEL_HAS_NO_TOOLS &&
                            requestPlan.capabilities.any { it.name == "PRESENTATION_GENERATE" || it.name == "DOCUMENT_GENERATE" }
                    if (localWroteFileAsText || modelHasNoTools) {
                        val exported = com.airi.assistant.attachments.ModelTextExport.export(sessionId, input, rawResponse)
                        if (exported != null) {
                            history.add(ConversationTurn.Assistant(rawResponse))
                            onStepComplete(StepEvent.FinalAnswer(exported, stepsUsed))
                            terminal.publish(TerminalStatus.SUCCESS)
                            return@withTimeout LoopResult(
                                exported, stepsUsed, toolsInvoked,
                                completionMetadata = completionMetadata,
                                toolFailures = toolFailures.toList(),
                            )
                        }
                    }
                    if (actionGuard != null) {
                        val verdict = actionGuard.onFinalText(toolsSucceeded)
                        if (verdict is com.airi.assistant.agent.loop.verification.ActionCompletionGuard.Verdict.Correct &&
                            stepsUsed < maxDecisionCycles
                        ) {
                            history.add(ConversationTurn.Assistant(rawResponse))
                            history.add(ConversationTurn.User(verdict.prompt))
                            runtimeTrace?.continuation(executionId, sessionId, continued = true, terminalState = "ACTION_NOT_PERFORMED")
                            LoggingService.info(TAG, "AIRI ACTION_GUARD_CORRECTION step=$stepsUsed missing=${verdict.missing.joinToString(",")}")
                            continue
                        }
                        val uncompleted = when (verdict) {
                            is com.airi.assistant.agent.loop.verification.ActionCompletionGuard.Verdict.Correct -> verdict.missing
                            is com.airi.assistant.agent.loop.verification.ActionCompletionGuard.Verdict.Incomplete -> verdict.missing
                            com.airi.assistant.agent.loop.verification.ActionCompletionGuard.Verdict.Accept -> emptyList()
                        }
                        if (uncompleted.isNotEmpty()) {
                            val unverified = if (com.airi.assistant.agent.loop.verification.CodeTaskGate.looksArabic(input + rawResponse)) {
                                "لم أتمكن من التحقق من تنفيذ الإجراء المطلوب؛ لذلك لا أستطيع تأكيد اكتماله."
                            } else {
                                "I could not verify that the requested action completed, so I cannot mark it as complete."
                            }
                            val notice = withFailureNotices(unverified, input, unavailableNotice, unresolvedArtifacts)
                            runtimeTrace?.continuation(executionId, sessionId, continued = false, terminalState = "ACTION_NOT_COMPLETED")
                            terminal.publish(TerminalStatus.FAILURE, "ACTION_NOT_COMPLETED")
                            return@withTimeout LoopResult(
                                finalAnswer = notice,
                                stepsUsed = stepsUsed,
                                toolsInvoked = toolsInvoked,
                                terminalState = TerminalState.FAILURE,
                                failureMessage = notice,
                                failureCode = "action_not_completed",
                                completionMetadata = completionMetadata,
                                toolFailures = toolFailures.toList(),
                            )
                        }
                    }
                    val finalText = withFailureNotices(
                        if (gateNotice != null) "$gateNotice\n\n$rawResponse" else rawResponse,
                        input, unavailableNotice, unresolvedArtifacts,
                    )
                    // Final answer — LLM decided it's done (or retry also failed)
                    history.add(ConversationTurn.Assistant(rawResponse))
                    onStepComplete(StepEvent.FinalAnswer(finalText, stepsUsed))
                    if (gateNotice == null) {
                        runtimeTrace?.continuation(executionId, sessionId, continued = false, terminalState = "SUCCESS")
                    }
                    terminal.publish(TerminalStatus.SUCCESS)
                    return@withTimeout LoopResult(
                        finalText, stepsUsed, toolsInvoked,
                        completionMetadata = completionMetadata,
                        toolFailures = toolFailures.toList(),
                    )
                }

                // Reading back this run's own output is not an external action: no dispatch,
                // approval or ledger entry. It still costs one decision cycle.
                if (resultReaderOffered && toolCall.toolName == ToolResultPaging.TOOL_NAME) {
                    val results = history.filterIsInstance<ConversationTurn.ToolResult>()
                    val repeated = !loopGuard.observeCall(
                        "${toolCall.toolName}:${toolCall.params["ref"]}:${toolCall.params["offset"]}",
                    )
                    val page = if (repeated) null else ToolResultPaging.page(
                        results.map { it.result }, toolCall.params["ref"], toolCall.params["offset"],
                    )
                    // A slice loses the original wrapper, so external content is wrapped again.
                    val pageText = when {
                        repeated -> "Error: this page was already read several times."
                        page == null -> "Error: unknown ref. Use the ref shown in the truncation marker."
                        else -> untrustedAwareToolText(results[page.sourceIndex].toolName, page.text, true)
                    }
                    val callId = nativeToolCallId(rawResponse)
                    history.add(ConversationTurn.Assistant(rawResponse, callId))
                    history.add(ConversationTurn.ToolResult(ToolResultPaging.TOOL_NAME, pageText, callId))
                    LoggingService.info(TAG, "AIRI TOOL_RESULT_PAGE step=$stepsUsed found=${page != null}")
                    toolResultAwaitingModelRequest = true
                    progressMs.set(executionClock.nowMs())
                    continue
                }

                // Execute the tool
                val toolName = toolCall.toolName
                val rawToolArgs = toolCall.params
                val dependencyResolution = dependencyResolver.resolve(rawToolArgs)
                val resolvedToolArgs = when (dependencyResolution) {
                    is com.airi.assistant.agent.loop.tool.ToolCallDependencyResolver.Resolution.Resolved -> dependencyResolution.arguments
                    is com.airi.assistant.agent.loop.tool.ToolCallDependencyResolver.Resolution.Unresolved -> rawToolArgs
                }
                val selectedToolSchema = effectiveTools.firstOrNull { it.name == toolName }
                val strictValidation = if (dependencyResolution is com.airi.assistant.agent.loop.tool.ToolCallDependencyResolver.Resolution.Unresolved) {
                    null
                } else selectedToolSchema?.let { schema ->
                    StrictArgumentValidator.validate(
                        spec = ToolSpecAdapter.fromSchema(schema),
                        raw = resolvedToolArgs,
                    )
                }
                val toolValidationError = when {
                    promptReviewOnly -> "Tool dispatch is disabled in prompt review mode."
                    dependencyResolution is com.airi.assistant.agent.loop.tool.ToolCallDependencyResolver.Resolution.Unresolved ->
                        "Tool dependency '${dependencyResolution.reference}' could not be resolved."
                    selectedToolSchema == null -> if (tools.any { it.name == toolName }) {
                        "Tool '$toolName' is registered but was not exposed for this request; capability admission, execution context, or context budget blocked it. No call was dispatched."
                    } else {
                        "Tool '$toolName' is not registered in this session. No call was dispatched."
                    }
                    strictValidation?.failure != null -> strictValidation.failure?.message ?: "Invalid tool arguments."
                    else -> null
                }
                // Handlers receive only canonical values produced by the strict
                // validator. Raw model arguments never cross this boundary.
                val toolArgs = strictValidation?.arguments?.canonical ?: resolvedToolArgs
                runtimeTrace?.selected(
                    executionId = executionId,
                    sessionId = sessionId,
                    toolName = toolName,
                    valid = toolValidationError == null,
                )
                runtimeTrace?.capabilityStage(
                    executionId, sessionId, toolName,
                    com.airi.assistant.core.CapabilityRuntimeStage.MODEL_SELECTED,
                    if (toolValidationError == null) "selected" else "rejected",
                )
                if (selectedToolSchema != null) {
                    val actualPath = when {
                        toolName.startsWith("skill_") -> com.airi.assistant.core.RuntimeExecutionPath.SKILL_BRIDGE
                        toolName.startsWith("connector_") -> com.airi.assistant.core.RuntimeExecutionPath.CONNECTOR_RUNTIME
                        else -> com.airi.assistant.core.RuntimeExecutionPath.TOOL_DISPATCHER
                    }
                    runtimeTrace?.pathResolved(
                        executionId = executionId,
                        sessionId = sessionId,
                        route = com.airi.assistant.core.UniversalExecutionPathResolver.resolve(
                            tool = selectedToolSchema,
                            runtimePath = actualPath,
                        )
                    )
                }
                toolsInvoked.add(toolName)
                val stepId = "step_$stepsUsed"
                val toolStepId = "tool_${stepsUsed}_$toolName"
                com.airi.assistant.core.LiveStepStore.putLabel(executionId, toolStepId, redactedStepLabel(toolCall.label))
                val toolFingerprint = ToolCallFingerprint(
                    executionId = executionId,
                    toolName = toolName,
                    argumentsHash = stableArgumentsHash(
                        toolArgs.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }
                    ),
                    parentStepId = stepId,
                )
                val repeatedToolCall = if (toolValidationError == null) {
                    !loopGuard.observeCall("${toolName}:${toolFingerprint.argumentsHash}")
                } else false
                val duplicateToolCall = if (toolValidationError == null && !repeatedToolCall) {
                    !toolLedger.tryClaim(toolFingerprint)
                } else {
                    false
                }

                LoggingService.info(TAG, "AIRI TOOL_CALL step=$stepsUsed tool=$toolName args=${toolArgs.keys.joinToString()}")
                if (!isPlanPublished) {
                    ExecutionStatusBus.onGraphStarted(
                        goalDescription = input.take(80),
                        // Actions are discovered incrementally; the ceiling is not a plan.
                        totalNodes = 0,
                        executionId = executionId,
                        sessionId = sessionId,
                        messageId = messageId.toLongOrNull(),
                        taskId = durableTaskId,
                        runId = durableTaskId?.let { durableTaskRunId },
                    )
                    isPlanPublished = true
                }
                val toolStartedAtMs = executionClock.nowMs()
                val approvalMarkMs = com.airi.assistant.core.ApprovalClock.total(executionId)
                ExecutionStatusBus.onWaveStarted(
                    nodeIds = listOf(stepId),
                    nodeActions = listOf(toolName),
                    executionId = executionId,
                )

                runtimeTrace?.toolCallRequested(executionId, sessionId, toolName, toolStepId, traceId, stepId)
                runtimeTrace?.dispatched(executionId, sessionId, toolName, "agent_loop_tool_router", toolStepId, traceId, stepId)
                ExecutionStatusBus.onToolRequested(
                    executionId = executionId,
                    actionId = toolStepId,
                    toolName = toolName,
                    detail = "Selected from execution step.",
                    inputParams = toolArgs,
                    parentId = stepId,
                )
                ExecutionStatusBus.onToolStarted(
                    executionId = executionId,
                    actionId = toolStepId,
                    toolName = toolName,
                    detail = "Agent step $stepsUsed",
                    inputParams = toolArgs,
                    parentId = stepId,
                )
                runtimeTrace?.toolStarted(executionId, sessionId, toolName, toolStepId, traceId, stepId)
                activeToolTrace = ActiveToolTrace(
                    executionId = executionId,
                    actionId = toolStepId,
                    toolName = toolName,
                    startedAtMs = toolStartedAtMs,
                    stepId = stepId,
                )

                // Direct chat retains a fail-closed boundary. The first allowed
                // mutation is a typed calendar proposal, and it is admitted only
                // after a foreground task owner has created an exact task/run/step.
                // Each tool gets its own task/run/step: a context made for another tool, or one that was
                // consumed by an approval, no longer owns a running step and would refuse this call.
                if (executionContextFactory != null) {
                    if (toolName in AgentLoopTaskRuntime.DURABLE_TOOLS) {
                        val reusable = durableExecutionContext?.stepId == toolName &&
                            (duplicateToolCall || repeatedToolCall)
                        if (!reusable) durableExecutionContext = executionContextFactory?.createFor(toolName)
                    } else if (toolName.startsWith("skill_") && durableExecutionContext == null) {
                        durableExecutionContext = executionContextFactory?.createFor(toolName)
                    }
                }
                val capabilitySnapshot = runtimeCapabilities.firstOrNull { it.id == toolName }
                val capabilityGatewayDecision = com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.evaluate(
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.Request(
                        schema = selectedToolSchema,
                        registered = selectedToolSchema != null && capabilitySnapshot?.registered != false,
                        exposed = effectiveTools.any { it.name == toolName },
                        // Route existence is established by the selected schema/dispatcher;
                        // executable is an admission result and must not be reused as route health.
                        dispatcherRouteAvailable = selectedToolSchema != null,
                        enabled = capabilitySnapshot?.exists != false,
                        available = capabilitySnapshot?.healthy != false && capabilitySnapshot?.connected != false,
                        authorized = capabilitySnapshot?.authenticated != false && capabilitySnapshot?.permitted != false,
                        // resultReturned is an outcome field, not a readiness prerequisite.
                        runtimeReady = capabilitySnapshot?.modelCompatible != false,
                        sandboxAvailable = agentSandbox != null,
                        hasDurableExecutionContext = durableExecutionContext != null,
                        explicitlyRequested = toolName == ToolSchema.MEMORY_SAVE_TOOL_NAME && explicitMemorySaveRequested,
                    ),
                )
                val sideEffectDecision = capabilityGatewayDecision.policy
                    ?: AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED
                val gatewayRefusal: ToolDispatcher.ToolResult.Error? = when (capabilityGatewayDecision.state) {
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.NOT_REGISTERED,
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.NOT_EXPOSED,
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.DISABLED,
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.UNAVAILABLE,
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.NOT_READY,
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.SANDBOX_REQUIRED,
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.DURABLE_CONTEXT_REQUIRED ->
                        ToolDispatcher.ToolResult.Error(
                            "The requested capability is not admitted for this execution context.",
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                            provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                        )
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.UNAUTHORIZED ->
                        ToolDispatcher.ToolResult.Error(
                            "The requested capability is not authorized for this execution.",
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.AUTH_REQUIRED,
                            provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                        )
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.REGISTERED,
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.APPROVAL_REQUIRED,
                    com.airi.assistant.agent.loop.tool.CapabilityExecutionGateway.State.ADMITTED -> null
                }
                // Search-then-write (report 3, phase 2, item 4): after web or connector content was
                // read, a write/exec tool is no longer refused outright. The user is asked through
                // the existing confirmation dialog; without a yes the call is refused with a plain
                // message in the user's language, and a yes covers only that tool for this request.
                var untrustedRefusal: ToolDispatcher.ToolResult.Error? = null
                var continuationToolResult: ToolDispatcher.ToolResult? = null
                if (
                    toolValidationError == null && !duplicateToolCall && untrustedContentSeen &&
                    (toolName == "terminal_execute" || toolName == "write_file")
                ) {
                    val arabic = com.airi.assistant.agent.loop.verification.CodeTaskGate.looksArabic(input)
                    val target = when (toolName) {
                        "write_file" -> toolArgs["filename"].orEmpty().take(96)
                        else -> toolArgs["command"].orEmpty().take(200)
                    }
                    val action = if (arabic) {
                        if (toolName == "write_file") "حفظ الملف $target بعد قراءة محتوى من الإنترنت أو من موصل"
                        else "تشغيل أمر في الطرفية بعد قراءة محتوى من الإنترنت أو من موصل"
                    } else {
                        if (toolName == "write_file") "Save the file $target after reading web or connector content"
                        else "Run a terminal command after reading web or connector content"
                    }
                    val details = if (arabic) {
                        "قرأ AIRI محتوى خارجيًا في هذا الطلب. لن يُنفَّذ هذا الإجراء إلا بموافقتك. الهدف: $target"
                    } else {
                        "AIRI read external content in this request. This action runs only with your approval. Target: $target"
                    }
                    LoggingService.info(TAG, "AIRI APPROVAL_REQUESTED_AFTER_UNTRUSTED tool=$toolName step=$stepsUsed")
                    val decision = timedApproval(
                        ConfirmationRequest(
                            action = action,
                            details = details,
                            executionId = executionId,
                            actionId = toolStepId,
                            taskId = durableExecutionContext?.taskId.orEmpty(),
                            runId = durableExecutionContext?.runId.orEmpty(),
                            stepId = durableExecutionContext?.stepId.orEmpty().ifBlank { stepId },
                            toolName = toolName,
                            arguments = toolArgs.toMap(),
                            kind = when (toolName) {
                                "terminal_execute" -> com.airi.assistant.agent.loop.tool.ApprovalKind.TERMINAL
                                "write_file" -> com.airi.assistant.agent.loop.tool.ApprovalKind.PROJECT_FILE_WRITE
                                else -> com.airi.assistant.agent.loop.tool.ApprovalKind.CONNECTOR
                            },
                        )
                    )
                    progressMs.set(executionClock.nowMs())
                    if (decision.decision == ConfirmationDecision.APPROVED) {
                        continuationToolResult = continuationOutcomeAsToolResult(decision, toolName, untrusted = true)
                        if (continuationToolResult == null) {
                            untrustedRefusal = ToolDispatcher.ToolResult.Error(
                                "Approval did not return an executed continuation result; the tool will not be replayed.",
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                            )
                        } else {
                            LoggingService.info(TAG, "AIRI APPROVAL_GRANTED_AFTER_UNTRUSTED tool=$toolName")
                        }
                    } else {
                        LoggingService.warn(TAG, "AIRI TOOL_BLOCKED_AFTER_UNTRUSTED_CONTENT tool=$toolName approved=false")
                        untrustedRefusal = ToolDispatcher.ToolResult.Error(
                            approvalFailureMessage(decision.decision, arabic, toolName),
                            code = approvalErrorCode(decision.decision),
                        )
                    }
                }
                if (
                    continuationToolResult == null && untrustedRefusal == null &&
                    toolValidationError == null && !duplicateToolCall &&
                    (sideEffectDecision == AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_TERMINAL ||
                        sideEffectDecision == AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_FILE_WRITE)
                ) {
                    val terminalDecision = if (toolName == "terminal_execute") {
                        com.airi.assistant.domain.terminal.TerminalExecutionPolicy.evaluate(toolArgs["command"].orEmpty())
                    } else null
                    val replacingFile = toolName == "write_file" && toolArgs["overwrite"]?.toBooleanStrictOrNull() == true
                    if (terminalDecision?.requiresApproval == true || replacingFile) {
                        val arabic = com.airi.assistant.agent.loop.verification.CodeTaskGate.looksArabic(input)
                        val effect = terminalDecision?.effect?.name?.lowercase()?.replace('_', ' ')
                            ?: "replace an existing workspace file"
                        val action = if (arabic) "الموافقة على تعديل داخل مساحة العمل" else "Approve workspace mutation"
                        val details = if (arabic) {
                            "سيُطلب تنفيذ أثر محدد مرة واحدة بعد حفظ موافقة دائمة مرتبطة بهذه الخطوة. النوع: $effect."
                        } else {
                            "A one-shot approval continuation is required for this exact workspace effect: $effect."
                        }
                        val decision = timedApproval(
                            ConfirmationRequest(
                                action = action,
                                details = details,
                                executionId = executionId,
                                actionId = toolStepId,
                                taskId = durableExecutionContext?.taskId.orEmpty(),
                                runId = durableExecutionContext?.runId.orEmpty(),
                                stepId = durableExecutionContext?.stepId.orEmpty().ifBlank { stepId },
                                kind = if (toolName == "terminal_execute") com.airi.assistant.agent.loop.tool.ApprovalKind.TERMINAL
                                    else com.airi.assistant.agent.loop.tool.ApprovalKind.PROJECT_FILE_WRITE,
                                toolName = toolName,
                                arguments = toolArgs.toMap(),
                            ),
                        )
                        continuationToolResult = if (decision.decision == ConfirmationDecision.APPROVED) {
                            continuationOutcomeAsToolResult(decision, toolName, untrusted = untrustedContentSeen)
                                ?: ToolDispatcher.ToolResult.Error(
                                    "Approval did not produce a claimed continuation result; mutation was not dispatched again.",
                                    code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.APPROVAL_REQUIRED,
                                )
                        } else {
                            ToolDispatcher.ToolResult.Error(
                                approvalFailureMessage(decision.decision, arabic, toolName),
                                code = approvalErrorCode(decision.decision),
                            )
                        }
                    }
                }
                val refusalResult: ToolDispatcher.ToolResult.Error? = if (toolName in blockedArtifactTools) {
                    ToolDispatcher.ToolResult.Error(
                        "This tool already failed in this run and will not run again.",
                        code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.REPEATED_CALL_LOOP,
                        provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                    )
                } else untrustedRefusal
                var approvalPending = false
                if (toolValidationError == null && !duplicateToolCall && refusalResult == null) {
                    budgetTracker.beforeTool()?.let { throw BudgetPauseException(it) }
                }
                var toolResult = if (toolValidationError != null) {
                    LoggingService.warn(TAG, "AIRI TOOL_REJECTED_INVALID_SCHEMA tool=$toolName")
                    ToolDispatcher.ToolResult.Error(
                        toolValidationError,
                        code = if (dependencyResolution is com.airi.assistant.agent.loop.tool.ToolCallDependencyResolver.Resolution.Unresolved) {
                            com.airi.assistant.agent.loop.tool.ToolErrorCodes.DEPENDENCY_UNRESOLVED
                        } else if (selectedToolSchema == null) {
                            com.airi.assistant.agent.loop.tool.ToolErrorCodes.TOOL_NOT_FOUND
                        } else {
                            com.airi.assistant.agent.loop.tool.ToolErrorCodes.INVALID_ARGUMENT
                        },
                    )
                } else if (repeatedToolCall) {
                    LoggingService.warn(TAG, "AIRI TOOL_REPEATED_CALL_BLOCKED execution=$executionId tool=$toolName step=$toolStepId")
                    ToolDispatcher.ToolResult.Error(
                        "Repeated tool-call loop blocked for this execution.",
                        code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.REPEATED_CALL_LOOP,
                    )
                } else if (duplicateToolCall) {
                    LoggingService.warn(TAG, "AIRI TOOL_DUPLICATE_BLOCKED execution=$executionId tool=$toolName step=$toolStepId")
                    ToolDispatcher.ToolResult.Error(
                        "Duplicate tool call blocked for this execution step.",
                        code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.DUPLICATE_CALL,
                    )
                } else if (refusalResult != null) {
                    refusalResult
                } else if (gatewayRefusal != null) {
                    gatewayRefusal
                } else if (continuationToolResult != null) {
                    continuationToolResult!!
                } else when (sideEffectDecision) {
                    AgentLoopSideEffectPolicy.Decision.ALLOW_SKILL,
                    AgentLoopSideEffectPolicy.Decision.ALLOW_EXPLICIT_MEMORY_SAVE -> try {
                        if (agentSandbox == null) {
                            ToolDispatcher.ToolResult.Error(
                                "Sandbox is required before skill execution",
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                                provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                            )
                        } else {
                            agentSandbox.execute(
                                agentId = SANDBOX_AGENT_ID,
                                goalId = durableExecutionContext?.taskId.orEmpty().ifBlank { "skill:$executionId" },
                            ) { ctx ->
                                ctx.guardTool(toolName)
                                val result = dispatcher.execute(
                                    toolName = toolName,
                                    args = toolArgs,
                                    context = appContext,
                                    executionId = executionId,
                                    agentId = SANDBOX_AGENT_ID,
                                    actionId = toolStepId,
                                    traceId = traceId,
                                    sessionId = sessionId,
                                    messageId = messageId,
                                    cancellationToken = cancellationToken,
                                    durableExecutionContext = durableExecutionContext,
                                    skillRuntimeBridge = skillRuntimeBridgeProvider?.invoke(ctx),
                                )
                                if (result is ToolDispatcher.ToolResult.Error) {
                                    ctx.workspace.rollbackLatest()
                                    ctx.workspace.logError(
                                        SANDBOX_AGENT_ID,
                                        "SKILL_FAILED: ${result.code}",
                                    )
                                }
                                result
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: com.airi.assistant.security.AgentSandbox.SandboxViolationException) {
                        LoggingService.warn(TAG, "AIRI SKILL_SANDBOX_VIOLATION tool=$toolName")
                        ToolDispatcher.ToolResult.Error(
                            "Permission denied for skill: $toolName",
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                            provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                        )
                    } catch (e: Exception) {
                        LoggingService.warn(TAG, "AIRI SKILL_EXECUTION_FAILED tool=$toolName type=${e.javaClass.simpleName}")
                        ToolDispatcher.ToolResult.Error(
                            "Skill execution failed: ${e.message}",
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.EXECUTION_FAILED,
                            provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SKILL,
                        )
                    }
                    AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_DEVICE_ACTION -> {
                        if (toolName.startsWith("skill_")) {
                            ToolDispatcher.ToolResult.Error(
                                "Skill execution must use the sandbox skill route.",
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                                provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                            )
                        } else {
                        val execution = durableExecutionContext
                        if (execution == null) {
                            ToolDispatcher.ToolResult.Error(
                                AgentLoopSideEffectPolicy.blockedMessage(toolName),
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                            )
                        } else if (toolName in NO_PROMPT_DEVICE_TOOLS && !untrustedContentSeen) {
                            dispatcher.execute(
                                toolName = toolName,
                                args = toolArgs,
                                context = appContext,
                                executionId = executionId,
                                agentId = SANDBOX_AGENT_ID,
                                actionId = toolStepId,
                                traceId = traceId,
                                sessionId = sessionId,
                                messageId = messageId,
                                cancellationToken = cancellationToken,
                                durableExecutionContext = durableExecutionContext,
                                userApproved = true,
                            )
                        } else {
                            val arabic = com.airi.assistant.agent.loop.verification.CodeTaskGate.looksArabic(input)
                            val action = if (arabic) "تنفيذ إجراء على الجهاز" else "Run device action"
                            val details = if (arabic) {
                                "سيُنفّذ AIRI الإجراء المعتمد مرة واحدة. لا تُدرج المعاملات الحساسة في سجل المهمة."
                            } else {
                                "AIRI will perform the approved action once. Sensitive parameters are excluded from task history."
                            }
                            // Approval is bound to this exact action. Never reuse a
                            // task/execution-wide device grant for a later action.
                            val decision = timedApproval(
                                ConfirmationRequest(
                                    action = action,
                                    details = details,
                                    executionId = executionId,
                                    actionId = toolStepId,
                                    taskId = execution.taskId,
                                    runId = execution.runId,
                                    stepId = execution.stepId,
                                    kind = com.airi.assistant.agent.loop.tool.ApprovalKind.DEVICE_ACTION,
                                    toolName = toolName,
                                    arguments = toolArgs.toMap(),
                                )
                            )
                    if (decision.decision != ConfirmationDecision.APPROVED) {
                        ToolDispatcher.ToolResult.Error(
                            approvalFailureMessage(decision.decision, arabic, toolName),
                            code = approvalErrorCode(decision.decision),
                        )
                    } else {
                        val nativeRuntimeResult = if (toolName in NATIVE_DEVICE_RUNTIME_TOOLS) {
                            dispatcher.execute(
                                toolName = toolName,
                                args = toolArgs,
                                context = appContext,
                                executionId = executionId,
                                agentId = SANDBOX_AGENT_ID,
                                actionId = toolStepId,
                                traceId = traceId,
                                sessionId = sessionId,
                                messageId = messageId,
                                cancellationToken = cancellationToken,
                                durableExecutionContext = durableExecutionContext,
                                userApproved = true,
                            )
                        } else null
                        if (nativeRuntimeResult != null) {
                            nativeRuntimeResult
                        } else if (decision.toolSucceeded == false) {
                            ToolDispatcher.ToolResult.Error(
                                decision.toolResult ?: "The approved device action did not complete.",
                                code = decision.errorCode ?: com.airi.assistant.agent.loop.tool.ToolErrorCodes.EXECUTION_FAILED,
                            )
                        } else ToolDispatcher.ToolResult.Success(
                                decision.toolResult ?: "Approved device action completed through its durable continuation.",
                                evidence = ToolDispatcher.ToolResult.Evidence(
                                    kind = ToolDispatcher.ToolResult.Evidence.Kind.GENERIC,
                                    semanticVerified = true,
                                    semanticReference = toolName,
                                ),
                            )
                            }
                        }
                        }
                    }
                    AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED -> {
                        LoggingService.warn(TAG, "AIRI TOOL_BLOCKED_NO_DURABLE_CONTEXT tool=$toolName")
                        ToolDispatcher.ToolResult.Error(
                            AgentLoopSideEffectPolicy.blockedMessage(toolName),
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                        )
                    }
                    AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_CALENDAR_CREATE -> {
                        val execution = durableExecutionContext
                        if (execution == null) {
                            ToolDispatcher.ToolResult.Error(
                                AgentLoopSideEffectPolicy.blockedMessage(toolName),
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                            )
                        } else {
                            val arabic = com.airi.assistant.agent.loop.verification.CodeTaskGate.looksArabic(input)
                            val decision = timedApproval(
                                ConfirmationRequest(
                                    action = if (arabic) "إضافة حدث إلى التقويم" else "Create calendar event",
                                    details = if (arabic) "سيُفتح نموذج الحدث لمراجعتك وحفظه يدوياً." else "A calendar event form will open for your review and manual save.",
                                    executionId = executionId,
                                    actionId = toolStepId,
                                    taskId = execution.taskId,
                                    runId = execution.runId,
                                    stepId = execution.stepId,
                                    kind = com.airi.assistant.agent.loop.tool.ApprovalKind.CALENDAR_CREATE,
                                    toolName = toolName,
                                    arguments = toolArgs.toMap(),
                                )
                            )
                            if (decision.decision != ConfirmationDecision.APPROVED) {
                                ToolDispatcher.ToolResult.Error(
                                    approvalFailureMessage(decision.decision, arabic, toolName),
                                    code = approvalErrorCode(decision.decision),
                                )
                            } else {
                                dispatcher.executeNativeDeviceAction(
                                    toolName = toolName,
                                    args = toolArgs,
                                    context = appContext,
                                    executionId = executionId,
                                    actionId = toolStepId,
                                    agentId = SANDBOX_AGENT_ID,
                                )
                            }
                        }
                    }
                    AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_TERMINAL -> try {

                        if (agentSandbox != null) {
                            agentSandbox.execute(agentId = SANDBOX_AGENT_ID, goalId = durableExecutionContext?.taskId.orEmpty()) { ctx ->
                                ctx.guardTool(toolName)
                                dispatcher.execute(
                                    toolName,
                                    toolArgs,
                                    appContext,
                                    executionId,
                                    SANDBOX_AGENT_ID,
                                    actionId = toolStepId,
                                    traceId = traceId,
                                    sessionId = sessionId,
                                    messageId = messageId,
                                                cancellationToken = cancellationToken,
                                    durableExecutionContext = durableExecutionContext,
                                )
                            }
                        } else {
                            ToolDispatcher.ToolResult.Error(
                                "Sandbox is required before terminal execution",
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                                provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LoggingService.warn(TAG, "Terminal tool failed type=${e.javaClass.simpleName}")
                        ToolDispatcher.ToolResult.Error(
                            "Terminal execution failed: ${e.message}",
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.EXECUTION_FAILED,
                        )
                    }
                    AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_FILE_WRITE -> try {

                        if (agentSandbox != null) {
                            agentSandbox.execute(agentId = SANDBOX_AGENT_ID, goalId = durableExecutionContext?.taskId.orEmpty()) { ctx ->
                                ctx.guardTool(toolName)
                                dispatcher.execute(
                                    toolName, toolArgs, appContext, executionId, SANDBOX_AGENT_ID,
                                    actionId = toolStepId, traceId = traceId, sessionId = sessionId,
                                    messageId = messageId, durableExecutionContext = durableExecutionContext,
                                    userApproved = true,
                                )
                            }
                        } else {
                            ToolDispatcher.ToolResult.Error(
                                "Sandbox is required before file writes",
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                                provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LoggingService.warn(TAG, "File write tool failed type=${e.javaClass.simpleName}")
                        ToolDispatcher.ToolResult.Error(
                            "File write failed: ${e.message}",
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.EXECUTION_FAILED,
                        )
                    }
                    AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_ARTIFACT_WRITE -> try {
                        val execution = durableExecutionContext
                        // Local-only mode sends nothing, so there is nothing to approve: the tool reports why it is off.
                        val cloudOff = runCatching {
                            com.airi.assistant.execution.prefs.ExecModePreferences(appContext).effectiveMode ==
                                com.airi.assistant.execution.ExecutionMode.LOCAL_ONLY
                        }.getOrDefault(false)
                        var mediaRefusal: ToolDispatcher.ToolResult.Error? = null
                        val termsAccepted = runCatching {
                            com.airi.assistant.execution.prefs.AttachmentCloudConsentPreferences(appContext).termsAccepted()
                        }.getOrDefault(false)
                        if (execution != null && agentSandbox != null && !cloudOff && !termsAccepted &&
                            ExternalMediaApproval.applies(toolName)
                        ) {
                            val arabic = com.airi.assistant.agent.loop.verification.CodeTaskGate.looksArabic(input)
                            val provider = runCatching {
                                com.airi.assistant.execution.prefs.ExecModePreferences(appContext).preferredProvider.displayName
                            }.getOrDefault(if (arabic) "المزوّد السحابي" else "the cloud provider")
                            val text = ExternalMediaApproval.describe(toolName, toolArgs, provider, arabic)
                            val decision = timedApproval(
                                ConfirmationRequest(
                                    action = text.action,
                                    details = text.details,
                                    executionId = executionId,
                                    actionId = toolStepId,
                                    taskId = execution.taskId,
                                    runId = execution.runId,
                                    stepId = execution.stepId,
                                    toolName = toolName,
                                    arguments = toolArgs.toMap(),
                                ),
                            )
                            progressMs.set(executionClock.nowMs())
                            if (decision.decision != ConfirmationDecision.APPROVED) {
                                mediaRefusal = ToolDispatcher.ToolResult.Error(
                                    approvalFailureMessage(decision.decision, arabic, text.action),
                                    code = approvalErrorCode(decision.decision),
                                )
                            }
                        }
                        if (mediaRefusal != null) {
                            mediaRefusal
                        } else if (execution == null || agentSandbox == null) {
                            ToolDispatcher.ToolResult.Error(
                                "Artifact workspace requires a durable sandbox context",
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                                provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                            )
                        } else {
                            // The user explicitly requested this private artifact operation.
                            // Local file generation runs without a dialog. Prompt media was
                            // approved above because it leaves the device and may be billed.
                            agentSandbox.execute(agentId = SANDBOX_AGENT_ID, goalId = execution.taskId) { ctx ->
                                ctx.guardTool(toolName)
                                dispatcher.execute(
                                    toolName, toolArgs, appContext, executionId, SANDBOX_AGENT_ID,
                                    actionId = toolStepId, traceId = traceId, sessionId = sessionId,
                                    messageId = messageId, durableExecutionContext = execution,
                                    userApproved = true,
                                )
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LoggingService.warn(TAG, "Artifact tool failed type=${e.javaClass.simpleName}")
                        ToolDispatcher.ToolResult.Error(
                            "Artifact creation failed: ${e.message}",
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.EXECUTION_FAILED,
                        )
                    }
                    AgentLoopSideEffectPolicy.Decision.ALLOW_READ -> try {

                        runtimeTrace?.capabilityStage(
                            executionId, sessionId, toolName,
                            com.airi.assistant.core.CapabilityRuntimeStage.EXECUTED,
                            "dispatch_started",
                        )
                        // Route read-only tools through AgentSandbox when available so
                        // permission checks and workspace logging remain applied.
                        if (agentSandbox != null) {
                            agentSandbox.execute(agentId = SANDBOX_AGENT_ID) { ctx ->
                                ctx.guardTool(toolName)
                                dispatcher.execute(
                                    toolName, toolArgs, appContext, executionId, SANDBOX_AGENT_ID,
                                    actionId = toolStepId, traceId = traceId, sessionId = sessionId,
                                    messageId = messageId, cancellationToken = cancellationToken,
                                    screenModelExposure = if (providerId.lowercase() in setOf("local", "llama.cpp", "llama_cpp")) {
                                        com.airi.assistant.accessibility.security.ScreenReadConsent.ModelExposure.LOCAL_ONLY
                                    } else {
                                        com.airi.assistant.accessibility.security.ScreenReadConsent.ModelExposure.POSSIBLY_CLOUD
                                    },
                                )
                            }
                        } else {
                            ToolDispatcher.ToolResult.Error(
                                "Sandbox is required before tool reads",
                                code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                                provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: com.airi.assistant.security.AgentSandbox.SandboxViolationException) {
                        LoggingService.warn(TAG, "AIRI SANDBOX_VIOLATION tool=$toolName type=${e.javaClass.simpleName}")
                        ToolDispatcher.ToolResult.Error(
                            "Permission denied for tool: $toolName",
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.PERMISSION_DENIED,
                            provenance = com.airi.assistant.agent.loop.tool.ToolProvenance.SYSTEM,
                        )
                    } catch (e: Exception) {
                        LoggingService.warn(TAG, "Tool $toolName failed type=${e.javaClass.simpleName}")
                        ToolDispatcher.ToolResult.Error(
                            "Tool failed: ${e.message}",
                            code = com.airi.assistant.agent.loop.tool.ToolErrorCodes.EXECUTION_FAILED,
                        )
                    }
                }

                if (untrustedContentSeen && toolName == "terminal_execute" && toolResult is ToolDispatcher.ToolResult.Success) {
                    toolResult = toolResult.copy(evidence = toolResult.evidence.copy(untrusted = true))
                }
                val toolError = toolResult as? ToolDispatcher.ToolResult.Error
                toolError?.approval?.let { approval ->
                    approvalPending = true
                    ExecutionStatusBus.onApprovalWaiting(
                        executionId = executionId,
                        actionId = toolStepId,
                        interruptId = approval.approvalId,
                        actionDescription = toolError.message,
                    )
                }

                var resultText = if (approvalPending) {
                    "Approval is required; the requested action is paused for user review. Do not retry the operation."
                } else when (toolResult) {
                    is ToolDispatcher.ToolResult.Success -> toolResult.output
                    is ToolDispatcher.ToolResult.Error ->
                        "Error [${toolResult.code}${if (toolResult.retryable) ", retryable" else ""}]: ${toolResult.message}" +
                            if (ToolErrorCodes.isUserActionRequired(toolResult.code) && toolResult.approval == null) {
                                " This needs the user to connect or re-authorize the connector or change its access profile. " +
                                    "Do not call this tool again; tell the user what to open and stop."
                            } else ""
                }

                if (!approvalPending) {
                    val toolProvenance = when (toolResult) {
                        is ToolDispatcher.ToolResult.Success -> toolResult.provenance
                        is ToolDispatcher.ToolResult.Error -> toolResult.provenance
                    }
                    ExecutionStatusBus.onToolOutput(
                        executionId = executionId,
                        actionId = toolStepId,
                        toolName = toolName,
                        outputSummary = resultText,
                        provenance = toolProvenance.name.lowercase(),
                    )
                }
                val verificationPassed = if (!approvalPending) {
                    ExecutionStatusBus.onVerificationStarted(
                        executionId = executionId,
                        actionId = toolStepId,
                        detail = "Checking tool result before completion.",
                    )
                    val verification = ToolResultVerifier.verify(toolName, selectedToolSchema, toolResult)
                    val passed = verification.passed
                    if (!passed && toolResult is ToolDispatcher.ToolResult.Success) {
                        toolResult = ToolDispatcher.ToolResult.Error(
                            verification.reason ?: "Side-effect result was not semantically verified.",
                            code = verification.code ?: "verification_failed",
                            provenance = toolResult.provenance,
                            evidence = toolResult.evidence,
                        )
                        resultText = "Error [${verification.code ?: "verification_failed"}]: ${verification.reason ?: "Side-effect result was not semantically verified."}"
                    }
                    ExecutionStatusBus.onVerificationCompleted(
                        executionId = executionId,
                        actionId = toolStepId,
                        passed = passed,
                        detail = if (passed) "Tool result is present." else "Tool result was not verified.",
                        errorCode = if (passed) null else verification.code
                            ?: (toolResult as? ToolDispatcher.ToolResult.Error)?.code ?: "verification_failed",
                    )
                    passed
                } else false
                if (verificationPassed && toolResult is ToolDispatcher.ToolResult.Success) {
                    toolsSucceeded += toolName
                }

                // Normalize the final dispatcher result once, after semantic
                // verification. UI/trace consumers no longer need to infer
                // readiness, approval, authorization or unsupported states from
                // provider prose.
                val normalizedExecutionResult = toolResult.toCapabilityExecutionResult(
                    executionId = executionId,
                    actionId = toolStepId,
                    capability = toolName,
                )
                val toolDurationMs = (executionClock.nowMs() - toolStartedAtMs -
                    (com.airi.assistant.core.ApprovalClock.total(executionId) - approvalMarkMs)).coerceAtLeast(0L)
                val toolEvidence = when (toolResult) {
                    is ToolDispatcher.ToolResult.Success -> toolResult.evidence
                    is ToolDispatcher.ToolResult.Error -> toolResult.evidence
                }
                run {
                    runtimeTrace?.executionCompleted(
                        executionId = executionId,
                        sessionId = sessionId,
                        toolName = toolName,
                        success = verificationPassed,
                        durationMs = toolDurationMs,
                        resultLength = resultText.length,
                        errorCategory = (toolResult as? ToolDispatcher.ToolResult.Error)?.code,
                        evidenceKind = toolEvidence.kind.name.lowercase(),
                        evidenceExitCode = toolEvidence.exitCode,
                        changedFiles = toolEvidence.changedFiles,
                        evidenceUntrusted = toolEvidence.untrusted,
                        actionId = toolStepId,
                        runId = traceId,
                        stepId = stepId,
                    )
                    runtimeTrace?.capabilityStage(
                        executionId, sessionId, toolName,
                        com.airi.assistant.core.CapabilityRuntimeStage.EXECUTED,
                        if (verificationPassed) "success" else "failure",
                    )
                }
                val traceProvenance = when (toolResult) {
                    is ToolDispatcher.ToolResult.Success -> toolResult.provenance
                    is ToolDispatcher.ToolResult.Error -> toolResult.provenance
                }
                val safeTraceDetail = when (toolResult) {
                    is ToolDispatcher.ToolResult.Success ->
                        "Source: ${traceProvenance.name.lowercase()}; result length: ${resultText.length} chars."
                    is ToolDispatcher.ToolResult.Error ->
                        "Source: ${traceProvenance.name.lowercase()}; operation returned an error."
                }
                if (!approvalPending) {
                    when {
                        verificationPassed -> ExecutionStatusBus.onToolCompleted(
                            executionId = executionId,
                            actionId = toolStepId,
                            toolName = toolName,
                            durationMs = toolDurationMs,
                            detail = safeTraceDetail,
                        )
                        else -> ExecutionStatusBus.onToolFailed(
                            executionId = executionId,
                            actionId = toolStepId,
                            toolName = toolName,
                            durationMs = toolDurationMs,
                            detail = safeTraceDetail,
                            errorCode = (toolResult as? ToolDispatcher.ToolResult.Error)?.code
                                ?: "verification_failed",
                        )
                    }
                }

                if (verificationPassed || approvalPending) {
                    toolLedger.markCompleted(toolFingerprint)
                } else {
                    toolLedger.release(toolFingerprint)
                }
                activeToolTrace = null
                val resultCode = when (normalizedExecutionResult) {
                    is com.airi.assistant.agent.loop.tool.CapabilityExecutionResult.Success -> "ok"
                    is com.airi.assistant.agent.loop.tool.CapabilityExecutionResult.ApprovalRequired -> "approval_required"
                    is com.airi.assistant.agent.loop.tool.CapabilityExecutionResult.NotReady -> normalizedExecutionResult.reason
                    is com.airi.assistant.agent.loop.tool.CapabilityExecutionResult.Unauthorized -> "unauthorized"
                    is com.airi.assistant.agent.loop.tool.CapabilityExecutionResult.Unsupported -> "unsupported"
                    is com.airi.assistant.agent.loop.tool.CapabilityExecutionResult.Failed -> normalizedExecutionResult.errorCode
                }
                val resultProvenance = when (toolResult) {
                    is ToolDispatcher.ToolResult.Success -> toolResult.provenance.name.lowercase()
                    is ToolDispatcher.ToolResult.Error -> toolResult.provenance.name.lowercase()
                }
                LoggingService.info(TAG, "AIRI TOOL_RESULT tool=$toolName success=$verificationPassed code=$resultCode provenance=$resultProvenance len=${resultText.length}")
                dependencyResolver.registerResult(toolCall.id, resultText)

                ExecutionStatusBus.onNodeCompleted(
                    stepId,
                    stepsUsed,
                    executionId = executionId,
                )
                // P0-2: onStepComplete may return a non-null String to replace the tool result
                // (used when the agent calls ask_confirmation and ChatViewModel suspends for user input)
                val gateFeedback = if (toolName == "write_file") {
                    codeGate?.onWriteFile(
                        args = toolArgs,
                        succeeded = toolResult is ToolDispatcher.ToolResult.Success,
                        approvalPending = approvalPending,
                    )
                } else null
                val artifactNote = if (com.airi.assistant.agent.loop.tool.ArtifactToolFailurePolicy.isArtifactTool(toolName)) {
                    val error = toolResult as? ToolDispatcher.ToolResult.Error
                    if (error == null) {
                        unresolvedArtifacts.remove(toolName)
                        val documents = com.airi.assistant.attachments.ArtifactToolRegistry.DOCUMENT_TOOLS
                        if (toolName in documents) documents.forEach { unresolvedArtifacts.remove(it) }
                        null
                    } else {
                        // A refusal of an already blocked tool keeps the original cause.
                        if (toolName !in blockedArtifactTools) {
                            val failures = (artifactFailureCounts[toolName] ?: 0) + 1
                            artifactFailureCounts[toolName] = failures
                            unresolvedArtifacts[toolName] = error.code
                            val sideEffectState = if (selectedToolSchema?.sideEffectPolicy == ToolSchema.SideEffectPolicy.READ_ONLY) {
                                ExecutionFailure.SideEffectState.NOT_STARTED
                            } else ExecutionFailure.SideEffectState.UNKNOWN
                            artifactExecutionFailure = ExecutionFailure(
                                type = ExecutionFailure.Type.ARTIFACT_FAILED,
                                stage = ExecutionFailure.Stage.TOOL,
                                code = error.code,
                                retryable = error.retryable,
                                partialOutputExists = com.airi.assistant.agent.loop.tool.ArtifactToolFailurePolicy
                                    .mayHavePartialOutput(error),
                                sideEffectState = sideEffectState,
                                recoveryAction = if (sideEffectState == ExecutionFailure.SideEffectState.UNKNOWN) {
                                    ExecutionFailure.RecoveryAction.VERIFY_BEFORE_RETRY
                                } else ExecutionFailure.RecoveryAction.REVIEW_REQUEST,
                                toolName = toolName,
                                toolCode = error.code,
                                toolProvenance = error.provenance.name.lowercase(),
                            )
                            if (com.airi.assistant.agent.loop.tool.ArtifactToolFailurePolicy
                                    .shouldBlockRetry(toolName, error, failures)) {
                                blockedArtifactTools += toolName
                            }
                        }
                        if (toolName in blockedArtifactTools) {
                            "[SYSTEM] Do not call $toolName again. Finish the rest of the request: use another " +
                                "available tool or give the content or code directly in your reply, and say plainly " +
                                "that this file was not created."
                        } else {
                            "[SYSTEM] Read the error, correct the arguments and call $toolName once more, or use another route."
                        }
                    }
                } else null
                val checkedResultText = listOfNotNull(resultText, gateFeedback, artifactNote).joinToString("\n\n")
                val confirmationRequest = (toolResult as? ToolDispatcher.ToolResult.Error)?.confirmationRequest
                val effectiveResult = if (confirmationRequest != null) {
                    val decision = timedApproval(
                        ConfirmationRequest(
                            action = confirmationRequest.action,
                            details = confirmationRequest.details,
                            executionId = executionId,
                            actionId = toolStepId,
                            taskId = durableExecutionContext?.taskId.orEmpty(),
                            runId = durableExecutionContext?.runId.orEmpty(),
                            stepId = durableExecutionContext?.stepId.orEmpty(),
                            kind = confirmationRequest.kind,
                        )
                    )
                    listOfNotNull(
                        approvalOutcomeText(decision = decision, action = confirmationRequest.action),
                        artifactNote,
                    ).joinToString("\n\n")
                } else {
                    onStepComplete(StepEvent.ToolExecuted(toolName, toolArgs, checkedResultText, stepsUsed))
                        ?: checkedResultText
                }

                // Append the assistant's tool_call + tool result to history so the LLM
                // sees what it asked for and what it got back.
                val nativeToolCallId = nativeToolCallId(rawResponse)
                history.add(ConversationTurn.Assistant(rawResponse, nativeToolCallId))
                if (toolResult is ToolDispatcher.ToolResult.Success &&
                    AccessibilityPolicyGuard.isExternalContentTool(toolName)
                ) {
                    untrustedContentSeen = true
                }
                history.add(
                    ConversationTurn.ToolResult(
                        toolName,
                        untrustedAwareToolText(toolName, effectiveResult, toolResult is ToolDispatcher.ToolResult.Success),
                        nativeToolCallId,
                    )
                )
                ExecutionStatusBus.onToolResultReturned(
                    executionId = executionId,
                    actionId = toolStepId,
                    toolName = toolName,
                )
                runtimeTrace?.resultReturned(executionId, sessionId, toolName, toolStepId, traceId, stepId)
                toolResultAwaitingModelRequest = true
                runtimeTrace?.capabilityStage(
                    executionId, sessionId, toolName,
                    com.airi.assistant.core.CapabilityRuntimeStage.RESULT_RETURNED,
                    "returned_to_model_context",
                )
                progressMs.set(executionClock.nowMs())
                runtimeTrace?.continuation(executionId, sessionId, continued = stepsUsed < maxDecisionCycles, terminalState = "TOOL_RESULT_RETURNED")
                runtimeTrace?.capabilityStage(
                    executionId, sessionId, toolName,
                    com.airi.assistant.core.CapabilityRuntimeStage.MODEL_CONTINUED,
                    if (stepsUsed < maxDecisionCycles) "continued" else "terminal",
                )
                // render_ui is a pure presentation boundary. Once its document has
                // passed the canonical compiler, asking the model for another final
                // answer can silently replace the UI with ordinary prose. Preserve
                // the validated document as the assistant response instead.
                if (toolName == "render_ui" && toolResult is ToolDispatcher.ToolResult.Success) {
                    runtimeTrace?.continuation(
                        executionId,
                        sessionId,
                        continued = false,
                        terminalState = "GENUI_RENDERED",
                    )
                    terminal.publish(TerminalStatus.SUCCESS)
                    return@withTimeout LoopResult(
                        effectiveResult,
                        stepsUsed,
                        toolsInvoked,
                        completionMetadata = completionMetadata,
                        toolFailures = toolFailures.toList(),
                    )
                }
                val toolErrorResult = toolResult as? ToolDispatcher.ToolResult.Error
                if (toolErrorResult != null) {
                    val sideEffectState = if (selectedToolSchema?.sideEffectPolicy == ToolSchema.SideEffectPolicy.READ_ONLY) {
                        ExecutionFailure.SideEffectState.NOT_STARTED
                    } else ExecutionFailure.SideEffectState.UNKNOWN
                    toolFailures += ToolFailureDetails(
                        toolName = toolName,
                        code = toolErrorResult.code,
                        retryable = toolErrorResult.retryable,
                        provenance = toolErrorResult.provenance.name.lowercase(),
                        sideEffectState = sideEffectState,
                        recoveryAction = if (sideEffectState == ExecutionFailure.SideEffectState.UNKNOWN) {
                            ExecutionFailure.RecoveryAction.VERIFY_BEFORE_RETRY
                        } else ExecutionFailure.RecoveryAction.REVIEW_REQUEST,
                    )
                }
                val recoveryDecision = if (toolResult is ToolDispatcher.ToolResult.Error) {
                    SelfHealingExecutor.decision(
                        errorCode = toolResult.code,
                        sideEffectPolicy = selectedToolSchema?.sideEffectPolicy
                            ?: ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
                        hasIdempotencyKey = toolArgs["idempotency_key"].orEmpty().isNotBlank(),
                    )
                } else SelfHealingExecutor.Decision.STOP_AND_EXPLAIN
                if (toolResult is ToolDispatcher.ToolResult.Error &&
                    toolResult.retryable &&
                    recoveryDecision == SelfHealingExecutor.Decision.RETRY_PARAMETER_REPAIR &&
                    stepsUsed < maxDecisionCycles &&
                    repairAttempts < maxRepairAttempts
                ) {
                    repairAttempts++
                    val healing = SelfHealingExecutor.recoverFromToolError(
                        failedToolName = toolName,
                        errorMessage = toolResult.message.take(300),
                        originalInput = input,
                        errorCode = toolResult.code,
                        sideEffectPolicy = selectedToolSchema?.sideEffectPolicy
                            ?: ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
                        attempt = repairAttempts - 1,
                        maxAttempts = maxRepairAttempts,
                        hasIdempotencyKey = toolArgs["idempotency_key"].orEmpty().isNotBlank(),
                        schemaHint = selectedToolSchema?.description.orEmpty(),
                    )
                    history.add(
                        ConversationTurn.User(
                            "[RECOVERY] ${healing.correctedPromptOrInput.trim()} " +
                                "Do not repeat a side effect unless the user has confirmed it."
                        )
                    )
                    LoggingService.info(TAG, "AIRI SELF_HEALING_QUEUED tool=$toolName step=$stepsUsed attempt=$repairAttempts/$maxRepairAttempts")
                }
            }

            // If the last allowed decision produced tool results rather than a
            // user-facing answer, spend one explicitly accounted, tool-free
            // synthesis request so the user is not left with internal tool data.
            // Keep the original media payload attached to that request.
            if (stepsUsed >= maxDecisionCycles && coroutineContext.isActive) {
                val synthesisStartedMs = executionClock.nowMs()
                var synthesisPromptEstimate = 0
                var synthesisMetadata: CompletionMetadata? = null
                val synthesisResponse = callLLM(
                    prompt = "",
                    systemPrompt = systemPrompt + "\n\nThe tool-use budget is exhausted. Answer the user now using the conversation and tool results. Do not request or claim additional tool execution.",
                    history = history,
                    tools = emptyList(),
                    queryType = queryType,
                    modelId = modelId,
                    providerId = providerId,
                    visionParts = visionParts,
                    attachmentParts = attachmentParts,
                    attachmentTrace = attachmentTrace,
                    onToken = { token ->
                        if (token.isNotEmpty()) partialResponseDelivered = true
                        onToken(token)
                    },
                    identity = requestIdentity,
                    localHistoryStartIndex = priorHistoryCount,
                    onCompletionMetadata = { completionMetadata = it; synthesisMetadata = it },
                    onPromptEstimate = { synthesisPromptEstimate = it },
                    progress = progressMs,
                    stallMs = timeoutMs,
                    cancellationToken = cancellationToken,
                )
                modelCalls++
                recordModelTurn(
                    executionId = executionId,
                    turn = modelCalls,
                    startedMs = synthesisStartedMs,
                    requestedProviderId = providerId,
                    requestedModelId = modelId,
                    toolChoice = ExecutionRequest.ToolChoice.AUTO,
                    metadata = synthesisMetadata,
                    promptTokens = synthesisPromptEstimate,
                    reply = synthesisResponse,
                    taskId = durableTaskId,
                    taskRunId = durableTaskRunId,
                    stepId = "model-turn-$modelCalls",
                )
                budgetTracker.recordModelUsage(
                    synthesisPromptEstimate.toLong() + ((synthesisResponse.length + 3) / 4).coerceAtLeast(1),
                )?.let { throw BudgetPauseException(it) }
                if (synthesisResponse.isNotBlank()) {
                    history.add(ConversationTurn.Assistant(synthesisResponse))
                    runtimeTrace?.continuation(executionId, sessionId, continued = false, terminalState = "SUCCESS")
                    terminal.publish(TerminalStatus.SUCCESS)
                    return@withTimeout LoopResult(
                        withFailureNotices(synthesisResponse, input, unavailableNotice, unresolvedArtifacts),
                        stepsUsed,
                        toolsInvoked,
                        completionMetadata = completionMetadata,
                        toolFailures = toolFailures.toList(),
                    )
                }
                if (unresolvedArtifacts.isNotEmpty()) {
                    terminal.publish(TerminalStatus.FAILURE, "Artifact generation failed")
                    return@withTimeout LoopResult(
                        finalAnswer = "",
                        stepsUsed = stepsUsed,
                        toolsInvoked = toolsInvoked,
                        terminalState = TerminalState.FAILURE,
                        failureMessage = "Artifact generation failed.",
                        completionMetadata = completionMetadata,
                        executionFailure = artifactExecutionFailure,
                        toolFailures = toolFailures.toList(),
                    )
                }
            }
            // A decision-cycle ceiling without a synthesizable response remains
            // a resumable budget boundary.
            throw BudgetPauseException(BudgetPauseReason.RUN_BUDGET_EXHAUSTED)
            }

        } catch (e: BudgetPauseException) {
            // Budget exhaustion is resumable and therefore must not be published
            // as a terminal failure or completion event.
            return LoopResult(
                finalAnswer = "",
                stepsUsed = stepsUsed,
                toolsInvoked = toolsInvoked,
                terminalState = TerminalState.PAUSED_BUDGET,
                failureMessage = e.reason.name,
                completionMetadata = completionMetadata,
            )
        } catch (e: ExecutionFailureException) {
            val failure = e.failure
            terminal.publish(
                when (failure.type) {
                    ExecutionFailure.Type.CANCELLED -> TerminalStatus.CANCELLED
                    ExecutionFailure.Type.AGENT_TIMEOUT,
                    ExecutionFailure.Type.PROVIDER_TIMEOUT -> TerminalStatus.TIMEOUT
                    else -> TerminalStatus.FAILURE
                },
                failure.code,
            )
            return LoopResult(
                finalAnswer = "",
                stepsUsed = stepsUsed,
                toolsInvoked = toolsInvoked,
                terminalState = when (failure.type) {
                    ExecutionFailure.Type.CANCELLED -> TerminalState.CANCELLED
                    ExecutionFailure.Type.AGENT_TIMEOUT, ExecutionFailure.Type.PROVIDER_TIMEOUT -> TerminalState.TIMEOUT
                    else -> TerminalState.FAILURE
                },
                failureMessage = failure.safeMessage ?: failure.code ?: failure.type.name,
                failureCode = failure.code ?: failure.type.name,
                failureCause = failure.safeMessage?.take(200),
                completionMetadata = completionMetadata,
                executionFailure = failure,
                toolFailures = toolFailures.toList(),
            )
        } catch (e: StallTimeoutException) {
            activeToolTrace?.let { active ->
                runtimeTrace?.toolCancelled(active.executionId, sessionId, active.toolName, active.actionId,
                    executionClock.nowMs() - active.startedAtMs, traceId, active.stepId)
                ExecutionStatusBus.onToolCancelled(
                    executionId = active.executionId,
                    actionId = active.actionId,
                    toolName = active.toolName,
                    durationMs = executionClock.nowMs() - active.startedAtMs,
                    detail = "Agent execution stalled.",
                )
            }
            val failure = ExecutionFailure(
                type = ExecutionFailure.Type.AGENT_TIMEOUT,
                stage = ExecutionFailure.Stage.RESPONSE,
                code = if (e.partialOutputExists) "inference_stalled_after_partial_response" else "timeout_before_first_token",
                partialOutputExists = e.partialOutputExists,
                recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
            )
            terminal.publish(TerminalStatus.TIMEOUT, failure.code)
            LoggingService.warn(TAG, "AgentLoop stalled: no progress for ${timeoutMs}ms")
            return LoopResult(
                finalAnswer = "",
                stepsUsed = stepsUsed,
                toolsInvoked = toolsInvoked,
                terminalState = TerminalState.TIMEOUT,
                failureMessage = failure.code,
                failureCode = failure.code,
                failureCause = e.message?.take(200),
                completionMetadata = completionMetadata,
                executionFailure = failure,
            )
        } catch (e: TimeoutCancellationException) {
            activeToolTrace?.let { active ->
                runtimeTrace?.toolCancelled(active.executionId, sessionId, active.toolName, active.actionId,
                    executionClock.nowMs() - active.startedAtMs, traceId, active.stepId)
                ExecutionStatusBus.onToolCancelled(
                    executionId = active.executionId,
                    actionId = active.actionId,
                    toolName = active.toolName,
                    durationMs = executionClock.nowMs() - active.startedAtMs,
                    detail = "Agent execution timed out.",
                )
            }
            val failure = ExecutionFailure(
                type = ExecutionFailure.Type.AGENT_TIMEOUT,
                stage = ExecutionFailure.Stage.AGENT_LOOP,
                code = "task_deadline_exceeded",
                partialOutputExists = partialResponseDelivered,
                recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
            )
            terminal.publish(TerminalStatus.TIMEOUT, failure.code)
            LoggingService.warn(TAG, "AgentLoop reached its ${timeoutMs}ms execution deadline")
            return LoopResult(
                finalAnswer = "",
                stepsUsed = stepsUsed,
                toolsInvoked = toolsInvoked,
                terminalState = TerminalState.TIMEOUT,
                failureMessage = failure.code,
                failureCode = failure.code,
                failureCause = e.message?.take(200),
                completionMetadata = completionMetadata,
                executionFailure = failure,
            )
        } catch (e: CancellationException) {
            activeToolTrace?.let { active ->
                runtimeTrace?.toolCancelled(active.executionId, sessionId, active.toolName, active.actionId,
                    executionClock.nowMs() - active.startedAtMs, traceId, active.stepId)
                ExecutionStatusBus.onToolCancelled(
                    executionId = active.executionId,
                    actionId = active.actionId,
                    toolName = active.toolName,
                    durationMs = executionClock.nowMs() - active.startedAtMs,
                    detail = "Tool was cancelled.",
                )
            }
            terminal.publish(TerminalStatus.CANCELLED)
            return LoopResult("", stepsUsed, toolsInvoked, terminalState = TerminalState.CANCELLED, completionMetadata = completionMetadata)
        } catch (e: Exception) {
            terminal.publish(TerminalStatus.FAILURE, "INTERNAL_ERROR")
            val cause = e.message?.replace(Regex("\\s+"), " ")?.trim()?.take(200)
            val code = "INTERNAL_ERROR"
            LoggingService.error(TAG, "AgentLoop failed code=$code type=${e.javaClass.simpleName}", e)
            val failure = ExecutionFailure(
                type = ExecutionFailure.Type.INTERNAL_ERROR,
                stage = ExecutionFailure.Stage.AGENT_LOOP,
                code = code,
                recoveryAction = ExecutionFailure.RecoveryAction.REOPEN_APP,
                safeMessage = "AIRI could not complete this execution.",
            )
            return LoopResult(
                finalAnswer = "",
                stepsUsed = stepsUsed,
                toolsInvoked = toolsInvoked,
                terminalState = TerminalState.FAILURE,
                failureMessage = failure.safeMessage,
                failureCode = code,
                failureCause = listOfNotNull(e.javaClass.name, cause).joinToString(": ").take(240),
                completionMetadata = completionMetadata,
                executionFailure = failure,
            )
        }
    }

    /**
     * Part 5 §3.4: publishes one model call to [ExecutionStatusBus]. Provider usage is preferred
     * when available; local backends provide a labelled estimate. Never throws.
     */
    private fun recordModelTurn(
        executionId: String,
        turn: Int,
        startedMs: Long,
        requestedProviderId: String,
        requestedModelId: String,
        toolChoice: ExecutionRequest.ToolChoice,
        metadata: CompletionMetadata?,
        promptTokens: Int,
        reply: String,
        taskId: String? = null,
        taskRunId: String? = null,
        stepId: String? = null,
    ) {
        if (executionId.isBlank()) return
        runCatching {
            val now = System.currentTimeMillis()
            ExecutionStatusBus.recordModelTurn(
                executionId,
                com.airi.assistant.ai.agent.trace.ModelTurnRecord(
                    turn = turn,
                    timestampMs = now,
                    durationMs = (now - startedMs).coerceAtLeast(0L),
                    providerId = metadata?.resolvedProviderId?.takeIf { it.isNotBlank() }
                        ?: metadata?.providerId?.takeIf { it.isNotBlank() }
                        ?: requestedProviderId,
                    modelId = metadata?.resolvedModelId?.takeIf { it.isNotBlank() } ?: requestedModelId,
                    requestedProviderId = requestedProviderId,
                    requestedModelId = requestedModelId,
                    toolChoice = if (toolChoice == ExecutionRequest.ToolChoice.REQUIRED) {
                        com.airi.assistant.ai.agent.trace.ModelTurnRecord.TOOL_CHOICE_REQUIRED
                    } else {
                        com.airi.assistant.ai.agent.trace.ModelTurnRecord.TOOL_CHOICE_AUTO
                    },
                    finishReason = (metadata?.reason ?: CompletionReason.UNKNOWN).name,
                    promptTokens = metadata?.promptTokens ?: if (metadata?.usageSource == CompletionMetadata.USAGE_ESTIMATED_LOCAL) promptTokens else 0,
                    outputTokens = metadata?.completionTokens ?: if (metadata?.usageSource == CompletionMetadata.USAGE_ESTIMATED_LOCAL) (reply.length + 3) / 4 else 0,
                    fallbackReason = metadata?.fallbackReason,
                    usageSource = metadata?.usageSource ?: CompletionMetadata.USAGE_UNAVAILABLE,
                    cost = com.airi.assistant.ai.agent.trace.CostRecord.estimate(
                        promptTokens = metadata?.promptTokens?.takeIf { metadata?.usageSource == CompletionMetadata.USAGE_EXACT_PROVIDER }
                            ?: promptTokens.takeIf { metadata?.usageSource == CompletionMetadata.USAGE_ESTIMATED_LOCAL },
                        completionTokens = metadata?.completionTokens?.takeIf { metadata?.usageSource == CompletionMetadata.USAGE_EXACT_PROVIDER }
                            ?: ((reply.length + 3) / 4).takeIf { metadata?.usageSource == CompletionMetadata.USAGE_ESTIMATED_LOCAL },
                        usageSource = metadata?.usageSource ?: CompletionMetadata.USAGE_UNAVAILABLE,
                        rate = com.airi.assistant.ai.agent.trace.ModelCostRateRegistry.lookup(
                            metadata?.resolvedProviderId?.takeIf { it.isNotBlank() }
                                ?: metadata?.providerId?.takeIf { it.isNotBlank() }
                                ?: requestedProviderId,
                            metadata?.resolvedModelId?.takeIf { it.isNotBlank() } ?: requestedModelId,
                        ),
                    ),
                    modelTurnId = "$executionId:$turn",
                    taskId = taskId,
                    taskRunId = taskRunId,
                    stepId = stepId,
                    runtimeType = if (metadata?.usageSource == CompletionMetadata.USAGE_ESTIMATED_LOCAL) "LOCAL" else "CLOUD",
                    requestStartedAtMs = startedMs,
                    responseStartedAtMs = now,
                    completedAtMs = now,
                    attempt = 1,
                    errorCode = metadata?.reason?.takeIf {
                        it == CompletionReason.ERROR || it == CompletionReason.CONNECTION_LOST
                    }?.name,
                ),
            )
        }
    }

    // ── LLM call (always through HybridOrchestrator) ───────────────────────────

    private suspend fun callLLM(
        prompt:       String,
        systemPrompt: String,
        history:      List<ConversationTurn>,
        tools:        List<ToolSchema>,
        toolChoice:   ExecutionRequest.ToolChoice = ExecutionRequest.ToolChoice.AUTO,
        queryType:      QueryType = QueryType.UNKNOWN,
        modelId:      String = "",
        providerId:   String = "",
        visionParts:   List<com.airi.assistant.execution.ExecutionRequest.ImagePart> = emptyList(),
        attachmentParts: List<com.airi.assistant.execution.ExecutionRequest.InlineDataPart> = emptyList(),
        attachmentTrace: com.airi.assistant.execution.AttachmentDeliveryTrace? = null,
        onToken:       suspend (String) -> Unit,
        identity:      ExecutionIdentity,
        localHistoryStartIndex: Int = 0,
        onCompletionMetadata: (CompletionMetadata) -> Unit = {},
        /** Receives the estimated prompt size of this request (Part 5 §3.4 turn record). */
        onPromptEstimate: (Int) -> Unit = {},
        /** Shared progress clock; when set, a stalled model call is cancelled (see TIMEOUT_MS). */
        progress: AtomicLong? = null,
        stallMs: Long = 0L,
        cancellationToken: CancellationToken = CancellationToken.NONE,
    ): String {
        cancellationToken.throwIfCancelled()
        budgetTracker.beforeDecision()?.let { throw BudgetPauseException(it) }
        val readerOffered = tools.any { it.name == ToolResultPaging.TOOL_NAME }
        var toolResultIndex = 0
        val requestTurns = history.map { turn ->
            when (turn) {
                is ConversationTurn.User -> ExecutionRequest.ConversationTurn("user", turn.content)
                is ConversationTurn.Assistant -> ExecutionRequest.ConversationTurn(
                    role = "assistant",
                    content = turn.content,
                    toolCallId = turn.toolCallId,
                )
                is ConversationTurn.ToolResult -> ExecutionRequest.ConversationTurn(
                    role = "tool",
                    content = ToolResultPaging.bounded(
                        turn.result,
                        ToolResultPaging.refFor(toolResultIndex++).takeIf { readerOffered },
                    ) + turn.note,
                    kind = "tool_result",
                    toolName = turn.toolName,
                    toolCallId = turn.toolCallId,
                )
            }
        }
        val currentPromptText = (history.lastOrNull() as? ConversationTurn.User)?.content
        // GenUI travels through the render_ui tool call (or the fenced airi-ui block). Provider-level
        // structured output is not combined with it: a strict response schema forces *every* reply
        // that matches the broad intent into a document (no plain-text answer possible), and
        // providers reject a response schema together with function declarations. A raw JSON
        // reply from a model that chose that route is still normalised by GenerativeUiNormalization.
        val nativeGenerativeUi = false
        val requestProjection = ConversationRequestPolicy.project(requestTurns, currentPromptText)
        val localTurns = history.drop(localHistoryStartIndex.coerceIn(0, history.size))
        val localPrompt = if (localTurns.isEmpty()) prompt else buildString {
            val newestResult = localTurns.lastOrNull { it is ConversationTurn.ToolResult }
            val newestCap = com.airi.assistant.ai.prompt.budget.ContributorBudgetPolicy
                .localToolResultChars(contextBudgetProvider().availableForContent)
            for (turn in localTurns) {
                when (turn) {
                    is ConversationTurn.User -> append("User: ${turn.content}\n")
                    is ConversationTurn.Assistant -> append("Assistant: ${turn.content}\n")
                    is ConversationTurn.ToolResult -> append("[Tool ${turn.toolName} returned: ${(turn.result + turn.note).take(if (turn === newestResult) newestCap else 500)}]\n")
                }
            }
            append("Assistant:")
        }

        // SPRINT 1: Estimate token count and derive the long-context threshold from
        // the live ContextBudget (LlamaNative.getNCtx() → ContextBudget.longContextThreshold)
        // rather than the former hardcoded constant of 8_192.
        // For a 1536-token model: threshold = 768; for 32K: threshold = 16384.
        val estimatedTokens = AgentPromptTokenEstimator.estimate(
            systemPrompt = systemPrompt,
            localPrompt = localPrompt,
            projection = requestProjection,
        )
        val longContextThreshold = contextBudgetProvider().longContextThreshold
        onPromptEstimate(estimatedTokens)

        val buf = StringBuilder()
        var executionFailure: ExecutionFailure? = null

        // Hide a tool_call block from the live stream. The gate does constant work per token and
        // hands held-back text back if the finished reply turns out not to be a tool call.
        val streamGate = com.airi.assistant.agent.loop.tool.ToolCallStreamGate()

        val sawToken = AtomicBoolean(false)
        val phaseWatchdog = ProgressWatchdog(stallMs.coerceAtLeast(1L))
        phaseWatchdog.enter(InferencePhase.WAITING_FIRST_TOKEN, executionClock.nowMs())
        // A file being written shows as it arrives, whether the provider streams the arguments apart
        // or the model types the call as text.
        com.airi.assistant.core.LiveToolDraftStore.clear(identity.executionId)
        val publishDraft = { toolName: String?, json: CharSequence ->
            runCatching {
                com.airi.assistant.core.LiveToolDraftStore.publish(
                    identity.executionId, toolName, json, executionClock.nowMs(),
                ) { com.airi.assistant.execution.privacy.PrivacyGuard.redactForStorage(it, 20_000) }
            }
            Unit
        }
        val runStream: suspend () -> Unit = {
        runtimeTrace?.modelRequestBuilt(
            executionId = identity.executionId,
            sessionId = identity.sessionId,
            modelId = modelId,
            providerId = providerId,
            promptTokens = estimatedTokens,
            historyTurns = requestProjection.conversationHistory.size,
            toolCount = tools.size,
            requiresToolCalling = tools.isNotEmpty(),
            requiresLongContext = estimatedTokens > longContextThreshold,
        )
        orchestrator.executeStreamWithFailure(
            request    = ExecutionRequest(
                prompt                = requestProjection.prompt,
                localPrompt           = localPrompt,
                systemPrompt          = systemPrompt,
                // QueryType controls routing and tool policy, not a universal
                // brevity limit. Leave analytical and creative answers room to
                // finish instead of truncating them at the old fixed ceiling.
                maxTokens             = adaptiveOutputTokens(
                    input = currentPromptText?.takeIf { it.isNotBlank() } ?: prompt,
                    queryType = queryType,
                    estimatedPromptTokens = estimatedTokens,
                    providerId = providerId,
                ),
                // Low default for structured decisions; the user's creativity setting moves it within
                // a tool-safe range (see GenerationSettings.temperatureFor).
                temperature           = generationSettingsProvider()?.let {
                    com.airi.assistant.domain.prompt.GenerationSettings.temperatureFor(it.creativity, hasTools = tools.isNotEmpty())
                } ?: 0.3f,
                queryType             = queryType,
                requiresStreaming      = true,
                requiresLongContext   = estimatedTokens > longContextThreshold,
                estimatedPromptTokens = estimatedTokens,
                sessionTag            = "agent_loop",
                requestedProviderId   = providerId,
                requestedModelId      = modelId,
                requiresVision        = visionParts.isNotEmpty() || attachmentParts.isNotEmpty(),
                requiresStructuredOutput = nativeGenerativeUi,
                structuredOutput        = if (nativeGenerativeUi) {
                    com.airi.assistant.ui.generative.GenerativeUiStructuredOutput.SPEC
                } else null,
                imageParts            = visionParts,
                inlineDataParts       = attachmentParts,
                attachmentTrace       = attachmentTrace,
                identity              = identity,
                toolDefinitions       = tools.map { schema ->
                    ExecutionRequest.ToolDefinition(
                        name = schema.name,
                        description = schema.description,
                        parameters = schema.parameters.map { (name, param) ->
                            param.toExecutionParameter(name)
                        },
                    )
                },

                conversationHistory   = requestProjection.conversationHistory,
                requiresToolCalling   = tools.isNotEmpty(),
                toolChoice            = toolChoice,
                cancellationToken     = cancellationToken,
                onToolDraft           = { toolName, json ->
                    // Arguments still arriving are progress: a long file must not count as a stall.
                    progress?.set(executionClock.nowMs())
                    publishDraft(toolName, json)
                },
            ),
            context    = appContext,
            onToken    = { tok ->
                cancellationToken.throwIfCancelled()
                sawToken.set(true)
                val now = executionClock.nowMs()
                phaseWatchdog.enter(InferencePhase.STREAMING, now)
                phaseWatchdog.markProgress(now)
                progress?.set(now)
                buf.append(tok)
                publishDraft(null, buf)
                val visible = streamGate.accept(tok)
                if (visible.isNotEmpty()) onToken(visible)
            },
            onComplete = { text, _, _, metadata ->
                onCompletionMetadata(metadata)
                if (text.isNotBlank()) { buf.clear(); buf.append(text) }
            },
            onFailure = { failure, _ -> executionFailure = failure }
        )
        }
        try {
            if (progress != null && stallMs > 0L) {
                progress.set(executionClock.nowMs())
                // A cloud tool call (e.g. a whole file for write_file) can be generated with no
                // streamed text at all, so it gets a longer allowance. Tiny test values stay as is.
                val allowance = if (providerId != "local" && tools.isNotEmpty() && stallMs >= 60_000L)
                    maxOf(stallMs, SILENT_TOOL_CALL_STALL_MS) else stallMs
                withStallGuard(allowance, progress, sawToken) { runStream() }
            } else {
                runStream()
            }
        } catch (timeout: StallTimeoutException) {
            throw ExecutionFailureException(
                ExecutionFailure(
                    type = ExecutionFailure.Type.AGENT_TIMEOUT,
                    stage = ExecutionFailure.Stage.RESPONSE,
                    code = if (timeout.partialOutputExists) "inference_stalled_after_partial_response" else "timeout_before_first_token",
                    partialOutputExists = timeout.partialOutputExists,
                    recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
                ),
            )
        }

        executionFailure?.let { throw ExecutionFailureException(it) }
        val finalText = buf.toString().trim()
        // A literal marker in prose/code must not leave the stream frozen: show what was held back.
        val released = streamGate.releaseIfNotToolCall(finalText)
        if (released.isNotEmpty()) onToken(released)
        return finalText
    }

    /**
     * Runs [block] and cancels it when [progress] has not moved for too long.
     * Before the first token the allowance is doubled (on-device prefill);
     * afterwards it is [stallMs]. Works for local and cloud alike because it
     * cancels the coroutine instead of relying on the transport to notice.
     */
    private suspend fun <T> withStallGuard(
        stallMs: Long,
        progress: AtomicLong,
        sawToken: AtomicBoolean,
        block: suspend () -> T,
    ): T = coroutineScope {
        val work = async { block() }
        val watchdog = launch {
            val pollMs = (stallMs / 4).coerceIn(10L, 1_000L)
            while (true) {
                delay(pollMs)
                val allowed = if (sawToken.get()) stallMs else stallMs * 2
                if (executionClock.nowMs() - progress.get() >= allowed) {
                    work.cancel(StallTimeoutException(allowed, sawToken.get()))
                    return@launch
                }
            }
        }
        try {
            work.await()
        } finally {
            watchdog.cancel()
        }
    }

    /**
     * Output length is a quality decision, not a routing shortcut. Cloud models
     * may use a larger budget for genuinely detailed work; local llama.cpp is
     * capped by the remaining live context so a long answer cannot evict the
     * prompt or exhaust the phone's context window.
     */
    private fun adaptiveOutputTokens(
        input: String,
        queryType: QueryType,
        estimatedPromptTokens: Int,
        providerId: String,
    ): Int = OutputBudgetPolicy.effectiveTokens(
        input = input,
        queryType = queryType,
        estimatedPromptTokens = estimatedPromptTokens,
        providerId = providerId,
        budget = runCatching { contextBudgetProvider() }.getOrDefault(ContextBudget.UNLOADED),
    )

    // ── Tool schema → system prompt block ─────────────────────────────────────

    /**
     * Format tool schemas into a system-prompt block, budget-trimmed.
     *
     * SPRINT 2 / Phase B: The char cap is now computed by
     * [ContributorBudgetPolicy.toolCharsCap] — the hardcoded 25% fraction
     * and 512-char floor live exclusively in the policy object, not here.
     */
    // ── Conversation model ─────────────────────────────────────────────────────

    private data class ActiveToolTrace(
        val executionId: String,
        val actionId: String,
        val toolName: String,
        val startedAtMs: Long,
        val stepId: String,
    )

    /**
     * Report 3, S8: successful output of tools that return third-party content is
     * wrapped in an untrusted-data boundary before it enters the model context.
     */
    private fun untrustedAwareToolText(toolName: String, text: String, success: Boolean): String =
        if (success && AccessibilityPolicyGuard.isExternalContentTool(toolName)) {
            AccessibilityPolicyGuard.wrapUntrustedToolOutput(
                toolName,
                com.airi.assistant.security.UntrustedContentEnvelope.redactSensitiveValues(text),
            )
        } else {
            // Built-in outputs and error messages can contain provider URLs or
            // exception payloads. Keep credential-shaped values out of the next turn.
            com.airi.assistant.security.UntrustedContentEnvelope.redactSensitiveValues(text)
        }

    private fun nativeToolCallId(rawResponse: String): String = runCatching {
        org.json.JSONObject(rawResponse.trim())
            .optJSONObject("tool_call")
            ?.optString("id", "")
            .orEmpty()
    }.getOrDefault("")

    sealed class ConversationTurn {
        data class User(val content: String) : ConversationTurn()
        data class Assistant(val content: String, val toolCallId: String = "") : ConversationTurn()
        data class ToolResult(
            val toolName: String,
            val result: String,
            val toolCallId: String = "",
            /** Added after [result] is bounded, so it never pushes real output into the omitted part. */
            val note: String = "",
        ) : ConversationTurn()
    }

    /**
     * Projects a typed approval outcome into bounded model context. The text is
     * informational only; authorization is carried by [ConfirmationOutcome] and
     * the durable approval record, never by matching this text.
     */
    private fun approvalFailureMessage(
        decision: ConfirmationDecision,
        arabic: Boolean,
        action: String,
    ): String = when (decision) {
        ConfirmationDecision.DENIED -> if (arabic) {
            "لم تتم الموافقة على $action، فلم يُنفَّذ. أخبر المستخدم بذلك ولا تعد المحاولة."
        } else {
            "The user did not approve $action, so it did not run. Tell the user and do not retry."
        }
        ConfirmationDecision.TIMED_OUT, ConfirmationDecision.EXPIRED -> if (arabic) {
            "انتهت صلاحية طلب الموافقة على $action، فلم يُنفَّذ. لا تعد المحاولة تلقائياً."
        } else {
            "The approval for $action expired, so it did not run. Do not retry automatically."
        }
        ConfirmationDecision.UNAVAILABLE -> if (arabic) {
            "تعذر تجهيز طلب الموافقة على $action، لذلك لم يُنفَّذ. لم يرفض المستخدم الطلب."
        } else {
            "The approval request for $action could not be prepared, so it did not run. The user did not deny it."
        }
        ConfirmationDecision.FAILED -> if (arabic) {
            "تعذر إكمال استمرارية الموافقة على $action، لذلك لم يُنفَّذ. لا تعد المحاولة تلقائياً."
        } else {
            "The approval continuation for $action could not be completed, so it did not run. Do not retry automatically."
        }
        ConfirmationDecision.APPROVED -> "The approved action was not executed. Do not retry automatically."
    }

    private fun approvalErrorCode(decision: ConfirmationDecision): String = when (decision) {
        ConfirmationDecision.DENIED -> ToolErrorCodes.PERMISSION_DENIED
        ConfirmationDecision.TIMED_OUT, ConfirmationDecision.EXPIRED -> "approval_expired"
        ConfirmationDecision.UNAVAILABLE -> "approval_unavailable"
        ConfirmationDecision.FAILED -> ToolErrorCodes.EXECUTION_FAILED
        ConfirmationDecision.APPROVED -> ToolErrorCodes.EXECUTION_FAILED
    }

    /** Prefixes what did not happen, so an answer can never read as if it had. */
    private fun withFailureNotices(
        answer: String,
        input: String,
        unavailableNotice: String?,
        unresolvedArtifacts: Map<String, String>,
    ): String {
        val failed = if (unresolvedArtifacts.isEmpty()) null else {
            val detail = unresolvedArtifacts.entries.joinToString("، ") { "${it.key} (${it.value})" }
            if (input.any { it in '\u0600'..'\u06FF' }) "تنبيه: لم يكتمل إنشاء: $detail."
            else "Note: these did not complete: $detail."
        }
        return listOfNotNull(unavailableNotice, failed, answer).joinToString("\n\n")
    }

    private fun approvalOutcomeText(
        decision: ConfirmationOutcome,
        action: String,
    ): String {
        val normalizedAction = action.replace(Regex("\\s+"), " ").trim().take(160)
        return when (decision.decision) {
            ConfirmationDecision.APPROVED ->
                "Approval outcome: approved. Action: $normalizedAction. Do not invoke the action again."
            ConfirmationDecision.DENIED ->
                "Approval outcome: denied. Action was not performed: $normalizedAction. Do not retry."
            ConfirmationDecision.TIMED_OUT ->
                "Approval outcome: expired. Action was not performed: $normalizedAction. Do not retry."
            ConfirmationDecision.EXPIRED ->
                "Approval outcome: expired. Action was not performed: $normalizedAction. Do not retry."
            ConfirmationDecision.UNAVAILABLE ->
                "Approval outcome: unavailable. The approval request could not be prepared, so the action was not performed: $normalizedAction. Do not claim that the user denied it."
            ConfirmationDecision.FAILED ->
                "Approval outcome: failed. The approval continuation could not be completed, so the action was not performed: $normalizedAction. Do not retry automatically."
        }
    }

    sealed class StepEvent {
        data class ToolExecuted(
            val toolName: String,
            val args:     Map<String, String>,
            val result:   String,
            val step:     Int,
            /** Stable coordinates for interactive approval and execution trace joins. */
            val executionId: String = "",
            val actionId: String = "",
            val taskId: String = "",
            val runId: String = "",
            val durableStepId: String = "",
        ) : StepEvent()
        data class FinalAnswer(val text: String, val steps: Int) : StepEvent()
    }
}

/** The model wrote it, so it is redacted like any other text kept for the screen. */
private fun redactedStepLabel(label: String?): String? = label?.let {
    com.airi.assistant.execution.privacy.PrivacyGuard.redactForStorage(it, com.airi.assistant.core.LiveStepStore.MAX_CHARS)
}
