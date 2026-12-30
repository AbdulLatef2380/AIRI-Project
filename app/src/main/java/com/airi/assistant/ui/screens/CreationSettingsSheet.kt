package com.airi.assistant.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.airi.assistant.R
import com.airi.assistant.attachments.PptxGenerator
import com.airi.assistant.ui.theme.AiriTheme

@StringRes
internal fun PptxGenerator.Pack.label(): Int = when (this) {
    PptxGenerator.Pack.NIGHT -> R.string.creation_slides_pack_night
    PptxGenerator.Pack.CLOUD -> R.string.creation_slides_pack_cloud
    PptxGenerator.Pack.PALM -> R.string.creation_slides_pack_palm
    PptxGenerator.Pack.SAND -> R.string.creation_slides_pack_sand
    PptxGenerator.Pack.SEA -> R.string.creation_slides_pack_sea
    PptxGenerator.Pack.BRICK -> R.string.creation_slides_pack_brick
    PptxGenerator.Pack.ROSE -> R.string.creation_slides_pack_rose
    PptxGenerator.Pack.PAPER -> R.string.creation_slides_pack_paper
    PptxGenerator.Pack.NILE -> R.string.creation_slides_pack_nile
}

/** How many choices differ from the defaults, shown on the settings chip. */
internal fun creationSettingsCount(mode: CreationMode, selection: CreationSelection): Int = listOf(
    selection.styleIndex >= 0,
    mode == CreationMode.SLIDES && selection.purpose >= 0,
    mode == CreationMode.SLIDES && selection.pack.isNotEmpty(),
    mode == CreationMode.SLIDES && selection.slideCount >= 0,
).count { it } + if (mode == CreationMode.WEBSITE) selection.addons.size else 0

/** Every option of a mode in one place, so the composer keeps a single settings chip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreationSettingsSheet(mode: CreationMode, selection: CreationSelection, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text(stringResource(R.string.creation_settings), style = MaterialTheme.typography.titleMedium)
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (mode == CreationMode.SLIDES) SlideOptions(selection)
                Heading(R.string.creation_style)
                Choices {
                    (listOf(R.string.creation_style_none) + mode.styles).forEachIndexed { position, id ->
                        Choice(stringResource(id), position - 1 == selection.styleIndex) { selection.styleIndex = position - 1 }
                    }
                }
                if (mode == CreationMode.WEBSITE) WebsiteAddons(selection)
            }
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.creation_done))
            }
        }
    }
}

@Composable
private fun SlideOptions(selection: CreationSelection) {
    // A template brings its own outline, so the purpose is asked only without one.
    if (CreationCatalog.byId(selection.template) == null) {
        Heading(R.string.creation_slides_purpose)
        Choices {
            (listOf(R.string.creation_slides_free) + slideSpines.map { it.first }).forEachIndexed { position, id ->
                Choice(stringResource(id), position - 1 == selection.purpose) {
                    selection.purpose = position - 1
                    selection.skipped = ""
                }
            }
        }
    }
    Heading(R.string.creation_slides_count)
    Note(R.string.creation_count_note)
    Choices {
        Choice(stringResource(R.string.creation_slides_count_auto), selection.slideCount < 0) { selection.slideCount = -1 }
        SLIDE_COUNTS.forEachIndexed { index, (from, to) ->
            Choice(stringResource(R.string.creation_slides_count_range, from, to), selection.slideCount == index) {
                selection.slideCount = index
            }
        }
    }
    Heading(R.string.creation_slides_colors)
    Note(R.string.creation_colors_note)
    Choices {
        Choice(stringResource(R.string.creation_slides_pack_none), selection.pack.isEmpty()) { selection.pack = "" }
        PptxGenerator.Pack.entries.forEach { pack ->
            Choice(
                stringResource(pack.label()),
                selection.pack == pack.id,
                swatch = { Swatch(pack) },
            ) { selection.pack = pack.id }
        }
    }
}

@Composable
private fun Swatch(pack: PptxGenerator.Pack) {
    fun colour(hex: String) = Color(0xFF000000L or hex.toLong(16))
    Row(Modifier.size(18.dp).clip(CircleShape).border(1.dp, AiriTheme.onSurfaceVariant, CircleShape)) {
        Box(Modifier.weight(1f).fillMaxHeight().background(colour(pack.background)))
        Box(Modifier.weight(1f).fillMaxHeight().background(colour(pack.accent)))
    }
}

@Composable
private fun Heading(@StringRes id: Int) {
    Text(
        stringResource(id),
        style = MaterialTheme.typography.titleSmall,
        color = AiriTheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun Note(@StringRes id: Int) {
    Text(stringResource(id), style = MaterialTheme.typography.bodySmall, color = AiriTheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Choice(label: String, selected: Boolean, swatch: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) }, leadingIcon = swatch)
}

@Composable
private fun WebsiteAddons(selection: CreationSelection) {
    Heading(R.string.creation_addons)
    Text(
        stringResource(R.string.creation_addons_note),
        style = MaterialTheme.typography.bodySmall,
        color = AiriTheme.onSurfaceVariant,
    )
    CreationAddon.entries.forEach { addon ->
        val checked = addon in selection.addons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AiriTightShape)
                .toggleable(value = checked, role = Role.Checkbox, onValueChange = { selection.toggle(addon) })
                .padding(horizontal = 4.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(addon.icon, contentDescription = null, tint = AiriTheme.onSurface, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(addon.title), color = AiriTheme.onSurface)
                Text(
                    stringResource(addon.description),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.onSurfaceVariant,
                )
            }
            Checkbox(checked = checked, onCheckedChange = null)
        }
    }
}
