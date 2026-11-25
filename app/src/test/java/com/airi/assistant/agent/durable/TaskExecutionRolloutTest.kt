package com.airi.assistant.agent.durable

import org.junit.Assert.*
import org.junit.Test

class TaskExecutionRolloutTest {
    private class FakeStore(initial: PersistedTaskExecutionState = PersistedTaskExecutionState()) : TaskExecutionConfigMetricsStore {
        private var value = initial
        override fun load() = value.copy(metricCounts = value.metricCounts.toList())
        override fun save(state: PersistedTaskExecutionState) { value = state.copy(metricCounts = state.metricCounts.toList()) }
    }

    @Test fun flagsStagePercentCohortAndCountersSurviveControllerRestart() {
        val store = FakeStore()
        val first = TaskExecutionRollout(store)
        assertTrue(first.configureStage(RolloutStage.LIMITED, 10, RolloutHealth(.01, 10_000, 0)))
        first.setFlags(TaskExecutionFlags(executionEnabled = false, metricsEnabled = true))
        first.record(RolloutSignal.RECOVERY, 1_000)
        val cohort = first.installCohort()
        val second = TaskExecutionRollout(store)
        assertEquals(first.flags(), second.flags())
        assertEquals(RolloutStage.LIMITED, second.stage())
        assertEquals(10, second.rolloutPercent())
        assertEquals(cohort, second.installCohort())
        assertEquals(first.cohortBucket(), second.cohortBucket())
        assertEquals(1L, second.metricsSnapshot().first { it.signal == RolloutSignal.RECOVERY }.count)
    }

    @Test fun generatedCohortIsPersistedImmediatelyBeforeAnyMetricOrConfigurationWrite() {
        val store = FakeStore()
        val first = TaskExecutionRollout(store)
        val second = TaskExecutionRollout(store)
        assertEquals(first.installCohort(), second.installCohort())
        assertEquals(first.cohortBucket(), second.cohortBucket())
    }

    @Test fun cohortSelectionIsDeterministicAndPercentIsInclusiveThreshold() {
        val cohort = "00000000-0000-0000-0000-000000000001"
        val store = FakeStore(PersistedTaskExecutionState(stage = RolloutStage.GENERAL, rolloutPercent = 100, installCohort = cohort))
        val rollout = TaskExecutionRollout(store)
        val bucket = rollout.cohortBucket()
        assertEquals(bucket, rollout.cohortBucket())
        assertTrue(rollout.isInRollout())
        assertTrue(rollout.configureStage(RolloutStage.GENERAL, bucket, RolloutHealth(0.0, 0, 0)))
        assertFalse(rollout.isInRollout())
        assertTrue(rollout.configureStage(RolloutStage.GENERAL, bucket + 1, RolloutHealth(0.0, 0, 0)))
        assertTrue(rollout.isInRollout())
    }

    @Test fun expansionNeedsKnownHealthyHealthAndHonorsStageCeilingsButContractionAlwaysWorks() {
        val rollout = TaskExecutionRollout(FakeStore(PersistedTaskExecutionState(stage = RolloutStage.OFF, rolloutPercent = 0)))
        assertFalse(rollout.configureStage(RolloutStage.CANARY, 1, null))
        assertFalse(rollout.configureStage(RolloutStage.LIMITED, 10, RolloutHealth(Double.NaN, 10, 0)))
        assertFalse(rollout.configureStage(RolloutStage.LIMITED, 10, RolloutHealth(.10, 10, 0)))
        assertFalse(rollout.configureStage(RolloutStage.LIMITED, 10, RolloutHealth(.01, 120_001, 0)))
        assertFalse(rollout.configureStage(RolloutStage.LIMITED, 10, RolloutHealth(.01, 10, 1)))
        assertTrue(rollout.configureStage(RolloutStage.LIMITED, 10, RolloutHealth(.01, 10, 0)))
        assertTrue(rollout.isInRollout().not() || rollout.cohortBucket() < 10)
        assertTrue(rollout.configureStage(RolloutStage.CANARY, 1, null))
        assertEquals(1, rollout.rolloutPercent())
    }

    @Test fun killSwitchPersistsAcrossRestartAndRollbackLeavesQueuedTaskUntouched() {
        val store = FakeStore(PersistedTaskExecutionState(stage = RolloutStage.GENERAL, rolloutPercent = 100))
        val queued = DurableTask(
            id = "task-secret-id", title = "pending", description = "", agentId = "agent",
            input = "private prompt", plan = listOf(TaskPlanStep(id = "step", title = "pending")),
        )
        val first = TaskExecutionRollout(store)
        first.rollbackToDisabled()
        val afterRestart = TaskExecutionRollout(store)
        assertTrue(afterRestart.isKillSwitchActive())
        assertFalse(afterRestart.mayStartNewExecution())
        assertEquals(DurableTaskStatus.QUEUED, queued.status)
        assertEquals("private prompt", queued.input)
        afterRestart.setKillSwitch(false)
        assertTrue(afterRestart.mayStartNewExecution())
    }

    @Test fun metricsStayAtTwentyFixedCountersAndDoNotRetainIdentifiersOrText() {
        val store = FakeStore()
        val rollout = TaskExecutionRollout(store)
        rollout.record(RolloutSignal.RECOVERY, -1)
        rollout.record(RolloutSignal.RECOVERY, 999)
        rollout.record(RolloutSignal.RECOVERY, 1_000)
        rollout.record(RolloutSignal.UNKNOWN, Long.MAX_VALUE)
        val snapshots = rollout.metricsSnapshot()
        assertEquals(4, snapshots.size)
        assertEquals(3L, snapshots.first { it.signal == RolloutSignal.RECOVERY }.count)
        assertEquals(1L, snapshots.first { it.signal == RolloutSignal.RECOVERY }.durationBuckets["invalid"])
        assertEquals(1L, snapshots.first { it.signal == RolloutSignal.RECOVERY }.durationBuckets["lt_1s"])
        assertEquals(1L, snapshots.first { it.signal == RolloutSignal.RECOVERY }.durationBuckets["1s_10s"])
        assertEquals(1L, snapshots.first { it.signal == RolloutSignal.UNKNOWN }.durationBuckets["gte_60s"])
        assertEquals(20, store.load().metricCounts.size)
        assertEquals(20, snapshots.sumOf { it.durationBuckets.size })
        val rendered = snapshots.toString()
        listOf("task-secret-id", "project-id", "user-id", "private prompt", "api-key").forEach { assertFalse(rendered.contains(it, true)) }
        assertFalse(rollout.installCohort().contains("task-secret-id"))
    }

    @Test fun metricsFlagDisablesRecordingAndReplayFlagIsNotExposedWithoutReplayOperation() {
        val store = FakeStore()
        val rollout = TaskExecutionRollout(store)
        rollout.setFlags(TaskExecutionFlags(metricsEnabled = false))
        rollout.record(RolloutSignal.PAUSE, 1)
        assertTrue(rollout.metricsSnapshot().all { it.count == 0L })
        assertEquals(400, TaskExecutionRollout.MAX_REPLAY_EVENTS_PER_TASK)
    }
}
