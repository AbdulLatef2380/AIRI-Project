package com.airi.assistant.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.airi.assistant.ui.theme.AiriTheme

/** Indented lines for a list of archive paths; each folder appears once. */
internal fun fileTreeLines(paths: List<String>): List<Pair<Int, String>> {
    val seen = mutableSetOf<String>()
    val lines = mutableListOf<Pair<Int, String>>()
    paths.sorted().forEach { path ->
        val parts = path.trimEnd('/').split('/')
        parts.indices.forEach { depth ->
            if (seen.add(parts.take(depth + 1).joinToString("/"))) {
                val folder = depth < parts.lastIndex || path.endsWith("/")
                lines += depth to if (folder) "${parts[depth]}/" else parts[depth]
            }
        }
    }
    return lines
}

@Composable
internal fun FileTree(paths: List<String>, modifier: Modifier = Modifier) {
    // Paths read left to right, so the indentation must too, even in an RTL interface.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            fileTreeLines(paths).forEach { (depth, name) ->
                Text(
                    name,
                    modifier = Modifier.padding(start = (depth * 16).dp),
                    color = AiriTheme.onSurface,
                    style = TextStyle(textDirection = TextDirection.Ltr),
                )
            }
        }
    }
}
