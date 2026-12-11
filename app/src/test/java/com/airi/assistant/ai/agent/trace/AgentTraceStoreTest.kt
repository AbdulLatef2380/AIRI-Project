package com.airi.assistant.ai.agent.trace

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind

class AgentTraceStoreTest {

    private fun trace(id: String) = AgentTrace(
        id = id,
        traceId = id,
        originalInput = "input-$id",
        finalResult = "result-$id",
        success = true,
    )

    @Test
    fun deleteMatchingDoesNotOverwriteAcorruptStore() {
        val file = File.createTempFile("agent-traces-corrupt", ".json").apply { deleteOnExit() }
        val corrupt = "[{\"id\":\"valid-prefix\""
        file.writeText(corrupt)
        val store = AgentTraceStore(file)

        store.deleteMatching { true }

        assertEquals(corrupt, file.readText())
    }

    @Test
    fun concurrentSavesLeaveOneCompleteValidSnapshot() {
        val file = File.createTempFile("agent-traces-concurrent", ".json").apply { deleteOnExit() }
        val store = AgentTraceStore(file)
        val executor = Executors.newFixedThreadPool(4)
        repeat(40) { index ->
            executor.submit { store.save(listOf(trace("trace-$index"))) }
        }
        executor.shutdown()

        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS))
        val persisted = JSONArray(file.readText())
        assertEquals(1, persisted.length())
        assertTrue(persisted.getJSONObject(0).getString("id").startsWith("trace-"))
        assertEquals(1, store.load().size)
    }

    @Test
    fun targetIdentityRoundTripsThroughPersistentStore() {
        val file = File.createTempFile("agent-traces-target", ".json").apply { deleteOnExit() }
        val store = AgentTraceStore(file)
        store.save(listOf(
            trace("target-trace").copy(
                model = "requested-model",
                provider = "requested-provider",
                requestedModel = "requested-model",
                requestedProvider = "requested-provider",
                resolvedModel = "local-model",
                resolvedProvider = "local",
                fallbackReason = "cloud unavailable",
            ),
        ))

        val restored = store.load().single()
        assertEquals("requested-model", restored.requestedModel)
        assertEquals("requested-provider", restored.requestedProvider)
        assertEquals("local-model", restored.resolvedModel)
        assertEquals("local", restored.resolvedProvider)
        assertEquals("cloud unavailable", restored.fallbackReason)
    }

    @Test
    fun saveBoundsTotalBytesAndKeepsNewestCompleteRecords() {
        val file = File.createTempFile("agent-traces-budget", ".json").apply { deleteOnExit() }
        val store = AgentTraceStore(file)
        val traces = (0 until 32).map { index ->
            trace("trace-$index").copy(finalResult = "x".repeat(120_000))
        }

        store.save(traces)

        assertTrue(file.length() <= AgentTraceStore.MAX_STORE_BYTES)
        assertTrue(store.load().lastOrNull()?.id == "trace-31")
    }

    @Test
    fun reconstructionTimelineAndAgentIdentityRoundTrip() {
        val file = File.createTempFile("agent-traces-reconstruction", ".json").apply { deleteOnExit() }
        val store = AgentTraceStore(file)
        val events = listOf(
            ExecutionTraceEvent("exec-1", 1, 100, ExecutionTraceKind.EXECUTION_STARTED, summary = "started"),
            ExecutionTraceEvent("exec-1", 2, 110, ExecutionTraceKind.TOOL_COMPLETED, summary = "tool", actionId = "a"),
            ExecutionTraceEvent("exec-1", 3, 120, ExecutionTraceKind.COMPLETED, summary = "done"),
        )
        store.save(listOf(trace("reconstruct").copy(
            executionId = "exec-1",
            agentId = "chat_agent",
            agentVersion = "7.2.1",
            timeline = events,
        )))

        val restored = store.load().single()
        assertEquals("chat_agent", restored.agentId)
        assertEquals("7.2.1", restored.agentVersion)
        assertEquals(3, restored.timeline.size)
        assertTrue(restored.isReconstructable)
    }
}
