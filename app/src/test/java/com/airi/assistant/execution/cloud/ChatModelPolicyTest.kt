package com.airi.assistant.execution.cloud

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatModelPolicyTest {
    @Test
    fun mediaModelsCannotBeTheChatModel() {
        listOf("nano-banana-pro-preview", "gemini-nano-banana-3", "gemini-omni-1.2-flash", "gpt-image-2.6-flare")
            .forEach { assertFalse(it, ChatModelPolicy.isChatModel(it)) }
        listOf("gemini-3.5-flash-lite", "llama-3.3-70b-versatile")
            .forEach { assertTrue(it, ChatModelPolicy.isChatModel(it)) }
    }
}
