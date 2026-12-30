package com.airi.assistant.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentDefaultRequestTest {
    @Test fun blankInputGetsTheFallback() {
        assertEquals("analyze", AttachmentDispatchPolicy.effectiveRequest("", "analyze"))
        assertEquals("analyze", AttachmentDispatchPolicy.effectiveRequest("  \n ", "analyze"))
    }

    @Test fun typedInputIsKept() {
        assertEquals(".", AttachmentDispatchPolicy.effectiveRequest(" . ", "analyze"))
    }
}
