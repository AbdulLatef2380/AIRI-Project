package com.airi.assistant.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.airi.assistant.R
import com.airi.assistant.agent.browser.BrowserUserTakeoverCoordinator
import com.airi.assistant.analytics.AnalyticsService
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.domain.auth.AuthService
import com.airi.assistant.domain.experiment.ExperimentManager
import com.airi.assistant.domain.growth.OnboardingManager
import com.airi.assistant.domain.growth.ReferralManager
import com.airi.assistant.domain.release.ReleaseScopePolicy
import androidx.compose.foundation.background
import com.airi.assistant.ui.components.AiriBottomNavBar
import com.airi.assistant.ui.components.AiriNavTab
import com.airi.assistant.ui.screens.AIModelsSettingsScreen
import com.airi.assistant.ui.screens.AboutScreen
import com.airi.assistant.ui.screens.AgentControlScreen
import com.airi.assistant.ui.screens.AgentLogsScreen
import com.airi.assistant.ui.screens.AgentTasksScreen
import com.airi.assistant.ui.screens.DebugPanelScreen
import com.airi.assistant.ui.screens.ExecDiagnosticsScreen
import com.airi.assistant.ui.screens.FeatureFreezeUnavailableScreen
import com.airi.assistant.ui.debug.DebugScreen
import com.airi.assistant.ui.screens.AgentTraceDetailScreen
import com.airi.assistant.ui.screens.ChatScreen
import com.airi.assistant.ui.screens.CustomizationSettingsScreen
import com.airi.assistant.ui.screens.GeneralSettingsScreen
import com.airi.assistant.ui.screens.HistoryScreen
import com.airi.assistant.ui.screens.LibraryScreen
import com.airi.assistant.ui.screens.ConnectorsScreen
import com.airi.assistant.ui.screens.IntegrationsScreen
import com.airi.assistant.ui.screens.ModelLibraryScreen
import com.airi.assistant.ui.screens.LoginScreen
import com.airi.assistant.ui.screens.MemoryScreen
import com.airi.assistant.ui.screens.ModelPerformanceScreen
import com.airi.assistant.ui.screens.ModelSettingsScreen
import com.airi.assistant.ui.screens.ObservabilityScreen
import com.airi.assistant.ui.screens.PerformanceScreen
import com.airi.assistant.ui.screens.OnboardingScreen
import com.airi.assistant.ui.screens.PaywallScreen
import com.airi.assistant.ui.screens.PrivacyDataSettingsScreen
import com.airi.assistant.ui.screens.ProfileScreen
import com.airi.assistant.ui.screens.ReportProblemScreen
import com.airi.assistant.ui.screens.ReferralScreen
import com.airi.assistant.ui.screens.SettingsScreen
import com.airi.assistant.ui.screens.SkillBuilderScreen
import com.airi.assistant.ui.screens.SkillCreationWizardScreen
import com.airi.assistant.ui.screens.SkillManagerScreen
import com.airi.assistant.ui.screens.SkillDetailsScreen
import com.airi.assistant.ui.screens.ConnectorDetailsScreen
import com.airi.assistant.ui.screens.AppInfoScreen
import com.airi.assistant.ui.screens.CreditsScreen
import com.airi.assistant.ui.screens.FreePlanScreen
import com.airi.assistant.ui.screens.ProPlanScreen
import com.airi.assistant.ui.screens.NotificationsScreen
import com.airi.assistant.ui.screens.SecurityScreen
import com.airi.assistant.ui.screens.PermissionsScreen
import com.airi.assistant.ui.screens.ArtifactPreviewScreen
import com.airi.assistant.ui.screens.UpdateScreen
import com.airi.assistant.ui.screens.VoicePersonalizationScreen
import com.airi.assistant.ui.screens.VoiceHealthScreen
import com.airi.assistant.ui.screens.WelcomeScreen
import com.airi.assistant.ui.screens.WorkspaceScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.airi.assistant.ui.screens.PlanningDashboardScreen
import com.airi.assistant.ui.screens.GitRepositoryScreen
import com.airi.assistant.ui.screens.SecurityScannerScreen
import com.airi.assistant.ui.screens.SecretManagerScreen
import com.airi.assistant.ui.screens.ResourceSettingsScreen
import com.airi.assistant.ui.screens.PromptBuilderScreen
import com.airi.assistant.ui.plan.AgentPlanViewModel
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.viewmodel.AgentViewModel
import com.airi.assistant.ui.viewmodel.ChatViewModel

object AiriRoute {
    const val ONBOARDING         = "screen_onboarding"
    // : WELCOME route removed — was registered but had no callers
    const val LOGIN              = "screen_login"
    const val CHAT               = "screen_chat"
    const val HISTORY            = "screen_history"
    const val MODELS             = "screen_models"
    const val SETTINGS           = "screen_settings"
    const val MEMORY             = "screen_memory"
    const val INTEGRATIONS       = "screen_integrations"
    const val INTEGRATIONS_WITH_CONNECTOR = "screen_integrations?connectorId={connectorId}"
    const val CONNECTORS         = "screen_connectors"
    const val CONNECTOR_DETAILS  = "screen_connector_details"
    const val PROMPT_BUILDER     = "screen_prompt_builder"
    const val PROFILE            = "screen_profile"
    const val AGENT_CONTROL      = "screen_agent_control"
    const val AGENT_LOGS         = "screen_agent_logs"
    const val AGENT_TRACE_DETAIL = "screen_agent_trace_detail"
    const val AGENT_RUN          = "screen_agent_run/{runId}"
    fun agentRun(runId: String) = "screen_agent_run/${android.net.Uri.encode(runId)}"
    const val OBSERVABILITY      = "screen_observability"
    const val PAYWALL            = "screen_paywall"
    const val REFERRALS          = "screen_referrals"
    const val SKILL_MANAGER      = "screen_skill_manager"
    const val SKILL_DETAILS      = "screen_skill_details"
    const val SKILL_BUILDER      = "screen_skill_builder"
    const val APP_INFO           = "screen_app_info"    // : was unreachable
    const val PERFORMANCE        = "screen_performance"
    const val MODEL_PERFORMANCE  = "screen_model_performance"
    const val DEBUG_PANEL        = "screen_debug_panel"
    const val DEBUG_SCREEN       = "screen_debug_runtime"
    const val EXEC_DIAGNOSTICS   = "screen_exec_diagnostics"
    const val SANDBOX_WORKSPACE  = "screen_sandbox_workspace"
    const val WORKSPACE          = "screen_workspace"
    const val TERMINAL           = "screen_terminal"
    const val DEVELOPER_CENTER   = "screen_developer_center"
    const val VOICE_SETTINGS          = "screen_voice_settings"
    const val SETTINGS_GENERAL       = "screen_settings_general"
    const val SETTINGS_AI_MODELS     = "screen_settings_ai_models"
    const val SETTINGS_CUSTOMIZATION = "screen_settings_customization"
    const val SETTINGS_PRIVACY       = "screen_settings_privacy"
    const val SETTINGS_APP_ACCESS    = "screen_settings_app_access"
    const val SETTINGS_RESOURCES     = "screen_settings_resources"
    const val SETTINGS_ABOUT         = "screen_settings_about"
    const val AGENT_TASKS            = "screen_agent_tasks"
    const val MODEL_LIBRARY          = "screen_model_library"
    const val CREDITS                = "screen_credits"
    const val FREE_PLAN             = "screen_free_plan"
    const val PRO_PLAN              = "screen_pro_plan"
    const val NOTIFICATIONS_SCREEN   = "screen_notifications"
    const val SECURITY_SCREEN        = "screen_security"
    const val PERMISSIONS_SCREEN     = "screen_permissions"
    const val UPDATE_SCREEN          = "screen_update"
    const val VOICE_PERSONALIZATION  = "screen_voice_personalization"
    const val VOICE_HEALTH           = "screen_voice_health"
    const val LIBRARY                = "screen_library"
    const val COMPUTER_USE           = "screen_computer_use"

    // ──  routes ────────────────────────────────────────────────────────
    const val ZAPIER_IFTTT           = "screen_zapier_ifttt"
    const val STRIPE_PAYMENT         = "screen_stripe_payment"
    const val BILLING_HISTORY        = "screen_billing_history"
    const val MARKETPLACE            = "screen_marketplace"
    const val COMMUNITY_SKILLS       = "screen_community_skills"
    const val SKILL_CREATION_WIZARD  = "screen_skill_creation_wizard"

    // ── , Artifact preview route ───────────────────────────────
    const val ARTIFACT_PREVIEW       = "screen_artifact_preview"

    /** Build the artifact preview route using only an internal artifact identifier. */
    fun artifactPreview(artifactId: String): String = "$ARTIFACT_PREVIEW/${Uri.encode(artifactId)}"

    fun skillBuilder(skillId: String = "new") = "$SKILL_BUILDER/${Uri.encode(skillId)}"
    fun skillDetails(skillId: String): String = "$SKILL_DETAILS/${Uri.encode(skillId)}"
    fun connectorDetails(connectorId: String): String = "$CONNECTOR_DETAILS/${Uri.encode(connectorId)}"
    fun connectorAuthorization(connectorId: String): String =
        INTEGRATIONS_WITH_CONNECTOR.replace("{connectorId}", Uri.encode(connectorId))

    const val WELCOME              = "screen_welcome"
    const val PLANNING_DASHBOARD   = "screen_planning_dashboard"
    const val GIT_REPOSITORY       = "screen_git_repository"
    const val SECURITY_SCANNER     = "screen_security_scanner"
    const val SECRET_MANAGER       = "screen_secret_manager"
    const val REPORT_PROBLEM       = "screen_report_problem"
}

// Routes where the bottom nav bar should appear
private val bottomNavRoutes = setOf(
    AiriRoute.CHAT,
    AiriRoute.SETTINGS,
    AiriRoute.SKILL_MANAGER,
    AiriRoute.AGENT_TASKS,
    AiriRoute.HISTORY,
    AiriRoute.LIBRARY
)

@Composable
fun AiriApp() {
    val navController                = rememberNavController()
    val context                      = LocalContext.current
    val authService: AuthService     = remember { ServiceLocator.authService }
    val chatViewModel: ChatViewModel = viewModel()
    val agentViewModel: AgentViewModel = viewModel()
    val planViewModel: AgentPlanViewModel = viewModel()
    val browserHandoff by BrowserUserTakeoverCoordinator.pending.collectAsStateWithLifecycle()
    var browserHandoffUnavailable by remember { mutableStateOf(false) }
    // Prompt Builder handoff is consumed only after the Chat destination is composed.
    // This avoids dispatching a generation while Navigation is still switching screens.
    var pendingChatRequest by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(authService.currentUserId) {
        ServiceLocator.userProfileRepository.activateAccount(authService.currentUserId)
        com.airi.assistant.profile.GenerationSettingsMigration.run(
            context = context.applicationContext,
            repository = ServiceLocator.userProfileRepository,
            accountId = authService.currentUserId,
        )
    }

    // Part 5 §1: airi://agent/run/{id}. A run that no longer exists falls back to the run list.
    val pendingRunId by com.airi.assistant.ui.run.AgentRunDeepLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingRunId) {
        val id = pendingRunId ?: return@LaunchedEffect
        val target = agentViewModel.traces.value.firstOrNull { it.id == id || it.traceId == id }
        if (target != null) {
            navController.navigate(AiriRoute.agentRun(target.id)) { launchSingleTop = true }
        } else {
            navController.navigate(AiriRoute.AGENT_LOGS) { launchSingleTop = true }
        }
        com.airi.assistant.ui.run.AgentRunDeepLink.consume(id)
    }

    val pendingTaskResult by com.airi.assistant.ui.run.TaskResultDeepLink.pending.collectAsStateWithLifecycle()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    // On a cold start the graph is not set yet, so wait for the first destination.
    val navReady = navBackStackEntry != null
    LaunchedEffect(pendingTaskResult, navReady) {
        // The tasks screen reads and consumes the id.
        if (navReady && pendingTaskResult != null) {
            navController.navigate(AiriRoute.AGENT_TASKS) { launchSingleTop = true }
        }
    }
    val currentRoute = navBackStackEntry?.destination?.route

    // Chat is "active" (has messages) — bottom nav hides during active conversation
    var chatIsActive by remember { mutableStateOf(false) }
    var bottomNavRevealed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(currentRoute) {
        bottomNavRevealed = currentRoute != AiriRoute.CHAT
    }
    val openConnectors by com.airi.assistant.core.SharedTextInbox.openConnectors.collectAsStateWithLifecycle()
    LaunchedEffect(openConnectors, currentRoute) {
        if (openConnectors && currentRoute != null) {
            com.airi.assistant.core.SharedTextInbox.openConnectors.value = false
            navController.navigate(AiriRoute.CONNECTORS) { launchSingleTop = true }
        }
    }
    val sharedDraft by com.airi.assistant.core.SharedTextInbox.pending.collectAsStateWithLifecycle()
    LaunchedEffect(sharedDraft) {
        if (sharedDraft != null && currentRoute != null && currentRoute != AiriRoute.CHAT) {
            navController.navigate(AiriRoute.CHAT) {
                popUpTo(AiriRoute.CHAT) { inclusive = false }
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(pendingChatRequest, currentRoute) {
        if (currentRoute != AiriRoute.CHAT) return@LaunchedEffect
        val request = pendingChatRequest?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        pendingChatRequest = null
        chatViewModel.sendMessage(request)
    }
    val showBottomNav = currentRoute in bottomNavRoutes &&
        (currentRoute != AiriRoute.CHAT || bottomNavRevealed)

    // Check if the user has any usable API key configured
    // Note: local model presence is checked via SecureApiKeyStore since
    // modelController lives inside ChatViewModel, not ServiceLocator.
    fun hasAnyModel(): Boolean = runCatching {
        val keyStore = ServiceLocator.secureApiKeyStore
        com.airi.assistant.execution.CloudProvider.values().any { keyStore.hasKey(it) }
    }.getOrDefault(false)

    fun hasAnyApiKey(): Boolean = runCatching {
        val keyStore = com.airi.assistant.execution.security.SecureApiKeyStore(context)
        com.airi.assistant.execution.CloudProvider.values().any { keyStore.getKey(it) != null }
    }.getOrDefault(false)

    val startDest = when {
        !OnboardingManager.isCompleted()      -> AiriRoute.ONBOARDING
        !authService.isSignedIn()             -> AiriRoute.LOGIN
        // Route signed-in users with no model and no API key to Welcome setup screen
        !hasAnyModel() && !hasAnyApiKey()     -> AiriRoute.WELCOME
        else                                  -> AiriRoute.CHAT
    }

    // Map current route to selected nav tab
    fun navigateAfterAuthentication() {
        val destination = if (!hasAnyModel() && !hasAnyApiKey()) {
            AiriRoute.WELCOME
        } else {
            AiriRoute.CHAT
        }
        navController.navigate(destination) {
            popUpTo(AiriRoute.LOGIN) { inclusive = true }
            launchSingleTop = true
        }
    }

    val selectedTab = when (currentRoute) {
        AiriRoute.SKILL_MANAGER -> AiriNavTab.SKILLS
        AiriRoute.AGENT_TASKS   -> AiriNavTab.SCHEDULE
        AiriRoute.LIBRARY       -> AiriNavTab.LIBRARY
        AiriRoute.SETTINGS      -> AiriNavTab.SETTINGS
        AiriRoute.HISTORY       -> AiriNavTab.CHAT
        else                    -> AiriNavTab.NEW   // CHAT and others
    }

    AiriTheme {
        // New users see this when they add a cloud key. This covers keys saved before that.
        val termsContext = androidx.compose.ui.platform.LocalContext.current
        val cloudConsent = remember { com.airi.assistant.execution.prefs.AttachmentCloudConsentPreferences(termsContext) }
        var showCloudTerms by remember {
            mutableStateOf(
                !cloudConsent.termsAccepted() && runCatching {
                    com.airi.assistant.core.ServiceLocator.secureApiKeyStore.keyPresenceMap()
                        .any { (provider, present) -> present && provider != com.airi.assistant.execution.CloudProvider.BRAVE }
                }.getOrDefault(false)
            )
        }
        if (showCloudTerms && currentRoute == AiriRoute.CHAT) {
            com.airi.assistant.ui.components.CloudNoticeDialog(
                onAccept = {
                    cloudConsent.acceptTerms()
                    showCloudTerms = false
                },
                onDismiss = { showCloudTerms = false },
            )
        }
        Scaffold(
            containerColor = AiriTheme.background,
            bottomBar = {
                AiriBottomNavBar(
                    selectedTab = selectedTab,
                    visible     = showBottomNav,
                    onTabSelected = { tab ->
                        when (tab) {
                            AiriNavTab.SKILLS   -> navController.navigate(AiriRoute.SKILL_MANAGER) { launchSingleTop = true; restoreState = true }
                            AiriNavTab.SCHEDULE -> navController.navigate(AiriRoute.AGENT_TASKS)   { launchSingleTop = true; restoreState = true }
                            AiriNavTab.LIBRARY  -> navController.navigate(AiriRoute.LIBRARY)       { launchSingleTop = true; restoreState = true }
                            AiriNavTab.SETTINGS -> navController.navigate(AiriRoute.SETTINGS)      { launchSingleTop = true; restoreState = true }
                            AiriNavTab.CHAT     -> navController.navigate(AiriRoute.HISTORY)       { launchSingleTop = true; restoreState = true }
                            AiriNavTab.NEW      -> {
                                chatViewModel.clearMessages()
                                chatIsActive = false
                                navController.navigate(AiriRoute.CHAT) { launchSingleTop = true }
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AiriTheme.background)
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
            ) {
                NavHost(navController = navController, startDestination = startDest) {

                    composable(AiriRoute.ONBOARDING) {
                        OnboardingScreen(
                            onComplete = {
                                navController.navigate(AiriRoute.LOGIN) {
                                    popUpTo(AiriRoute.ONBOARDING) { inclusive = true }
                                    launchSingleTop = true
                                }
                            },
                            onSkip = {
                                OnboardingManager.skip()  // P0-8: persist skip so onboarding never repeats (also logs analytics)
                                navController.navigate(AiriRoute.LOGIN) {
                                    popUpTo(AiriRoute.ONBOARDING) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    // WELCOME screen — first-time setup for users with no model/key
                    composable(AiriRoute.WELCOME) {
                        WelcomeScreen(
                            onSetupModel = {
                                navController.navigate(AiriRoute.MODELS) {
                                    launchSingleTop = true
                                }
                            },
                            onEnterApiKey = {
                                navController.navigate(AiriRoute.SETTINGS_AI_MODELS) {
                                    launchSingleTop = true
                                }
                            },
                            onContinueAnyway = {
                                navController.navigate(AiriRoute.CHAT) {
                                    popUpTo(AiriRoute.WELCOME) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(AiriRoute.LOGIN) {
                        LoginScreen(
                            authService = authService,
                            onSignIn = { email, password, onResult ->
                                authService.signIn(email, password) { error ->
                                    if (error == null) {
                                        AnalyticsService.login("email")
                                        AnalyticsService.funnelStep("open_to_login")
                                        ReferralManager.completePendingReferral(authService.currentUser()?.uid)
                                        ReferralManager.grantFirstLaunchBonus()  // 
                                        ServiceLocator.context?.let { appContext ->
                                            ExperimentManager.init(
                                                appContext,
                                                authService.currentUser()?.uid ?: "anonymous"
                                            )
                                        }
                                        navigateAfterAuthentication()
                                    }
                                    onResult(error)
                                }
                            },
                            onCreateAccount = { email, password, onResult ->
                                authService.createAccount(email, password) { error ->
                                    if (error == null) {
                                        AnalyticsService.signup("email")
                                        AnalyticsService.funnelStep("open_to_signup")
                                        ReferralManager.completePendingReferral(authService.currentUser()?.uid)
                                        ReferralManager.grantFirstLaunchBonus()  // 
                                        ServiceLocator.context?.let { appContext ->
                                            ExperimentManager.init(
                                                appContext,
                                                authService.currentUser()?.uid ?: "anonymous"
                                            )
                                        }
                                        navigateAfterAuthentication()
                                    }
                                    onResult(error)
                                }
                            },
                            onGoogleLoginSuccess = {
                                AnalyticsService.login("google")
                                AnalyticsService.funnelStep("open_to_login")
                                ReferralManager.completePendingReferral(authService.currentUser()?.uid)
                                ReferralManager.grantFirstLaunchBonus()  // 
                                navigateAfterAuthentication()
                            }
                        )
                    }

                    composable(AiriRoute.CHAT) {
                        PromptBuilderHandoffEffect(
                            pendingRequest = pendingChatRequest,
                            onConsumed = { pendingChatRequest = null },
                            sendMessage = chatViewModel::sendMessage,
                            onRejected = { request ->
                                chatViewModel.onInputTextChange(request)
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.prompt_builder_send_failed),
                                    Toast.LENGTH_LONG,
                                ).show()
                            },
                        )
                        ChatScreen(
                            viewModel = chatViewModel,
                            onChatActiveChanged = { active -> chatIsActive = active },
                            bottomNavVisible = bottomNavRevealed,
                            onBottomNavToggle = { bottomNavRevealed = !bottomNavRevealed },
                            onNavigate = { route ->
                                navController.navigate(route) { launchSingleTop = true }
                            },
                            onLogout = {
                                ServiceLocator.userProfileRepository.resetIdentity()
                                authService.signOut()
                                chatViewModel.clearMessages()
                                chatIsActive = false
                                navController.navigate(AiriRoute.LOGIN) {
                                    popUpTo(AiriRoute.CHAT) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(AiriRoute.MODELS) {
                        ModelSettingsScreen(
                            viewModel = chatViewModel,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AiriRoute.HISTORY) {
                        HistoryScreen(
                            viewModel = chatViewModel,
                            onBack = { navController.popBackStack() },
                            onSessionSelected = {
                                navController.navigate(AiriRoute.CHAT) { launchSingleTop = true }
                            }
                        )
                    }

                    composable(AiriRoute.VOICE_SETTINGS) {
                        com.airi.assistant.ui.screens.VoiceSettingsScreen(
                            onBack = { navController.popBackStack() },
                            onNavigateToPersonalization = {
                                navController.navigate(AiriRoute.VOICE_PERSONALIZATION) { launchSingleTop = true }
                            },
                            onNavigateToHealth = {
                                navController.navigate(AiriRoute.VOICE_HEALTH) { launchSingleTop = true }
                            }
                        )
                    }

                    composable(AiriRoute.VOICE_PERSONALIZATION) {
                        VoicePersonalizationScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.VOICE_HEALTH) {
                        VoiceHealthScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.REPORT_PROBLEM) {
                        ReportProblemScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.CREDITS) {
                        CreditsScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.FREE_PLAN) {
                        FreePlanScreen(
                            onBack = { navController.popBackStack() },
                            onOpenPro = { navController.navigate(AiriRoute.PRO_PLAN) { launchSingleTop = true } }
                        )
                    }

                    composable(AiriRoute.PRO_PLAN) {
                        ProPlanScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.NOTIFICATIONS_SCREEN) {
                        NotificationsScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.SECURITY_SCREEN) {
                        SecurityScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.PERMISSIONS_SCREEN) {
                        PermissionsScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.UPDATE_SCREEN) {
                        UpdateScreen(onBack = { navController.popBackStack() })
                    }

                    // ── External automation integrations ───────────────────
                    composable(AiriRoute.ZAPIER_IFTTT) {
                        if (ReleaseScopePolicy.externalAutomationIntegrationsEnabled) {
                            val zapier = com.airi.assistant.core.ServiceLocator.zapierConnector
                            val ifttt = com.airi.assistant.core.ServiceLocator.iftttConnector
                            com.airi.assistant.ui.screens.ZapierIftttScreen(
                                zapierConnector = zapier,
                                iftttConnector = ifttt,
                                onBack = { navController.popBackStack() }
                            )
                        } else {
                            FeatureFreezeUnavailableScreen(
                                onBack = { navController.popBackStack() },
                                titleRes = R.string.external_automation_unavailable_title,
                                messageRes = R.string.external_automation_unavailable_message
                            )
                        }
                    }

                    composable(AiriRoute.STRIPE_PAYMENT) {
                        if (ReleaseScopePolicy.commercialSurfacesEnabled) {
                            com.airi.assistant.ui.screens.StripePaymentScreen(
                                stripeManager       = com.airi.assistant.core.ServiceLocator.stripeManager,
                                subscriptionManager = com.airi.assistant.core.ServiceLocator.subscriptionManager,
                                onBack              = { navController.popBackStack() }
                            )
                        } else {
                            FeatureFreezeUnavailableScreen(onBack = { navController.popBackStack() })
                        }
                    }

                    composable(AiriRoute.BILLING_HISTORY) {
                        if (ReleaseScopePolicy.commercialSurfacesEnabled) {
                            com.airi.assistant.ui.screens.BillingHistoryScreen(
                                billingHistoryStore = com.airi.assistant.core.ServiceLocator.billingHistoryStore,
                                onBack              = { navController.popBackStack() }
                            )
                        } else {
                            FeatureFreezeUnavailableScreen(onBack = { navController.popBackStack() })
                        }
                    }

                    composable(AiriRoute.MARKETPLACE) {
                        if (ReleaseScopePolicy.commercialSurfacesEnabled) {
                            com.airi.assistant.ui.screens.MarketplaceScreen(
                                repository         = com.airi.assistant.core.ServiceLocator.marketplaceRepository,
                                onBack             = { navController.popBackStack() },
                                onNavigateToWizard = { navController.navigate(AiriRoute.SKILL_CREATION_WIZARD) }
                            )
                        } else {
                            FeatureFreezeUnavailableScreen(onBack = { navController.popBackStack() })
                        }
                    }

                    composable(AiriRoute.COMMUNITY_SKILLS) {
                        if (ReleaseScopePolicy.commercialSurfacesEnabled) {
                            com.airi.assistant.ui.screens.CommunitySkillsScreen(
                                hub    = com.airi.assistant.core.ServiceLocator.communitySkillHub,
                                onBack = { navController.popBackStack() }
                            )
                        } else {
                            FeatureFreezeUnavailableScreen(onBack = { navController.popBackStack() })
                        }
                    }

                    composable(AiriRoute.SETTINGS) {
                        SettingsScreen(
                            viewModel = chatViewModel,
                            onBack = { navController.popBackStack() },
                            onNavigate = { route ->
                                navController.navigate(route) { launchSingleTop = true }
                            },
                            onLogout = {
                                ServiceLocator.userProfileRepository.resetIdentity()
                                authService.signOut()
                                chatViewModel.clearMessages()
                                chatIsActive = false
                                navController.navigate(AiriRoute.LOGIN) {
                                    popUpTo(AiriRoute.CHAT) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(AiriRoute.SETTINGS_GENERAL) {
                        GeneralSettingsScreen(
                            onBack = { navController.popBackStack() },
                            onOpenCustomization = { navController.navigate(AiriRoute.SETTINGS_CUSTOMIZATION) { launchSingleTop = true } },
                        )
                    }

                    composable(AiriRoute.SETTINGS_AI_MODELS) {
                        AIModelsSettingsScreen(
                            viewModel  = chatViewModel,
                            onBack     = { navController.popBackStack() },
                            onNavigate = { route -> navController.navigate(route) { launchSingleTop = true } }
                        )
                    }

                    composable(AiriRoute.SETTINGS_CUSTOMIZATION) {
                        CustomizationSettingsScreen(
                            viewModel  = chatViewModel,
                            onBack     = { navController.popBackStack() },
                            onNavigate = { route -> navController.navigate(route) { launchSingleTop = true } }
                        )
                    }

                    composable(AiriRoute.SETTINGS_PRIVACY) {
                        PrivacyDataSettingsScreen(
                            viewModel  = chatViewModel,
                            onBack     = { navController.popBackStack() },
                            onNavigate = { route -> navController.navigate(route) { launchSingleTop = true } },
                            onLogout   = {
                                ServiceLocator.userProfileRepository.resetIdentity()
                                authService.signOut()
                                chatViewModel.clearMessages()
                                chatIsActive = false
                                navController.navigate(AiriRoute.LOGIN) {
                                    popUpTo(AiriRoute.CHAT) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(AiriRoute.COMPUTER_USE) {
                        com.airi.assistant.ui.screens.ComputerUseScreen(
                            viewModel = chatViewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(AiriRoute.SETTINGS_APP_ACCESS) {
                        com.airi.assistant.ui.screens.AppAccessSettingsScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AiriRoute.SETTINGS_RESOURCES) {
                        ResourceSettingsScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.SETTINGS_ABOUT) {
                        AboutScreen(
                            onBack     = { navController.popBackStack() },
                            // : wire "Technical Details" → APP_INFO route
                            onNavigate = { route -> navController.navigate(route) }
                        )
                    }

                    composable(AiriRoute.MEMORY) {
                        MemoryScreen(viewModel = chatViewModel, onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.INTEGRATIONS) {
                        IntegrationsScreen(
                            onBack = { navController.popBackStack() },
                            onOpenConnectors = { navController.navigate(AiriRoute.CONNECTORS) { launchSingleTop = true } },
                            onOpenRepositories = { navController.navigate(AiriRoute.GIT_REPOSITORY) { launchSingleTop = true } },
                        )
                    }
                    composable(
                        route = AiriRoute.INTEGRATIONS_WITH_CONNECTOR,
                        arguments = listOf(navArgument("connectorId") { type = NavType.StringType })
                    ) { entry ->
                        IntegrationsScreen(
                            initialConnectorId = entry.arguments?.getString("connectorId"),
                            onOpenConnectors = { navController.navigate(AiriRoute.CONNECTORS) { launchSingleTop = true } },
                            onOpenRepositories = { navController.navigate(AiriRoute.GIT_REPOSITORY) { launchSingleTop = true } },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AiriRoute.CONNECTORS) {
                        ConnectorsScreen(
                            onBack = { navController.popBackStack() },
                            onManageAuthorization = { connectorId ->
                                navController.navigate(AiriRoute.connectorAuthorization(connectorId)) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenDetails = { connectorId ->
                                navController.navigate(AiriRoute.connectorDetails(connectorId))
                            }
                        )
                    }

                    composable(
                        route = "${AiriRoute.CONNECTOR_DETAILS}/{connectorId}",
                        arguments = listOf(navArgument("connectorId") { type = NavType.StringType })
                    ) { entry ->
                        ConnectorDetailsScreen(
                            connectorId = entry.arguments?.getString("connectorId").orEmpty(),
                            onBack = { navController.popBackStack() },
                            onManageAuthorization = { connectorId ->
                                navController.navigate(AiriRoute.connectorAuthorization(connectorId)) { launchSingleTop = true }
                            },
                            onExplain = { prompt ->
                                chatViewModel.prefillInput(prompt)
                                navController.navigate(AiriRoute.CHAT) { launchSingleTop = true }
                            }
                        )
                    }

                    composable(AiriRoute.PROMPT_BUILDER) {
                        PromptBuilderScreen(
                            onBack = { navController.popBackStack() },
                            onUsePrompt = { prompt ->
                                chatViewModel.prefillInput(prompt)
                                navController.navigate(AiriRoute.CHAT) { launchSingleTop = true }
                            },
                            onDelegateToAgent = { request ->
                                pendingChatRequest = request
                                runCatching {
                                    navController.navigate(AiriRoute.CHAT) { launchSingleTop = true }
                                }.onFailure {
                                    pendingChatRequest = request
                                }
                            }
                        )
                    }

                    composable(AiriRoute.PROFILE) {
                        ProfileScreen(
                            onBack = { navController.popBackStack() },
                            onSignOut = {
                                ServiceLocator.userProfileRepository.resetIdentity()
                                authService.signOut()
                                chatViewModel.clearMessages()
                                chatIsActive = false
                                navController.navigate(AiriRoute.LOGIN) {
                                    popUpTo(AiriRoute.CHAT) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(AiriRoute.AGENT_CONTROL) {
                        AgentControlScreen(
                            viewModel  = agentViewModel,
                            onBack     = { navController.popBackStack() },
                            onNavigate = { route -> navController.navigate(route) }
                        )
                    }

                    composable(AiriRoute.AGENT_TASKS) {
                        AgentTasksScreen(
                            onBack = { navController.popBackStack() },
                            onNavigateToAgentControl = {
                                navController.navigate(AiriRoute.AGENT_CONTROL) { launchSingleTop = true }
                            }
                        )
                    }

                    composable(AiriRoute.LIBRARY) {
                        LibraryScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AiriRoute.MODEL_LIBRARY) {
                        ModelLibraryScreen(
                            viewModel = chatViewModel,
                            onBack    = { navController.popBackStack() }
                        )
                    }

                    composable(AiriRoute.AGENT_LOGS) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            AgentLogsScreen(
                                viewModel       = agentViewModel,
                                onBack          = { navController.popBackStack() },
                                onTraceSelected = {
                                    agentViewModel.selectedTrace.value?.id?.let { id ->
                                        navController.navigate(AiriRoute.agentRun(id)) { launchSingleTop = true }
                                    }
                                }
                            )
                        }
                    }

                    composable(
                        route = AiriRoute.AGENT_RUN,
                        arguments = listOf(navArgument("runId") { type = NavType.StringType }),
                    ) { entry ->
                        val runId = entry.arguments?.getString("runId").orEmpty()
                        val runViewModel: com.airi.assistant.ui.run.AgentRunViewModel = viewModel()
                        val runAgentState by chatViewModel.agentState.collectAsStateWithLifecycle()
                        val runTraces by com.airi.assistant.data.run.RunReadModel.traces.collectAsStateWithLifecycle()
                        val chatMessages by chatViewModel.messages.collectAsStateWithLifecycle()
                        val runGenerating by chatViewModel.isGenerating.collectAsStateWithLifecycle()
                        val runDebugMode by agentViewModel.debugMode.collectAsStateWithLifecycle()
                        val runContext = androidx.compose.ui.platform.LocalContext.current
                        val feedbackStore = remember { com.airi.assistant.ui.run.RunFeedbackStore.from(runContext) }
                        val runTrace = runTraces.firstOrNull { it.id == runId || it.traceId == runId }
                        val durableTask = runTrace?.timeline
                            ?.firstNotNullOfOrNull { it.taskId?.takeIf(String::isNotBlank) }
                            ?.let { taskId -> ServiceLocator.durableTaskManager.getTask(taskId) }
                        val continuity = runTrace?.let { trace -> com.airi.assistant.ui.run.buildRunContinuity(trace, durableTask) }
                        val approvalRequest = runAgentState.confirmationRequest
                        // The gate belongs to this run only when the execution ids match (Part 5 §3.6).
                        val approval = if (runTrace != null && approvalRequest != null &&
                            com.airi.assistant.ui.run.approvalAppliesTo(runTrace, runAgentState.executionId)
                        ) {
                            com.airi.assistant.ui.run.ApprovalCardModel(
                                actionName = approvalRequest.actionDisplayName,
                                description = approvalRequest.actionDescription,
                                destructive = approvalRequest.isDestructive,
                                requestedAtMs = approvalRequest.requestedAtMs,
                                approvalId = approvalRequest.approvalId,
                                taskId = approvalRequest.taskId,
                                executionId = approvalRequest.executionId,
                                runId = approvalRequest.runId,
                                stepId = approvalRequest.stepId,
                                actionId = approvalRequest.actionId,
                                riskSummary = approvalRequest.riskSummary,
                                targetSummary = approvalRequest.targetSummary,
                            )
                        } else null
                        val ratedMessage = runTrace?.let { t -> chatMessages.firstOrNull { it.traceId == t.id && !it.isUser } }
                        val goToChat = {
                            navController.navigate(AiriRoute.CHAT) {
                                popUpTo(AiriRoute.CHAT) { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                        val runActions = com.airi.assistant.ui.run.RunScreenActions(
                            approval = approval,
                            onApproval = { choice ->
                                when (choice) {
                                    com.airi.assistant.ui.run.ApprovalChoice.ALLOW_ONCE -> chatViewModel.confirmAccessibilityAction(true)
                                    com.airi.assistant.ui.run.ApprovalChoice.ALLOW_THIS_RUN ->
                                        chatViewModel.confirmAccessibilityAction(true, rememberForRun = true)
                                    com.airi.assistant.ui.run.ApprovalChoice.DENY -> chatViewModel.confirmAccessibilityAction(false)
                                    com.airi.assistant.ui.run.ApprovalChoice.ALTERNATIVE -> Unit
                                }
                            },
                            onApprovalDecision = { decision ->
                                if (decision.choice == com.airi.assistant.ui.run.ApprovalChoice.DENY ||
                                    decision.choice == com.airi.assistant.ui.run.ApprovalChoice.ALTERNATIVE) {
                                    chatViewModel.confirmAccessibilityDecision(
                                        approved = false,
                                        note = decision.note,
                                        alternative = decision.alternative,
                                    )
                                }
                            },
                            feedback = ratedMessage?.feedback ?: 0,
                            onRate = ratedMessage?.let { m -> { liked: Boolean -> chatViewModel.submitFeedback(m.uid, liked) } },
                            onRerun = { t ->
                                // Same conversation and idle: send again. Otherwise leave the text in the
                                // composer so a rerun never lands in a different conversation unseen.
                                val sameSession = t.sessionId.isBlank() || t.sessionId == chatViewModel.currentSessionId.value
                                if (sameSession && !chatViewModel.isGenerating.value) chatViewModel.sendMessage(t.originalInput)
                                else chatViewModel.prefillInput(t.originalInput)
                                goToChat()
                            },
                            onFollowUp = { text -> chatViewModel.prefillInput(text); goToChat() },
                            onSwitchModel = { navController.navigate(AiriRoute.MODELS) { launchSingleTop = true } },
                            onGrantPermission = { navController.navigate(AiriRoute.PERMISSIONS_SCREEN) { launchSingleTop = true } },
                            // The stop button is offered only for the run that is generating right now; it is the
                            // same cancel the chat screen uses, so it stops the model and any tool work.
                            onStop = if (runTrace != null && runTrace.inProgress && runGenerating &&
                                (runTrace.executionId.isBlank() || runTrace.executionId == runAgentState.executionId)
                            ) ({ chatViewModel.cancelGeneration() }) else null,
                            continuity = continuity,
                            onContinueTask = { value ->
                                val result = com.airi.assistant.agent.durable.ChatTaskCommandBoundary(
                                    ServiceLocator.durableTaskManager
                                ).continueExistingTask(value.command(), java.util.UUID.randomUUID().toString())
                                if (result is com.airi.assistant.agent.durable.TaskContinuityCommandExecutor.Result.Resumed) goToChat()
                            },
                            onNewMission = {
                                chatViewModel.clearMessages()
                                goToChat()
                            },
                            onPause = continuity?.takeIf { it.taskId.isNotBlank() }?.let { value ->
                                {
                                    com.airi.assistant.agent.durable.ChatTaskCommandBoundary(
                                        ServiceLocator.durableTaskManager
                                    ).pauseForUser(value.taskId)
                                }
                            },
                            reason = feedbackStore.reasonFor(runId),
                            onReason = { reason -> feedbackStore.setReason(runId, reason) },
                        )
                        // Run details are a user-facing continuation of the chat card. They must
                        // remain available in release builds; only raw logs/diagnostics are gated.
                        com.airi.assistant.ui.run.AgentRunScreen(
                            viewModel = runViewModel,
                            runId = runId,
                            onBack = { navController.popBackStack() },
                            onDelete = { trace ->
                                agentViewModel.deleteTrace(trace)
                                navController.popBackStack()
                            },
                            onOpenMessage = { sessionId, messageId ->
                                chatViewModel.requestOpenMessage(sessionId, messageId)
                                navController.navigate(AiriRoute.CHAT) {
                                    popUpTo(AiriRoute.CHAT) { inclusive = false }
                                    launchSingleTop = true
                                }
                            },
                            // The raw per-event screen is a developer tool: shown only with debug mode on.
                            onOpenDiagnostics = if (runDebugMode) ({ trace ->
                                agentViewModel.selectTrace(trace)
                                navController.navigate(AiriRoute.AGENT_TRACE_DETAIL) { launchSingleTop = true }
                            }) else null,
                            actions = runActions,
                        )
                    }

                    composable(AiriRoute.AGENT_TRACE_DETAIL) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            AgentTraceDetailScreen(
                                viewModel = agentViewModel,
                                onBack    = { navController.popBackStack() },
                                onOpenMessage = { sessionId, messageId ->
                                    chatViewModel.requestOpenMessage(sessionId, messageId)
                                    navController.navigate(AiriRoute.CHAT) {
                                        popUpTo(AiriRoute.CHAT) { inclusive = false }
                                        launchSingleTop = true
                                    }
                                }
                            )
                        }
                    }

                    composable(AiriRoute.OBSERVABILITY) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            ObservabilityScreen(onBack = { navController.popBackStack() })
                        }
                    }

                    composable(AiriRoute.PAYWALL) {
                        if (ReleaseScopePolicy.commercialSurfacesEnabled) {
                            PaywallScreen(
                                onBack            = { navController.popBackStack() },
                                onPurchaseSuccess = { navController.popBackStack() }
                            )
                        } else {
                            FeatureFreezeUnavailableScreen(onBack = { navController.popBackStack() })
                        }
                    }

                    composable(AiriRoute.REFERRALS) {
                        ReferralScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.PERFORMANCE) {
                        PerformanceScreen(
                            viewModel = chatViewModel,
                            onBack    = { navController.popBackStack() },
                            onOpenModelPerformance = { navController.navigate(AiriRoute.MODEL_PERFORMANCE) }
                        )
                    }

                    composable(AiriRoute.MODEL_PERFORMANCE) {
                        ModelPerformanceScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.SKILL_MANAGER) {
                        SkillManagerScreen(
                            onBack    = { navController.popBackStack() },
                            onCreate  = {
                                chatViewModel.createSkillCreationSession()
                                navController.navigate(AiriRoute.CHAT) {
                                    popUpTo(AiriRoute.CHAT) { inclusive = true }
                                    launchSingleTop = true
                                }
                            },
                            onEdit    = { skillId -> navController.navigate(AiriRoute.skillBuilder(skillId)) },
                            onOpenOfficial = { skillId -> navController.navigate(AiriRoute.skillDetails(skillId)) },
                            onOpenCommunity = { navController.navigate(AiriRoute.COMMUNITY_SKILLS) }
                        )
                    }

                    composable(
                        route = "${AiriRoute.SKILL_DETAILS}/{skillId}",
                        arguments = listOf(navArgument("skillId") { type = NavType.StringType })
                    ) { entry ->
                        SkillDetailsScreen(
                            skillId = entry.arguments?.getString("skillId").orEmpty(),
                            onBack = { navController.popBackStack() },
                            onTry = { prompt ->
                                chatViewModel.prefillInput(prompt)
                                navController.navigate(AiriRoute.CHAT) { launchSingleTop = true }
                            },
                            onExplain = { prompt ->
                                chatViewModel.prefillInput(prompt)
                                navController.navigate(AiriRoute.CHAT) { launchSingleTop = true }
                            }
                        )
                    }

                    composable(
                        route = "${AiriRoute.SKILL_BUILDER}/{skillId}",
                        arguments = listOf(navArgument("skillId") { type = NavType.StringType })
                    ) { entry ->
                        val skillId = entry.arguments?.getString("skillId")?.takeIf { it != "new" }
                        SkillBuilderScreen(
                            skillId = skillId,
                            onBack  = { navController.popBackStack() },
                            onSaved = {
                                navController.navigate(AiriRoute.SKILL_MANAGER) {
                                    popUpTo(AiriRoute.SKILL_MANAGER) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(AiriRoute.SKILL_CREATION_WIZARD) {
                        SkillCreationWizardScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.DEBUG_PANEL) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            DebugPanelScreen(viewModel = chatViewModel, onBack = { navController.popBackStack() })
                        }
                    }

                    // : TemplatesScreen and AppInfoScreen — now reachable
                    composable(AiriRoute.APP_INFO) {
                        AppInfoScreen(onBack = { navController.popBackStack() })
                    }

                    composable(AiriRoute.DEBUG_SCREEN) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            DebugScreen(onBack = { navController.popBackStack() })
                        }
                    }

                    composable(AiriRoute.EXEC_DIAGNOSTICS) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            ExecDiagnosticsScreen(viewModel = chatViewModel, onBack = { navController.popBackStack() })
                        }
                    }
                    composable(AiriRoute.SANDBOX_WORKSPACE) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            com.airi.assistant.ui.screens.SandboxWorkspaceScreen(
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                    composable(AiriRoute.WORKSPACE) {
                        com.airi.assistant.ui.screens.WorkspaceScreen(
                            onBack       = { navController.popBackStack() },
                            onOpenChat   = {
                                navController.navigate(AiriRoute.CHAT) { launchSingleTop = true }
                            },
                            // : Wire artifact preview navigation
                            onNavigate   = { route -> navController.navigate(route) }
                        )
                    }
                    composable(AiriRoute.TERMINAL) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            com.airi.assistant.ui.screens.TerminalScreen(
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                    composable(AiriRoute.DEVELOPER_CENTER) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            com.airi.assistant.ui.screens.DeveloperCenterScreen(
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }

                    composable(
                        route = "${AiriRoute.ARTIFACT_PREVIEW}/{artifactId}",
                        arguments = listOf(
                            androidx.navigation.navArgument("artifactId") { type = NavType.StringType }
                        )
                    ) { backStack ->
                        ArtifactPreviewScreen(
                            artifactId = backStack.arguments?.getString("artifactId").orEmpty(),
                            onBack = { navController.popBackStack() },
                            onEdit = { prompt ->
                                chatViewModel.prefillInput(prompt)
                                navController.navigate(AiriRoute.CHAT) { launchSingleTop = true }
                            }
                        )
                    }

                    // ── Planning Dashboard ──────────────────────────
                    composable(AiriRoute.PLANNING_DASHBOARD) {
                        PlanningDashboardScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }

                    // ── Git Repository Browser ─────────────────────
                    composable(AiriRoute.GIT_REPOSITORY) {
                        GitRepositoryScreen(
                            onBack     = { navController.popBackStack() },
                            onNavigate = { route -> navController.navigate(route) }
                        )
                    }

                    // ── Security Scanner ────────────────────────────
                    composable(AiriRoute.SECURITY_SCANNER) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            SecurityScannerScreen(
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }

                    // ── Secret Manager ──────────────────────────────
                    composable(AiriRoute.SECRET_MANAGER) {
                        InternalSurfaceRoute(onBack = { navController.popBackStack() }) {
                            SecretManagerScreen(
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                }
            }
        }

        browserHandoff?.let { request ->
            AlertDialog(
                onDismissRequest = { BrowserUserTakeoverCoordinator.dismiss(request.id) },
                title = { Text(stringResource(R.string.browser_takeover_title)) },
                text = {
                    Text(
                        text = "${stringResource(R.string.browser_takeover_message)}\n\n${request.normalizedUrl}",
                        color = AiriTheme.onSurfaceVariant
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            // Web pages stay inside AIRI's own browser; other links go to their app.
                            if (request.normalizedUrl.startsWith("https://")) {
                                com.airi.assistant.agent.browser.AiriBrowser.openPage(context, request.normalizedUrl)
                                BrowserUserTakeoverCoordinator.dismiss(request.id)
                            } else if (BrowserUserTakeoverCoordinator.confirm(context, request.id) ==
                                BrowserUserTakeoverCoordinator.ConfirmResult.NO_HANDLER
                            ) {
                                browserHandoffUnavailable = true
                            }
                        }
                    ) {
                        Text(stringResource(R.string.browser_takeover_open))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { BrowserUserTakeoverCoordinator.dismiss(request.id) }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            )
        }

        if (browserHandoffUnavailable) {
            AlertDialog(
                onDismissRequest = { browserHandoffUnavailable = false },
                text = { Text(stringResource(R.string.browser_takeover_unavailable)) },
                confirmButton = {
                    TextButton(onClick = { browserHandoffUnavailable = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            )
        }
    }
}

@Composable
private fun InternalSurfaceRoute(
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (ReleaseScopePolicy.internalSurfacesEnabled) {
        content()
    } else {
        FeatureFreezeUnavailableScreen(onBack = onBack)
    }
}
