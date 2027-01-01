package com.airi.assistant.ui.screens

import com.airi.assistant.ui.theme.*

import com.airi.assistant.ui.theme.AiriTheme
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.ExecOrigin
import com.airi.assistant.execution.PrivacyLevel
import com.airi.assistant.execution.prefs.ExecModePreferences
import com.airi.assistant.execution.accounting.TokenAccountant
import com.airi.assistant.ui.theme.CosmicAccent
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R

// ExecutionModePanel — User control layer for the Hybrid Execution system
private val CloudColor: Color get() = CosmicAccentAlt  // light blue
private val LocalColor: Color get() = SemanticSuccess  // green
private val HybridColor: Color get() = CosmicAccentAlt  // purple
private val WarnAmber: Color get() = SemanticWarn

@Composable
private fun dimWhite() = AiriTheme.onSurface.copy(alpha = 0.55f)
@Composable
private fun subtleWhite() = AiriTheme.onSurface.copy(alpha = 0.35f)

/**
 * Full execution mode control panel.
 */
@Composable
fun ExecutionModePanel(
    currentMode:            ExecutionMode,
    currentPrivacy:         PrivacyLevel,
    internetGranted:        Boolean,
    offlineFallback:        Boolean,
    preferredProvider:      CloudProvider,
    cloudTokensUsed:        Int,
    cloudTokensCap:         Int,
    historicalStats:        Map<String, TokenAccountant.HistoricalStats> = emptyMap(),
    onModeChange:           (ExecutionMode) -> Unit,
    onPrivacyChange:        (PrivacyLevel)  -> Unit,
    onInternetPermChange:   (Boolean)       -> Unit,
    onOfflineFallbackChange:(Boolean)       -> Unit,
    onProviderChange:       (CloudProvider) -> Unit
) {
    SettingsSurface {
        SettingsCategoryHeader(
            icon  = Icons.Outlined.Hub,
            title = stringResource(R.string.execution_mode)
        )
        Spacer(Modifier.height(12.dp))
        ExecutionMode.entries.forEach { mode ->
            ExecModeOption(
                mode       = mode,
                selected   = mode == currentMode,
                onSelected = { onModeChange(mode) }
            )
            if (mode != ExecutionMode.entries.last()) Spacer(Modifier.height(6.dp))
        }
        AnimatedVisibility(
            visible = currentMode != ExecutionMode.LOCAL_ONLY,
            enter   = expandVertically(),
            exit    = shrinkVertically()
        ) {
            Column {
                Spacer(Modifier.height(12.dp))
                Divider(color = AiriTheme.onBackground.copy(alpha = 0.14f))
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.internet_permission),
                            color = AiriTheme.onBackground,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            stringResource(R.string.internet_permission_desc),
                            color = dimWhite(),
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked         = internetGranted,
                        onCheckedChange = onInternetPermChange,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor  = CosmicAccent,
                            checkedTrackColor  = CosmicAccent.copy(alpha = 0.3f)
                        )
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = internetGranted && currentMode != ExecutionMode.LOCAL_ONLY,
            enter   = expandVertically(),
            exit    = shrinkVertically()
        ) {
            Column {
                Spacer(Modifier.height(12.dp))
                Divider(color = AiriTheme.onBackground.copy(alpha = 0.14f))
                Spacer(Modifier.height(12.dp))

                // Provider preference
                SettingsCategoryHeader(icon = Icons.Outlined.Cloud, title = stringResource(R.string.preferred_provider))
                Spacer(Modifier.height(8.dp))
                CloudProviderSelector(
                    current    = preferredProvider,
                    onSelected = onProviderChange
                )

                Spacer(Modifier.height(12.dp))
                Divider(color = AiriTheme.onBackground.copy(alpha = 0.14f))
                Spacer(Modifier.height(12.dp))

                // Offline fallback toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.offline_fallback),
                            color = AiriTheme.onBackground,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            stringResource(R.string.offline_fallback_desc),
                            color = dimWhite(),
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked         = offlineFallback,
                        onCheckedChange = onOfflineFallbackChange,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = CosmicAccent,
                            checkedTrackColor = CosmicAccent.copy(alpha = 0.3f)
                        )
                    )
                }

                // Cloud token usage
                if (cloudTokensCap > 0) {
                    Spacer(Modifier.height(12.dp))
                    CloudTokenUsageBar(used = cloudTokensUsed, cap = cloudTokensCap)
                }
                HistoricalModelUsage(stats = historicalStats)
            }
        }
        Spacer(Modifier.height(12.dp))
        Divider(color = AiriTheme.onBackground.copy(alpha = 0.14f))
        Spacer(Modifier.height(12.dp))
        SettingsCategoryHeader(icon = Icons.Outlined.Shield, title = stringResource(R.string.privacy_level))
        Spacer(Modifier.height(8.dp))
        PrivacyLevel.entries.forEach { level ->
            PrivacyLevelOption(
                level      = level,
                selected   = level == currentPrivacy,
                onSelected = { onPrivacyChange(level) }
            )
            if (level != PrivacyLevel.entries.last()) Spacer(Modifier.height(4.dp))
        }

        // Warning when privacy overrides mode
        if (currentPrivacy == PrivacyLevel.MAXIMUM && currentMode != ExecutionMode.LOCAL_ONLY) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AIRIShapes.xs)
                    .background(WarnAmber.copy(alpha = 0.1f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Info, null,
                    tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.exec_privacy_override, when (currentMode) {
                        ExecutionMode.LOCAL_ONLY -> stringResource(R.string.exec_mode_local_name)
                        ExecutionMode.CLOUD_ONLY -> stringResource(R.string.exec_mode_cloud_name)
                        ExecutionMode.HYBRID -> stringResource(R.string.exec_mode_hybrid_name)
                    }),
                    color = WarnAmber,
                    fontSize = 12.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
private fun ExecModeOption(
    mode:       ExecutionMode,
    selected:   Boolean,
    onSelected: () -> Unit
) {
    val (icon, accentColor) = when (mode) {
        ExecutionMode.LOCAL_ONLY -> Icons.Outlined.PhoneAndroid to LocalColor
        ExecutionMode.CLOUD_ONLY -> Icons.Outlined.Cloud        to CloudColor
        ExecutionMode.HYBRID     -> Icons.Outlined.Hub          to HybridColor
    }

    Surface(
        onClick  = onSelected,
        shape    = AIRIShapes.md,
        color    = if (selected) accentColor.copy(alpha = 0.10f)
                   else AiriTheme.surfaceVariant,
        border   = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (selected) accentColor.copy(alpha = 0.45f)
            else AiriTheme.outline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = AiriTheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    when (mode) {
                        ExecutionMode.LOCAL_ONLY -> stringResource(R.string.exec_mode_local_name)
                        ExecutionMode.CLOUD_ONLY -> stringResource(R.string.exec_mode_cloud_name)
                        ExecutionMode.HYBRID -> stringResource(R.string.exec_mode_hybrid_name)
                    },
                    color      = if (selected) AiriTheme.onSurface else dimWhite(),
                    fontSize   = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                )
                Text(
                    when (mode) {
                        ExecutionMode.LOCAL_ONLY -> stringResource(R.string.exec_mode_local_desc)
                        ExecutionMode.CLOUD_ONLY -> stringResource(R.string.exec_mode_cloud_desc)
                        ExecutionMode.HYBRID -> stringResource(R.string.exec_mode_hybrid_desc)
                    },
                    color    = if (selected) dimWhite() else subtleWhite(),
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
        }
    }
}

@Composable
private fun PrivacyLevelOption(
    level:      PrivacyLevel,
    selected:   Boolean,
    onSelected: () -> Unit
) {
    val accentColor = when (level) {
        PrivacyLevel.MAXIMUM     -> LocalColor
        PrivacyLevel.BALANCED    -> CosmicAccent
        PrivacyLevel.PERFORMANCE -> CloudColor
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AIRIShapes.xs)
            .background(if (selected) accentColor.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(onClick = onSelected)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick  = onSelected,
            colors   = RadioButtonDefaults.colors(selectedColor = accentColor)
        )
        Spacer(Modifier.width(6.dp))
        Column {
            Text(
                when (level) {
                    PrivacyLevel.MAXIMUM -> stringResource(R.string.privacy_maximum)
                    PrivacyLevel.BALANCED -> stringResource(R.string.privacy_balanced)
                    PrivacyLevel.PERFORMANCE -> stringResource(R.string.privacy_performance)
                },
                color      = if (selected) AiriTheme.onSurface else dimWhite(),
                fontSize   = 12.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
            )
            Text(
                when (level) {
                    PrivacyLevel.MAXIMUM -> stringResource(R.string.privacy_maximum_desc)
                    PrivacyLevel.BALANCED -> stringResource(R.string.privacy_balanced_desc)
                    PrivacyLevel.PERFORMANCE -> stringResource(R.string.privacy_performance_desc)
                },
                color    = subtleWhite(),
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
    }
}

@Composable
private fun CloudProviderSelector(
    current:    CloudProvider,
    onSelected: (CloudProvider) -> Unit
) {
    val providers = CloudProvider.entries.filter { it != CloudProvider.BRAVE }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        providers.forEach { provider ->
            val sel = provider == current
            Box(
                modifier = Modifier
                    .widthIn(min = 108.dp, max = 144.dp)
                    .clip(AIRIShapes.xs)
                    .background(
                        if (sel) CosmicAccent.copy(alpha = 0.16f)
                        else AiriTheme.onSurface.copy(alpha = 0.05f)
                    )
                    .border(
                        if (sel) 1.5.dp else 1.dp,
                        if (sel) CosmicAccent.copy(alpha = 0.5f)
                        else AiriTheme.outline,
                        AIRIShapes.xs
                    )
                    .clickable { onSelected(provider) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = providerLabel(provider),
                        color = if (sel) CosmicAccent else AiriTheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        style = TextStyle(textDirection = TextDirection.Content),
                        maxLines = 2
                    )
                    if (sel) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = stringResource(R.string.preferred_provider_badge),
                            color = CosmicAccent,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun providerLabel(provider: CloudProvider): String = when (provider) {
    CloudProvider.GEMINI -> stringResource(R.string.provider_google_gemini)
    CloudProvider.OPENAI -> stringResource(R.string.provider_openai)
    CloudProvider.ANTHROPIC -> stringResource(R.string.provider_anthropic_claude)
    CloudProvider.OPENROUTER -> stringResource(R.string.provider_openrouter)
    CloudProvider.KIMI -> stringResource(R.string.provider_moonshot_kimi)
    CloudProvider.CUSTOM -> stringResource(R.string.provider_custom_endpoint)
    CloudProvider.BRAVE -> stringResource(R.string.provider_brave_search)
}

@Composable
private fun HistoricalModelUsage(stats: Map<String, TokenAccountant.HistoricalStats>) {
    if (stats.isEmpty()) return
    Spacer(Modifier.height(12.dp))
    Text(stringResource(R.string.exec_historical_usage), color = dimWhite(), fontSize = 12.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(4.dp))
    stats.values.sortedByDescending { it.totalTokens }.take(3).forEach { stat ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("${stat.providerId} · ${stat.modelId}", color = subtleWhite(), fontSize = 12.sp,
                modifier = Modifier.weight(1f))
            Text(stringResource(R.string.exec_tokens, stat.totalTokens), color = dimWhite(), fontSize = 12.sp)
        }
    }
}

@Composable
private fun CloudTokenUsageBar(used: Int, cap: Int) {
    val pct = (used.toFloat() / cap.toFloat()).coerceIn(0f, 1f)
    val color = when {
        pct > 0.9f -> SemanticError
        pct > 0.7f -> WarnAmber
        else       -> CosmicAccent
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(stringResource(R.string.cloud_usage_label), color = dimWhite(), fontSize = 12.sp)
            Text(stringResource(R.string.tokens_capacity, used, cap), color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(AiriTheme.onSurface.copy(alpha = 0.08f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(pct)
                    .fillMaxHeight()
                    .background(color)
            )
        }
    }
}
