package com.airi.assistant.connector.mcp.remote

import com.airi.assistant.connector.ConnectorInput
import com.airi.assistant.connector.ConnectorOutput
import com.airi.assistant.connector.ConnectorPermissionLevel
import com.airi.assistant.connector.oauth.OAuthStateRegistry
import com.airi.assistant.connector.oauth.engine.OAuthTokenSet
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64

class RemoteMcpTest {
    private val spec = McpServerSpecs.notion

    private class MemoryStore : McpAuthStore {
        var reg: McpClientRegistration? = null
        var tokenSet: OAuthTokenSet? = null
        var tools: String? = null
        override fun registration(connectorId: String) = reg
        override fun saveRegistration(connectorId: String, registration: McpClientRegistration): Boolean { reg = registration; return true }
        override fun clearRegistration(connectorId: String) { reg = null }
        override fun tokens(connectorId: String) = tokenSet
        override fun saveTokens(connectorId: String, tokens: OAuthTokenSet): Boolean { tokenSet = tokens; return true }
        override fun clearTokens(connectorId: String): Boolean { tokenSet = null; return true }
        override fun toolsJson(connectorId: String) = tools
        override fun saveToolsJson(connectorId: String, json: String?) { tools = json }
    }

    /** Behaves like the hosted server: discovery, registration, token endpoint and JSON-RPC. */
    private class FakeServer : McpHttp {
        val requests = mutableListOf<Triple<String, Map<String, String>, String?>>()
        var rejectCustomScheme = false
        var rejectHttpsRedirect = false
        var authorizationHost = "mcp.notion.com"
        var validToken = "access-1"
        var refreshError: String? = null
        var callStatus = 200
        var expireSessionOnce = false
        var modern = false
        var advertiseIss = false

        private fun json(status: Int, body: JSONObject, headers: Map<String, String> = emptyMap()) =
            McpHttpResponse(status, headers, body.toString())

        override suspend fun exchange(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
            isFinalEvent: (String) -> Boolean,
        ): McpHttpResponse {
            requests += Triple(url, headers, body)
            val base = "https://mcp.notion.com"
            return when {
                url == "$base/.well-known/oauth-protected-resource/mcp" -> json(
                    200, JSONObject().put("resource", "$base/mcp").put("authorization_servers", JSONArray().put(base)),
                )
                url == "$base/.well-known/oauth-authorization-server" -> json(
                    200,
                    JSONObject()
                        .put("issuer", base)
                        .put("authorization_endpoint", "https://$authorizationHost/authorize")
                        .put("token_endpoint", "$base/token")
                        .put("registration_endpoint", "$base/register")
                        .put("code_challenge_methods_supported", JSONArray().put("S256"))
                        .put("authorization_response_iss_parameter_supported", advertiseIss)
                        .put("client_id_metadata_document_supported", modern),
                )
                url == "$base/register" -> {
                    val redirect = JSONObject(body!!).getJSONArray("redirect_uris").getString(0)
                    val rejected = (rejectCustomScheme && redirect.startsWith("airi:")) ||
                        (rejectHttpsRedirect && redirect.startsWith("https:"))
                    if (rejected) json(400, JSONObject().put("error", "invalid_redirect_uri"))
                    else json(201, JSONObject().put("client_id", "client-1"))
                }
                url == "$base/token" -> if (body!!.contains("grant_type=refresh_token")) {
                    refreshError?.let { json(400, JSONObject().put("error", it)) } ?: run {
                        validToken = "access-2"
                        json(200, JSONObject().put("access_token", "access-2").put("refresh_token", "refresh-2").put("expires_in", 28_800))
                    }
                } else {
                    json(200, JSONObject().put("access_token", "access-1").put("refresh_token", "refresh-1").put("expires_in", 28_800))
                }
                url == "$base/mcp" -> rpc(headers, JSONObject(body!!))
                else -> json(404, JSONObject())
            }
        }

        private fun rpc(headers: Map<String, String>, message: JSONObject): McpHttpResponse {
            if (headers["Authorization"] != "Bearer $validToken") return json(401, JSONObject())
            val id = message.opt("id")
            fun result(value: JSONObject, extra: Map<String, String> = emptyMap()) =
                json(200, JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", value), extra)
            return when (message.getString("method")) {
                "server/discover" -> if (modern) {
                    result(JSONObject().put("supportedVersions", JSONArray().put("2026-07-28")))
                } else json(400, JSONObject())
                "initialize" -> result(JSONObject().put("protocolVersion", "2025-06-18"), mapOf("mcp-session-id" to "s1"))
                "notifications/initialized" -> McpHttpResponse(202, emptyMap(), "")
                "tools/list" -> result(JSONObject().put("tools", JSONArray(TOOLS)))
                else -> {
                    if (expireSessionOnce) {
                        expireSessionOnce = false
                        json(404, JSONObject())
                    } else if (callStatus != 200) json(callStatus, JSONObject())
                    else result(JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "found"))))
                }
            }
        }
    }

    private class Rig(host: String = "airi.example.com") {
        val server = FakeServer()
        val store = MemoryStore()
        var now = 1_000_000L
        val oauth = McpOAuthClient(server, store) { now }
        val signIn = McpSignIn(oauth, host)
        val connector = RemoteMcpConnector(
            McpServerSpecs.notion, store, oauth, McpProtocolClient(server, McpServerSpecs.notion.serverUrl, "test"),
        )
    }

    private fun query(url: String): Map<String, String> = URI(url).rawQuery.split("&").associate {
        val (k, v) = it.split("=", limit = 2)
        k to URLDecoder.decode(v, "UTF-8")
    }

    private suspend fun signedIn(rig: Rig) {
        val params = query(rig.signIn.begin(spec, wantsWrite = true))
        val pending = OAuthStateRegistry.consumeRequest(params.getValue("state"))!!
        rig.signIn.complete(spec, pending, "code-1", "https://mcp.notion.com")
    }

    @Test fun sign_in_registers_the_app_and_uses_pkce_without_a_secret() = runBlocking {
        val rig = Rig()
        val url = rig.signIn.begin(spec, wantsWrite = false)
        val params = query(url)
        assertEquals("client-1", params["client_id"])
        assertEquals("https://airi.example.com/oauth/callback", params["redirect_uri"])
        assertEquals("S256", params["code_challenge_method"])
        assertEquals("https://mcp.notion.com/mcp", params["resource"])
        val pending = OAuthStateRegistry.consumeRequest(params.getValue("state"))!!
        assertEquals(McpSignIn.OWNER, pending.ownerBinding)
        val digest = MessageDigest.getInstance("SHA-256").digest(pending.codeVerifier!!.toByteArray())
        assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(digest), params["code_challenge"])

        rig.signIn.complete(spec, pending, "code-1", null)
        assertEquals("access-1", rig.store.tokenSet!!.accessToken)
        assertFalse(rig.server.requests.any { it.third.orEmpty().contains("client_secret") })
    }

    @Test fun registration_falls_back_to_the_other_redirect() = runBlocking {
        val rig = Rig()
        rig.server.rejectHttpsRedirect = true
        assertEquals("airi://oauth/callback", query(rig.signIn.begin(spec, true))["redirect_uri"])
    }

    @Test fun a_build_without_a_domain_uses_the_custom_scheme_and_reuses_the_registration() = runBlocking {
        val rig = Rig(host = "")
        rig.signIn.begin(spec, true)
        rig.signIn.begin(spec, true)
        assertEquals("airi://oauth/callback", rig.store.reg!!.redirectUri)
        assertEquals(1, rig.server.requests.count { it.first.endsWith("/register") })
    }

    @Test fun rejected_registration_is_reported() = runBlocking {
        val rig = Rig(host = "")
        rig.server.rejectCustomScheme = true
        val error = runCatching { rig.signIn.begin(spec, true) }.exceptionOrNull() as McpAuthException
        assertEquals("mcp_registration_rejected", error.code)
    }

    @Test fun endpoints_on_another_host_are_refused() = runBlocking {
        val rig = Rig()
        rig.server.authorizationHost = "evil.example.com"
        val error = runCatching { rig.signIn.begin(spec, true) }.exceptionOrNull() as McpAuthException
        assertEquals("mcp_discovery_invalid", error.code)
    }

    @Test fun a_foreign_issuer_in_the_callback_is_refused() = runBlocking {
        val rig = Rig()
        val params = query(rig.signIn.begin(spec, true))
        val pending = OAuthStateRegistry.consumeRequest(params.getValue("state"))!!
        val error = runCatching { rig.signIn.complete(spec, pending, "c", "https://evil.example.com") }.exceptionOrNull()
        assertEquals("oauth_issuer_mismatch", (error as McpAuthException).code)
        assertNull(rig.store.tokenSet)
    }

    @Test fun a_missing_iss_is_refused_when_the_server_advertises_it() = runBlocking {
        val rig = Rig()
        rig.server.advertiseIss = true
        val params = query(rig.signIn.begin(spec, true))
        val pending = OAuthStateRegistry.consumeRequest(params.getValue("state"))!!
        val error = runCatching { rig.signIn.complete(spec, pending, "c", null) }.exceptionOrNull()
        assertEquals("oauth_issuer_mismatch", (error as McpAuthException).code)
        assertNull(rig.store.tokenSet)
    }

    @Test fun a_client_metadata_url_replaces_dynamic_registration() = runBlocking {
        val rig = Rig()
        rig.server.modern = true
        val url = "https://airi.example.com/oauth/client-metadata.json"
        val params = query(McpSignIn(rig.oauth, "airi.example.com", url).begin(spec, true))
        assertEquals(url, params["client_id"])
        assertFalse(rig.server.requests.any { it.first.endsWith("/register") })
    }

    @Test fun a_modern_server_is_used_without_initialize_or_session() = runBlocking {
        val rig = Rig()
        signedIn(rig)
        rig.server.modern = true
        assertTrue(rig.connector.connect().connected)
        val action = rig.connector.agentActions().first { it.id == "mcp_notion_search" }
        rig.connector.execute(ConnectorInput(action.runtimeAction, params = mapOf("query" to "x") + action.fixedParams))
        val (_, headers, body) = rig.server.requests.last()
        assertEquals("2026-07-28", headers["MCP-Protocol-Version"])
        assertEquals("tools/call", headers["Mcp-Method"])
        assertEquals("notion-search", headers["Mcp-Name"])
        assertNull(headers["Mcp-Session-Id"])
        assertTrue(JSONObject(body!!).getJSONObject("params").has("_meta"))
        assertFalse(rig.server.requests.any { it.third.orEmpty().contains("\"initialize\"") })
    }

    @Test fun mirrored_headers_are_validated_and_encoded() {
        val schema = JSONObject("""{"properties":{"a":{"properties":{"r":{"type":"string","x-mcp-header":"Region"}}}}}""")
        val mirrored = McpParamHeader.parse(schema)!!.single()
        assertEquals("us", mirrored.value(JSONObject("""{"a":{"r":"us"}}""")))
        assertNull(mirrored.value(JSONObject()))
        assertNull(McpParamHeader.parse(JSONObject("""{"properties":{"n":{"type":"number","x-mcp-header":"N"}}}""")))
        assertNull(McpParamHeader.parse(JSONObject("""{"properties":{"l":{"type":"array","items":{"type":"string","x-mcp-header":"L"}}}}""")))
        assertEquals("=?base64?IHBhZGRlZCA=?=", McpParamHeader.encode(" padded "))
    }

    @Test fun connect_lists_tools_and_runs_one() = runBlocking {
        val rig = Rig()
        signedIn(rig)
        assertTrue(rig.connector.connect().connected)
        val actions = rig.connector.agentActions().associateBy { it.id }
        assertEquals(ConnectorPermissionLevel.READ, actions.getValue("mcp_notion_search").permission)
        assertEquals(ConnectorPermissionLevel.WRITE, actions.getValue("mcp_notion_create_pages").permission)
        assertEquals(ConnectorPermissionLevel.DESTRUCTIVE, actions.getValue("mcp_delete_page").permission)
        assertTrue(actions.getValue("mcp_notion_create_pages").requiresConfirmation)
        assertTrue(actions.getValue("mcp_notion_create_pages").supportsApprovedContinuation)

        val action = actions.getValue("mcp_notion_search")
        val output = rig.connector.execute(
            ConnectorInput(action.runtimeAction, params = mapOf("query" to "plan", "limit" to "5") + action.fixedParams),
        )
        assertEquals("found", (output as ConnectorOutput.Success).text)
        val sent = JSONObject(rig.server.requests.last().third!!).getJSONObject("params")
        assertEquals("notion-search", sent.getString("name"))
        assertEquals(5, sent.getJSONObject("arguments").get("limit"))
        assertEquals("s1", rig.server.requests.last().second["Mcp-Session-Id"])
    }

    @Test fun object_and_array_arguments_are_parsed_back_into_json() {
        val tool = McpRemoteTool.parseAll(JSONArray(TOOLS)).first { it.name == "notion-create-pages" }
        val arguments = tool.arguments(mapOf("pages" to """[{"title":"a"}]"""))!!
        assertEquals("a", arguments.getJSONArray("pages").getJSONObject(0).getString("title"))
        assertNull(tool.arguments(mapOf("pages" to "not json")))
        assertEquals(4_096, tool.parameters.getValue("pages").maxLength)
    }

    @Test fun nullable_and_union_arguments_accept_plain_values() {
        val tool = McpRemoteTool.parseAll(
            JSONArray(
                """[{"name":"update","inputSchema":{"type":"object","properties":{
                  "title":{"anyOf":[{"type":"string"},{"type":"null"}]},
                  "ref":{"anyOf":[{"type":"string"},{"type":"object"}]},
                  "priority":{"anyOf":[{"type":"integer"},{"type":"object"}]},
                  "free":{}
                }}}]""",
            ),
        ).single()
        val sent = tool.arguments(mapOf("title" to "Plan", "ref" to "42", "priority" to "2", "free" to "hello"))!!
        assertEquals("Plan", sent.get("title"))
        assertEquals("42", sent.get("ref"))
        assertEquals(2L, sent.getLong("priority"))
        assertEquals("hello", sent.get("free"))
        assertNull(tool.arguments(mapOf("priority" to "high")))
    }

    @Test fun camel_case_destructive_names_need_the_delete_grant() {
        val tools = McpRemoteTool.parseAll(JSONArray("""[{"name":"deleteIssue"},{"name":"createIssue"}]"""))
        assertEquals(ConnectorPermissionLevel.DESTRUCTIVE, tools[0].permission)
        assertEquals(ConnectorPermissionLevel.WRITE, tools[1].permission)
    }

    @Test fun an_expired_token_is_refreshed_and_the_rotated_token_saved() = runBlocking {
        val rig = Rig()
        signedIn(rig)
        rig.now += 9 * 3_600_000L
        assertTrue(rig.connector.connect().connected)
        assertEquals("refresh-2", rig.store.tokenSet!!.refreshToken)
    }

    @Test fun a_401_refreshes_once_and_invalid_grant_requires_a_new_sign_in() = runBlocking {
        val rig = Rig()
        signedIn(rig)
        rig.server.validToken = "access-2"
        assertTrue(rig.connector.connect().connected)

        rig.server.validToken = "something-else"
        rig.server.refreshError = "invalid_grant"
        val state = rig.connector.connect()
        assertFalse(state.connected)
        assertNull(rig.store.tokenSet)
        assertNotNull(rig.store.reg)
    }

    @Test fun an_expired_session_is_reopened() = runBlocking {
        val rig = Rig()
        signedIn(rig)
        rig.connector.connect()
        rig.server.expireSessionOnce = true
        val action = rig.connector.agentActions().first { it.id == "mcp_notion_search" }
        val output = rig.connector.execute(ConnectorInput(action.runtimeAction, params = mapOf("query" to "x") + action.fixedParams))
        assertTrue(output is ConnectorOutput.Success)
    }

    @Test fun a_failed_write_is_never_marked_retryable() = runBlocking {
        val rig = Rig()
        signedIn(rig)
        rig.connector.connect()
        rig.server.callStatus = 500
        val action = rig.connector.agentActions().first { it.id == "mcp_notion_create_pages" }
        val output = rig.connector.execute(ConnectorInput(action.runtimeAction, params = mapOf("pages" to "[]") + action.fixedParams))
        assertFalse((output as ConnectorOutput.Failure).retryable)
    }

    @Test fun tools_survive_a_restart_and_disconnect_forgets_the_grant() = runBlocking {
        val rig = Rig()
        signedIn(rig)
        rig.connector.connect()
        val restarted = RemoteMcpConnector(spec, rig.store, rig.oauth, McpProtocolClient(rig.server, spec.serverUrl, "test"))
        assertEquals(3, restarted.agentActions().size)
        assertFalse(restarted.state().value.connected)
        restarted.disconnect()
        assertNull(rig.store.tokenSet)
        assertNull(rig.store.tools)
    }

    @Test fun event_streams_stop_at_the_matching_event() {
        val lines = listOf("event: message", "data: {\"id\":0}", "", "data: {\"id\":1}", "", "data: never").iterator()
        val event = firstSseEvent({ if (lines.hasNext()) lines.next() else null }, { it.contains("\"id\":1") })
        assertEquals("{\"id\":1}", event)
        assertTrue(lines.hasNext())
    }

    private companion object {
        const val TOOLS = """[
          {"name":"notion-search","description":"Search","annotations":{"readOnlyHint":true},
           "inputSchema":{"type":"object","required":["query"],"properties":{"query":{"type":"string"},"limit":{"type":"integer"}}}},
          {"name":"notion-create-pages","description":"Create pages",
           "inputSchema":{"type":"object","properties":{"pages":{"type":"array","items":{"type":"object"}}}}},
          {"name":"delete-page","description":"Delete","inputSchema":{"type":"object","properties":{}}}
        ]"""
    }
}
