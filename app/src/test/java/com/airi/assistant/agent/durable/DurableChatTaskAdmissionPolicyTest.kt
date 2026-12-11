package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DurableChatTaskAdmissionPolicyTest {
    @Test
    fun plainConversationStaysNonDurable() {
        val decision = DurableChatTaskAdmissionPolicy.classify("hello, how are you?")
        assertEquals(DurableChatTaskAdmissionPolicy.Kind.CONVERSATION, decision.kind)
        assertFalse(decision.requiresDurableTask)
    }

    @Test
    fun connectorReadIsDurableButWebAnalysisCanRemainChat() {
        val connector = DurableChatTaskAdmissionPolicy.classify("read my Gmail inbox")
        assertEquals(DurableChatTaskAdmissionPolicy.Kind.TOOL_READ, connector.kind)
        assertTrue(connector.requiresDurableTask)

        val web = DurableChatTaskAdmissionPolicy.classify("search the web for the latest Android release")
        assertFalse(web.requiresDurableTask)
    }

    @Test
    fun sideEffectsAndArtifactsAreDurable() {
        assertTrue(
            DurableChatTaskAdmissionPolicy.classify("send an email through Gmail").requiresDurableTask,
        )
        assertTrue(
            DurableChatTaskAdmissionPolicy.classify("create a Word document about the project").requiresDurableTask,
        )
    }
}
