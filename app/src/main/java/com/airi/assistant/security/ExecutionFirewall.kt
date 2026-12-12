package com.airi.assistant.security

import com.airi.assistant.domain.logging.LoggingService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * ExecutionFirewall — intercepts tool-call and capability requests from
 * sub-agents and enforces [ScopedPermissionRegistry] grants before
 * allowing execution to proceed.
 *
 * ── INTEGRATION POINT ─────────────────────────────────────────────────────
 *
 *   The firewall is called by ProductionAgentOrchestrator before dispatching
 *   any tool call from a sub-agent. The call chain is:
 *
 *     SubAgent.execute() → ProductionAgentOrchestrator.executeSingle()
 *       → ExecutionFirewall.guard(agentId, toolName)
 *         → rate-limit check (per-agent token bucket)
 *           → ScopedPermissionRegistry.require(agentId, mappedPermission)
 *             → tool dispatch if allowed, exception otherwise
 *
 * ── TOOL → PERMISSION MAPPING ────────────────────────────────────────────
 *
 *   Tool names (as registered in ToolRegistry) are mapped to the narrowest
 *   AgentPermission that covers them. Unknown tools are DENIED by default
 *   (allowlist model, not blocklist).
 *
 * ── RATE LIMITING ─────────────────────────────────────────────────────────
 *
 *   A per-agent token bucket limits tool-call throughput to at most
 *   [BUCKET_CAPACITY] calls per [REFILL_WINDOW_MS] window. The bucket refills
 *   fully once per window (sliding-window variant). Burst calls beyond the
 *   capacity are rejected with [RateLimitException] before permission checks.
 *
 *   This prevents a runaway agent from saturating shared API quotas or
 *   triggering denial-of-service via rapid-fire tool invocations.
 */
class ExecutionFirewall(
    private val registry: ScopedPermissionRegistry
) {

    private val TAG = "ExecutionFirewall"

    // ── Per-agent token buckets ────────────────────────────────────────────────

    private val buckets = ConcurrentHashMap<String, AgentRateBucket>()

    private inner class AgentRateBucket {
        private val tokens      = AtomicInteger(BUCKET_CAPACITY)
        private val windowStart = AtomicLong(System.currentTimeMillis())

        /**
         * Attempt to consume one token.
         * Returns true if a token was available (call permitted),
         * false if the bucket is empty (call should be rejected).
         */
        fun tryConsume(): Boolean {
            val now = System.currentTimeMillis()
            val win = windowStart.get()
            if (now - win >= REFILL_WINDOW_MS) {
                // New window — refill bucket and reset clock.
                // Use CAS so only the first thread to see the expired window refills.
                if (windowStart.compareAndSet(win, now)) {
                    tokens.set(BUCKET_CAPACITY)
                }
            }
            while (true) {
                val available = tokens.get()
                if (available <= 0) return false
                if (tokens.compareAndSet(available, available - 1)) return true
            }
        }

        /** Non-consuming: tokens left in the current window (refill-aware). */
        fun remaining(): Int {
            val now = System.currentTimeMillis()
            return if (now - windowStart.get() >= REFILL_WINDOW_MS) BUCKET_CAPACITY
            else tokens.get().coerceAtLeast(0)
        }

        /** True when this bucket has been idle for longer than [IDLE_EVICT_MS]. */
        fun isIdle(now: Long): Boolean = now - lastUsed.get() >= IDLE_EVICT_MS

        val lastUsed = AtomicLong(System.currentTimeMillis())
    }

    private fun bucketFor(agentId: String): AgentRateBucket {
        evictIdleBucketsIfNeeded()
        return buckets.getOrPut(agentId) { AgentRateBucket() }.also {
            it.lastUsed.set(System.currentTimeMillis())
        }
    }

    private val lastSweep = AtomicLong(System.currentTimeMillis())

    /** Audit 8.3: buckets were never cleaned (one entry per sub-agent forever). */
    private fun evictIdleBucketsIfNeeded() {
        val now = System.currentTimeMillis()
        val last = lastSweep.get()
        if (now - last < SWEEP_INTERVAL_MS || !lastSweep.compareAndSet(last, now)) return
        buckets.entries.removeIf { it.value.isIdle(now) }
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Guard a tool call from [agentId].
     *
     * @throws RateLimitException if the agent has exceeded its call budget.
     * @throws ScopedPermissionRegistry.PermissionDeniedException if not allowed.
     * @throws UnknownToolException if [toolName] is not in the allowlist.
     */
    fun guard(agentId: String, toolName: String) {
        // Rate limit check — before permission check for cheapness.
        if (!bucketFor(agentId).tryConsume()) {
            LoggingService.warn(TAG,
                "AIRI FIREWALL_RATE_LIMITED agent=$agentId tool=$toolName")
            throw RateLimitException(agentId, toolName)
        }

        val permission = ToolPermissionPolicy.permissionFor(toolName)
            ?: run {
                LoggingService.warn(TAG, "AIRI FIREWALL_UNKNOWN_TOOL agent=$agentId tool=$toolName")
                throw UnknownToolException(agentId, toolName)
            }

        registry.require(agentId, permission)
        LoggingService.debug(TAG, "AIRI FIREWALL_ALLOWED agent=$agentId tool=$toolName permission=$permission")
    }

    /**
     * Typed capability boundary used by DeviceActionRuntime. It deliberately
     * accepts permissions, not an arbitrary tool name, so a caller cannot
     * bypass the allowlist by inventing a new device action string.
     */
    fun guardCapability(
        agentId: String,
        permissions: Set<ScopedPermissionRegistry.AgentPermission>,
    ) {
        if (!bucketFor(agentId).tryConsume()) {
            throw RateLimitException(agentId, "device_capability")
        }
        if (permissions.any { !registry.check(agentId, it) }) {
            throw ScopedPermissionRegistry.PermissionDeniedException(
                agentId,
                permissions.firstOrNull { !registry.check(agentId, it) }
                    ?: ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
            )
        }
        LoggingService.debug(TAG, "AIRI FIREWALL_ALLOWED agent=$agentId capability_permissions=${permissions.size}")
    }

    /**
     * Non-throwing guard — returns false if denied or rate-limited instead of throwing.
     */
    fun allows(agentId: String, toolName: String, onDecision: ((allowed: Boolean, reasonCode: String) -> Unit)? = null): Boolean {
        // Audit 8.3: a pure "is it allowed?" query must not spend rate budget —
        // it only checks that budget remains. Actual execution goes through guard().
        if (bucketFor(agentId).remaining() <= 0) {
            onDecision?.invoke(false, "firewall_rate_limited")
            return false
        }
        val permission = ToolPermissionPolicy.permissionFor(toolName) ?: run {
            onDecision?.invoke(false, "unknown_tool")
            return false
        }
        val allowed = registry.check(agentId, permission)
        onDecision?.invoke(allowed, if (allowed) "firewall_allowed" else "permission_denied")
        return allowed
    }

    /**
     * Expose live stats for the DeveloperCenter diagnostics tab.
     * Returns a snapshot: agentId → remaining tokens in current window.
     */
    fun rateLimitSnapshot(): Map<String, Int> =
        buckets.mapValues { (_, bucket) -> bucket.remaining() }

    /** Remaining calls for [agentId] in the current window (full capacity if unseen). */
    fun remaining(agentId: String): Int = buckets[agentId]?.remaining() ?: BUCKET_CAPACITY

    class UnknownToolException(agentId: String, toolName: String) :
        SecurityException("Agent '$agentId' tried to call unknown tool: '$toolName'")

    class RateLimitException(agentId: String, toolName: String) :
        SecurityException("Agent '$agentId' rate-limited on tool '$toolName' — bucket exhausted")

    companion object {
        /** Maximum tool calls an agent may make in a single [REFILL_WINDOW_MS] window. */
        const val BUCKET_CAPACITY   = 60
        /** Window duration in milliseconds (1 minute). */
        const val REFILL_WINDOW_MS  = 60_000L
        /** Buckets untouched for this long are evicted. */
        const val IDLE_EVICT_MS     = 10 * 60_000L
        const val SWEEP_INTERVAL_MS = 60_000L
    }
}
