package com.airi.assistant.connector.app

import com.airi.assistant.connector.Connector
import com.airi.assistant.connector.ConnectorAgentAction
import com.airi.assistant.connector.ConnectorAgentParameter
import com.airi.assistant.connector.ConnectorAuthenticationType
import com.airi.assistant.connector.ConnectorInput
import com.airi.assistant.connector.ConnectorMeta
import com.airi.assistant.connector.ConnectorOutput
import com.airi.assistant.connector.ConnectorProviderGrant
import com.airi.assistant.connector.ConnectorProviderGrantKind
import com.airi.assistant.connector.ConnectorState
import com.airi.assistant.connector.ConnectorType
import com.airi.assistant.connector.ConnectorAuthManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Small, deliberately read-only adapters for providers whose official token
 * APIs have a stable identity/read endpoint. Each catalog entry gets its own
 * instance and credential namespace; no provider is treated as connected from
 * token presence alone.
 */
class ProviderTokenConnector(
    private val config: Config,
    private val authManager: ConnectorAuthManager,
    /**
     * Optional OAuth hook returning a refreshed access token for this connector, or null when the
     * connector has no OAuth grant. Null falls back to the stored credential, so existing
     * developer/diagnostic token paths keep working unchanged.
     */
    private val freshAccessToken: (suspend (String) -> String?)? = null,
    private val http: OkHttpClient = com.airi.assistant.net.SharedHttp.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build(),
) : Connector {
    data class Config(
        val id: String,
        val name: String,
        val provider: String,
        val website: String,
        val documentation: String,
        val credentialLabel: String,
        val healthPath: String,
        val readPath: String?,
        val tokenHeader: (String) -> Pair<String, String>,
        val authType: ConnectorAuthenticationType,
        val tags: List<String>,
        val requestBody: String? = null,
        /** Provider-specific bounded-list parameter; null means no pagination parameter. */
        val readLimitParameter: String? = "per_page",
        /** P4 (#25): additional bounded, read-only actions beyond the generic `read`. */
        val readActions: List<ReadAction> = emptyList(),
        /** Provider endpoint that revokes an OAuth grant on disconnect; null when none is wired. */
        val revokeUrl: String? = null,
    )

    /**
     * One read-only provider endpoint exposed as its own agent action. [url] may contain `{name}`
     * placeholders filled ONLY from [pathParams] values that fully match their regex (then
     * percent-encoded), so model input can never alter the host, path structure or query.
     * `%LIMIT%` in [requestBody] is replaced by the bounded integer limit.
     */
    data class ReadAction(
        val id: String,
        val description: String,
        val url: String,
        val limitParameter: String? = null,
        val requestBody: String? = null,
        val pathParams: Map<String, Regex> = emptyMap(),
    ) {
        val acceptsLimit: Boolean get() = limitParameter != null || requestBody?.contains(LIMIT_TOKEN) == true
    }

    override val id: String = config.id
    override val name: String = config.name
    override val description: String = "Read-only ${config.provider} data through the official provider API."
    override val type: ConnectorType = ConnectorType.APP
    private val state = MutableStateFlow(ConnectorState(false, false, "Not connected"))

    override fun meta(): ConnectorMeta = ConnectorMeta(
        id = id,
        name = name,
        description = description,
        type = type,
        iconUrl = "${config.website}/favicon.ico",
        tags = config.tags,
        provider = config.provider,
        category = "Official integrations",
        authenticationType = config.authType,
        availability = com.airi.assistant.connector.ConnectorAvailability.READY,
        website = config.website,
        documentationUrl = config.documentation,
    )

    override fun state(): StateFlow<ConnectorState> = state.asStateFlow()

    override fun agentActions(): List<ConnectorAgentAction> = buildList {
        add(ConnectorAgentAction(
            id = "status",
            description = "Verify the authorized ${config.provider} identity and connection.",
            providerGrants = listOf(ConnectorProviderGrant(
                ConnectorProviderGrantKind.PROVIDER_ENDPOINT_PERMISSION,
                "A valid ${config.credentialLabel} accepted by the provider identity endpoint.",
            )),
        ))
        if (config.readPath != null) add(ConnectorAgentAction(
            id = "read",
            description = "Read the first bounded page of authorized ${config.provider} resources.",
            providerGrants = listOf(ConnectorProviderGrant(
                ConnectorProviderGrantKind.PROVIDER_ENDPOINT_PERMISSION,
                "Read permission for the configured ${config.provider} resource endpoint.",
            )),
            parameters = mapOf(
                "limit" to ConnectorAgentParameter(type = "int", description = "Maximum results from 1 to 50", minInt = 1, maxInt = 50),
            ),
        ))
        config.readActions.forEach { ra ->
            add(ConnectorAgentAction(
                id = ra.id,
                description = ra.description,
                providerGrants = listOf(ConnectorProviderGrant(
                    ConnectorProviderGrantKind.PROVIDER_ENDPOINT_PERMISSION,
                    "Read permission for the ${config.provider} ${ra.id} endpoint.",
                )),
                parameters = buildMap {
                    if (ra.acceptsLimit) put("limit", ConnectorAgentParameter(type = "int", description = "Maximum results from 1 to 50", minInt = 1, maxInt = 50))
                    ra.pathParams.keys.forEach { put(it, ConnectorAgentParameter(description = "Provider identifier for $it", required = true, minLength = 1, maxLength = 128)) }
                },
            ))
        }
    }

    override suspend fun connect(): ConnectorState = withContext(Dispatchers.IO) {
        if (authManager.isExplicitlyDisconnected(id)) return@withContext update(false, "Disconnected")
        val token = (freshAccessToken?.invoke(id) ?: authManager.getCredential(id, "token"))?.trim()
        if (token.isNullOrBlank()) return@withContext update(false, "No ${config.credentialLabel}", "Enter a ${config.credentialLabel} to connect")
        try {
            val response = request(config.healthPath, token)
            if (response.code in 200..299 && (config.id != "slack" || response.json.optBoolean("ok", false))) {
                val identity = response.json.optString("username")
                    .ifBlank { response.json.optString("login") }
                    .ifBlank { response.json.optString("display_name") }
                    .ifBlank { response.json.optString("name") }
                    // Slack auth.test names the account "user".
                    .ifBlank { response.json.optString("user") }
                    .ifBlank { "authorized account" }
                update(true, "Connected as $identity")
            } else update(false, "Provider rejected credentials (HTTP ${response.code})", "The ${config.provider} credential was rejected")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            update(false, "Connection check failed", "Could not reach ${config.provider}")
        }
    }

    override suspend fun disconnect() {
        // Must run first: revoking needs the token that the local cleanup below removes.
        val revoked = withContext(Dispatchers.IO) { revokeAtProvider() }
        val cleared = authManager.revokeToken(id) && authManager.clearCredential(id, "token") && authManager.setExplicitlyDisconnected(id, true)
        update(
            false,
            when {
                !cleared -> "Disconnected; credential cleanup needs attention"
                !revoked -> "Disconnected here; remove AIRI from your ${config.provider} apps to revoke access"
                else -> "Disconnected"
            },
        )
    }

    /**
     * True when there was nothing to revoke or the provider confirmed it. Only OAuth grants (those
     * with a refresh token) are revoked: a pasted developer token is the developer's to manage.
     */
    private suspend fun revokeAtProvider(): Boolean {
        val url = config.revokeUrl ?: return true
        if (authManager.getRefreshToken(id).isNullOrBlank()) return true
        return try {
            val token = freshAccessToken?.invoke(id) ?: return false
            val response = request(url, token, null)
            response.code in 200..299 && response.json.optBoolean("revoked", false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun execute(input: ConnectorInput): ConnectorOutput = withContext(Dispatchers.IO) {
        if (!state.value.connected) return@withContext ConnectorOutput.Failure("not_connected", "${config.provider} is disconnected")
        val token = freshAccessToken?.invoke(id) ?: authManager.getCredential(id, "token")
            ?: return@withContext ConnectorOutput.Failure("not_connected", "${config.credentialLabel} is not configured")
        val limit = input.params["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        var body: String? = config.requestBody
        val named = config.readActions.firstOrNull { it.id == input.action }
        val boundedPath = when {
            input.action == "status" -> config.healthPath
            input.action == "read" -> appendLimit(
                config.readPath ?: return@withContext ConnectorOutput.Failure("unsupported_action", "${config.provider} has no read operation configured"),
                config.readLimitParameter, limit,
            )
            named != null -> {
                val resolved = resolveReadAction(named, input.params, limit)
                    ?: return@withContext ConnectorOutput.Failure("invalid_parameter", "A required identifier is missing or malformed")
                body = resolved.second
                resolved.first
            }
            else -> return@withContext ConnectorOutput.Failure("unknown_action", "Unknown action '${input.action}'")
        }
        try {
            val response = request(boundedPath, token, body)
            when {
                response.code == 401 || response.code == 403 -> {
                    update(false, "Authorization expired", "${config.provider} rejected the authorized request")
                    ConnectorOutput.Failure("authorization_required", "Reconnect ${config.provider}")
                }
                response.code == 429 -> ConnectorOutput.Failure("rate_limited", "${config.provider} rate limit reached", true)
                response.code !in 200..299 -> ConnectorOutput.Failure("provider_error", "${config.provider} request failed (HTTP ${response.code})")
                response.code in 200..299 && config.id == "slack" && !response.json.optBoolean("ok", false) -> ConnectorOutput.Failure("authorization_required", "Reconnect Slack")
                else -> ConnectorOutput.Success(response.body, data = mapOf("provider" to config.provider, "action" to input.action))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ConnectorOutput.Failure("network_error", "${config.provider} request could not be completed", true)
        }
    }

    private data class Response(val code: Int, val body: String, val json: JSONObject)

    private fun request(path: String, token: String, bodyOverride: String? = config.requestBody): Response {
        val (header, value) = config.tokenHeader(token)
        val builder = Request.Builder().url(path).header(header, value).header("Accept", "application/json")
        val request = bodyOverride?.let {
            builder.post(it.toRequestBody("application/json".toMediaType())).build()
        } ?: builder.build()
        return http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty().take(MAX_RESPONSE_CHARS)
            Response(response.code, body, runCatching { JSONObject(body) }.getOrElse { JSONObject() })
        }
    }

    private fun update(connected: Boolean, status: String, error: String? = null): ConnectorState {
        val next = ConnectorState(connected, connected, status, System.currentTimeMillis(), error)
        state.value = next
        return next
    }

    companion object {
        private const val MAX_RESPONSE_CHARS = 256 * 1024
        internal const val LIMIT_TOKEN = "%LIMIT%"

        /** Returns (url, body) or null when a required identifier is missing/does not match its pattern. */
        internal fun resolveReadAction(action: ReadAction, params: Map<String, String>, limit: Int): Pair<String, String?>? {
            var url = action.url
            for ((name, pattern) in action.pathParams) {
                val value = params[name]?.trim()?.takeIf { pattern.matches(it) } ?: return null
                url = url.replace("{$name}", java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20"))
            }
            val body = action.requestBody?.replace(LIMIT_TOKEN, limit.toString())
            return appendLimit(url, action.limitParameter, limit) to body
        }

        internal fun appendLimit(path: String, parameter: String?, limit: Int): String {
            if (parameter.isNullOrBlank()) return path
            val separator = if (path.contains("?")) '&' else '?'
            return "$path$separator$parameter=$limit"
        }

        /**
         * Token headers: an OAuth access token (P2/P3 Connect Account) and a pasted developer token
         * use DIFFERENT headers at GitLab and Figma. The prefix of the provider's own token
         * format selects the header; anything else is treated as an OAuth bearer token.
         * UNVERIFIED against live providers (no network in the authoring session).
         */
        // Bot tokens have three dot-separated parts; OAuth access tokens have no dots.
        internal fun discordHeader(token: String) = if (token.count { it == '.' } == 2) "Authorization" to "Bot $token" else "Authorization" to "Bearer $token"
        internal fun gitlabHeader(token: String) = if (token.startsWith("glpat-")) "PRIVATE-TOKEN" to token else "Authorization" to "Bearer $token"
        internal fun figmaHeader(token: String) = if (token.startsWith("figd_")) "X-Figma-Token" to token else "Authorization" to "Bearer $token"
        // Linear personal API keys use the raw Authorization value; OAuth tokens use Bearer.
        internal fun linearHeader(token: String) = if (token.startsWith("lin_api_")) "Authorization" to token else "Authorization" to "Bearer $token"

        private val DIGITS = Regex("[0-9]{1,20}")
        private val FIGMA_KEY = Regex("[A-Za-z0-9]{10,40}")

        fun configs(): List<Config> = listOf(
            Config("gitlab", "GitLab", "GitLab", "https://gitlab.com", "https://docs.gitlab.com/api/user/", "GitLab personal access token", "https://gitlab.com/api/v4/user",
                // membership=true: the user's own projects, not every public project on gitlab.com.
                "https://gitlab.com/api/v4/projects?membership=true&simple=true", ::gitlabHeader, ConnectorAuthenticationType.PERSONAL_ACCESS_TOKEN, listOf("git", "code", "projects"),
                readActions = listOf(ReadAction("issues_assigned", "List open GitLab issues assigned to the authorized user.", "https://gitlab.com/api/v4/issues?scope=assigned_to_me&state=opened", limitParameter = "per_page"))),
            Config("discord", "Discord", "Discord", "https://discord.com", "https://discord.com/developers/docs/resources/user", "Discord bot token", "https://discord.com/api/v10/users/@me", "https://discord.com/api/v10/users/@me/guilds", ::discordHeader, ConnectorAuthenticationType.API_KEY, listOf("chat", "communities"), readLimitParameter = "limit"),
            Config("asana", "Asana", "Asana", "https://asana.com", "https://developers.asana.com/reference/users-me", "Asana personal access token", "https://app.asana.com/api/1.0/users/me", "https://app.asana.com/api/1.0/users/me", { "Authorization" to "Bearer $it" }, ConnectorAuthenticationType.PERSONAL_ACCESS_TOKEN, listOf("tasks", "projects"), readLimitParameter = null,
                readActions = listOf(
                    ReadAction("workspaces", "List the Asana workspaces the authorized user belongs to.", "https://app.asana.com/api/1.0/workspaces"),
                    ReadAction("tasks_assigned", "List incomplete tasks assigned to the authorized user in one workspace (use `workspaces` first).", "https://app.asana.com/api/1.0/tasks?assignee=me&workspace={workspace_gid}&completed_since=now",
                        limitParameter = "limit", pathParams = mapOf("workspace_gid" to DIGITS)),
                )),
            Config("todoist", "Todoist", "Todoist", "https://todoist.com", "https://developer.todoist.com/rest/v2/", "Todoist API token", "https://api.todoist.com/api/v1/user", "https://api.todoist.com/api/v1/tasks", { "Authorization" to "Bearer $it" }, ConnectorAuthenticationType.API_KEY, listOf("tasks", "todo"), readLimitParameter = "limit",
                readActions = listOf(ReadAction("projects", "List the authorized user's Todoist projects.", "https://api.todoist.com/api/v1/projects", limitParameter = "limit"))),
            Config("slack", "Slack", "Slack", "https://slack.com", "https://api.slack.com/methods/auth.test", "Slack user token (xoxp-)", "https://slack.com/api/auth.test", "https://slack.com/api/conversations.list", { "Authorization" to "Bearer $it" }, ConnectorAuthenticationType.API_KEY, listOf("chat", "messaging"), readLimitParameter = "limit",
                readActions = listOf(ReadAction("users", "List members of the authorized Slack workspace.", "https://slack.com/api/users.list", limitParameter = "limit")),
                revokeUrl = "https://slack.com/api/auth.revoke"),
            Config("figma", "Figma", "Figma", "https://www.figma.com", "https://www.figma.com/developers/api#auth", "Figma personal access token", "https://api.figma.com/v1/me", null, ::figmaHeader, ConnectorAuthenticationType.PERSONAL_ACCESS_TOKEN, listOf("design", "files"), readLimitParameter = null,
                readActions = listOf(ReadAction("file", "Read top-level metadata of one Figma file by its file key.", "https://api.figma.com/v1/files/{file_key}?depth=1", pathParams = mapOf("file_key" to FIGMA_KEY)))),
            // P4 (#24): Airtable and Zoom are public-client PKCE providers (specs in PkceProviderSpecs).
            Config("airtable", "Airtable", "Airtable", "https://www.airtable.com", "https://airtable.com/developers/web/api/oauth-reference", "Airtable personal access token", "https://api.airtable.com/v0/meta/whoami",
                "https://api.airtable.com/v0/meta/bases", { "Authorization" to "Bearer $it" }, ConnectorAuthenticationType.OAUTH2, listOf("data", "automation"), readLimitParameter = null),
            Config("zoom", "Zoom", "Zoom", "https://zoom.us", "https://developers.zoom.us/docs/integrations/oauth/", "Zoom OAuth access token", "https://api.zoom.us/v2/users/me",
                "https://api.zoom.us/v2/users/me/meetings?type=upcoming", { "Authorization" to "Bearer $it" }, ConnectorAuthenticationType.OAUTH2, listOf("meetings", "video"), readLimitParameter = "page_size"),
        )
    }
}
