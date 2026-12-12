package com.airi.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionToolTraceLifecycleTest {

    @Test
    fun lifecycle_rejectsMissingAndStaleExecutionOwners() {
        val lifecycle = ExecutionToolTraceLifecycle()
        lifecycle.begin("execution-current")

        assertFalse(lifecycle.admitRequest("", "action-1", "read_file"))
        assertFalse(lifecycle.admitRequest("execution-stale", "action-1", "read_file"))
        assertFalse(lifecycle.admitRequest("execution-current", "", "read_file"))
        assertTrue(lifecycle.admitRequest("execution-current", "action-1", "read_file"))
        assertTrue(lifecycle.admitValidated("execution-current", "action-1", "read_file", passed = true))
        assertTrue(lifecycle.admitDispatched("execution-current", "action-1", "read_file"))
        assertTrue(lifecycle.admitStart("execution-current", "action-1", "read_file"))
    }

    @Test
    fun lifecycle_admitsOneStartAndOneTerminalEventPerAction() {
        val lifecycle = readyLifecycle()

        assertTrue(lifecycle.admitStart("execution-current", "action-1", "read_file"))
        assertFalse(lifecycle.admitStart("execution-current", "action-1", "read_file"))
        assertTrue(lifecycle.admitOutput("execution-current", "action-1", "read_file"))
        assertTrue(lifecycle.admitTerminal("execution-current", "action-1", "read_file", successful = true))
        assertFalse(lifecycle.admitTerminal("execution-current", "action-1", "read_file", successful = true))
        assertFalse(lifecycle.admitTerminal("execution-current", "unknown-action", "read_file", successful = true))
    }

    @Test
    fun beginningAnotherExecutionInvalidatesPreviousActionIds() {
        val lifecycle = readyLifecycle()
        assertTrue(lifecycle.admitStart("execution-current", "action-1", "read_file"))

        lifecycle.begin("execution-new")

        assertFalse(lifecycle.admitTerminal("execution-current", "action-1", "read_file", successful = false))
        assertTrue(lifecycle.admitRequest("execution-new", "action-1", "read_file"))
        assertTrue(lifecycle.admitValidated("execution-new", "action-1", "read_file", passed = true))
        assertTrue(lifecycle.admitDispatched("execution-new", "action-1", "read_file"))
        assertTrue(lifecycle.admitStart("execution-new", "action-1", "read_file"))
    }

    @Test
    fun reset_rejectsTerminalEventsFromClearedExecution() {
        val lifecycle = readyLifecycle()
        assertTrue(lifecycle.admitStart("execution-current", "action-1", "read_file"))

        lifecycle.reset()

        assertFalse(lifecycle.admitTerminal("execution-current", "action-1", "read_file", successful = false))
        assertFalse(lifecycle.admitRequest("execution-current", "action-2", "read_file"))
    }

    @Test
    fun successfulTerminalRequiresCompletedVerificationWhenVerificationStarts() {
        val lifecycle = readyLifecycle()
        assertTrue(lifecycle.admitStart("execution-current", "action-1", "read_file"))
        assertTrue(lifecycle.requireVerification("execution-current", "action-1", "read_file"))
        assertFalse(lifecycle.admitTerminal("execution-current", "action-1", "read_file", successful = true))
        assertTrue(lifecycle.completeVerification("execution-current", "action-1", "read_file"))
        assertTrue(lifecycle.isVerificationPassed("execution-current", "action-1"))
        assertTrue(lifecycle.admitTerminal("execution-current", "action-1", "read_file", successful = true))
        assertFalse(lifecycle.completeVerification("execution-current", "action-1", "read_file"))
    }

    private fun readyLifecycle(): ExecutionToolTraceLifecycle =
        ExecutionToolTraceLifecycle().also { lifecycle ->
            lifecycle.begin("execution-current")
            check(lifecycle.admitRequest("execution-current", "action-1", "read_file"))
            check(lifecycle.admitValidated("execution-current", "action-1", "read_file", passed = true))
            check(lifecycle.admitDispatched("execution-current", "action-1", "read_file"))
        }
}
