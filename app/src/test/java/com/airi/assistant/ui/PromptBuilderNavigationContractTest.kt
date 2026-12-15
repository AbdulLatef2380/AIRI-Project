package com.airi.assistant.ui

import com.airi.assistant.support.ProjectFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source-level guard for the navigation handoff from Prompt Builder to Chat.
 * The generation must be dispatched only after the Chat destination is composed.
 */
class PromptBuilderNavigationContractTest {
    private val source = ProjectFiles.text("src/main/java/com/airi/assistant/ui/AiriApp.kt")

    @Test
    fun promptBuilderHandoffIsConsumedByChatEffect() {
        assertTrue(source.contains("var pendingChatRequest by rememberSaveable"))
        assertTrue(source.contains("PromptBuilderHandoffEffect("))
        assertTrue(source.contains("pendingRequest = pendingChatRequest"))
        assertTrue(source.contains("sendMessage = chatViewModel::sendMessage"))
        assertTrue(source.contains("onConsumed = { pendingChatRequest = null }"))
        assertTrue(source.contains("chatViewModel.onInputTextChange(request)"))
        assertFalse("only the Chat destination may dispatch a pending handoff", source.contains("LaunchedEffect(pendingChatRequest, currentRoute)"))
    }

    @Test
    fun promptBuilderDoesNotDispatchDirectlyDuringNavigationCallback() {
        val callback = source.substringAfter("onDelegateToAgent = {").substringBefore("\n                            }")
        assertTrue(callback.contains("pendingChatRequest = request"))
        assertTrue(callback.contains("navController.navigate(AiriRoute.CHAT)"))
        assertFalse(callback.contains("chatViewModel.sendMessage(request)"))
    }
}
