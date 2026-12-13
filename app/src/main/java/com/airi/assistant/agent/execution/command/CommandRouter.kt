package com.airi.assistant.agent.execution.command

import com.airi.core.planning.PlanStep
import com.airi.assistant.agent.subagent.AgentEvent
import com.airi.assistant.agent.subagent.SubAgentContext
import com.airi.assistant.agent.subagent.SubAgentRegistry
import com.airi.assistant.agent.subagent.SubAgentTraceAdapter
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.prefs.ExecModePreferences

object CommandRouter {


    suspend fun execute(step: PlanStep, traceContext: SubAgentContext? = null): CommandResult {

        return when (step) {
            is PlanStep.OpenApp -> {
                if (step.appName.isEmpty()) {
                    CommandResult(false, "Missing app name")
                } else {
                    AccessibilityAutomationRuntime.launchApp(step.appName)
                }
            }

            is PlanStep.Search -> {
                if (step.query.isEmpty()) {
                    CommandResult(false, "Missing search query")
                } else {
                    AccessibilityAutomationRuntime.search(step.query)
                }
            }

            is PlanStep.Click -> {
                if (step.targetText.isEmpty()) {
                    CommandResult(false, "Missing click target")
                } else {
                    AccessibilityAutomationRuntime.click(step.targetText)
                }
            }

            is PlanStep.Type -> {
                if (step.text.isEmpty()) {
                    CommandResult(false, "Missing text to type")
                } else {
                    AccessibilityAutomationRuntime.typeText(step.text)
                }
            }

            is PlanStep.Navigate -> {
                when (step.direction) {
                    PlanStep.Navigate.NavigationDirection.BACK    -> AccessibilityAutomationRuntime.performBack()
                    PlanStep.Navigate.NavigationDirection.HOME    -> AccessibilityAutomationRuntime.performHome()
                    PlanStep.Navigate.NavigationDirection.RECENTS -> AccessibilityAutomationRuntime.performRecents()
                }
            }

            is PlanStep.Wait -> {
                val durationMs = step.durationMs ?: 1000L
                kotlinx.coroutines.delay(durationMs)
                CommandResult(true, "Waited ${durationMs}ms")
            }

            is PlanStep.Scroll -> {
                when (step.direction) {
                    PlanStep.Scroll.ScrollDirection.UP    -> AccessibilityAutomationRuntime.scrollUp()
                    PlanStep.Scroll.ScrollDirection.DOWN  -> AccessibilityAutomationRuntime.scrollDown()
                    PlanStep.Scroll.ScrollDirection.LEFT  -> AccessibilityAutomationRuntime.scrollLeft()
                    PlanStep.Scroll.ScrollDirection.RIGHT -> AccessibilityAutomationRuntime.scrollRight()
                }
            }

            is PlanStep.Custom -> executeCustom(step, traceContext)
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Custom action execution — two-tier dispatch
    //
    //   Tier 1: SubAgentRegistry routing — compose the action + parameters into
    //           an input string and route through the same keyword-score pipeline
    //           used by the main chat path. Covers tool agents (calendar, alarms,
    //           research, code, etc.) transparently.
    //
    //   Tier 2: Explicit failure for unknown actions. No custom action may
    //           silently become an AccessibilityAutomationRuntime call.
    // ─────────────────────────────────────────────────────────────────────────

    private suspend fun executeCustom(step: PlanStep.Custom, traceContext: SubAgentContext?): CommandResult {
        val actionLower = step.action.lowercase().trim()

        // Conversational synthesis is not an execution alias; it only returns
        // model-provided text and never touches a device API.
        val synthesisResult: CommandResult? = when {
            actionLower == "synthesize" ||
            actionLower == "respond" ||
            actionLower == "converse" ||
            actionLower == "conversation" ||
            actionLower.startsWith("synthesize_") ||
            actionLower.startsWith("respond_") -> {
                val text = step.parameters["text"]
                    ?: step.parameters["content"]
                    ?: step.parameters["message"]
                    ?: step.parameters["response"]
                    ?: step.parameters.values.firstOrNull()
                    ?: ""
                if (text.isNotBlank()) CommandResult(true, text)
                else CommandResult(true, "custom:${step.action}:no-text")
            }
            else -> null
        }
        if (synthesisResult != null) {
            return synthesisResult
        }

        // ── Tier 1: SubAgentRegistry routing ──────────────────────────────────
        val routingInput = buildString {
            append(step.action.replace('_', ' '))
            if (step.parameters.isNotEmpty()) {
                append(" ")
                append(step.parameters.entries.joinToString(" ") { (k, v) -> "$k:$v" })
            }
        }
        val minimalContext = (traceContext ?: SubAgentContext(
            sessionId          = step.id,
            userId             = "command_router",
            worldState         = emptyMap(),
            grantedPermissions = SubAgentRegistry.activeCapabilities(),
            nestingDepth       = 1,
            dependencyResults  = step.parameters,
            // Security gate: honour the user's execution-mode preference so that
            // LOCAL_ONLY mode cannot be bypassed by graph steps routed here.
            privacyLevel       = resolvePrivacyLevel()
        )).copy(
            dependencyResults = step.parameters,
            parentId = traceContext?.parentId ?: step.id,
            actionId = traceContext?.actionId?.ifBlank { "command:${step.id}" }
                ?: "command:${step.id}",
        )
        val agent = SubAgentRegistry.route(routingInput, minimalContext)
        if (agent != null) {
            var resultText = ""
            var failed     = false
            var failReason = ""
            var terminalObserved = false
            val traceAdapter = SubAgentTraceAdapter(minimalContext, agent.capability.agentId)
            runCatching {
                agent.execute(routingInput, minimalContext).collect { event ->
                    traceAdapter.accept(event)
                    when (event) {
                        is AgentEvent.Complete     -> {
                            terminalObserved = true
                            resultText = event.result
                        }
                        is AgentEvent.PartialResult -> resultText += event.text
                        is AgentEvent.Failed       -> {
                            terminalObserved = true
                            failed = true
                            failReason = event.reason
                        }
                        else                       -> Unit
                    }
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) {
                    traceAdapter.cancelled()
                    throw e
                }
                failed = true; failReason = e.message ?: "agent exception"
            }
            if (!terminalObserved && !failed) {
                traceAdapter.timedOut()
                failed = true
                failReason = "Agent stream ended without a terminal result"
            }
            return if (failed) CommandResult(false, failReason)
            else CommandResult(true, resultText.ifBlank { "custom:${step.action}:done" })
        }

        // The TypedPlanGraph RecoveryBranch decides whether to abort the whole plan
        // (critical steps) or continue (non-critical steps) based on this signal.
        // Returning success here was masking real routing failures and making the
        // execution log misleading — a step that does nothing should not report success.
        return CommandResult(false, "UNKNOWN_ACTION:${step.action}")
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Reads the user's active [ExecutionMode] from [ExecModePreferences] and
     * maps it to the appropriate [SubAgentContext] privacy level.
     *
     * This prevents LOCAL_ONLY mode from being bypassed when graph steps are
     * routed through CommandRouter → SubAgentRegistry → cloud agents.
     *
     * Falls back to [SubAgentContext.PRIVACY_STANDARD] when context is
     * unavailable (e.g. during unit tests with no Application).
     */
    private fun resolvePrivacyLevel(): Int = runCatching {
        val ctx = ServiceLocator.context ?: return@runCatching SubAgentContext.PRIVACY_STANDARD
        val mode = ExecModePreferences(ctx).effectiveMode
        if (mode == ExecutionMode.LOCAL_ONLY) SubAgentContext.PRIVACY_MAXIMUM
        else SubAgentContext.PRIVACY_STANDARD
    }.getOrDefault(SubAgentContext.PRIVACY_STANDARD)
}
