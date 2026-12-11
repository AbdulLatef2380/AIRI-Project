package com.airi.assistant.agent.subagent

import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** A cancellation signal shared by a parent execution and all of its children. */
class SubAgentCancellation internal constructor(
    private val cancelled: AtomicBoolean = AtomicBoolean(false),
) {
    fun cancel() { cancelled.set(true) }
    fun isCancelled(): Boolean = cancelled.get()
}

data class SubAgentBudget(
    val maxDepth: Int = SubAgentContext.MAX_NESTING_DEPTH,
    val maxConcurrentChildren: Int = 4,
    val timeoutMs: Long = 30_000L,
    val tokenBudget: Int = 50_000,
) {
    init {
        require(maxDepth in 0..SubAgentContext.MAX_NESTING_DEPTH)
        require(maxConcurrentChildren in 1..32)
        require(timeoutMs == -1L || timeoutMs > 0L)
        require(tokenBudget >= 0)
    }
}

/** Per-parent admission gate. Callers must release in a finally block. */
class SubAgentConcurrencyGate(maxConcurrentChildren: Int) {
    private val permits = Semaphore(maxConcurrentChildren.coerceIn(1, 32), true)

    fun tryAcquire(): Boolean = permits.tryAcquire()
    fun release() = permits.release()
}

/** Stable cross-run identity needed to open a child trace without copying its events into the parent. */
data class SubAgentLineage(
    val parentTaskId: String,
    val parentTaskRunId: String,
    val parentStepId: String,
    val spawnedByExecutionId: String,
    val childTaskId: String,
    val childTaskRunId: String,
) {
    init {
        require(listOf(parentTaskId, parentTaskRunId, parentStepId, spawnedByExecutionId, childTaskId, childTaskRunId)
            .all { it.isNotBlank() })
    }
}

/**
 * Admission policy for delegation. A child receives an intersection of the parent's
 * capabilities, never a union supplied by the model.
 */
object SubAgentDelegationPolicy {
    fun childContext(
        parent: SubAgentContext,
        lineage: SubAgentLineage,
        requestedTools: Set<String> = emptySet(),
        requestedPermissions: Set<String> = emptySet(),
        requestedTimeoutMs: Long = parent.timeoutMs,
        requestedTokenBudget: Int = parent.remainingCloudTokenBudget,
        budget: SubAgentBudget = SubAgentBudget(),
    ): SubAgentContext? {
        if (!parent.canDelegate || parent.cancellation.isCancelled()) return null
        val childDepth = parent.nestingDepth + 1
        if (childDepth > budget.maxDepth) return null
        val timeout = minTimeout(minTimeout(parent.timeoutMs, requestedTimeoutMs), budget.timeoutMs)
        val tokens = minOf(parent.remainingCloudTokenBudget, requestedTokenBudget, budget.tokenBudget)
        if (timeout == 0L || tokens < 0) return null
        val tools = parent.allowedTools.toSet().intersect(requestedTools.ifEmpty { parent.allowedTools.toSet() })
        val permissions = parent.grantedPermissions.toSet().intersect(requestedPermissions.ifEmpty { parent.grantedPermissions.toSet() })
        return parent.copy(
            sessionId = parent.sessionId,
            userId = parent.userId,
            projectId = parent.projectId,
            grantedPermissions = permissions.toList(),
            allowedTools = tools.toList(),
            privacyLevel = parent.privacyLevel,
            remainingCloudTokenBudget = tokens,
            timeoutMs = timeout,
            parentTaskId = lineage.parentTaskId,
            parentTaskRunId = lineage.parentTaskRunId,
            parentStepId = lineage.parentStepId,
            spawnedByExecutionId = lineage.spawnedByExecutionId,
            childTaskId = lineage.childTaskId,
            childTaskRunId = lineage.childTaskRunId,
            nestingDepth = childDepth,
            executionId = lineage.childTaskRunId,
            parentId = lineage.parentStepId,
            actionId = "subagent:${lineage.childTaskId}",
            // Never accept a model/caller supplied replacement signal: the child
            // must remain cancellable by the owning parent execution.
            cancellation = parent.cancellation,
        )
    }

    private fun minTimeout(parent: Long, requested: Long): Long = when {
        parent == -1L -> requested
        requested == -1L -> parent
        else -> minOf(parent, requested)
    }
}
