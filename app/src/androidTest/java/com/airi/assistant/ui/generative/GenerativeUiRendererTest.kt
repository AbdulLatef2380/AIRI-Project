package com.airi.assistant.ui.generative

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalLayoutDirection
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

    @Test
    fun allGenerativeUiBlocksRemainReadableInRtl() {
        val rtlSource = """```airi-ui
{"version":1,"title":"لوحة RTL","blocks":[
{"type":"stat","id":"stat","title":"الحالة","value":"42"},
{"type":"bar_chart","id":"bar","labels":["يناير","فبراير"],"values":[2,4]},
{"type":"pie_chart","id":"pie","labels":["أ","ب"],"values":[3,2]},
{"type":"tabs","id":"tabs","items":[{"id":"one","label":"الأول","body":"محتوى"}]},
{"type":"timeline","id":"timeline","items":[{"id":"step","label":"البدء","detail":"تم","status":"ناجح"}]},
{"type":"route","id":"route","stops":[{"id":"a","label":"المحطة الأولى","location":"القاهرة"},{"id":"b","label":"المحطة الثانية","location":"الجيزة"}]},
{"type":"table","id":"table","headers":["الاسم","القيمة"],"rows":[["أ","1"]]},
{"type":"checklist","id":"check","items":[{"id":"done","label":"مهمة","checked":true}]}
]}\n```"""
        val compiled = requireNotNull(GenerativeUiCompiler.compile(rtlSource))
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AiriTheme { GenerativeUiRenderer(compiled = compiled, scrollable = true) }
            }
        }
        composeRule.onNodeWithText("لوحة RTL").assertIsDisplayed()
        composeRule.onNodeWithText("يناير").assertIsDisplayed()
        composeRule.onNodeWithText("المحطة الأولى").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("مهمة").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun remainingGenerativeUiBlocksRemainReadableInRtl() {
        val rtlSource = """```airi-ui
{"version":1,"title":"تفاعل RTL","blocks":[
{"type":"line_chart","id":"line","labels":["س","ص"],"values":[1,3]},
{"type":"image","id":"image","alt":"صورة تجريبية","source":"https://example.com/image.png"},
{"type":"cards","id":"cards","items":[{"id":"card","title":"بطاقة","body":"تفصيل","actionId":"card_action"}]},
{"type":"diagram","id":"diagram","nodes":[{"id":"node_a","label":"العقدة","description":"تفصيل العقدة"}],"edges":[]},
{"type":"form","id":"form","fields":[{"id":"name","label":"الاسم","required":true}],"submitLabel":"إرسال"},
{"type":"actions","id":"actions","options":[{"id":"local_action","label":"إجراء محلي","prompt":"تبديل العرض","local":true}]},
{"type":"rating","id":"rating","label":"التقييم","maximum":5,"initialValue":2}
]}\n```"""
        val compiled = requireNotNull(GenerativeUiCompiler.compile(rtlSource))
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AiriTheme { GenerativeUiRenderer(compiled = compiled, scrollable = true) }
            }
        }
        composeRule.onNodeWithText("س").assertIsDisplayed()
        composeRule.onNodeWithText("بطاقة").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("العقدة").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("الاسم").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("إجراء محلي").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("التقييم").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun breakpointSemanticsAreReportedForCompactMediumAndExpanded() {
        val source = """```airi-ui
{"version":1,"title":"Breakpoint","blocks":[{"type":"stat","id":"stat","value":"1"}]}
```"""
        val compiled = requireNotNull(GenerativeUiCompiler.compile(source))
        val width = mutableStateOf(320.dp)
        composeRule.setContent {
            AiriTheme { GenerativeUiRenderer(compiled = compiled, modifier = Modifier.requiredWidth(width.value)) }
        }
        listOf(320 to "compact", 500 to "medium", 720 to "expanded").forEach { (widthPx, name) ->
            width.value = widthPx.dp
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Breakpoint, $name layout").assertIsDisplayed()
        }
    }
}
