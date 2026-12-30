package com.airi.assistant.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.airi.assistant.R
import com.airi.assistant.attachments.APP_TEXT_LIMIT
import com.airi.assistant.attachments.AppOptions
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
internal fun AppTemplateGallery(
    initialId: String,
    initialName: String,
    onUse: (AppTemplate, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var openedId by rememberSaveable { mutableStateOf(initialId) }
    var name by rememberSaveable { mutableStateOf(initialName) }
    var phone by rememberSaveable { mutableStateOf("") }
    // Three products, each a name followed by its price.
    var products by rememberSaveable { mutableStateOf(ArrayList(List(6) { "" })) }
    val digits = SitePhone.normalize(phone)
    val options = AppOptions(name, digits.orEmpty(), products.chunked(2).map { it[0] to it[1] })
    fun edit(index: Int, value: String) {
        products = ArrayList(products).also { it[index] = value }
    }
    val opened = AppTemplate.entries.firstOrNull { it.id == openedId }
    val context = LocalContext.current
    val language = templateLanguage()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null && opened != null) {
            runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(opened.zip(language, options)) } }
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
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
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
                                Text(item.title(language), color = AiriTheme.onSurface)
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
                Text(opened.title(language), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(APP_TEXT_LIMIT) },
                    label = { Text(stringResource(R.string.creation_app_name)) },
                    placeholder = { Text(opened.title(language)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (opened == AppTemplate.STORE) {
                    Text(stringResource(R.string.creation_store_products), style = MaterialTheme.typography.titleSmall)
                    repeat(3) { i ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = products[i * 2],
                                onValueChange = { edit(i * 2, it.take(APP_TEXT_LIMIT)) },
                                label = { Text(stringResource(R.string.creation_product_name, i + 1)) },
                                singleLine = true,
                                modifier = Modifier.weight(2f),
                            )
                            OutlinedTextField(
                                value = products[i * 2 + 1],
                                onValueChange = { typed ->
                                    // Any script's digits are stored as ASCII ones.
                                    edit(i * 2 + 1, typed.filter { it.isDigit() }.map { Character.digit(it, 10) }.joinToString("").take(6))
                                },
                                label = { Text(stringResource(R.string.creation_product_price)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it.take(24) },
                        label = { Text(stringResource(R.string.creation_site_phone)) },
                        isError = digits == null,
                        supportingText = {
                            Text(
                                stringResource(
                                    if (digits == null) R.string.creation_site_phone_error
                                    else R.string.creation_site_phone_hint,
                                ),
                            )
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(R.string.creation_zip_only_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = AiriTheme.onSurfaceVariant,
                    )
                }
                FileTree(opened.files().keys.toList())
                Button(onClick = { onUse(opened, name.trim()) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.creation_change_project))
                }
                OutlinedButton(onClick = { save.launch("${opened.id}.zip") }, enabled = digits != null, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.creation_save_project))
                }
            }
        }
    }
}
