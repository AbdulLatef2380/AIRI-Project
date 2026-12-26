package com.airi.assistant.ui.screens

import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ClipDescription
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.airi.assistant.R
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.execution.security.SecureApiKeyStore
import com.airi.assistant.ui.theme.*
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecretManagerScreen(onBack: () -> Unit) {
    val context  = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val keyStore = remember { SecureApiKeyStore(context) }
    val workspaceRuntime = ServiceLocator.workspaceRuntime
    val activeProject by workspaceRuntime.activeSession.collectAsState()
    val projectId = activeProject?.sessionId
    val projectSecretVault = remember { ServiceLocator.secretVault }
    val scope    = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val providers = remember {
        listOf(
            CloudProvider.OPENAI,
            CloudProvider.ANTHROPIC,
            CloudProvider.GEMINI,
            CloudProvider.OPENROUTER,
            CloudProvider.KIMI,
            CloudProvider.BRAVE
        )
    }

    var screenUnlocked by remember { mutableStateOf(false) }
    val keyStates = remember(screenUnlocked) {
        providers.associateWith { p -> mutableStateOf(if (screenUnlocked) keyStore.getKey(p) else null) }.toMutableMap()
    }

    var editingProvider by remember { mutableStateOf<CloudProvider?>(null) }
    var editText        by remember { mutableStateOf("") }
    var showKey         by remember { mutableStateOf(false) }
    var showDeleteFor   by remember { mutableStateOf<CloudProvider?>(null) }
    var editingProjectGitHubSecret by remember { mutableStateOf(false) }
    var deletingProjectGitHubSecret by remember { mutableStateOf(false) }
    var projectSecretText by remember { mutableStateOf("") }
    var showProjectSecret by remember { mutableStateOf(false) }
    var editingSkillSecret by remember { mutableStateOf(false) }
    var deletingSkillSecret by remember { mutableStateOf(false) }
    var skillIdInput by remember { mutableStateOf("") }
    var skillSecretIdInput by remember { mutableStateOf("") }
    var skillSecretText by remember { mutableStateOf("") }
    var showSkillSecret by remember { mutableStateOf(false) }
    var configuredSkillId by rememberSaveable { mutableStateOf("") }
    var configuredSkillSecretId by rememberSaveable { mutableStateOf("") }
    var skillSecretConfigured by remember { mutableStateOf(false) }
    var projectGitHubConfigured by remember(projectId) {
        mutableStateOf(false)
    }

    LaunchedEffect(screenUnlocked, projectId) {
        projectGitHubConfigured = screenUnlocked &&
            projectId?.let { projectSecretVault.hasProjectSecret(it, "GITHUB_PAT", "github") } == true
    }

    LaunchedEffect(screenUnlocked, configuredSkillId, configuredSkillSecretId) {
        skillSecretConfigured = screenUnlocked && configuredSkillId.isNotBlank() &&
            configuredSkillSecretId.isNotBlank() &&
            projectSecretVault.hasSkillSecret(configuredSkillId, configuredSkillSecretId)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                screenUnlocked = false
                editingProvider = null
                editText = ""
                showKey = false
                editingProjectGitHubSecret = false
                projectSecretText = ""
                showProjectSecret = false
                editingSkillSecret = false
                deletingSkillSecret = false
                skillSecretText = ""
                showSkillSecret = false
                deletingProjectGitHubSecret = false
                showDeleteFor = null
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Biometric availability check — performed once
    val biometricAvailable = remember {
        val bm = BiometricManager.from(context)
        bm.canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
    }

    /** Run BiometricPrompt and fail closed if authentication cannot be performed. */
    fun authenticateThen(onSuccess: () -> Unit) {
        if (!biometricAvailable) {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.secret_manager_biometric_cancel)) }
            return
        }
        val activity = context as? FragmentActivity ?: run {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.secret_manager_biometric_cancel)) }
            return
        }
        val executor = ContextCompat.getMainExecutor(context)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    onSuccess()
                }
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                    errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                    scope.launch { snackbar.showSnackbar(errString.toString()) }
                }
            }
            override fun onAuthenticationFailed() {
                scope.launch {
                    snackbar.showSnackbar(context.getString(R.string.secret_manager_biometric_cancel))
                }
            }
        }
        val prompt = BiometricPrompt(activity, executor, callback)
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(context.getString(R.string.secret_manager_biometric_title))
            .setSubtitle(context.getString(R.string.secret_manager_biometric_subtitle))
            .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
    }

    LaunchedEffect(Unit) {
        authenticateThen { screenUnlocked = true }
    }

    deletingProjectGitHubSecret.takeIf { it && projectId != null }?.let {
        AlertDialog(
            onDismissRequest = { deletingProjectGitHubSecret = false },
            containerColor = AiriTheme.surface,
            shape = AIRIShapes.xl,
            icon = { Icon(Icons.Outlined.Delete, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(28.dp)) },
            title = { Text(stringResource(R.string.secret_project_delete_title), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold) },
            text = { Text(stringResource(R.string.secret_project_delete_body), color = AiriTheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        val removed = projectSecretVault.revokeProjectSecret(projectId!!, "GITHUB_PAT", "github")
                        deletingProjectGitHubSecret = false
                        projectGitHubConfigured = false
                        scope.launch {
                            snackbar.showSnackbar(context.getString(if (removed) R.string.secret_project_deleted else R.string.secret_project_delete_failed))
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticError),
                    shape = AIRIShapes.md
                ) { Text(stringResource(R.string.delete), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { deletingProjectGitHubSecret = false }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            }
        )
    }

    editingProjectGitHubSecret.takeIf { it && projectId != null }?.let {
        AlertDialog(
            onDismissRequest = { editingProjectGitHubSecret = false; projectSecretText = ""; showProjectSecret = false },
            containerColor = AiriTheme.surface,
            shape = AIRIShapes.xl,
            icon = { Icon(Icons.Outlined.Key, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(28.dp)) },
            title = { Text(stringResource(R.string.secret_project_github_pat), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.secret_project_secret_hint), color = AiriTheme.onSurfaceVariant, fontSize = 13.sp)
                    OutlinedTextField(
                        value = projectSecretText,
                        onValueChange = { projectSecretText = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.secret_project_secret_label)) },
                        placeholder = { Text(stringResource(R.string.secret_manager_key_placeholder), color = AiriTheme.outline, fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                        visualTransformation = if (showProjectSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showProjectSecret = !showProjectSecret }) {
                                Icon(
                                    if (showProjectSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    stringResource(if (showProjectSecret) R.string.secret_manager_hide_key_cd else R.string.secret_manager_show_key_cd),
                                    tint = AiriTheme.onSurfaceVariant
                                )
                            }
                        },
                        shape = AIRIShapes.md,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CosmicAccent,
                            unfocusedBorderColor = AiriTheme.outline,
                            focusedLabelColor = CosmicAccent,
                            focusedTextColor = AiriTheme.onBackground,
                            unfocusedTextColor = AiriTheme.onBackground
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val saved = projectSecretVault.storeProjectSecret(
                            projectId = projectId!!,
                            secretId = "GITHUB_PAT",
                            secretValue = projectSecretText,
                            connectorId = "github"
                        )
                        editingProjectGitHubSecret = false
                        projectSecretText = ""
                        showProjectSecret = false
                        if (saved) projectGitHubConfigured = true
                        scope.launch {
                            snackbar.showSnackbar(context.getString(if (saved) R.string.secret_project_saved else R.string.secret_project_save_failed))
                        }
                    },
                    enabled = projectSecretText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent),
                    shape = AIRIShapes.md
                ) { Text(stringResource(R.string.secret_manager_save), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { editingProjectGitHubSecret = false; projectSecretText = ""; showProjectSecret = false }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            }
        )
    }

    // Delete confirmation dialog
    showDeleteFor?.let { provider ->
        AlertDialog(
            onDismissRequest = { showDeleteFor = null },
            containerColor   = AiriTheme.surface,
            shape            = AIRIShapes.xl,
            icon = {
                Icon(Icons.Outlined.Delete, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
            },
            title = {
                Text(
                    stringResource(R.string.secret_manager_remove_title, provider.displayName),
                    color = AiriTheme.onBackground,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text  = {
                Text(
                    stringResource(R.string.secret_manager_remove_body, provider.displayName),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        keyStore.clearKey(provider)
                        keyStates[provider]?.value = null
                        showDeleteFor = null
                        scope.launch { snackbar.showSnackbar(context.getString(R.string.secret_manager_key_deleted)) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticError),
                    shape  = AIRIShapes.md
                ) { Text(stringResource(R.string.delete), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteFor = null }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            }
        )
    }

    // Edit / set key dialog
    editingProvider?.let { provider ->
        AlertDialog(
            onDismissRequest = { editingProvider = null; editText = ""; showKey = false },
            containerColor   = AiriTheme.surface,
            shape            = AIRIShapes.xl,
            icon = {
                Box(
                    modifier = Modifier.size(40.dp).clip(AIRIShapes.md).background(CosmicAccent.copy(0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Key, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            },
            title = {
                Text(
                    stringResource(R.string.secret_manager_set_key_title, provider.displayName),
                    color = AiriTheme.onBackground,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(R.string.secret_manager_enter_key_hint, provider.displayName),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value              = editText,
                        onValueChange      = { editText = it },
                        singleLine         = true,
                        placeholder        = { Text(stringResource(R.string.secret_manager_key_placeholder), color = AiriTheme.outline, fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions    = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    stringResource(if (showKey) R.string.secret_manager_hide_key_cd else R.string.secret_manager_show_key_cd),
                                    tint = AiriTheme.onSurfaceVariant
                                )
                            }
                        },
                        label  = { Text(stringResource(R.string.secret_manager_api_key_label)) },
                        shape  = AIRIShapes.md,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor   = CosmicAccent,
                            unfocusedBorderColor = AiriTheme.outline,
                            focusedLabelColor    = CosmicAccent,
                            focusedTextColor     = AiriTheme.onBackground,
                            unfocusedTextColor   = AiriTheme.onBackground
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                val cloudGate = com.airi.assistant.ui.components.rememberCloudNoticeGate()
                Button(
                    onClick = {
                        val p = editingProvider ?: return@Button
                        val save = {
                        if (editText.isNotBlank()) {
                            keyStore.saveKey(p, editText.trim())
                            keyStates[p]?.value = editText.trim()
                            scope.launch { snackbar.showSnackbar(context.getString(R.string.secret_manager_key_saved)) }
                        }
                        editingProvider = null; editText = ""; showKey = false
                        }
                        if (p == CloudProvider.BRAVE || editText.isBlank()) save() else cloudGate(save)
                    },
                    enabled = editText.isNotBlank(),
                    colors  = ButtonDefaults.buttonColors(containerColor = CosmicAccent),
                    shape   = AIRIShapes.md
                ) { Text(stringResource(R.string.secret_manager_save), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { editingProvider = null; editText = ""; showKey = false }) {
                    Text(stringResource(R.string.secret_manager_cancel), color = AiriTheme.onSurfaceVariant)
                }
            }
        )
    }

    if (editingSkillSecret) {
        AlertDialog(
            onDismissRequest = { editingSkillSecret = false; skillSecretText = ""; showSkillSecret = false },
            containerColor = AiriTheme.surface,
            shape = AIRIShapes.xl,
            title = { Text(stringResource(R.string.secret_skill_configure), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.secret_skill_description), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                    OutlinedTextField(
                        value = skillIdInput,
                        onValueChange = { skillIdInput = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.secret_skill_id)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = skillSecretIdInput,
                        onValueChange = { skillSecretIdInput = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.secret_skill_secret_id)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = skillSecretText,
                        onValueChange = { skillSecretText = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.secret_skill_value)) },
                        visualTransformation = if (showSkillSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showSkillSecret = !showSkillSecret }) {
                                Icon(
                                    if (showSkillSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                    tint = AiriTheme.onSurfaceVariant,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = skillIdInput.isNotBlank() && skillSecretIdInput.isNotBlank() && skillSecretText.isNotBlank(),
                    onClick = {
                        val skill = skillIdInput.trim().lowercase()
                        val secretId = skillSecretIdInput.trim().uppercase()
                        val saved = projectSecretVault.storeSkillSecret(skill, secretId, skillSecretText)
                        if (saved) {
                            configuredSkillId = skill
                            configuredSkillSecretId = secretId
                            skillSecretConfigured = true
                        }
                        editingSkillSecret = false
                        skillSecretText = ""
                        showSkillSecret = false
                        scope.launch {
                            snackbar.showSnackbar(context.getString(if (saved) R.string.secret_skill_saved else R.string.secret_skill_save_failed))
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent),
                ) { Text(stringResource(R.string.secret_manager_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editingSkillSecret = false; skillSecretText = ""; showSkillSecret = false }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            },
        )
    }

    if (deletingSkillSecret) {
        AlertDialog(
            onDismissRequest = { deletingSkillSecret = false },
            title = { Text(stringResource(R.string.secret_skill_remove)) },
            text = { Text("${configuredSkillId}/${configuredSkillSecretId}") },
            confirmButton = {
                TextButton(onClick = {
                    val removed = projectSecretVault.revokeSkillSecret(configuredSkillId, configuredSkillSecretId)
                    if (removed) skillSecretConfigured = false
                    deletingSkillSecret = false
                    val message = if (removed) R.string.secret_skill_removed else R.string.secret_skill_remove_failed
                    scope.launch { snackbar.showSnackbar(context.getString(message)) }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { deletingSkillSecret = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    Scaffold(
        containerColor = AiriTheme.background,
        snackbarHost   = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Security, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.secret_manager_title), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), tint = AiriTheme.onBackground)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AiriTheme.background)
            )
        }
    ) { padding ->
        if (!screenUnlocked) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Outlined.Lock, null, tint = AiriTheme.primary, modifier = Modifier.size(36.dp))
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.secret_manager_biometric_subtitle),
                    color = AiriTheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = { authenticateThen { screenUnlocked = true } }) {
                    Text(stringResource(R.string.secret_manager_biometric_title))
                }
            }
        } else LazyColumn(
            modifier       = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Surface(
                    shape = AIRIShapes.md,
                    color = CosmicAccent.copy(0.08f),
                    border = BorderStroke(0.5.dp, CosmicAccent.copy(0.20f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Outlined.Lock, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp).padding(top = 1.dp))
                        Text(
                            stringResource(R.string.secret_manager_description),
                            fontSize = 12.sp,
                            color    = AiriTheme.onSurfaceVariant,
                            lineHeight = 17.sp
                        )
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.secret_project_section),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AiriTheme.onBackground
                    )
                    Text(
                        stringResource(R.string.secret_project_description),
                        fontSize = 12.sp,
                        color = AiriTheme.onSurfaceVariant,
                        lineHeight = 17.sp
                    )
                    Surface(
                        shape = AIRIShapes.md,
                        color = AiriTheme.surfaceVariant,
                        border = BorderStroke(0.5.dp, if (projectGitHubConfigured) CosmicAccent.copy(0.22f) else AiriTheme.outline.copy(0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Key,
                                null,
                                tint = AiriTheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.secret_project_github_pat), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = AiriTheme.onBackground)
                                Text(
                                    when {
                                        projectId == null -> stringResource(R.string.secret_project_no_active)
                                        projectGitHubConfigured -> stringResource(R.string.secret_project_configured)
                                        else -> stringResource(R.string.secret_manager_not_set)
                                    },
                                    fontSize = 11.sp,
                                    color = if (projectGitHubConfigured) CosmicAccent.copy(alpha = 0.82f) else AiriTheme.onSurfaceVariant
                                )
                            }
                            if (projectId != null) {
                                TextButton(
                                    onClick = {
                                        authenticateThen {
                                            projectSecretText = ""
                                            showProjectSecret = false
                                            editingProjectGitHubSecret = true
                                        }
                                    }
                                ) {
                                    Text(stringResource(if (projectGitHubConfigured) R.string.secret_project_update else R.string.secret_project_set))
                                }
                                if (projectGitHubConfigured) {
                                    IconButton(onClick = {
                                        authenticateThen { deletingProjectGitHubSecret = true }
                                    }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Outlined.Delete, stringResource(R.string.secret_manager_delete_cd), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = AIRIShapes.md,
                    color = AiriTheme.surfaceVariant,
                    border = BorderStroke(0.5.dp, AiriTheme.outline.copy(0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.secret_skill_section), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground)
                        Text(stringResource(R.string.secret_skill_description), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant, lineHeight = 17.sp)
                        if (configuredSkillId.isNotBlank() && configuredSkillSecretId.isNotBlank()) {
                            Text(
                                text = if (skillSecretConfigured) "$configuredSkillId / $configuredSkillSecretId — ${context.getString(R.string.secret_skill_configured)}"
                                else "$configuredSkillId / $configuredSkillSecretId — ${context.getString(R.string.secret_skill_not_configured)}",
                                fontSize = 12.sp,
                                color = AiriTheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                authenticateThen {
                                    if (configuredSkillId.isNotBlank()) skillIdInput = configuredSkillId
                                    if (configuredSkillSecretId.isNotBlank()) skillSecretIdInput = configuredSkillSecretId
                                    skillSecretText = ""
                                    showSkillSecret = false
                                    editingSkillSecret = true
                                }
                            }) { Text(stringResource(R.string.secret_skill_configure)) }
                            if (skillSecretConfigured) {
                                TextButton(onClick = { authenticateThen { deletingSkillSecret = true } }) {
                                    Text(stringResource(R.string.secret_skill_remove), color = SemanticError)
                                }
                            }
                        }
                    }
                }
            }

            items(providers) { provider ->
                val currentKey = keyStates[provider]?.value
                val isSet      = !currentKey.isNullOrBlank()
                val preview    = if (isSet) "••••••••${currentKey!!.takeLast(4)}" else null

                SecretKeyCard(
                    provider  = provider,
                    isSet     = isSet,
                    preview   = preview,
                    onEdit    = {
                        authenticateThen {
                            editText        = ""
                            showKey         = false
                            editingProvider = provider
                        }
                    },
                    onCopy    = {
                        if (!currentKey.isNullOrBlank()) {
                            authenticateThen {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = ClipData.newPlainText("", currentKey).also { cd ->
                                    // Android 13+: mark clip as sensitive so the system
                                    // does not show a clipboard access toast with the key value
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        cd.description.extras = android.os.PersistableBundle().also {
                                            it.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                        }
                                    }
                                }
                                cm.setPrimaryClip(clip)
                                scope.launch { snackbar.showSnackbar(context.getString(R.string.secret_manager_copied)) }
                            }
                        }
                    },
                    onDelete  = { authenticateThen { showDeleteFor = provider } }
                )
            }
        }
    }
}

@Composable
private fun SecretKeyCard(
    provider: CloudProvider,
    isSet:    Boolean,
    preview:  String?,
    onEdit:   () -> Unit,
    onCopy:   () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape    = AIRIShapes.md,
        color    = AiriTheme.surfaceVariant,
        border   = BorderStroke(0.5.dp, if (isSet) CosmicAccent.copy(0.18f) else AiriTheme.outline.copy(0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(38.dp).clip(AIRIShapes.sm)
                    .background(if (isSet) CosmicAccent.copy(0.14f) else AiriTheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.Key,
                    null,
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(provider.displayName, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = AiriTheme.onBackground)
                Spacer(Modifier.height(2.dp))
                if (isSet && preview != null) {
                    Text(
                        preview,
                        fontSize   = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color      = CosmicAccent.copy(0.80f)
                    )
                } else {
                    Surface(shape = AIRIShapes.xs, color = AiriTheme.outline.copy(0.12f)) {
                        Text(
                            stringResource(R.string.secret_manager_not_set),
                            fontSize = 11.sp,
                            color    = AiriTheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (isSet) {
                    IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.ContentCopy, stringResource(R.string.secret_manager_copy_cd), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Edit, stringResource(R.string.secret_manager_edit_cd), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                if (isSet) {
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.Delete, stringResource(R.string.secret_manager_delete_cd), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
