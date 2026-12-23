package com.airi.assistant.data.run

import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ai.agent.trace.AgentTraceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/** The one run list every screen reads. Shared, so chat bubbles do not each query Room. */
object RunReadModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val traces: StateFlow<List<AgentTrace>> by lazy {
        val manager = AgentTraceManager.instance
        // Resolved on subscription, after the store was initialised; a read failure keeps the live list.
        val rows = flow { emitAll(AgentRunStore.observeRunsOrEmpty()) }
            .onStart { emit(emptyList()) }
            .catch { emit(emptyList()) }
        combine(manager.traces, rows) { live, stored -> CanonicalRunOverlay.apply(live, stored) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), manager.traces.value)
    }
}
