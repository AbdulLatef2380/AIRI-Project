package com.airi.assistant.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme

/** Name and stations of each story spine; stations are separated by "|". */
internal val slideSpines = listOf(
    R.string.creation_slides_purpose1 to R.string.creation_slides_spine1,
    R.string.creation_slides_purpose2 to R.string.creation_slides_spine2,
    R.string.creation_slides_purpose3 to R.string.creation_slides_spine3,
)

@Composable
private fun stations(selection: CreationSelection): List<String> =
    CreationCatalog.byId(selection.template, templateLanguage())?.takeIf { it.mode == CreationMode.SLIDES.name }?.parts
        ?: slideSpines.getOrNull(selection.purpose)?.let { stringResource(it.second).split('|') }.orEmpty()

private fun CreationSelection.skippedSet() = skipped.split(',').mapNotNull(String::toIntOrNull).toSet()

@Composable
internal fun keptStations(selection: CreationSelection): List<String> {
    val off = selection.skippedSet()
    return stations(selection).filterIndexed { index, _ -> index !in off }
}

/** AIRI's signature: the deck as stations on one thread. A tap takes a station off or puts it back. */
@Composable
internal fun SlideThread(selection: CreationSelection) {
    val names = stations(selection)
    if (names.isEmpty()) return
    val off = selection.skippedSet()
    val accent = MaterialTheme.colorScheme.primary
    val scroll = rememberScrollState()
    Row(Modifier.fillMaxWidth().fadingEdges(scroll).horizontalScroll(scroll).padding(horizontal = 12.dp)) {
        names.forEachIndexed { index, name ->
            val kept = index !in off
            Column(
                Modifier
                    .width(68.dp)
                    // The cover always stays, so a deck can never be emptied.
                    .toggleable(value = kept, enabled = index > 0, role = Role.Checkbox) {
                        val next = if (kept) off + index else off - index
                        selection.skipped = next.joinToString(",")
                    }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    HorizontalDivider(color = accent.copy(alpha = 0.35f))
                    Box(
                        Modifier.size(10.dp)
                            .background(if (kept) accent else AiriTheme.onSurfaceVariant.copy(alpha = 0.3f), CircleShape)
                            .border(1.dp, if (kept) accent else Color.Transparent, CircleShape),
                    )
                }
                Text(
                    name,
                    modifier = Modifier.alpha(if (kept) 1f else 0.45f)
                        .border(1.dp, AiriTheme.onSurfaceVariant.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
                        .size(width = 60.dp, height = 36.dp)
                        .wrapContentHeight(),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = AiriTheme.onSurface,
                )
            }
        }
    }
}
