package com.airi.assistant.connector.app

import com.airi.assistant.connector.ConnectorAuthenticationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderTokenConnectorTest {
    @Test
    fun nine_catalog_surfaces_have_explicit_provider_configs() {
        val configs = ProviderTokenConnector.configs()
        assertEquals(9, configs.size)
        assertEquals(configs.size, configs.map { it.id }.toSet().size)
        assertTrue(configs.all { it.healthPath.startsWith("https://") })
        assertTrue(configs.all { it.documentation.startsWith("https://") })
        assertTrue(configs.all { it.readPath == null || it.readPath.startsWith("https://") })
        assertTrue(configs.none { it.id in setOf("jira", "trello", "clickup", "monday", "bitbucket") })
    }

    @Test
    fun provider_auth_modes_match_credential_contracts() {
        val byId = ProviderTokenConnector.configs().associateBy { it.id }
        assertEquals(ConnectorAuthenticationType.PERSONAL_ACCESS_TOKEN, byId.getValue("gitlab").authType)
        assertEquals(ConnectorAuthenticationType.API_KEY, byId.getValue("linear").authType)
        assertEquals(ConnectorAuthenticationType.API_KEY, byId.getValue("slack").authType)
        assertEquals(ConnectorAuthenticationType.API_KEY, byId.getValue("discord").authType)
        assertEquals(ConnectorAuthenticationType.PERSONAL_ACCESS_TOKEN, byId.getValue("asana").authType)
        assertEquals(ConnectorAuthenticationType.API_KEY, byId.getValue("todoist").authType)
        assertEquals(ConnectorAuthenticationType.PERSONAL_ACCESS_TOKEN, byId.getValue("figma").authType)
        assertTrue(byId.values.all { it.credentialLabel.isNotBlank() })
        assertFalse(byId.values.any { it.readPath?.contains("/write") == true })
    }

    @Test
    fun bounded_read_limits_use_each_provider_api_parameter() {
        val byId = ProviderTokenConnector.configs().associateBy { it.id }
        assertEquals("per_page", byId.getValue("gitlab").readLimitParameter)
        assertEquals("limit", byId.getValue("discord").readLimitParameter)
        assertEquals("limit", byId.getValue("slack").readLimitParameter)
        assertEquals("limit", byId.getValue("todoist").readLimitParameter)
        assertEquals(null, byId.getValue("asana").readLimitParameter)
        assertEquals(null, byId.getValue("figma").readLimitParameter)
        assertEquals(
            "https://api.example.test/items?existing=yes&limit=50",
            ProviderTokenConnector.appendLimit("https://api.example.test/items?existing=yes", "limit", 50),
        )
        assertEquals(
            "https://api.example.test/profile",
            ProviderTokenConnector.appendLimit("https://api.example.test/profile", null, 50),
        )
    }

    @Test
    fun todoist_reads_use_the_current_api_v1_endpoint() {
        val todoist = ProviderTokenConnector.configs().first { it.id == "todoist" }
        assertEquals("https://api.todoist.com/api/v1/tasks", todoist.readPath)
        assertFalse(todoist.readPath!!.contains("/rest/v2/"))
    }
}

class ProviderTokenConnectorP4Test {
    private val byId = ProviderTokenConnector.configs().associateBy { it.id }

    @Test fun oauth_and_pasted_tokens_use_the_header_their_provider_expects() {
        assertEquals("PRIVATE-TOKEN" to "glpat-abc", ProviderTokenConnector.gitlabHeader("glpat-abc"))
        assertEquals("Authorization" to "Bearer oauthtok", ProviderTokenConnector.gitlabHeader("oauthtok"))
        assertEquals("Authorization" to "lin_api_x", ProviderTokenConnector.linearHeader("lin_api_x"))
        assertEquals("Authorization" to "Bearer oauthtok", ProviderTokenConnector.linearHeader("oauthtok"))
        assertEquals("X-Figma-Token" to "figd_x", ProviderTokenConnector.figmaHeader("figd_x"))
        assertEquals("Authorization" to "Bearer oauthtok", ProviderTokenConnector.figmaHeader("oauthtok"))
    }

    @Test fun every_connector_has_a_useful_read_beyond_the_identity_check() {
        val useful = ProviderTokenConnector.configs().filter { c ->
            val identityOnly = c.readPath == null || c.readPath == c.healthPath
            identityOnly && c.readActions.isEmpty()
        }
        assertTrue("identity-only connectors left: ${useful.map { it.id }}", useful.isEmpty())
    }

    @Test fun read_actions_are_https_only_and_never_write() {
        ProviderTokenConnector.configs().flatMap { it.readActions }.forEach { ra ->
            assertTrue(ra.url.startsWith("https://"))
            assertFalse(ra.id.contains("create") || ra.id.contains("update") || ra.id.contains("delete"))
            assertFalse(ra.requestBody?.contains("mutation", ignoreCase = true) == true)
        }
    }

    @Test fun path_parameters_are_validated_and_cannot_change_host_or_path() {
        val tasks = byId.getValue("asana").readActions.first { it.id == "tasks_assigned" }
        val ok = ProviderTokenConnector.resolveReadAction(tasks, mapOf("workspace_gid" to "12345"), 10)!!
        assertEquals("https://app.asana.com/api/1.0/tasks?assignee=me&workspace=12345&completed_since=now&limit=10", ok.first)
        for (bad in listOf("12/../../users", "1 2", "", "abc", "1&x=2", "1#frag")) {
            assertEquals("rejected: $bad", null, ProviderTokenConnector.resolveReadAction(tasks, mapOf("workspace_gid" to bad), 10))
        }
        assertEquals(null, ProviderTokenConnector.resolveReadAction(tasks, emptyMap(), 10))
        val file = byId.getValue("figma").readActions.first()
        assertEquals("https://api.figma.com/v1/files/AbC123xyz90?depth=1",
            ProviderTokenConnector.resolveReadAction(file, mapOf("file_key" to "AbC123xyz90"), 5)!!.first)
        assertEquals(null, ProviderTokenConnector.resolveReadAction(file, mapOf("file_key" to "../x"), 5))
    }

    @Test fun graphql_limit_is_substituted_as_a_bounded_integer() {
        val issues = byId.getValue("linear").readActions.first()
        val (url, body) = ProviderTokenConnector.resolveReadAction(issues, mapOf("limit" to "999"), 50)!!
        assertEquals("https://api.linear.app/graphql", url)
        assertTrue(body!!.contains("first: 50") && !body.contains("%LIMIT%"))
    }

    @Test fun airtable_and_zoom_are_oauth_only_adapters_with_their_documented_reads() {
        assertEquals("https://api.airtable.com/v0/meta/whoami", byId.getValue("airtable").healthPath)
        assertEquals("https://api.airtable.com/v0/meta/bases", byId.getValue("airtable").readPath)
        assertEquals("https://api.zoom.us/v2/users/me", byId.getValue("zoom").healthPath)
        assertEquals("page_size", byId.getValue("zoom").readLimitParameter)
        assertEquals(ConnectorAuthenticationType.OAUTH2, byId.getValue("airtable").authType)
        assertEquals(ConnectorAuthenticationType.OAUTH2, byId.getValue("zoom").authType)
    }
}
