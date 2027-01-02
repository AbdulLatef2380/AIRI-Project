package com.airi.assistant.connector

import com.airi.assistant.support.ProjectFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualCredentialEntryPolicyTest {
    @Test fun releaseBuildHidesPastedCredentialEntryForRestrictedConnectors() {
        ManualCredentialEntryPolicy.restrictedConnectorIds.forEach {
            assertFalse(it, ManualCredentialEntryPolicy.userEntryAllowed(it, debugBuild = false))
            // Hosted MCP connectors still connect in release, through the browser and never a Token.
            val oneTap = com.airi.assistant.connector.mcp.remote.McpServerSpecs
                .get(ConnectorRuntimeDescriptors.runtimeIdFor(it)) != null
            assertEquals(it, oneTap, ConnectorRolloutRegistry.isAuthorizationAvailable(it, debugBuild = false))
        }
    }

    @Test fun debugBuildKeepsDeveloperPath() {
        ManualCredentialEntryPolicy.restrictedConnectorIds.forEach {
            assertTrue(it, ManualCredentialEntryPolicy.userEntryAllowed(it, debugBuild = true))
        }
    }

    @Test fun telegramAndNonRestrictedConnectorsAreNeverHidden() {
        assertTrue(ManualCredentialEntryPolicy.userEntryAllowed("telegram", debugBuild = false))
        assertTrue(ManualCredentialEntryPolicy.userEntryAllowed("github", debugBuild = false))
        assertTrue(ConnectorRolloutRegistry.isAuthorizationAvailable("google", debugBuild = false))
    }

    /** Source contract: every credential dialog opener goes through the policy gate. */
    @Test fun viewModelDialogOpenersAreGated() {
        val src = ProjectFiles.text("src/main/java/com/airi/assistant/ui/viewmodel/IntegrationsViewModel.kt")
        val provider = src.substringAfter("fun openProviderTokenDialog").substringBefore("private fun manualEntryAllowed")
        assertFalse("Notion signs in through MCP OAuth only", src.contains("openNotionDialog"))
        assertTrue(provider.contains("manualEntryAllowed("))
    }

    @Test fun releaseBlocksSubmissionWhenEitherCatalogOrRuntimeIdIsRestricted() {
        assertTrue(ManualCredentialEntryPolicy.blocksCredentialSubmission(false, "notion", "notion_mcp"))
        assertTrue(ManualCredentialEntryPolicy.blocksCredentialSubmission(false, "unrelated", "slack"))
        assertFalse(ManualCredentialEntryPolicy.blocksCredentialSubmission(true, "notion", "notion_mcp"))
        assertFalse(ManualCredentialEntryPolicy.blocksCredentialSubmission(false, "telegram", "telegram"))
    }

    @Test fun restrictedSetIsTheTokenConnectorsPlusAirtableZoomAndNotion() {
        assertTrue(
            ManualCredentialEntryPolicy.restrictedConnectorIds ==
                setOf("gitlab", "slack", "discord", "asana", "todoist", "todoist_mcp", "figma", "airtable", "zoom", "notion", "notion_mcp")
        )
    }

    /** Source contract: the manager enforces the policy on both begin and submitCredential. */
    @Test fun managerEnforcesPolicyOnBeginAndSubmit() {
        val src = ProjectFiles.text("src/main/java/com/airi/assistant/connector/ConnectorAuthorizationManager.kt")
        val begin = src.substringAfter("suspend fun begin(").substringBefore("suspend fun ")
        val submit = src.substringAfter("suspend fun submitCredential(").substringBefore("    }\n\n")
        assertTrue(begin.contains("blocksCredentialSubmission"))
        assertTrue(submit.contains("blocksCredentialSubmission"))
    }
}
