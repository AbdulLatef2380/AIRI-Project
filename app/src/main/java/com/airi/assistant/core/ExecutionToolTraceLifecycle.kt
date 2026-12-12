package com.airi.assistant.core

/**
 * Admits one ordered tool-operation lifecycle per action within an execution.
 * Tool identity is immutable from request through terminal verification.
 */
class ExecutionToolTraceLifecycle {
    private var activeExecutionId: String? = null
    private val actions = mutableMapOf<String, Action>()

    private data class Action(
        val toolName: String,
        var stage: Stage = Stage.REQUESTED,
        var validationPassed: Boolean? = null,
        var approvalRequired: Boolean = false,
        var approvalDecided: Boolean = false,
        var approvalApproved: Boolean = false,
        var terminalSuccessful: Boolean? = null,
    )

    private enum class Stage { REQUESTED, VALIDATED, DISPATCHED, STARTED, OUTPUT, VERIFYING, VERIFIED, VERIFICATION_FAILED, TERMINAL }

    @Synchronized
    fun begin(executionId: String) {
        require(executionId.isNotBlank()) { "executionId is required" }
        activeExecutionId = executionId
        actions.clear()
    }

    @Synchronized
    fun reset() {
        activeExecutionId = null
        actions.clear()
    }

    @Synchronized
    fun admitRequest(executionId: String, actionId: String, toolName: String): Boolean {
        if (!belongsToActiveExecution(executionId) || !validActionId(actionId) || !validToolName(toolName)) return false
        if (actions.containsKey(actionId)) return false
        actions[actionId] = Action(toolName)
        return true
    }

    @Synchronized
    fun toolName(executionId: String, actionId: String): String? =
        if (belongsToActiveExecution(executionId)) actions[actionId]?.toolName else null

    @Synchronized
    fun admitValidated(executionId: String, actionId: String, toolName: String, passed: Boolean): Boolean {
        val action = actionFor(executionId, actionId, toolName) ?: return false
        if (action.stage != Stage.REQUESTED) return false
        action.validationPassed = passed
        action.stage = Stage.VALIDATED
        return true
    }

    @Synchronized
    fun requestApproval(executionId: String, actionId: String, toolName: String): Boolean {
        val action = actionFor(executionId, actionId, toolName) ?: return false
        if (action.stage !in setOf(Stage.VALIDATED, Stage.STARTED) ||
            action.validationPassed != true || action.approvalRequired
        ) return false
        action.approvalRequired = true
        return true
    }

    @Synchronized
    fun decideApproval(executionId: String, actionId: String, toolName: String, approved: Boolean): Boolean {
        val action = actionFor(executionId, actionId, toolName) ?: return false
        if (!action.approvalRequired || action.approvalDecided ||
            action.stage !in setOf(Stage.VALIDATED, Stage.STARTED)
        ) return false
        action.approvalDecided = true
        action.approvalApproved = approved
        return true
    }

    @Synchronized
    fun admitStart(executionId: String, actionId: String, toolName: String): Boolean {
        val action = actionFor(executionId, actionId, toolName) ?: return false
        if (action.stage != Stage.DISPATCHED || action.validationPassed != true) return false
        if (action.approvalRequired && (!action.approvalDecided || !action.approvalApproved)) return false
        action.stage = Stage.STARTED
        return true
    }

    @Synchronized
    fun admitDispatched(executionId: String, actionId: String, toolName: String): Boolean {
        val action = actionFor(executionId, actionId, toolName) ?: return false
        if (action.stage != Stage.VALIDATED || action.validationPassed != true) return false
        if (action.approvalRequired && (!action.approvalDecided || !action.approvalApproved)) return false
        action.stage = Stage.DISPATCHED
        return true
    }

    @Synchronized
    fun admitOutput(executionId: String, actionId: String, toolName: String): Boolean {
        val action = actionFor(executionId, actionId, toolName) ?: return false
        if (action.stage != Stage.STARTED ||
            (action.approvalRequired && (!action.approvalDecided || !action.approvalApproved))
        ) return false
        action.stage = Stage.OUTPUT
        return true
    }

    @Synchronized
    fun admitTerminal(executionId: String, actionId: String, toolName: String, successful: Boolean): Boolean {
        val action = actionFor(executionId, actionId, toolName) ?: return false
        if (action.stage !in setOf(Stage.STARTED, Stage.OUTPUT, Stage.VERIFIED, Stage.VERIFICATION_FAILED)) return false
        if (successful && action.stage !in setOf(Stage.OUTPUT, Stage.VERIFIED)) return false
        if (action.approvalRequired && (!action.approvalDecided || (successful && !action.approvalApproved))) return false
        action.terminalSuccessful = successful
        action.stage = Stage.TERMINAL
        return true
    }

    @Synchronized
    fun requireVerification(executionId: String, actionId: String, toolName: String): Boolean {
        val action = actionFor(executionId, actionId, toolName) ?: return false
        if (action.stage !in setOf(Stage.STARTED, Stage.OUTPUT)) return false
        action.stage = Stage.VERIFYING
        return true
    }

    @Synchronized
    fun completeVerification(
        executionId: String,
        actionId: String,
        toolName: String,
        passed: Boolean = true,
    ): Boolean {
        val action = actionFor(executionId, actionId, toolName) ?: return false
        if (action.stage != Stage.VERIFYING) return false
        action.stage = if (passed) Stage.VERIFIED else Stage.VERIFICATION_FAILED
        return true
    }

    @Synchronized
    fun isVerificationPassed(executionId: String, actionId: String): Boolean =
        belongsToActiveExecution(executionId) && actions[actionId]?.stage == Stage.VERIFIED

    private fun actionFor(executionId: String, actionId: String, toolName: String): Action? {
        if (!belongsToActiveExecution(executionId) || !validActionId(actionId) || !validToolName(toolName)) return null
        return actions[actionId]?.takeIf { it.toolName == toolName }
    }

    private fun belongsToActiveExecution(executionId: String): Boolean =
        executionId.isNotBlank() && executionId == activeExecutionId

    private fun validActionId(value: String): Boolean = value.isNotBlank() && value.length <= ExecutionTraceBuffer.MAX_ID_CHARS
    private fun validToolName(value: String): Boolean = value.matches(Regex("[A-Za-z0-9_.:-]{1,80}"))
}
