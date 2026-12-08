package com.airi.assistant.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ExecutionFirewallTest {

    @Test
    fun actualAgentLoopToolsAreMappedToScopedPermissions() {
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
            ToolPermissionPolicy.permissionFor("read_screen")
        )
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
            ToolPermissionPolicy.permissionFor(" tap ")
        )
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.SEARCH_WEB,
            ToolPermissionPolicy.permissionFor("fetch_url")
        )
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.READ_MEMORY,
            ToolPermissionPolicy.permissionFor("memory_recall")
        )
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.WRITE_NOTES,
            ToolPermissionPolicy.permissionFor("create_note")
        )
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.EXECUTE_TERMINAL,
            ToolPermissionPolicy.permissionFor("terminal_execute")
        )
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
            ToolPermissionPolicy.permissionFor("generate_image_from_prompt")
        )
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
            ToolPermissionPolicy.permissionFor("generate_document")
        )
    }

    @Test
    fun unknownToolsRemainDenied() {
        assertFalse(ToolPermissionPolicy.permissionFor("unregistered_tool") != null)
    }

    @Test
    fun everyBuiltinToolHasAnExplicitPermissionMapping() {
        assertTrue(
            "Unmapped builtin tools: ${ToolPermissionPolicy.unmappedBuiltinToolNames()}",
            ToolPermissionPolicy.unmappedBuiltinToolNames().isEmpty(),
        )
    }

    @Test
    fun unknownToolsAreDeniedByTheFirewall() {
        val firewall = ExecutionFirewall(ScopedPermissionRegistry())
        assertThrows(ExecutionFirewall.UnknownToolException::class.java) {
            firewall.guard("agent_loop", "unregistered_tool")
        }
    }

    @Test
    fun dynamicConnectorAndSkillToolsReachTheirGovernedBridges() {
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.CALL_CONNECTOR_API,
            ToolPermissionPolicy.permissionFor("connector_github_get_repos")
        )
        assertEquals(
            ScopedPermissionRegistry.AgentPermission.INVOKE_SKILL,
            ToolPermissionPolicy.permissionFor("skill_drive_search")
        )
    }

    @Test
    fun permissionGrantAndFirewallGuardDoNotDependOnAndroidLogger() {
        val registry = ScopedPermissionRegistry()
        registry.grant(
            "agent_loop",
            ScopedPermissionRegistry.AgentPermission.CALL_CONNECTOR_API,
        )

        val firewall = ExecutionFirewall(registry)
        firewall.guard("agent_loop", "connector_github_get_repos")
    }

    @Test
    fun agentLoopCanGuardDynamicConnectorAndSkillCalls() {
        val registry = ScopedPermissionRegistry()
        // Keep this JVM unit test independent from Application/LoggingService
        // bootstrap; it verifies the firewall contract, not app startup.
        registry.grant(
            "agent_loop",
            ScopedPermissionRegistry.AgentPermission.CALL_CONNECTOR_API,
            ScopedPermissionRegistry.AgentPermission.INVOKE_SKILL,
        )
        val firewall = ExecutionFirewall(registry)

        firewall.guard("agent_loop", "connector_github_get_repos")
        firewall.guard("agent_loop", "skill_drive_search")
    }

    @Test
    fun skillCallIsDeniedWhenTheSandboxPrincipalLacksSkillGrant() {
        val registry = ScopedPermissionRegistry()
        val firewall = ExecutionFirewall(registry)

        assertThrows(ScopedPermissionRegistry.PermissionDeniedException::class.java) {
            firewall.guard("agent_loop", "skill_external_action")
        }
    }
}

class ExecutionFirewallAuditP2Test {
    @Test
    fun emailAndDriveToolsNoLongerRideOnReadFiles() {
        assertEquals(ScopedPermissionRegistry.AgentPermission.READ_EMAIL, ToolPermissionPolicy.permissionFor("gmail_list_emails"))
        assertEquals(ScopedPermissionRegistry.AgentPermission.READ_DRIVE, ToolPermissionPolicy.permissionFor("drive_search_file"))
    }

    @Test
    fun readFilesGrantDoesNotAllowEmail() {
        val registry = ScopedPermissionRegistry()
        registry.grant("a", ScopedPermissionRegistry.AgentPermission.READ_FILES)
        val fw = ExecutionFirewall(registry)
        org.junit.Assert.assertFalse(fw.allows("a", "gmail_list_emails"))
        org.junit.Assert.assertTrue(fw.allows("a", "file_read"))
    }

    @Test
    fun allowsDoesNotConsumeRateBudget() {
        val registry = ScopedPermissionRegistry()
        registry.grant("a", ScopedPermissionRegistry.AgentPermission.READ_FILES)
        val fw = ExecutionFirewall(registry)
        repeat(ExecutionFirewall.BUCKET_CAPACITY * 3) { fw.allows("a", "file_read") }
        assertEquals(ExecutionFirewall.BUCKET_CAPACITY, fw.remaining("a"))
        fw.guard("a", "file_read")
        assertEquals(ExecutionFirewall.BUCKET_CAPACITY - 1, fw.remaining("a"))
        assertEquals(ExecutionFirewall.BUCKET_CAPACITY - 1, fw.rateLimitSnapshot()["a"])
    }
}
