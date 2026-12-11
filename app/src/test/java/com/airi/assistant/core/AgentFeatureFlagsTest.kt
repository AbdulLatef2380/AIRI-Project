package com.airi.assistant.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AgentFeatureFlagsTest {
    @Before @After fun reset() = AgentFeatureFlags.resetToDefaults()

    @Test
    fun everyFlagHasUniqueKeyDocumentedFallbackAndKnownPhase() {
        val keys = AgentFeatureFlag.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(11, AgentFeatureFlag.entries.size)
        AgentFeatureFlag.entries.forEach {
            assertTrue("${it.name} needs a fallback description", it.fallback.isNotBlank())
            assertTrue(it.consumerPhase in 1..6)
            assertEquals(it, AgentFeatureFlag.fromKey(it.key))
        }
        assertNull(AgentFeatureFlag.fromKey("does_not_exist"))
    }

    @Test
    fun planKeysAreStable() {
        assertEquals(
            setOf(
                "canonical_execution_identity", "canonical_task_event_writer", "agent_run_projection_v2",
                "durable_chat_task_admission", "task_recovery_reconciler", "external_operation_reconciliation",
                "genui_event_journal", "genui_safe_renderer_v2", "agent_task_detail_ui",
                "diagnostic_trace_payloads", "local_cloud_runtime_router",
            ),
            AgentFeatureFlag.entries.map { it.key }.toSet(),
        )
    }

    @Test
    fun onlyTheAdditiveIdentityFlagIsOnByDefault() {
        val enabled = AgentFeatureFlag.entries.filter { AgentFeatureFlags.isEnabled(it) }
        assertEquals(listOf(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY), enabled)
    }

    @Test
    fun dependenciesGateTheFlagEvenWhenItsOwnValueIsOn() {
        AgentFeatureFlags.setEnabled(AgentFeatureFlag.AGENT_RUN_PROJECTION_V2, true)
        assertFalse(AgentFeatureFlags.isEnabled(AgentFeatureFlag.AGENT_RUN_PROJECTION_V2))
        AgentFeatureFlags.setEnabled(AgentFeatureFlag.CANONICAL_TASK_EVENT_WRITER, true)
        assertTrue(AgentFeatureFlags.isEnabled(AgentFeatureFlag.AGENT_RUN_PROJECTION_V2))
        // Turning the root off turns the whole chain off.
        AgentFeatureFlags.setEnabled(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY, false)
        assertFalse(AgentFeatureFlags.isEnabled(AgentFeatureFlag.CANONICAL_TASK_EVENT_WRITER))
        assertFalse(AgentFeatureFlags.isEnabled(AgentFeatureFlag.AGENT_RUN_PROJECTION_V2))
    }

    @Test
    fun dependencyGraphIsAcyclic() {
        fun reaches(from: AgentFeatureFlag, target: AgentFeatureFlag, seen: Set<AgentFeatureFlag> = emptySet()): Boolean =
            from.dependencies.any { it == target || (it !in seen && reaches(it, target, seen + from)) }
        AgentFeatureFlag.entries.forEach { assertFalse("${it.name} depends on itself", reaches(it, it)) }
    }

    @Test
    fun clearingAFlagRestoresItsDefault() {
        AgentFeatureFlags.setEnabled(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY, false)
        assertEquals(false, AgentFeatureFlags.explicitValue(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY))
        AgentFeatureFlags.clear(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY)
        assertNull(AgentFeatureFlags.explicitValue(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY))
        assertTrue(AgentFeatureFlags.isEnabled(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY))
    }

    @Test
    fun aThrowingStoreFallsBackToDefaultsAndNeverThrows() {
        AgentFeatureFlags.attach(object : AgentFeatureFlagStore {
            override fun read(key: String): Boolean? = error("disk gone")
            override fun write(key: String, enabled: Boolean) = error("disk gone")
            override fun clear(key: String) = error("disk gone")
        })
        assertTrue(AgentFeatureFlags.isEnabled(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY))
        assertFalse(AgentFeatureFlags.isEnabled(AgentFeatureFlag.CANONICAL_TASK_EVENT_WRITER))
        AgentFeatureFlags.setEnabled(AgentFeatureFlag.CANONICAL_TASK_EVENT_WRITER, true)
        AgentFeatureFlags.clear(AgentFeatureFlag.CANONICAL_TASK_EVENT_WRITER)
    }

    @Test
    fun switchingEveryFlagOffNeverChangesAlreadyStoredEvents() {
        val event = CanonicalTaskEvent(
            eventId = "exec-1:event:1",
            eventType = "execution.completed",
            taskId = "task-1",
            taskRunId = "run-1",
            occurredAt = 10L,
            recordedAt = 11L,
        )
        val stored = CanonicalTaskEventCodec.encode(event)
        AgentFeatureFlag.entries.forEach { AgentFeatureFlags.setEnabled(it, true) }
        val whileOn = CanonicalTaskEventCodec.decode(stored)
        AgentFeatureFlag.entries.forEach { AgentFeatureFlags.setEnabled(it, false) }
        val whileOff = CanonicalTaskEventCodec.decode(stored)
        assertEquals(CanonicalDecodeResult.Decoded(event, null), whileOn)
        assertEquals(whileOn, whileOff)
        assertEquals(stored, CanonicalTaskEventCodec.encode(event))
    }

    @Test
    fun inMemoryStoreRoundTrips() {
        val s = InMemoryAgentFeatureFlagStore()
        assertNull(s.read("k"))
        s.write("k", true); assertEquals(true, s.read("k"))
        s.write("k", false); assertEquals(false, s.read("k"))
        s.clear("k"); assertNull(s.read("k"))
    }
}
