package com.airi.assistant.connector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorAuthStrategyTest {
    @Test
    fun every_catalog_entry_resolves_to_a_declared_strategy() {
        val strategies = OfficialConnectorCatalog.all.map { definition ->
            ConnectorAuthStrategies.forMeta(definition.toConnectorMeta())
        }
        assertEquals(OfficialConnectorCatalog.all.size, strategies.size)
        assertTrue(strategies.all { it.connectorId.isNotBlank() && it.provider.isNotBlank() })
        assertTrue(strategies.all { it.mode != ConnectorAuthMode.NONE })
    }

    @Test
    fun coming_soon_entries_cannot_start_authentication() {
        OfficialConnectorCatalog.all
            .filter { it.status == ConnectorAvailability.COMING_SOON }
            .forEach { definition ->
                val strategy = ConnectorAuthStrategies.forMeta(definition.toConnectorMeta())
                assertEquals(ConnectorAuthMode.COMING_SOON, strategy.mode)
                assertFalse(strategy.isExecutable)
                assertFalse(strategy.officialAuthorizationRequired)
            }
    }

    @Test
    fun implemented_provider_flows_are_resolved_without_ui_id_lists() {
        val expected = mapOf(
            "google_gmail" to ConnectorAuthMode.OAUTH2_PKCE,
            "google_docs" to ConnectorAuthMode.OAUTH2_PKCE,
            "google_sheets" to ConnectorAuthMode.OAUTH2_PKCE,
            "google_contacts" to ConnectorAuthMode.OAUTH2_PKCE,
            "google_tasks" to ConnectorAuthMode.OAUTH2_PKCE,
            "github" to ConnectorAuthMode.OAUTH2_CONFIDENTIAL,
            "telegram" to ConnectorAuthMode.API_KEY,
            "notion" to ConnectorAuthMode.MCP_CONFIGURATION,
            "microsoft_outlook" to ConnectorAuthMode.OAUTH2_PKCE,
            "microsoft_calendar" to ConnectorAuthMode.OAUTH2_PKCE,
            "microsoft_onedrive" to ConnectorAuthMode.OAUTH2_PKCE,
            "microsoft_teams" to ConnectorAuthMode.OAUTH2_PKCE,
            "microsoft_sharepoint" to ConnectorAuthMode.OAUTH2_PKCE,
            "microsoft_todo" to ConnectorAuthMode.OAUTH2_PKCE,
            "zapier" to ConnectorAuthMode.OAUTH2_CONFIDENTIAL,
            "gitlab" to ConnectorAuthMode.OAUTH2_PKCE,
            "linear" to ConnectorAuthMode.OAUTH2_PKCE,
            "slack" to ConnectorAuthMode.OAUTH2_PKCE,
            "airtable" to ConnectorAuthMode.OAUTH2_PKCE,
            "zoom" to ConnectorAuthMode.OAUTH2_PKCE,
            "discord" to ConnectorAuthMode.API_KEY,
            "asana" to ConnectorAuthMode.OAUTH2_CONFIDENTIAL,
            "todoist" to ConnectorAuthMode.OAUTH2_CONFIDENTIAL,
            "figma" to ConnectorAuthMode.OAUTH2_CONFIDENTIAL,
        )
        expected.forEach { (id, mode) ->
            val strategy = ConnectorAuthStrategies.forMeta(
                OfficialConnectorCatalog.get(id)!!.toConnectorMeta()
            )
            assertEquals(id, strategy.connectorId)
            assertEquals(mode, strategy.mode)
            assertTrue(strategy.officialAuthorizationRequired)
        }
    }

    @Test
    fun zapier_is_confidential_and_cannot_be_started_without_broker_configuration() {
        val strategy = ConnectorAuthStrategies.forMeta(OfficialConnectorCatalog.get("zapier")!!.toConnectorMeta())
        assertEquals(ConnectorAuthMode.OAUTH2_CONFIDENTIAL, strategy.mode)
        assertFalse(strategy.publicClientOnly)
        assertEquals(ConnectorAdapterReadiness.CONFIGURATION_REQUIRED, ConnectorRolloutRegistry.get("zapier")!!.readiness)
        assertFalse(ConnectorRolloutRegistry.get("zapier")!!.canStartAuthorization)
    }

    /** P2 item 20: only Telegram (no user OAuth exists) and Discord (identity/guilds only) may still ask for a credential. */
    @Test
    fun no_ordinary_connector_asks_for_a_pasted_credential() {
        val allowed = setOf("telegram", "discord")
        OfficialConnectorCatalog.all
            .filter { it.status != ConnectorAvailability.COMING_SOON && it.id !in allowed }
            .forEach { definition ->
                val mode = ConnectorAuthStrategies.forMeta(definition.toConnectorMeta()).mode
                assertFalse(
                    "${definition.id} must not use a manual credential mode ($mode)",
                    mode == ConnectorAuthMode.PERSONAL_ACCESS_TOKEN || mode == ConnectorAuthMode.API_KEY,
                )
            }
    }
}
