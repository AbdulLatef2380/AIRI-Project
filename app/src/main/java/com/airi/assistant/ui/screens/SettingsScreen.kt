package com.airi.assistant.ui.screens

import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.airi.assistant.ui.theme.*

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.airi.assistant.voice.VoskModelManager
import com.airi.assistant.system.DefaultAssistantManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ai.skills.SkillRegistry
import com.airi.assistant.auth.SecureStorage
import com.airi.assistant.system.LanguageManager
import com.airi.assistant.system.LanguageOption
import com.airi.assistant.analytics.AnalyticsService
import com.airi.assistant.domain.monetization.PaywallTriggerEngine
import com.airi.assistant.domain.release.ReleaseScopePolicy
import com.airi.assistant.ui.AiriRoute
import com.airi.assistant.ui.components.PremiumBadge
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.CosmicBlack
import androidx.compose.material3.MaterialTheme
import com.airi.assistant.ui.theme.AiriTheme.surface
import com.airi.assistant.ui.theme.AiriTheme.surfaceVariant
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.util.ChatExporter
import com.airi.assistant.util.ChatImporter
import com.airi.assistant.core.ServiceLocator
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel:  ChatViewModel,
    onBack:     () -> Unit,
    onNavigate: (String) -> Unit,
    onLogout:   () -> Unit
) {
    // Route through AuthService instead of direct FirebaseAuth.getInstance() call.
    val authService = remember { ServiceLocator.authService }
    val profileRepository = remember { ServiceLocator.userProfileRepository }
    val profile by profileRepository.profile.collectAsState()
    val authUser = authService.currentUser()
    val email     = authUser?.email ?: stringResource(R.string.settings_guest)
    val profileName = profile.displayName
        .ifBlank { authUser?.displayName.orEmpty() }
        .ifBlank { email.substringBefore("@").ifBlank { stringResource(R.string.profile_title) } }
    val isProPlan = ServiceLocator.subscriptionManager.isPro()
    val profilePhoto = profile.localPhotoPath.takeIf { it.isNotBlank() } ?: authUser?.photoUrl
    val isPremium = remember { viewModel.isPremium() }
    val scope     = rememberCoroutineScope()
    val snackbar  = remember { SnackbarHostState() }
    val context   = LocalContext.current
    var showSignOutConfirmation by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AiriTheme.background.copy(alpha = 0.92f)),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back), tint = AiriTheme.onBackground)
                    }
                },
                title = {
                    Text(
                        text = stringResource(R.string.settings),
                        color = AiriTheme.onBackground,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigate(AiriRoute.PROFILE) },
                shape = AIRIShapes.xl,
                colors = CardDefaults.cardColors(containerColor = AiriTheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(CircleShape)
                            .background(CosmicAccent.copy(alpha = 0.16f))
                            .border(1.dp, CosmicAccent.copy(alpha = 0.45f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (profilePhoto != null) {
                            AsyncImage(
                                model = profilePhoto,
                                contentDescription = stringResource(R.string.profile_photo_cd),
                                modifier = Modifier.fillMaxSize(),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop
                            )
                        } else {
                            Text(
                                text = profileName.firstOrNull()?.uppercase() ?: "A",
                                color = CosmicAccent,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = profileName,
                            color = AiriTheme.onBackground,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = stringResource(R.string.profile_title),
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 13.sp
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = stringResource(R.string.open_settings),
                        tint = AiriTheme.onSurfaceVariant
                    )
                }
            }
            val isStorageEncrypted = remember {
                runCatching { ServiceLocator.secureStorage.isEncrypted }.getOrDefault(true)
            }
            if (!isStorageEncrypted) {
                Surface(
                    shape = AIRIShapes.md,
                    color = SemanticWarnContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Warning,
                            contentDescription = null,
                            tint = AiriTheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                stringResource(R.string.settings_storage_unavailable_title),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SemanticWarn
                            )
                            Text(
                                stringResource(R.string.settings_storage_unavailable_body),
                                fontSize = 12.sp,
                                color = SemanticWarn,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
            }
            // Audit 2.2: the encrypted store was corrupt/invalidated and was rebuilt empty.
            val storageRecovered by remember {
                runCatching { ServiceLocator.secureStorage.recoveredFromCorruption }
                    .getOrDefault(kotlinx.coroutines.flow.MutableStateFlow(false))
            }.collectAsState()
            if (storageRecovered) {
                Surface(
                    shape = AIRIShapes.md,
                    color = SemanticWarnContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            stringResource(R.string.settings_storage_recovered_title),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SemanticWarn
                        )
                        Text(
                            stringResource(R.string.settings_storage_recovered_body),
                            fontSize = 12.sp,
                            color = SemanticWarn,
                            lineHeight = 15.sp
                        )
                        TextButton(onClick = { runCatching { ServiceLocator.secureStorage.acknowledgeRecovery() } }) {
                            Text(stringResource(R.string.settings_storage_recovered_dismiss))
                        }
                    }
                }
            }
            SettingsGroup {
                SettingsNavItem(
                    icon     = Icons.Outlined.History,
                    iconTint = CosmicAccent,
                    label    = stringResource(R.string.agent_tasks),
                    onClick  = { onNavigate(AiriRoute.AGENT_TASKS) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Psychology,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_knowledge),
                    onClick  = { onNavigate(AiriRoute.MEMORY) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Lock,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.privacy_data_title),
                    onClick  = { onNavigate(AiriRoute.SETTINGS_PRIVACY) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Apps,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.app_access_title),
                    onClick  = { onNavigate(AiriRoute.SETTINGS_APP_ACCESS) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Visibility,
                    iconTint = CosmicAccent,
                    label    = stringResource(R.string.computer_use_title),
                    onClick  = { onNavigate(AiriRoute.COMPUTER_USE) }
                )
                SettingsDivider()
                val browserContext = androidx.compose.ui.platform.LocalContext.current
                SettingsNavItem(
                    icon     = Icons.Outlined.Public,
                    iconTint = CosmicAccent,
                    label    = stringResource(R.string.airi_browser_title),
                    onClick  = {
                        browserContext.startActivity(
                            android.content.Intent(browserContext, com.airi.assistant.agent.browser.AiriBrowserActivity::class.java),
                        )
                    }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Memory,
                    iconTint = CosmicAccent,
                    label    = stringResource(R.string.resource_customization_title),
                    trailing = stringResource(R.string.resource_summary),
                    onClick  = { onNavigate(AiriRoute.SETTINGS_RESOURCES) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Token,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.credits_usage_title),
                    onClick  = { onNavigate(AiriRoute.CREDITS) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Star,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_skills),
                    onClick  = { onNavigate(AiriRoute.SKILL_MANAGER) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Hub,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_connectors),
                    onClick  = { onNavigate(AiriRoute.CONNECTORS) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Extension,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.integrations),
                    onClick  = { onNavigate(AiriRoute.INTEGRATIONS) }
                )
            }
            SettingsGroup {
                SettingsNavItem(
                    icon     = Icons.Outlined.Language,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_general),
                    trailing = LanguageManager.getLanguageOption(LanguageManager.getCurrentLanguage(context)).displayName,
                    onClick  = { onNavigate(AiriRoute.SETTINGS_GENERAL) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Palette,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.appearance_personalization_title),
                    onClick  = { onNavigate(AiriRoute.SETTINGS_CUSTOMIZATION) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.AutoAwesome,
                    iconTint = CosmicAccent,
                    label    = stringResource(R.string.settings_ai_library),
                    trailing = stringResource(R.string.settings_smart_routing),
                    onClick  = { onNavigate(AiriRoute.MODEL_LIBRARY) }
                )
                SettingsDivider()
                // : AI Execution Settings — was unreachable; now connected to registered route.
                // Exposes ExecutionMode (LOCAL/CLOUD/HYBRID), PrivacyLevel, InternetPermission,
                // OfflineFallback, and PreferredProvider to the user.
                SettingsNavItem(
                    icon     = Icons.Outlined.Psychology,
                    iconTint = CosmicAccent,
                    label    = stringResource(R.string.settings_group_ai_models),
                    trailing = stringResource(R.string.settings_ai_execution_summary),
                    onClick  = { onNavigate(AiriRoute.SETTINGS_AI_MODELS) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Mic,
                    iconTint = SemanticSuccess,
                    label    = stringResource(R.string.settings_voice_wakeword),
                    onClick  = { onNavigate(AiriRoute.VOICE_SETTINGS) }
                )
            }
            SettingsGroup {
                SettingsNavItem(
                    icon     = Icons.Outlined.Token,
                    iconTint = CosmicAccent,
                    label    = stringResource(R.string.settings_plan_and_usage),
                    trailing = if (isProPlan) stringResource(R.string.plan_pro_badge) else stringResource(R.string.plan_free_badge),
                    onClick  = { onNavigate(if (isProPlan) AiriRoute.PRO_PLAN else AiriRoute.FREE_PLAN) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Notifications,
                    iconTint = CosmicAccent,
                    label    = stringResource(R.string.notif_title),
                    onClick  = { onNavigate(AiriRoute.NOTIFICATIONS_SCREEN) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Lock,
                    iconTint = SemanticSuccess,
                    label    = stringResource(R.string.sec_title),
                    onClick  = { onNavigate(AiriRoute.SECURITY_SCREEN) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Security,
                    iconTint = SemanticSuccess,
                    label    = stringResource(R.string.settings_permissions),
                    onClick  = { onNavigate(AiriRoute.PERMISSIONS_SCREEN) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.SystemUpdate,
                    iconTint = CosmicAccent,
                    label    = stringResource(R.string.settings_updates),
                    onClick  = { onNavigate(AiriRoute.UPDATE_SCREEN) }
                )
            }
            if (ReleaseScopePolicy.externalAutomationIntegrationsEnabled) {
                SettingsGroup {
                    SettingsNavItem(
                        icon = Icons.Outlined.AutoAwesome,
                        iconTint = SemanticWarn,
                        label = stringResource(R.string.settings_zapier_ifttt),
                        onClick = { onNavigate(AiriRoute.ZAPIER_IFTTT) }
                    )
                }
            }
            // Internal tooling is visible only in development builds. Release
            // routing independently fails closed for direct deep links.
            if (ReleaseScopePolicy.internalSurfacesEnabled) {
                SettingsGroup {
                SettingsNavItem(
                    icon     = Icons.Outlined.Terminal,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_terminal),
                    onClick  = { onNavigate(AiriRoute.TERMINAL) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Workspaces,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_workspace),
                    onClick  = { onNavigate(AiriRoute.WORKSPACE) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Science,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_sandbox),
                    onClick  = { onNavigate(AiriRoute.SANDBOX_WORKSPACE) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Analytics,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_exec_diagnostics),
                    onClick  = { onNavigate(AiriRoute.EXEC_DIAGNOSTICS) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Monitor,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.performance),
                    onClick  = { onNavigate(AiriRoute.PERFORMANCE) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Visibility,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_agent_observability),
                    onClick  = { onNavigate(AiriRoute.OBSERVABILITY) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Code,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_developer_center),
                    onClick  = { onNavigate(AiriRoute.DEVELOPER_CENTER) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.BugReport,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_debug_panel),
                    onClick  = { onNavigate(AiriRoute.DEBUG_PANEL) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.BugReport,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.debug_verification_layer),
                    onClick  = { onNavigate(AiriRoute.DEBUG_SCREEN) }
                )
                SettingsDivider()
                // Secret Manager
                SettingsNavItem(
                    icon     = Icons.Outlined.Key,
                    iconTint = SemanticWarn,
                    label    = stringResource(R.string.settings_secret_manager),
                    onClick  = { onNavigate(AiriRoute.SECRET_MANAGER) }
                )
                SettingsDivider()
                // Security Scanner
                SettingsNavItem(
                    icon     = Icons.Outlined.Security,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_security_scanner),
                    onClick  = { onNavigate(AiriRoute.SECURITY_SCANNER) }
                )
                }
            }

            // : About AIRI — was unreachable; SETTINGS_ABOUT route now has a caller.
            SettingsGroup {
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.Info,
                    iconTint = AiriTheme.onSurfaceVariant,
                    label    = stringResource(R.string.settings_about_airi),
                    onClick  = { onNavigate(AiriRoute.SETTINGS_ABOUT) }
                )
                SettingsDivider()
                SettingsNavItem(
                    icon     = Icons.Outlined.BugReport,
                    iconTint = SemanticWarn,
                    label    = stringResource(R.string.report_a_problem),
                    onClick  = { onNavigate(AiriRoute.REPORT_PROBLEM) }
                )
            }

            Spacer(Modifier.height(8.dp))

            // ── Account: Sign Out ─────────────────────────────────────────────
            // Per UI policy: Settings main screen exposes Logout only.
            // Delete Account, photo, and name editing live in ProfileScreen.
            SettingsGroup {
                SettingsNavItem(
                    icon     = Icons.Outlined.Logout,
                    iconTint = SemanticError,
                    label    = stringResource(R.string.settings_logout),
                    onClick  = { showSignOutConfirmation = true }
                )
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (showSignOutConfirmation) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirmation = false },
            containerColor = AiriTheme.surface,
            title = {
                Text(
                    text = stringResource(R.string.settings_logout_confirm_title),
                    color = AiriTheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.settings_logout_confirm_body),
                    color = AiriTheme.onSurfaceVariant,
                )
            },
            dismissButton = {
                TextButton(onClick = { showSignOutConfirmation = false }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSignOutConfirmation = false
                        onLogout()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SemanticError,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(stringResource(R.string.settings_logout))
                }
            },
        )
    }
}
// Reusable settings components
@Composable
fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AIRIShapes.md)
            .background(AiriTheme.surface),
        content = content
    )
}

@Composable
fun ColumnScope.SettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .padding(start = 52.dp)
            .background(AiriTheme.outline)
    )
}

@Composable
@Suppress("UNUSED_PARAMETER")
fun SettingsNavItem(
    icon: ImageVector,
    iconTint: Color = AiriTheme.onSurface.copy(alpha = 0.65f),
    label: String,
    badge: String? = null,
    trailing: String? = null,
    onClick: () -> Unit
) {
    // Navigation icons are intentionally monochrome; iconTint is retained for
    // existing call sites but no longer affects the visual treatment.
    val monochromeIconTint = AiriTheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // In RTL, the first child sits at the right edge beside its content.
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(AiriTheme.onSurface.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }

        // Keep the title and its supporting detail in a right-aligned vertical
        // hierarchy. The detail is a separate muted capsule, not inline prose.
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 1.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    color = AiriTheme.onBackground,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                )
                if (badge != null) {
                    Box(
                        modifier = Modifier
                            .clip(AIRIShapes.xs)
                            .background(AiriTheme.onSurface.copy(alpha = 0.08f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = badge,
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (trailing != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AiriTheme.onSurface.copy(alpha = 0.055f),
                ) {
                    Text(
                        text = trailing,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        color = AiriTheme.onSurfaceVariant.copy(alpha = 0.96f),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Start,
                    )
                }
            }
        }

        // Auto-mirrored forward arrow stays at the left edge in Arabic RTL.
        Icon(
            Icons.AutoMirrored.Outlined.ArrowForward,
            contentDescription = null,
            tint = AiriTextMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}
