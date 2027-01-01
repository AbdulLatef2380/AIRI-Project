package com.airi.assistant.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.airi.assistant.R
import com.airi.assistant.ui.theme.*

private val notificationGroups = listOf(
    R.string.notif_group_needs to listOf(
        Triple("agent_approvals", R.string.notif_ch_approvals, Icons.Outlined.TaskAlt)
    ),
    R.string.notif_group_work to listOf(
        Triple("agent_runs", R.string.notif_ch_runs, Icons.Outlined.AutoAwesome),
        Triple("airi_tasks_channel", R.string.notif_ch_background, Icons.Outlined.Sync),
        Triple("airi_tasks", R.string.notif_ch_tasks, Icons.Outlined.Checklist),
        Triple("airi_generation", R.string.notif_ch_generation, Icons.Outlined.Bolt),
        Triple("airi_model_downloads", R.string.notif_ch_downloads, Icons.Outlined.Download)
    ),
    R.string.notif_group_system to listOf(
        Triple("airi_reminders", R.string.notif_ch_reminders, Icons.Outlined.Alarm),
        Triple("airi_reengagement", R.string.notif_ch_reengage, Icons.Outlined.History),
        Triple("airi_general", R.string.notif_ch_general, Icons.Outlined.Notifications),
        Triple("airi_resource_alerts", R.string.notif_ch_resources, Icons.Outlined.Memory),
        Triple("airi_voice_channel", R.string.notif_ch_voice, Icons.Outlined.Mic),
        Triple("airi_hotword", R.string.notif_ch_hotword, Icons.Outlined.Hearing),
        Triple("airi_wake_detected", R.string.notif_ch_wake, Icons.Outlined.RecordVoiceOver),
        Triple("airi_screen_share", R.string.notif_ch_share, Icons.Outlined.ScreenShare),
        Triple("airi_computer_use", R.string.notif_ch_computer, Icons.Outlined.TouchApp)
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember(context) { NotificationManagerCompat.from(context) }
    var refresh by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val enabled = remember(refresh) { manager.areNotificationsEnabled() }

    fun openSettings(channel: String? = null) {
        val intent = if (Build.VERSION.SDK_INT >= 26) {
            Intent(if (channel == null) Settings.ACTION_APP_NOTIFICATION_SETTINGS else Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .apply { channel?.let { putExtra(Settings.EXTRA_CHANNEL_ID, it) } }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
        }
        context.startActivity(intent)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) refresh++ else openSettings()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.notif_title), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold) },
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
                SettingsSurface {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(painterResource(R.drawable.airi_atom), null, Modifier.size(96.dp))
                        Text(
                            stringResource(if (enabled) R.string.notif_on_banner else R.string.notif_off_banner),
                            fontSize = 14.sp, color = AiriTheme.onBackground
                        )
                        if (!enabled) TextButton(onClick = {
                            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else openSettings()
                        }) { Text(stringResource(R.string.notif_allow)) }
                    }
                }
            }
            items(notificationGroups) { (title, channels) ->
                SettingsSurface {
                    Text(stringResource(title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground)
                    channels.forEach { (id, label, icon) ->
                        val channel = remember(refresh) { manager.getNotificationChannelCompat(id) }
                        val status = when {
                            !enabled || channel?.importance == NotificationManagerCompat.IMPORTANCE_NONE -> R.string.notif_status_off
                            channel == null -> R.string.notif_status_unused
                            else -> R.string.notif_status_on
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable { openSettings(channel?.id) }.padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(icon, null, tint = CosmicAccent, modifier = Modifier.size(20.dp))
                            Text(stringResource(label), Modifier.weight(1f), fontSize = 14.sp, color = AiriTheme.onBackground)
                            Text(stringResource(status), fontSize = 12.sp,
                                color = if (status == R.string.notif_status_on) SemanticSuccess else AiriTheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
