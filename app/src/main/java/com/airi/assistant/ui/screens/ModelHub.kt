package com.airi.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.airi.assistant.R
import com.airi.assistant.execution.modelcenter.PriceStatus
import com.airi.assistant.execution.modelcenter.ProviderModelDescriptor
import com.airi.assistant.ui.theme.*

/** Music, speech, image, video, embedding, robotics and batch-only ids cannot hold a chat. */
private val NON_CHAT = Regex("lyria|tts|transcribe|imagen|-image|veo|embed|robotics|computer-use|aqa|native-audio|-live|whisper|:batch")

internal fun ProviderModelDescriptor.isChatModel(): Boolean = !NON_CHAT.containsMatchIn(modelId.lowercase())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPickerSheet(
    title: String,
    models: List<ProviderModelDescriptor>,
    selectedModelId: String,
    note: String?,
    onRefresh: () -> Unit,
    onPick: (ProviderModelDescriptor) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var freeOnly by remember { mutableStateOf(false) }
    val chatModels = remember(models) { models.filter { it.isChatModel() } }
    val shown = remember(chatModels, query, freeOnly) {
        chatModels.filter {
            (!freeOnly || it.pricing.status == PriceStatus.FREE) &&
                (query.isBlank() || it.modelId.contains(query.trim(), true) || it.displayName.contains(query.trim(), true))
        }
    }

    // Grouped by family; the selected model's group comes first.
    val groups = remember(shown, selectedModelId) {
        shown.groupBy { modelFamily(it.modelId) }.toList()
            .sortedByDescending { (_, list) -> list.any { it.modelId == selectedModelId } }
    }

    // A half-expanded state makes the sheet and the list compete for the same drag.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = AiriTheme.surface) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.model_hub_refresh))
                }
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AiriTheme.onSurfaceVariant) }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.model_hub_search)) },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true,
                shape = AIRIShapes.xl,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = freeOnly,
                    onClick = { freeOnly = !freeOnly },
                    label = { Text(stringResource(R.string.model_hub_free)) },
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (shown.isEmpty() && models.isNotEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.model_hub_empty),
                            color = AiriTheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                groups.forEach { (family, list) ->
                    item(key = "family:$family", contentType = "header") {
                        Text(
                            family,
                            style = MaterialTheme.typography.labelLarge,
                            color = CosmicAccent,
                            modifier = Modifier.padding(top = 10.dp, start = 4.dp),
                        )
                    }
                    items(list, key = { it.identity }, contentType = { "model" }) { model ->
                        val price = when (model.pricing.status) {
                            PriceStatus.FREE -> stringResource(R.string.model_hub_free)
                            PriceStatus.PAID -> stringResource(R.string.model_hub_paid)
                            PriceStatus.UNKNOWN -> null
                        }
                        ModelRow(
                            name = prettyModelName(model.displayName, model.modelId),
                            id = model.modelId,
                            price = price,
                            selected = selectedModelId == model.modelId,
                            onClick = { onPick(model) },
                        )
                    }
                }
            }
        }
    }
}

private fun modelFamily(modelId: String): String =
    modelId.substringAfterLast('/').substringBefore('-').substringBefore(':')
        .replaceFirstChar { it.uppercase() }

/** Providers often repeat the raw id as the name; turn it into words. */
internal fun prettyModelName(displayName: String, modelId: String): String {
    if (displayName != modelId) return displayName
    return modelId.substringAfterLast('/').substringBefore(':').split('-', '_')
        .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
}

@Composable
private fun ModelRow(name: String, id: String, price: String?, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = AIRIShapes.md,
        color = AiriCard,
        border = if (selected) BorderStroke(1.dp, CosmicAccent) else null,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    id,
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                    color = AiriTheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            price?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = AiriTheme.onSurfaceVariant) }
            if (selected) Icon(Icons.Outlined.Check, null, tint = CosmicAccent)
        }
    }
}
