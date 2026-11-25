package com.airi.assistant.ui.activity

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.airi.assistant.R
import com.airi.assistant.agent.durable.DurableTask
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.durable.TaskControlCommand
import com.airi.assistant.agent.durable.TaskPauseReason
import com.airi.assistant.agent.durable.TaskPlanStep
import com.airi.assistant.agent.durable.TaskRun
import com.airi.assistant.agent.durable.TaskRunStatus
import com.airi.assistant.agent.durable.TaskStepStatus
import com.airi.assistant.agent.durable.TaskTimelineEvent
import com.airi.assistant.agent.durable.TaskTimelineEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TaskTrackingCardUiTest {
    @get:Rule val rule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun task(
        status: DurableTaskStatus,
        pauseReason: TaskPauseReason? = null,
        description: String = "Prepare a concise project report",
    ) = DurableTask(
        id = "task-ui-1",
        title = "Quarterly report",
        description = description,
        agentId = "research",
        input = "must not be rendered",
        queuedAtMs = 1_000L,
        updatedAtMs = 25_000L,
        stateVersion = 7L,
        status = status,
        pauseReason = pauseReason,
        currentRunId = "run-ui-2",
        currentStepId = "step-current",
        plan = listOf(
            TaskPlanStep(
                id = "step-current",
                title = "Collect evidence",
                runId = "run-ui-2",
                status = if (status == DurableTaskStatus.COMPLETED) TaskStepStatus.COMPLETED else TaskStepStatus.RUNNING,
                toolSummary = "web_search, source_reader",
            ),
            TaskPlanStep(id = "step-next", title = "Draft summary", status = TaskStepStatus.PENDING),
        ),
        runs = listOf(
            TaskRun(
                id = "run-ui-2",
                taskId = "task-ui-1",
                startedAtMs = 2_000L,
                currentStepId = "step-current",
                status = if (status == DurableTaskStatus.COMPLETED) TaskRunStatus.COMPLETED else TaskRunStatus.RUNNING,
            ),
        ),
    )

    private fun show(task: DurableTask, onCommand: (TaskControlCommand) -> Unit = {}) {
        rule.setContent { MaterialTheme { TaskTrackingCard(task = task, onCommand = onCommand) } }
    }

    @Test fun successShowsObjectiveRunStepsToolsAndUpdateTimeWithoutRawEventDetails() {
        val completed = task(DurableTaskStatus.COMPLETED).copy(
            timeline = listOf(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.TASK_COMPLETED,
                    summary = "Objective verified",
                    detail = "private token=never-render-this",
                    recordedAtMs = 25_000L,
                ),
            ),
        )
        show(completed)

        rule.onNodeWithText("Prepare a concise project report").assertIsDisplayed()
        rule.onNodeWithTag("task-status").assertIsDisplayed()
        rule.onNodeWithText("run-ui-2").assertIsDisplayed()
        rule.onNodeWithText("Collect evidence").assertIsDisplayed()
        rule.onNodeWithText("Draft summary").assertIsDisplayed()
        rule.onNodeWithText("web_search · source_reader").assertIsDisplayed()
        rule.onNodeWithTag("task-last-updated").assertIsDisplayed()
        rule.onNodeWithText("Objective verified").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("never-render-this").fetchSemanticsNodes().isEmpty())
        rule.onAllNodesWithTag("task-control-pause").assertCountEquals(0)
        rule.onAllNodesWithTag("task-control-resume").assertCountEquals(0)
    }

    @Test fun runningPauseButtonEmitsVersionedDomainCommand() {
        val commands = mutableListOf<TaskControlCommand>()
        show(task(DurableTaskStatus.RUNNING), commands::add)

        rule.onNodeWithTag("task-control-pause").performClick()
        assertEquals(listOf(TaskControlCommand.Pause("task-ui-1", expectedStateVersion = 7L)), commands)
        rule.onNodeWithTag("task-control-cancel").assertIsDisplayed()
    }

    @Test fun pausedNetworkDisplaysReasonAndResumeUsesRenderedVersion() {
        val commands = mutableListOf<TaskControlCommand>()
        show(task(DurableTaskStatus.PAUSED, TaskPauseReason.NETWORK), commands::add)

        rule.onNodeWithText(context.getString(R.string.task_tracking_wait_network)).assertIsDisplayed()
        rule.onNodeWithTag("task-control-resume").performClick()
        assertEquals(listOf(TaskControlCommand.Resume("task-ui-1", expectedStateVersion = 7L)), commands)
    }

    @Test fun approvalPauseExplainsWaitAndDoesNotOfferGenericResume() {
        show(task(DurableTaskStatus.PAUSED, TaskPauseReason.APPROVAL))

        rule.onNodeWithText(context.getString(R.string.task_tracking_wait_approval)).assertIsDisplayed()
        rule.onNodeWithTag("task-control-resume").assertDoesNotExist()
        rule.onNodeWithTag("task-control-cancel").assertIsDisplayed()
    }

    @Test fun recoveryPauseShowsRecoveryReasonAndVersionedResume() {
        val commands = mutableListOf<TaskControlCommand>()
        show(task(DurableTaskStatus.PAUSED, TaskPauseReason.WORKER_INTERRUPTED), commands::add)

        rule.onNodeWithText(context.getString(R.string.task_tracking_wait_recovery)).assertIsDisplayed()
        rule.onNodeWithTag("task-control-resume").performClick()
        assertEquals(listOf(TaskControlCommand.Resume("task-ui-1", expectedStateVersion = 7L)), commands)
    }

    @Test fun cancellationRequiresConfirmationAndCarriesExpectedVersion() {
        val commands = mutableListOf<TaskControlCommand>()
        show(task(DurableTaskStatus.QUEUED), commands::add)

        rule.onNodeWithTag("task-control-cancel").performClick()
        rule.onNodeWithText(context.getString(R.string.task_tracking_cancel_title)).assertIsDisplayed()
        assertTrue(commands.isEmpty())
        rule.onNodeWithTag("task-control-cancel-confirm").performClick()
        assertEquals(listOf(TaskControlCommand.Cancel("task-ui-1", expectedStateVersion = 7L)), commands)
    }

    @Test fun sensitiveObjectiveIsRedacted() {
        show(task(DurableTaskStatus.RUNNING, description = "Use password=do-not-show to sign in"))
        rule.onNodeWithText(context.getString(R.string.task_tracking_sensitive_hidden)).assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("do-not-show").fetchSemanticsNodes().isEmpty())
    }
}
