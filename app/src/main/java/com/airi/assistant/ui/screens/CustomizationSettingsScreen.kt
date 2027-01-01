package com.airi.assistant.ui.screens

import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import com.airi.assistant.ui.theme.AiriAccent
import kotlinx.coroutines.launch
import com.airi.assistant.ui.components.rememberConfirmAction
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.airi.assistant.ui.theme.AiriTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.AiriRoute
import com.airi.assistant.ui.theme.ThemeMode
import com.airi.assistant.ui.theme.ThemePreferences
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.profile.UserPreferenceProfileStore
import com.airi.assistant.profile.UserPreferences
import com.airi.assistant.domain.prompt.GenerationSettings
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.airi.assistant.profile.UserPreferenceProfile
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AmoledColorScheme
import com.airi.assistant.ui.theme.DarkColorScheme
import com.airi.assistant.ui.theme.LightColorScheme

private const val MAX_CUSTOM_INSTRUCTIONS = 2000
private const val INSTRUCTIONS_DEBOUNCE_MS = 500L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomizationSettingsScreen(
    viewModel:  ChatViewModel,
    onBack:     () -> Unit,
    onNavigate: (String) -> Unit
) {
    val memoryScope = androidx.compose.runtime.rememberCoroutineScope()
    val memoryContext = androidx.compose.ui.platform.LocalContext.current
    val askConfirm = rememberConfirmAction()
    val context            = LocalContext.current
    val themePrefs         = remember { ThemePreferences.get(context) }
    val themeMode          by themePrefs.themeMode.collectAsState()
    val accent             by themePrefs.accent.collectAsState()
    val preferenceStore    = remember { UserPreferenceProfileStore.get(context) }
    val preferenceProfile  by preferenceStore.profile.collectAsState()

    val systemPrompt       by viewModel.systemPrompt.collectAsState()
    val responseStyleState by viewModel.responseStyle.collectAsState()
    var customInstructions by rememberSaveable { mutableStateOf(systemPrompt.take(MAX_CUSTOM_INSTRUCTIONS)) }
    val persona by remember { com.airi.assistant.core.ServiceLocator.userProfileRepository.profile }.collectAsState()
    var personaName by rememberSaveable { mutableStateOf(persona.airiPersonaName) }

    // Audit 3.2: save after a pause instead of on every keystroke, and flush on leaving the screen.
    val latestInstructions by rememberUpdatedState(customInstructions)
    LaunchedEffect(customInstructions) {
        delay(INSTRUCTIONS_DEBOUNCE_MS)
        if (customInstructions != systemPrompt) viewModel.setSystemPrompt(customInstructions)
    }
    DisposableEffect(Unit) {
        onDispose { viewModel.setSystemPrompt(latestInstructions) }
    }
    var workContext by rememberSaveable { mutableStateOf(preferenceProfile.workContext) }
    var currentGoal by rememberSaveable { mutableStateOf(preferenceProfile.currentGoal) }
    fun saveDrafts() {
        preferenceStore.update { it.copy(workContext = workContext, currentGoal = currentGoal) }
        if (personaName != persona.airiPersonaName) viewModel.setPersonaName(personaName)
    }
    val latestSaveDrafts by rememberUpdatedState(::saveDrafts)
    LaunchedEffect(workContext, currentGoal, personaName) {
        delay(INSTRUCTIONS_DEBOUNCE_MS)
        saveDrafts()
    }
    // Flush pending text when the user leaves before the debounce fires.
    DisposableEffect(Unit) { onDispose { latestSaveDrafts() } }

    val responseStyles = listOf(
        "concise"  to stringResource(R.string.style_concise),
        "balanced" to stringResource(R.string.style_balanced),
        "detailed" to stringResource(R.string.style_detailed)
    )

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AiriTheme.background.copy(alpha = 0.65f)
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back), tint = AiriTheme.onBackground)
                    }
                },
                title = {
                    Text(stringResource(R.string.appearance_personalization_title), fontWeight = FontWeight.Bold, color = AiriTheme.onBackground)
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            SettingsSection(
                title = stringResource(R.string.appearance),
                hint = stringResource(R.string.theme_section_hint),
            ) {
                ThemePicker(selected = themeMode, onSelect = { themePrefs.mode = it })
                AccentPicker(selected = accent, onSelect = themePrefs::setAccent)
            }

            SettingsSection(title = stringResource(R.string.responses_section_title)) {
                FieldLabel(stringResource(R.string.response_style))
                ChoiceGrid(responseStyles, responseStyleState, columns = 3) { viewModel.setResponseStyle(it) }

                FieldLabel(stringResource(R.string.persona_tone_label))
                ChoiceGrid(
                    listOf(
                        UserPreferences.Tone.FORMAL   to stringResource(R.string.persona_tone_formal),
                        UserPreferences.Tone.BALANCED to stringResource(R.string.persona_tone_balanced),
                        UserPreferences.Tone.CASUAL   to stringResource(R.string.persona_tone_casual),
                        UserPreferences.Tone.PLAYFUL  to stringResource(R.string.persona_tone_playful),
                    ),
                    persona.airiPersonaTone,
                    columns = 2,
                ) { viewModel.setPersonaTone(it) }

                FieldLabel(stringResource(R.string.persona_creativity_label))
                var creativity by remember(persona.airiCreativityLevel) { mutableStateOf(persona.airiCreativityLevel) }
                Column {
                    Slider(
                        value = creativity,
                        onValueChange = { creativity = it },
                        onValueChangeFinished = {
                            viewModel.setTemperature(
                                GenerationSettings.MIN_TEMPERATURE +
                                    (GenerationSettings.MAX_TEMPERATURE - GenerationSettings.MIN_TEMPERATURE) * creativity
                            )
                        },
                        valueRange = 0f..1f
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Caption(stringResource(R.string.persona_creativity_precise))
                        Caption(stringResource(R.string.persona_creativity_creative))
                    }
                }

                OutlinedTextField(
                    value = personaName,
                    onValueChange = { personaName = it.take(GenerationSettings.MAX_PERSONA_NAME_CHARS) },
                    label = { Text(stringResource(R.string.persona_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = AIRIShapes.md,
                )
            }

            SettingsSection(title = stringResource(R.string.custom_instructions)) {
                OutlinedTextField(
                    value = customInstructions,
                    onValueChange = { customInstructions = it.take(MAX_CUSTOM_INSTRUCTIONS) },
                    placeholder = { Text(stringResource(R.string.custom_instructions_placeholder), fontSize = 13.sp) },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                    shape = AIRIShapes.md,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Caption(stringResource(R.string.applied_next_session))
                    Caption(stringResource(R.string.custom_instructions_counter, customInstructions.length, MAX_CUSTOM_INSTRUCTIONS))
                }
                Caption(stringResource(R.string.custom_instructions_cloud_notice))
            }

            SettingsSection(
                title = stringResource(R.string.about_you_section_title),
                hint = stringResource(R.string.personal_context_privacy),
            ) {
                OutlinedTextField(
                    value = workContext,
                    onValueChange = { workContext = it.take(UserPreferenceProfile.MAX_FIELD_CHARS) },
                    label = { Text(stringResource(R.string.personal_context_work_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = AIRIShapes.md,
                )
                OutlinedTextField(
                    value = currentGoal,
                    onValueChange = { currentGoal = it.take(UserPreferenceProfile.MAX_FIELD_CHARS) },
                    label = { Text(stringResource(R.string.personal_context_goal_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = AIRIShapes.md,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        FieldLabel(stringResource(R.string.personal_context_share_label))
                        Caption(stringResource(R.string.personal_context_share_description))
                    }
                    Switch(
                        checked = preferenceProfile.shareWithResponses,
                        onCheckedChange = { enabled ->
                            preferenceStore.update { it.copy(shareWithResponses = enabled) }
                        }
                    )
                }
            }

            SettingsSection(title = stringResource(R.string.memory)) {
                SettingsNavigationRow(
                    label    = stringResource(R.string.view_stored_memory),
                    sublabel = stringResource(R.string.browse_conversation_history)
                ) { onNavigate(AiriRoute.MEMORY) }
                Divider(
                    color    = AiriTheme.onBackground.copy(alpha = 0.06f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                SettingsActionRow(
                    label       = stringResource(R.string.clear_all_memory),
                    sublabel    = stringResource(R.string.reset_ai_context),
                    destructive = true
                ) {
                    askConfirm(R.string.confirm_clear_memory_title, R.string.confirm_clear_memory_body) {
                        memoryScope.launch {
                            val done = viewModel.clearMemory().isSuccess
                            android.widget.Toast.makeText(
                                memoryContext,
                                if (done) R.string.confirm_done else R.string.confirm_failed,
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onSurface)
}

@Composable
private fun Caption(text: String) {
    Text(text, fontSize = 12.sp, lineHeight = 17.sp, color = AiriTheme.onSurfaceVariant)
}

/** A row showing the current accent; tapping it lists every choice with its colour. */
@Composable
private fun AccentPicker(selected: AiriAccent, onSelect: (AiriAccent) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val light = AiriTheme.background.luminance() > 0.5f
    val dot: @Composable (AiriAccent) -> Unit = { accent ->
        Box(Modifier.size(14.dp).background(Color(if (light) accent.light else accent.dark), CircleShape))
    }
    Box {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.accent_color), color = AiriTheme.onSurface, modifier = Modifier.weight(1f))
            dot(selected)
            Text(stringResource(accentLabel(selected)), color = AiriTheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AiriAccent.entries.forEach { accent ->
                DropdownMenuItem(
                    text = { Text(stringResource(accentLabel(accent))) },
                    leadingIcon = { dot(accent) },
                    trailingIcon = if (accent == selected) ({ Icon(Icons.Outlined.Check, contentDescription = null) }) else null,
                    onClick = { onSelect(accent); open = false },
                )
            }
        }
    }
}

private fun accentLabel(accent: AiriAccent): Int = when (accent) {
    AiriAccent.NEUTRAL -> R.string.accent_neutral
    AiriAccent.BLUE -> R.string.accent_blue
    AiriAccent.CYAN -> R.string.accent_cyan
    AiriAccent.GREEN -> R.string.accent_green
    AiriAccent.LIME -> R.string.accent_lime
    AiriAccent.YELLOW -> R.string.accent_yellow
    AiriAccent.ORANGE -> R.string.accent_orange
    AiriAccent.PINK -> R.string.accent_pink
    AiriAccent.MAGENTA -> R.string.accent_magenta
    AiriAccent.VIOLET -> R.string.accent_violet
}

/** Each tile is painted with the scheme it selects, so the choice is visible before tapping. */
@Composable
private fun ThemePicker(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val options = listOf(
        Triple(ThemeMode.LIGHT, stringResource(R.string.theme_light), listOf(LightColorScheme)),
        Triple(ThemeMode.DARK, stringResource(R.string.theme_dark), listOf(DarkColorScheme)),
        Triple(ThemeMode.SYSTEM, stringResource(R.string.theme_system), listOf(LightColorScheme, DarkColorScheme)),
        Triple(ThemeMode.AMOLED, stringResource(R.string.theme_amoled), listOf(AmoledColorScheme)),
    )
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        options.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (mode, label, schemes) ->
                    val isSelected = mode == selected
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(mode) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(84.dp)
                                .clip(AIRIShapes.md)
                                .border(
                                    if (isSelected) 2.dp else 1.dp,
                                    if (isSelected) AiriTheme.onSurface else AiriTheme.outline,
                                    AIRIShapes.md,
                                )
                        ) {
                            schemes.forEach { scheme -> MiniChat(scheme, Modifier.weight(1f).fillMaxHeight()) }
                        }
                        Text(
                            label,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = AiriTheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

/** A tiny conversation drawn with plain boxes. */
@Composable
private fun MiniChat(scheme: ColorScheme, modifier: Modifier) {
    Column(modifier.background(scheme.background).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.align(Alignment.End).fillMaxWidth(0.55f).height(12.dp).clip(AIRIShapes.sm).background(scheme.surfaceVariant))
        Box(Modifier.fillMaxWidth(0.8f).height(6.dp).clip(AIRIShapes.sm).background(scheme.onBackground.copy(alpha = 0.7f)))
        Box(Modifier.fillMaxWidth(0.6f).height(6.dp).clip(AIRIShapes.sm).background(scheme.onBackground.copy(alpha = 0.4f)))
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().height(12.dp).clip(AIRIShapes.pill).background(scheme.surface))
    }
}
