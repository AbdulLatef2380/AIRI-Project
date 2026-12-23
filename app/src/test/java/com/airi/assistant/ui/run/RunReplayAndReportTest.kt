package com.airi.assistant.ui.run

import com.airi.assistant.ai.agent.trace.AgentStep
import com.airi.assistant.ai.agent.trace.AgentStepType
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ai.agent.trace.TraceContentPolicy
import com.airi.assistant.ui.generative.GenerativeUiBlock
import com.airi.assistant.ui.generative.GenerativeUiLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunReplayAndReportTest {
    private fun tool(
        name: String,
        i: Int = 1,
        ms: Long = 0L,
        ok: Boolean = true,
        params: Map<String, String> = emptyMap(),
        action: String? = null,
        parent: String? = null,
    ) = AgentStep(
        i, AgentStepType.TOOL, name, inputParams = params, success = ok,
        error = if (ok) null else "Error omitted (code=io)", durationMs = ms, actionId = action, parentId = parent,
    )

    private fun trace(vararg steps: AgentStep) = AgentTrace(originalInput = "x", success = true, steps = steps.toList())

    private val labels = RunReportLabels(
        title = "t", summary = "s", duration = "d", steps = "st", failedSteps = "f", tokens = "tk",
        cost = "c", costEstimated = "est", costPartial = "part", slowest = "sl", secondsUnit = "s",
        byKind = "k", modelCalls = "m", columnTurn = "1", columnModel = "2", columnInput = "3",
        columnOutput = "4", path = "p", problems = "pr", statusDone = "ok", statusFailed = "bad",
        statusRunning = "run", categoryName = { it }, stepTitle = { it.name },
    )

    @Test fun withheldParameterIsNeverShownAsSubject() {
        val row = buildTimeline(trace(tool("write_file", params = mapOf("filename" to TraceContentPolicy.OMITTED))))[0]
        assertNull(row.subject)
    }

    @Test fun commandWithWithheldTextStillAppearsInTerminal() {
        val rows = buildTimeline(trace(tool("run_python", params = mapOf("command" to TraceContentPolicy.OMITTED))))
        assertEquals("run_python", buildWorkspaceSheet(rows).terminal.single().command)
    }

    @Test fun writtenSnapshotsFillTheFilesTab() {
        val rows = buildTimeline(trace(tool("write_file", params = mapOf("filename" to TraceContentPolicy.OMITTED))))
        val sheet = buildWorkspaceSheet(rows).withWrittenFiles(listOf("a.py", "a.py", "b.md"))
        assertEquals(listOf("a.py", "b.md"), sheet.files.map { it.name })
        assertTrue(sheet.files.all { it.written })
    }

    @Test fun nestingFollowsActionIdsAndIgnoresCycles() {
        val rows = buildTimeline(
            trace(
                tool("spawn_agent", 1, action = "a1"),
                tool("web_search", 2, action = "a2", parent = "a1"),
                tool("read_file", 3, action = "a3", parent = "a2"),
                tool("loop", 4, action = "a4", parent = "a4"),
            )
        )
        assertEquals(listOf(0, 1, 2, 0), rows.map { it.depth })
    }

    @Test fun searchToolsAndPlanStepsAreRecognized() {
        assertEquals("SEARCH", buildTimeline(trace(tool("web_search")))[0].category)
        assertEquals(3, planStepNumber("step_3"))
        assertNull(planStepNumber("web_search"))
    }

    @Test fun replayAdvancesStopsAndRestarts() {
        var state = RunReplay.togglePlay(RunReplayState(), 3)
        assertTrue(state.playing)
        state = RunReplay.advance(state, 3)
        assertEquals(1, state.position)
        state = RunReplay.advance(state, 3)
        assertEquals(2, state.position)
        assertFalse(state.playing)
        state = RunReplay.togglePlay(state, 3)
        assertEquals(0, state.position)
        assertTrue(state.playing)
    }

    @Test fun replaySeekClampsAndPauses() {
        val state = RunReplay.seek(RunReplayState(playing = true), 99, 4)
        assertEquals(3, state.position)
        assertFalse(state.playing)
        assertEquals(0, RunReplay.seek(state, -5, 4).position)
        assertEquals(0, RunReplay.clamp(RunReplayState(position = 7), 0).position)
    }

    @Test fun replayDelayIsBoundedAndScaled() {
        assertEquals(350L, RunReplay.delayMs(0L, 0L, 1))
        assertEquals(1_600L, RunReplay.delayMs(1_000L, 90_000L, 1))
        assertEquals(400L, RunReplay.delayMs(1_000L, 90_000L, 4))
        assertEquals(2, RunReplay.cycleSpeed(RunReplayState()).speed)
        assertEquals(1, RunReplay.cycleSpeed(RunReplayState(speed = 4)).speed)
    }

    @Test fun emptyRunHasNoReport() {
        val t = trace()
        assertNull(buildRunReport(t, buildTimeline(t), labels))
    }

    @Test fun reportStaysInsideGenerativeUiLimits() {
        val t = trace(*Array(45) { tool(if (it % 2 == 0) "web_search" else "write_file", it, ms = 100L + it, ok = it % 9 != 0) })
        val doc = buildRunReport(t, buildTimeline(t), labels)!!
        assertTrue(doc.blocks.size <= GenerativeUiLimits.MAX_BLOCKS)
        assertEquals(doc.blocks.size, doc.blocks.map { it.id }.toSet().size)
        val timeline = doc.blocks.filterIsInstance<GenerativeUiBlock.Timeline>().single()
        assertEquals(GenerativeUiLimits.MAX_ITEMS, timeline.items.size)
        val chart = doc.blocks.filterIsInstance<GenerativeUiBlock.BarChart>().single()
        assertEquals(chart.labels.size, chart.values.size)
        assertTrue(doc.blocks.filterIsInstance<GenerativeUiBlock.Cards>().all { c -> c.items.all { it.actionId == null } })
        assertTrue(doc.blocks.none { it is GenerativeUiBlock.Actions || it is GenerativeUiBlock.Form })
    }

    @Test fun rawSurfaceJsonNeverReachesTheResultText() {
        val cut = "Done.\n```airi-ui\n{\"version\":1,\"blocks\":[{\"type\":\"st"
        val answer = runAnswer(cut)
        assertEquals("Done.", answer.prose)
        assertNull(answer.ui)
        assertTrue(answer.uiOnlyInChat)
        assertNotNull(runAnswer("plain").prose)
        assertFalse(runAnswer("plain").uiOnlyInChat)
    }
}
