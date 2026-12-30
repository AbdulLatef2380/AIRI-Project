package com.airi.assistant.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
    slideCount: Int = -1,
    siteHeadline: String = "",
) {
    /** Slides: an index into [SLIDE_COUNTS]; -1 leaves the length to the model. */
    var slideCount by mutableStateOf(slideCount)
    var pack by mutableStateOf(pack)
    /** Slides: the chosen story spine, and the stations the user took off it. */
    var purpose by mutableStateOf(purpose)
    var skipped by mutableStateOf(skipped)
    var styleIndex by mutableStateOf(styleIndex)
    /** A [WebTemplate.id], [CreationTemplate.id] or [AppTemplate.id]; blank when none is attached. */
    var template by mutableStateOf(template)
    private var addonNames by mutableStateOf(addonNames)

    /** The owner's choices for a website template; blank keeps the template's own. */
    var siteName by mutableStateOf(siteName)
    var siteColor by mutableStateOf(siteColor)
    var sitePhone by mutableStateOf(sitePhone)
    var siteHeadline by mutableStateOf(siteHeadline)

    val addons: List<CreationAddon>
        get() = addonNames.split(',').let { names -> CreationAddon.entries.filter { it.name in names } }

    fun toggle(addon: CreationAddon) {
        val current = addons
        val next = if (addon in current) current - addon else current + addon
        addonNames = next.joinToString(",") { it.name }
    }

    companion object {
        val Saver = listSaver<CreationSelection, Any>(
            save = { listOf(it.styleIndex, it.template, it.addonNames, it.siteName, it.siteColor, it.sitePhone, it.purpose, it.skipped, it.pack, it.slideCount, it.siteHeadline) },
            restore = {
                CreationSelection(
                    it[0] as Int, it[1] as String, it[2] as String,
                    it[3] as String, it[4] as String, it[5] as String,
                    it[6] as Int, it[7] as String, it[8] as String, it[9] as Int, it[10] as String,
                )
            },
        )
    }
}

internal val SLIDE_COUNTS = listOf(4 to 8, 8 to 12, 12 to 16)

/** The language templates are shown in: the app's own, which its strings follow too. */
@Composable
internal fun templateLanguage(): String = LocalConfiguration.current.locales[0].language

/** The catalog template attached to [selection], when it belongs to [mode]. */
private fun catalogTemplate(mode: CreationMode, selection: CreationSelection, language: String): CreationTemplate? =
    CreationCatalog.byId(selection.template, language)?.takeIf { it.mode == mode.name }

/** The name on the attached-template chip; null when none is attached. */
internal fun templateLabel(mode: CreationMode, selection: CreationSelection, language: String): String? =
    catalogTemplate(mode, selection, language)?.title ?: when (mode) {
        CreationMode.WEBSITE -> WebTemplates.byId(selection.template, language)?.name
        CreationMode.APP -> AppTemplate.entries.firstOrNull { it.id == selection.template }?.title(language)
        else -> null
    }

/** The words sent when a template is attached and the box is left empty; null when none is. */
internal fun templateWords(mode: CreationMode, selection: CreationSelection, language: String): String? =
    catalogTemplate(mode, selection, language)?.prompt ?: templateLabel(mode, selection, language)

/** The lines added under the user's words, in the order the chips are shown. */
@Composable
internal fun creationExtras(mode: CreationMode, selection: CreationSelection): List<String> {
    val language = templateLanguage()
    val catalog = catalogTemplate(mode, selection, language)
    val template = catalog?.title ?: when (mode) {
        CreationMode.WEBSITE -> WebTemplates.byId(selection.template, language)
            ?.customised("", selection.siteColor)?.briefWith(selection.sitePhone)
        CreationMode.APP -> AppTemplate.entries.firstOrNull { it.id == selection.template }
            ?.let { stringResource(R.string.creation_app_template_brief, it.title(language)) }
        else -> null
    }
    val style = mode.styles.getOrNull(selection.styleIndex)?.let { stringResource(it) }
    val addons = if (mode == CreationMode.WEBSITE) selection.addons.map { stringResource(it.request) } else emptyList()
    val separator = stringResource(R.string.creation_list_separator)
    val slides = mode == CreationMode.SLIDES
    val outline = if (slides) keptStations(selection).joinToString(separator) else ""
    val count = SLIDE_COUNTS.getOrNull(selection.slideCount)?.takeIf { slides }
    return listOfNotNull(
        if (slides) stringResource(R.string.creation_slides_format) else null,
        outline.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.creation_slides_outline, it) },
        count?.let { stringResource(R.string.creation_slides_count_line, it.first, it.second) },
        selection.pack.takeIf { slides && it.isNotEmpty() }?.let { stringResource(R.string.creation_slides_pack_line, it) },
        template?.let { stringResource(R.string.creation_template_line, it) },
        catalog?.takeIf { !slides }?.let { stringResource(R.string.creation_includes_line, it.parts.joinToString(separator)) },
        selection.siteName.takeIf { mode == CreationMode.WEBSITE && template != null && it.isNotBlank() }
            ?.let { stringResource(R.string.creation_site_name_line, it) },
        selection.siteName.takeIf {
            mode == CreationMode.APP && it.isNotBlank() && AppTemplate.entries.any { p -> p.id == selection.template }
        }?.let { stringResource(R.string.creation_app_name_line, it) },
        selection.siteHeadline.takeIf { mode == CreationMode.WEBSITE && template != null && it.isNotBlank() }
            ?.let { stringResource(R.string.creation_headline_line, it) },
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
 * templates only while the input box is empty.
 */
@Composable
internal fun CreationModeDrawer(
    mode: CreationMode,
    selection: CreationSelection,
    draftText: String,
    onPrefill: (String) -> Unit,
    onClose: () -> Unit,
) {
    val language = templateLanguage()
    // Null: closed. Blank: the whole gallery. Otherwise the template to open directly.
    var gallery by rememberSaveable(mode) { mutableStateOf<String?>(null) }
    var projects by rememberSaveable(mode) { mutableStateOf(false) }
    var settings by rememberSaveable(mode) { mutableStateOf(false) }
    // The shelf is an invitation for an empty box; it gives its room back once the user types.
    val keyboardUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val untouched = draftText.isBlank() && selection.template.isEmpty()
    val shelf = untouched && !keyboardUp && LocalConfiguration.current.screenHeightDp >= 640

    // A template's own request is removed with the template; words the user wrote are never touched.
    // The request as last offered, which differs from the catalog's once its gaps are filled.
    var offered by rememberSaveable(mode) { mutableStateOf("") }
    var answered by rememberSaveable(mode) { mutableStateOf(arrayListOf<String>()) }
    val untouchedPrompt = draftText.isNotEmpty() && (
        draftText == offered || draftText == CreationCatalog.byId(selection.template, language)?.prompt
        )
    val detach = {
        if (untouchedPrompt) onPrefill("")
        selection.template = ""
        selection.pack = ""
        selection.skipped = ""
    }
    val use = { template: CreationTemplate, answers: List<String> ->
        answered = ArrayList(answers)
        val replaceable = draftText.isBlank() || untouchedPrompt
        selection.template = template.id
        selection.pack = template.pack
        selection.purpose = -1
        selection.skipped = ""
        if (replaceable) {
            offered = template.prompt
            onPrefill(template.prompt)
        }
        gallery = null
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val close = {
                if (untouchedPrompt) onPrefill("")
                onClose()
            }
            ShortcutChip(label = stringResource(mode.title), icon = mode.icon, onClick = close, isActive = true)
            Spacer(Modifier.weight(1f))
            val chosen = creationSettingsCount(mode, selection)
            val settingsLabel = if (chosen == 0) stringResource(R.string.creation_settings)
            else stringResource(R.string.creation_settings_count, chosen)
            IconButton(onClick = { settings = true }) {
                BadgedBox(
                    badge = {
                        if (chosen > 0) Badge(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) { Text("$chosen") }
                    },
                ) { Icon(Icons.Outlined.Tune, settingsLabel, tint = AiriTheme.onSurface) }
            }
            IconButton(onClick = close) {
                Icon(Icons.Outlined.Close, stringResource(R.string.creation_close), tint = AiriTheme.onSurfaceVariant)
            }
        }
        // What the mode delivers, shown until the user starts writing.
        if (draftText.isBlank() && !keyboardUp) Text(
            stringResource(mode.note),
            modifier = Modifier.padding(horizontal = 16.dp),
            fontSize = 12.sp,
            color = AiriTheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        // Gaps still in the request are named while the owner types, so none is sent by mistake.
        val blanks = TemplateBlanks.names(draftText)
        if (blanks.isNotEmpty()) Text(
            stringResource(R.string.creation_blanks_left, blanks.joinToString(stringResource(R.string.creation_list_separator))),
            modifier = Modifier.padding(horizontal = 16.dp),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (mode == CreationMode.SLIDES && !keyboardUp) SlideThread(selection)
        val attached = templateLabel(mode, selection, language)?.let {
            if (mode == CreationMode.WEBSITE) selection.siteName.ifBlank { it } else it
        }
        val galleryChip = !shelf
        if (attached != null || galleryChip) ChipLine {
            if (attached != null) {
                val remove = stringResource(R.string.creation_remove_template, attached)
                AttachedTemplate(
                    mode, selection, attached, language, remove, onRemove = detach,
                    onOpen = {
                        val project = mode == CreationMode.APP && AppTemplate.entries.any { it.id == selection.template }
                        projects = project
                        if (!project) gallery = selection.template
                    },
                )
            }
            if (galleryChip) ShortcutChip(
                label = stringResource(R.string.creation_templates),
                icon = Icons.Outlined.Dashboard,
                onClick = { gallery = "" },
            )
        }
        if (shelf) {
            if (mode == CreationMode.WEBSITE) TemplateShelf(onOpen = { gallery = it }, onAll = { gallery = "" })
            else CatalogShelf(mode, onOpen = { gallery = it }, onAll = { gallery = "" })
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
        ) else CreationCatalogGallery(
            mode = mode,
            initial = initial,
            selectedId = selection.template,
            selectedAnswers = answered,
            selectedPack = selection.pack,
            keepsText = draftText.isNotBlank() && !untouchedPrompt,
            onUse = use,
            onReadyProjects = if (mode == CreationMode.APP) ({ gallery = null; projects = true }) else null,
            onDismiss = { gallery = null },
        )
    }
    if (projects) AppTemplateGallery(
        initialId = selection.template.takeIf { id -> AppTemplate.entries.any { it.id == id } }.orEmpty(),
        initialName = if (AppTemplate.entries.any { it.id == selection.template }) selection.siteName else "",
        onUse = { project, name ->
            detach()
            selection.template = project.id
            selection.siteName = name
            projects = false
        },
        onDismiss = { projects = false },
    )
    if (settings) CreationSettingsSheet(mode, selection, onDismiss = { settings = false })
}

/** The attached template as a small picture of itself: a tap reopens it, the cross takes it off. */
@Composable
private fun AttachedTemplate(
    mode: CreationMode,
    selection: CreationSelection,
    label: String,
    language: String,
    removeLabel: String,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
) {
    Surface(
        onClick = onOpen,
        modifier = Modifier.heightIn(min = 48.dp),
        shape = AiriTightShape,
        color = AiriTheme.onSurface.copy(alpha = 0.06f),
    ) {
        Row(
            Modifier.padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val thumb = Modifier.width(56.dp).height(32.dp).clip(MaterialTheme.shapes.extraSmall)
            val catalog = CreationCatalog.byId(selection.template, language)?.takeIf { it.mode == mode.name }
            val site = if (mode == CreationMode.WEBSITE) WebTemplates.byId(selection.template, language) else null
            when {
                catalog != null -> TemplateCover(catalog, thumb, compact = true, showTitle = false)
                site != null -> Box(
                    thumb.background(Color(android.graphics.Color.parseColor(site.customised("", selection.siteColor).color))),
                )
                else -> Icon(mode.icon, contentDescription = null, tint = AiriTheme.onSurface)
            }
            Text(label, fontSize = 13.sp, color = AiriTheme.onSurface, maxLines = 1)
            IconButton(onClick = onRemove) {
                Icon(Icons.Outlined.Close, removeLabel, Modifier.size(16.dp), tint = AiriTheme.onSurfaceVariant)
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
