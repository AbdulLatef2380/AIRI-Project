package com.airi.assistant.ui.screens

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ai.smartreply.SmartReply
import com.airi.assistant.ui.theme.AIRIAnimations
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme

/**
 * Compact follow-up chips shown above the composer after an answer.
 *
 * One tap on the label sends the full request; the pencil puts it in the composer to edit first;
 * the close button hides the row. Chips are single-line pills (about 40 dp tall) so they no longer
 * take a large part of a small screen; the complete request stays available to screen readers.
 */
@Composable
fun SmartReplyBar(
    replies: List<SmartReply>,
    onSend: (SmartReply) -> Unit,
    onEdit: (SmartReply) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (replies.isEmpty()) return
    val enterState = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = enterState,
        enter = fadeIn(tween(AIRIAnimations.NORMAL)) + expandVertically(tween(AIRIAnimations.NORMAL)),
    ) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                replies.forEach { reply ->
                    SmartReplyChip(
                        reply = reply,
                        onSend = { onSend(reply) },
                        onEdit = { onEdit(reply) },
                    )
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.smart_reply_dismiss),
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SmartReplyChip(reply: SmartReply, onSend: () -> Unit, onEdit: () -> Unit) {
    val sendLabel = stringResource(R.string.smart_reply_send)
    val editLabel = stringResource(R.string.smart_reply_edit)
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(AIRIShapes.pill)
            .background(AiriTheme.surfaceVariant.copy(alpha = 0.78f))
            .border(1.dp, AiriTheme.outline.copy(alpha = 0.32f), AIRIShapes.pill),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clickable(onClickLabel = sendLabel, role = Role.Button, onClick = onSend)
                .semantics { contentDescription = reply.prompt }
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = AiriTheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            CompositionLocalProvider(LocalLayoutDirection provides chatTextDirection(reply.label)) {
                Text(
                    text = reply.label,
                    color = AiriTheme.onSurface,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 200.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clickable(onClickLabel = editLabel, role = Role.Button, onClick = onEdit)
                .semantics { contentDescription = editLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = null,
                tint = AiriTheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

private data class Starter(
    val icon: ImageVector,
    @StringRes val label: Int,
    @StringRes val prompt: Int,
)

private val STARTERS = listOf(
    Starter(Icons.Outlined.AutoAwesome, R.string.starter_capabilities_label, R.string.starter_capabilities_prompt),
    Starter(Icons.Outlined.Event, R.string.starter_plan_label, R.string.starter_plan_prompt),
    Starter(Icons.Outlined.Lightbulb, R.string.starter_explain_label, R.string.starter_explain_prompt),
    Starter(Icons.Outlined.Edit, R.string.starter_write_label, R.string.starter_write_prompt),
)

/**
 * Four self-contained starting points for an empty chat, in a 2x2 grid. Each one asks AIRI to
 * begin by asking the person what it needs, so a single tap is enough to start a useful turn.
 */
@Composable
fun StarterSuggestions(onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        STARTERS.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pair.forEach { starter ->
                    StarterChip(starter = starter, onPick = onPick, modifier = Modifier.weight(1f))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StarterChip(starter: Starter, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(starter.label)
    val prompt = stringResource(starter.prompt)
    Row(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(AIRIShapes.md)
            .background(AiriTheme.surfaceVariant.copy(alpha = 0.78f))
            .border(1.dp, AiriTheme.outline.copy(alpha = 0.32f), AIRIShapes.md)
            .clickable(role = Role.Button) { onPick(prompt) }
            .semantics { contentDescription = prompt }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = starter.icon,
            contentDescription = null,
            tint = AiriTheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = AiriTheme.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
