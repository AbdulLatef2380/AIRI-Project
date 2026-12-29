package com.airi.assistant.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.attachments.AppTemplate
import com.airi.assistant.ui.theme.AiriTheme

/** The catalog: a new creation mode is one entry here plus its strings. */
internal enum class CreationMode(
    val icon: ImageVector,
    @StringRes val title: Int,
    @StringRes val lead: Int,
    @StringRes val note: Int,
    @StringRes val placeholder: Int,
    val starters: List<Int>,
    val styles: List<Int>,
) {
    WEBSITE(
        Icons.Outlined.Language,
        R.string.creation_website, R.string.creation_website_lead, R.string.creation_website_note,
        R.string.creation_website_placeholder,
        listOf(R.string.creation_website_start1, R.string.creation_website_start2, R.string.creation_website_start3),
        listOf(R.string.creation_website_style1, R.string.creation_website_style2, R.string.creation_website_style3),
    ),
    SLIDES(
        Icons.Outlined.Slideshow,
        R.string.creation_slides, R.string.creation_slides_lead, R.string.creation_slides_note,
        R.string.creation_slides_placeholder,
        listOf(R.string.creation_slides_start1, R.string.creation_slides_start2, R.string.creation_slides_start3),
        listOf(R.string.creation_slides_style1, R.string.creation_slides_style2, R.string.creation_slides_style3),
    ),
    APP(
        Icons.Outlined.PhoneAndroid,
        R.string.creation_app, R.string.creation_app_lead, R.string.creation_app_note,
        R.string.creation_app_placeholder,
        listOf(R.string.creation_app_start1, R.string.creation_app_start2, R.string.creation_app_start3),
        listOf(R.string.creation_app_style1, R.string.creation_app_style2, R.string.creation_app_style3),
    ),
    GAME(
        Icons.Outlined.SportsEsports,
        R.string.creation_game, R.string.creation_game_lead, R.string.creation_game_note,
        R.string.creation_game_placeholder,
        listOf(R.string.creation_game_start1, R.string.creation_game_start2, R.string.creation_game_start3),
        listOf(R.string.creation_game_style1, R.string.creation_game_style2, R.string.creation_game_style3),
    ),
    IMAGE(
        Icons.Outlined.Image,
        R.string.creation_image, R.string.creation_image_lead, R.string.creation_image_note,
        R.string.creation_image_placeholder,
        listOf(R.string.creation_image_start1, R.string.creation_image_start2, R.string.creation_image_start3),
        listOf(R.string.creation_image_style1, R.string.creation_image_style2, R.string.creation_image_style3),
    ),
    VIDEO(
        Icons.Outlined.Movie,
        R.string.creation_video, R.string.creation_video_lead, R.string.creation_video_note,
        R.string.creation_video_placeholder,
        listOf(R.string.creation_video_start1, R.string.creation_video_start2, R.string.creation_video_start3),
        listOf(R.string.creation_video_style1, R.string.creation_video_style2, R.string.creation_video_style3),
    ),
    MUSIC(
        Icons.Outlined.MusicNote,
        R.string.creation_music, R.string.creation_music_lead, R.string.creation_music_note,
        R.string.creation_music_placeholder,
        listOf(R.string.creation_music_start1, R.string.creation_music_start2, R.string.creation_music_start3),
        listOf(R.string.creation_music_style1, R.string.creation_music_style2, R.string.creation_music_style3),
    ),
}

/** Website extras. Only things one self-contained page can really do, with no server behind it. */
internal enum class CreationAddon(
    val icon: ImageVector,
    @StringRes val title: Int,
    @StringRes val description: Int,
    @StringRes val request: Int,
) {
    WHATSAPP(Icons.Outlined.Chat, R.string.creation_addon_whatsapp, R.string.creation_addon_whatsapp_desc, R.string.creation_addon_whatsapp),
    CONTACT(Icons.Outlined.Mail, R.string.creation_addon_contact, R.string.creation_addon_contact_desc, R.string.creation_addon_contact_request),
    MAP(Icons.Outlined.Map, R.string.creation_addon_map, R.string.creation_addon_map_desc, R.string.creation_addon_map),
    DARK(Icons.Outlined.DarkMode, R.string.creation_addon_dark, R.string.creation_addon_dark_desc, R.string.creation_addon_dark),
    SEO(Icons.Outlined.Search, R.string.creation_addon_seo, R.string.creation_addon_seo_desc, R.string.creation_addon_seo),
    REFERENCE(Icons.Outlined.Link, R.string.creation_addon_reference, R.string.creation_addon_reference_desc, R.string.creation_addon_reference_request),
}

/** What is attached to the request besides the user's words. Survives rotation. */
@Stable
internal class CreationSelection(
    styleIndex: Int = -1,
    template: String = "",
    addonNames: String = "",
    siteName: String = "",
    siteColor: String = "",
    sitePhone: String = "",
    purpose: Int = -1,
    skipped: String = "",
    pack: String = "",
) {
    var pack by mutableStateOf(pack)
    /** Slides: the chosen story spine, and the stations the user took off it. */
    var purpose by mutableStateOf(purpose)
    var skipped by mutableStateOf(skipped)
    var styleIndex by mutableStateOf(styleIndex)
    /** A [WebTemplate.name] or an [AppTemplate.id]; blank when none is attached. */
    var template by mutableStateOf(template)
    private var addonNames by mutableStateOf(addonNames)

    /** The owner's choices for a website template; blank keeps the template's own. */
    var siteName by mutableStateOf(siteName)
    var siteColor by mutableStateOf(siteColor)
    var sitePhone by mutableStateOf(sitePhone)

    val addons: List<CreationAddon>
        get() = addonNames.split(',').let { names -> CreationAddon.entries.filter { it.name in names } }

    fun toggle(addon: CreationAddon) {
        val current = addons
        val next = if (addon in current) current - addon else current + addon
        addonNames = next.joinToString(",") { it.name }
    }

    companion object {
        val Saver = listSaver<CreationSelection, Any>(
            save = { listOf(it.styleIndex, it.template, it.addonNames, it.siteName, it.siteColor, it.sitePhone, it.purpose, it.skipped, it.pack) },
            restore = {
                CreationSelection(
                    it[0] as Int, it[1] as String, it[2] as String,
                    it[3] as String, it[4] as String, it[5] as String,
                    it[6] as Int, it[7] as String, it[8] as String,
                )
            },
        )
    }
}

/** The words sent when a template is attached and the box is left empty; null when none is. */
internal fun templateWords(mode: CreationMode, selection: CreationSelection): String? = when (mode) {
    CreationMode.WEBSITE -> WebTemplates.all.firstOrNull { it.name == selection.template }?.name
    CreationMode.APP -> AppTemplate.entries.firstOrNull { it.id == selection.template }?.title
    else -> null
}

/** The lines added under the user's words, in the order the chips are shown. */
@Composable
internal fun creationExtras(mode: CreationMode, selection: CreationSelection): List<String> {
    val template = when (mode) {
        CreationMode.WEBSITE -> WebTemplates.all.firstOrNull { it.name == selection.template }
            ?.customised("", selection.siteColor)?.briefWith(selection.sitePhone)
        CreationMode.APP -> AppTemplate.entries.firstOrNull { it.id == selection.template }
            ?.let { stringResource(R.string.creation_app_template_brief, it.title) }
        else -> null
    }
    val style = mode.styles.getOrNull(selection.styleIndex)?.let { stringResource(it) }
    val addons = if (mode == CreationMode.WEBSITE) selection.addons.map { stringResource(it.request) } else emptyList()
    val separator = stringResource(R.string.creation_list_separator)
    val slides = mode == CreationMode.SLIDES
    val outline = if (slides) keptStations(selection).joinToString(separator) else ""
    return listOfNotNull(
        if (slides) stringResource(R.string.creation_slides_format) else null,
        outline.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.creation_slides_outline, it) },
        selection.pack.takeIf { slides && it.isNotEmpty() }?.let { stringResource(R.string.creation_slides_pack_line, it) },
        template?.let { stringResource(R.string.creation_template_line, it) },
        selection.siteName.takeIf { mode == CreationMode.WEBSITE && template != null && it.isNotBlank() }
            ?.let { stringResource(R.string.creation_site_name_line, it) },
        style?.let { "${stringResource(R.string.creation_style)}: $it" },
        if (addons.isEmpty()) null else stringResource(R.string.creation_addons_line, addons.joinToString(separator)),
    )
}

@Composable
internal fun CreationModePicker(onSelect: (CreationMode) -> Unit) {
    ChipLine {
        CreationMode.entries.forEach { mode ->
            ShortcutChip(label = stringResource(mode.title), icon = mode.icon, onClick = { onSelect(mode) })
        }
    }
}

/**
 * The single layer shown while a mode is active: what the mode delivers, one line of tools, and
 * starters only while the input box is empty.
 */
@Composable
internal fun CreationModeDrawer(
    mode: CreationMode,
    selection: CreationSelection,
    draftBlank: Boolean,
    onPrefill: (String) -> Unit,
    onClose: () -> Unit,
) {
    // The templates are written in Arabic, so they are offered to Arabic readers only.
    val arabic = LocalConfiguration.current.locales[0].language == "ar"
    val hasGallery = arabic && (mode == CreationMode.WEBSITE || mode == CreationMode.APP)
    // Null: closed. Blank: the whole gallery. Otherwise the template to open directly.
    var gallery by rememberSaveable(mode) { mutableStateOf<String?>(null) }
    var addonSheet by rememberSaveable(mode) { mutableStateOf(false) }
    var styleMenu by remember(mode) { mutableStateOf(false) }
    // The shelf is an invitation for an empty box; it gives its room back once the user types.
    val keyboardUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val untouched = draftBlank && selection.template.isEmpty()
    val shelf = hasGallery && mode == CreationMode.WEBSITE && untouched && !keyboardUp &&
        LocalConfiguration.current.screenHeightDp >= 640

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ShortcutChip(label = stringResource(mode.title), icon = mode.icon, onClick = onClose, isActive = true)
            Text(
                stringResource(mode.note),
                modifier = Modifier.weight(1f),
                fontSize = 12.sp,
                color = AiriTheme.onSurfaceVariant,
            )
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, stringResource(R.string.creation_close), tint = AiriTheme.onSurfaceVariant)
            }
        }
        if (mode == CreationMode.SLIDES && !keyboardUp) SlideThread(selection)
        ChipLine {
            if (mode == CreationMode.SLIDES) {
                SlidePurposeChip(selection)
                SlidePackChip(selection)
            }
            if (hasGallery && !shelf) ShortcutChip(
                label = stringResource(if (mode == CreationMode.WEBSITE) R.string.creation_gallery else R.string.creation_projects),
                icon = Icons.Outlined.Dashboard,
                onClick = { gallery = "" },
            )
            val attached = when (mode) {
                CreationMode.WEBSITE -> templateWords(mode, selection)?.let { selection.siteName.ifBlank { it } }
                else -> templateWords(mode, selection)
            }
            if (attached != null) {
                val remove = stringResource(R.string.creation_remove_template, attached)
                ShortcutChip(
                    label = attached,
                    icon = Icons.Outlined.Close,
                    onClick = { selection.template = "" },
                    modifier = Modifier.semantics { contentDescription = remove },
                )
            }
            Box {
                ShortcutChip(
                    label = stringResource(mode.styles.getOrNull(selection.styleIndex) ?: R.string.creation_style),
                    icon = Icons.Outlined.Palette,
                    onClick = { styleMenu = true },
                )
                DropdownMenu(expanded = styleMenu, onDismissRequest = { styleMenu = false }) {
                    (listOf(R.string.creation_style_none) + mode.styles).forEachIndexed { position, id ->
                        DropdownMenuItem(
                            text = { Text(stringResource(id)) },
                            trailingIcon = if (position - 1 == selection.styleIndex) {
                                { Icon(Icons.Outlined.Check, contentDescription = null) }
                            } else null,
                            onClick = { selection.styleIndex = position - 1; styleMenu = false },
                        )
                    }
                }
            }
            if (mode == CreationMode.WEBSITE) {
                val count = selection.addons.size
                ShortcutChip(
                    label = if (count == 0) stringResource(R.string.creation_addons)
                    else stringResource(R.string.creation_addons_count, count),
                    icon = Icons.Outlined.Extension,
                    onClick = { addonSheet = true },
                )
            }
        }
        if (shelf) {
            TemplateShelf(onOpen = { gallery = it }, onAll = { gallery = "" })
        } else if (untouched && (mode != CreationMode.SLIDES || selection.purpose < 0)) ChipLine {
            mode.starters.forEach { id ->
                val starter = stringResource(id)
                SuggestionChip(onClick = { onPrefill(starter) }, label = { Text(starter) })
            }
        }
    }

    gallery?.let { initial ->
        if (mode == CreationMode.WEBSITE) WebTemplateGallery(
            initial = initial,
            selection = selection,
            onDismiss = { gallery = null },
        )
        if (mode == CreationMode.APP) AppTemplateGallery(
            onUse = {
                gallery = null
                selection.template = it.id
            },
            onDismiss = { gallery = null },
        )
    }
    if (addonSheet) CreationAddonSheet(selection, onDismiss = { addonSheet = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreationAddonSheet(selection: CreationSelection, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.creation_addons), style = MaterialTheme.typography.titleMedium)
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
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.creation_done))
            }
        }
    }
}

@Composable
internal fun ChipLine(content: @Composable RowScope.() -> Unit) {
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier.fillMaxWidth().fadingEdges(scroll).horizontalScroll(scroll).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
