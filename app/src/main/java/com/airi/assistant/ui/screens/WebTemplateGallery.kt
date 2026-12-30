package com.airi.assistant.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme

private fun TemplateCategory.label(): Int = when (this) {
    TemplateCategory.SHOPS -> R.string.creation_filter_shops
    TemplateCategory.SERVICES -> R.string.creation_filter_services
    TemplateCategory.WORK -> R.string.creation_filter_work
    TemplateCategory.COMMUNITY -> R.string.creation_filter_community
}

private fun parse(color: String) = Color(android.graphics.Color.parseColor(color))

/** The colors of the generated page, so a miniature matches its preview in any app theme. */
private val Paper = Color(0xFFFBFAF8)
private val Ink = Color(0xFF16181D)
private val Edge = Color(0xFFE8E5DF)

/** A few real templates within reach while the box is empty; the last card opens the rest. */
@Composable
internal fun TemplateShelf(onOpen: (String) -> Unit, onAll: () -> Unit) {
    val language = templateLanguage()
    val templates = remember(language) { WebTemplates.of(language).take(SHELF_SIZE) }
    ChipLine {
        templates.forEach { template ->
            Surface(
                onClick = { onOpen(template.id) },
                modifier = Modifier.width(112.dp),
                shape = AiriTightShape,
                color = Paper,
                border = BorderStroke(1.dp, AiriTheme.outline),
            ) {
                Column {
                    Hero(template, height = 40.dp)
                    Sketch(template, Modifier.fillMaxWidth().height(38.dp).padding(8.dp))
                }
            }
        }
        Surface(
            onClick = onAll,
            modifier = Modifier.width(72.dp).height(78.dp),
            shape = AiriTightShape,
            color = AiriTheme.onSurface.copy(alpha = 0.06f),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Outlined.Dashboard, contentDescription = null, tint = AiriTheme.onSurface)
                Text(stringResource(R.string.creation_filter_all), fontSize = 12.sp, color = AiriTheme.onSurface)
            }
        }
    }
}

/**
 * A bottom sheet: filtered miniatures, then one live preview the owner can make their own. The
 * name, color and number are applied on the device, so a ready page needs no model and no network.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WebTemplateGallery(initial: String, selection: CreationSelection, onDismiss: () -> Unit) {
    var openedName by rememberSaveable { mutableStateOf(initial) }
    var categoryName by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    val attached = openedName == selection.template
    var siteName by rememberSaveable(openedName) { mutableStateOf(if (attached) selection.siteName else "") }
    var siteColor by rememberSaveable(openedName) { mutableStateOf(if (attached) selection.siteColor else "") }
    var headline by rememberSaveable(openedName) { mutableStateOf(if (attached) selection.siteHeadline else "") }
    var phone by rememberSaveable { mutableStateOf(selection.sitePhone) }
    var customizing by rememberSaveable(openedName) { mutableStateOf(false) }

    val language = templateLanguage()
    val templates = remember(language) { WebTemplates.of(language) }
    val opened = templates.firstOrNull { it.id == openedName }
    val page = opened?.customised(siteName, siteColor, headline)
    val digits = SitePhone.normalize(phone)
    val html = page?.html(digits.orEmpty())

    val context = LocalContext.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null && html != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)!!.use { it.write(html.toByteArray()) }
            }.onFailure {
                android.widget.Toast.makeText(context, R.string.creation_save_failed, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding()
                .padding(horizontal = 16.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (opened == null || page == null || html == null) {
                Text(stringResource(R.string.creation_gallery_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.creation_gallery_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.onSurfaceVariant,
                )
                TemplateSearchField(query, onChange = { query = it })
                ChipLine {
                    FilterChip(
                        selected = categoryName.isEmpty(),
                        onClick = { categoryName = "" },
                        label = { Text(stringResource(R.string.creation_filter_all)) },
                    )
                    TemplateCategory.entries.forEach { category ->
                        FilterChip(
                            selected = categoryName == category.name,
                            onClick = { categoryName = category.name },
                            label = { Text(stringResource(category.label())) },
                        )
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(148.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        templates.filter {
                            (categoryName.isEmpty() || it.category.name == categoryName) &&
                                CreationCatalog.matches(query, it.name, it.tagline)
                        },
                        key = { it.id },
                    ) { item -> Miniature(item, onClick = { openedName = item.id }) }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { openedName = "" }) { Text(stringResource(R.string.creation_all_templates)) }
                    Spacer(Modifier.weight(1f))
                    FilterChip(
                        selected = customizing,
                        onClick = { customizing = !customizing },
                        label = { Text(stringResource(R.string.creation_customize)) },
                        leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    )
                }
                if (!customizing) {
                    Text(page.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            R.string.creation_sections,
                            opened.sections.joinToString(stringResource(R.string.creation_list_separator)) { it.first },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = AiriTheme.onSurfaceVariant,
                    )
                }
                key(opened.id) {
                    TemplatePreview(
                        html,
                        Modifier.fillMaxWidth().weight(1f)
                            .clip(AiriTightShape)
                            .border(1.dp, AiriTheme.outline, AiriTightShape),
                    )
                }
                if (customizing) Column(
                    Modifier.fillMaxWidth().heightIn(max = 232.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Swatches(
                        colors = (listOf(opened.color) + WebTemplates.colors).distinct(),
                        selected = page.color,
                        onSelect = { siteColor = if (it == opened.color) "" else it },
                    )
                    OutlinedTextField(
                        value = siteName,
                        onValueChange = { siteName = it.take(SITE_NAME_LIMIT) },
                        label = { Text(stringResource(R.string.creation_site_name)) },
                        placeholder = { Text(opened.name) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = headline,
                        onValueChange = { headline = it.take(HEADLINE_LIMIT) },
                        label = { Text(stringResource(R.string.creation_headline)) },
                        placeholder = { Text(opened.tagline) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it.take(24) },
                        label = { Text(stringResource(R.string.creation_site_phone)) },
                        isError = digits == null,
                        supportingText = {
                            Text(
                                stringResource(
                                    if (digits == null) R.string.creation_site_phone_error
                                    else R.string.creation_site_phone_hint,
                                ),
                            )
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (listOf(siteName, siteColor, headline, phone).any { it.isNotEmpty() }) TextButton(
                        onClick = {
                            siteName = ""
                            siteColor = ""
                            headline = ""
                            phone = ""
                        },
                    ) { Text(stringResource(R.string.creation_reset)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            selection.template = opened.id
                            selection.siteName = if (page.name == opened.name) "" else page.name
                            selection.siteColor = siteColor
                            selection.sitePhone = digits.orEmpty()
                            selection.siteHeadline = headline.trim()
                            onDismiss()
                        },
                        enabled = digits != null,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.creation_use_template)) }
                    OutlinedButton(onClick = { save.launch("airi-site.html") }, enabled = digits != null) {
                        Text(stringResource(R.string.creation_save_template))
                    }
                }
            }
        }
    }
}

@Composable
private fun Swatches(colors: List<String>, selected: String, onSelect: (String) -> Unit) {
    val heading = stringResource(R.string.creation_site_color)
    Text(heading, style = MaterialTheme.typography.bodySmall, color = AiriTheme.onSurfaceVariant)
    ChipLine {
        colors.forEachIndexed { index, color ->
            val label = stringResource(R.string.creation_color_option, index + 1)
            Box(
                Modifier.size(48.dp)
                    .selectable(selected = color == selected, role = Role.RadioButton, onClick = { onSelect(color) })
                    .semantics { contentDescription = label }
                    .padding(6.dp)
                    .clip(AiriTightShape)
                    .background(parse(color))
                    .border(1.dp, AiriTheme.outline, AiriTightShape),
                contentAlignment = Alignment.Center,
            ) {
                if (color == selected) Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White)
            }
        }
    }
}

@Composable
private fun Hero(template: WebTemplate, height: Dp, showTagline: Boolean = false) {
    val accent = parse(template.color)
    val fill = when (template.hero) {
        0 -> Modifier.background(accent)
        1 -> Modifier.background(Brush.linearGradient(listOf(accent, Color(0xFF101114))))
        else -> Modifier.background(Color.White)
    }
    val onHero = if (template.hero == 2) Ink else Color.White
    if (template.hero == 2) Box(Modifier.fillMaxWidth().height(4.dp).background(accent))
    Column(
        Modifier.fillMaxWidth().then(fill).heightIn(min = height).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = if (template.hero == 0) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            template.name, color = onHero, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (showTagline) Text(
            template.tagline, color = onHero.copy(alpha = 0.85f), fontSize = 11.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The page's main section in shapes, following [WebTemplate.layout]. */
@Composable
private fun Sketch(template: WebTemplate, modifier: Modifier) {
    val accent = parse(template.color)
    Column(modifier.clipToBounds(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        when (template.layout) {
            TemplateLayout.TILES -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(3) { index ->
                    Box(
                        Modifier.weight(1f).height(34.dp).clip(MaterialTheme.shapes.extraSmall)
                            .background(accent.copy(alpha = 0.14f + 0.13f * index)),
                    )
                }
            }
            TemplateLayout.MENU -> repeat(3) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(34.dp).height(4.dp).background(Ink.copy(alpha = 0.55f)))
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.width(14.dp).height(4.dp).background(accent))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Edge))
            }
            TemplateLayout.ROWS -> repeat(3) {
                Row(
                    Modifier.fillMaxWidth().border(1.dp, Edge).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).background(accent))
                    Box(Modifier.fillMaxWidth(0.55f).height(4.dp).background(Edge))
                }
            }
            TemplateLayout.STEPS -> repeat(3) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).clip(MaterialTheme.shapes.extraSmall).background(accent))
                    Box(Modifier.fillMaxWidth(0.6f).height(4.dp).background(Edge))
                }
            }
        }
    }
}

/**
 * A miniature of the page drawn from the same data as its HTML. No images and no WebView, so the
 * grid stays smooth.
 */
@Composable
private fun Miniature(template: WebTemplate, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = AiriTightShape,
        color = Paper,
        border = BorderStroke(1.dp, AiriTheme.outline),
    ) {
        Column {
            Hero(template, height = 76.dp, showTagline = true)
            Sketch(template, Modifier.fillMaxWidth().height(92.dp).padding(10.dp))
            Box(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                    .height(12.dp).clip(MaterialTheme.shapes.extraSmall).background(parse(template.color)),
            )
        }
    }
}

/** Script-free, offline preview. Links are ignored so it can never navigate away. */
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun TemplatePreview(html: String, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = {
            WebView(it).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                }
                // Otherwise the bottom sheet takes the drag and the page cannot scroll.
                setOnTouchListener { view, _ ->
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    false
                }
            }
        },
        update = { view ->
            if (view.tag != html) {
                view.tag = html
                view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
    )
}
