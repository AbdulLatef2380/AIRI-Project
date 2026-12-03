package com.airi.assistant.connector

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorToolBridgeTest {
    @Test
    fun exposes_only_granted_actions_for_healthy_connectors() {
        val registry = ConnectorRegistry()
        registry.register(TestConnector("github", connected = true, healthy = true))
        registry.register(TestConnector("offline", connected = false, healthy = false))
        val profiles = InMemoryConnectorAccessProfileStore().apply {
            set("github", ConnectorAccessProfile.READ_ONLY)
            set("offline", ConnectorAccessProfile.READ_ONLY)
        }
        val bridge = bridge(registry, profiles)
        val names = bridge.asToolSchemas().map { it.name }
        assertTrue(names.contains("connector_github_list_repos"))
        assertFalse(names.contains("connector_github_create_issue"))
        assertFalse(names.any { it.contains("offline") })
    }

    @Test
    fun executable_projection_requires_reported_scope_coverage_but_allows_unknown_scopes() {
        val completeRegistry = ConnectorRegistry().apply {
            register(ScopedConnector(grantedScopes = setOf("repo:read"), requiredScopes = setOf("repo:read")))
        }
        val completeProfiles = InMemoryConnectorAccessProfileStore().apply {
            set("scope_test", ConnectorAccessProfile.READ_ONLY)
        }
        assertTrue(bridge(completeRegistry, completeProfiles).asToolSchemas().any {
            it.name == "connector_scope_test_read"
        })

        val missingRegistry = ConnectorRegistry().apply {
            register(ScopedConnector(grantedScopes = setOf("repo:write"), requiredScopes = setOf("repo:read")))
        }
        val missingProfiles = InMemoryConnectorAccessProfileStore().apply {
            set("scope_test", ConnectorAccessProfile.READ_ONLY)
        }
        assertFalse(bridge(missingRegistry, missingProfiles).asToolSchemas().any {
            it.name == "connector_scope_test_read"
        })

        // An adapter that cannot report scopes remains compatible: only explicit Missing blocks.
        val unknownRegistry = ConnectorRegistry().apply {
            register(ScopedConnector(grantedScopes = null, requiredScopes = setOf("repo:read")))
        }
        val unknownProfiles = InMemoryConnectorAccessProfileStore().apply {
            set("scope_test", ConnectorAccessProfile.READ_ONLY)
        }
        assertTrue(bridge(unknownRegistry, unknownProfiles).asToolSchemas().any {
            it.name == "connector_scope_test_read"
        })
    }

    @Test
    fun inventory_lists_missing_scope_action_but_invocation_remains_fail_closed() = runBlocking {
        val connector = ScopedConnector(
            grantedScopes = setOf("repo:write"),
            requiredScopes = setOf("repo:read"),
        )
        val registry = ConnectorRegistry().apply { register(connector) }
        val profiles = InMemoryConnectorAccessProfileStore().apply {
            set("scope_test", ConnectorAccessProfile.READ_ONLY)
        }
        val bridge = bridge(registry, profiles)
        val toolName = "connector_scope_test_read"

        assertTrue(bridge.asToolSchemas(includeUnavailable = true).any { it.name == toolName })
        assertEquals(
            ConnectorAuthorizationState.AuthorizationStatus.SCOPE_REQUIRED,
            bridge.authorizationForTool(toolName)?.status,
        )
        val failure = bridge.invoke(toolName, emptyMap()) as ConnectorOutput.Failure
        assertEquals("authorization_required", failure.code)
        assertEquals(0, connector.executeCalls)
    }

    @Test
    fun invoke_uses_runtime_manager_and_returns_connector_output() = runBlocking {
        val registry = ConnectorRegistry()
        val connector = TestConnector("github", connected = true, healthy = true)
        registry.register(connector)
        val profiles = InMemoryConnectorAccessProfileStore().apply { set("github", ConnectorAccessProfile.READ_ONLY) }
        val result = bridge(registry, profiles).invoke(
            "connector_github_list_repos",
            emptyMap(),
            executionId = "agent-execution-1",
            traceId = "trace-1",
            sessionId = "session-1",
            messageId = "message-1",
            actionId = "action-1",
        )
        assertEquals(ConnectorOutput.Success("github:list_repos"), result)
        assertEquals("list_repos", connector.lastAction)
        assertEquals("agent-execution-1", connector.lastExecutionId)
        assertEquals("trace-1", connector.lastTraceId)
        assertEquals("session-1", connector.lastSessionId)
        assertEquals("message-1", connector.lastMessageId)
        assertEquals("action-1", connector.lastActionId)
    }

    @Test
    fun known_tool_remains_resolvable_after_disconnect_and_returns_stable_failure() = runBlocking {
        val registry = ConnectorRegistry()
        registry.register(TestConnector("github", connected = true, healthy = true))
        val profiles = InMemoryConnectorAccessProfileStore().apply { set("github", ConnectorAccessProfile.READ_ONLY) }
        val bridge = bridge(registry, profiles)
        registry.disconnect("github")
        assertFalse(bridge.asToolSchemas().any { it.name == "connector_github_list_repos" })
        assertTrue(bridge.handles("connector_github_list_repos"))
        val result = bridge.invoke("connector_github_list_repos", emptyMap())
        assertEquals("not_connected", (result as ConnectorOutput.Failure).code)
    }

    @Test
    fun include_unavailable_exposes_granted_action_for_truthful_failure() {
        val registry = ConnectorRegistry()
        registry.register(TestConnector("google", connected = false, healthy = false))
        val profiles = InMemoryConnectorAccessProfileStore().apply { set("google", ConnectorAccessProfile.READ_ONLY) }
        val names = bridge(registry, profiles).asToolSchemas(includeUnavailable = true).map { it.name }
        assertTrue(names.contains("connector_google_list_repos"))
        // Inventory mode reports registered write actions too; the runtime still
        // rejects them unless the typed approval path is satisfied.
        assertTrue(names.contains("connector_google_create_issue"))
    }

    @Test
    fun no_profile_exposes_no_actions_and_invocation_fails_closed() = runBlocking {
        val registry = ConnectorRegistry()
        registry.register(TestConnector("github", connected = true, healthy = true))
        val profiles = InMemoryConnectorAccessProfileStore()
        val runtime = ConnectorRuntimeManager(registry, profiles)
        val bridge = ConnectorToolBridge(registry, runtime, profiles)
        assertTrue(bridge.asToolSchemas().isEmpty())
        assertTrue(bridge.handles("connector_github_list_repos"))
        val direct = runtime.execute("github", ConnectorInput(action = "list_repos")) as ConnectorOutput.Failure
        assertEquals("permission_denied", direct.code)
        val result = bridge.invoke("connector_github_list_repos", emptyMap()) as ConnectorOutput.Failure
        assertEquals("permission_denied", result.code)
    }

    @Test
    fun inventory_includes_registered_actions_without_grant_but_execution_stays_closed() = runBlocking {
        val registry = ConnectorRegistry()
        registry.register(TestConnector("github", connected = true, healthy = true))
        val profiles = InMemoryConnectorAccessProfileStore()
        val bridge = bridge(registry, profiles)
        assertTrue(bridge.asToolSchemas(includeUnavailable = true).any {
            it.name == "connector_github_list_repos"
        })
        assertTrue(bridge.invoke("connector_github_list_repos", emptyMap()) is ConnectorOutput.Failure)
    }

    @Test
    fun full_access_profile_does_not_bypass_action_confirmation() = runBlocking {
        val registry = ConnectorRegistry()
        val connector = TestConnector("github", connected = true, healthy = true)
        registry.register(connector)
        val profiles = InMemoryConnectorAccessProfileStore().apply { set("github", ConnectorAccessProfile.FULL_ACCESS) }
        val bridge = bridge(registry, profiles)
        assertFalse(bridge.asToolSchemas().any { it.name == "connector_github_create_issue" })
        val result = bridge.invoke("connector_github_create_issue", emptyMap()) as ConnectorOutput.Failure
        assertEquals("approval_required", result.code)
        assertNull(connector.lastAction)
    }

    @Test
    fun github_push_alias_resolves_only_when_canonical_action_is_declared() = runBlocking {
        val registry = ConnectorRegistry()
        val connector = TestConnector("github", connected = true, healthy = true)
        registry.register(connector)
        val profiles = InMemoryConnectorAccessProfileStore().apply {
            set("github", ConnectorAccessProfile.FULL_ACCESS)
        }
        val bridge = bridge(registry, profiles)

        assertTrue(bridge.handles("connector_github_push"))
        assertTrue(bridge.handles("github_push"))
        assertEquals("push", bridge.actionForTool("github_push")?.id)
        val result = bridge.invoke("github_push", mapOf(
            "repo" to "owner/repo",
            "path" to "README.md",
            "content" to "updated",
            "message" to "Update README",
        )) as ConnectorOutput.Failure
        assertEquals("approval_required", result.code)
        assertNull(connector.lastAction)
    }

    @Test
    fun github_push_alias_does_not_invent_missing_canonical_action() {
        val registry = ConnectorRegistry()
        registry.register(TestConnector("github", connected = true, healthy = true, includePush = false))
        val profiles = InMemoryConnectorAccessProfileStore().apply {
            set("github", ConnectorAccessProfile.READ_ONLY)
        }
        val bridge = bridge(registry, profiles)

        assertFalse(bridge.handles("github_push"))
    }

    @Test
    fun grants_are_scoped_to_the_declared_catalog_surface() {
        val registry = ConnectorRegistry()
        registry.register(TestConnector("microsoft_graph", connected = true, healthy = true))
        val profiles = InMemoryConnectorAccessProfileStore().apply {
            set("microsoft_outlook", ConnectorAccessProfile.READ_ONLY)
        }
        val bridge = bridge(registry, profiles)
        val names = bridge.asToolSchemas().map { it.name }.toSet()
        assertTrue("connector_microsoft_graph_outlook_mail_read" in names)
        assertFalse("connector_microsoft_graph_teams_list_joined" in names)
        assertFalse("connector_microsoft_graph_sharepoint_site_read" in names)
        assertEquals("microsoft_graph", bridge.connectorIdForTool("connector_microsoft_graph_outlook_mail_read"))
        assertEquals("outlook_mail_read", bridge.actionForTool("connector_microsoft_graph_outlook_mail_read")?.id)
    }

    @Test
    fun shared_connector_does_not_expose_an_unhealthy_action_surface() {
        val registry = ConnectorRegistry()
        registry.register(SurfaceScopedConnector())
        val profiles = InMemoryConnectorAccessProfileStore().apply {
            set("mail_surface", ConnectorAccessProfile.READ_ONLY)
            set("calendar_surface", ConnectorAccessProfile.READ_ONLY)
        }

        val names = ConnectorToolBridge(registry, ConnectorRuntimeManager(registry, profiles), profiles)
            .asToolSchemas()
            .map { it.name }

        assertTrue(names.contains("connector_shared_mail_read"))
        assertFalse(names.contains("connector_shared_calendar_read"))
    }

    @Test
    fun connectorParameterConstraintsSurviveToolSchemaConversion() {
        val registry = ConnectorRegistry().apply {
            register(TestConnector("schema", connected = true, healthy = true))
        }
        val profiles = InMemoryConnectorAccessProfileStore().apply {
            set("schema", ConnectorAccessProfile.READ_ONLY)
        }

        val schema = bridge(registry, profiles).asToolSchemas().single()

        assertEquals("Repository owner/name", schema.parameters.getValue("repo").description)
        assertEquals(1L, schema.parameters.getValue("limit").minInt)
        assertEquals(100L, schema.parameters.getValue("limit").maxInt)
        assertEquals(128, schema.parameters.getValue("repo").maxLength)
        assertEquals(0.25, schema.parameters.getValue("ratio").minNumber!!, 0.0)
        assertEquals(2.0, schema.parameters.getValue("ratio").maxNumber!!, 0.0)
        val domainSpec = com.airi.assistant.agent.loop.tool.ToolSpecAdapter.fromSchema(schema)
        assertEquals(com.airi.assistant.domain.tool.ArgumentSpec.Type.NUMBER, domainSpec.arguments.first { it.name == "ratio" }.type)
        assertEquals(0.25, domainSpec.arguments.first { it.name == "ratio" }.constraints.minDecimal!!, 0.0)
    }

    @Test
    fun connectorPermissionSurvivesToolSchemaConversion() {
        val registry = ConnectorRegistry().apply {
            register(TestConnector("github", connected = true, healthy = true))
        }
        val profiles = InMemoryConnectorAccessProfileStore().apply {
            set("github", ConnectorAccessProfile.FULL_ACCESS)
        }
        val schemas = bridge(registry, profiles).asToolSchemas(includeUnavailable = true)
            .associateBy { it.name }

        assertEquals(
            com.airi.assistant.agent.loop.tool.ToolSchema.SideEffectPolicy.READ_ONLY,
            schemas.getValue("connector_github_list_repos").sideEffectPolicy,
        )
        assertEquals(
            com.airi.assistant.agent.loop.tool.ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION,
            schemas.getValue("connector_github_create_issue").sideEffectPolicy,
        )
    }

    private fun bridge(registry: ConnectorRegistry, profiles: ConnectorAccessProfileStore) =
        ConnectorToolBridge(registry, ConnectorRuntimeManager(registry, profiles), profiles)

    private class ScopedConnector(
        grantedScopes: Set<String>?,
        private val requiredScopes: Set<String>,
    ) : Connector {
        override val id = "scope_test"
        override val name = id
        override val description = "scope test"
        override val type = ConnectorType.APP
        private val stateFlow = MutableStateFlow(
            ConnectorState(connected = true, healthy = true, grantedScopes = grantedScopes)
        )
        var executeCalls = 0
        override fun meta() = ConnectorMeta(id, name, description, type)
        override fun state() = stateFlow
        override suspend fun connect() = stateFlow.value
        override suspend fun disconnect() { stateFlow.value = ConnectorState(connected = false, healthy = false) }
        override fun agentActions() = listOf(
            ConnectorAgentAction(
                id = "read",
                description = "Read scoped data",
                providerGrants = requiredScopes.map {
                    ConnectorProviderGrant(ConnectorProviderGrantKind.OAUTH_SCOPE, it)
                },
            )
        )
        override suspend fun execute(input: ConnectorInput): ConnectorOutput {
            executeCalls++
            return ConnectorOutput.Success("done")
        }
    }

    private class TestConnector(
        override val id: String,
        private val connected: Boolean,
        private val healthy: Boolean,
        private val includePush: Boolean = true,
    ) : Connector {
        override val name = id
        override val description = "test"
        override val type = ConnectorType.APP
        private val stateFlow = MutableStateFlow(ConnectorState(connected, healthy))
        var lastAction: String? = null
        var lastExecutionId: String? = null
        var lastTraceId: String? = null
        var lastSessionId: String? = null
        var lastMessageId: String? = null
        var lastActionId: String? = null
        override fun meta() = ConnectorMeta(id, name, description, type)
        override fun state() = stateFlow
        override suspend fun connect() = stateFlow.value
        override suspend fun disconnect() { stateFlow.value = ConnectorState(false, false) }
        override fun agentActions(): List<ConnectorAgentAction> = if (id == "schema") {
            listOf(ConnectorAgentAction("probe", "Read schema fixture", parameters = mapOf(
                "repo" to ConnectorAgentParameter(description = "Repository owner/name", required = true, maxLength = 128),
                "limit" to ConnectorAgentParameter(type = "int", minInt = 1, maxInt = 100),
                "ratio" to ConnectorAgentParameter(type = "number", minNumber = 0.25, maxNumber = 2.0),
            )))
        } else if (id == "microsoft_graph") {
            listOf(
                ConnectorAgentAction("outlook_mail_read", "Read Outlook", surfaceId = "microsoft_outlook"),
                ConnectorAgentAction("teams_list_joined", "List Teams", surfaceId = "microsoft_teams"),
                ConnectorAgentAction("sharepoint_site_read", "Read SharePoint", surfaceId = "microsoft_sharepoint"),
            )
        } else buildList {
            add(ConnectorAgentAction("list_repos", "List repositories"))
            add(ConnectorAgentAction("create_issue", "Create issue", ConnectorPermissionLevel.WRITE))
            if (includePush) add(
                ConnectorAgentAction(
                    "push",
                    "Push file",
                    ConnectorPermissionLevel.WRITE,
                    parameters = mapOf(
                        "repo" to ConnectorAgentParameter(required = true, maxLength = 128),
                        "path" to ConnectorAgentParameter(required = true, maxLength = 512),
                        "content" to ConnectorAgentParameter(required = true, maxLength = 10_000),
                        "message" to ConnectorAgentParameter(required = true, maxLength = 256),
                    ),
                ),
            )
        }
        override suspend fun execute(input: ConnectorInput): ConnectorOutput {
            lastAction = input.action
            lastExecutionId = input.executionId
            lastTraceId = input.traceId
            lastSessionId = input.sessionId
            lastMessageId = input.messageId
            lastActionId = input.actionId
            return ConnectorOutput.Success("$id:${input.action}")
        }
    }

    private class SurfaceScopedConnector : Connector {
        override val id = "shared"
        override val name = "shared"
        override val description = "shared provider"
        override val type = ConnectorType.APP
        private val stateFlow = MutableStateFlow(ConnectorState(true, true))
        override fun meta() = ConnectorMeta(id, name, description, type)
        override fun state() = stateFlow
        override fun stateForAction(action: ConnectorAgentAction): ConnectorState =
            if (action.surfaceId == "calendar_surface") ConnectorState(true, false, "Authorization required") else stateFlow.value
        override suspend fun connect() = stateFlow.value
        override suspend fun disconnect() { stateFlow.value = ConnectorState(false, false) }
        override fun agentActions() = listOf(
            ConnectorAgentAction("mail_read", "Read mail", surfaceId = "mail_surface"),
            ConnectorAgentAction("calendar_read", "Read calendar", surfaceId = "calendar_surface"),
        )
        override suspend fun execute(input: ConnectorInput) = ConnectorOutput.Success(input.action)
    }
}
