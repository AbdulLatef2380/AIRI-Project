package com.airi.assistant.ui.screens

import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import com.airi.assistant.R
import com.airi.assistant.accessibility.security.AppAllowlist
import com.airi.assistant.accessibility.security.AppAllowlistStore
import com.airi.assistant.accessibility.security.SensitiveApps
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class InstalledApp(val packageName: String, val label: String)

/**
 * Settings → "Apps AIRI can use" (audit 10.5).
 *
 * The person decides where AIRI may read and operate. Protected apps (banking, payments, password
 * managers, 2FA, health, government) are not listed at all: they can never be enabled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppAccessSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AppAllowlistStore.get(context) }
    val snapshot by store.state.collectAsState()
    var query by remember { mutableStateOf("") }

    val apps by produceState<List<InstalledApp>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { loadLaunchableApps(context) }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AiriTheme.background.copy(alpha = 0.65f)
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            tint = AiriTheme.onBackground
                        )
                    }
                },
                title = {
                    Text(
                        stringResource(R.string.app_access_title),
                        fontWeight = FontWeight.Bold,
                        color = AiriTheme.onBackground
                    )
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsSurface {
                SettingsCategoryHeader(
                    icon = Icons.Outlined.Apps,
                    title = stringResource(R.string.app_access_title)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.app_access_ask_first_title),
                            fontSize = 14.sp,
                            color = AiriTheme.onSurface
                        )
                        Text(
                            stringResource(R.string.app_access_ask_first_summary),
                            fontSize = 11.sp,
                            color = AiriTheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = snapshot.mode == AppAllowlist.Mode.ASK_FIRST,
                        onCheckedChange = { on ->
                            store.setMode(if (on) AppAllowlist.Mode.ASK_FIRST else AppAllowlist.Mode.OPEN)
                        }
                    )
                }
                Text(
                    text = stringResource(R.string.app_access_protected_note),
                    fontSize = 11.sp,
                    color = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(60) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.app_access_search_hint)) },
                shape = AIRIShapes.md,
                modifier = Modifier.fillMaxWidth()
            )

            val list = apps
            val filtered = remember(list, query) {
                val q = query.trim().lowercase()
                list.orEmpty().filter { q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.contains(q) }
            }
            when {
                list == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                filtered.isEmpty() -> Text(
                    stringResource(R.string.app_access_empty),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp)
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        // Reading the snapshot here keeps the row in sync with every toggle.
                        val verdict = verdictFor(app.packageName, snapshot)
                        AppAccessRow(
                            app = app,
                            verdict = verdict,
                            status = stringResource(statusRes(app.packageName, snapshot, verdict)),
                            onToggle = { on -> if (on) store.allow(app.packageName) else store.block(app.packageName) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppAccessRow(
    app: InstalledApp,
    verdict: AppAllowlist.Verdict,
    status: String,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(app.label, fontSize = 14.sp, color = AiriTheme.onSurface, maxLines = 1)
            Text(status, fontSize = 11.sp, color = AiriTheme.onSurfaceVariant, maxLines = 1)
        }
        Switch(
            checked = verdict == AppAllowlist.Verdict.ALLOWED,
            onCheckedChange = onToggle
        )
    }
}

/** Same decision the gateway takes, computed from the snapshot the screen is already observing. */
private fun verdictFor(pkg: String, snapshot: AppAllowlistStore.Snapshot): AppAllowlist.Verdict = when {
    pkg in snapshot.blocked -> AppAllowlist.Verdict.BLOCKED
    pkg in snapshot.allowed || AppAllowlist.isDefaultAllowed(pkg) -> AppAllowlist.Verdict.ALLOWED
    snapshot.mode == AppAllowlist.Mode.OPEN -> AppAllowlist.Verdict.ALLOWED
    else -> AppAllowlist.Verdict.UNKNOWN
}

private fun statusRes(pkg: String, snapshot: AppAllowlistStore.Snapshot, verdict: AppAllowlist.Verdict): Int = when {
    verdict == AppAllowlist.Verdict.BLOCKED -> R.string.app_access_status_blocked
    pkg in snapshot.allowed -> R.string.app_access_status_allowed
    AppAllowlist.isDefaultAllowed(pkg) -> R.string.app_access_status_default
    verdict == AppAllowlist.Verdict.ALLOWED -> R.string.app_access_status_open
    else -> R.string.app_access_status_ask
}

private fun loadLaunchableApps(context: android.content.Context): List<InstalledApp> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return runCatching {
        pm.queryIntentActivities(launcher, 0)
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName?.lowercase() ?: return@mapNotNull null
                if (pkg == context.packageName.lowercase()) return@mapNotNull null
                if (SensitiveApps.isReadDenied(pkg) || SensitiveApps.isActionDenied(pkg)) return@mapNotNull null
                InstalledApp(pkg, info.loadLabel(pm).toString().ifBlank { pkg })
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }.getOrDefault(emptyList())
}
