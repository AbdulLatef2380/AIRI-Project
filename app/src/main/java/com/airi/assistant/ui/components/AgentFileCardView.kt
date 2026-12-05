package com.airi.assistant.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.airi.assistant.agent.loop.tool.AgentFileCard
import com.airi.assistant.agent.loop.tool.AgentFileExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Agent-written files use the same projection as chat attachments and artifacts. */
@Composable
fun AgentFileCards(
    cards: List<AgentFileCard>,
    modifier: Modifier = Modifier,
) {
    if (cards.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.forEach { card ->
            key("${card.fileName}\u0000${card.sizeBytes}\u0000${card.kind}") { AgentFileCardView(card) }
        }
    }
}

@Composable
private fun AgentFileCardView(card: AgentFileCard) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    UnifiedAttachmentItemCard(
        item = card.toAttachmentPresentationItem(),
        onOpen = { launchChooser(context, AgentFileExporter.openIntent(context, card)) },
        onDownload = { scope.launch { saveFile(context, card) } },
        onShare = { launchChooser(context, AgentFileExporter.shareIntent(context, card)) },
    )
}

private suspend fun saveFile(context: Context, card: AgentFileCard) {
    val result = withContext(Dispatchers.IO) { AgentFileExporter.saveToDownloads(context, card) }
    val message = when (result) {
        AgentFileExporter.SaveResult.SAVED -> context.getString(com.airi.assistant.R.string.agent_file_saved_downloads, card.fileName)
        AgentFileExporter.SaveResult.UNAVAILABLE -> context.getString(com.airi.assistant.R.string.agent_file_save_use_share)
        AgentFileExporter.SaveResult.FAILED -> context.getString(com.airi.assistant.R.string.agent_file_save_failed)
    }
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
}

private fun launchChooser(context: Context, intent: Intent?) {
    if (intent == null) {
        Toast.makeText(context, context.getString(com.airi.assistant.R.string.agent_file_missing), Toast.LENGTH_SHORT).show()
        return
    }
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(com.airi.assistant.R.string.agent_file_action_failed), Toast.LENGTH_SHORT).show()
    }
}
