package com.airi.assistant.connector

import com.airi.assistant.core.ExecutionTraceGateway
import com.airi.assistant.agent.durable.LedgerRecord
import com.airi.assistant.agent.durable.OperationIdentity
import com.airi.assistant.agent.durable.OperationLedger
import com.airi.assistant.agent.durable.DurableOperationStatus
import com.airi.assistant.domain.logging.LoggingService
import com.airi.assistant.ui.activity.ActivityCategory
import com.airi.assistant.ui.activity.ActivitySeverity
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class ConnectorRuntimeManager(
    private val registry: ConnectorRegistry,
    private val accessProfiles: ConnectorAccessProfileStore = InMemoryConnectorAccessProfileStore(),
    private val diagnosticsStore: ConnectorDiagnosticsStore = ConnectorDiagnosticsStore(),
    private val operationLedger: OperationLedger? = null,
    /** P1-11: shared approval step. Null keeps the previous behaviour (write actions stay blocked). */
    private val approvalGate: ConnectorApprovalGate? = null,
    /** Optional server gate; local-only connectors remain independent of Connection Manager. */
    private val connectionManager: com.airi.assistant.connector.oauth.broker.ConnectionManagerClient? = null,
    private val serverConnectionKeyFor: (String) -> com.airi.assistant.connector.oauth.broker.ConnectionKey? = { null },
) {
    private val TAG = "ConnectorRuntimeManager"

    data class InflightAction(val connectorId: String, val action: String, val startedMs: Long = System.currentTimeMillis())

    private val inflight = ConcurrentHashMap<String, InflightAction>()
    private val invocationSequence = AtomicLong(0L)
    private val inflightMutex = Mutex()
    private val _inflightActions = MutableStateFlow<List<InflightAction>>(emptyList())
    val inflightActions: StateFlow<List<InflightAction>> = _inflightActions.asStateFlow()
    private val _operationStates = MutableStateFlow<Map<Long, ConnectorOperationState>>(emptyMap())
    val operationStates: StateFlow<Map<Long, ConnectorOperationState>> = _operationStates.asStateFlow()
    /** Bounded, redacted request diagnostics for connector health surfaces. */
    val diagnostics: StateFlow<Map<String, ConnectorDiagnosticSnapshot>> = diagnosticsStore.snapshots
    /**
     * True when a not-yet-approved call to [action] can be turned into a durable user
     * approval instead of a dead-end refusal. Used by the tool bridge so write tools are
     * announced to the model only when they can actually complete after approval.
     */
    fun canRequestApproval(action: ConnectorAgentAction): Boolean =
        approvalGate != null && action.supportsApprovedContinuation

    suspend fun execute(connectorId: String, input: ConnectorInput, maxRetries: Int = 2, timeoutMs: Long = 20_000L): ConnectorOutput =
        executeInternal(connectorId, input, maxRetries, timeoutMs, approvedContinuation = false)

    /** Only the durable approval-resume path may request this; the adapter must validate its claimed continuation. */
    internal suspend fun executeApprovedContinuation(
        connectorId: String,
        input: ConnectorInput,
        maxRetries: Int = 0,
        timeoutMs: Long = 20_000L,
    ): ConnectorOutput = executeInternal(connectorId, input, maxRetries, timeoutMs, approvedContinuation = true)

    private suspend fun executeInternal(
        connectorId: String,
        input: ConnectorInput,
        maxRetries: Int,
        timeoutMs: Long,
        approvedContinuation: Boolean,
    ): ConnectorOutput {
        require(connectorId.isNotBlank()) { "connectorId must not be blank" }
        require(input.action.isNotBlank()) { "connector action must not be blank" }
        require(timeoutMs > 0L) { "timeoutMs must be positive" }
        if (registry.isExplicitlyDisconnected(connectorId)) {
            return ConnectorOutput.Failure("not_connected", "Connector '$connectorId' was explicitly disconnected", retryable = false)
        }
        var lifecycleToken = registry.lifecycleToken(connectorId)
        val connector = registry.get(connectorId)
            ?: return ConnectorOutput.Failure("not_found", "Connector '$connectorId' not registered")
        val declaredActions = connector.agentActions()
        val governedAction = if (input.authorizationActionId != null) {
            declaredActions.firstOrNull { it.id == input.authorizationActionId }
                ?: return ConnectorOutput.Failure("permission_denied", "The requested authorization action is not declared")
        } else {
            val matching = declaredActions.filter { it.runtimeAction == input.action }
            if (matching.size > 1) {
                return ConnectorOutput.Failure("permission_denied", "An explicit authorization action is required for this connector call")
            }
            matching.singleOrNull()
        } ?: return ConnectorOutput.Failure(
            "undeclared_action", "The requested connector action has no authorization declaration and was not executed"
        )
        if (governedAction.runtimeAction != input.action) {
            return ConnectorOutput.Failure("permission_denied", "The requested action does not match its authorization declaration")
        }
        var needsNewApproval = false
        when (ConnectorAccessPolicy.evaluate(
            accessProfiles.get(governedAction.surfaceId ?: connectorId),
            governedAction,
            accessProfiles.deleteGranted(governedAction.surfaceId ?: connectorId),
        )) {
            ConnectorAccessDecision.ALLOWED -> Unit
            ConnectorAccessDecision.NOT_GRANTED -> return ConnectorOutput.Failure(
                "permission_denied", "No matching user access profile is granted for this connector action"
            )
            ConnectorAccessDecision.CONFIRMATION_REQUIRED -> {
                val execution = input.execution
                val mayResume = approvedContinuation && governedAction.supportsApprovedContinuation &&
                    input.authorizationActionId == governedAction.id && execution != null &&
                    execution.isComplete && !execution.continuationId.isNullOrBlank()
                if (mayResume) {
                    // The gate (when present) proves this is the exact claimed, unconsumed invocation.
                    if (approvalGate != null && !approvalGate.isClaimedContinuation(connectorId, input)) {
                        return ConnectorOutput.Failure(
                            "invalid_approved_continuation",
                            "The approved action is stale, consumed, or does not match this task step",
                            retryable = false,
                        )
                    }
                } else if (!approvedContinuation && canRequestApproval(governedAction)) {
                    needsNewApproval = true
                } else {
                    return ConnectorOutput.Failure(
                        "approval_required", "This action requires a typed approval flow and was not executed"
                    )
                }
            }
        }
        // P1-12: the user's profile allowing an action is not enough; the provider must
        // have actually granted the scopes the action needs. Unknown (adapter does not
        // report granted scopes) never blocks. Scope names are not secrets.
        val coverage = ConnectorScopeCoverage.evaluate(
            required = governedAction.requiredOAuthScopes,
            granted = connector.stateForAction(governedAction).takeIf { it.connected }?.grantedScopes,
        )
        if (coverage is ConnectorScopeCoverage.Missing) {
            return ConnectorOutput.Failure(
                "authorization_required",
                "Connector '$connectorId' is connected with limited permissions. Missing provider scopes: " +
                    coverage.scopes.joinToString(", ") + ". Re-authorize the connector to grant them.",
                retryable = false,
            )
        }
        validateInput(governedAction, input)?.let { (code, message) ->
            return ConnectorOutput.Failure(code, message, retryable = false)
        }
        // Only a call that already passed profile, provider-scope and input validation may ask
        // the user for approval: the user is never asked to approve something that cannot run.
        if (needsNewApproval) {
            return approvalGate!!.request(connectorId, governedAction, input)
        }
        val writeLedger = operationLedger != null && governedAction.permission != ConnectorPermissionLevel.READ
        var ledgerClaimVersion: Long? = null
        val ledgerOperationId = "connector:$connectorId:${input.execution?.idempotencyKey ?: input.actionId ?: input.executionId ?: input.action}"
        if (writeLedger) {
            val execution = input.execution
            val taskId = execution?.taskId ?: input.executionId.orEmpty().ifBlank { connectorId }
            val runId = execution?.runId ?: input.messageId.orEmpty().ifBlank { "unscoped" }
            val stepId = execution?.stepId ?: input.action
            val actionId = input.actionId ?: governedAction.id
            val key = execution?.idempotencyKey ?: OperationIdentity.idempotencyKey(taskId, runId, stepId, actionId)
            val payloadHash = OperationIdentity.payloadHash(input.params + mapOf("_action" to input.action, "_text" to input.text))
            val prepared = operationLedger!!.prepare(LedgerRecord(ledgerOperationId, taskId, runId, stepId, actionId, key, payloadHash, connectorId))
            if (prepared == null) return ConnectorOutput.Failure("unknown_outcome", "This connector write was already claimed and was not replayed.", retryable = false)
            ledgerClaimVersion = operationLedger.cas(
                ledgerOperationId,
                prepared.version,
                DurableOperationStatus.PREPARED,
                DurableOperationStatus.CLAIMED,
            )?.version
            if (ledgerClaimVersion == null)
                return ConnectorOutput.Failure("operation_claim_failed", "Connector write could not be claimed safely", retryable = false)
        }
        val operationId = invocationSequence.incrementAndGet()
        val key = "${connectorId}::${input.action}#$operationId"
        val requestStartedMs = System.currentTimeMillis()
        trackStart(key, InflightAction(connectorId, input.action))
        setOperationState(operationId, ConnectorOperationState.Running(operationId, connectorId, input.action))
        ExecutionTraceGateway.emitExecution(
            executionId = input.executionId,
            actionId = input.actionId ?: "connector:$connectorId:$operationId",
            phase = "started",
            message = "Executing '$connectorId' → ${input.action}",
            category = ActivityCategory.CONNECTOR,
        )
        return try {
            withTimeout(timeoutMs) {
                val serverKey = serverConnectionKeyFor(connectorId)
                if (connectionManager != null && serverKey != null) {
                    when (val serverHealth = connectionManager.health(serverKey)) {
                        is com.airi.assistant.connector.oauth.broker.BrokerCall.Success -> {
                            if (serverHealth.value.state !in SERVER_HEALTHY_STATES) {
                                return@withTimeout ConnectorOutput.Failure(
                                    "connection_not_healthy",
                                    "The server connection is not healthy",
                                    retryable = serverHealth.value.state == "DEGRADED",
                                )
                            }
                        }
                        is com.airi.assistant.connector.oauth.broker.BrokerCall.Failure -> return@withTimeout ConnectorOutput.Failure(
                            serverHealth.code,
                            "The server connection check did not pass",
                            retryable = serverHealth.retryable,
                        )
                    }
                }
                if (!ensureHealthy(connector, governedAction)) {
                    val actionState = connector.stateForAction(governedAction)
                    val authRequired = listOf(actionState.statusLine, actionState.errorMessage.orEmpty())
                        .any { it.contains("authoriz", ignoreCase = true) || it.contains("consent", ignoreCase = true) || it.contains("sign in", ignoreCase = true) }
                    return@withTimeout ConnectorOutput.Failure(
                        if (authRequired) "authorization_required" else "unhealthy",
                        if (authRequired) "Authorization is required for connector action '${governedAction.id}'" else "Connector '$connectorId' is not healthy after connection check",
                        // P1-10: an authorization failure is never retryable; only plain unhealthy is.
                        retryable = !authRequired
                    )
                }
                // A legitimate health reconnect advances the registry
                // generation. Capture that new token before the race check;
                // a disconnect after this point still changes it and is
                // rejected below.
                lifecycleToken = registry.lifecycleToken(connectorId)
                if (!registry.isExecutionAllowed(connectorId, lifecycleToken)) {
                    return@withTimeout ConnectorOutput.Failure(
                        "not_connected",
                        "Connector '$connectorId' changed lifecycle before execution",
                        retryable = false
                    )
                }
                // A retry after a transport failure is safe for reads, but can
                // duplicate a provider-side mutation when the provider already
                // accepted a POST and only its response was lost. Approval is
                // not an idempotency guarantee, so side-effecting actions are
                // deliberately single-attempt at this boundary.
                val retryBudget = if (governedAction.permission == ConnectorPermissionLevel.READ) {
                    maxRetries.coerceIn(0, MAX_RETRIES)
                } else {
                    0
                }
                executeWithRetry(connector, input, retryBudget)
            }.also { output ->
                if (writeLedger) operationLedger!!.cas(ledgerOperationId, ledgerClaimVersion!!, DurableOperationStatus.CLAIMED,
                    when (output) { is ConnectorOutput.Success, is ConnectorOutput.Streaming -> DurableOperationStatus.SUCCEEDED else -> DurableOperationStatus.FAILED },
                    safeError = (output as? ConnectorOutput.Failure)?.message.orEmpty())
                diagnosticsStore.record(connectorId, output, System.currentTimeMillis() - requestStartedMs)
                setOperationState(operationId, when (output) {
                    is ConnectorOutput.Success, is ConnectorOutput.Streaming -> ConnectorOperationState.Success(operationId)
                    is ConnectorOutput.ApprovalRequired -> ConnectorOperationState.AwaitingApproval(operationId, output.approvalId)
                    is ConnectorOutput.Failure -> ConnectorOperationState.Failed(operationId, output.code, output.message.take(MAX_ERROR_CHARS), output.retryable)
                })
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            ExecutionTraceGateway.emitExecution(
                executionId = input.executionId,
                actionId = input.actionId ?: "connector:$connectorId:$operationId",
                phase = "timeout",
                message = "'$connectorId' timed out after ${timeoutMs}ms",
                category = ActivityCategory.CONNECTOR,
                severity = ActivitySeverity.WARN,
            )
            // A timeout has an unknown outcome. Retrying blindly can duplicate a
            // mutation, so callers must opt into a contract-specific retry.
            setOperationState(operationId, ConnectorOperationState.TimedOut(operationId, timeoutMs))
            if (writeLedger) operationLedger!!.cas(ledgerOperationId, ledgerClaimVersion!!, DurableOperationStatus.CLAIMED, DurableOperationStatus.UNKNOWN, safeError = "timeout")
            ConnectorOutput.Failure("timeout", "Timed out after ${timeoutMs}ms; outcome is unknown", retryable = false).also {
                diagnosticsStore.record(connectorId, it, System.currentTimeMillis() - requestStartedMs)
            }
        } catch (e: CancellationException) {
            // Cancellation is a control-flow signal, never a retryable connector
            // failure. Re-throw it so ViewModel/agent cancellation reaches the
            // transport and the inflight action is cleaned up by finally.
            setOperationState(operationId, ConnectorOperationState.Cancelled(operationId))
            if (writeLedger) operationLedger!!.cas(
                ledgerOperationId,
                ledgerClaimVersion!!,
                DurableOperationStatus.CLAIMED,
                DurableOperationStatus.UNKNOWN,
                safeError = "cancelled",
            )
            throw e
        } catch (e: Exception) {
            // Exception text can contain provider URLs, request data, or other
            // implementation details. Keep it in logs only; the tool contract
            // exposes a stable, non-sensitive message to the agent and user.
            LoggingService.error(TAG, "Connector execution failed connector=$connectorId action=${input.action}", e)
            val safeMessage = "Connector execution failed before a confirmed result was received"
            setOperationState(operationId, ConnectorOperationState.Failed(operationId, "runtime_error", safeMessage, false))
            if (writeLedger) operationLedger!!.cas(
                ledgerOperationId,
                ledgerClaimVersion!!,
                DurableOperationStatus.CLAIMED,
                DurableOperationStatus.UNKNOWN,
                safeError = "runtime_error",
            )
            ConnectorOutput.Failure("runtime_error", safeMessage).also {
                diagnosticsStore.record(connectorId, it, System.currentTimeMillis() - requestStartedMs)
            }
        } finally { trackEnd(key) }
    }

    suspend fun broadcast(type: ConnectorType, input: ConnectorInput): Map<String, ConnectorOutput> = coroutineScope {
        registry.byType(type)
            .map { connector -> async { connector.id to execute(connector.id, input) } }
            .map { deferred -> deferred.await() }
            .toMap()
    }

    private suspend fun ensureHealthy(connector: Connector, action: ConnectorAgentAction): Boolean {
        val current = connector.state().value
        val checked = if (current.connected && current.healthy) current else registry.connect(connector.id)
        return checked.connected && checked.healthy && connector.stateForAction(action).let { it.connected && it.healthy }
    }

    /** Reject undeclared, malformed, or oversized input before connecting or invoking an adapter. */
    private fun validateInput(
        action: ConnectorAgentAction,
        input: ConnectorInput,
    ): Pair<String, String>? {
        if (input.text.isNotEmpty() && action.maxTextChars <= 0) {
            return "invalid_text" to "This connector action does not accept free-form text"
        }
        if (input.text.length > action.maxTextChars) {
            return "invalid_text" to "Text payload exceeds the ${action.maxTextChars}-character action limit"
        }
        if (action.textRequired && input.text.isBlank()) {
            return "invalid_text" to "This connector action requires a non-empty text payload"
        }
        val acceptedKeys = action.parameters.keys + action.fixedParams.keys
        val unexpectedKeys = input.params.keys - acceptedKeys
        if (unexpectedKeys.isNotEmpty()) {
            return "invalid_params" to "Undeclared parameter(s): ${unexpectedKeys.sorted().joinToString()}"
        }
        for ((key, fixedValue) in action.fixedParams) {
            if (input.params[key] != fixedValue) {
                return "invalid_params" to "Fixed connector parameter '$key' does not match its declaration"
            }
        }
        for ((key, declaration) in action.parameters) {
            val value = input.params[key]
            if (value == null) {
                if (declaration.required) return "invalid_params" to "Required parameter '$key' is missing"
                continue
            }
            if (declaration.required && value.isBlank()) {
                return "invalid_params" to "Required parameter '$key' must not be blank"
            }
            if (!matchesParameterType(value, declaration)) {
                return "invalid_params" to "Parameter '$key' does not match declared type '${declaration.type}' or its bounds"
            }
        }
        val binary = input.binary
        if (binary == null) {
            if (action.binaryRequired) return "invalid_binary" to "This connector action requires a binary payload"
        } else {
            if (action.maxBinaryBytes <= 0) {
                return "invalid_binary" to "This connector action does not accept binary payloads"
            }
            if (binary.isEmpty() || binary.size > action.maxBinaryBytes) {
                return "invalid_binary" to "Binary payload must be between 1 and ${action.maxBinaryBytes} bytes"
            }
        }
        return null
    }

    private fun matchesParameterType(value: String, declaration: ConnectorAgentParameter): Boolean =
        when (declaration.type.lowercase()) {
            "string", "text" -> declaration.maxLength?.let { value.length <= it } ?: true
            "int", "integer" -> value.toLongOrNull()?.let { number ->
                (declaration.minInt == null || number >= declaration.minInt) &&
                    (declaration.maxInt == null || number <= declaration.maxInt)
            } ?: false
            "number" -> value.toDoubleOrNull()?.let { number ->
                number.isFinite() &&
                    (declaration.minNumber == null || number >= declaration.minNumber) &&
                    (declaration.maxNumber == null || number <= declaration.maxNumber)
            } ?: false
            "boolean" -> value.equals("true", ignoreCase = true) || value.equals("false", ignoreCase = true)
            "object" -> runCatching { JSONObject(value) }.isSuccess
            "array" -> runCatching { JSONArray(value) }.isSuccess
            else -> false
        }

    private suspend fun executeWithRetry(connector: Connector, input: ConnectorInput, maxRetries: Int): ConnectorOutput {
        var last: ConnectorOutput = ConnectorOutput.Failure("not_started", "Never executed")
        for (attempt in 0..maxRetries) {
            last = try {
                connector.execute(input)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                LoggingService.error(TAG, "Connector adapter threw connector=${connector.id} action=${input.action}", e)
                ConnectorOutput.Failure(
                    "exception",
                    "Connector execution failed before a confirmed result was received",
                    retryable = true,
                )
            }
            when {
                last is ConnectorOutput.Success   -> {
                    ExecutionTraceGateway.emitExecution(
                        executionId = input.executionId,
                        actionId = input.actionId,
                        phase = "completed",
                        message = " '${connector.id}' ${input.action}",
                        category = ActivityCategory.CONNECTOR,
                    )
                    return last
                }
                last is ConnectorOutput.Streaming -> return last
                last is ConnectorOutput.ApprovalRequired -> {
                    ExecutionTraceGateway.emitExecution(
                        executionId = input.executionId,
                        actionId = input.actionId,
                        phase = "waiting_for_approval",
                        message = " '${connector.id}' is awaiting approval",
                        category = ActivityCategory.CONNECTOR,
                        severity = ActivitySeverity.WARN,
                    )
                    return last
                }
                last is ConnectorOutput.Failure && last.retryable && attempt < maxRetries -> {
                    val providerBackoffMs = last.retryAfterMs?.coerceIn(0L, MAX_RETRY_AFTER_MS)
                    val backoffMs = providerBackoffMs ?: (500L * (attempt + 1))
                    ExecutionTraceGateway.emitExecution(
                        executionId = input.executionId,
                        actionId = input.actionId,
                        phase = "retry_${attempt + 2}",
                        message = "Retrying '${connector.id}' (${attempt + 2}/${maxRetries + 1})",
                        category = ActivityCategory.CONNECTOR,
                        severity = ActivitySeverity.WARN,
                    )
                    delay(backoffMs)
                }
                else -> {
                    ExecutionTraceGateway.emitExecution(
                        executionId = input.executionId,
                        actionId = input.actionId,
                        phase = "failed",
                        message = " '${connector.id}' failed: ${(last as? ConnectorOutput.Failure)?.message?.take(60)}",
                        category = ActivityCategory.CONNECTOR,
                        severity = ActivitySeverity.ERROR,
                    )
                    return last
                }
            }
        }
        return last
    }

    private suspend fun trackStart(key: String, action: InflightAction) = inflightMutex.withLock {
        inflight[key] = action
        _inflightActions.value = inflight.values.toList()
    }

    private suspend fun trackEnd(key: String) = inflightMutex.withLock {
        inflight.remove(key)
        _inflightActions.value = inflight.values.toList()
    }

    private fun setOperationState(operationId: Long, state: ConnectorOperationState) {
        val next = _operationStates.value + (operationId to state)
        _operationStates.value = if (next.size <= MAX_OPERATION_HISTORY) next else
            next.toList().takeLast(MAX_OPERATION_HISTORY).toMap()
    }

    private companion object {
        val SERVER_HEALTHY_STATES = setOf("HEALTHY")
        const val MAX_RETRIES = 3
        const val MAX_RETRY_AFTER_MS = 60_000L
        const val MAX_OPERATION_HISTORY = 100
        const val MAX_ERROR_CHARS = 240
    }
}
