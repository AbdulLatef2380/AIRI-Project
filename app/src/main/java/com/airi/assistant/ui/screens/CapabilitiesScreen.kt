package com.airi.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.agent.loop.tool.PlatformCapabilitySnapshot
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.viewmodel.ChatViewModel

/** Read-only diagnostic surface; it never performs probes, authorization, or execution. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CapabilitiesScreen(viewModel: ChatViewModel, onBack: () -> Unit) {
    val snapshot by viewModel.latestPlatformCapabilitySnapshot.collectAsStateWithLifecycle()
    Scaffold(
        containerColor = AiriTheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.capabilities_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        val entries = snapshot?.entries.orEmpty()
        if (entries.isEmpty()) {
            Text(
                text = stringResource(R.string.capabilities_empty),
                modifier = Modifier.padding(padding).padding(24.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Text(
                        text = stringResource(R.string.capabilities_disclaimer),
                        modifier = Modifier.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                items(entries, key = { "${it.family}:${it.id}" }) { entry -> CapabilityCard(entry) }
            }
        }
    }
}

@Composable
private fun CapabilityCard(entry: PlatformCapabilitySnapshot.Entry) {
    val description = buildString {
        append(entry.status)
        append(" · ")
        append(entry.family.name.lowercase())
        append(" · ")
        append(entry.freshness.name.lowercase())
        entry.detail?.takeIf { it.isNotBlank() }?.let { append(" — ").append(it) }
        entry.nextAction?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
    }
    Card(
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${entry.id}: $description" },
        colors = CardDefaults.cardColors(containerColor = AiriTheme.surface),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text(entry.id, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text(entry.status, style = MaterialTheme.typography.labelMedium)
            }
            Text(description, style = MaterialTheme.typography.bodySmall)
            Text(
                text = stringResource(R.string.capabilities_source, entry.source),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
