package com.airi.assistant.ui.screens

import androidx.compose.foundation.clickable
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

    ModalBottomSheet(onDismissRequest = onDismiss) {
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
            LazyColumn(Modifier.weight(1f)) {
                if (shown.isEmpty() && models.isNotEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.model_hub_empty),
                            color = AiriTheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                items(shown, key = { it.identity }) { model ->
                    val price = when (model.pricing.status) {
                        PriceStatus.FREE -> stringResource(R.string.model_hub_free)
                        PriceStatus.PAID -> stringResource(R.string.model_hub_paid)
                        PriceStatus.UNKNOWN -> null
                    }
                    ModelRow(
                        name = model.displayName,
                        detail = listOfNotNull(model.modelId, price).joinToString("، "),
                        selected = selectedModelId == model.modelId,
                        onClick = { onPick(model) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelRow(name: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = AiriTheme.onSurfaceVariant)
        }
        if (selected) Icon(Icons.Outlined.Check, null, tint = CosmicAccent)
    }
}
