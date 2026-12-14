package com.airi.assistant.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android-runtime coverage for the composer. The composer is pure, but this test
 * proves class initialization and regex replacement on the Android runtime rather
 * than inferring it from the host JVM test alone.
 */
@RunWith(AndroidJUnit4::class)
class PromptDraftComposerAndroidTest {
    private val templates = PromptDraftTemplates(
        focusedFormat = "goal={{GOAL}} audience={{AUDIENCE}}",
        agentWorkflowFormat = "constraints={{CONSTRAINTS}} skills={{SKILLS}} connectors={{CONNECTORS}}",
        unspecifiedAudience = "unspecified",
        unspecifiedConstraints = "none",
        noneSelected = "none",
    )

    @Test
    fun initializesOnAndroidAndReplacesEverySupportedToken() {
        val drafts = PromptDraftComposer.generate(
            PromptDraftInput(
                goal = "Run Android verification",
                audience = "maintainers",
                constraints = "no unrelated edits",
                skills = listOf("Testing"),
                connectors = listOf("GitHub"),
            ),
            templates,
        )

        assertEquals(2, drafts.size)
        assertTrue(drafts[0].body.contains("Run Android verification"))
        assertTrue(drafts[0].body.contains("maintainers"))
        assertTrue(drafts[1].body.contains("no unrelated edits"))
        assertTrue(drafts[1].body.contains("Testing"))
        assertTrue(drafts[1].body.contains("GitHub"))
        drafts.forEach { draft ->
            assertFalse(draft.body.contains("{{"))
            assertFalse(draft.body.contains("}}"))
        }
    }
}
