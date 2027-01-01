package com.airi.assistant.execution

import com.airi.assistant.execution.cloud.DefaultCloudHttpTransport
import com.airi.assistant.net.CredentialRedirectGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialRedirectGuardTest {
    @Test fun `keys stay on the host they were sent to`() {
        assertFalse(CredentialRedirectGuard.leavesOrigin("api.anthropic.com", "API.anthropic.com"))
        assertTrue(CredentialRedirectGuard.leavesOrigin("api.anthropic.com", "attacker.example"))
    }

    @Test fun `cloud adapter connections do not follow redirects`() {
        // open() creates the object only; nothing is sent.
        assertFalse(DefaultCloudHttpTransport.open("https://api.anthropic.com/v1/messages").instanceFollowRedirects)
    }
}
