package com.airi.assistant.attachments

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentUriAccessPolicyTest {
    @Test
    fun pickerUrisRequestPersistedReadAccessIncludingImages() {
        assertTrue(AttachmentUriAccessPolicy.shouldPersistReadGrant(isAppOwnedUri = false))
    }

    @Test
    fun appOwnedComposerUrisDoNotRequestPersistedReadAccess() {
        assertFalse(AttachmentUriAccessPolicy.shouldPersistReadGrant(isAppOwnedUri = true))
    }
}
