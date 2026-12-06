package com.airi.assistant.ui.text

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.util.MarkdownText

/**
 * BidiAwareMarkdownRenderer — renders markdown text with correct BiDi isolation.
 *
 * Key behaviours:
 *  - Code blocks (```` ``` ```` and `` ` ``) are always rendered LTR regardless
 *    of surrounding text direction (code is always LTR)
 *  - Arabic prose surrounding inline English words gets LTR isolation marks
 *    injected via [LanguageRuntimeManager.isolateLatinRuns]
 *  - The outer [DirectionalContent] wrapper sets the correct LayoutDirection
 *    so Compose layout (alignment, icon mirroring) matches the text
 *  - Streaming text is re-evaluated as content grows, preventing an English
 *    prefix from locking a later Arabic response into LTR (or vice versa).
 */
@Composable
fun BidiAwareMarkdownRenderer(
    text: String,
    modifier: Modifier = Modifier,
    isStreaming: Boolean = false,
    textColor: Color = AiriTheme.onSurface.copy(alpha = 0.93f),
    fillWidth: Boolean = true,
    onCopyCode: ((String) -> Unit)? = null,
    onCopyCodeResult: ((String) -> Boolean)? = null,
    codeTargets: List<ContentTarget.Block> = emptyList(),
    onContentAction: ((ContentTarget, ContentUnitAction) -> Unit)? = null,
    onLinkClick: ((AssistantLink) -> Unit)? = null,
    verifiedExternalLinks: Set<String> = emptySet(),
) {
    val direction = remember(text) {
        LanguageRuntimeManager.analyseDirection(text)
    }
    val layoutDir = LanguageRuntimeManager.toLayoutDirection(direction)

    // Process text: isolate inline Latin runs for RTL/mixed content
    val processedText = remember(text) {
        when (direction) {
            LanguageRuntimeManager.DominantDirection.RTL,
            LanguageRuntimeManager.DominantDirection.MIXED  -> isolateProseOutsideFences(text)
            else                                             -> text
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
        MarkdownText(
            rawText  = processedText,
            modifier = if (fillWidth) modifier.fillMaxWidth() else modifier,
            textColor = textColor,
            onCopyCode = onCopyCode,
            onCopyCodeResult = onCopyCodeResult,
            codeTargets = codeTargets,
            onContentAction = onContentAction,
            onLinkClick = onLinkClick,
            verifiedExternalLinks = verifiedExternalLinks,
        )
    }
}

/** Directional marks are presentation-only and must not enter code payloads. */
private fun isolateProseOutsideFences(text: String): String {
    val ranges = AssistantContentClassifier.fencedCodeRanges(text)
    if (ranges.isEmpty()) return LanguageRuntimeManager.isolateLatinRuns(text)
    val output = StringBuilder(text.length + 16)
    var cursor = 0
    ranges.forEach { range ->
        if (range.start > cursor) {
            output.append(LanguageRuntimeManager.isolateLatinRuns(text.substring(cursor, range.start)))
        }
        output.append(text.substring(range.start, range.end))
        cursor = range.end
    }
    if (cursor < text.length) output.append(LanguageRuntimeManager.isolateLatinRuns(text.substring(cursor)))
    return output.toString()
}

/**
 * MixedLanguageTextFormatter — formats an [AnnotatedString] with proper
 * span styles for code, bold, italic across BiDi boundaries.
 *
 * Used for inline rendering where MarkdownText overhead is too high
 * (e.g., chat message title spans).
 */
object MixedLanguageTextFormatter {

    fun format(raw: String): AnnotatedString = buildAnnotatedString {
        var cursor = 0
        val codeBlockRegex = Regex("```[\\s\\S]*?```|`[^`]+`")
        val boldRegex      = Regex("\\*\\*[^*]+\\*\\*")
        val italicRegex    = Regex("\\*[^*]+\\*")

        val matches = (codeBlockRegex.findAll(raw) + boldRegex.findAll(raw) + italicRegex.findAll(raw))
            .sortedBy { it.range.first }

        for (match in matches) {
            if (match.range.first > cursor) {
                val segment = raw.substring(cursor, match.range.first)
                append(LanguageRuntimeManager.isolateLatinRuns(segment))
            }
            val inner = match.value
            when {
                inner.startsWith("```") -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
                    append(inner.removeSurrounding("```").trim())
                }
                inner.startsWith("`") -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
                    append(inner.removeSurrounding("`"))
                }
                inner.startsWith("**") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(inner.removeSurrounding("**"))
                }
                inner.startsWith("*") -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(inner.removeSurrounding("*"))
                }
                else -> append(inner)
            }
            cursor = match.range.last + 1
        }
        if (cursor < raw.length) append(LanguageRuntimeManager.isolateLatinRuns(raw.substring(cursor)))
    }
}
