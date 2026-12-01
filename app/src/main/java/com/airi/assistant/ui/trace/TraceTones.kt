package com.airi.assistant.ui.trace

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.SemanticSuccess
import com.airi.assistant.ui.theme.SemanticWarn

/**
 * Shared colour roles for every agent-trace surface (inline panel, run card, log list, log detail).
 *
 * The trace screens used to hard-code their own greens and reds (`0xFF00C853`, `0xFF2E9E6B`,
 * `0xFFFF5252`, `0xFFFF6B6B`), so the same status looked different on each screen and the light
 * theme lost contrast. They now resolve from the active theme, the same way Generative UI does.
 */
@Composable
fun traceSuccessColor(): Color =
    if (AiriTheme.background.luminance() > 0.5f) Color(0xFF1B7F4C) else SemanticSuccess

@Composable
fun traceFailureColor(): Color = AiriTheme.error

@Composable
fun traceWarningColor(): Color =
    if (AiriTheme.background.luminance() > 0.5f) Color(0xFF9A6700) else SemanticWarn

@Composable
fun traceRunningColor(): Color = AiriTheme.primary

/** Card surface shared with the Generative UI card, so a trace and an interactive answer match. */
@Composable
fun traceCardSurface(): Color = AiriTheme.surfaceVariant.copy(alpha = 0.72f)

/**
 * True for trace rows produced by Generative UI (rendering an interactive document, or accepting /
 * rejecting an action the user took inside one). Those rows are user-meaningful, so the trace shows
 * them with a human title and the interactive-UI icon instead of the technical tool layout.
 */
fun isGenerativeUiTag(machineTag: String?): Boolean =
    machineTag?.startsWith("runtime_genui") == true
