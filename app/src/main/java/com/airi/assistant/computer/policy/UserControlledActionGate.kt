package com.airi.assistant.computer.policy

import com.airi.assistant.computer.contracts.ComputerActionProposal
import java.util.UUID

/**
 * Holds at most one proposal and releases it only for an explicit, single-use decision on that
 * exact identifier. A newer proposal, an expiry or a stop invalidates the previous one.
 */
class UserControlledActionGate(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = 120_000L,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    data class Pending(val id: String, val proposal: ComputerActionProposal, val expiresAtMs: Long)

    private var pending: Pending? = null

    @Synchronized
    fun propose(proposal: ComputerActionProposal): Pending =
        Pending(newId(), proposal, clock() + ttlMs).also { pending = it }

    /** The person edited the proposal: the old identifier dies and the edit is revalidated. */
    @Synchronized
    fun replace(id: String, edited: ComputerActionProposal): Pending? {
        if (current(id) == null) return null
        val valid = ActionProposalParser.validate(edited) ?: return null
        return propose(valid)
    }

    @Synchronized
    fun approve(id: String): Pending? = current(id)?.also { pending = null }

    @Synchronized
    fun reject(id: String): Boolean = (current(id) != null).also { if (it) pending = null }

    @Synchronized
    fun clear() {
        pending = null
    }

    private fun current(id: String): Pending? =
        pending?.takeIf { it.id == id && clock() < it.expiresAtMs }
}
