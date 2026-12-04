package com.airi.assistant.ui.viewmodel

import com.airi.assistant.R
import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentDispatchFailurePresentationTest {
    @Test
    fun directLongTextDispatchFailuresResolveToVisibleExistingMessages() {
        assertEquals(
            R.string.attachment_capability_unavailable,
            AttachmentDispatchFailurePresentation.messageResource(AttachmentDispatchFailure.CAPABILITY_UNAVAILABLE),
        )
        assertEquals(
            R.string.attachment_capability_unknown,
            AttachmentDispatchFailurePresentation.messageResource(AttachmentDispatchFailure.CAPABILITY_UNKNOWN),
        )
        assertEquals(
            R.string.text_attachment_too_large,
            AttachmentDispatchFailurePresentation.messageResource(AttachmentDispatchFailure.TEXT_ATTACHMENT_TOO_LARGE),
        )
    }
}
