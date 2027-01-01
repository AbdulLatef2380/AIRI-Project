package com.airi.assistant.ui.util

import com.airi.assistant.ui.theme.AiriLink
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.text.ContentTarget
import com.airi.assistant.ui.text.ContentUnitAction
import com.airi.assistant.ui.text.AssistantLink
import com.airi.assistant.ui.text.AssistantLinkPolicy
import com.airi.assistant.ui.theme.AiriTheme

/**
 * Streaming-safe Markdown renderer. Zero external dependencies — uses only
 * Compose AnnotatedString. Supports the full set of formatting common in
 * AI chat responses:
 *
 *   **bold** / __bold__          *italic* / _italic_
 *   `inline code`                ~~strikethrough~~
 *   # H1 / ## H2 / ### H3       - bullet / * bullet / 1. numbered
 *   ```lang\ncode block\n```     --- horizontal rule
 *
 * Streaming safety: every unclosed delimiter is emitted as literal text so
 * partial mid-stream responses never produce corrupted rendering.
 *
 * Performance: all parsing and AnnotatedString construction is done inside
 * remember(rawText) — exactly zero extra work on recompositions that don't
 * change the text content.
 */
@Composable
fun MarkdownText(
    rawText     : String,
    modifier    : Modifier = Modifier,
    textColor   : Color    = AiriTheme.onSurface.copy(alpha = 0.93f),
    baseFontSp  : Float    = 15f,
    lineHeightSp: Float    = 23f,
    onCopyCode  : ((String) -> Unit)? = null,
    onCopyCodeResult: ((String) -> Boolean)? = null,
    codeTargets : List<ContentTarget.Block> = emptyList(),
    onContentAction: ((ContentTarget, ContentUnitAction) -> Unit)? = null,
    onLinkClick: ((AssistantLink) -> Unit)? = null,
    verifiedExternalLinks: Set<String> = emptySet(),
) {
    // Theme roles keep the card readable in dark, light, and AMOLED modes.
    // The parent chat remains the only scrolling surface; this card never adds
    // horizontal or vertical scrolling of its own.
    val codeBack  = AiriTheme.surfaceVariant
    val codeFore  = AiriTheme.onSurface
    val ruleColor = textColor.copy(alpha = 0.12f)

    val blocks = remember(rawText, verifiedExternalLinks) {
        buildRenderBlocks(rawText, textColor, codeFore, baseFontSp, verifiedExternalLinks)
    }

    var codeIndex = 0
    Column(modifier = modifier) {
        blocks.forEachIndexed { idx, block ->
            when (block) {
                is RenderBlock.Prose -> {
                    if (block.topPad && idx > 0) Spacer(Modifier.height(10.dp))
                    val textStyle = TextStyle(
                        fontSize = block.fontSizeSp.sp,
                        lineHeight = (block.fontSizeSp * (lineHeightSp / baseFontSp)).sp,
                        fontWeight = block.fontWeight ?: FontWeight.Normal,
                    )
                    RoundedCodeText(block.annotated, textStyle, onLinkClick)
                }
                is RenderBlock.Code -> {
                    Spacer(Modifier.height(6.dp))
                    // Keep the same card identity while a fence is streaming.
                    // Incomplete blocks expose only the actions allowed by their
                    // target (normally copy), but never fall back to plain Text.
                    val target = codeTargets.getOrNull(codeIndex++)
                    key(target?.blockId ?: "code-${block.language}-${block.text.hashCode()}") {
                        CodeBlockCard(
                            language = block.language,
                            code = block.text,
                            codeBack = codeBack,
                            codeFore = codeFore,
                            onCopyCode = onCopyCode,
                            onCopyCodeResult = onCopyCodeResult,
                            target = target,
                            onContentAction = onContentAction,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                is RenderBlock.HRule -> {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(ruleColor)
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

/** Text whose inline code sits on rounded chips; a span background can only be a sharp rectangle. */
@Composable
private fun RoundedCodeText(
    text: AnnotatedString,
    style: TextStyle,
    onLinkClick: ((AssistantLink) -> Unit)?,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val chip = AiriTheme.onSurface.copy(alpha = 0.11f)
    val codes = remember(text) { text.getStringAnnotations(InlineCodeAnnotationTag, 0, text.length) }
    val chips = Modifier.drawBehind {
        val result = layout ?: return@drawBehind
        // While streaming, the layout can lag one frame behind the text.
        val length = result.layoutInput.text.length
        val side = 4.dp.toPx()
        val inset = 1.5.dp.toPx()
        val radius = CornerRadius(7.dp.toPx())
        codes.forEach { code ->
            if (code.start >= code.end || code.end > length) return@forEach
            // One chip per line the code occupies; per-character boxes stay right in mixed RTL/LTR text.
            (code.start until code.end).groupBy { result.getLineForOffset(it) }.forEach { (line, offsets) ->
                val boxes = offsets.map { result.getBoundingBox(it) }.filter { it.width > 0f }
                if (boxes.isNotEmpty()) {
                    val left = boxes.minOf { it.left } - side
                    val right = boxes.maxOf { it.right } + side
                    val top = result.getLineTop(line) + inset
                    val bottom = result.getLineBottom(line) - inset
                    drawRoundRect(chip, Offset(left, top), Size(right - left, bottom - top), radius)
                }
            }
        }
    }
    if (onLinkClick == null) {
        Text(text = text, style = style, modifier = chips, onTextLayout = { layout = it })
    } else {
        ClickableText(
            text = text,
            style = style,
            modifier = chips,
            onTextLayout = { layout = it },
            onClick = { offset ->
                text.getStringAnnotations(AssistantLinkAnnotationTag, offset, offset)
                    .firstOrNull()?.item
                    ?.let(AssistantLinkPolicy::classify)
                    ?.let(onLinkClick)
            },
        )
    }
}

private const val InlineCodeAnnotationTag = "AIRI_INLINE_CODE"

private sealed class RenderBlock {
    data class Prose(
        val annotated  : AnnotatedString,
        val topPad     : Boolean     = false,
        val fontSizeSp : Float       = 15f,
        val fontWeight : FontWeight? = null
    ) : RenderBlock()
    data class Code(val language: String, val text: String, val complete: Boolean) : RenderBlock()
    object HRule : RenderBlock()
}

private val FENCE_LANGUAGE_SEPARATOR = Regex("\\s+")
private val FENCE_OPEN = Regex("^[ \\t]*(`{3,})([^`]*)$")
private val FENCE_CLOSE = Regex("^[ \\t]*(`{3,})[ \\t]*$")
private val HORIZONTAL_RULE = Regex("^[-*_]{3,}\\s*$")
private val HEADING_LINE = Regex("^(#{1,6})\\s+(.+)")
private val BULLET_LINE = Regex("^(\\s*)[-*+•◦▪]\\s+(.+)")
private val ORDERED_LINE = Regex("^(\\s*)([0-9٠-٩۰-۹]+)[.)]\\s+(.+)")

private fun buildRenderBlocks(
    text     : String,
    textColor: Color,
    codeFore : Color,
    baseFsp  : Float,
    verifiedExternalLinks: Set<String>,
): List<RenderBlock> {
    val out   = mutableListOf<RenderBlock>()
    val lines = text.split('\n')
    var i     = 0

    while (i < lines.size) {
        val line    = lines[i]

        // Fenced code block — a closing fence must be at least as long as the
        // opening fence, so literal triple-backticks inside a four-backtick
        // block cannot truncate the user's code.
        val opening = FENCE_OPEN.find(line)
        if (opening != null) {
            val fenceLength = opening.groupValues[1].length
            val language = opening.groupValues[2].trim().split(FENCE_LANGUAGE_SEPARATOR).firstOrNull().orEmpty().ifBlank { "text" }
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size) {
                val closing = FENCE_CLOSE.find(lines[i])
                if (closing != null && closing.groupValues[1].length >= fenceLength) break
                codeLines.add(lines[i]); i++
            }
            val complete = i < lines.size
            if (complete) i++
            out += RenderBlock.Code(language, codeLines.joinToString("\n"), complete)
            continue
        }

        // Horizontal rule
        if (HORIZONTAL_RULE.matches(line)) {
            out += RenderBlock.HRule; i++; continue
        }

        // Heading  # / ## / ###
        val hm = HEADING_LINE.find(line)
        if (hm != null) {
            val level  = hm.groupValues[1].length
            val fsp    = when (level) { 1 -> baseFsp + 7f; 2 -> baseFsp + 4f; else -> baseFsp + 2f }
            val weight = if (level <= 2) FontWeight.Bold else FontWeight.SemiBold
            out += RenderBlock.Prose(
                annotated  = inlineAnnotated(hm.groupValues[2], textColor, codeFore, verifiedExternalLinks),
                topPad     = out.isNotEmpty(),
                fontSizeSp = fsp,
                fontWeight = weight
            )
            i++; continue
        }

        // Bullet list item. Arabic-speaking models commonly emit a literal
        // bullet glyph instead of Markdown's -, *, or + marker.
        val bm = BULLET_LINE.find(line)
        if (bm != null) {
            val indent = (bm.groupValues[1].length / 2).coerceAtMost(3)
            out += RenderBlock.Prose(
                annotated = buildAnnotatedString {
                    withStyle(SpanStyle(color = textColor.copy(alpha = 0.42f))) {
                        append("${"  ".repeat(indent)}• ")
                    }
                    append(inlineAnnotated(bm.groupValues[2], textColor, codeFore, verifiedExternalLinks))
                }
            )
            i++; continue
        }

        // Ordered list item  1. 2. 3. …, including Arabic-Indic digits.
        val nm = ORDERED_LINE.find(line)
        if (nm != null) {
            val indent = (nm.groupValues[1].length / 2).coerceAtMost(3)
            val num    = nm.groupValues[2]
            out += RenderBlock.Prose(
                annotated = buildAnnotatedString {
                    withStyle(SpanStyle(color = textColor.copy(alpha = 0.42f))) {
                        append("${"  ".repeat(indent)}$num. ")
                    }
                    append(inlineAnnotated(nm.groupValues[3], textColor, codeFore, verifiedExternalLinks))
                }
            )
            i++; continue
        }

        // Blank line — skip
        if (line.isBlank()) { i++; continue }

        // Regular paragraph: set apart from what precedes it, so paragraphs do not merge into a wall.
        out += RenderBlock.Prose(
            annotated = inlineAnnotated(line, textColor, codeFore, verifiedExternalLinks),
            topPad = out.isNotEmpty(),
        )
        i++
    }
    return out
}

private const val AssistantLinkAnnotationTag = "AIRI_ASSISTANT_LINK"

private fun inlineAnnotated(text: String, textColor: Color, codeFore: Color, verifiedExternalLinks: Set<String>): AnnotatedString =
    buildAnnotatedString {
        withStyle(SpanStyle(color = textColor)) {
            parseInline(text, this, codeFore, verifiedExternalLinks)
        }
    }

private const val FILE_EXTENSIONS =
    "kts|kt|java|py|tsx|ts|jsx|json|js|xml|yaml|yml|md|txt|html|css|sh|gradle|toml|zip|apk|aab|pdf|docx|xlsx|pptx|" +
        "csv|png|jpeg|jpg|webp|svg|mp3|mp4|cpp|rs|swift|dart|properties|log|sql|c|h|go|env"

/** Inline code that names something to open: a file, a path or a web address. */
private val REFERENCE_CODE = Regex(
    "(?:https?://|www\\.)\\S+|(?!\\.(?:pptx|docx|xlsx|pdf|csv)$)[^\\s()=]*\\.(?:$FILE_EXTENSIONS)|(?:\\.{0,2}/)[\\w.\\-]+(?:/[\\w.\\-]+)*/?|(?:[\\w.\\-]+/)+",
    RegexOption.IGNORE_CASE,
)

/** A file name written without backticks. Ambiguous extensions ("Node.js") are left alone. */
private val BARE_FILE_NAME = Regex(
    "[A-Za-z0-9_\\-]+(?:\\.[A-Za-z0-9_\\-]+)*\\.(?:kts|kt|java|py|json|xml|yaml|yml|md|txt|html|css|gradle|zip|apk|" +
        "pdf|docx|xlsx|pptx|csv|png|jpeg|jpg|svg|mp3|mp4)(?![A-Za-z0-9_\\-])",
)

private val boldSpan   = SpanStyle(fontWeight = FontWeight.Bold)
private val italicSpan = SpanStyle(fontStyle  = FontStyle.Italic)
private val strikeSpan = SpanStyle(textDecoration = TextDecoration.LineThrough)
private val linkSpan = SpanStyle(
    color = AiriLink,
    textDecoration = TextDecoration.Underline,
)

private fun parseInline(text: String, out: AnnotatedString.Builder, codeFore: Color, verifiedExternalLinks: Set<String>) {
    val codeSpan = SpanStyle(
        fontFamily = FontFamily.Monospace,
        color      = codeFore,
        fontSize   = 13.sp
    )
    var i = 0
    while (i < text.length) {

        // Inline code wins over every other token, including link-looking text.
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i) {
                // The background is drawn as a rounded chip behind the text (see RoundedCodeText).
                out.pushStringAnnotation(InlineCodeAnnotationTag, "")
                val code = text.substring(i + 1, end)
                val span = if (REFERENCE_CODE.matches(code)) codeSpan.copy(color = AiriLink) else codeSpan
                out.withStyle(span) { append(code) }
                out.pop()
                i = end + 1; continue
            }
        }

        if (i == 0 || !(text[i - 1].isLetterOrDigit() || text[i - 1] in "._-/@:")) {
            val file = BARE_FILE_NAME.matchAt(text, i)
            if (file != null) {
                out.pushStringAnnotation(InlineCodeAnnotationTag, "")
                out.withStyle(codeSpan.copy(color = AiriLink)) { append(file.value) }
                out.pop()
                i += file.value.length; continue
            }
        }

        // Markdown links: [label](https://…, airi://…, content://…).
        if (text[i] == '[') {
            val closeLabel = text.indexOf("](", i + 1)
            if (closeLabel > i + 1) {
                val closeUrl = text.indexOf(')', closeLabel + 2)
                if (closeUrl > closeLabel + 2) {
                    val label = text.substring(i + 1, closeLabel)
                    val rawUrl = text.substring(closeLabel + 2, closeUrl)
                    if (AssistantLinkPolicy.classify(rawUrl, allowExternalWeb = verifiedExternalLinks.contains(rawUrl)) != null) {
                        val start = out.length
                        out.withStyle(linkSpan) { append(label) }
                        out.addStringAnnotation(AssistantLinkAnnotationTag, rawUrl, start, out.length)
                        i = closeUrl + 1; continue
                    }
                }
            }
        }

        // Bare websites are links too, while punctuation remains ordinary prose.
        if (text[i] == 'h' || text[i] == 'w') {
            val rawUrl = AssistantLinkPolicy.bareLinkAt(text, i)
            val normalized = rawUrl?.let { if (it.startsWith("www.", ignoreCase = true)) "https://$it" else it }
            if (normalized != null && AssistantLinkPolicy.classify(normalized) != null) {
                val start = out.length
                out.withStyle(linkSpan) { append(rawUrl) }
                out.addStringAnnotation(AssistantLinkAnnotationTag, normalized, start, out.length)
                i += rawUrl.length; continue
            }
        }

        // Bold: **text** or __text__
        if (i + 1 < text.length &&
            ((text[i] == '*' && text[i + 1] == '*') || (text[i] == '_' && text[i + 1] == '_'))) {
            val delim = text.substring(i, i + 2)
            val end   = text.indexOf(delim, i + 2)
            if (end > i + 2) {
                out.withStyle(boldSpan) {
                    parseInline(text.substring(i + 2, end), this, codeFore, verifiedExternalLinks)
                }
                i = end + 2; continue
            }
        }

        // Italic: *text* or _text_ (guarded against ** and __ already consumed above)
        if ((text[i] == '*' || text[i] == '_') &&
            (i + 1 < text.length && text[i + 1] != text[i]) &&
            (i == 0 || text[i - 1] != text[i])) {
            val delim = text[i].toString()
            val end   = text.indexOf(delim, i + 1)
            if (end > i + 1 && (end + 1 >= text.length || text[end + 1] != text[i])) {
                out.withStyle(italicSpan) {
                    parseInline(text.substring(i + 1, end), this, codeFore, verifiedExternalLinks)
                }
                i = end + 1; continue
            }
        }

        // Strikethrough: ~~text~~
        if (i + 1 < text.length && text[i] == '~' && text[i + 1] == '~') {
            val end = text.indexOf("~~", i + 2)
            if (end > i + 2) {
                out.withStyle(strikeSpan) {
                    parseInline(text.substring(i + 2, end), this, codeFore, verifiedExternalLinks)
                }
                i = end + 2; continue
            }
        }

        // Literal character
        out.append(text[i])
        i++
    }
}
