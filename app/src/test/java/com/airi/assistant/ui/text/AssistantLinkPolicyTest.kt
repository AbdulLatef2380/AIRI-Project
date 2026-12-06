package com.airi.assistant.ui.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantLinkPolicyTest {
    @Test fun classifies_supported_link_families() {
        assertEquals(AssistantLink.Kind.EXTERNAL_WEB, AssistantLinkPolicy.classify("https://example.com/docs")?.kind)
        assertEquals(AssistantLink.Kind.EXTERNAL_WEB, AssistantLinkPolicy.classify("https://www.example.com/docs")?.kind)
        assertEquals(AssistantLink.Kind.EXTERNAL_APP, AssistantLinkPolicy.classify("mailto:hello@example.com")?.kind)
        assertEquals(AssistantLink.Kind.INTERNAL_AIRI, AssistantLinkPolicy.classify("airi://artifact/report_1")?.kind)
        assertEquals(AssistantLink.Kind.INTERNAL_AIRI, AssistantLinkPolicy.classify("airi://agent/run/run-7")?.kind)
        assertEquals(AssistantLink.Kind.LOCAL_CONTENT, AssistantLinkPolicy.classify("content://com.example.documents/item/7")?.kind)
        assertEquals(AssistantLink.Kind.LOCAL_FILE, AssistantLinkPolicy.classify("file:///data/user/0/com.airi/files/report.pdf")?.kind)
    }

    @Test fun rejects_unsafe_or_unowned_schemes() {
        assertNull(AssistantLinkPolicy.classify("javascript:alert(1)"))
        assertNull(AssistantLinkPolicy.classify("data:text/html,<script>alert(1)</script>"))
        assertNull(AssistantLinkPolicy.classify("airi://oauth/callback?code=secret"))
        assertNull(AssistantLinkPolicy.classify("https://user:pass@example.com/private"))
    }

    @Test fun trims_bare_link_punctuation_and_normalizes_www() {
        val bare = AssistantLinkPolicy.bareLinkAt("اقرأ https://example.com/docs، الآن", 5)
        assertEquals("https://example.com/docs", bare)
        val classified = AssistantLinkPolicy.classify("https://www.example.com")
        assertTrue(classified?.isExternal == true)
    }
}
