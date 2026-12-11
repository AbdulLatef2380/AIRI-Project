package com.airi.assistant.core

import java.util.concurrent.ConcurrentHashMap

/**
 * Phase 1 §1.6. Every large unification step of the agent lifecycle is behind one of these flags.
 *
 * Rules every flag obeys:
 *  - It has a fixed [defaultEnabled] value and a documented [fallback] (what the app does when it is off).
 *  - Turning it off only stops *new* behaviour. It never deletes, rewrites or hides already persisted
 *    records, and it never leaves a transition half done: consumers read it once at the start of a
 *    unit of work and finish that unit with the value they read.
 *  - A flag whose [dependencies] are not all enabled is effectively off, whatever its own stored value.
 *
 * Flags other than [CANONICAL_EXECUTION_IDENTITY] have no consumer yet; their consumers arrive in the
 * phase named in [consumerPhase]. They are registered now so the default, the fallback and the
 * dependency order are decided once and tested once.
 */
enum class AgentFeatureFlag(
    /** Stable persisted key. Never rename: a rename silently resets the stored choice. */
    val key: String,
    val defaultEnabled: Boolean,
    val consumerPhase: Int,
    /** Behaviour while the flag is off (or its dependency is off). */
    val fallback: String,
) {
    CANONICAL_EXECUTION_IDENTITY(
        key = "canonical_execution_identity",
        defaultEnabled = true,
        consumerPhase = 1,
        fallback = "Producers keep the identity they already supplied; the chat path does not forward " +
            "taskId/taskRunId to ExecutionStatusBus and the canonical mapper validates leniently.",
    ),
    CANONICAL_TASK_EVENT_WRITER(
        key = "canonical_task_event_writer",
        defaultEnabled = false,
        consumerPhase = 2,
        fallback = "No canonical event is written; ExecutionStatusBus, ExecutionTraceArchive and " +
            "AgentRunStore keep their current independent write paths.",
    ),
    AGENT_RUN_PROJECTION_V2(
        key = "agent_run_projection_v2",
        defaultEnabled = false,
        consumerPhase = 2,
        fallback = "AgentRunStore keeps being written from AgentTrace/AgentEvent exactly as today.",
    ),
    DURABLE_CHAT_TASK_ADMISSION(
        key = "durable_chat_task_admission",
        defaultEnabled = false,
        consumerPhase = 3,
        fallback = "Legacy admission: every accepted chat message owns one DurableTask " +
            "(ChatViewModel + ChatTaskCommandBoundary.startNewMission). No request classification.",
    ),
    TASK_RECOVERY_RECONCILER(
        key = "task_recovery_reconciler",
        defaultEnabled = false,
        consumerPhase = 4,
        fallback = "Existing DurableTaskManager.reconcileAfterProcessRestart behaviour is unchanged.",
    ),
    EXTERNAL_OPERATION_RECONCILIATION(
        key = "external_operation_reconciliation",
        defaultEnabled = false,
        consumerPhase = 4,
        fallback = "Existing ExternalOperationRecoveryCoordinator behaviour is unchanged; an UNKNOWN " +
            "outcome is never retried automatically.",
    ),
    GENUI_EVENT_JOURNAL(
        key = "genui_event_journal",
        defaultEnabled = false,
        consumerPhase = 3,
        fallback = "GenUI creation/render/actions are not journaled as task events; the existing " +
            "GenerativeUi* pipeline is unchanged.",
    ),
    GENUI_SAFE_RENDERER_V2(
        key = "genui_safe_renderer_v2",
        defaultEnabled = false,
        consumerPhase = 5,
        fallback = "The current GenerativeUiRenderer and its admission/sanitizing policies stay in use.",
    ),
    AGENT_TASK_DETAIL_UI(
        key = "agent_task_detail_ui",
        defaultEnabled = false,
        consumerPhase = 6,
        fallback = "The existing trace/run detail screens stay in use.",
    ),
    DIAGNOSTIC_TRACE_PAYLOADS(
        key = "diagnostic_trace_payloads",
        defaultEnabled = false,
        consumerPhase = 5,
        fallback = "Only redacted previews are stored; no diagnostic payload is retained.",
    ),
    LOCAL_CLOUD_RUNTIME_ROUTER(
        key = "local_cloud_runtime_router",
        defaultEnabled = false,
        consumerPhase = 3,
        fallback = "Backend selection stays with the existing ChatViewModel/RuntimeBackend logic.",
    );

    /** Flags that must be effectively enabled before this one can be. */
    val dependencies: Set<AgentFeatureFlag>
        get() = when (this) {
            CANONICAL_TASK_EVENT_WRITER,
            DURABLE_CHAT_TASK_ADMISSION,
            LOCAL_CLOUD_RUNTIME_ROUTER -> setOf(CANONICAL_EXECUTION_IDENTITY)

            AGENT_RUN_PROJECTION_V2,
            TASK_RECOVERY_RECONCILER,
            GENUI_EVENT_JOURNAL -> setOf(CANONICAL_TASK_EVENT_WRITER)

            EXTERNAL_OPERATION_RECONCILIATION -> setOf(TASK_RECOVERY_RECONCILER)
            AGENT_TASK_DETAIL_UI -> setOf(AGENT_RUN_PROJECTION_V2)
            CANONICAL_EXECUTION_IDENTITY,
            GENUI_SAFE_RENDERER_V2,
            DIAGNOSTIC_TRACE_PAYLOADS -> emptySet()
        }

    companion object {
        fun fromKey(key: String): AgentFeatureFlag? = entries.firstOrNull { it.key == key }
    }
}

/** Persistence port for explicit flag choices. Only the flag key and one boolean are ever stored. */
interface AgentFeatureFlagStore {
    /** Explicit choice, or null when the person/operator never set one. Must not throw. */
    fun read(key: String): Boolean?
    fun write(key: String, enabled: Boolean)
    fun clear(key: String)
}

class InMemoryAgentFeatureFlagStore : AgentFeatureFlagStore {
    private val values = ConcurrentHashMap<String, Boolean>()
    override fun read(key: String): Boolean? = values[key]
    override fun write(key: String, enabled: Boolean) { values[key] = enabled }
    override fun clear(key: String) { values.remove(key) }
}

/**
 * Process-wide flag registry. Before [attach] (early startup, JVM tests) every flag reports its
 * default, so an unattached store can never turn an experimental path on.
 */
object AgentFeatureFlags {
    @Volatile private var store: AgentFeatureFlagStore = InMemoryAgentFeatureFlagStore()

    fun attach(target: AgentFeatureFlagStore) {
        store = target
    }

    /** Test/diagnostic helper: back to a fresh in-memory store, i.e. all defaults. */
    fun resetToDefaults() {
        store = InMemoryAgentFeatureFlagStore()
    }

    /** The stored choice for [flag] only, ignoring dependencies; null means "use the default". */
    fun explicitValue(flag: AgentFeatureFlag): Boolean? =
        runCatching { store.read(flag.key) }.getOrNull()

    /** Effective value: own choice (or default) AND every dependency effectively enabled. */
    fun isEnabled(flag: AgentFeatureFlag): Boolean =
        isEnabled(flag, visiting = emptySet())

    private fun isEnabled(flag: AgentFeatureFlag, visiting: Set<AgentFeatureFlag>): Boolean {
        if (flag in visiting) return false // defensive: a dependency cycle can never enable anything
        val own = explicitValue(flag) ?: flag.defaultEnabled
        if (!own) return false
        val next = visiting + flag
        return flag.dependencies.all { isEnabled(it, next) }
    }

    fun setEnabled(flag: AgentFeatureFlag, enabled: Boolean) {
        runCatching { store.write(flag.key, enabled) }
    }

    fun clear(flag: AgentFeatureFlag) {
        runCatching { store.clear(flag.key) }
    }

    fun snapshot(): Map<AgentFeatureFlag, Boolean> =
        AgentFeatureFlag.entries.associateWith(::isEnabled)
}
