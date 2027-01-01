package com.airi.assistant.connector

import android.content.Context
import android.util.Log
import com.airi.assistant.connector.N8nConnector
import com.airi.assistant.connector.api.RemoteLlmConnector
import com.airi.assistant.connector.app.GitHubConnector
import com.airi.assistant.connector.app.GoogleConnector
import com.airi.assistant.connector.app.IftttConnector
import com.airi.assistant.connector.app.MicrosoftGraphConnector
import com.airi.assistant.connector.app.DropboxConnector
import com.airi.assistant.connector.app.BoxConnector
import com.airi.assistant.connector.app.ProviderTokenConnector
import com.airi.assistant.connector.app.TelegramConnector
import com.airi.assistant.connector.app.ZapierConnector
import com.airi.assistant.connector.local.AndroidIntentConnector
import com.airi.assistant.connector.local.ClipboardConnector
import com.airi.assistant.connector.local.ContactsConnector
import com.airi.assistant.connector.local.DeviceAppsConnector
import com.airi.assistant.connector.local.VoiceConnector
import com.airi.assistant.connector.mcp.remote.AuthManagerMcpStore
import com.airi.assistant.connector.mcp.remote.McpOAuthClient
import com.airi.assistant.connector.mcp.remote.McpProtocolClient
import com.airi.assistant.connector.mcp.remote.McpServerSpecs
import com.airi.assistant.connector.mcp.remote.OkHttpMcpHttp
import com.airi.assistant.connector.mcp.remote.RemoteMcpConnector
import com.airi.assistant.connector.system.SystemInfoConnector
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.voice.VoskVoiceBackend
import com.airi.assistant.vault.SecretVault

/**
 * Wires the full set of [Connector]s into a [ConnectorRegistry].
 *
 * Called once from [com.airi.assistant.core.ServiceLocator] on first
 * registry access. Adding a new connector = one register() call here.
 *
 * AP-06: Removed all IntegrationConnectorAdapter fallback paths. These were
 * status-only adapters that showed a phantom "Connected" state while silently
 * returning ConnectorResult.Failure on every real action. After AP-04 guarantees
 * SecureStorage is always available via ServiceLocator, these fallback paths
 * are dead. If SecureStorage is somehow unavailable, connectors are skipped
 * (not registered as phantom-connected) and the omission is logged.
 *
 * AP-10: GoogleConnector registered as connector #14, resolving
 * GmailAssistantSkill / CalendarEventsSkill / DriveSearchSkill runtime crashes.
 */
object ConnectorBootstrap {

    private const val TAG = "ConnectorBootstrap"

    fun installDefaults(
        appContext: Context,
        registry: ConnectorRegistry,
        authManager: ConnectorAuthManager,
        llmProviders: List<RemoteLlmConnector.Provider> = emptyList(),
        voiceBackend: VoiceConnector.VoiceBackend? = VoskVoiceBackend(appContext),
        // secureStorage param retained for callers that pass it explicitly;
        // falls back to ServiceLocator.secureStorage if null (AP-04 guarantee).
        secureStorage: com.airi.assistant.auth.SecureStorage? = null,
        accessProfileStore: ConnectorAccessProfileStore? = null,
        durableTaskManager: com.airi.assistant.agent.durable.DurableTaskManager? = null,
        secretVault: SecretVault? = null,
        serverProjectId: () -> String? = { null },
    ) {
        val storage = secureStorage ?: runCatching { ServiceLocator.secureStorage }.getOrNull()

        // ── API / LLM tab ─────────────────────────────────────────────────────
        registry.register(RemoteLlmConnector(providers = llmProviders))

        // ── LOCAL tab ─────────────────────────────────────────────────────────
        registry.register(AndroidIntentConnector(appContext))
        registry.register(VoiceConnector(backend = voiceBackend))
        registry.register(ClipboardConnector(appContext))
        registry.register(DeviceAppsConnector(appContext))
        registry.register(ContactsConnector(appContext))

        // ── SYSTEM tab ────────────────────────────────────────────────────────
        registry.register(SystemInfoConnector(appContext))

        // ── APP tab ───────────────────────────────────────────────────────────
        registry.register(ZapierConnector(authManager))
        registry.register(IftttConnector(authManager))
        // AP-19: N8nConnector — first-class workflow automation via configurable webhook URL.
        // Replaces the hardcoded localhost:5678 N8nIntegration usage.
        registry.register(N8nConnector(authManager))

        // P1-7 / AP-06: First-class GitHubConnector — no legacy adapter fallback.
        registry.register(GitHubConnector(authManager, durableTaskManager, secretVault))

        // B-20 / AP-06: TelegramConnector — first-class; legacy adapter removed.
        // AP-04 guarantees SecureStorage is always available; log and skip if not.
        if (storage != null) {
            registry.register(TelegramConnector(storage))
        } else {
            Log.e(TAG, "AP-06: SecureStorage unavailable — Telegram connector NOT registered (secure storage error)")
        }

        // Hosted MCP servers (Notion, Linear): one-tap sign-in, tools reported by the server.
        val mcpHttp = OkHttpMcpHttp()
        val mcpStore = AuthManagerMcpStore(authManager)
        val mcpOAuth = McpOAuthClient(mcpHttp, mcpStore)
        McpServerSpecs.all.forEach { spec ->
            registry.register(
                RemoteMcpConnector(
                    spec, mcpStore, mcpOAuth,
                    McpProtocolClient(mcpHttp, spec.serverUrl, com.airi.assistant.BuildConfig.VERSION_NAME),
                )
            )
        }

        // AP-10: GoogleConnector — registered as connector #14.
        // Resolves GmailAssistantSkill, CalendarEventsSkill, DriveSearchSkill runtime crashes.
        registry.register(GoogleConnector(ServiceLocator.googleAuthService))
        // Microsoft Outlook/Calendar vertical slice. It remains disconnected
        // until an Entra public client id and exact redirect are configured.
        registry.register(MicrosoftGraphConnector(authManager))
        // Dropbox user-linked OAuth 2 + PKCE public-client adapter.
        registry.register(DropboxConnector(authManager))
        // Box OAuth is confidential; the adapter uses AIRI's HTTPS broker.
        val brokerAuthorization = com.airi.assistant.connector.oauth.broker.BrokerAuthorization.createDefault(
            authManager,
            { storage },
            serverProjectId,
        )
        fun brokerHookFor(connectorId: String): (suspend (String) -> String?)? =
            com.airi.assistant.connector.oauth.broker.BrokerProviderSpecs.get(connectorId)
                ?.takeIf { com.airi.assistant.connector.oauth.broker.BrokerAuthorization.isConfiguredForBuild(it) }
                ?.let { { id: String -> brokerAuthorization.freshAccessToken(id) } }
        registry.register(BoxConnector(authManager, freshAccessToken = brokerHookFor("box")))
        val pkceAuthorization = com.airi.assistant.connector.oauth.GenericPkceAuthorization(authManager)
        // Seven read-only provider adapters with isolated encrypted token slots.
        ProviderTokenConnector.configs().filter { McpServerSpecs.get(it.id) == null }.forEach { config ->
            val oauthHook: (suspend (String) -> String?)? =
                if (com.airi.assistant.connector.oauth.engine.PkceProviderSpecs.get(config.id) != null) {
                    { connectorId -> pkceAuthorization.freshAccessToken(connectorId) }
                } else brokerHookFor(config.id)
            registry.register(ProviderTokenConnector(config, authManager, oauthHook))
        }

        // Older releases persisted a successful provider connection but did not
        // persist the new per-surface agent access profile. Without this
        // read-only migration a connector appears healthy while its tool bridge
        // exposes zero actions. Never grant write access during migration.
        migrateLegacyReadProfiles(storage, accessProfileStore, registry)

        // Rehydrate only IDs whose encrypted connection flag was committed after a successful user-authorized connect.
        registry.restorePersistedConnections()
        // Disconnect deletes the tokens, so a stored token means the user is still signed in.
        McpServerSpecs.all
            .filter { mcpStore.tokens(it.connectorId) != null }
            .forEach { registry.restore(it.connectorId) }
    }

    private fun migrateLegacyReadProfiles(
        storage: com.airi.assistant.auth.SecureStorage?,
        profiles: ConnectorAccessProfileStore?,
        registry: ConnectorRegistry,
    ) {
        if (storage == null || profiles == null) return
        val legacyConnected = buildSet {
            if (storage.isGithubConnected()) add("github")
            if (storage.isTelegramConnected()) add("telegram")
            if (storage.isGoogleConnected()) add("google")
        }
        legacyConnected.forEach { runtimeId ->
            registry.get(runtimeId)?.agentActions()
                .orEmpty()
                .map { it.surfaceId ?: runtimeId }
                .distinct()
                .forEach { surfaceId ->
                    if (profiles.get(surfaceId) == ConnectorAccessProfile.NOT_CONFIGURED) {
                        profiles.set(surfaceId, ConnectorAccessProfile.READ_ONLY)
                        Log.i(TAG, "Migrated legacy connection to READ_ONLY access profile surface=$surfaceId")
                    }
                }
        }
    }
}
