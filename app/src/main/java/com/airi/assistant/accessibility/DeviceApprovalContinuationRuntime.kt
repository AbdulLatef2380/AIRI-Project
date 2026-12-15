package com.airi.assistant.accessibility

import android.content.Context
import android.content.SharedPreferences
import com.airi.assistant.agent.durable.ApprovalContinuation
import com.airi.assistant.agent.durable.ApprovalContinuationStatus
import com.airi.assistant.agent.durable.ApprovalGrantScope
import com.airi.assistant.agent.durable.ApprovalResult
import com.airi.assistant.agent.durable.DurableTaskManager
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.durable.ResumableDeviceAction
import com.airi.assistant.agent.durable.TaskApprovalStatus
import com.airi.assistant.agent.loop.AgentLoopExecutionContext
import com.airi.assistant.agent.execution.command.AccessibilityAutomationRuntime
import com.airi.assistant.agent.loop.tool.ToolErrorCodes
import com.airi.assistant.agent.loop.tool.ToolDispatcher
import com.airi.assistant.core.ExecutionGovernanceAudit
import com.airi.assistant.core.ExecutionTraceGateway
import com.airi.assistant.core.GovernanceAuditType
import com.airi.assistant.security.prefs.SecurePrefs
import com.airi.assistant.security.ExecutionFirewall
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest
import java.util.UUID

/**
 * Durable, process-independent device action approval runtime.
 *
 * Only the non-sensitive descriptor is stored in Room. Exact arguments are kept
 * in an Android-Keystore-backed SecurePrefs store. An approved action is claimed
 * atomically before execution; a claimed action is never automatically retried,
 * because process death after the side effect may have an ambiguous outcome.
 */
class DeviceApprovalContinuationRuntime(
    context: Context,
    private val durableTaskManager: DurableTaskManager,
    private val executionFirewall: ExecutionFirewall,
) {
    private val appContext = context.applicationContext
    private val gson = Gson()
    private val payloadPrefs: SharedPreferences by lazy {
        SecurePrefs.open(appContext, PAYLOAD_STORE).prefs
    }

    data class Reconciliation(
        val approvalId: String,
        val continuationId: String,
        val reconciled: Boolean,
        val reason: String,
    )

    private data class DevicePayload(
        val approvalId: String,
        val continuationId: String,
        val taskId: String,
        val missionId: String,
        val projectId: String?,
        val executionId: String,
        val sourceRunId: String,
        val stepId: String,
        val sourceSessionId: String,
        val toolName: String,
        val arguments: Map<String, String>,
        val packageName: String,
        val targetFingerprint: String,
        val argumentsHash: String,
        val idempotencyKey: String,
    )

    /** Typed preparation result; infrastructure failure is not a user denial. */
    fun requestApprovalResult(
        execution: AgentLoopExecutionContext,
        toolName: String,
        arguments: Map<String, String>,
        executionId: String,
    ): ApprovalResult = runCatching {
        requestApproval(execution, toolName, arguments, executionId)
    }.fold(
        onSuccess = { approvalId ->
            approvalId?.let { ApprovalResult.Pending(it) }
                ?: ApprovalResult.Unavailable("device_approval_unavailable", recoverable = true)
        },
        onFailure = { ApprovalResult.Failed("device_approval_preparation_failed") },
    )

    /** Persist exact action data privately, then create and pause its task-owned approval. */
    fun requestApproval(
        execution: AgentLoopExecutionContext,
        toolName: String,
        arguments: Map<String, String>,
        executionId: String,
    ): String? {
        if (!execution.isStructurallyValid() || toolName !in DEVICE_TOOLS || !safeArguments(arguments)) return null
        val task = durableTaskManager.getTask(execution.taskId) ?: return null
        if (task.status != DurableTaskStatus.RUNNING ||
            task.currentRunId != execution.runId || task.currentStepId != execution.stepId ||
            task.missionId.orEmpty().ifBlank { task.id } != execution.missionId || task.projectId != execution.projectId
        ) return null
        val target = AccessibilityAutomationRuntime.targetFingerprint(toolName, arguments, appContext.packageName) ?: return null
        val approval = durableTaskManager.requestApproval(
            taskId = execution.taskId,
            action = "Device action: $toolName",
            description = "Exact action and target are protected by an encrypted continuation and one-time approval.",
            riskLevel = "HIGH",
            expiresInMs = APPROVAL_TTL_MS,
            runId = execution.runId,
            stepId = execution.stepId,
        ) ?: return null
        val continuationId = UUID.randomUUID().toString()
        val idempotencyKey = UUID.randomUUID().toString()
        val argumentsHash = hashArguments(arguments)
        val descriptor = ResumableDeviceAction(
            toolName = toolName,
            packageName = target.first,
            targetFingerprint = target.second,
            argumentsHash = argumentsHash,
            idempotencyKey = idempotencyKey,
        )
        val continuation = ApprovalContinuation(
            id = continuationId,
            approvalId = approval.id,
            taskId = execution.taskId,
            missionId = execution.missionId,
            projectId = execution.projectId,
            runId = execution.runId,
            stepId = execution.stepId,
            deviceAction = descriptor,
            expiresAtMs = approval.expiresAtMs,
        )
        val payload = DevicePayload(
            approvalId = approval.id,
            continuationId = continuationId,
            taskId = execution.taskId,
            missionId = execution.missionId,
            projectId = execution.projectId,
            executionId = executionId,
            sourceRunId = execution.runId,
            stepId = execution.stepId,
            sourceSessionId = execution.sourceSessionId,
            toolName = toolName,
            arguments = arguments.toSortedMap(),
            packageName = target.first,
            targetFingerprint = target.second,
            argumentsHash = argumentsHash,
            idempotencyKey = idempotencyKey,
        )
        val stored = runCatching {
            payloadPrefs.edit().putString(payloadKey(approval.id), gson.toJson(payload)).commit()
        }.getOrDefault(false)
        if (!stored || !durableTaskManager.pauseForApproval(execution.taskId, approval.id, continuation)) {
            runCatching {
                durableTaskManager.decideApproval(
                    approvalId = approval.id,
                    status = TaskApprovalStatus.REVOKED,
                    scope = ApprovalGrantScope.ONCE,
                    reason = "device_continuation_persistence_failed",
                )
            }
            removePayload(approval.id)
            return null
        }
        return approval.id
    }

    /** Resume only a durably approved action; pending, expired, or claimed records are excluded. */
    suspend fun resume(approvalId: String): ToolDispatcher.ToolResult? {
        val found = durableTaskManager.findApproval(approvalId) ?: return null
        val approval = found.second
        val pending = durableTaskManager.continuationForApproval(approvalId) ?: return null
        if (approval.status != TaskApprovalStatus.APPROVED ||
            pending.deviceAction == null || pending.status != ApprovalContinuationStatus.PENDING ||
            pending.isExpired() || approval.expiresAtMs <= System.currentTimeMillis()
        ) return null
        val payload = readPayload(approvalId)
        if (payload == null || !matchesPayload(pending, payload, approvalId)) {
            return claimAndFail(pending, approvalId, "device_payload_missing_or_invalid")
        }
        val preflightTarget = AccessibilityAutomationRuntime.targetFingerprint(
            payload.toolName,
            payload.arguments,
            appContext.packageName,
        ) ?: return null // Accessibility may connect later; do not consume an otherwise valid approval.
        if (preflightTarget.first != payload.packageName || preflightTarget.second != payload.targetFingerprint) {
            return claimAndFail(pending, approvalId, "device_target_changed_after_approval")
        }
        val claimed = durableTaskManager.claimApprovedContinuation(approvalId) ?: return null
        val claimedDevice = claimed.deviceAction ?: return finishFailure(claimed, approvalId, "claimed_device_descriptor_missing")
        val nowTarget = AccessibilityAutomationRuntime.targetFingerprint(payload.toolName, payload.arguments, appContext.packageName)
            ?: return finishFailure(claimed, approvalId, "device_target_unavailable_after_claim")
        val authorized = claimedDevice.packageName == nowTarget.first &&
            claimedDevice.targetFingerprint == nowTarget.second &&
            claimedDevice.argumentsHash == hashArguments(payload.arguments) &&
            claimedDevice.idempotencyKey == payload.idempotencyKey &&
            durableTaskManager.isClaimedDeviceActionContinuation(
                continuationId = claimed.id,
                taskId = claimed.taskId,
                missionId = claimed.missionId,
                projectId = claimed.projectId,
                runId = claimed.runId,
                stepId = claimed.stepId,
                toolName = payload.toolName,
                packageName = nowTarget.first,
                targetFingerprint = nowTarget.second,
                argumentsHash = hashArguments(payload.arguments),
                idempotencyKey = payload.idempotencyKey,
            )
        if (!authorized || payload.continuationId != claimed.id || payload.taskId != claimed.taskId ||
            payload.missionId != claimed.missionId || payload.projectId != claimed.projectId || payload.stepId != claimed.stepId
        ) return finishFailure(claimed, approvalId, "device_claim_ownership_or_target_mismatch")

        val execution = AgentLoopExecutionContext(
            taskId = claimed.taskId,
            missionId = claimed.missionId,
            projectId = claimed.projectId,
            runId = claimed.runId,
            stepId = claimed.stepId,
            agentId = AgentLoopExecutionContext.AGENT_LOOP_PRINCIPAL,
            sourceSessionId = payload.sourceSessionId,
        )
        val rawResult = try {
            executionFirewall.guard(AgentLoopExecutionContext.AGENT_LOOP_PRINCIPAL, payload.toolName)
            ToolDispatcher().execute(
                toolName = payload.toolName,
                args = payload.arguments,
                context = appContext,
                agentId = AgentLoopExecutionContext.AGENT_LOOP_PRINCIPAL,
                executionId = payload.executionId,
                actionId = approvalId,
                sessionId = payload.sourceSessionId,
                durableExecutionContext = execution,
                userApproved = true,
            )
        } catch (cancelled: CancellationException) {
            try {
                finishFailure(claimed, approvalId, "device_action_cancelled_after_claim")
            } catch (cleanupFailure: Exception) {
                cancelled.addSuppressed(cleanupFailure)
            } finally {
                removePayload(approvalId)
            }
            throw cancelled
        } catch (_: SecurityException) {
            ToolDispatcher.ToolResult.Error(
                "Approved device action is no longer authorized.",
                code = ToolErrorCodes.PERMISSION_DENIED,
            )
        } catch (_: Exception) {
            ToolDispatcher.ToolResult.Error("Approved device action failed safely.")
        }
        val success = rawResult is ToolDispatcher.ToolResult.Success
        val result = when (rawResult) {
            is ToolDispatcher.ToolResult.Success -> ToolDispatcher.ToolResult.Success(
                output = "The approved device action completed.",
                provenance = rawResult.provenance,
                evidence = rawResult.evidence.copy(semanticReference = payload.toolName),
            )
            is ToolDispatcher.ToolResult.Error -> ToolDispatcher.ToolResult.Error(
                message = "The approved device action did not complete.",
                code = rawResult.code,
                retryable = false,
                provenance = rawResult.provenance,
            )
        }
        val safeOutcome = if (success) "device_action_completed" else "device_action_failed"
        val finished = durableTaskManager.finishApprovalContinuation(claimed.id, safeOutcome, success)
        if (finished) {
            if (success) durableTaskManager.markStepCompleted(claimed.taskId, claimed.stepId)
            else durableTaskManager.markStepFailed(claimed.taskId, claimed.stepId, safeOutcome)
        }
        ExecutionTraceGateway.emitGovernance(
            ExecutionGovernanceAudit(
                type = GovernanceAuditType.APPROVAL_EXECUTED,
                decision = if (success) "EXECUTED" else "FAILED",
                actorId = "agent-runtime",
                reasonCode = safeOutcome,
                actionId = approvalId,
                executionId = payload.executionId,
                taskId = claimed.taskId,
                runId = claimed.runId,
                stepId = claimed.stepId,
                approvalId = approvalId,
                scope = payload.toolName,
            ),
        )
        removePayload(approvalId)
        return result
    }

    suspend fun resumeApprovedAfterRecovery(): List<Reconciliation> =
        durableTaskManager.approvedDeviceActionApprovalIds().mapNotNull { approvalId ->
            val continuation = durableTaskManager.continuationForApproval(approvalId) ?: return@mapNotNull null
            val result = resume(approvalId)
            Reconciliation(
                approvalId = approvalId,
                continuationId = continuation.id,
                reconciled = result is ToolDispatcher.ToolResult.Success,
                reason = when (result) {
                    is ToolDispatcher.ToolResult.Success -> "device_action_completed"
                    is ToolDispatcher.ToolResult.Error -> "device_action_failed"
                    null -> "device_runtime_not_ready_or_claim_unavailable"
                },
            )
        }

    private suspend fun claimAndFail(
        pending: ApprovalContinuation,
        approvalId: String,
        reason: String,
    ): ToolDispatcher.ToolResult.Error {
        val claimed = durableTaskManager.claimApprovedContinuation(approvalId)
            ?: return ToolDispatcher.ToolResult.Error("Approved device action could not be claimed.")
        return finishFailure(claimed, approvalId, reason)
    }

    private fun finishFailure(
        claimed: ApprovalContinuation,
        approvalId: String,
        reason: String,
    ): ToolDispatcher.ToolResult.Error {
        durableTaskManager.finishApprovalContinuation(claimed.id, reason, succeeded = false)
        durableTaskManager.markStepFailed(claimed.taskId, claimed.stepId, reason)
        removePayload(approvalId)
        ExecutionTraceGateway.emitGovernance(
            ExecutionGovernanceAudit(
                type = GovernanceAuditType.APPROVAL_EXECUTED,
                decision = "FAILED",
                actorId = "agent-runtime",
                reasonCode = reason,
                actionId = approvalId,
                taskId = claimed.taskId,
                runId = claimed.runId,
                stepId = claimed.stepId,
                approvalId = approvalId,
                scope = "device_action",
            ),
        )
        return ToolDispatcher.ToolResult.Error("Approved device action was not executed because its binding was no longer valid.")
    }

    private fun matchesPayload(
        continuation: ApprovalContinuation,
        payload: DevicePayload,
        approvalId: String,
    ): Boolean {
        val device = continuation.deviceAction ?: return false
        return payload.approvalId == approvalId && payload.continuationId == continuation.id &&
            payload.taskId == continuation.taskId && payload.missionId == continuation.missionId &&
            payload.projectId == continuation.projectId && payload.sourceRunId == continuation.runId &&
            payload.executionId.isNotBlank() &&
            payload.stepId == continuation.stepId && payload.toolName == device.toolName &&
            payload.packageName == device.packageName && payload.targetFingerprint == device.targetFingerprint &&
            payload.argumentsHash == device.argumentsHash && payload.argumentsHash == hashArguments(payload.arguments) &&
            payload.idempotencyKey == device.idempotencyKey
    }

    private fun safeArguments(arguments: Map<String, String>): Boolean =
        arguments.isNotEmpty() && arguments.size <= MAX_ARGUMENTS && arguments.all { (key, value) ->
            key.length in 1..MAX_KEY_CHARS && value.length <= MAX_VALUE_CHARS
        } && runCatching { gson.toJson(arguments).length <= MAX_PAYLOAD_CHARS }.getOrDefault(false)

    private fun readPayload(approvalId: String): DevicePayload? = runCatching {
        payloadPrefs.getString(payloadKey(approvalId), null)?.let { gson.fromJson(it, DevicePayload::class.java) }
    }.getOrNull()

    private fun removePayload(approvalId: String) {
        runCatching { payloadPrefs.edit().remove(payloadKey(approvalId)).commit() }
    }

    private fun payloadKey(approvalId: String) = "device:$approvalId"

    private fun hashArguments(arguments: Map<String, String>): String = MessageDigest.getInstance("SHA-256")
        .digest(arguments.toSortedMap().entries.joinToString("\u0000") { "${it.key}=${it.value}" }.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val PAYLOAD_STORE = "device_action_approval_payloads"
        const val APPROVAL_TTL_MS = 120_000L
        const val MAX_ARGUMENTS = 16
        const val MAX_KEY_CHARS = 80
        const val MAX_VALUE_CHARS = 8_192
        const val MAX_PAYLOAD_CHARS = 32_768
        val DEVICE_TOOLS = setOf("open_app", "tap", "type_text", "scroll_down", "go_back", "flashlight", "set_alarm", "create_note")
    }
}
