package com.airi.assistant.execution.backend

import com.airi.assistant.execution.CancellationToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class LocalLlamaCancellationTest {

    @Test
    fun tokenCancellationTerminatesWaitWhenNativeNeverCallsBack() = runBlocking {
        val token = CancellationToken()
        val fakeNativeCancelCount = AtomicInteger()
        val bridge = LocalLlamaCallbackBridge<String>(
            token = token,
            coroutineJob = coroutineContext[Job],
            cancelNative = { fakeNativeCancelCount.incrementAndGet() },
        )
        bridge.markStarted()
        val waitingForNative = async { bridge.events.receive() }

        token.cancel()
        assertTrue(bridge.trySend("late completion").isFailure)

        try {
            waitingForNative.await()
            throw AssertionError("A silent native callback must not leave the receiver waiting")
        } catch (_: CancellationException) {
            // Cancellation closes the callback bridge without a native callback.
        } finally {
            bridge.dispose()
        }

        assertTrue(waitingForNative.isCompleted)
        assertEquals(1, fakeNativeCancelCount.get())
    }

    @Test
    fun coroutineCancellationTerminatesWaitWhenNativeNeverCallsBack() = runBlocking {
        val token = CancellationToken()
        val fakeNativeCancelCount = AtomicInteger()
        val generationJob = Job()
        val bridge = LocalLlamaCallbackBridge<String>(
            token = token,
            coroutineJob = generationJob,
            cancelNative = { fakeNativeCancelCount.incrementAndGet() },
        )
        bridge.markStarted()
        val waitingForNative = async { bridge.events.receive() }

        generationJob.cancel(CancellationException("test cancellation"))
        generationJob.join()
        try {
            waitingForNative.await()
            throw AssertionError("A cancelled coroutine must not wait for a native callback")
        } catch (_: CancellationException) {
            // Expected: cancellation closes the callback bridge.
        } finally {
            bridge.dispose()
        }

        assertEquals(1, fakeNativeCancelCount.get())
    }
}
