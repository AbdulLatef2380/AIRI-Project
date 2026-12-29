package com.airi.assistant.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriLive
import com.airi.assistant.ui.theme.AiriTheme
import kotlinx.coroutines.delay

internal data class ReplyAction(val icon: ImageVector, val label: Int, val run: () -> Unit)

/** AIRI's reply menu: a preview, quick round actions, then the longer ones as rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiriReplySheet(
    preview: String,
    quick: List<ReplyAction>,
    rows: List<ReplyAction>,
    feedback: Int,
    onFeedback: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var vote by remember { mutableStateOf(feedback) }
    fun act(action: ReplyAction) { onDismiss(); action.run() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = AiriTheme.surface,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 24.dp)
        ) {
            Box(Modifier.width(56.dp).height(3.dp).background(Brush.horizontalGradient(listOf(AiriLive, Color(0xFF9B6BFF)))))
            Text("AIRI", Modifier.padding(top = 10.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AiriTheme.onBackground) // i18n-ok: brand name
            Text(preview, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = AiriTheme.onSurfaceVariant)

            Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                quick.forEachIndexed { index, action ->
                    Column(
                        Modifier.weight(1f).appear(index).clip(RoundedCornerShape(20.dp)).clickable { act(action) }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(56.dp).clip(CircleShape)
                                .background(Brush.linearGradient(listOf(AiriLive.copy(alpha = .28f), Color(0xFF9B6BFF).copy(alpha = .18f)))),
                            contentAlignment = Alignment.Center,
                        ) { Icon(action.icon, null, tint = AiriTheme.onBackground) }
                        Text(stringResource(action.label), Modifier.padding(top = 6.dp), fontSize = 12.sp, textAlign = TextAlign.Center, color = AiriTheme.onBackground)
                    }
                }
            }

            Surface(shape = RoundedCornerShape(22.dp), color = AiriTheme.background, border = BorderStroke(1.dp, AiriTheme.outline)) {
                Column {
                    rows.forEachIndexed { index, action ->
                        Row(
                            Modifier.fillMaxWidth().appear(index + quick.size).clickable { act(action) }.padding(horizontal = 18.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(action.icon, null, Modifier.size(20.dp), tint = AiriLive)
                            Text(stringResource(action.label), Modifier.padding(start = 14.dp), fontSize = 15.sp, color = AiriTheme.onBackground)
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.Center) {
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
                            tint = if (on) AiriLive else AiriTheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** Items rise into place one after another. */
@Composable
private fun Modifier.appear(index: Int): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(35L * index)
        progress.animateTo(1f, spring(dampingRatio = .7f, stiffness = Spring.StiffnessMediumLow))
    }
    return graphicsLayer {
        alpha = progress.value.coerceIn(0f, 1f)
        translationY = (1f - progress.value) * 28.dp.toPx()
    }
}
