package com.airi.assistant.ai.agent.trace

import com.airi.assistant.core.ExecutionTraceBuffer
import com.airi.assistant.core.ExecutionTraceKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TraceAuditFixesPart2Test {
    @Test
    fun onlyControlKeysWithShortTokenValuesSurviveParamRedaction() {
        val safe = TraceContentPolicy.redactParams(
            mapOf(
                "limit" to "20",
                "Mode" to "append",
                "path" to "/private/secret.txt",
                "query" to "my bank password",
                "format" to "../../etc/passwd",
                "type" to "two words",
            ),
        )
        assertEquals("20", safe["limit"])
        assertEquals("append", safe["Mode"])
        assertEquals(TraceContentPolicy.OMITTED, safe["path"])
        assertEquals(TraceContentPolicy.OMITTED, safe["query"])
        assertEquals(TraceContentPolicy.OMITTED, safe["format"])
        assertEquals(TraceContentPolicy.OMITTED, safe["type"])
    }

    @Test
    fun bufferCountsEveryRefusedEventInsteadOfDroppingItSilently() {
        val buffer = ExecutionTraceBuffer()
        buffer.begin("e1")
        assertNull(buffer.append("other", ExecutionTraceKind.PLANNING, "x"))
        assertNull(buffer.append("e1", ExecutionTraceKind.PLANNING, "   "))
        assertNull(buffer.append("e1", ExecutionTraceKind.TOOL_STARTED, "no action id"))
        assertEquals(
            mapOf(
                ExecutionTraceBuffer.REJECT_EXECUTION_MISMATCH to 1,
                ExecutionTraceBuffer.REJECT_BLANK_SUMMARY to 1,
                ExecutionTraceBuffer.REJECT_MISSING_ACTION_ID to 1,
            ),
            buffer.rejectionCounts(),
        )
        buffer.begin("e2")
        assertTrue(buffer.rejectionCounts().isEmpty())
    }

    @Test
    fun aRunningSnapshotIsReadBackAsInterruptedNeverAsStillRunning() {
        val file = File.createTempFile("agent-traces-running", ".json").apply { deleteOnExit() }
        val store = AgentTraceStore(file)
        store.save(listOf(AgentTrace(id = "run-1", traceId = "run-1", originalInput = "q", finalResult = "", success = false, inProgress = true)))

        val loaded = AgentTraceStore(file).load().single()

        assertFalse(loaded.inProgress)
        assertFalse(loaded.success)
        assertEquals(AgentTraceStore.INTERRUPTED_KIND, loaded.terminalKind)
    }

    @Test
    fun aNewerSchemaRecordIsStillReadFieldByField() {
        val file = File.createTempFile("agent-traces-newer", ".json").apply { deleteOnExit() }
        val store = AgentTraceStore(file)
        store.save(listOf(AgentTrace(id = "t1", traceId = "t1", originalInput = "q", finalResult = "a", success = true)))
        val array = JSONArray(file.readText())
        array.getJSONObject(0).put("schemaVersion", AgentTrace.CURRENT_SCHEMA_VERSION + 5).put("someFutureField", JSONObject().put("x", 1))
        file.writeText(array.toString())

        val loaded = AgentTraceStore(file).load().single()

        assertEquals("t1", loaded.id)
        assertEquals(AgentTrace.CURRENT_SCHEMA_VERSION + 5, loaded.schemaVersion)
    }

    @Test
    fun aVersionOneRecordWithoutNewFieldsStillLoadsWithSafeDefaults() {
        val file = File.createTempFile("agent-traces-v1", ".json").apply { deleteOnExit() }
        file.writeText(
            JSONArray().put(
                JSONObject().put("id", "legacy").put("originalInput", "q").put("finalResult", "a").put("success", true),
            ).toString(),
        )

        val loaded = AgentTraceStore(file).load().single()

        assertEquals("legacy", loaded.id)
        assertEquals(1, loaded.schemaVersion)
        assertNull(loaded.terminalKind)
        assertTrue(loaded.steps.isEmpty())
    }
}
