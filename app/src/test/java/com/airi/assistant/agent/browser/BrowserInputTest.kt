package com.airi.assistant.agent.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserInputTest {
    @Test fun domainsAndCleartextBecomeHttps() {
        assertEquals("https://example.com", BrowserInput.resolve("example.com"))
        assertEquals("https://example.com/a", BrowserInput.resolve("http://example.com/a"))
    }

    @Test fun wordsBecomeASearch() {
        assertEquals(BrowserInput.search("طقس الخرطوم"), BrowserInput.resolve("طقس الخرطوم"))
    }

    @Test fun privateAndEmptyAreRefused() {
        assertNull(BrowserInput.resolve("192.168.1.1"))
        assertNull(BrowserInput.resolve("https://localhost"))
        assertNull(BrowserInput.resolve("  "))
    }
}

class AdBlockerTest {
    @org.junit.Test fun matchesSubdomainsButNotLookalikes() {
        org.junit.Assert.assertTrue(AdBlocker.blocks("ad.doubleclick.net"))
        org.junit.Assert.assertFalse(AdBlocker.blocks("notdoubleclick.net"))
    }
}
