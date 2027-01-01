package com.airi.assistant.ui.activity

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.material3.MaterialTheme
import androidx.test.platform.app.InstrumentationRegistry
import com.airi.assistant.R
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.ui.trace.UnifiedExecutionTraceEvent
import com.airi.assistant.ui.trace.UnifiedExecutionTraceGroup
import com.airi.assistant.ui.trace.UnifiedExecutionTraceProjection
import com.airi.assistant.ui.trace.UnifiedExecutionTraceSummary
import com.airi.assistant.ui.trace.UnifiedTraceCategory
import com.airi.assistant.ui.trace.InlineExecutionTrace
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AgentLifecycleTrackerPanelTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun detailsAreCollapsedUntilTheSummaryIsOpened() {
        setPanel(isWorking = false)

        assertTrue(composeRule.onAllNodesWithTag("agent-trace-list").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("agent-trace-summary").performClick()
        composeRule.onNodeWithTag("agent-trace-list").assertIsDisplayed()
    }

    @Test
    fun directResponseDoesNotShowTracePanelBeforeAnyActivityIsAdmitted() {
        composeRule.setContent {
            MaterialTheme {
                InlineExecutionTrace(
                    executionId = "direct-response-run",
                    entries = emptyList(),
                    isWorking = true,
                )
            }
        }

        assertTrue(composeRule.onAllNodesWithTag("agent-trace-summary").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("agent-trace-list").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun admissionPlanningAloneDoesNotShowExecutionPanel() {
        val executionId = "planning-only-run"
        composeRule.setContent {
            MaterialTheme {
                InlineExecutionTrace(
                    executionId = executionId,
                    entries = listOf(
                        ExecutionTraceEvent(
                            executionId = executionId,
                            sequence = 1,
                            timestampMs = 1_000L,
                            kind = ExecutionTraceKind.PLANNING,
                            summary = "Planning task",
                            machineTag = "planning",
                        ),
                    ),
                    isWorking = true,
                )
            }
        }

        assertTrue(composeRule.onAllNodesWithTag("agent-trace-summary").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun failedStepShowsPlainReasonAndNeverTheLogDetail() {
        composeRule.setContent {
            MaterialTheme {
                AgentLifecycleTrackerPanel(
                    projection = fixtureProjection().let { base ->
                        base.copy(events = base.events.map { it.copy(detailLog = "Details omitted (39 chars)") })
                    },
                    isWorking = false,
                )
            }
        }
        composeRule.onNodeWithTag("agent-trace-summary").performClick()
        composeRule.onNodeWithTag("agent-trace-group").performClick()
        composeRule.onNodeWithText(localized(R.string.activity_step_search)).assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("omitted", substring = true).fetchSemanticsNodes().isEmpty())
    }

    private fun setPanel(isWorking: Boolean) {
        composeRule.setContent {
            MaterialTheme {
                AgentLifecycleTrackerPanel(
                    projection = fixtureProjection(),
                    isWorking = isWorking,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    private fun localized(resId: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resId, *args)

    private fun fixtureProjection(): UnifiedExecutionTraceProjection {
        val events = listOf(
            event("file-1", UnifiedTraceCategory.FILE, TaskStatus.COMPLETED, "Read file"),
            event("command-1", UnifiedTraceCategory.COMMAND, TaskStatus.COMPLETED, "Run command"),
            event("tool-1", UnifiedTraceCategory.TOOL, TaskStatus.FAILED, "Invoke tool"),
            event("search-1", UnifiedTraceCategory.SEARCH, TaskStatus.COMPLETED, "Search web"),
            event("memory-1", UnifiedTraceCategory.MEMORY, TaskStatus.WAITING, "Read memory"),
            event("plan-1", UnifiedTraceCategory.PLAN, TaskStatus.RUNNING, "Planning task"),
            event("task-1", UnifiedTraceCategory.TASK, TaskStatus.CANCELLED, "Cancelled task"),
        )
        val groups = events.groupBy { it.category }.map { (category, groupEvents) ->
            UnifiedExecutionTraceGroup(
                id = category.name,
                title = category.name,
                category = category,
                events = groupEvents,
            )
        }
        return UnifiedExecutionTraceProjection(
            events = events,
            groups = groups,
            summary = UnifiedExecutionTraceSummary(
                filesRead = 1,
                commandsExecuted = 1,
                toolsUsed = 1,
                searches = 1,
                memoryOperations = 1,
                tasks = 2,
            ),
        )
    }

    private fun event(
        id: String,
        category: UnifiedTraceCategory,
        status: TaskStatus,
        title: String,
        detailLog: String? = null,
    ) = UnifiedExecutionTraceEvent(
        executionId = "ui-test-run",
        eventId = id,
        actionId = "action-$id",
        sequence = id.hashCode().toLong(),
        timestampMs = 1_000L,
        title = title,
        status = status,
        detailLog = detailLog,
        category = category,
    )
}
