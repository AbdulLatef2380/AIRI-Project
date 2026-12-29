package com.airi.assistant.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.airi.assistant.R
import com.airi.assistant.attachments.AppTemplate
import com.airi.assistant.ui.theme.AiriTheme

private fun AppTemplate.icon(): ImageVector = when (this) {
    AppTemplate.TODO -> Icons.Outlined.Checklist
    AppTemplate.NOTES -> Icons.Outlined.EditNote
    AppTemplate.EXPENSES -> Icons.Outlined.Payments
    AppTemplate.STORE -> Icons.Outlined.Storefront
}

private fun AppTemplate.description(): Int = when (this) {
    AppTemplate.TODO -> R.string.creation_project_todo_desc
    AppTemplate.NOTES -> R.string.creation_project_notes_desc
    AppTemplate.EXPENSES -> R.string.creation_project_expenses_desc
    AppTemplate.STORE -> R.string.creation_project_store_desc
}

/** Ready projects: pick one, see its files, then save it or start your request from it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppTemplateGallery(onUse: (AppTemplate) -> Unit, onDismiss: () -> Unit) {
    var openedId by rememberSaveable { mutableStateOf("") }
    val opened = AppTemplate.entries.firstOrNull { it.id == openedId }
    val context = LocalContext.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null && opened != null) {
            runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(opened.zip()) } }
                .onFailure {
                    android.widget.Toast.makeText(context, R.string.creation_save_failed, android.widget.Toast.LENGTH_LONG).show()
                }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (opened == null) {
                Text(stringResource(R.string.creation_projects), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.creation_projects_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.onSurfaceVariant,
                )
                AppTemplate.entries.forEach { item ->
                    Surface(
                        onClick = { openedId = item.id },
                        modifier = Modifier.fillMaxWidth(),
                        shape = AiriTightShape,
                        color = AiriTheme.onSurface.copy(alpha = 0.06f),
                    ) {
                        Row(
                            Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(item.icon(), contentDescription = null, tint = AiriTheme.onSurface)
                            Column(Modifier.weight(1f)) {
                                Text(item.title, color = AiriTheme.onSurface)
                                Text(
                                    stringResource(item.description()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AiriTheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            } else {
                TextButton(onClick = { openedId = "" }) { Text(stringResource(R.string.creation_all_templates)) }
                Text(opened.title, style = MaterialTheme.typography.titleMedium)
                FileTree(opened.files().keys.toList())
                Button(onClick = { onUse(opened) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.creation_change_project))
                }
                OutlinedButton(onClick = { save.launch("${opened.id}.zip") }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.creation_save_project))
                }
            }
        }
    }
}
