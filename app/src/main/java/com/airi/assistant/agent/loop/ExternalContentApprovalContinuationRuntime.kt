package com.airi.assistant.agent.loop

import android.content.Context
import android.content.SharedPreferences
import com.airi.assistant.agent.durable.ApprovalContinuation
import com.airi.assistant.agent.durable.ApprovalContinuationStatus
import com.airi.assistant.agent.durable.ApprovalResult
import com.airi.assistant.agent.durable.DurableTaskManager
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.durable.ResumableFileWrite
import com.airi.assistant.agent.durable.ResumableTerminalAction
import com.airi.assistant.agent.durable.TaskApprovalStatus
import com.airi.assistant.agent.loop.tool.ToolDispatcher
import com.airi.assistant.agent.loop.tool.ToolErrorCodes
import com.airi.assistant.security.prefs.SecurePrefs
import com.airi.assistant.security.ExecutionFirewall
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest
import java.util.UUID

/** One-shot approval runtime for terminal_execute/write_file after external content. */
class ExternalContentApprovalContinuationRuntime(
    context: Context,
    private val durableTaskManager: DurableTaskManager,
    private val executionFirewall: ExecutionFirewall,
) {
    private val appContext = context.applicationContext
    private val gson = Gson()
    private val payloadPrefs: SharedPreferences by lazy {
        SecurePrefs.open(appContext, PAYLOAD_STORE).prefs
    }

    private data class Payload(
        val approvalId: String,
        val continuationId: String,
        val taskId: String,
        val missionId: String,
        val projectId: String?,
        val runId: String,
        val stepId: String,
        val executionId: String,
        val sessionId: String,
        val messageId: String,
        val toolName: String,
        val args: Map<String, String>,
        val primaryHash: String,
        val contentHash: String?,
        val overwrite: Boolean?,
        val idempotencyKey: String,
    )

    /** Typed preparation result; persistence/ownership failure is not a user denial. */
    fun requestApprovalResult(
        execution: AgentLoopExecutionContext,
        toolName: String,
        args: Map<String, String>,
        executionId: String,
        sessionId: String = execution.sourceSessionId,
        messageId: String = executionId,
    ): ApprovalResult = runCatching {
        requestApproval(execution, toolName, args, executionId, sessionId, messageId)
    }.fold(
        onSuccess = { approvalId ->
            approvalId?.let { ApprovalResult.Pending(it) }
                ?: ApprovalResult.Unavailable("external_content_approval_unavailable", recoverable = true)
        },
        onFailure = { ApprovalResult.Failed("external_content_approval_preparation_failed") },
    )

    fun requestApproval(
        execution: AgentLoopExecutionContext,
        toolName: String,
        args: Map<String, String>,
        executionId: String,
        sessionId: String = execution.sourceSessionId,
        messageId: String = executionId,
    ): String? {
        if (!execution.isStructurallyValid() || toolName !in TOOLS || !safeArgs(toolName, args)) return null
        val task = durableTaskManager.getTask(execution.taskId) ?: return null
        if (task.status != DurableTaskStatus.RUNNING ||
            task.currentRunId != execution.runId || task.currentStepId != execution.stepId ||
            task.missionId.orEmpty().ifBlank { task.id } != execution.missionId || task.projectId != execution.projectId
        ) return null
        val approval = durableTaskManager.requestApproval(
            taskId = execution.taskId,
            action = "External-content gated action: $toolName",
            description = "The exact command or file contents are encrypted and bound to this task step.",
            riskLevel = "HIGH",
            expiresInMs = APPROVAL_TTL_MS,
            runId = execution.runId,
            stepId = execution.stepId,
        ) ?: return null
        val idempotencyKey = UUID.randomUUID().toString()
        val primaryHash = hash(if (toolName == "terminal_execute") args["command"].orEmpty() else args["filename"].orEmpty())
        val contentHash = args["content"]?.let(::hash).takeIf { toolName == "write_file" }
        val overwrite = args["overwrite"]?.toBooleanStrictOrNull().takeIf { toolName == "write_file" }
        val continuation = if (toolName == "terminal_execute") {
            ApprovalContinuation(
                approvalId = approval.id, taskId = execution.taskId, missionId = execution.missionId,
                projectId = execution.projectId, runId = execution.runId, stepId = execution.stepId,
                terminalAction = ResumableTerminalAction(toolName, primaryHash, idempotencyKey),
                expiresAtMs = approval.expiresAtMs,
            )
        } else {
            ApprovalContinuation(
                approvalId = approval.id, taskId = execution.taskId, missionId = execution.missionId,
                projectId = execution.projectId, runId = execution.runId, stepId = execution.stepId,
                fileWrite = ResumableFileWrite(toolName, primaryHash, contentHash ?: return null, overwrite ?: false, idempotencyKey),
                expiresAtMs = approval.expiresAtMs,
            )
        }
        val payload = Payload(
            approval.id, continuation.id, execution.taskId, execution.missionId, execution.projectId,
            execution.runId, execution.stepId, executionId, sessionId, messageId, toolName, args.toSortedMap(), primaryHash, contentHash, overwrite, idempotencyKey,
        )
        val stored = runCatching {
            payloadPrefs.edit().putString(payloadKey(approval.id), gson.toJson(payload)).commit()
        }.getOrDefault(false)
        if (!stored || !durableTaskManager.pauseForApproval(execution.taskId, approval.id, continuation)) {
            durableTaskManager.decideApproval(approval.id, TaskApprovalStatus.REVOKED, reason = "external_content_continuation_persistence_failed")
            removePayload(approval.id)
            return null
        }
        return approval.id
    }

    suspend fun resume(approvalId: String): ToolDispatcher.ToolResult? {
        val found = durableTaskManager.findApproval(approvalId) ?: return null
        val approval = found.second
        val pending = durableTaskManager.continuationForApproval(approvalId) ?: return null
        if (approval.status != TaskApprovalStatus.APPROVED ||
            pending.status != ApprovalContinuationStatus.PENDING || pending.isExpired() ||
            approval.expiresAtMs <= System.currentTimeMillis()
        ) return null
        val payload = readPayload(approvalId)
            ?: return claimAndFail(pending, approvalId, "external_content_payload_missing")
        if (!matchesPayload(pending, payload, approvalId)) {
            return claimAndFail(pending, approvalId, "external_content_binding_mismatch")
        }
        val claimed = durableTaskManager.claimApprovedContinuation(approvalId) ?: return null
        val claimedPayload = readPayload(approvalId)
            ?: return finishFailure(claimed, approvalId, "external_content_payload_missing_after_claim")
        val valid = matchesPayload(claimed, claimedPayload, approvalId) &&
            durableTaskManager.isClaimedExternalContentContinuation(
                continuationId = claimed.id,
                taskId = claimed.taskId,
                missionId = claimed.missionId,
                projectId = claimed.projectId,
                runId = claimed.runId,
                stepId = claimed.stepId,
                toolName = claimedPayload.toolName,
                filenameHash = claimedPayload.primaryHash,
                contentHash = claimedPayload.contentHash,
                overwrite = claimedPayload.overwrite,
                idempotencyKey = claimedPayload.idempotencyKey,
            )
        if (!valid) return finishFailure(claimed, approvalId, "external_content_claim_binding_mismatch")
        val execution = AgentLoopExecutionContext(
            taskId = claimed.taskId, missionId = claimed.missionId, projectId = claimed.projectId,
            runId = claimed.runId, stepId = claimed.stepId,
            agentId = AgentLoopExecutionContext.AGENT_LOOP_PRINCIPAL,
            sourceSessionId = claimedPayload.sessionId,
        )
        val result = try {
            executionFirewall.guard(AgentLoopExecutionContext.AGENT_LOOP_PRINCIPAL, claimedPayload.toolName)
            ToolDispatcher().execute(
                toolName = claimedPayload.toolName,
                args = claimedPayload.args,
                context = appContext,
                agentId = AgentLoopExecutionContext.AGENT_LOOP_PRINCIPAL,
                executionId = claimedPayload.executionId,
                actionId = approvalId,
                traceId = claimedPayload.executionId,
                sessionId = claimedPayload.sessionId,
                messageId = claimedPayload.messageId,
                durableExecutionContext = execution,
                userApproved = true,
            )
        } catch (cancelled: CancellationException) {
            try {
                finishFailure(claimed, approvalId, "external_content_action_cancelled_after_claim")
            } catch (cleanupFailure: Exception) {
                cancelled.addSuppressed(cleanupFailure)
            } finally {
                removePayload(approvalId)
            }
            throw cancelled
        } catch (_: SecurityException) {
            ToolDispatcher.ToolResult.Error(
                "Approved external-content action is no longer authorized.",
                code = ToolErrorCodes.PERMISSION_DENIED,
            )
        } catch (_: Exception) {
            ToolDispatcher.ToolResult.Error("Approved external-content action failed safely.")
        }
        val success = result is ToolDispatcher.ToolResult.Success
        durableTaskManager.finishApprovalContinuation(
            claimed.id,
            if (success) "external_content_action_completed" else "external_content_action_failed",
            success,
        )
        if (success) durableTaskManager.markStepCompleted(claimed.taskId, claimed.stepId)
        else durableTaskManager.markStepFailed(claimed.taskId, claimed.stepId, "external_content_action_failed")
        removePayload(approvalId)
        return result
    }

    /** Recovery intentionally considers only PENDING + APPROVED records via the manager selector. */
    suspend fun resumeApprovedAfterRecovery(): List<String> =
        durableTaskManager.approvedExternalContentApprovalIds().mapNotNull { approvalId ->
            resume(approvalId)?.let { approvalId }
        }

    private fun matchesPayload(c: ApprovalContinuation, p: Payload, approvalId: String): Boolean {
        val terminal = c.terminalAction
        val file = c.fileWrite
        return p.approvalId == approvalId && p.continuationId == c.id && p.taskId == c.taskId &&
            p.missionId == c.missionId && p.projectId == c.projectId &&
            (p.runId == c.runId || c.status == ApprovalContinuationStatus.CLAIMED) &&
            p.stepId == c.stepId && p.toolName in TOOLS &&
            p.primaryHash == (terminal?.commandHash ?: file?.filenameHash) &&
            p.contentHash == file?.contentHash && p.overwrite == file?.overwrite &&
            p.idempotencyKey == (terminal?.idempotencyKey ?: file?.idempotencyKey)
    }

    private fun claimAndFail(pending: ApprovalContinuation, approvalId: String, reason: String): ToolDispatcher.ToolResult.Error {
        val claimed = durableTaskManager.claimApprovedContinuation(approvalId)
            ?: return ToolDispatcher.ToolResult.Error("Approved action could not be claimed.")
        return finishFailure(claimed, approvalId, reason)
    }

    private fun finishFailure(claimed: ApprovalContinuation, approvalId: String, reason: String): ToolDispatcher.ToolResult.Error {
        durableTaskManager.finishApprovalContinuation(claimed.id, reason, succeeded = false)
        durableTaskManager.markStepFailed(claimed.taskId, claimed.stepId, reason)
        removePayload(approvalId)
        return ToolDispatcher.ToolResult.Error("Approved action was not executed because its binding was no longer valid.")
    }

    private fun safeArgs(toolName: String, args: Map<String, String>): Boolean =
        args.size <= 8 && args.values.all { it.length <= MAX_VALUE_CHARS } &&
            if (toolName == "terminal_execute") args["command"].orEmpty().isNotBlank()
            else args["filename"].orEmpty().isNotBlank() && args.containsKey("content")

    private fun readPayload(approvalId: String): Payload? = runCatching {
        payloadPrefs.getString(payloadKey(approvalId), null)?.let { gson.fromJson(it, Payload::class.java) }
    }.getOrNull()

    private fun removePayload(approvalId: String) {
        runCatching { payloadPrefs.edit().remove(payloadKey(approvalId)).commit() }
    }

    private fun payloadKey(approvalId: String) = "external_content:$approvalId"

    private fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private companion object {
        const val PAYLOAD_STORE = "external_content_approval_payloads"
        const val APPROVAL_TTL_MS = 120_000L
        const val MAX_VALUE_CHARS = 128 * 1024
        val TOOLS = setOf("terminal_execute", "write_file")
    }
}
