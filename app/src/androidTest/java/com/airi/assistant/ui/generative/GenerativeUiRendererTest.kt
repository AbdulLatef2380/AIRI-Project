package com.airi.assistant.ui.generative

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GenerativeUiRendererTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val source = "```airi-ui\n{" +
        "\"version\":1,\"title\":\"Review\",\"blocks\":[" +
        "{\"type\":\"actions\",\"id\":\"choices\",\"title\":\"Next step\",\"options\":[" +
        "{\"id\":\"approve\",\"label\":\"Approve\",\"prompt\":\"Approve the reviewed item\"}]}]}\n```"

    @Test
    fun actionPreviewRequiresExplicitConfirmationAndDoesNotSend() {
        var received: GenerativeUiAction? = null
        val compiled = requireNotNull(GenerativeUiCompiler.compile(source))
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        composeRule.setContent {
            AiriTheme {
                GenerativeUiRenderer(
                    compiled = compiled,
                    sourceExecutionId = "execution-1",
                    sourceMessageId = "42",
                    sourceTaskId = "task-1",
                    sourceRunId = "run-1",
                    onAction = { received = it },
                )
            }
        }

        composeRule.onNodeWithText("Approve").assertIsDisplayed().performClick()
        composeRule.onNodeWithText(context.getString(R.string.generative_ui_action_preview_title)).assertIsDisplayed()
        composeRule.onNodeWithText("[AIRI_UI_ACTION:approve] prompt=Approve the reviewed item").assertIsDisplayed()
        assertNull(received)

        composeRule.onNodeWithText(context.getString(R.string.generative_ui_action_preview_use)).performClick()
        composeRule.waitForIdle()
        assertNotNull(received)
        assertEquals("approve", received?.id)
        assertEquals("execution-1", received?.sourceExecutionId)
        assertEquals("42", received?.sourceMessageId)
        assertEquals("task-1", received?.sourceTaskId)
        assertEquals("run-1", received?.sourceRunId)
        assertEquals(1, received?.schemaVersion)
        assertEquals("[AIRI_UI_ACTION:approve] prompt=Approve the reviewed item", received?.prompt)
    }

    @Test
    fun restoredConsumedActionCannotBeReactivated() {
        val compiled = requireNotNull(GenerativeUiCompiler.compile(source))
        val restoredStore = GenerativeUiStateStore().apply {
            setActionPhase("42", "approve", GenerativeUiStateStore.ActionPhase.SUCCEEDED)
        }
        composeRule.setContent {
            AiriTheme {
                GenerativeUiRenderer(
                    compiled = compiled,
                    sourceExecutionId = "execution-1",
                    sourceMessageId = "42",
                    sourceTaskId = "task-1",
                    sourceRunId = "run-1",
                    stateStore = restoredStore,
                )
            }
        }
        composeRule.onNodeWithText("Approve").assertIsNotEnabled()
    }

    @Test
    fun localActionIsVisibleAndObservedWithoutExternalDispatch() {
        var external: GenerativeUiAction? = null
        var local: GenerativeUiAction? = null
        val localSource = "```airi-ui\n{" +
            "\"version\":1,\"blocks\":[{\"type\":\"actions\",\"id\":\"choices\",\"options\":[" +
            "{\"id\":\"toggle\",\"label\":\"Toggle view\",\"prompt\":\"Toggle compact view\",\"local\":true}]}]}\n```"
        val compiled = requireNotNull(GenerativeUiCompiler.compile(localSource))

        composeRule.setContent {
            AiriTheme {
                GenerativeUiRenderer(
                    compiled = compiled,
                    sourceExecutionId = "execution-local",
                    sourceMessageId = "42",
                    sourceTaskId = "task-1",
                    sourceRunId = "run-1",
                    onAction = { external = it },
                    onLocalAction = { local = it },
                )
            }
        }

        composeRule.onNodeWithText("Toggle view").performClick()
        composeRule.waitForIdle()
        assertNull(external)
        assertNotNull(local)
        assertEquals("toggle", local?.id)
        assertEquals("execution-local", local?.sourceExecutionId)
        composeRule.onNodeWithText("Toggle view").assertIsNotEnabled()
    }

    @Test
    fun cancellingPreviewLeavesActionAvailableAndReopeningIsSafe() {
        var received: GenerativeUiAction? = null
        val compiled = requireNotNull(GenerativeUiCompiler.compile(source))
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        composeRule.setContent {
            AiriTheme {
                GenerativeUiRenderer(compiled = compiled, onAction = { received = it })
            }
        }

        composeRule.onNodeWithText("Approve").performClick()
        composeRule.onNodeWithText(context.getString(R.string.generative_ui_action_preview_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.generative_ui_action_preview_cancel)).performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(context.getString(R.string.generative_ui_action_preview_title)).assertCountEquals(0)
        assertNull(received)

        composeRule.onNodeWithText("Approve").performClick()
        composeRule.onNodeWithText(context.getString(R.string.generative_ui_action_preview_title)).assertIsDisplayed()
        assertNull(received)
    }

    @Test
    fun requiredFormFeedbackUsesAnimatedVisibilityBeforePreview() {
        val formSource = "```airi-ui\n{" +
            "\"version\":1,\"blocks\":[{\"type\":\"form\",\"id\":\"review\",\"fields\":[" +
            "{\"id\":\"name\",\"label\":\"Name\",\"required\":true}]," +
            "\"submitLabel\":\"Review\"}]}\n```"
        val compiled = requireNotNull(GenerativeUiCompiler.compile(formSource))

        composeRule.setContent {
            AiriTheme { GenerativeUiRenderer(compiled = compiled) }
        }

        composeRule.onNodeWithText("Review").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Complete the required fields before submitting.").assertIsDisplayed()
    }
}
