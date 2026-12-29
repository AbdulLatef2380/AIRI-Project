package com.airi.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Text and three colours of a deck: a reading preview, not a layout engine. */
internal class DeckPreview(val background: Long, val text: Long, val accent: Long, val slides: List<List<String>>)

private const val MAX_PART_BYTES = 1_000_000
private val SLIDE_PART = Regex("ppt/slides/slide(\\d{1,4})\\.xml")
private val PARAGRAPH = Regex("<a:p[ >].*?</a:p>", RegexOption.DOT_MATCHES_ALL)
private val RUN = Regex("<a:t>(.*?)</a:t>", RegexOption.DOT_MATCHES_ALL)

internal fun readDeck(input: InputStream): DeckPreview? {
    var theme = ""
    val slides = sortedMapOf<Int, List<String>>()
    ZipInputStream(input).use { zip ->
        while (slides.size < 100) {
            val entry = zip.nextEntry ?: break
            val number = SLIDE_PART.matchEntire(entry.name)?.groupValues?.get(1)?.toInt()
            if (number == null && entry.name != "ppt/theme/theme1.xml") continue
            val buffer = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            while (out.size() < MAX_PART_BYTES) {
                val read = zip.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            val xml = out.toString("UTF-8")
            if (number == null) theme = xml else slides[number] = PARAGRAPH.findAll(xml)
                .map { p -> RUN.findAll(p.value).joinToString("") { unescape(it.groupValues[1]) } }
                .filter { it.isNotBlank() }
                .toList()
        }
    }
    if (slides.isEmpty()) return null
    fun colour(slot: String, fallback: Long): Long {
        val block = theme.substringAfter("<a:$slot>", "").substringBefore("</a:$slot>")
        val hex = Regex("(?:srgbClr val|lastClr)=\"([0-9A-Fa-f]{6})\"").find(block)?.groupValues?.get(1)
        return hex?.let { 0xFF000000L or it.toLong(16) } ?: fallback
    }
    return DeckPreview(
        colour("lt1", 0xFFFFFFFF), colour("dk1", 0xFF000000), colour("accent1", 0xFF4F46E5),
        slides.values.toList(),
    )
}

private fun unescape(text: String) = text.replace("&lt;", "<").replace("&gt;", ">")
    .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

/** Slides as cards, each carrying the AIRI thread. [actions] keeps opening the real file one scroll away. */
@Composable
internal fun SlideDeckPreview(uri: android.net.Uri, actions: @Composable () -> Unit) {
    val context = LocalContext.current
    var loaded by remember(uri) { mutableStateOf(false) }
    val deck by produceState<DeckPreview?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openInputStream(uri)?.use(::readDeck) }.getOrNull()
        }
        loaded = true
    }
    val shown = deck
    if (shown == null) {
        if (loaded) actions() else Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val ink = Color(shown.text)
    val accent = Color(shown.accent)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(shown.slides) { index, lines ->
            Column(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))
                    .background(Color(shown.background)).padding(16.dp),
            ) {
                val style = LocalTextStyle.current.copy(textDirection = TextDirection.Content)
                Column(Modifier.weight(1f).fillMaxWidth()) {
                    lines.forEachIndexed { line, text ->
                        Text(
                            text,
                            modifier = Modifier.fillMaxWidth(),
                            style = style,
                            color = ink,
                            fontSize = if (line == 0) 18.sp else 12.sp,
                            fontWeight = if (line == 0) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val progress = if (shown.slides.size < 2) 0f else index.toFloat() / (shown.slides.size - 1)
                Box(Modifier.fillMaxWidth().height(8.dp), Alignment.CenterStart) {
                    HorizontalDivider(color = accent.copy(alpha = 0.4f))
                    Row(Modifier.fillMaxWidth()) {
                        if (progress > 0f) Spacer(Modifier.weight(progress))
                        Box(Modifier.size(8.dp).background(accent, CircleShape))
                        if (progress < 1f) Spacer(Modifier.weight(1f - progress))
                    }
                }
            }
        }
        item { Box(Modifier.fillMaxWidth().fillParentMaxHeight(0.5f)) { actions() } }
    }
}
