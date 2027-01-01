package com.airi.assistant.ui.text

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.doubleClick
import androidx.test.platform.app.InstrumentationRegistry
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.util.MarkdownText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ContentAwareMessageRendererTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun codeCardDoesNotExposeAnExpandAction() {
        composeRule.setContent {
            AiriTheme {
                ContentAwareMessageRenderer(
                    text = "```kotlin\nval retained = true\n```",
                    messageId = "streaming-message",
                    onContentAction = { _, _ -> },
                )
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(composeRule.onAllNodesWithContentDescription(context.getString(R.string.artifact_expand)).fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("val retained = true").assertIsDisplayed()
    }

    @Test
    fun codeCopyDispatchesExactUnitTargetAndFullscreenIsNotAllowed() {
        var receivedTarget: ContentTarget? = null
        var receivedAction: ContentUnitAction? = null
        composeRule.setContent {
            AiriTheme {
                ContentAwareMessageRenderer(
                    text = "```kotlin\nval exact = 7\n```",
                    messageId = "message-actions",
                    onContentAction = { target, action ->
                        receivedTarget = target
                        receivedAction = action
                    },
                )
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        composeRule.onNodeWithContentDescription(context.getString(R.string.copy_code)).performClick()
        assertEquals(ContentUnitAction.COPY, receivedAction)
        assertEquals("val exact = 7", receivedTarget?.source)

        assertTrue(
            composeRule.onAllNodesWithContentDescription(context.getString(R.string.artifact_share))
                .fetchSemanticsNodes().isEmpty(),
        )
        receivedAction = null
        composeRule.onNodeWithText("val exact = 7").performTouchInput { doubleClick() }
        assertTrue(receivedAction == null)
    }

    @Test
    fun standaloneMarkdownCodeBlockUsesItsCopyCallback() {
        var copied: String? = null
        composeRule.setContent {
            AiriTheme {
                MarkdownText(
                    rawText = "```kotlin\nval standalone = true\n```",
                    onCopyCode = { copied = it },
                )
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithContentDescription(context.getString(R.string.copy_code)).performClick()
        assertEquals("val standalone = true", copied)
    }

    @Test
    fun incompleteStreamingCodeUsesTheSameCardAndKeepsCopyAvailable() {
        var receivedTarget: ContentTarget? = null
        composeRule.setContent {
            AiriTheme {
                ContentAwareMessageRenderer(
                    text = "```kotlin\nval partial = true",
                    isStreaming = true,
                    messageId = "streaming-card",
                    onContentAction = { target, _ -> receivedTarget = target },
                )
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        composeRule.onNodeWithText("kotlin", substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.copy_code)).performClick()
        assertEquals("val partial = true", receivedTarget?.source)
        assertTrue((receivedTarget as? ContentTarget.Block)?.complete == false)
    }

    @Test
    fun toolOutputIsSeparateAndHiddenUntilTheUserExpandsIt() {
        val toolOutput = AssistantToolOutput(
            id = "tool-message-1",
            toolName = "search",
            step = 1,
            text = "tool-only payload",
        )
        composeRule.setContent {
            AiriTheme {
                ContentAwareMessageRenderer(
                    text = "Agent-visible answer",
                    messageId = "presentation-separation",
                    toolOutputs = listOf(toolOutput),
                    onContentAction = { _, _ -> },
                )
            }
        }

        composeRule.onNodeWithText("Agent-visible answer").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("tool-only payload").fetchSemanticsNodes().isEmpty())
        // ToolOutputCard exposes the action through clickable(onClickLabel=...),
        // not as a contentDescription. Locate the accessible action itself.
        composeRule.onNode(hasClickAction()).performClick()
        composeRule.onNodeWithText("tool-only payload").assertIsDisplayed()
        composeRule.onNodeWithText("Agent-visible answer").assertIsDisplayed()
    }

    @Test
    fun completedMessagePromotesToGenUiWhenTraceMetadataArrivesLater() {
        var executionId: String? by mutableStateOf(null)
        var taskId: String? by mutableStateOf(null)
        var runId: String? by mutableStateOf(null)
        val response = """Answer before the interface.
            |```airi-ui
            |{"version":1,"title":"Generated status","blocks":[{"type":"stat","id":"status","value":"Ready"}]}
            |```""".trimMargin()

        composeRule.setContent {
            AiriTheme {
                ContentAwareMessageRenderer(
                    text = response,
                    messageId = "42",
                    onContentAction = { _, _ -> },
                    generativeUiExecutionId = executionId,
                    generativeUiTaskId = taskId,
                    generativeUiRunId = runId,
                )
            }
        }

        composeRule.onNodeWithText("Answer before the interface.").assertIsDisplayed()
        composeRule.onAllNodesWithText("Generated status").fetchSemanticsNodes().let { assertEquals(0, it.size) }

        executionId = "execution-1"
        taskId = "task-1"
        runId = "run-1"

        composeRule.onNodeWithText("Answer before the interface.").assertIsDisplayed()
        composeRule.onNodeWithText("Generated status").assertIsDisplayed()
        composeRule.onNodeWithText("Ready").assertIsDisplayed()
    }
}
