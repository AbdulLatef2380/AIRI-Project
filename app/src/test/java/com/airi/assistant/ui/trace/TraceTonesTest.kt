package com.airi.assistant.ui.trace

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceTonesTest {
    @Test
    fun generativeUiTagsAreRecognised() {
        assertTrue(isGenerativeUiTag("runtime_genui_action_accepted"))
        assertTrue(isGenerativeUiTag("runtime_genui_action_rejected"))
        assertTrue(isGenerativeUiTag("runtime_genui_accepted"))
    }

    @Test
    fun otherTagsAreNotGenerativeUi() {
        assertFalse(isGenerativeUiTag(null))
        assertFalse(isGenerativeUiTag(""))
        assertFalse(isGenerativeUiTag("runtime_provider_resolved"))
        assertFalse(isGenerativeUiTag("execution_completed"))
    }
}
