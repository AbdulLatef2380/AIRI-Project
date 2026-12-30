package com.airi.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme

internal data class ReplyAction(val icon: ImageVector, val label: Int, val run: () -> Unit)

/**
 * AIRI's menu for one reply. It reads from the reply outwards: the words being acted on, what AIRI
 * can do with them next, then the tools that move them elsewhere. Neutral like the rest of the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiriReplySheet(
    reply: String,
    followUps: List<ReplyAction>,
    tools: List<ReplyAction>,
    exports: List<ReplyAction>,
    feedback: Int,
    onFeedback: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var vote by remember { mutableStateOf(feedback) }
    val excerpt = remember(reply) { plainExcerpt(reply) }
    fun act(action: ReplyAction) { onDismiss(); action.run() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = AiriTheme.surface,
        contentColor = AiriTheme.onBackground,
        shape = AIRIShapes.xl,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // The reply itself, marked by AIRI, so it is clear what the actions apply to.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(
                    painterResource(R.mipmap.ic_launcher_foreground),
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier.size(32.dp),
                )
                Text(
                    excerpt,
                    Modifier.weight(1f),
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = AiriTheme.onSurfaceVariant,
                )
            }

            if (followUps.isNotEmpty()) {
                Section(R.string.reply_ask_airi) {
                    followUps.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { OutlinedAction(it, Modifier.weight(1f)) { act(it) } }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            // One strip, equal shares: the everyday tools stay under the thumb.
            Surface(shape = AIRIShapes.lg, color = AiriTheme.surfaceVariant) {
                Row(Modifier.fillMaxWidth().padding(4.dp)) {
                    tools.forEach { action ->
                        Column(
                            Modifier.weight(1f).clip(AIRIShapes.md)
                                .clickable(role = Role.Button) { act(action) }
                                .heightIn(min = 64.dp).padding(horizontal = 2.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(action.icon, null, Modifier.size(22.dp))
                            Text(
                                stringResource(action.label),
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                maxLines = 2,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            if (exports.isNotEmpty()) {
                Section(R.string.reply_save_chat) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        exports.forEach { OutlinedAction(it, Modifier.weight(1f)) { act(it) } }
                    }
                }
            }

            HorizontalDivider(color = AiriTheme.outline)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.reply_rate),
                    Modifier.weight(1f),
                    fontSize = 13.sp,
                    color = AiriTheme.onSurfaceVariant,
                )
                listOf(true, false).forEach { liked ->
                    val on = vote == if (liked) 1 else -1
                    IconButton(onClick = { vote = if (liked) 1 else -1; onFeedback(liked) }) {
                        Icon(
                            when {
                                liked && on -> Icons.Filled.ThumbUp
                                liked -> Icons.Outlined.ThumbUp
                                on -> Icons.Filled.ThumbDown
                                else -> Icons.Outlined.ThumbDown
                            },
                            stringResource(if (liked) R.string.reply_like else R.string.reply_dislike),
                            tint = if (on) AiriTheme.onBackground else AiriTheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(title),
            Modifier.semantics { heading() },
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        content()
    }
}

@Composable
private fun OutlinedAction(action: ReplyAction, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        shape = AIRIShapes.md,
        color = AiriTheme.surface,
        border = BorderStroke(1.dp, AiriTheme.outline),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(action.icon, null, Modifier.size(19.dp), tint = AiriTheme.onSurfaceVariant)
            Text(stringResource(action.label), fontSize = 14.sp, lineHeight = 18.sp)
        }
    }
}

/** The start of the reply without Markdown marks, which only add noise in a two-line quote. */
private fun plainExcerpt(reply: String): String = reply.take(400)
    .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
    .replace(Regex("(?m)^\\s*(#{1,6}|[-*+>]|\\d+\\.)\\s+"), "")
    .replace(Regex("[*_`|]+"), "")
    .replace(Regex("\\s+"), " ")
    .trim()
