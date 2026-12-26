package com.airi.assistant.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.airi.assistant.ai.NativeInferenceGuard
import com.airi.assistant.ai.agent.trace.AgentTraceManager.TraceRemoval
import com.airi.assistant.ui.activity.GlobalAgentEventDispatcher
import com.airi.assistant.ai.remote.RemoteModelRegistry
import com.airi.assistant.analytics.AnalyticsService
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.crash.FirebaseCrashReporter
import com.airi.assistant.domain.experiment.ExperimentManager
import com.airi.assistant.domain.growth.OnboardingManager
import com.airi.assistant.domain.growth.ReferralManager
import com.airi.assistant.domain.logging.LoggingService
import com.airi.assistant.domain.monetization.PaywallTriggerEngine
import com.airi.assistant.domain.retention.RetentionManager
import com.airi.assistant.integrity.PlayIntegrityVerifier
import com.airi.assistant.memory.AiriDatabase
import com.airi.assistant.sync.CloudSyncWorker
import com.airi.assistant.agent.learning.reinforcement.ReinforcementMemory
import com.airi.assistant.runtime.recovery.RuntimeRecoveryEngine
import com.airi.assistant.crash.launchGuarded
import com.airi.assistant.runtime.recovery.MemoryPressurePolicy
import com.airi.assistant.resources.ResourceMonitorWorker
import com.airi.assistant.attachments.TransientAttachmentCache
import com.airi.assistant.system.LanguageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

class AIRIApplication : Application() {

    data class DeferredStartupStatus(
        val phase: Phase = Phase.NOT_STARTED,
        val completedStages: Set<String> = emptySet(),
        val failedStages: Set<String> = emptySet(),
    ) {
        enum class Phase { NOT_STARTED, INITIALIZING, READY, DEGRADED }
    }

    private val mutableDeferredStartupStatus = kotlinx.coroutines.flow.MutableStateFlow(DeferredStartupStatus())
    val deferredStartupStatus: kotlinx.coroutines.flow.StateFlow<DeferredStartupStatus> =
        mutableDeferredStartupStatus.asStateFlow()

    private val startupStatusLock = Any()

    private suspend fun runDeferredStage(name: String, action: suspend () -> Unit) {
        try {
            action()
            synchronized(startupStatusLock) {
                val current = mutableDeferredStartupStatus.value
                mutableDeferredStartupStatus.value = current.copy(completedStages = current.completedStages + name)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            LoggingService.warn(TAG, "Deferred startup stage failed stage=$name cause=${failure.javaClass.simpleName}")
            synchronized(startupStatusLock) {
                val current = mutableDeferredStartupStatus.value
                mutableDeferredStartupStatus.value = current.copy(failedStages = current.failedStages + name)
            }
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LanguageManager.applyLocale(base))
    }

    companion object {
        private const val TAG = "AIRIApplication"
    }

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ServiceLocator.deviceActionRuntimeEnabled = com.airi.assistant.BuildConfig.DEVICE_ACTION_RUNTIME_ENABLED
        // Encrypted step details survive a restart; loading happens off the main thread.
        com.airi.assistant.core.LiveStepStore.attach(com.airi.assistant.core.EncryptedLiveStepFile(this))

        // Audit 10.5: the app allowlist must be enforced from the first accessibility event.
        // Installing is instant (lazy snapshot); the disk read is warmed off the main thread.
        com.airi.assistant.accessibility.security.AppAllowlistStore.install(this).let { store ->
            Thread({ runCatching { store.warm() } }, "airi-app-allowlist").start()
        }
        com.airi.assistant.execution.cloud.LocalEndpointPolicy.loadUserCleartextOptIn(this)

        // Audit 8.1: surface disk I/O on the main thread (e.g. Room writes under runBlocking)
        // in debug builds. Log-only: it never crashes and costs nothing in release.
        if (com.airi.assistant.BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .penaltyLog()
                    .build()
            )
        }

        // Keep resource alerts alive when the settings screen is not open.
        ResourceMonitorWorker.schedule(applicationContext)

        LoggingService.info(TAG, "━━━ AIRI Starting ━━━")

        try {
            ServiceLocator.context = applicationContext
            LoggingService.info(TAG, " ServiceLocator initialized")
            // P3 Broker: App Check (Play Integrity) must be installed before any Broker call.
            com.airi.assistant.connector.oauth.broker.FirebaseBrokerCredentials.installAppCheck()

            // Audit 4.5: detect a previous native (llama.cpp) crash before anything auto-loads a model.
            NativeInferenceGuard.onProcessStart(File(filesDir, "runtime"))?.let { crash ->
                LoggingService.warn(
                    TAG,
                    "Previous run died in native inference phase=${crash.phase} consecutive=${crash.consecutive}",
                )
            }

            // Secret providers must never observe the process before the
            // Keystore-backed broker is ready. This is synchronous by design:
            // a cold-start race must fail closed, not enter the broker's test
            // in-memory default and persist a credential in the wrong store.
            ServiceLocator.secretVault
            LoggingService.info(TAG, " SecretVault initialized")

            // Agent lifecycle feature flags. Attached before any producer reads one; a failure leaves
            // the in-memory store, i.e. every flag at its documented default.
            runCatching {
                com.airi.assistant.core.AgentFeatureFlags.attach(
                    com.airi.assistant.core.SharedPreferencesAgentFeatureFlagStore(applicationContext),
                )
            }

            // Durable agent-log traces and per-message execution traces (file-backed,
            // loaded lazily off the main thread; failures never affect startup).
            runCatching {
                val taskHistory = com.airi.assistant.ui.activity.TaskHistory
                taskHistory.attach(File(filesDir, "task_history.json"))
                com.airi.assistant.ai.agent.trace.AgentTraceManager.instance.let { log ->
                    log.onPurge = { executionIds, matches ->
                        com.airi.assistant.core.LiveStepStore.remove(taskHistory.purge(executionIds, matches))
                    }
                    log.onWipe = { taskHistory.clear() }
                    log.onLoaded = taskHistory::record
                }
                com.airi.assistant.ai.agent.trace.AgentTraceManager.instance.attachStore(
                    com.airi.assistant.ai.agent.trace.AgentTraceStore(File(filesDir, "agent_traces.json"))
                )
                com.airi.assistant.ai.agent.trace.LiveTraceBridge(
                    events = com.airi.assistant.core.ExecutionStatusBus.trace,
                    goalFor = { id ->
                        com.airi.assistant.core.ExecutionStatusBus.status.value
                            .takeIf { it.executionId == id }
                            ?.let { it.activeGoalDescription to it.sessionId }
                    },
                    manager = com.airi.assistant.ai.agent.trace.AgentTraceManager.instance,
                    turnsFor = { id -> com.airi.assistant.core.ExecutionStatusBus.modelTurns(id) },
                    turnTicks = com.airi.assistant.core.ExecutionStatusBus.modelTurnTicks,
                ).start(applicationScope)
                com.airi.assistant.data.run.AgentRunStore.init(applicationContext)
                // Canonical durable history is the only durable write path for task-scoped events.
                // AgentRunStore below is a derived read model and is fed only after this boundary.
                val taskEventRepository = com.airi.assistant.agent.durable.TaskEventRepository(
                    AiriDatabase.getDatabase(applicationContext),
                )
                val taskEventWriter = com.airi.assistant.agent.durable.TaskEventWriter(taskEventRepository)
                val taskEventProjector = com.airi.assistant.agent.durable.TaskEventProjector(taskEventRepository)
                // Reconstruct the disposable read model on every process start, then keep retrying
                // durable projection commands. Neither replay nor AgentRunDatabase backpressure
                // blocks the live AgentEventBus collector.
                applicationScope.launch {
                    taskEventProjector.rebuildAll()
                    while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                        taskEventProjector.drainPending()
                        kotlinx.coroutines.delay(30_000L)
                    }
                }
                applicationScope.launch {
                    // Lossless intake: the live SharedFlow may drop events for a slow subscriber, the durable
                    // queue does not, so a slow database write can no longer create holes in canonical history.
                    com.airi.assistant.core.AgentEventBus.durableEvents.collect { event ->
                        runCatching {
                            // Events without a task id are not canonical task history; they only feed the read model.
                            val result = event.taskId?.let { taskEventWriter.append(event) }
                            when {
                                event.taskId == null -> taskEventProjector.project(event)
                                result is com.airi.assistant.agent.durable.TaskEventWriter.WriteResult.Inserted ->
                                    applicationScope.launch {
                                        ServiceLocator.reconcileCanonicalTaskState(requireNotNull(event.taskId))
                                        taskEventProjector.projectCanonical(result.event)
                                    }
                                result is com.airi.assistant.agent.durable.TaskEventWriter.WriteResult.Duplicate ->
                                    applicationScope.launch {
                                        ServiceLocator.reconcileCanonicalTaskState(requireNotNull(event.taskId))
                                        taskEventProjector.projectCanonical(result.event)
                                    }
                                result is com.airi.assistant.agent.durable.TaskEventWriter.WriteResult.Rejected ->
                                    // Counted in TaskEventWriteMetrics; the reason has no payload so it is safe to log.
                                    LoggingService.warn(TAG, "Canonical event rejected reason=${result.reason.substringBefore(':')} type=${event.type}")
                            }
                        }.onFailure {
                            // Persistence diagnostics must remain visible without changing the run outcome.
                            LoggingService.warn(TAG, "AgentEvent persistence failed type=${event.type} cause=${it.javaClass.simpleName}")
                        }
                    }
                }
                com.airi.assistant.ui.run.AppForegroundTracker.register(this)
                com.airi.assistant.ai.agent.trace.AgentTraceManager.instance.onTraceFinalized = { trace ->
                    // Read now: the person may leave the app a moment later, and the answer is "where were
                    // they when the run ended".
                    val inForeground = com.airi.assistant.ui.run.AppForegroundTracker.isForeground
                    runCatching { com.airi.assistant.ui.activity.TaskHistory.record(listOf(trace)) }
                    applicationScope.launch {
                        runCatching { com.airi.assistant.data.run.AgentRunStore.record(trace, keep = com.airi.assistant.ai.agent.trace.AgentTraceManager.instance.maxTraces) }
                        com.airi.assistant.ui.run.AgentRunNotifier.notifyIfNeeded(applicationContext, trace, inForeground)
                    }
                }
                // Removals follow the same source: a deleted run also leaves the Room store and drops its
                // file snapshots; the full wipe (account deletion) clears both completely.
                com.airi.assistant.ai.agent.trace.AgentTraceManager.instance.onTracesRemoved = { removed, kind ->
                    applicationScope.launch {
                        val history = File(filesDir, com.airi.assistant.agent.loop.tool.AgentFileHistory.DIRECTORY_NAME)
                        val feedback = com.airi.assistant.ui.run.RunFeedbackStore.from(applicationContext)
                        when (kind) {
                            TraceRemoval.WIPE -> {
                                runCatching { com.airi.assistant.data.run.AgentRunStore.clear() }
                                com.airi.assistant.agent.loop.tool.AgentFileHistory.clear(history)
                                runCatching { feedback.clear() }
                            }
                            TraceRemoval.CLEAR_LOGS -> {
                                runCatching { com.airi.assistant.data.run.AgentRunStore.clear() }
                                runCatching { feedback.clear() }
                                com.airi.assistant.agent.loop.tool.AgentFileHistory.clear(
                                    history,
                                    keepExecutionIds = removed.filter { it.inProgress }.map { it.executionId }.filter { it.isNotBlank() }.toSet(),
                                )
                            }
                            TraceRemoval.SOME -> removed.forEach { trace ->
                                runCatching { com.airi.assistant.data.run.AgentRunStore.delete(trace.id) }
                                runCatching { feedback.remove(trace.id) }
                                if (trace.executionId.isNotBlank()) {
                                    com.airi.assistant.agent.loop.tool.AgentFileHistory.delete(history, trace.executionId)
                                }
                            }
                        }
                    }
                }
                com.airi.assistant.core.ExecutionTraceArchive.attach(File(filesDir, "execution_trace_archive.json"))
                com.airi.assistant.core.ExecutionAuditLog.attach(
                    File(filesDir, "execution_audit_log.jsonl"),
                    com.airi.assistant.core.AndroidKeystoreAuditAuthenticator(),
                )
                applicationScope.launch {
                    val verification = com.airi.assistant.core.ExecutionAuditLog.verify()
                    if (!verification.valid) {
                        LoggingService.error(
                            TAG,
                            "Execution audit integrity check failed code=${verification.failureCode ?: "corrupt_chain"}",
                        )
                    }
                }
                com.airi.assistant.core.TraceRetention.apply(com.airi.assistant.core.TraceRetention.levelFrom(applicationContext))
            }

            // ── Crash recovery — must be FIRST after ServiceLocator.context ────
            // Installs the UncaughtExceptionHandler that writes a crash timestamp
            // on process death, and logs any prior crash that the app is recovering
            // from. Must run before any subsystem that might throw on init.
            val recoveryEngine = RuntimeRecoveryEngine(applicationContext)
            recoveryEngine.init()
            LoggingService.info(TAG, " RuntimeRecoveryEngine initialized")
            applicationScope.launch {
                val oldComposerFiles = runCatching {
                    TransientAttachmentCache.pruneExpired(
                        File(cacheDir, "chat_attachments"),
                        System.currentTimeMillis(),
                    )
                }.getOrDefault(0)
                val interruptedWrites = runCatching {
                    TransientAttachmentCache.pruneStalePartFiles(
                        File(filesDir, "attachments"),
                        System.currentTimeMillis(),
                    )
                }.getOrDefault(0)
                if (oldComposerFiles + interruptedWrites > 0) {
                    LoggingService.info(TAG, "Transient attachment cache pruned files=${oldComposerFiles + interruptedWrites}")
                }
            }

            // ── Infrastructure ─────────────────────────────────────────────────
            // ── Identity Layer ─────────────────────────────────────────────────
            // ── User Profile Runtime ───────────────────────────────────────────
            // ── Privacy / Telemetry ────────────────────────────────────────────
            ServiceLocator.telemetryConsentStore
            // ── Growth & Analytics ─────────────────────────────────────────────
            // Pass consentStore so AnalyticsService gates Firebase on opt-in.
            AnalyticsService.init(this, ServiceLocator.telemetryConsentStore)
            LoggingService.info(TAG, " AnalyticsService initialized")

            
            // AnalyticsService.init() already wires the consentStore internally, but
            // installOpen() fires an event unconditionally on the first launch —
            // which would transmit data before the user has seen the consent screen.
            // Guard it here: only fire if the user has already consented (returning
            // user), or defer until OnboardingScreen grants consent (new user).
            val launchPrefs = getSharedPreferences("airi_launch_funnel", Context.MODE_PRIVATE)
            if (!launchPrefs.getBoolean("install_open_logged", false)) {
                if (ServiceLocator.telemetryConsentStore.current.analyticsEnabled) {
                    AnalyticsService.installOpen()
                    AnalyticsService.funnelStep("install_to_open")
                    launchPrefs.edit().putBoolean("install_open_logged", true).apply()
                }
                // If consent is not yet granted (fresh install), OnboardingScreen is
                // responsible for calling AnalyticsService.installOpen() after consent
                // is confirmed, then setting "install_open_logged" to true.
            }

            // Onboarding state decides the first screen, so it stays synchronous.
            OnboardingManager.init(this)
            LoggingService.info(TAG, " OnboardingManager initialized")

            ExperimentManager.init(this)
            LoggingService.info(TAG, " ExperimentManager initialized")

            // ── Crash / Runtime Reporting ──────────────────────────────────────
            ServiceLocator.crashReportStore
            ServiceLocator.crashReporter
            LoggingService.info(TAG, " CrashReporter initialized")

            // ── Firebase Crashlytics ───────────────────────────────────────────
            // Enable and enrich only after a stored, explicit crash-reporting opt-in.
            // The reporter rejects metadata and non-fatals while collection is off.
            val consentStore = ServiceLocator.telemetryConsentStore
            if (consentStore.current.crashReportingEnabled) {
                FirebaseCrashReporter.enableCollection()
                FirebaseCrashReporter.setKey("app_version", "1.0")
                FirebaseCrashReporter.setKey("exec_mode",
                    ServiceLocator.context?.let {
                        com.airi.assistant.execution.prefs.ExecModePreferences(it)
                            .effectiveMode.name
                    } ?: "UNKNOWN"
                )
            }
            LoggingService.info(TAG, " FirebaseCrashReporter configured")

            // ── : Global agent activity feed ───────────────────────────
            // Room recovery is a startup barrier, but it must not run on main. Start
            // the activity producer only after load, outbox dispatch, and interrupted
            // task recovery have completed; task admission also awaits this barrier.
            applicationScope.launch {
                val durable = runCatching { ServiceLocator.durableTaskManager }
                    .onFailure { error ->
                        LoggingService.error(TAG, " Durable task recovery barrier failed", error)
                    }
                    .getOrNull()
                val available = durable?.awaitPersistenceReady() ?: false
                if (durable != null) {
                    LoggingService.info(
                        TAG,
                        " Durable task recovery barrier complete available=$available",
                    )
                }
                GlobalAgentEventDispatcher.start()
                LoggingService.info(TAG, " GlobalAgentEventDispatcher started")
            }

            // ── : Non-critical startup — deferred to background thread ──
            // RAGRetriever, CreditMeteringEngine, ScheduledJobOrchestrator,
            // ChatSharingService, SkillManagerBackend, ReinforcementMemory, and
            // ConnectorHealthMonitor do not need to be ready before the first frame.
            // Moving them to IO reduces cold-start main-thread time by ~60–120 ms
            // on mid-range devices (each lazy init touches SharedPreferences / DB /
            // network, which are blocking I/O operations on the main thread).
            applicationScope.launch {
                mutableDeferredStartupStatus.value = DeferredStartupStatus(phase = DeferredStartupStatus.Phase.INITIALIZING)
                runDeferredStage("growth_managers") {
                    ReferralManager.init(applicationContext)
                    PaywallTriggerEngine.init(applicationContext)
                    RetentionManager.init(applicationContext)
                    RetentionManager.incrementSession()
                    RetentionManager.scheduleReEngagementReminder(applicationContext)
                    LoggingService.info(TAG, "Growth managers initialized (deferred)")
                }
                runDeferredStage("runtime_health_monitor") {
                    ServiceLocator.runtimeHealthMonitor.start()
                    LoggingService.info(TAG, "RuntimeHealthMonitor started (deferred)")
                }
                runDeferredStage("subagent_system") {
                    ServiceLocator.initSubAgentSystem()
                    LoggingService.info(TAG, "SubAgentSystem initialized (deferred)")
                }
                runDeferredStage("permission_governance") {
                    ServiceLocator.permissionGovernanceLayer
                    LoggingService.info(TAG, "PermissionGovernanceLayer ready (deferred)")
                }
                runDeferredStage("remote_model_registry") {
                    RemoteModelRegistry.init(applicationContext)
                    LoggingService.info(TAG, "RemoteModelRegistry initialized (deferred)")
                }
                runDeferredStage("core_infrastructure") {
                    ServiceLocator.networkService
                    ServiceLocator.executionHistoryStore
                    ServiceLocator.subscriptionManager
                    AiriDatabase.getDatabase(applicationContext)
                    ServiceLocator.sessionManager
                    ServiceLocator.userProfileRepository
                    ServiceLocator.privacyTelemetryReporter
                    LoggingService.info(TAG, "Deferred infrastructure initialized")
                }
                runDeferredStage("rag") {
                    ServiceLocator.ragRetriever
                    LoggingService.info(TAG, " RAGRetriever initialized (deferred)")
                }
                runDeferredStage("credit_metering") {
                    ServiceLocator.creditMeteringEngine
                    LoggingService.info(TAG, " CreditMeteringEngine initialized (deferred)")
                }
                runDeferredStage("scheduled_jobs") {
                    ServiceLocator.scheduledJobOrchestrator
                    LoggingService.info(TAG, " ScheduledJobOrchestrator initialized (deferred)")
                }
                runDeferredStage("chat_sharing") {
                    ServiceLocator.chatSharingService
                    LoggingService.info(TAG, " ChatSharingService initialized (deferred)")
                }
                runDeferredStage("skill_manager") {
                    ServiceLocator.skillManagerBackend
                    LoggingService.info(TAG, " SkillManagerBackend initialized (deferred)")
                }
                runDeferredStage("reinforcement_memory") {
                    ReinforcementMemory.init(applicationContext)
                    LoggingService.info(TAG, " ReinforcementMemory loaded (deferred)")
                }
                runDeferredStage("connector_health") {
                    // Connector health monitor fires background ping loop — I/O bound
                    ServiceLocator.connectorHealthMonitor
                    LoggingService.info(TAG, " ConnectorHealthMonitor started (deferred)")
                }
                runDeferredStage("approval_recovery") {
                    val recoveredContinuations = ServiceLocator.approvalContinuationRuntime
                        .resumeApprovedAfterRecovery()
                    if (recoveredContinuations.isNotEmpty()) {
                        LoggingService.info(TAG, "Recovered ${recoveredContinuations.size} approved connector continuation(s)")
                    }
                    val recoveredProjectFileEdits = ServiceLocator.projectFileEditRuntime
                        .resumeApprovedAfterRecovery()
                    if (recoveredProjectFileEdits.isNotEmpty()) {
                        LoggingService.info(TAG, "Recovered ${recoveredProjectFileEdits.size} approved project-file continuation(s)")
                    }
                    val recoveredCalendarCreates = ServiceLocator.calendarCreateRuntime
                        .resumeApprovedAfterRecovery()
                    if (recoveredCalendarCreates.isNotEmpty()) {
                        LoggingService.info(TAG, "Recovered ${recoveredCalendarCreates.size} approved calendar continuation(s)")
                    }
                    val recoveredDeviceActions = ServiceLocator.deviceApprovalContinuationRuntime
                        .resumeApprovedAfterRecovery()
                    if (recoveredDeviceActions.isNotEmpty()) {
                        val completed = recoveredDeviceActions.count { it.reconciled }
                        LoggingService.info(
                            TAG,
                            "Device approval recovery checked=${recoveredDeviceActions.size} completed=$completed deferred_or_failed=${recoveredDeviceActions.size - completed}",
                        )
                    }
                    val recoveredExternalContent = ServiceLocator.externalContentApprovalContinuationRuntime
                        .resumeApprovedAfterRecovery()
                    if (recoveredExternalContent.isNotEmpty()) {
                        LoggingService.info(TAG, "Recovered ${recoveredExternalContent.size} approved external-content continuation(s)")
                    }
                }
                runDeferredStage("cloud_sync") {
                    // Cloud sync is user-preference-gated and network I/O
                    val prefs = ServiceLocator.userProfileRepository.current
                    if (prefs.cloudSyncEnabled) {
                        CloudSyncWorker.enqueue(applicationContext)
                        LoggingService.info(TAG, " CloudSyncWorker enqueued (deferred)")
                    }
                }
                synchronized(startupStatusLock) {
                    val current = mutableDeferredStartupStatus.value
                    mutableDeferredStartupStatus.value = current.copy(
                        phase = if (current.failedStages.isEmpty()) DeferredStartupStatus.Phase.READY
                        else DeferredStartupStatus.Phase.DEGRADED,
                    )
                }
            }

            // ── Session analytics ──────────────────────────────────────────────
            AnalyticsService.appOpen()
            AnalyticsService.sessionStart()

            // ── Play Integrity warm-up (async — non-blocking startup) ──────────
            // Fires a background integrity token request so that the first
            // high-trust action (cloud call, subscription purchase) already has
            // a cached verdict available without blocking the user.
            applicationScope.launchGuarded(
                monitor = ServiceLocator.runtimeHealthMonitor,
                crashReporter = ServiceLocator.crashReporter,
                component = "AIRIApplication.integrity_warmup",
            ) {
                PlayIntegrityVerifier.warmUp(applicationContext)
            }

            // AP-36: Battery-low receiver — invalidates hardware profile cache
            // and emits a LowMemoryPressure event when battery drops below ~20%.
            registerBatteryReceiver()

            LoggingService.info(TAG, "━━━ AIRI Ready ━━━")

        } catch (e: Exception) {
            LoggingService.error(TAG, "Initialization error: ${e.message}", e)
            throw e
        }
    }

    /**
     * Called by Android when the system is running low on memory.
     *
     * At [ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL] or higher we emit
     * a [AppEvent.LowMemoryPressure] so that [ChatViewModel] (which owns
     * [LlamaManager]) can unload the native model and free JNI heap.
     *
     * We do NOT call LlamaManager directly from here because the ViewModel
     * owns the manager instance and is the only safe controller of its
     * lifecycle. The EventBus bridge keeps Application ↔ ViewModel decoupled.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val decision = MemoryPressurePolicy.classify(level) ?: return
        val severity = decision.severity.name

        LoggingService.warn(TAG, "onTrimMemory level=$level severity=$severity")
        com.airi.assistant.domain.event.EventBus.emitSync(
            com.airi.assistant.domain.event.AppEvent.LowMemoryPressure(level = level, severity = severity)
        )
        if (decision.shouldPruneStaleWorkspaces) {
            // Evict stale graph workspaces — these hold in-memory file trees and
            // snapshot logs from completed or abandoned executeGraph() runs.
            com.airi.assistant.agent.workspace.WorkspaceRegistry.pruneStale()
        }
        // Do not evict composer attachments here: the live draft state may still
        // reference them when the user returns. Expired cache entries and stale
        // partial writes are pruned at process startup instead.
        // Update health monitor so Diagnostics screen reflects the memory event
        runCatching { ServiceLocator.runtimeHealthMonitor }.getOrNull()
            ?.recordMemoryPressure(level)
    }

    // ── AP-36: Battery low receiver ───────────────────────────────────────────

    /**
     * Registered at startup to receive ACTION_BATTERY_LOW (system threshold,
     * typically 15–20 %). On receipt:
     *   1. Invalidates the cached HardwareProfile so the next [profile()] call
     *      reads fresh battery/power-save state.
     *   2. Emits a LowMemoryPressure event so the runtime router can down-tier
     *      model selection and avoid heavy operations under power constraint.
     */
    private val batteryLowReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_BATTERY_LOW) return
            LoggingService.warn(TAG, "BATTERY_LOW_RECEIVED action=invalidate_hardware_profile")
            // Invalidate the hardware profiler cache so the next call reflects
            // current battery/power-save state.
            runCatching { ServiceLocator.hardwareProfiler }.getOrNull()
                ?.invalidateCache()
            com.airi.assistant.domain.event.EventBus.emitSync(
                com.airi.assistant.domain.event.AppEvent.LowMemoryPressure(
                    level    = ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                    severity = "BATTERY_LOW"
                )
            )
        }
    }

    private fun registerBatteryReceiver() {
        runCatching {
            registerReceiver(batteryLowReceiver, IntentFilter(Intent.ACTION_BATTERY_LOW))
            LoggingService.info(TAG, "BATTERY_LOW_RECEIVER_REGISTERED")
        }.onFailure { e ->
            LoggingService.warn(TAG, "BATTERY_LOW_RECEIVER_REGISTRATION_FAILURE causeType=${e::class.simpleName}")
        }
    }
}
