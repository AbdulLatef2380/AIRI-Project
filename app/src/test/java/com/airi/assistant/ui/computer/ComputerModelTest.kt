package com.airi.assistant.ui.computer

import com.airi.assistant.agent.loop.tool.AgentFileHistory
import com.airi.assistant.core.LiveStepDetail
import com.airi.assistant.ui.activity.ActivityStep
import com.airi.assistant.ui.activity.StepKind
import com.airi.assistant.ui.activity.StepState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComputerModelTest {
    private fun step(id: String, kind: StepKind, state: StepState = StepState.DONE) =
        ActivityStep(id, kind, state, id, null, null, id)

    @Test
    fun linksLoseSurroundingPunctuationButKeepBalancedBrackets() {
        val text = "See (https://a.example/x). Then https://en.wikipedia.org/wiki/A_(b)، و https://a.example/x"
        assertEquals(listOf("https://a.example/x", "https://en.wikipedia.org/wiki/A_(b)"), extractLinks(text))
    }

    @Test
    fun filesComeFromSnapshotsWithLineCounts() {
        val snapshots = listOf(
            AgentFileHistory.Snapshot(1, 1L, "a.kt", null, "one\ntwo\n"),
            AgentFileHistory.Snapshot(2, 2L, "a.kt", "one\ntwo\n", "one\nthree\nfour\n"),
            AgentFileHistory.Snapshot(3, 3L, "b.md", "old\n", "new\n"),
        )
        val result = buildAchievements(emptyList(), { null }, snapshots)
        assertEquals(1, result.createdCount)
        assertEquals(1, result.editedCount)
        assertEquals(4, result.addedLines)
        assertEquals(1, result.removedLines)
    }

    @Test
    fun aFailedWriteOrSearchIsNotAnAchievement() {
        val details = mapOf(
            "w" to LiveStepDetail(inputs = mapOf("filename" to "a.txt"), before = "", after = "x"),
            "s" to LiveStepDetail(inputs = mapOf("query" to "q"), output = "https://a.example"),
        )
        val steps = listOf(
            step("w", StepKind.FILE_WRITE, StepState.FAILED),
            step("s", StepKind.SEARCH, StepState.INTERRUPTED),
        )
        val result = buildAchievements(steps, { details[it] }, emptyList())
        assertTrue(result.files.isEmpty())
        assertTrue(result.sources.isEmpty())
        assertEquals(2, result.problems.size)
        assertEquals(0, result.doneSteps)
    }

    @Test
    fun stepDetailsCoverFilesAndCommandsWithoutSnapshots() {
        val details = mapOf(
            "w" to LiveStepDetail(inputs = mapOf("filename" to "a.txt"), before = "", after = "x\ny"),
            "c" to LiveStepDetail(inputs = mapOf("command" to "ls"), output = "a.txt"),
        )
        val steps = listOf(step("w", StepKind.FILE_WRITE), step("c", StepKind.COMMAND, StepState.FAILED))
        val result = buildAchievements(steps, { details[it] }, emptyList())
        assertEquals("a.txt", result.files.single().name)
        assertTrue(result.files.single().created)
        assertEquals(2, result.files.single().added)
        assertEquals(StepState.FAILED, result.commands.single().state)
    }

    @Test
    fun theScreenFollowsTheRunningStepUntilOneIsPinned() {
        val steps = listOf(step("1", StepKind.TOOL), step("2", StepKind.TOOL, StepState.RUNNING), step("3", StepKind.TOOL))
        assertEquals("2", shownStep(steps, null)?.id)
        assertEquals("1", shownStep(steps, "1")?.id)
        assertEquals("2", shownStep(steps, "gone")?.id)
        assertEquals(null, shownStep(emptyList(), null))
    }
}
