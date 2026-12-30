package com.airi.assistant.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ai.smartreply.SmartReply
import com.airi.assistant.ui.theme.AIRIAnimations
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme

/**
 * Follow-up cards above the composer, side by side and swiped horizontally; the next card peeks in.
 * A tap sends the request, a long press puts it in the composer to edit first.
 */
@OptIn(ExperimentalFoundationApi::class)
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
    val sendLabel = stringResource(R.string.smart_reply_send)
    val editLabel = stringResource(R.string.smart_reply_edit)
    AnimatedVisibility(
        visibleState = enterState,
        enter = fadeIn(tween(AIRIAnimations.NORMAL)) + expandVertically(tween(AIRIAnimations.NORMAL)),
    ) {
        Row(
            modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                replies.forEach { reply ->
                    Box(
                        modifier = Modifier
                            .width(264.dp)
                            .height(88.dp)
                            .clip(AIRIShapes.lg)
                            .border(1.dp, AiriTheme.outline.copy(alpha = 0.35f), AIRIShapes.lg)
                            .combinedClickable(
                                role = Role.Button,
                                onClickLabel = sendLabel,
                                onLongClickLabel = editLabel,
                                onClick = { onSend(reply) },
                                onLongClick = { onEdit(reply) },
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides chatTextDirection(reply.prompt)) {
                            Text(
                                text = reply.prompt,
                                color = AiriTheme.onSurface.copy(alpha = 0.9f),
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.smart_reply_dismiss),
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
