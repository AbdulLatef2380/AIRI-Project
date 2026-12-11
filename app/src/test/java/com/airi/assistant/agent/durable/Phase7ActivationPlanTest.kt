package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase7ActivationPlanTest {
    @Test
    fun activationMustFollowThePublishedOrder() {
        val plan = Phase7ActivationPlan()

        assertEquals(Phase7ActivationStep.CANONICAL_IDENTITY, plan.nextStep())
        assertFalse(plan.activate(Phase7ActivationStep.MODEL_TURN_LOGGING))
        assertTrue(plan.activate(Phase7ActivationStep.CANONICAL_IDENTITY))
        assertEquals(Phase7ActivationStep.INTERNAL_EVENT_WRITER, plan.nextStep())
        assertFalse(plan.activate(Phase7ActivationStep.CANONICAL_IDENTITY))
    }

    @Test
    fun activationCannotBeClaimedCompleteBeforeTheFinalCompatibilityGate() {
        val plan = Phase7ActivationPlan()
        Phase7ActivationStep.values().dropLast(1).forEach { assertTrue(plan.activate(it)) }

        assertEquals(Phase7ActivationStep.REMOVE_COMPATIBILITY_WRITERS, plan.nextStep())
        assertFalse(plan.isComplete())
        assertTrue(plan.activate(Phase7ActivationStep.REMOVE_COMPATIBILITY_WRITERS))
        assertFalse(plan.activate(Phase7ActivationStep.REMOVE_COMPATIBILITY_WRITERS))
        assertTrue(plan.isComplete())
    }

    @Test
    fun restoredCompletedStepsAreAcceptedOnlyWhenTheyFormTheOrderedPrefix() {
        val valid = Phase7ActivationPlan(
            setOf(
                Phase7ActivationStep.CANONICAL_IDENTITY,
                Phase7ActivationStep.INTERNAL_EVENT_WRITER,
            ),
        )
        assertEquals(Phase7ActivationStep.PROJECTION_SHADOW, valid.nextStep())

        val invalid = Phase7ActivationPlan(setOf(Phase7ActivationStep.PROJECTION_SHADOW))
        assertEquals(Phase7ActivationStep.CANONICAL_IDENTITY, invalid.nextStep())
        assertFalse(invalid.activate(Phase7ActivationStep.SAFE_TOOL_LOGGING))
    }
}
