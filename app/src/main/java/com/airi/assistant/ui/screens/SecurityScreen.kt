package com.airi.assistant.ui.screens

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.airi.assistant.R
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.security.SecurityPrefs
import com.airi.assistant.ui.theme.*
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.functions.FirebaseFunctions

/** Returns a function that runs [action] after the device credential is confirmed. */
@Composable
private fun rememberDeviceAuth(): ((() -> Unit) -> Unit)? {
    val context = LocalContext.current
    val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) pending?.invoke()
        pending = null
    }
    if (!keyguard.isDeviceSecure) return null
    val title = stringResource(R.string.sec_confirm)
    return { action ->
        @Suppress("DEPRECATION")
        val intent = keyguard.createConfirmDeviceCredentialIntent(title, null)
        if (intent != null) { pending = action; launcher.launch(intent) }
    }
}

private object LockState {
    var unlocked by mutableStateOf(false)
    var stoppedAt = 0L
}

@Composable
fun AppLockGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val auth = rememberDeviceAuth()
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && LockState.unlocked) LockState.stoppedAt = SystemClock.elapsedRealtime()
            if (event == Lifecycle.Event.ON_START && LockState.stoppedAt > 0 &&
                SystemClock.elapsedRealtime() - LockState.stoppedAt > 30_000) LockState.unlocked = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    Box(Modifier.fillMaxSize()) {
        content()
        if (auth != null && SecurityPrefs.appLock(context) && !LockState.unlocked) {
            BackHandler { (context as? Activity)?.moveTaskToBack(true) }
            Column(
                Modifier.fillMaxSize().background(AiriTheme.background).pointerInput(Unit) { detectTapGestures { } },
                Arrangement.Center, Alignment.CenterHorizontally
            ) {
                Image(painterResource(R.drawable.airi_atom), null, Modifier.size(135.dp))
                Button(onClick = { auth { LockState.unlocked = true; LockState.stoppedAt = 0 } }) {
                    Text(stringResource(R.string.sec_unlock))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val auth = rememberDeviceAuth()
    var appLock by remember { mutableStateOf(SecurityPrefs.appLock(context)) }
    var lockdown by remember { mutableStateOf(SecurityPrefs.lockdown) }
    val flow = remember { ServiceLocator.auditRepository.observeRecent(50) }
    val logs by flow.collectAsState(initial = emptyList())

    var confirmAll by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val signedIn = remember { ServiceLocator.authService.isSignedIn() }
    var signedOut by remember { mutableStateOf(false) }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text(stringResource(R.string.sec_all)) },
        text = { Text(stringResource(R.string.sec_all_detail)) },
        confirmButton = {
            TextButton(onClick = {
                confirmAll = false; busy = true; failed = false
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
                FirebaseFunctions.getInstance().getHttpsCallable("signOutEverywhere").call().addOnCompleteListener {
                    busy = false
                    if (it.isSuccessful) { ServiceLocator.authService.signOut(); signedOut = true } else failed = true
                }
            }) { Text(stringResource(R.string.sec_all), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text(stringResource(R.string.sec_cancel)) } }
    )

    @Composable
    fun Toggle(title: Int, detail: Int, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
        SettingsSurface {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground)
                    Text(stringResource(detail), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant)
                }
                Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.sec_title), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), tint = AiriTheme.onBackground)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        },
        containerColor = AiriTheme.background
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            item {
                Toggle(R.string.sec_lock, if (auth == null) R.string.sec_no_credential else R.string.sec_lock_detail, appLock, auth != null) { on ->
                    auth?.invoke {
                        SecurityPrefs.setAppLock(context, on)
                        appLock = on
                        LockState.unlocked = true
                    }
                }
            }
            item {
                Toggle(R.string.sec_lockdown, R.string.sec_lockdown_detail, lockdown, true) { on ->
                    val apply = { SecurityPrefs.setLockdown(context, on); lockdown = on }
                    if (!on && auth != null) auth(apply) else apply()
                }
            }
            if (signedIn && !signedOut) item {
                SettingsSurface {
                    SettingsActionRow(
                        label = stringResource(R.string.sec_all),
                        sublabel = if (failed) stringResource(R.string.sec_all_failed) else "",
                        destructive = true,
                        onClick = { if (!busy) confirmAll = true }
                    )
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            item { Text(stringResource(R.string.sec_log), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground) }
            if (logs.isEmpty()) item { Text(stringResource(R.string.sec_log_empty), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant) }
            items(logs) { entry ->
                SettingsSurface {
                    Text(entry.tag, fontSize = 12.sp, color = CosmicAccent)
                    Text(entry.message, fontSize = 12.sp, color = AiriTheme.onSurfaceVariant, maxLines = 3)
                }
            }
        }
    }
}
