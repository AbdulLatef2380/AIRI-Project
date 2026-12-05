package com.airi.assistant.execution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class ExecutionGenerationGateTest {

    @Test
    fun currentGenerationAcceptsCallbacksUntilCancelled() {
        val gate = ExecutionGenerationGate()
        val generation = gate.beginGeneration()

        assertTrue(gate.accepts(generation))
        gate.cancel()
        assertTrue(gate.isCancelled())
        assertFalse(gate.accepts(generation))
    }

    @Test
    fun newerGenerationRejectsLateCallbacksFromPreviousGeneration() {
        val gate = ExecutionGenerationGate()
        val first = gate.beginGeneration()
        val second = gate.beginGeneration()

        assertFalse(gate.accepts(first))
        assertTrue(gate.accepts(second))
    }

    @Test
    fun resetCancelDoesNotRestoreOwnershipOfAnOlderGeneration() {
        val gate = ExecutionGenerationGate()
        val first = gate.beginGeneration()
        gate.cancel()
        val second = gate.beginGeneration()
        gate.resetCancel()

        assertFalse(gate.accepts(first))
        assertTrue(gate.accepts(second))
    }

    @Test
    fun backendCallbackGuardRejectsLateTokenAfterErrorAndAllowsOnlyOneTerminal() = runBlocking {
        val generations = ExecutionGenerationGate()
        val generation = generations.beginGeneration()
        val guard = BackendCallbackGuard(generations, generation, CancellationToken())

        assertTrue(guard.acceptsToken())
        assertTrue(guard.tryStartTerminal()) // onError owns the terminal callback
        assertFalse(guard.acceptsToken())
        assertFalse(guard.tryStartTerminal())
    }

    @Test
    fun backendCallbackGuardRejectsMismatchedAndCancelledGenerationCallbacks() = runBlocking {
        val generations = ExecutionGenerationGate()
        val staleGeneration = generations.beginGeneration()
        val staleGuard = BackendCallbackGuard(generations, staleGeneration, CancellationToken())
        generations.beginGeneration()
        assertFalse(staleGuard.acceptsToken())
        assertFalse(staleGuard.tryStartTerminal())

        val currentGeneration = generations.currentGenerationId()
        val token = CancellationToken()
        val cancelledGuard = BackendCallbackGuard(generations, currentGeneration, token)
        token.cancel()
        assertFalse(cancelledGuard.acceptsToken())
        assertFalse(cancelledGuard.tryStartTerminal())
    }

    @Test
    fun terminalWaitsForAnAcceptedTokenAndThenRejectsEveryLaterToken() = runBlocking {
        val generations = ExecutionGenerationGate()
        val generation = generations.beginGeneration()
        val guard = BackendCallbackGuard(generations, generation, CancellationToken())
        val tokenStarted = CompletableDeferred<Unit>()
        val releaseToken = CompletableDeferred<Unit>()

        val tokenDelivery = async {
            guard.deliverToken {
                tokenStarted.complete(Unit)
                releaseToken.await()
            }
        }
        tokenStarted.await()
        val terminalDelivery = async { guard.tryStartTerminal() }
        yield()
        assertFalse("terminal must not overtake an in-flight token", terminalDelivery.isCompleted)

        releaseToken.complete(Unit)
        assertTrue(tokenDelivery.await())
        assertTrue(terminalDelivery.await())
        assertFalse(guard.deliverToken { throw AssertionError("late token must be dropped") })
    }

    @Test
    fun finalCompletionDeliversOnlyUndeliveredMatchingTail() {
        val matching = reconcileStreamCompletion("Hello", "Hello, world")
        assertTrue(matching.isCompatible)
        assertEquals("Hello, world", matching.finalText)
        assertEquals(", world", matching.undeliveredTail)

        val mismatch = reconcileStreamCompletion("Hello", "Goodbye")
        assertFalse(mismatch.isCompatible)
        assertEquals("", mismatch.undeliveredTail)
    }
}
