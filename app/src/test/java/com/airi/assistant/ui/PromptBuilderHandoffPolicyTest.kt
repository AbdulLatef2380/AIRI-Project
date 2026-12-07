package com.airi.assistant.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderHandoffPolicyTest {
    @Test
    fun acceptedRequestIsSentExactlyOnce() {
        var calls = 0
        val result = PromptBuilderHandoffPolicy.dispatch("review this prompt") {
            calls++
            it == "review this prompt"
        }

        assertEquals(PromptBuilderHandoffResult.ACCEPTED, result)
        assertEquals(1, calls)
    }

    @Test
    fun rejectedRequestIsReportedWithoutRetry() {
        var calls = 0
        val result = PromptBuilderHandoffPolicy.dispatch("review this prompt") {
            calls++
            false
        }

        assertEquals(PromptBuilderHandoffResult.REJECTED, result)
        assertEquals(1, calls)
    }

    @Test
    fun thrownDispatchIsReportedWithoutRetry() {
        var calls = 0
        val result = PromptBuilderHandoffPolicy.dispatch("review this prompt") {
            calls++
            error("dispatch unavailable")
        }

        assertEquals(PromptBuilderHandoffResult.REJECTED, result)
        assertEquals(1, calls)
    }

    @Test
    fun blankRequestDoesNotCallSender() {
        var called = false
        val result = PromptBuilderHandoffPolicy.dispatch("  ") {
            called = true
            true
        }

        assertEquals(PromptBuilderHandoffResult.NO_REQUEST, result)
        assertFalse(called)
    }

    @Test
    fun acceptedAndRejectedResultsAreDistinct() {
        assertTrue(PromptBuilderHandoffPolicy.dispatch("go") { true } == PromptBuilderHandoffResult.ACCEPTED)
        assertFalse(PromptBuilderHandoffPolicy.dispatch("go") { false } == PromptBuilderHandoffResult.ACCEPTED)
    }
}
