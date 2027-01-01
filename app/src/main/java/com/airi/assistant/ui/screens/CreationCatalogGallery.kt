package com.airi.assistant.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.attachments.PptxGenerator
import com.airi.assistant.attachments.XmlText
import com.airi.assistant.ui.theme.AiriTheme

/** Stand-in lines that make [DesignedSlide] pick each of its content layouts. */
private val layoutSamples = listOf(
    R.string.creation_layout_stats to listOf("1: a", "2: b", "3: c"),
    R.string.creation_layout_cards to listOf("a", "b", "c", "d"),
    R.string.creation_layout_list to emptyList(),
)

/** How many templates sit in the shelf; the rest are one tap away, so the screen stays light. */
internal const val SHELF_SIZE = 8

@Composable
internal fun CatalogShelf(mode: CreationMode, onOpen: (String) -> Unit, onAll: () -> Unit) {
    val language = templateLanguage()
    val templates = remember(mode, language) { CreationCatalog.of(mode.name, language) }
    ChipLine {
        templates.take(SHELF_SIZE).forEach { template ->
            Surface(onClick = { onOpen(template.id) }, shape = AiriTightShape, color = Color(template.palette.paper)) {
                TemplateCover(template, Modifier.width(128.dp).height(82.dp), compact = true)
            }
        }
        Surface(
            onClick = onAll,
            modifier = Modifier.width(72.dp).height(82.dp),
            shape = AiriTightShape,
            color = AiriTheme.onSurface.copy(alpha = 0.06f),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.Dashboard, contentDescription = null, tint = AiriTheme.onSurface)
                Text(stringResource(R.string.creation_all_count, templates.size), fontSize = 12.sp, color = AiriTheme.onSurface)
            }
        }
    }
}

/** A cover drawn from the palette and style. The art keeps to the far side of the title. */
@Composable
internal fun TemplateCover(
    template: CreationTemplate, modifier: Modifier, compact: Boolean = false, showTitle: Boolean = true,
) {
    // A deck's card is the first slide of its file.
    val pack = PptxGenerator.Pack.entries.firstOrNull { it.id == template.pack }
    if (template.mode == CreationMode.SLIDES.name && pack != null) {
        DesignedSlide(
            pack, 0, template.title, emptyList(), XmlText.isRtl(template.title), modifier,
            thumbnail = true, showTitle = showTitle,
        )
        return
    }
    val ink = Color(template.palette.ink)
    val accent = Color(template.palette.accent)
    Box(modifier.background(Color(template.palette.paper)).clipToBounds()) {
        val mirrored = LocalLayoutDirection.current == LayoutDirection.Ltr
        Canvas(Modifier.matchParentSize().scale(scaleX = if (mirrored) -1f else 1f, scaleY = 1f)) {
            drawCover(template.cover, ink, accent, mirrored)
        }
        if (showTitle) Column(
            Modifier.align(Alignment.TopStart).fillMaxWidth(0.66f).padding(if (compact) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(Modifier.width(18.dp).height(3.dp).background(accent))
            Text(
                template.title,
                color = ink,
                fontSize = if (compact) 12.sp else 15.sp,
                lineHeight = if (compact) 16.sp else 21.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Coordinates are fractions of the cover, drawn for right-to-left: x = 0 is the far side. When
 * [mirrored], shapes that have a direction of their own are flipped here so they still read right.
 */
private fun DrawScope.drawCover(style: CoverStyle, ink: Color, accent: Color, mirrored: Boolean) {
    val w = size.width
    val h = size.height
    fun block(x: Float, y: Float, bw: Float, bh: Float, color: Color, radius: Float = 0.03f) =
        drawRoundRect(color, Offset(w * x, h * y), Size(w * bw, h * bh), CornerRadius(w * radius))
    fun dot(x: Float, y: Float, r: Float, color: Color) = drawCircle(color, h * r, Offset(w * x, h * y))
    val faint = ink.copy(alpha = 0.16f)
    when (style) {
        CoverStyle.EDITORIAL -> {
            listOf(0.62f, 0.71f, 0.80f).forEachIndexed { i, y -> block(0.08f, y, 0.34f - i * 0.06f, 0.025f, faint) }
            block(0.08f, 0.89f, 0.14f, 0.035f, accent)
        }
        CoverStyle.SPLIT -> {
            block(0f, 0f, 0.3f, 1f, accent, radius = 0f)
            dot(0.3f, 0.72f, 0.2f, ink.copy(alpha = 0.22f))
        }
        CoverStyle.CHART -> {
            listOf(0.18f, 0.30f, 0.24f, 0.46f).let { if (mirrored) it.reversed() else it }.forEachIndexed { i, bar ->
                block(0.07f + i * 0.09f, 0.9f - bar, 0.06f, bar, accent.copy(alpha = 0.4f + i * 0.2f), radius = 0.012f)
            }
            block(0.06f, 0.91f, 0.37f, 0.012f, faint)
        }
        CoverStyle.POSTER -> {
            dot(0.1f, 0.85f, 0.46f, accent)
            drawCircle(ink.copy(alpha = 0.25f), h * 0.2f, Offset(w * 0.3f, h * 0.72f), style = Stroke(h * 0.025f))
        }
        CoverStyle.TILES -> for (row in 0..1) for (column in 0..1) {
            block(0.07f + column * 0.17f, 0.42f + row * 0.26f, 0.14f, 0.21f, if (row == 1 && column == 0) accent else faint)
        }
        CoverStyle.PHONE -> {
            drawRoundRect(
                ink.copy(alpha = 0.55f), Offset(w * 0.08f, h * 0.16f), Size(w * 0.24f, h * 1.0f),
                CornerRadius(w * 0.05f), style = Stroke(w * 0.012f),
            )
            listOf(0.34f, 0.48f, 0.62f).forEach { y ->
                dot(0.125f, y + 0.03f, 0.028f, accent)
                block(0.155f, y + 0.012f, 0.13f, 0.035f, faint)
            }
            block(0.11f, 0.78f, 0.18f, 0.11f, accent)
        }
        CoverStyle.BOARD -> for (row in 0..3) for (column in 0..3) {
            val on = (row * 4 + column) % 5 == 0 || (row == 2 && column == 1)
            block(0.07f + column * 0.09f, 0.34f + row * 0.15f, 0.078f, 0.128f, if (on) accent else faint, radius = 0.014f)
        }
        CoverStyle.SCENE -> {
            dot(0.18f, 0.38f, 0.13f, accent)
            val far = Path().apply {
                moveTo(0f, h * 0.78f); quadraticTo(w * 0.28f, h * 0.52f, w * 0.58f, h * 0.8f)
                quadraticTo(w * 0.8f, h * 0.96f, w, h * 0.82f); lineTo(w, h); lineTo(0f, h); close()
            }
            val near = Path().apply {
                moveTo(0f, h * 0.9f); quadraticTo(w * 0.45f, h * 0.72f, w, h * 0.96f)
                lineTo(w, h); lineTo(0f, h); close()
            }
            drawPath(far, faint)
            drawPath(near, accent.copy(alpha = 0.55f))
        }
        CoverStyle.FRAME -> {
            repeat(8) { block(0.04f + it * 0.12f, 0.9f, 0.07f, 0.05f, faint, radius = 0.01f) }
            dot(0.2f, 0.6f, 0.2f, accent)
            val point = if (mirrored) -1f else 1f
            val play = Path().apply {
                moveTo(w * 0.2f - point * h * 0.055f, h * 0.51f)
                lineTo(w * 0.2f + point * h * 0.1f, h * 0.6f)
                lineTo(w * 0.2f - point * h * 0.055f, h * 0.69f)
                close()
            }
            drawPath(play, Color.White)
        }
        CoverStyle.WAVE -> listOf(0.14f, 0.3f, 0.2f, 0.46f, 0.34f, 0.54f, 0.26f, 0.38f, 0.16f, 0.28f, 0.12f)
            .forEachIndexed { i, bar ->
                block(0.06f + i * 0.045f, 0.7f - bar / 2, 0.022f, bar, if (i in 3..6) accent else faint, radius = 0.012f)
            }
    }
}

@Composable
internal fun TemplateSearchField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.take(40)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = AiriTightShape,
        placeholder = { Text(stringResource(R.string.creation_search_templates)) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = if (value.isEmpty()) null else {
            {
                IconButton(onClick = { onChange("") }) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.creation_clear_search))
                }
            }
        },
    )
}

/** The gallery of one mode: search, filter, open a card, read what it asks for, then use it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreationCatalogGallery(
    mode: CreationMode,
    initial: String,
    selectedId: String,
    /** What the attached template was used with, so reopening it loses nothing. */
    selectedAnswers: List<String>,
    selectedPack: String,
    /** The owner has rewritten the request, so using a template again will not replace it. */
    keepsText: Boolean,
    onUse: (CreationTemplate, List<String>) -> Unit,
    onReadyProjects: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var openedId by rememberSaveable { mutableStateOf(initial) }
    var category by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    val language = templateLanguage()
    val templates = remember(mode, language) { CreationCatalog.of(mode.name, language) }
    val categories = remember(templates) { templates.map { it.category }.distinct() }
    val opened = templates.firstOrNull { it.id == openedId }
    var answers by rememberSaveable(openedId) {
        mutableStateOf(ArrayList(if (openedId == selectedId) selectedAnswers else emptyList()))
    }
    var pack by rememberSaveable(openedId) { mutableStateOf(if (openedId == selectedId) selectedPack else "") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        BackHandler(enabled = opened != null) { openedId = "" }
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding()
                .padding(horizontal = 16.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (opened == null) {
                Text(
                    stringResource(R.string.creation_templates_of, stringResource(mode.title), templates.size),
                    style = MaterialTheme.typography.titleMedium,
                )
                TemplateSearchField(query, onChange = { query = it })
                ChipLine {
                    (listOf("") + categories).forEach { name ->
                        FilterChip(
                            selected = category == name,
                            onClick = { category = name },
                            label = { Text(name.ifEmpty { stringResource(R.string.creation_filter_all) }) },
                        )
                    }
                }
                val shown = templates.filter {
                    (category.isEmpty() || it.category == category) &&
                        CreationCatalog.matches(query, it.title, it.summary, it.category)
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (onReadyProjects != null && query.isEmpty() && category.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { ReadyProjectsRow(onReadyProjects) }
                    }
                    items(shown, key = { it.id }) { template ->
                        val selected = template.id == selectedId
                        Surface(
                            onClick = { openedId = template.id },
                            shape = AiriTightShape,
                            color = Color(template.palette.paper),
                            border = BorderStroke(
                                if (selected) 2.dp else 1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else AiriTheme.outline,
                            ),
                        ) {
                            val shape = if (template.mode == CreationMode.SLIDES.name) 16f / 9f else 1.4f
                            TemplateCover(template, Modifier.fillMaxWidth().aspectRatio(shape))
                        }
                    }
                    if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            stringResource(R.string.creation_no_templates),
                            modifier = Modifier.padding(vertical = 24.dp),
                            color = AiriTheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                TextButton(onClick = { openedId = "" }) { Text(stringResource(R.string.creation_all_templates)) }
                Text(opened.title, style = MaterialTheme.typography.titleMedium)
                Text(opened.summary, style = MaterialTheme.typography.bodySmall, color = AiriTheme.onSurfaceVariant)
                val filled = TemplateBlanks.fill(opened.prompt, answers)
                key(opened.id) {
                    TemplateDetail(
                        opened.copy(pack = pack.ifEmpty { opened.pack }), filled, answers, { answers = it },
                        onPack = { pack = it }, Modifier.fillMaxWidth().weight(1f),
                    )
                }
                if (keepsText) Text(
                    stringResource(R.string.creation_keeps_text),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.onSurfaceVariant,
                )
                Button(onClick = { onUse(opened.copy(prompt = filled, pack = pack.ifEmpty { opened.pack }), answers) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.creation_use_template))
                }
            }
        }
    }
}

@Composable
private fun ReadyProjectsRow(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = AiriTightShape,
        color = AiriTheme.onSurface.copy(alpha = 0.06f),
    ) {
        Row(
            Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(Icons.Outlined.FolderZip, contentDescription = null, tint = AiriTheme.onSurface)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.creation_projects), color = AiriTheme.onSurface)
                Text(
                    stringResource(R.string.creation_projects_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TemplateDetail(
    template: CreationTemplate,
    request: String,
    answers: List<String>,
    onAnswers: (ArrayList<String>) -> Unit,
    onPack: (String) -> Unit,
    modifier: Modifier,
) {
    val blanks = TemplateBlanks.names(template.prompt)
    val slides = template.mode == CreationMode.SLIDES.name
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (slides) {
            val pack = PptxGenerator.Pack.entries.firstOrNull { it.id == template.pack }
            if (pack != null) {
                val rtl = XmlText.isRtl(template.title)
                item {
                    DesignedSlide(
                        pack, 0, template.title, listOf(template.summary), rtl,
                        Modifier.fillMaxWidth().clip(AiriTightShape),
                    )
                }
                item {
                    ChipLine {
                        PptxGenerator.Pack.entries.forEach { option ->
                            FilterChip(
                                selected = option == pack,
                                onClick = { onPack(option.id) },
                                label = { Text(stringResource(option.label())) },
                            )
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.creation_preview_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = AiriTheme.onSurfaceVariant,
                    )
                }
                itemsIndexed(layoutSamples) { index, (name, lines) ->
                    DesignedSlide(
                        pack, index + 1, stringResource(name), lines, rtl,
                        Modifier.fillMaxWidth().clip(AiriTightShape), skeleton = true,
                    )
                }
            }
            item {
                Text(
                    stringResource(
                        R.string.creation_slides_outline,
                        template.parts.joinToString(stringResource(R.string.creation_list_separator)),
                    ),
                    color = AiriTheme.onSurface,
                )
            }
        } else {
            item {
                TemplateCover(template, Modifier.fillMaxWidth().aspectRatio(1.7f).clip(AiriTightShape))
            }
            itemsIndexed(template.parts) { _, part ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp), tint = AiriTheme.onSurface)
                    Text(part, color = AiriTheme.onSurface)
                }
            }
        }
        if (blanks.isNotEmpty()) item {
            Text(stringResource(R.string.creation_blanks_heading), style = MaterialTheme.typography.titleSmall)
        }
        itemsIndexed(blanks) { index, name ->
            OutlinedTextField(
                value = answers.getOrNull(index).orEmpty(),
                onValueChange = { typed ->
                    val next = ArrayList(List(blanks.size) { answers.getOrNull(it).orEmpty() })
                    next[index] = typed.take(TemplateBlanks.VALUE_LIMIT)
                    onAnswers(next)
                },
                label = { Text(name) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Column(
                Modifier.fillMaxWidth().clip(AiriTightShape).background(AiriTheme.onSurface.copy(alpha = 0.08f)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(R.string.creation_prompt_heading),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.onSurfaceVariant,
                )
                Text(request, color = AiriTheme.onSurface)
            }
        }
    }
}
