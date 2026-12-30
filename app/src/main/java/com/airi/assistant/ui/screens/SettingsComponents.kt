package com.airi.assistant.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import com.airi.assistant.system.DefaultAssistantManager
import com.airi.assistant.ui.components.OnResumeEffect
import com.airi.assistant.ui.theme.SemanticSuccess
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Assistant
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.system.LanguageManager
import com.airi.assistant.system.LanguageOption
import com.airi.assistant.ui.AiriRoute
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.R
import androidx.compose.ui.res.stringResource

fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

@Composable
fun SettingsSurface(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape    = AIRIShapes.md,
        color    = AiriTheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content  = content
        )
    }
}

@Composable
fun SettingsCategoryHeader(icon: ImageVector, title: String) {
    Row(
        verticalAlignment     = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector     = icon,
            contentDescription = null,
            tint            = AiriTheme.onSurfaceVariant,
            modifier        = Modifier.size(18.dp)
        )
        Text(
            text       = title,
            fontSize   = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color      = AiriTheme.onBackground
        )
    }
}

@Composable
fun SettingsNavigationRow(label: String, sublabel: String = "", onClick: () -> Unit) {
    Row(
        modifier              = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment     = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, color = AiriTheme.onBackground)
            if (sublabel.isNotEmpty()) {
                Text(sublabel, fontSize = 11.sp, color = AiriTheme.onSurfaceVariant)
            }
        }
        Icon(
            imageVector        = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint               = AiriTheme.onSurfaceVariant.copy(alpha = 0.35f),
            modifier           = Modifier.size(18.dp)
        )
    }
}

@Composable
fun SettingsActionRow(
    label:      String,
    sublabel:   String  = "",
    destructive: Boolean = false,
    onClick:    () -> Unit
) {
    Row(
        modifier              = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment     = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text     = label,
                fontSize = 14.sp,
                    color    = if (destructive) AiriTheme.error else AiriTheme.onSurface
            )
            if (sublabel.isNotEmpty()) {
                Text(sublabel, fontSize = 11.sp, color = AiriTheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SettingsInfoRow(label: String, value: String) {
    Row(
        modifier              = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment     = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, color = AiriTheme.onSurfaceVariant)
        Text(value, fontSize = 13.sp, color = AiriTheme.onBackground)
    }
}

@Composable
fun LanguageSelector(
    selectedLanguage:   String,
    onLanguageSelected: (LanguageOption) -> Unit
) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Column(Modifier.selectableGroup()) {
        LanguageManager.supportedLanguages.forEachIndexed { index, lang ->
            if (index > 0) Divider(color = AiriTheme.outline.copy(alpha = 0.5f))
            val isSelected = lang.code == selectedLanguage
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = isSelected, role = Role.RadioButton) { onLanguageSelected(lang) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        lang.nativeName,
                        fontSize = 16.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = AiriTheme.onSurface,
                    )
                    // The same language named in the current UI language.
                    Text(
                        java.util.Locale(lang.code).getDisplayLanguage(locale),
                        fontSize = 12.sp,
                        color = AiriTheme.onSurfaceVariant,
                    )
                }
                RadioButton(selected = isSelected, onClick = null)
            }
        }
    }
}

@Composable
fun DefaultAssistantSection(activity: Activity?) {
    if (activity == null) return
    var isDefault by remember { mutableStateOf(DefaultAssistantManager.isDefaultAssistant(activity)) }
    OnResumeEffect { isDefault = DefaultAssistantManager.isDefaultAssistant(activity) }
    SettingsSection(
        title = stringResource(R.string.default_assistant),
        hint = stringResource(R.string.default_assistant_description),
    ) {
        if (isDefault) {
            Text(stringResource(R.string.assistant_is_default), fontSize = 14.sp, color = SemanticSuccess)
        }
        OutlinedButton(
            onClick = {
                runCatching {
                    if (isDefault) DefaultAssistantManager.openAssistantSettings(activity)
                    else DefaultAssistantManager.requestDefaultAssistant(activity)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = AIRIShapes.md,
        ) {
            Text(
                stringResource(if (isDefault) R.string.assistant_open_settings else R.string.assistant_set_default),
                color = AiriTheme.onSurface,
            )
        }
        if (!isDefault) {
            Text(stringResource(R.string.assistant_manual_path), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant)
            TextButton(onClick = { DefaultAssistantManager.openDefaultApps(activity) }) {
                Text(stringResource(R.string.assistant_open_default_apps), color = AiriTheme.onSurface)
            }
        }
    }
}

@Composable
fun ObservabilitySection(onNavigate: (String) -> Unit) {
    SettingsSurface {
        SettingsCategoryHeader(icon = Icons.Outlined.Analytics, title = stringResource(R.string.settings_observability))
        Spacer(Modifier.height(8.dp))
        SettingsNavigationRow(
            label    = stringResource(R.string.settings_observability_dashboard),
            sublabel = stringResource(R.string.settings_observability_desc)
        ) { onNavigate(AiriRoute.OBSERVABILITY) }
    }
}

@Composable
fun SkillsSection(onNavigate: (String) -> Unit) {
    SettingsSurface {
        SettingsCategoryHeader(icon = Icons.Outlined.Lightbulb, title = stringResource(R.string.settings_skills))
        Spacer(Modifier.height(8.dp))
        Text(
            text     = stringResource(R.string.settings_skills_desc),
            fontSize = 12.sp,
            color    = AiriTheme.onBackground.copy(alpha = 0.6f)
        )
        Spacer(Modifier.height(8.dp))
        SettingsNavigationRow(
            label    = stringResource(R.string.settings_skills),
            sublabel = ""
        ) { onNavigate(AiriRoute.SKILL_MANAGER) }
    }
}

@Composable
//  FIX: was a dead label — now navigates to ModelLibraryScreen where keys
// are actually entered via SecureApiKeyStore. onNavigate defaults to no-op so
// the AIModelsSettingsScreen zero-arg call still compiles; the call site in that
// screen is also updated to pass onNavigate.
fun ApiKeysSection(onNavigate: (String) -> Unit = {}) {
    SettingsSurface {
        SettingsCategoryHeader(icon = Icons.Outlined.Key, title = stringResource(R.string.settings_api_keys))
        Spacer(Modifier.height(4.dp))
        Text(
            text      = stringResource(R.string.settings_api_keys_desc),
            fontSize  = 12.sp,
            color     = AiriTheme.onSurfaceVariant,
            lineHeight = 17.sp
        )
        Spacer(Modifier.height(8.dp))
        SettingsNavigationRow(
            label    = stringResource(R.string.settings_manage_api_keys),
            sublabel = stringResource(R.string.settings_manage_api_keys_desc),
            onClick  = { onNavigate(com.airi.assistant.ui.AiriRoute.MODEL_LIBRARY) }
        )
    }
}
