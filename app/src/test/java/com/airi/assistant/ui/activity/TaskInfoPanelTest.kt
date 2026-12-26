package com.airi.assistant.ui.activity

import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.ExecutionTraceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskInfoPanelTest {
    private fun event(
        sequence: Long,
        kind: ExecutionTraceKind,
        actionId: String,
        tool: String,
        status: ExecutionTraceStatus = ExecutionTraceStatus.COMPLETED,
    ) = ExecutionTraceEvent(
        executionId = "run",
        sequence = sequence,
        timestampMs = 1_000L + sequence * 100L,
        kind = kind,
        status = status,
        summary = kind.name,
        actionId = actionId,
        toolName = tool,
    )

    private fun trace(
        id: String,
        session: String,
        timeline: List<ExecutionTraceEvent>,
        inProgress: Boolean = false,
    ) = AgentTrace(
        id = id,
        executionId = id,
        sessionId = session,
        originalInput = "request $id",
        timestamp = 1_000L,
        timeline = timeline,
        success = !inProgress,
        inProgress = inProgress,
        terminalKind = if (inProgress) null else "COMPLETED",
    )

    @Test
    fun countsOneActionPerActionIdNotPerEventOrMessage() {
        val timeline = listOf(
            event(1, ExecutionTraceKind.TOOL_STARTED, "a1", "web_search"),
            event(2, ExecutionTraceKind.TOOL_COMPLETED, "a1", "web_search"),
            event(3, ExecutionTraceKind.TOOL_STARTED, "a2", "web_search"),
            event(4, ExecutionTraceKind.TOOL_COMPLETED, "a2", "web_search"),
            event(5, ExecutionTraceKind.TOOL_STARTED, "a3", "terminal_execute"),
            event(6, ExecutionTraceKind.TOOL_FAILED, "a3", "terminal_execute", ExecutionTraceStatus.FAILED),
            event(7, ExecutionTraceKind.RESULT_RETURNED, "a3", "terminal_execute"),
        )

        val summary = summarizeTask(listOf(trace("run", "s", timeline)), "s")

        assertEquals(2, summary.actionsOf(TaskActionKind.WEB).size)
        assertEquals(1, summary.actionsOf(TaskActionKind.COMMAND).size)
        assertEquals(TaskActionOutcome.FAILED, summary.actionsOf(TaskActionKind.COMMAND).single().outcome)
    }

    @Test
    fun aggregatesRunsOfOneSessionOnly() {
        val traces = listOf(
            trace("one", "s", listOf(event(1, ExecutionTraceKind.TOOL_COMPLETED, "a", "write_file"))),
            trace("two", "s", listOf(event(2, ExecutionTraceKind.TOOL_COMPLETED, "b", "connector_github"))),
            trace("other", "another", listOf(event(3, ExecutionTraceKind.TOOL_COMPLETED, "c", "web_search"))),
        )

        val summary = summarizeTask(traces, "s", listOf(TaskFile("report.md", 5L)))

        assertEquals(2, summary.runs.size)
        assertEquals(2, summary.fileCount)
        assertEquals(1, summary.actionsOf(TaskActionKind.CONNECTOR).size)
        assertTrue(summary.actionsOf(TaskActionKind.WEB).isEmpty())
    }

    @Test
    fun finishedRunDurationDoesNotGrowWithTheClock() {
        val summary = summarizeTask(
            listOf(trace("run", "s", listOf(event(5, ExecutionTraceKind.TOOL_COMPLETED, "a", "web_search")))),
            "s",
        )

        assertEquals(500L, summary.workingMs(nowMs = 9_999_999L))
    }

    @Test
    fun blankSessionShowsNothing() {
        assertTrue(summarizeTask(listOf(trace("run", "", emptyList())), "").isEmpty)
    }

    @Test
    fun historyKeepsARunTheTraceLogNoLongerHasAndSurvivesEncoding() {
        val record = taskRunRecord(
            trace("old", "s", listOf(event(1, ExecutionTraceKind.TOOL_COMPLETED, "a", "web_search"))),
        )
        val restored = TaskHistory.decode(TaskHistory.encode(TaskHistoryState(records = mapOf(record.key to record))))

        val summary = summarizeTask(
            traces = emptyList(),
            sessionId = "s",
            history = restored.records.values,
            targets = mapOf(targetKey("old", "a") to "kotlin flows"),
        )

        assertEquals("kotlin flows", summary.actions.single().target)
    }

    @Test
    fun targetsDropUrlSecretsAndIgnoreUnlistedTools() {
        val page = taskTarget("fetch_url", mapOf("url" to "https://user:pw@example.com/docs?token=abc#x"))

        assertEquals("example.com/docs", page)
        assertEquals(null, taskTarget("type_text", mapOf("text" to "private words")))
        assertEquals("notes.txt", taskTarget("write_file", mapOf("path" to "a/b/notes.txt", "content" to "secret")))
    }

    @Test
    fun skillToolsCountAsWebOrConnectorWork() {
        assertEquals(TaskActionKind.WEB, taskActionKind("skill_web_search"))
        assertEquals(TaskActionKind.WEB, taskActionKind("skill_website_reader"))
        assertEquals(TaskActionKind.CONNECTOR, taskActionKind("skill_gmail_assistant"))
        assertEquals(TaskActionKind.OTHER, taskActionKind("skill_translator"))
    }

    @Test
    fun rewritingOneFileCountsItOnce() {
        val timeline = listOf(
            event(1, ExecutionTraceKind.TOOL_COMPLETED, "a", "write_file"),
            event(2, ExecutionTraceKind.TOOL_COMPLETED, "b", "write_file"),
            event(3, ExecutionTraceKind.TOOL_COMPLETED, "c", "write_file"),
        )
        val summary = summarizeTask(
            traces = listOf(trace("run", "s", timeline)),
            sessionId = "s",
            targets = mapOf(targetKey("run", "a") to "notes.txt", targetKey("run", "b") to "notes.txt"),
        )

        assertEquals(listOf("b", "c"), summary.writtenFiles.map { it.actionId })
        assertEquals(2, summary.fileCount)
    }

    @Test
    fun backgroundTasksSplitRunningFromFinishedNewestFirst() {
        val timeline = listOf(
            event(1, ExecutionTraceKind.TOOL_COMPLETED, "a", "terminal_execute"),
            event(2, ExecutionTraceKind.TOOL_FAILED, "b", "terminal_execute", ExecutionTraceStatus.FAILED),
            event(3, ExecutionTraceKind.TOOL_STARTED, "c", "web_search", ExecutionTraceStatus.RUNNING),
        )

        val summary = summarizeTask(listOf(trace("run", "s", timeline, inProgress = true)), "s")

        assertEquals(listOf("c"), summary.runningActions.map { it.actionId })
        assertEquals(listOf("b", "a"), summary.finishedActions.map { it.actionId })
    }

    @Test
    fun actionWaitingForApprovalIsNotShownAsRunning() {
        val timeline = listOf(
            event(1, ExecutionTraceKind.TOOL_REQUESTED, "a", "terminal_execute"),
            event(2, ExecutionTraceKind.WAITING_FOR_APPROVAL, "a", "terminal_execute", ExecutionTraceStatus.WAITING),
        )

        val summary = summarizeTask(listOf(trace("run", "s", timeline, inProgress = true)), "s")

        assertEquals(TaskActionOutcome.WAITING, summary.runningActions.single().outcome)
        assertTrue(summary.finishedActions.isEmpty())
    }

    @Test
    fun purgeReportsTheRunsWhoseDetailsMustGo() {
        val gone = TaskHistory.purge(setOf("never-recorded")) { _, _, _ -> false }

        assertEquals(setOf("never-recorded"), gone)
    }

    @Test
    fun taskTitleIsTheFirstSentenceTheAgentSaid() {
        assertEquals("Watching the CI jobs", narrationTitle("**Watching** the CI jobs. Then I report."))
        assertEquals(null, narrationTitle("  \n "))
        assertEquals(null, narrationTitle(null))
    }
}
