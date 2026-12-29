package com.airi.assistant.agent.browser

import com.airi.assistant.agent.browser.BrowserActionGuard.Element
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserActionGuardTest {
    private fun el(tag: String, label: String, type: String = "", form: Boolean = false, method: String = "") =
        Element(tag, type, label, form, method, "")

    @Test fun linksAndSearchAreAllowed() {
        assertTrue(BrowserActionGuard.canClick(el("a", "Read more")))
        assertTrue(BrowserActionGuard.canClick(el("button", "بحث", form = true, method = "get")))
    }

    @Test fun sideEffectsStayWithUser() {
        assertFalse(BrowserActionGuard.canClick(el("button", "ادفع الآن")))
        assertFalse(BrowserActionGuard.canClick(el("button", "Next", form = true, method = "post")))
        assertFalse(BrowserActionGuard.canType(el("input", "", type = "password")))
    }
}
