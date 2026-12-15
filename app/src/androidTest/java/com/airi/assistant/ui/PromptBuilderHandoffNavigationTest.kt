package com.airi.assistant.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PromptBuilderHandoffNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun waitsForChatDestinationAndKeepsRejectedRequestAsDraftWithoutRetry() {
        val chatDestinationComposed = mutableStateOf(false)
        val pendingRequest = mutableStateOf<String?>("improve this prompt")
        var dispatchCount = 0
        var rejectedRequest: String? = null
        var draft: String? = null
        var consumedCount = 0

        composeRule.setContent {
            if (chatDestinationComposed.value) {
                PromptBuilderHandoffEffect(
                    pendingRequest = pendingRequest.value,
                    onConsumed = {
                        consumedCount++
                        pendingRequest.value = null
                    },
                    sendMessage = {
                        dispatchCount++
                        false
                    },
                    onRejected = {
                        rejectedRequest = it
                        draft = it
                    },
                )
            }
        }

        composeRule.runOnIdle {
            assertEquals(0, dispatchCount)
            assertEquals("improve this prompt", pendingRequest.value)
            chatDestinationComposed.value = true
        }

        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(1, dispatchCount)
            assertEquals(1, consumedCount)
            assertEquals("improve this prompt", rejectedRequest)
            assertEquals("rejected request must remain an editable draft", "improve this prompt", draft)
            assertEquals(null, pendingRequest.value)

            chatDestinationComposed.value = false
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { chatDestinationComposed.value = true }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals("recomposition/navigation must not dispatch a rejected request again", 1, dispatchCount)
            assertEquals("improve this prompt", draft)
            assertEquals(null, pendingRequest.value)
        }
    }

    @Test
    fun acceptedRequestIsSentOnceAndNotReplayedOnRecomposition() {
        val pendingRequest = mutableStateOf<String?>("send once")
        var dispatchCount = 0

        composeRule.setContent {
            PromptBuilderHandoffEffect(
                pendingRequest = pendingRequest.value,
                onConsumed = { pendingRequest.value = null },
                sendMessage = {
                    dispatchCount++
                    true
                },
                onRejected = { error("accepted request must not be reported as rejected") },
            )
        }

        composeRule.waitForIdle()
        composeRule.runOnIdle { pendingRequest.value = "" }
        composeRule.waitForIdle()
        composeRule.runOnIdle { pendingRequest.value = null }
        composeRule.waitForIdle()

        composeRule.runOnIdle { assertEquals(1, dispatchCount) }
    }
}
