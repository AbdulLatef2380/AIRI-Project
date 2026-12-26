package com.airi.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme

/** A titled group: the heading sits outside the card so the card holds only controls. */
@Composable
fun SettingsSection(title: String, hint: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.padding(horizontal = 4.dp)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = AiriTheme.onBackground)
            if (hint != null) Text(hint, fontSize = 13.sp, lineHeight = 18.sp, color = AiriTheme.onSurfaceVariant)
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = AIRIShapes.xl,
            color = AiriTheme.surface,
            border = BorderStroke(1.dp, AiriTheme.outline),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
        }
    }
}

/** Equal-width single choice. Options wrap onto rows of [columns] so long labels never clip. */
@Composable
fun <T> ChoiceGrid(options: List<Pair<T, String>>, selected: T, columns: Int, onSelect: (T) -> Unit) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(columns).forEach { rowOptions ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowOptions.forEach { (value, label) ->
                    val isSelected = value == selected
                    Surface(
                        onClick = { onSelect(value) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics {
                            role = Role.RadioButton
                            this.selected = isSelected
                        },
                        shape = AIRIShapes.md,
                        color = if (isSelected) AiriTheme.onSurface else AiriTheme.surfaceVariant,
                        contentColor = if (isSelected) AiriTheme.surface else AiriTheme.onSurface,
                    ) {
                        Box(Modifier.padding(horizontal = 8.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
                            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        }
                    }
                }
                repeat(columns - rowOptions.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
