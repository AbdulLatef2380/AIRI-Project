package com.airi.assistant.core

import android.content.Context
import com.airi.assistant.auth.SecureStorage
import com.airi.assistant.execution.security.SecureApiKeyStore
import com.airi.assistant.execution.modelcenter.ModelCenterRepository
import com.airi.assistant.auth.identity.BiometricGatekeeper
import com.airi.assistant.auth.identity.DeviceBindingService
import com.airi.assistant.auth.identity.SessionManager
import com.airi.assistant.connector.AgentRouter
import com.airi.assistant.connector.ConnectorBootstrap
import com.airi.assistant.connector.ConnectorRegistry
import com.airi.assistant.connector.api.AnthropicProvider
import com.airi.assistant.connector.api.GeminiProvider
import com.airi.assistant.connector.api.OpenAiProvider
import com.airi.assistant.crash.CrashReportStore
import com.airi.assistant.crash.OrchestratorCrashReporter
import com.airi.assistant.crash.RuntimeHealthMonitor
import com.airi.assistant.domain.auth.AuthService
import com.airi.assistant.domain.error.AppErrorHandler
import com.airi.assistant.domain.background.BackgroundWorkNames
import com.airi.assistant.agent.observability.AgentObservabilityHub
import com.airi.assistant.agent.orchestrator.ProductionAgentOrchestrator
import com.airi.assistant.agent.scheduler.ScheduledJobOrchestrator
import com.airi.assistant.agent.subagent.SubAgentRegistry
import com.airi.assistant.agent.subagent.impl.MediaGenerationAgent
import com.airi.assistant.agent.subagent.impl.AndroidAgent
import com.airi.assistant.agent.subagent.impl.CloudBrowserAgent
import com.airi.assistant.agent.subagent.impl.CodingAgent
import com.airi.assistant.agent.subagent.impl.DocumentProcessorAgent
import com.airi.assistant.agent.subagent.impl.MemoryAgent
import com.airi.assistant.agent.subagent.impl.ProductivityAgent
import com.airi.assistant.agent.subagent.impl.ResearchAgent
import com.airi.assistant.accessibility.execution.AccessibilityExecutionEngine
import com.airi.assistant.domain.event.AgentEventStream
import com.airi.assistant.domain.event.ExecutionHistoryStore
import com.airi.assistant.domain.monetization.CreditMeteringEngine
import com.airi.assistant.domain.monetization.SubscriptionManager
import com.airi.assistant.domain.network.NetworkService
import com.airi.assistant.domain.permission.PermissionService
import com.airi.assistant.domain.policy.PolicyEngine
import com.airi.assistant.domain.prompt.PromptService
import com.airi.assistant.domain.sharing.ChatSharingService
import com.airi.assistant.agent.durable.DurableTaskManager
import com.airi.assistant.agent.learning.SkillOutcomeScorer
import com.airi.assistant.agent.workspace.WorkspaceRegistry
import com.airi.assistant.domain.policy.UnifiedPolicyGate
import com.airi.assistant.domain.skill.SkillManagerBackend
import com.airi.assistant.domain.skill.SkillService
import com.airi.assistant.domain.auth.DataDeletionCoordinator
import com.airi.assistant.domain.customskill.CustomSkillRuntimePort
import com.airi.assistant.memory.AiriDatabase
import com.airi.assistant.memory.rag.RagRetriever
import com.airi.assistant.memory.repository.MemoryManager
import com.airi.assistant.memory.repository.StorageRepository
import com.airi.assistant.profile.HardwareProfiler
import com.airi.assistant.profile.UserProfileRepository
import com.airi.assistant.security.AgentSandbox
import com.airi.assistant.security.ExecutionFirewall
import com.airi.assistant.security.ScopedPermissionRegistry
import com.airi.assistant.integrations.google.GoogleAuthService
import com.airi.assistant.runtime.profiler.RuntimeProfiler
import com.airi.assistant.sync.CloudSyncCoordinator
import com.airi.assistant.telemetry.PrivacyTelemetryReporter
import com.airi.assistant.telemetry.TelemetryConsentStore
import com.airi.assistant.agent.coding.CodingAgentRuntime
import com.airi.assistant.agent.coding.ProductionCodingRuntimeFactory
import com.airi.assistant.device.runtime.DeviceActionRuntime
import com.airi.assistant.device.runtime.DeviceCapability
import com.airi.assistant.device.runtime.DeviceCapabilityRegistry
import com.airi.assistant.device.runtime.DeviceApprovalPolicy
import com.airi.assistant.device.runtime.DeviceDistributionAvailability
import com.airi.assistant.device.runtime.DeviceRiskLevel
import com.airi.assistant.device.runtime.SharedExecutionGovernance
import com.airi.assistant.device.runtime.DeviceActionLedger
import com.airi.assistant.device.runtime.SharedPreferencesDeviceActionLedger
import com.airi.assistant.device.adapter.native.OpenAppAdapter
import com.airi.assistant.device.adapter.native.MessageDraftAdapter
import com.airi.assistant.device.adapter.native.CalendarAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

object ServiceLocator {

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        installOAuthPendingStatePersistence()
    }

    /**
     * P1-9: pending OAuth state/PKCE verifiers survive process death. Called from
     * both [init] and the [context] setter because AIRIApplication uses the setter.
     * Idempotent; install() rehydrates only still-fresh entries.
     */
    private fun installOAuthPendingStatePersistence() {
        runCatching {
            com.airi.assistant.connector.oauth.OAuthStateRegistry.install(
                com.airi.assistant.connector.oauth.SecureStorageOAuthPendingStateStore {
                    runCatching { secureStorage }.getOrNull()
                }
            )
        }
    }

    /** Android adapter for the platform-neutral custom-skill execution port. */
    val customSkillRuntimePort: CustomSkillRuntimePort by lazy {
        object : CustomSkillRuntimePort {
            override fun isOnline(): Boolean =
                runCatching { networkService.isOnline() }.getOrDefault(true)

            override fun skillExecuted(skillName: String) {
                com.airi.assistant.analytics.AnalyticsService.skillExecuted(skillName)
            }

            override fun skillFailed(skillName: String, reason: String) {
                com.airi.assistant.analytics.AnalyticsService.skillFailed(skillName, reason)
            }
        }
    }

    var context: Context?
        get() = appContext
        set(value) {
            if (value != null) {
                appContext = value.applicationContext
                installOAuthPendingStatePersistence()
            }
        }

    private fun requireContext(): Context =
        requireNotNull(appContext) { "ServiceLocator.init() was not called before use" }

    // ── Infrastructure ────────────────────────────────────────────────────────

    /**
     * llama.cpp exposes process-global JNI model/context state. Keep one Kotlin
     * owner, dispatcher, watchdog, and lifecycle mutex for the entire process.
     */
    val llamaManager: com.airi.assistant.ai.LlamaManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        com.airi.assistant.ai.LlamaManager(requireContext())
    }

    /** Explicit terminal shutdown for process owners and deterministic lifecycle tests. */
    suspend fun closeNativeInference() = llamaManager.close()

    val networkService: NetworkService by lazy {
        NetworkService(requireContext())
    }

    val authService: AuthService by lazy {
        
        AuthService(auditRepository = auditRepository)
    }

    val permissionService: PermissionService by lazy {
        PermissionService(requireContext())
    }

    val policyEngine get() = PolicyEngine
    val errorHandler get() = AppErrorHandler

    // ── Identity Layer ────────────────────────────────────────────────────────

    val secureStorage: SecureStorage by lazy {
        SecureStorage(requireContext())
    }

    val secureApiKeyStore: SecureApiKeyStore by lazy {
        SecureApiKeyStore(requireContext())
    }

    val secretVault: com.airi.assistant.vault.SecretVault by lazy {
        com.airi.assistant.vault.SecretVault.initialize(requireContext())
        com.airi.assistant.vault.SecretVault
    }

    val deviceBindingService: DeviceBindingService by lazy {
        DeviceBindingService(requireContext())
    }

    // : GoogleAuthService singleton — used by GoogleConnector (registered in ConnectorBootstrap)
    // and IntegrationsViewModel for sign-in flow.
    val googleAuthService: GoogleAuthService by lazy {
        GoogleAuthService(requireContext(), secureStorage)
    }

    val sessionManager: SessionManager by lazy {
        SessionManager(requireContext(), deviceBindingService)
    }

    val biometricGatekeeper get() = BiometricGatekeeper

    // ── User Profile ──────────────────────────────────────────────────────────

    val userProfileRepository: UserProfileRepository by lazy {
        UserProfileRepository(requireContext())
    }

    val hardwareProfiler: HardwareProfiler by lazy {
        HardwareProfiler(requireContext())
    }

    // ── Monetization ──────────────────────────────────────────────────────────

    val subscriptionManager: SubscriptionManager by lazy {
        SubscriptionManager(requireContext())
    }

    // ── Privacy-Aware Telemetry ───────────────────────────────────────────────

    val telemetryConsentStore: TelemetryConsentStore by lazy {
        TelemetryConsentStore(requireContext())
    }

    val privacyTelemetryReporter: PrivacyTelemetryReporter by lazy {
        PrivacyTelemetryReporter(telemetryConsentStore)
    }

    // ── Security Stack ────────────────────────────────────────────────────────

    val scopedPermissionRegistry: ScopedPermissionRegistry by lazy {
        ScopedPermissionRegistry()
    }

    val executionFirewall: ExecutionFirewall by lazy {
        ExecutionFirewall(scopedPermissionRegistry)
    }

    /** Phase 2 device capability source of truth. Rollout is explicitly closed by default. */
    val deviceCapabilityRegistry: DeviceCapabilityRegistry by lazy {
        DeviceCapabilityRegistry(
            listOf(
                DeviceCapability(
                    capabilityId = "device_apps",
                    operations = setOf("list_apps", "find_app"),
                    riskLevel = DeviceRiskLevel.LOW,
                    approvalPolicy = DeviceApprovalPolicy.NONE,
                    supportsBackground = true,
                    reversible = true,
                    distributionAvailability = DeviceDistributionAvailability.NATIVE,
                ),
                DeviceCapability(
                    capabilityId = "android_intent",
                    operations = setOf("open_app", "open_url", "open_settings"),
                    riskLevel = DeviceRiskLevel.HIGH,
                    approvalPolicy = DeviceApprovalPolicy.EXPLICIT_APPROVAL,
                    supportsBackground = false,
                    reversible = false,
                    requiredPermissions = setOf("TRIGGER_INTENT"),
                    distributionAvailability = DeviceDistributionAvailability.USER_HANDOFF,
                ),
                DeviceCapability(
                    capabilityId = "message_draft",
                    operations = setOf("prepare_message"),
                    riskLevel = DeviceRiskLevel.HIGH,
                    approvalPolicy = DeviceApprovalPolicy.EXPLICIT_APPROVAL,
                    supportsBackground = false,
                    reversible = false,
                    requiredPermissions = setOf("TRIGGER_INTENT"),
                    distributionAvailability = DeviceDistributionAvailability.USER_HANDOFF,
                ),
                DeviceCapability(
                    capabilityId = "calendar_event",
                    operations = setOf("create_event"),
                    riskLevel = DeviceRiskLevel.HIGH,
                    approvalPolicy = DeviceApprovalPolicy.EXPLICIT_APPROVAL,
                    supportsBackground = false,
                    reversible = false,
                    requiredPermissions = setOf("TRIGGER_INTENT"),
                    distributionAvailability = DeviceDistributionAvailability.USER_HANDOFF,
                ),
            ),
        )
    }

    @Volatile
    var deviceActionRuntimeEnabled: Boolean = false

    val deviceActionLedger: DeviceActionLedger by lazy {
        SharedPreferencesDeviceActionLedger(requireContext())
    }

    val sharedExecutionGovernance: SharedExecutionGovernance by lazy {
        SharedExecutionGovernance(
            registry = deviceCapabilityRegistry,
            permissionRegistry = scopedPermissionRegistry,
            firewall = executionFirewall,
            ledger = deviceActionLedger,
            featureEnabled = { deviceActionRuntimeEnabled },
        )
    }

    /** One process-wide runtime; connectors and AgentLoop receive this instance when rollout opens. */
    val deviceActionRuntime: DeviceActionRuntime by lazy {
        DeviceActionRuntime(sharedExecutionGovernance) { deviceActionRuntimeEnabled }.also { runtime ->
            runtime.register(OpenAppAdapter(requireContext()))
            runtime.register(MessageDraftAdapter(requireContext()))
            runtime.register(CalendarAdapter(requireContext()))
        }
    }

    val agentSandbox: AgentSandbox by lazy {
        AgentSandbox(executionFirewall, scopedPermissionRegistry, privacyTelemetryReporter)
    }

    /** Production coding runtime; construction is centralized and fail-closed. */
    val codingAgentRuntime: CodingAgentRuntime by lazy {
        ProductionCodingRuntimeFactory.create(requireContext(), agentSandbox)
    }

    @Volatile
    var codingAgentRuntimeProvider: () -> CodingAgentRuntime = { codingAgentRuntime }

    // ── Crash / Runtime Reporting ─────────────────────────────────────────────

    val crashReportStore: CrashReportStore by lazy {
        CrashReportStore(requireContext())
    }

    val crashReporter: OrchestratorCrashReporter by lazy {
        OrchestratorCrashReporter(crashReportStore, privacyTelemetryReporter)
    }

    val runtimeHealthMonitor: RuntimeHealthMonitor by lazy {
        RuntimeHealthMonitor(requireContext(), crashReporter, networkService)
    }

    // : RuntimeProfiler singleton — backend for DeveloperCenter Profiler tab.
    // The object is initialized once; start() is idempotent (multiple calls only
    // add duplicate coroutines which are guarded by isActive).
    val runtimeProfiler: RuntimeProfiler by lazy {
        RuntimeProfiler.apply { start() }
    }

    // ── Event / Observability ─────────────────────────────────────────────────

    val executionHistoryStore: ExecutionHistoryStore by lazy {
        ExecutionHistoryStore(requireContext())
    }

    val agentEventStream: AgentEventStream = AgentEventStream

    // ── Domain: Execution ─────────────────────────────────────────────────────
    // agentService removed — AgentService.handle() had 0 live callers after agent-first migration

    val skillService: SkillService by lazy {
        SkillService(requireContext(), customSkillRuntimePort)
    }

    val promptService: PromptService by lazy {
        PromptService(requireContext())
    }

    // ── Connectors layer ─────────────────────────────────────────────────────

    // ── Connector ecosystem () — declared BEFORE connectorRegistry ─────
    val serverProjectIdentityStore: com.airi.assistant.connector.oauth.broker.ServerProjectIdentityStore by lazy {
        com.airi.assistant.connector.oauth.broker.ServerProjectIdentityStore(requireContext())
    }

    val connectionManagerClient: com.airi.assistant.connector.oauth.broker.ConnectionManagerClient by lazy {
        val credentials = com.airi.assistant.connector.oauth.broker.FirebaseBrokerCredentials()
        com.airi.assistant.connector.oauth.broker.ConnectionManagerClient(
            api = com.airi.assistant.connector.oauth.broker.CallableBrokerApi(
                com.airi.assistant.BuildConfig.BROKER_BASE_URL,
                credentials,
            ),
            projectIdProvider = serverProjectIdentityStore,
        )
    }

    val connectorAuthManager: com.airi.assistant.connector.ConnectorAuthManager by lazy {
        com.airi.assistant.connector.ConnectorAuthManager(
            requireContext(),
            serverProjectId = serverProjectIdentityStore::currentServerProjectId,
        )
    }

    /** Creates the project-scoped GitHub OAuth layer with an explicitly injected broker. */
    fun createGithubAuthorizationCoordinator(
        broker: com.airi.assistant.connector.app.github.GithubBrokerClient =
            com.airi.assistant.connector.app.github.NotConfiguredGithubBrokerClient(),
    ): com.airi.assistant.connector.app.github.GithubAuthorizationCoordinator =
        com.airi.assistant.connector.app.github.GithubAuthorizationCoordinator(
            broker = broker,
            sessionStore = com.airi.assistant.connector.app.github.GithubSessionStore(connectorAuthManager),
        )

    val githubAuthorizationCoordinator: com.airi.assistant.connector.app.github.GithubAuthorizationCoordinator by lazy {
        createGithubAuthorizationCoordinator()
    }

    val remoteControlAndroidAdapter: com.airi.assistant.remote.FirestoreRemoteControlAndroidAdapter by lazy {
        com.airi.assistant.remote.FirestoreRemoteControlAndroidAdapter(authService)
    }

    val connectorRegistry: ConnectorRegistry by lazy {
        val keys = secureStorage
        val llmProviders = listOf(
            OpenAiProvider    (keyProvider = { keys.getLlmKey("openai")    }),
            AnthropicProvider (keyProvider = { keys.getLlmKey("anthropic") }),
            GeminiProvider    (keyProvider = { keys.getLlmKey("gemini")    }),
        )
        ConnectorRegistry(connectionStateStore = connectorAuthManager).also { reg ->
            reg.markInitializing()
            runCatching {
                ConnectorBootstrap.installDefaults(
                    appContext    = requireContext(),
                    registry      = reg,
                    authManager   = connectorAuthManager,
                    accessProfileStore = com.airi.assistant.connector.SharedPreferencesConnectorAccessProfileStore(requireContext()),
                    llmProviders  = llmProviders,
                    secureStorage = secureStorage,
                    durableTaskManager = durableTaskManager,
                    secretVault = secretVault,
                    serverProjectId = serverProjectIdentityStore::currentServerProjectId,
                )
            }.onSuccess {
                reg.markReady()
            }.onFailure { error ->
                reg.markFailed(error.message ?: "Connector initialization failed")
                throw error
            }
        }
    }

    val connectorAccessProfileStore: com.airi.assistant.connector.ConnectorAccessProfileStore by lazy {
        com.airi.assistant.connector.SharedPreferencesConnectorAccessProfileStore(requireContext())
    }

    /** One authorization boundary for Google, Zapier, Notion, Telegram, and GitHub. */
    val connectorAuthorizationManager: com.airi.assistant.connector.ConnectorAuthorizationManager by lazy {
        com.airi.assistant.connector.ConnectorAuthorizationManager(
            registry = connectorRegistry,
            authManager = connectorAuthManager,
            secureStorage = secureStorage,
            googleAuthService = googleAuthService,
            accessProfileStore = connectorAccessProfileStore,
            serverProjectId = serverProjectIdentityStore::currentServerProjectId,
        )
    }

    /** Process-scoped ledger for connector writes; durable task-owned writes also use the Room ledger. */
    private val connectorOperationLedger: com.airi.assistant.agent.durable.OperationLedger by lazy {
        com.airi.assistant.agent.durable.OperationLedger()
    }

    val connectorRuntimeManager: com.airi.assistant.connector.ConnectorRuntimeManager by lazy {
        com.airi.assistant.connector.ConnectorRuntimeManager(
            registry = connectorRegistry,
            accessProfiles = connectorAccessProfileStore,
            operationLedger = connectorOperationLedger,
            approvalGate = com.airi.assistant.connector.DurableConnectorApprovalGate(durableTaskManager),
            connectionManager = connectionManagerClient,
            serverConnectionKeyFor = { connectorId ->
                com.airi.assistant.connector.oauth.broker.BrokerProviderSpecs.get(connectorId)
                    ?.let { com.airi.assistant.connector.oauth.broker.ConnectionKey(it.connectorId, connectorId) }
            },
        )
    }

    val approvalContinuationRuntime: com.airi.assistant.connector.ApprovalContinuationRuntime by lazy {
        com.airi.assistant.connector.ApprovalContinuationRuntime(
            durableTaskManager = durableTaskManager,
            connectorRuntimeManager = connectorRuntimeManager
        )
    }

    val connectorHealthMonitor: com.airi.assistant.connector.ConnectorHealthMonitor by lazy {
        com.airi.assistant.connector.ConnectorHealthMonitor(connectorRegistry).also { it.start() }
    }

    // ── Sandbox () ─────────────────────────────────────────────────────

    val sandboxManager: com.airi.assistant.agent.sandbox.SandboxManager by lazy {
        com.airi.assistant.agent.sandbox.SandboxManager(requireContext())
    }

    // ── Phase P3: Workspace / Canvas runtime ─────────────────────────────────
    val artifactManager: com.airi.assistant.workspace.ArtifactManager by lazy {
        com.airi.assistant.workspace.ArtifactManager(
            context     = requireContext(),
            artifactDao = com.airi.assistant.memory.AiriDatabase
                .getDatabase(requireContext()).artifactDao(),
            durableTaskManager = durableTaskManager
        )
    }

    val workspaceRuntime: com.airi.assistant.workspace.WorkspaceRuntime by lazy {
        com.airi.assistant.workspace.WorkspaceRuntime(
            context            = requireContext(),
            sandboxManager     = sandboxManager,
            artifactManager    = artifactManager,
            durableTaskManager = durableTaskManager,
            projectFileManager = projectFileManager
        )
    }

    // ── Phase P5: Dynamic Skills runtime ──────────────────────────────────────
    val skillRuntime: com.airi.assistant.skills.SkillRuntime by lazy {
        val skillExec = com.airi.assistant.ai.skills.SkillExecutor(requireContext())
        com.airi.assistant.skills.SkillRuntime(
            context                 = requireContext(),
            skillRegistry           = skillExec.getRegistry(),
            orchestrator            = com.airi.assistant.ai.skills.AiriSkillOrchestrator,
            connectorRuntimeManager = connectorRuntimeManager,
            sandboxManager          = sandboxManager
        )
    }

    // ── Phase P6: Permission governance ───────────────────────────────────────
    val permissionGovernanceLayer: com.airi.assistant.security.PermissionGovernanceLayer by lazy {
        com.airi.assistant.security.PermissionGovernanceLayer(
            firewall = executionFirewall,
            scopeReg = scopedPermissionRegistry,
            durableTaskManager = durableTaskManager
        )
    }
    val skillApprovalGate: com.airi.assistant.ai.skills.SkillApprovalGate by lazy {
        com.airi.assistant.ai.skills.GovernanceSkillApprovalGate(permissionGovernanceLayer)
    }

    // ── Terminal runtime ───────────────────────────────────────────────────────
    /** Single coordinator for TerminalScreen and SandboxWorkspaceScreen. */
    val terminalExecutionGateway: com.airi.assistant.terminal.TerminalExecutionGateway by lazy {
        com.airi.assistant.terminal.TerminalExecutionGateway(
            sandboxManager = sandboxManager,
            governance = permissionGovernanceLayer,
            context = requireContext(),
        )
    }
    val terminalRuntime: com.airi.assistant.terminal.TerminalRuntime by lazy {
        com.airi.assistant.terminal.TerminalRuntime(
            sandboxManager = sandboxManager,
            governance = permissionGovernanceLayer,
            executionGateway = terminalExecutionGateway,
            context = requireContext()
        )
    }

    val activeWorkStopController: com.airi.assistant.agent.governance.ActiveWorkStopController by lazy {
        com.airi.assistant.agent.governance.ActiveWorkStopController(
            productionOrchestrator = productionOrchestrator,
            durableTaskManager = durableTaskManager,
            scheduledJobOrchestrator = scheduledJobOrchestrator,
            terminalRuntime = terminalRuntime,
            auditRepository = auditRepository
        )
    }

    val agentRouter: AgentRouter by lazy {
        AgentRouter(connectorRegistry, connectorAccessProfileStore, connectorRuntimeManager)
    }

    // ── Voice transcript bus ──────────────────────────────────────────────────

    val voiceTranscriptBus: MutableSharedFlow<String> = MutableSharedFlow(
        extraBufferCapacity = 4,
        onBufferOverflow    = BufferOverflow.DROP_OLDEST
    )

    // ── AIRI Ascension: Sub-Agent Layer ───────────────────────────────────────

    val observabilityHub: AgentObservabilityHub by lazy {
        AgentObservabilityHub()
    }

    val productionOrchestrator: ProductionAgentOrchestrator by lazy {
        ProductionAgentOrchestrator().also { orch ->
            orch.observabilityHub = observabilityHub
            observabilityHub.attachOrchestrator(orch)
            // Wire DurableTaskManager so orchestrator can checkpoint multi-step tasks
            orch.durableTaskManager = durableTaskManager
            orch.artifactManager = artifactManager
        }
    }

    // ExecutionGraphRuntime is not part of production wiring.
    // ── Not wired: execution snapshot store, graph runtime, watchdog ─────
    // These components have no production execution-path callers. Foreground
    // chat tool dispatch uses AgentLoop; graph runtime classes remain out of
    // production wiring.
    //
    // Removing these 3 lazy properties saves ~25 ms of cold-start initializer
    // chain time and eliminates 3 unnecessary ServiceLocator dependency edges.

    // ── Cloud Sync ────────────────────────────────────────────────────────────

    val accountDeletionGate: com.airi.assistant.domain.auth.AccountDeletionGate by lazy {
        com.airi.assistant.domain.auth.AccountDeletionGate(requireContext())
    }

    val cloudSyncCoordinator: CloudSyncCoordinator by lazy {
        CloudSyncCoordinator(userProfileRepository, accountDeletionGate)
    }

    // ── Tool Execution Layer ──────────────────────────────────────────────────

    val calendarTool: com.airi.assistant.tools.execution.CalendarTool by lazy {
        com.airi.assistant.tools.execution.CalendarTool(requireContext())
    }

    val alarmTool: com.airi.assistant.tools.execution.AlarmTool by lazy {
        com.airi.assistant.tools.execution.AlarmTool(requireContext())
    }

    val notificationTool: com.airi.assistant.tools.execution.NotificationTool by lazy {
        com.airi.assistant.tools.execution.NotificationTool(requireContext())
    }

    val searchTool: com.airi.assistant.tools.execution.SearchTool by lazy {
        com.airi.assistant.tools.execution.SearchTool(requireContext())
    }

    val notesTool: com.airi.assistant.tools.execution.NotesTool by lazy {
        com.airi.assistant.tools.execution.NotesTool(requireContext())
    }

    // ── Memory Layer ──────────────────────────────────────────────────────────

    // : Application-lifetime scope for MemoryManager (summarization, memory extraction).
    // A ViewModel scope would cancel on screen rotation; an IO scope tied to MemoryManager
    // itself worked but forfeited cancellation on app-level shutdown. SupervisorJob ensures
    // a failed child coroutine never cancels the parent or sibling launches.
    val applicationScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    val memoryManager: MemoryManager by lazy {
        MemoryManager(requireContext(), applicationScope)
    }

    /** One process-scoped catalog owner; its credential migration is dispatched to IO. */
    val modelCenterRepository: ModelCenterRepository by lazy {
        ModelCenterRepository(requireContext(), scope = applicationScope)
    }

    // ── Persistent Audit Log (ask 5) ─────────────────────────────────

    val auditRepository: com.airi.assistant.memory.repository.AuditRepository by lazy {
        com.airi.assistant.memory.repository.AuditRepository(
            AiriDatabase.getDatabase(requireContext())
        )
    }

    // ── Storage Repository — unified Room facade ───────────────────────────────

    /**
     * Single shared [StorageRepository] instance across the process.
     * Exposes all 9 Room DAOs through a single facade and owns the
     * GDPR [StorageRepository.deleteAllData] atomic wipe.
     *
     * Preferred over constructing [StorageRepository] ad hoc in consumers;
     * a single instance ensures no DAO accessor races or duplicate DB handles.
     */
    val storageRepository: StorageRepository by lazy {
        StorageRepository(AiriDatabase.getDatabase(requireContext()))
    }

    // ── GDPR Account Deletion Coordinator ────────────────────────────────────

    /**
     * [DataDeletionCoordinator] — orchestrates the full GDPR account-deletion
     * workflow across all 8 deletion steps (WorkManager, Firebase, Room, disk,
     * credentials, preferences, cache, sign-out).
     *
     * UI surfaces (PrivacyDataSettingsScreen) must route through this
     * coordinator rather than calling AuthService.deleteAccount() directly.
     * Direct calls skip 7 of the 8 deletion steps.
     */
    /** P1/P2: server-confirmed cloud deletion (account data, or synced memory only). */
    val cloudDataDeletion: com.airi.assistant.domain.auth.FirestoreAccountDataDeletion by lazy {
        com.airi.assistant.domain.auth.FirestoreAccountDataDeletion(
            deletionGate = accountDeletionGate,
        )
    }

    val dataDeletionCoordinator: DataDeletionCoordinator by lazy {
        DataDeletionCoordinator(
            context               = requireContext(),
            authService           = authService,
            storageRepository     = storageRepository,
            artifactManager       = artifactManager,
            projectFileManager    = projectFileManager,
            projectKnowledgeManager = projectKnowledgeManager,
            preferenceCoordinator = preferenceCoordinator,
            secureStorage         = secureStorage,
            auditRepository       = auditRepository,
            remoteAccountDataDeletion = cloudDataDeletion,
            connectorAccessProfileStore = connectorAccessProfileStore,
            syncBarrier            = cloudSyncCoordinator,
            deletionGate           = accountDeletionGate,
        )
    }

    // ── Unified Preference Coordinator (ask 6) ───────────────────────

    val preferenceCoordinator: com.airi.assistant.settings.PreferenceCoordinator by lazy {
        com.airi.assistant.settings.PreferenceCoordinator(
            context   = requireContext(),
            execPrefs = com.airi.assistant.execution.prefs.ExecModePreferences(requireContext())
        )
    }

    /**
     * Single-source accessor for [ExecModePreferences].
     *
     * All consumers that previously constructed [ExecModePreferences] directly
     * (ChatViewModel, CommandRouter, and other runtime services) should obtain
     * the instance from here. This guarantees a single in-memory object backs
     * all reads and writes, eliminating split-brain when preferences change.
     */
    val execModePrefs: com.airi.assistant.execution.prefs.ExecModePreferences
        get() = preferenceCoordinator.rawExecPrefs

    // ── Thermal Profiler + System Health Coordinator (ask 9) ─────────

    val thermalProfiler: com.airi.assistant.runtime.thermal.ThermalProfiler by lazy {
        com.airi.assistant.runtime.thermal.ThermalProfiler(requireContext()).also { it.start() }
    }

    val systemHealthCoordinator: com.airi.assistant.runtime.health.SystemHealthCoordinator by lazy {
        com.airi.assistant.runtime.health.SystemHealthCoordinator(
            context         = requireContext(),
            thermalProfiler = thermalProfiler,
            onThrottleChange = { action ->
                
                // PromptBudgetLedger.forBudget() can apply the correct budget fraction.
                val (factor, emergency) = when (action) {
                    is com.airi.assistant.runtime.health.SystemHealthCoordinator.ThrottleAction.FullPerformance ->
                        1.0f to false
                    is com.airi.assistant.runtime.health.SystemHealthCoordinator.ThrottleAction.ReduceLoad ->
                        action.contextReductionFactor to false
                    is com.airi.assistant.runtime.health.SystemHealthCoordinator.ThrottleAction.EmergencyStop ->
                        0.0f to true
                }
                com.airi.assistant.runtime.health.ThermalSignal.update(factor, emergency)
                // Persist the throttle event to the audit log.
                auditRepository.info(
                    "SYSTEM_HEALTH",
                    "Throttle action: ${action::class.simpleName} contextFactor=$factor emergency=$emergency"
                )
            }
        ).also { it.start() }
    }

    // ── Accessibility Execution Engine ────────────────────────────────────────

    val accessibilityExecutionEngine: AccessibilityExecutionEngine by lazy {
        AccessibilityExecutionEngine()
    }

    // ── Scheduled Job Orchestration ──────────────────────────────────────────

    val scheduledJobOrchestrator: ScheduledJobOrchestrator by lazy {
        val orchestrator = ScheduledJobOrchestrator(requireContext())

        // ── : Scheduled maintenance jobs ─────────────────────────────────
        // Registered here (not in Application.onCreate) so they only start once
        // ServiceLocator is fully initialized and all dependencies are available.

        // Job 1: Sandbox reaper (every 30 min) — eliminates memory leak on high-RAM devices
        // where onTrimMemory is never called.
        orchestrator.schedulePeriodic(
            agentId         = "system",
            payload         = "sandbox_reaper",
            label           = "Prune stale sandbox workspaces",
            intervalMinutes = 30L,
            stableJobId     = BackgroundWorkNames.MAINTENANCE_SANDBOX_REAPER
        )

        // Job 2: Audit log pruner (every 24h, 30-day retention window)
        orchestrator.schedulePeriodic(
            agentId         = "system",
            payload         = "audit_log_pruner",
            label           = "Prune audit log entries older than 30 days",
            intervalMinutes = 24 * 60L,
            stableJobId     = BackgroundWorkNames.MAINTENANCE_AUDIT_PRUNER
        )

        // Job 3: Context cache pruner (every 24h)
        orchestrator.schedulePeriodic(
            agentId         = "system",
            payload         = "context_cache_pruner",
            label           = "Prune expired context cache entries",
            intervalMinutes = 24 * 60L,
            stableJobId     = BackgroundWorkNames.MAINTENANCE_CONTEXT_CACHE_PRUNER
        )

        orchestrator
    }

    // ── Durable Task Manager ───────────────────────────────────────────────────

    private val durableTaskManagerDelegate = lazy { DurableTaskManager(requireContext()) }
    val durableTaskManager: DurableTaskManager by durableTaskManagerDelegate

    /** Refreshes state after a canonical journal transaction without eagerly constructing the manager. */
    fun reconcileCanonicalTaskState(taskId: String) {
        if (durableTaskManagerDelegate.isInitialized()) {
            durableTaskManagerDelegate.value.reconcileCanonicalTaskState(taskId)
        }
    }

    /** One-shot, encrypted device-action approval and process-recovery runtime. */
    val deviceApprovalContinuationRuntime: com.airi.assistant.accessibility.DeviceApprovalContinuationRuntime by lazy {
        com.airi.assistant.accessibility.DeviceApprovalContinuationRuntime(
            context = requireContext(),
            durableTaskManager = durableTaskManager,
            executionFirewall = executionFirewall,
        )
    }

    /** One-shot encrypted payload runtime for terminal/file actions gated after external content. */
    val externalContentApprovalContinuationRuntime: com.airi.assistant.agent.loop.ExternalContentApprovalContinuationRuntime by lazy {
        com.airi.assistant.agent.loop.ExternalContentApprovalContinuationRuntime(
            context = requireContext(),
            durableTaskManager = durableTaskManager,
            executionFirewall = executionFirewall,
        )
    }

    // ── Credit / Consumption Metering ────────────────────────────────────────

    val creditMeteringEngine: CreditMeteringEngine by lazy {
        CreditMeteringEngine(requireContext(), subscriptionManager)
    }

    val tokenAccountant: com.airi.assistant.execution.accounting.TokenAccountant by lazy {
        com.airi.assistant.execution.accounting.TokenAccountant(requireContext())
    }

    // ── : Zapier / IFTTT connectors ───────────────────────────────────

    val zapierConnector: com.airi.assistant.connector.app.ZapierConnector by lazy {
        requireNotNull(
            connectorRegistry.get(com.airi.assistant.connector.app.ZapierConnector.CONNECTOR_ID)
                as? com.airi.assistant.connector.app.ZapierConnector
        ) { "ZapierConnector was not registered" }
    }

    val iftttConnector: com.airi.assistant.connector.app.IftttConnector by lazy {
        com.airi.assistant.connector.app.IftttConnector(connectorAuthManager)
    }

    // ── : Stripe / Billing ─────────────────────────────────────────────

    val billingHistoryStore: com.airi.assistant.billing.BillingHistoryStore by lazy {
        com.airi.assistant.billing.BillingHistoryStore(requireContext())
    }

    val stripeManager: com.airi.assistant.billing.StripeManager by lazy {
        com.airi.assistant.billing.StripeManager(
            context             = requireContext(),
            subscriptionManager = subscriptionManager,
            billingHistory      = billingHistoryStore,
            authManager         = connectorAuthManager
        )
    }

    // ── : Developer Marketplace ────────────────────────────────────────

    val marketplaceRepository: com.airi.assistant.marketplace.MarketplaceRepository by lazy {
        com.airi.assistant.marketplace.MarketplaceRepository(
            context       = requireContext(),
            skillRegistry = com.airi.assistant.ai.skills.SkillExecutor(requireContext()).getRegistry()
        )
    }

    // ── : Community Skills ─────────────────────────────────────────────

    val communitySkillHub: com.airi.assistant.community.CommunitySkillHub by lazy {
        com.airi.assistant.community.CommunitySkillHub(requireContext())
    }

    // ── Self-Improvement + Unified Policy ────────────────────────────────────

    val skillOutcomeScorer: SkillOutcomeScorer by lazy {
        SkillOutcomeScorer.getInstance(requireContext())
    }

    /** Singleton object — exposed here for uniform access via ServiceLocator. */
    val unifiedPolicyGate get() = UnifiedPolicyGate

    /** Singleton object — exposes the global WorkspaceRegistry. */
    val workspaceRegistry get() = WorkspaceRegistry

    // ── Chat Sharing ──────────────────────────────────────────────────────────

    val chatSharingService: ChatSharingService by lazy {
        ChatSharingService(requireContext())
    }

    // ── RAG Retriever ─────────────────────────────────────────────────────────

    val projectKnowledgeManager: com.airi.assistant.knowledge.ProjectKnowledgeManager by lazy {
        com.airi.assistant.knowledge.ProjectKnowledgeManager(
            context = requireContext(),
            projectFileManager = projectFileManager
        )
    }

    val projectContextResolver: com.airi.assistant.workspace.ProjectContextResolver by lazy {
        com.airi.assistant.workspace.ProjectContextResolver(
            workspaceRuntime = workspaceRuntime,
            projectFileManager = projectFileManager,
            projectKnowledgeManager = projectKnowledgeManager,
            artifactManager = artifactManager
        )
    }

    val ragRetriever: RagRetriever by lazy {
        RagRetriever(
            memoryManager = memoryManager,
            projectKnowledgeManager = projectKnowledgeManager,
            projectContextResolver = projectContextResolver,
            scratchpadFactSource = com.airi.assistant.memory.rag.MemoryStoreRagFactSource(requireContext()),
        )
    }

    // ── Media Library ─────────────────────────────────────────────────────────

    val mediaLibrary: com.airi.assistant.media.MediaLibrary by lazy {
        com.airi.assistant.media.MediaLibrary(requireContext())
    }

    val projectFileManager: com.airi.assistant.workspace.ProjectFileManager by lazy {
        com.airi.assistant.workspace.ProjectFileManager(
            context = requireContext(),
            mediaLibrary = mediaLibrary,
            onFileDeleted = { file -> projectKnowledgeManager.deleteIndexForFile(file.id) }
        )
    }

    /** Typed local proposal -> approval -> apply runtime for managed project text files. */
    val projectFileEditRuntime: com.airi.assistant.workspace.ProjectFileEditRuntime by lazy {
        com.airi.assistant.workspace.ProjectFileEditRuntime(
            context = requireContext(),
            workspaceRuntime = workspaceRuntime,
            projectFileManager = projectFileManager,
            durableTaskManager = durableTaskManager,
            artifactManager = artifactManager
        )
    }

    /** Typed private proposal -> approval -> one CalendarContract insert runtime. */
    val calendarCreateRuntime: com.airi.assistant.agent.calendar.CalendarCreateRuntime by lazy {
        com.airi.assistant.agent.calendar.CalendarCreateRuntime(
            context = requireContext(),
            durableTaskManager = durableTaskManager,
            artifactManager = artifactManager
        )
    }

    // ── Dynamic Prompt Engine ─────────────────────────────────────────────────
    // Singleton object — exposes the stateless dynamic prompt assembler.
    val dynamicPromptEngine get() = com.airi.assistant.ai.prompt.DynamicPromptEngine

    // ── Skill Manager Backend ─────────────────────────────────────────────────

    val skillManagerBackend: SkillManagerBackend by lazy {
        SkillManagerBackend(requireContext())
    }

    /**
     * Initialize the sub-agent system with real tool-injected agents and
     * install the default permission set into the ScopedPermissionRegistry.
     *
     * Called once from Application.onCreate() after [init] has been called.
     * Includes all 9 new agent layers from the architecture expansion.
     */
    fun initSubAgentSystem() {
        val androidAgent = AndroidAgent(accessibilityExecutionEngine).takeIf {
            DistributionProfile.accessibilityAutomationEnabled
        }
        val agents = listOfNotNull(
            androidAgent,
            // Real agents — verified non-delegation-shell implementations.
            CodingAgent { codingAgentRuntimeProvider() },
            // Real cloud image generation. SubAgentAuthorization enforces cloud/privacy policy
            // before routing, and MediaArtifactService verifies the downloaded artifact.
            MediaGenerationAgent(requireContext()),
            // DocumentProcessorAgent is a real local URI reader/extractor and must remain
            // registered so document requests reach the bounded extraction path.
            // LocalBrowserOperator REMOVED (): delegation shell, 0 real operations.
            ResearchAgent(searchTool),
            androidAgent,
            DocumentProcessorAgent(requireContext()),
            ProductivityAgent(calendarTool, alarmTool, notesTool),
            MemoryAgent(memoryManager),
            CloudBrowserAgent(requireContext())
        )
        SubAgentRegistry.initialize(agents)
        // Expose the Android agent for confirmation-gate injection by ChatViewModel.init
        _androidAgent = androidAgent
        scopedPermissionRegistry.installDefaults()
        observabilityHub.refreshRegistrySnapshot()
        runCatching { skillManagerBackend.reload() }
    }

    /** AdaptiveIntelligenceEngine — records outcomes for RL-style adaptation. */
    val adaptiveIntelligenceEngine: com.airi.assistant.agent.learning.AdaptiveIntelligenceEngine by lazy {
        com.airi.assistant.agent.learning.AdaptiveIntelligenceEngine(requireContext())
    }

    /** StrategyEvolutionEngine — learns optimal execution strategies over time. */
    val strategyEvolutionEngine: com.airi.assistant.agent.adaptation.StrategyEvolutionEngine by lazy {
        com.airi.assistant.agent.adaptation.StrategyEvolutionEngine(
            com.airi.assistant.agent.adaptation.PersistentLearningStore(requireContext())
        )
    }

    /** Routes voice transcripts to agents. The active voice session owns audio I/O. */
    val voiceAgentRouter: com.airi.assistant.voice.VoiceAgentRouter by lazy {
        com.airi.assistant.voice.VoiceAgentRouter(
            appContext = requireContext(),
            orchestrator = productionOrchestrator,
            confirmationGateProvider = { voiceConfirmationGate }
        )
    }

    /**
     * V2: UI confirmation gate used by the voice path before data-changing sub-agent work.
     * Set by ChatViewModel (same gate as AndroidAgent); null when no UI is attached.
     */
    @Volatile var voiceConfirmationGate: (suspend (title: String, description: String) -> Boolean)? = null

    /** Set by [initSubAgentSystem]; consumed by ChatViewModel to inject the real confirmation gate. */
    @Volatile var _androidAgent: AndroidAgent? = null
}
