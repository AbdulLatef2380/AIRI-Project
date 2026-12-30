package com.airi.assistant.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Read tools run as the agent-loop principal; the terminal principal must never own them. */
class ReadToolPrincipalTest {
    private val firewall = ExecutionFirewall(ScopedPermissionRegistry().apply { installDefaults() })

    @Test
    fun agentLoopMayRunReadToolsAndTerminalMayNot() {
        listOf("load_skill", "current_time", "web_search", "fetch_url", "memory_recall", "read_screen").forEach {
            assertTrue(it, firewall.allows("agent_loop", it))
            assertFalse(it, firewall.allows("terminal", it))
        }
    }
}
