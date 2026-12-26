package com.airi.assistant.ui.screens

import com.airi.assistant.ui.components.rememberConfirmAction
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.airi.assistant.ui.theme.*

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.viewmodel.compose.viewModel
import com.airi.assistant.connector.ConnectorType
import com.airi.assistant.connector.ConnectorAvailability
import com.airi.assistant.connector.ConnectorAuthStrategies
import com.airi.assistant.connector.ConnectorReadiness
import com.airi.assistant.connector.local.ContactsConnector
import com.airi.assistant.execution.privacy.PrivacyGuard
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.SemanticSuccess
import com.airi.assistant.ui.theme.SemanticError
import androidx.compose.material3.MaterialTheme
import com.airi.assistant.ui.viewmodel.ConnectorsViewModel
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R
import coil.compose.AsyncImage
import com.airi.assistant.ui.components.BrandIcon
import com.airi.assistant.ui.components.brandIconRes
private data class ConnectorTab(
    val type: ConnectorType,
    val labelResId: Int? = null,
    val labelText: String? = null,
    val icon: ImageVector
)

private val TABS = listOf(
    ConnectorTab(ConnectorType.API,    labelText = "API",    icon = Icons.Outlined.Cloud),
    ConnectorTab(ConnectorType.APP,    labelResId = R.string.connectors_tab_apps, icon = Icons.Outlined.Apps),
    ConnectorTab(ConnectorType.LOCAL,  labelResId = R.string.connectors_tab_device, icon = Icons.Outlined.PhoneAndroid),
    ConnectorTab(ConnectorType.MCP,    labelText = "MCP",    icon = Icons.Outlined.Extension),
    ConnectorTab(ConnectorType.SYSTEM, labelResId = R.string.connectors_tab_system, icon = Icons.Outlined.SettingsSuggest),
)
private fun iconForId(id: String): ImageVector = when {
    id.contains("llm")       -> Icons.Outlined.AccountTree
    id.contains("intent")    -> Icons.Outlined.Android
    id.contains("voice")     -> Icons.Outlined.Mic
    id.contains("clipboard") -> Icons.Outlined.ContentCopy
    id.contains("apps")      -> Icons.Outlined.Apps
    id.contains("contacts")  -> Icons.Outlined.Contacts
    id.contains("system")    -> Icons.Outlined.Memory
    id.contains("mcp")       -> Icons.Outlined.Extension
    id.contains("github")    -> Icons.Outlined.Code
    id.contains("telegram")  -> Icons.AutoMirrored.Outlined.Send
    id.contains("slack") || id.contains("discord") -> Icons.Outlined.Forum
    id.contains("google")    -> Icons.Outlined.Event
    id.contains("gmail") || id.contains("mail") -> Icons.Outlined.Email
    id.contains("drive") || id.contains("storage") -> Icons.Outlined.Cloud
    id.contains("zapier")    -> Icons.Outlined.AutoAwesome
    id.contains("ifttt")     -> Icons.Outlined.Bolt
    id.contains("n8n")       -> Icons.Outlined.AccountTree
    id.contains("notion")    -> Icons.Outlined.Description
    id.contains("jira") || id.contains("linear") || id.contains("trello") -> Icons.Outlined.TaskAlt
    id.contains("youtube") || id.contains("spotify") -> Icons.Outlined.PlayCircle
    id.contains("maps") || id.contains("location") || id.contains("weather") -> Icons.Outlined.LocationOn
    id.contains("web") || id.contains("browser") || id.contains("http") -> Icons.Outlined.Public
    else                     -> Icons.Outlined.Hub
}

private fun readinessLabel(readiness: ConnectorReadiness, arabic: Boolean): String = when (readiness) {
    ConnectorReadiness.NOT_REGISTERED -> if (arabic) "غير مسجل" else "Not registered"
    ConnectorReadiness.CONFIGURATION_REQUIRED -> if (arabic) "يحتاج إعدادًا" else "Needs setup"
    ConnectorReadiness.AUTHORIZATION_REQUIRED -> if (arabic) "يحتاج مصادقة" else "Needs authorization"
    ConnectorReadiness.PERMISSION_REQUIRED -> if (arabic) "يحتاج صلاحية" else "Needs permission"
    ConnectorReadiness.DISCONNECTED -> if (arabic) "غير متصل" else "Disconnected"
    ConnectorReadiness.UNHEALTHY -> if (arabic) "متصل لكن غير سليم" else "Connected but unhealthy"
    ConnectorReadiness.ACTION_NOT_PERMITTED -> if (arabic) "العملية غير مسموحة" else "Action not permitted"
    ConnectorReadiness.READY -> if (arabic) "جاهز" else "Ready"
    ConnectorReadiness.UNSUPPORTED -> if (arabic) "غير مدعوم" else "Unsupported"
}

private fun nextActionLabel(action: com.airi.assistant.connector.ConnectorNextAction, arabic: Boolean): String = when (action) {
    com.airi.assistant.connector.ConnectorNextAction.REGISTER_CONNECTOR -> if (arabic) "سجّل محول الموصل" else "Register the connector adapter"
    com.airi.assistant.connector.ConnectorNextAction.CONFIGURE_CONNECTOR -> if (arabic) "افتح إعداد الموصل" else "Open connector setup"
    com.airi.assistant.connector.ConnectorNextAction.CONNECT_PROVIDER -> if (arabic) "اتصل بالمزود" else "Connect provider"
    com.airi.assistant.connector.ConnectorNextAction.GRANT_PERMISSION -> if (arabic) "امنح الصلاحية المطلوبة" else "Grant the required permission"
    com.airi.assistant.connector.ConnectorNextAction.RECONNECT -> if (arabic) "أعد الاتصال" else "Reconnect"
    com.airi.assistant.connector.ConnectorNextAction.REVIEW_ACTION_ACCESS -> if (arabic) "راجع صلاحية العملية" else "Review action access"
    com.airi.assistant.connector.ConnectorNextAction.RETRY_HEALTH_CHECK -> if (arabic) "أعد فحص الاتصال" else "Retry health check"
    com.airi.assistant.connector.ConnectorNextAction.NONE -> ""
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectorsScreen(
    viewModel: ConnectorsViewModel = viewModel(),
    onBack: () -> Unit,
    onManageAuthorization: (String) -> Unit = {},
    onOpenDetails: (String) -> Unit = {}
) {
    val askConfirm = rememberConfirmAction()
    val allItems     by viewModel.items.collectAsState()
    com.airi.assistant.ui.components.OnResumeEffect { viewModel.onResume() }
    val selectedTab  by viewModel.selectedTab.collectAsState()
    val locale = LocalConfiguration.current.locales[0]
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf("ALL") }
    val categories = remember(allItems) {
        listOf("ALL") + allItems.map { it.meta.presentation(locale).category }.distinct().sorted()
    }
    LaunchedEffect(categories) {
        if (selectedCategory !in categories) selectedCategory = "ALL"
    }

    val visibleItems = allItems.filter { row ->
        row.meta.type == selectedTab &&
            (selectedCategory == "ALL" || row.meta.presentation(locale).category == selectedCategory) &&
            (searchQuery.isBlank() ||
                row.meta.name.contains(searchQuery, ignoreCase = true) ||
                row.meta.description.contains(searchQuery, ignoreCase = true) ||
                row.meta.provider.orEmpty().contains(searchQuery, ignoreCase = true) ||
                row.meta.capabilities.any { it.id.contains(searchQuery, ignoreCase = true) || it.description.contains(searchQuery, ignoreCase = true) } ||
                row.meta.tags.any { it.contains(searchQuery, ignoreCase = true) } ||
                row.meta.presentation(locale).name.contains(searchQuery, ignoreCase = true) ||
                row.meta.presentation(locale).description.contains(searchQuery, ignoreCase = true))
    }
    val connectedCount = allItems.count { it.state.connected && it.state.healthy }

    val context = androidx.compose.ui.platform.LocalContext.current

    // : READ_CONTACTS runtime permission — requested when user taps connect
    // on the Contacts connector. The connector itself checks permission and
    // shows an error message; this launcher provides the in-app request path.
    val contactsPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            // Re-attempt connection after permission granted
            viewModel.connect(ContactsConnector.RUNTIME_ID)
        }
    }

    Scaffold(
        containerColor = AiriTheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AiriTheme.background.copy(alpha = 0.95f)
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back), tint = AiriTheme.onBackground)
                    }
                },
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(R.string.connectors_title),
                            color = AiriTheme.onBackground,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        if (connectedCount > 0) {
                            Text(
                                text = stringResource(R.string.connectors_connected_count, connectedCount),
                                color = SemanticSuccess,
                                fontSize = 11.sp
                            )
                        }
                    }
                },
                actions = {
                    // Add-connector affordance is hidden until custom MCP endpoint
                    // creation is implemented end-to-end. A non-functional "+"
                    // button on a top-bar is a confirmable dead-end (Bug class:
                    // UI lie). Re-enable this slot when ConnectorsViewModel
                    // exposes addCustomConnector() and a corresponding sheet
                    // is available.
                }
            )
        }
    ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    shape = AIRIShapes.lg,
                    color = AiriTheme.surface,
                    tonalElevation = 3.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(AIRIShapes.md)
                                .background(AiriTheme.onSurface.copy(alpha = 0.10f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.Hub, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(25.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.connectors_title),
                                color = AiriTheme.onBackground,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.connectors_connected_count, connectedCount),
                                color = SemanticSuccess,
                                fontSize = 12.sp
                            )
                        }
                        Text(
                            text = allItems.size.toString(),
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.terminal_close_search_cd))
                            }
                        }
                    },
                    placeholder = { Text(stringResource(R.string.connectors_search_hint)) },
                    shape = AIRIShapes.pill,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AiriTheme.onSurfaceVariant,
                        unfocusedBorderColor = AiriTheme.outline,
                        focusedLeadingIconColor = AiriTheme.onSurfaceVariant,
                        unfocusedLeadingIconColor = AiriTheme.onSurfaceVariant
                    )
                )
            ScrollableTabRow(
                selectedTabIndex = TABS.indexOfFirst { it.type == selectedTab }.coerceAtLeast(0),
                containerColor   = AiriTheme.background,
                contentColor     = AiriTheme.onSurfaceVariant,
                edgePadding      = 12.dp,
                divider          = { Divider(color = AiriTheme.outline) }
            ) {
                TABS.forEach { tab ->
                    val isSelected = tab.type == selectedTab
                    val tabCount   = allItems.count { it.meta.type == tab.type }
                    Tab(
                        selected = isSelected,
                        onClick  = { viewModel.selectTab(tab.type) },
                        text = {
                            Row(
                                verticalAlignment      = Alignment.CenterVertically,
                                horizontalArrangement  = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    tab.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = if (isSelected) AiriTheme.onSurfaceVariant else AiriTheme.onSurface.copy(0.45f)
                                )
                                val label = tab.labelResId?.let { stringResource(it) } ?: tab.labelText ?: ""
                                Text(
                                    label,
                                    fontSize = 12.sp,
                                    color = if (isSelected) AiriTheme.onSurfaceVariant else AiriTheme.onSurface.copy(0.45f)
                                )
                                if (tabCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isSelected) AiriTheme.onSurface.copy(0.16f)
                                                else AiriTheme.onSurface.copy(0.08f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                            Text(
                                tabCount.toString(),
                                            fontSize = 9.sp,
                                            color = if (isSelected) AiriTheme.onSurfaceVariant else AiriTheme.onSurface.copy(0.45f),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
            }
            ScrollableTabRow(
                selectedTabIndex = categories.indexOf(selectedCategory).coerceAtLeast(0),
                containerColor = AiriTheme.background,
                contentColor = AiriTheme.onSurfaceVariant,
                edgePadding = 12.dp,
                divider = {}
            ) {
                categories.forEach { category ->
                    Tab(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        text = { Text(category, fontSize = 11.sp) }
                    )
                }
            }
            if (visibleItems.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Outlined.Hub,
                            contentDescription = null,
                            tint = AiriTheme.outline.copy(alpha = 0.25f),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(R.string.connectors_empty_category),
                            color = AiriTheme.onSurfaceVariant.copy(alpha = 0.35f),
                            fontSize = 14.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 14.dp)
                ) {
                    items(visibleItems, key = { it.meta.id }) { row ->
                        ConnectorCard(
                            row          = row,
                            onConnect    = {
                                // : Request READ_CONTACTS permission before connecting contacts
                                if (row.meta.runtimeId == ContactsConnector.RUNTIME_ID &&
                                    android.content.pm.PackageManager.PERMISSION_DENIED ==
                                    androidx.core.content.ContextCompat.checkSelfPermission(
                                        context,
                                        android.Manifest.permission.READ_CONTACTS
                                    )
                                ) {
                                    contactsPermLauncher.launch(android.Manifest.permission.READ_CONTACTS)
                                } else {
                                    // Provider-backed connectors need the provider's
                                    // explicit connector context before authorization.
                                    if (ConnectorAuthStrategies.forMeta(row.meta).officialAuthorizationRequired) {
                                        onOpenDetails(row.meta.id)
                                    } else {
                                        viewModel.connect(row.meta.id)
                                    }
                                }
                            },
                            onDisconnect = { askConfirm(R.string.confirm_disconnect_title, R.string.confirm_disconnect_body) { viewModel.disconnect(row.meta.id) } },
                            onManageAuthorization = onManageAuthorization,
                            onOpenDetails = { onOpenDetails(row.meta.id) },
                            locale = locale
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectorCard(
    row: ConnectorsViewModel.ConnectorRow,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onManageAuthorization: (String) -> Unit,
    onOpenDetails: () -> Unit,
    locale: java.util.Locale
) {
    val presentation = remember(row.meta, locale) { row.meta.presentation(locale) }
    var expanded by remember { mutableStateOf(false) }
    val isConnected = row.state.connected
    val isComingSoon = row.meta.availability == ConnectorAvailability.COMING_SOON
    val authStrategy = remember(row.meta) { ConnectorAuthStrategies.forMeta(row.meta) }
    val isReady = row.state.readiness == ConnectorReadiness.READY
    val needsAttention = row.state.readiness != ConnectorReadiness.READY && isConnected
    val arabic = locale.language.equals("ar", ignoreCase = true)
    val statusColor = when {
        isReady -> SemanticSuccess
        needsAttention -> AiriTheme.colorScheme.tertiary
        else -> AiriTheme.onSurface.copy(0.30f)
    }
    val statusLabel = readinessLabel(row.state.readiness, arabic)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AIRIShapes.md)
            .background(AiriTheme.surface)
            .border(
                width = 1.dp,
                color = if (isReady) SemanticSuccess.copy(0.42f) else if (needsAttention) statusColor.copy(0.45f) else AiriTheme.outline,
                shape = AIRIShapes.md
            )
            .clickable(onClick = onOpenDetails)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Status dot + icon + name
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Status indicator dot
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    // Icon tile
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(AIRIShapes.sm)
                            .background(AiriTheme.onSurface.copy(alpha = 0.10f)),
                        contentAlignment = Alignment.Center
                    ) {
                        val brand = brandIconRes(row.meta.id)
                        if (brand != null) {
                            BrandIcon(brand, contentDescription = presentation.name, size = 38.dp)
                        } else if (presentation.iconUrl != null) {
                            AsyncImage(
                                model = presentation.iconUrl,
                                contentDescription = presentation.name,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            Icon(
                                iconForId(row.meta.id),
                                contentDescription = presentation.name,
                                tint = AiriTheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            presentation.name,
                            color = AiriTheme.onBackground,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            statusLabel,
                            color = statusColor,
                            fontSize = 11.sp
                        )
                    }
                }
                // Connect / Disconnect toggle
                Switch(
                    checked  = isConnected,
                    enabled = !isComingSoon,
                    onCheckedChange = { if (it) onConnect() else onDisconnect() },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor       = AiriTheme.onSurface,
                        checkedTrackColor       = SemanticSuccess,
                        uncheckedThumbColor     = AiriTheme.onSurface.copy(0.6f),
                        uncheckedTrackColor     = AiriTheme.surfaceVariant
                    )
                )
            }

            // Expandable description
            AnimatedVisibility(
                visible = expanded,
                enter   = expandVertically(),
                exit    = shrinkVertically()
            ) {
                Column {
                    Spacer(Modifier.height(10.dp))
                    Divider(color = AiriTheme.outline.copy(alpha = 0.5f))
                    Spacer(Modifier.height(10.dp))
                    if (!isReady) {
                        Text(
                            text = if (arabic) {
                                "السبب: ${row.state.readinessReason ?: row.state.statusLine}"
                            } else {
                                "Reason: ${row.state.readinessReason ?: row.state.statusLine}"
                            },
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                        val nextAction = nextActionLabel(row.state.nextAction, arabic)
                        if (nextAction.isNotBlank()) {
                            Text(
                                text = if (arabic) "الإجراء التالي: $nextAction" else "Next action: $nextAction",
                                color = AiriTheme.colorScheme.tertiary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                        Text(
                            presentation.description,
                        color    = AiriTheme.onBackground.copy(0.55f),
                        fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.connectors_how_to_use),
                        color = AiriTheme.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        presentation.howToUse,
                        color = AiriTheme.onBackground.copy(0.55f),
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.connectors_access),
                        color = AiriTheme.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        presentation.projectAccess,
                        color = AiriTheme.onBackground.copy(0.55f),
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.connectors_authentication, presentation.authentication),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                    if (presentation.capabilities.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.connectors_capabilities),
                            color = AiriTheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        presentation.capabilities.forEach { capability ->
                            Text("• $capability", color = AiriTheme.onBackground.copy(0.55f), fontSize = 12.sp)
                        }
                    }
                    if (row.meta.tags.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.meta.tags.take(3).forEach { tag ->
                                Surface(
                                    shape = AIRIShapes.pill,
                                    color = AiriTheme.onSurface.copy(alpha = 0.07f)
                                ) {
                                    Text(
                                        tag,
                                        color = AiriTheme.onSurfaceVariant,
                                        fontSize = 10.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (needsAttention && authStrategy.officialAuthorizationRequired) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { onManageAuthorization(row.meta.id) }) {
                            Text(stringResource(R.string.connectors_manage_authorization))
                        }
                    }
                    val sanitizedError = row.state.errorMessage?.let {
                        PrivacyGuard.redactForTrace(it)
                    }
                    if (!sanitizedError.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Warning,
                                contentDescription = null,
                                tint = SemanticError,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                sanitizedError,
                                color    = SemanticError,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
