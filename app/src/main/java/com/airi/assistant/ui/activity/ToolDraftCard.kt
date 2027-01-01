package com.airi.assistant.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.core.ToolDraft
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme

private const val PREVIEW_LINES = 8

/** The file as it is being written: its last lines, or all that is kept after a tap. */
@Composable
internal fun ToolDraftCard(draft: ToolDraft, modifier: Modifier = Modifier) {
    val colors = traceColors()
    var open by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .testTag("agent-tool-draft")
            .clip(AIRIShapes.md)
            .background(colors.surface)
            .clickable(role = Role.Button) { open = !open }
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Edit, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(if (draft.complete) R.string.tool_draft_ready else R.string.tool_draft_writing),
                    style = MaterialTheme.typography.labelMedium,
                    color = AiriTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    draft.fileName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                pluralStringResource(R.plurals.tool_draft_lines, draft.lines, draft.lines),
                style = MaterialTheme.typography.labelSmall,
                color = AiriTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = colors.muted,
                modifier = Modifier.padding(start = 6.dp).size(18.dp),
            )
        }
        val scroll = rememberScrollState()
        // Opened, stay on the line being written.
        LaunchedEffect(scroll.maxValue, open) { if (open && !draft.complete) scroll.scrollTo(scroll.maxValue) }
        val shown = if (open) draft.tail else draft.tail.lines().takeLast(PREVIEW_LINES).joinToString("\n")
        Column(
            Modifier.fillMaxWidth().padding(top = 8.dp).clip(AIRIShapes.md).background(colors.code)
                .then(if (open) Modifier.heightIn(max = 360.dp).verticalScroll(scroll) else Modifier)
                .padding(8.dp),
        ) {
            Text(
                shown,
                color = colors.codeText,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                maxLines = if (open) Int.MAX_VALUE else PREVIEW_LINES,
                overflow = TextOverflow.Clip,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (open && draft.cut) {
            Text(
                stringResource(R.string.tool_draft_cut),
                style = MaterialTheme.typography.labelSmall,
                color = AiriTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
