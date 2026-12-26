package com.airi.assistant.computer.session

import com.airi.assistant.computer.contracts.ComputerActionProposal
import com.airi.assistant.computer.contracts.ComputerObservation
import com.airi.assistant.computer.contracts.ComputerSessionPhase
import com.airi.assistant.computer.policy.UserControlledActionGate
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ComputerSessionState(
    val sessionId: String = "",
    val phase: ComputerSessionPhase = ComputerSessionPhase.IDLE,
    val task: String = "",
    val observation: ComputerObservation? = null,
    val pending: UserControlledActionGate.Pending? = null,
    val history: List<String> = emptyList(),
    val steps: Int = 0,
    val error: String? = null,
)

/**
 * In-memory state machine for one assisted session. Every asynchronous result carries the
 * session id it started under, so work that finishes after Stop is discarded.
 */
class ComputerUseSession(
    private val gate: UserControlledActionGate = UserControlledActionGate(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxSteps: Int = 15,
    private val trace: (sessionId: String, phase: String) -> Unit = { _, _ -> },
) {
    private val _state = MutableStateFlow(ComputerSessionState())
    val state: StateFlow<ComputerSessionState> = _state.asStateFlow()

    @Synchronized
    fun start(task: String): String {
        gate.clear()
        val id = UUID.randomUUID().toString()
        _state.value = ComputerSessionState(sessionId = id, task = task.trim().take(1_000))
        trace(id, "started")
        return id
    }

    @Synchronized
    fun stop() {
        val id = _state.value.sessionId
        gate.clear()
        _state.value = ComputerSessionState()
        if (id.isNotEmpty()) trace(id, "stopped")
    }

    /** Returns the session id to pass back to [observed], or null if capture is not possible now. */
    @Synchronized
    fun beginCapture(): String? {
        val current = _state.value
        if (current.sessionId.isEmpty() || current.phase in BUSY) return null
        gate.clear()
        _state.value = current.copy(phase = ComputerSessionPhase.CAPTURING, pending = null, error = null)
        return current.sessionId
    }

    @Synchronized
    fun observed(sessionId: String, observation: ComputerObservation) {
        val current = _state.value
        if (current.sessionId != sessionId || current.phase != ComputerSessionPhase.CAPTURING) return
        _state.value = current.copy(phase = ComputerSessionPhase.OBSERVED, observation = observation)
        trace(sessionId, "observed")
    }

    @Synchronized
    fun beginPlanning(): ComputerSessionState? {
        val current = _state.value
        if (current.phase != ComputerSessionPhase.OBSERVED || current.observation == null) return null
        if (current.steps >= maxSteps) {
            _state.value = current.copy(phase = ComputerSessionPhase.FINISHED, error = ERROR_STEP_LIMIT)
            return null
        }
        return current.copy(phase = ComputerSessionPhase.PLANNING, steps = current.steps + 1, error = null)
            .also { _state.value = it }
    }

    @Synchronized
    fun proposed(sessionId: String, proposal: ComputerActionProposal?) {
        val current = _state.value
        if (current.sessionId != sessionId || current.phase != ComputerSessionPhase.PLANNING) return
        _state.value = when (proposal) {
            null -> current.copy(phase = ComputerSessionPhase.OBSERVED, error = ERROR_NO_PROPOSAL)
            is ComputerActionProposal.Done -> current.copy(
                phase = ComputerSessionPhase.FINISHED,
                history = current.history + proposal.summary,
            )
            else -> current.copy(phase = ComputerSessionPhase.AWAITING_DECISION, pending = gate.propose(proposal))
        }
        trace(sessionId, if (proposal == null) "no_proposal" else "proposed")
    }

    @Synchronized
    fun edit(pendingId: String, edited: ComputerActionProposal): Boolean {
        val replaced = gate.replace(pendingId, edited) ?: return false
        _state.value = _state.value.copy(pending = replaced)
        return true
    }

    /** The only way an action leaves the session: an approval of the exact pending id. */
    @Synchronized
    fun approve(pendingId: String): UserControlledActionGate.Pending? {
        val current = _state.value
        if (current.phase != ComputerSessionPhase.AWAITING_DECISION) return null
        val approved = gate.approve(pendingId) ?: run {
            _state.value = current.copy(phase = ComputerSessionPhase.OBSERVED, pending = null, error = ERROR_EXPIRED)
            return null
        }
        _state.value = current.copy(phase = ComputerSessionPhase.EXECUTING, pending = null)
        trace(current.sessionId, "approved")
        return approved
    }

    @Synchronized
    fun reject(pendingId: String) {
        val current = _state.value
        if (!gate.reject(pendingId)) return
        _state.value = current.copy(
            phase = ComputerSessionPhase.OBSERVED,
            pending = null,
            history = current.history + "rejected by user",
        )
        trace(current.sessionId, "rejected")
    }

    /** The screen changed (or may have), so the old observation is dropped. */
    @Synchronized
    fun completed(sessionId: String, note: String) {
        val current = _state.value
        if (current.sessionId != sessionId || current.phase != ComputerSessionPhase.EXECUTING) return
        _state.value = current.copy(
            phase = ComputerSessionPhase.IDLE,
            observation = null,
            history = current.history + note,
        )
        trace(sessionId, "completed")
    }

    @Synchronized
    fun failed(sessionId: String, error: String) {
        val current = _state.value
        if (current.sessionId != sessionId) return
        gate.clear()
        _state.value = current.copy(
            phase = if (current.observation != null) ComputerSessionPhase.OBSERVED else ComputerSessionPhase.IDLE,
            pending = null,
            error = error,
        )
        trace(sessionId, "failed")
    }

    /** Recent observation that the chat agent's read_screen tool may use. */
    fun freshObservation(maxAgeMs: Long = OBSERVATION_TTL_MS): ComputerObservation? =
        _state.value.observation?.takeIf { clock() - it.capturedAtMs in 0..maxAgeMs }

    companion object {
        const val ERROR_STEP_LIMIT = "step_limit"
        const val ERROR_NO_PROPOSAL = "no_proposal"
        const val ERROR_EXPIRED = "proposal_expired"
        const val OBSERVATION_TTL_MS = 180_000L
        private val BUSY = setOf(
            ComputerSessionPhase.CAPTURING,
            ComputerSessionPhase.PLANNING,
            ComputerSessionPhase.EXECUTING,
        )
    }
}
