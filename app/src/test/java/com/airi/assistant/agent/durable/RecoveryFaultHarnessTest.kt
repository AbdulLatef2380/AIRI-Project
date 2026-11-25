package com.airi.assistant.agent.durable

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecoveryFaultHarnessTest {
    private class Clock(var time: Long = 100L) : RecoveryClock { override fun nowMs() = time }
    private class Process(private val crashAt: String? = null) : RecoveryProcessGate {
        val checkpoints = mutableListOf<String>()
        override fun checkpoint(name: String) {
            checkpoints += name
            if (name == crashAt) error("injected process death at barrier")
        }
    }
    private class Store(var valid: Boolean = true) : RecoveryStorageFault { override fun validateCheckpoint(task: DurableTask) = valid }
    private class Network(var result: NetworkObservation = NetworkObservation(true)) : RecoveryNetworkFault { override fun observe() = result }
    private class Provider(var result: ProviderObservation = ProviderObservation(ProviderFault.NONE)) : RecoveryProviderFault { override fun classify() = result }
    private fun task() = DurableTask(id="fixture-task", title="safe-fixture", description="synthetic", agentId="test", input="[omitted]", plan=listOf(TaskPlanStep("step-1", "synthetic step"))).beginRun("run-1", nowMs=10L)
    private fun harness(
        clock: Clock=Clock(), process: Process=Process(), store: Store=Store(), network: Network=Network(),
        provider: Provider=Provider(), artifacts: MutableList<RecoveryFixture> = mutableListOf(),
        transitionStore: RecoveryTransitionStore = object : RecoveryTransitionStore { override fun commit(task: DurableTask) = Unit },
    ) = RecoveryFaultHarness(clock, process, store, network, provider, artifacts::add, transitionStore)

    @Test fun deadlineAndProcessStopHaveCrashBarriersAndPersistedStatusMetadata() {
        val artifacts = mutableListOf<RecoveryFixture>(); val process = Process(); val h=harness(process=process, artifacts=artifacts)
        assertEquals(DurableTaskStatus.PAUSED_BUDGET, h.deadline(task()).status)
        assertEquals(DurableTaskStatus.PAUSED, h.processStop(task()).status)
        assertEquals(listOf("before-persisted-transition", "after-persisted-transition"), process.checkpoints)
        assertEquals("RUNNING->PAUSED", artifacts.last().transition)
        assertEquals(100L, artifacts.last().occurredAtMs)
        assertTrue(artifacts.all { !it.safeToReplay })
    }

    @Test fun processDeathBeforeCommitLeavesOldStateAndAfterCommitKeepsPausedCheckpoint() {
        val beforeRows = mutableListOf<DurableTask>()
        val before = harness(process = Process("before-persisted-transition"), transitionStore = object : RecoveryTransitionStore {
            override fun commit(task: DurableTask) { beforeRows += task }
        })
        assertTrue(runCatching { before.processStop(task()) }.isFailure)
        assertTrue(beforeRows.isEmpty())

        val afterRows = mutableListOf<DurableTask>()
        val after = harness(process = Process("after-persisted-transition"), transitionStore = object : RecoveryTransitionStore {
            override fun commit(task: DurableTask) { afterRows += task }
        })
        assertTrue(runCatching { after.processStop(task()) }.isFailure)
        assertEquals(DurableTaskStatus.PAUSED, afterRows.single().status)
        assertEquals("run-1", afterRows.single().runs.single().id)
    }

    @Test fun corruptionNetworkAndProviderFaultsPreserveCorrectTypedSemantics() {
        val corrupt=harness(store=Store(false)).storageCheck(task()); assertEquals("checkpoint-invalid", corrupt.errorReason)
        val artifacts=mutableListOf<RecoveryFixture>()
        val offline=harness(network=Network(NetworkObservation(false, partialResponse=true)), artifacts=artifacts).networkCheck(task())
        assertEquals(TaskPauseReason.NETWORK, offline.pauseReason); assertEquals("PAUSED", offline.status.name)
        assertEquals("RUNNING->PAUSED", artifacts.single().transition)
        val quota=harness(provider=Provider(ProviderObservation(ProviderFault.QUOTA))).providerCheck(task())
        assertEquals(DurableTaskStatus.PAUSED_PROVIDER, quota.status); assertEquals("insufficient-quota", quota.providerPauseCode)
        val rate=harness(provider=Provider(ProviderObservation(ProviderFault.RATE_LIMIT, retryAfterMs=2000, attempt=1, maxAttempts=3))).providerCheck(task())
        assertEquals(DurableTaskStatus.QUEUED, rate.status)
        val bounded=harness(provider=Provider(ProviderObservation(ProviderFault.RATE_LIMIT, attempt=3, maxAttempts=3))).providerCheck(task())
        assertEquals(DurableTaskStatus.PAUSED, bounded.status); assertEquals(TaskPauseReason.SYSTEM, bounded.pauseReason)
        val auth=harness(provider=Provider(ProviderObservation(ProviderFault.AUTH))).providerCheck(task())
        assertEquals(DurableTaskStatus.PAUSED_PROVIDER, auth.status); assertEquals("auth", auth.providerPauseCode)
    }

    @Test fun checkpointClockDuplicateTransitionsAndDiagnosticArtifactAreDeterministic() {
        val artifacts=mutableListOf<RecoveryFixture>(); val h=harness(artifacts=artifacts); val t=task()
        assertTrue(h.clockSkew(t, 1L)); assertEquals(RecoveryFaultPoint.CLOCK_SKEW, artifacts.last().fault)
        val next=t.copy(progressMessage="new checkpoint")
        assertEquals(next, h.transitionOnce("checkpoint-1", t, next))
        assertEquals(next, h.transitionOnce("checkpoint-1", next, t))
        assertEquals(RecoveryFaultPoint.DUPLICATE_TRANSITION, artifacts.last().fault)
        assertTrue(artifacts.all { it.previousStatus.isNotBlank() && it.event.isNotBlank() && it.occurredAtMs > 0 })
    }

    @Test fun compositeRestartNeverReplaysUnknownSideEffect() {
        val artifacts=mutableListOf<RecoveryFixture>(); val clock=Clock(500); val h=harness(clock=clock, artifacts=artifacts); var current=task()
        val intent=DurableOperation(operationId="op-1", taskId=current.id, runId="run-1", stepId="step-1", actionId="write", idempotencyKey="fixture-idem-key", payloadSha256="synthetic-hash", provider="fake")
        current=current.prepareOperation(intent, clock.nowMs())!!; current=current.claimOperation("op-1", clock.nowMs())!!
        current=h.settleInterruptedOperation(current, "op-1")
        assertEquals(DurableOperationStatus.UNKNOWN, current.operations.single().status)
        current=h.processStop(current); assertEquals(DurableTaskStatus.PAUSED, current.status)
        assertTrue(runCatching { h.resumeAfterReconciliation(current, "run-2") }.isFailure)
        current=current.copy(operations=current.operations.map { it.copy(status=DurableOperationStatus.SUCCEEDED, providerReference="fixture-ref") })
        assertEquals(DurableTaskStatus.RUNNING, h.resumeAfterReconciliation(current, "run-2").status)
        assertTrue(artifacts.all { it.taskId=="fixture-task" && !it.diagnostic.contains("[omitted]") })
    }
}
