package com.airi.assistant.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
private val spines = listOf(
    R.string.creation_slides_purpose1 to R.string.creation_slides_spine1,
    R.string.creation_slides_purpose2 to R.string.creation_slides_spine2,
    R.string.creation_slides_purpose3 to R.string.creation_slides_spine3,
)

@Composable
private fun stations(selection: CreationSelection): List<String> =
    spines.getOrNull(selection.purpose)?.let { stringResource(it.second).split('|') }.orEmpty()

private fun CreationSelection.skippedSet() = skipped.split(',').mapNotNull(String::toIntOrNull).toSet()

@Composable
internal fun keptStations(selection: CreationSelection): List<String> {
    val off = selection.skippedSet()
    return stations(selection).filterIndexed { index, _ -> index !in off }
}

@Composable
internal fun SlidePurposeChip(selection: CreationSelection) {
    var open by remember { mutableStateOf(false) }
    Box {
        ShortcutChip(
            label = stringResource(spines.getOrNull(selection.purpose)?.first ?: R.string.creation_slides_purpose),
            icon = Icons.Outlined.Route,
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (listOf(R.string.creation_slides_free) + spines.map { it.first }).forEachIndexed { position, name ->
                DropdownMenuItem(
                    text = { Text(stringResource(name)) },
                    onClick = { selection.purpose = position - 1; selection.skipped = ""; open = false },
                )
            }
        }
    }
}

/** Ids match PptxGenerator.Pack; the colour is the swatch shown in the menu. */
private val packs = listOf(
    Triple("", R.string.creation_slides_pack_none, Color.White),
    Triple("night", R.string.creation_slides_pack_night, Color(0xFF10131F)),
    Triple("cloud", R.string.creation_slides_pack_cloud, Color(0xFF4F46E5)),
    Triple("palm", R.string.creation_slides_pack_palm, Color(0xFF0F2A24)),
)

@Composable
internal fun SlidePackChip(selection: CreationSelection) {
    var open by remember { mutableStateOf(false) }
    val current = packs.firstOrNull { it.first == selection.pack && it.first.isNotEmpty() }
    Box {
        ShortcutChip(
            label = stringResource(current?.second ?: R.string.creation_slides_colors),
            icon = Icons.Outlined.ColorLens,
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            packs.forEach { (id, name, swatch) ->
                DropdownMenuItem(
                    text = { Text(stringResource(name)) },
                    leadingIcon = {
                        Box(Modifier.size(16.dp).background(swatch, CircleShape).border(1.dp, AiriTheme.onSurfaceVariant, CircleShape))
                    },
                    onClick = { selection.pack = id; open = false },
                )
            }
        }
    }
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
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = AiriTheme.onSurface,
                )
            }
        }
    }
}
