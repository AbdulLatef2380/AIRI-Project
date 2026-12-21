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
    fun deleteMatchingRemovesAnUnreadableStoreInsteadOfLeavingDeletedContentOnDisk() {
        val file = File.createTempFile("agent-traces-corrupt", ".json").apply { deleteOnExit() }
        file.writeText("[{\"id\":\"valid-prefix\"")
        val store = AgentTraceStore(file)

        store.deleteMatching { true }

        assertTrue(!file.exists())
    }

    @Test
    fun oneDamagedRecordDoesNotHideTheRestOfTheHistory() {
        val file = File.createTempFile("agent-traces-partial", ".json").apply { deleteOnExit() }
        val store = AgentTraceStore(file)
        store.save(listOf(trace("good-1"), trace("good-2")))
        val array = JSONArray(file.readText())
        array.put(org.json.JSONObject().put("originalInput", "no id here"))
        file.writeText(array.toString())

        val loaded = AgentTraceStore(file).load()

        assertEquals(listOf("good-1", "good-2"), loaded.map { it.id })
    }

    @Test
    fun saveAfterAnUnreadableLoadMovesTheOldFileAsideInsteadOfOverwritingIt() {
        val file = File.createTempFile("agent-traces-bad-save", ".json").apply { deleteOnExit() }
        file.writeText("{not json")
        val store = AgentTraceStore(file)
        assertTrue(store.load().isEmpty())

        store.save(listOf(trace("fresh")))

        val aside = File(file.parentFile, file.name + ".corrupt").apply { deleteOnExit() }
        assertTrue(aside.exists())
        assertEquals("{not json", aside.readText())
        assertEquals(listOf("fresh"), store.load().map { it.id })
        store.clear()
        assertTrue(!aside.exists())
    }

    @Test
    fun terminalKindErrorCodeToolNameAndGovernanceSurviveARestart() {
        val file = File.createTempFile("agent-traces-fidelity", ".json").apply { deleteOnExit() }
        val store = AgentTraceStore(file)
        val event = ExecutionTraceEvent(
            "exec-f", 1, 100, ExecutionTraceKind.TOOL_FAILED, summary = "failed",
            actionId = "a1", toolName = "file_read",
        )
        val original = trace("exec-f").copy(
            terminalKind = "CANCELLED",
            steps = listOf(AgentStep(0, AgentStepType.TOOL, "file_read", errorCode = "io_error")),
            timeline = listOf(event),
        )

        store.save(listOf(original))
        val loaded = store.load().single()

        assertEquals("CANCELLED", loaded.terminalKind)
        assertEquals("io_error", loaded.steps.single().errorCode)
        assertEquals("file_read", loaded.timeline.single().toolName)
    }

    @Test
    fun clearAlsoRemovesInterruptedTempFiles() {
        val dir = java.nio.file.Files.createTempDirectory("agent-traces-clear").toFile()
        try {
            val file = File(dir, "agent_traces.json")
            val store = AgentTraceStore(file)
            store.save(listOf(trace("a")))
            val leftover = File(dir, ".agent_traces.json.77.tmp").apply { writeText("[]") }
            val unrelated = File(dir, "other.json").apply { writeText("keep") }

            store.clear()

            assertTrue(!file.exists())
            assertTrue(!leftover.exists())
            assertTrue(unrelated.exists())
        } finally {
            dir.deleteRecursively()
        }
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
