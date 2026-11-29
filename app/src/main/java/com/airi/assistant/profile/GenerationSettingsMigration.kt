package com.airi.assistant.profile

import android.content.Context
import com.airi.assistant.domain.prompt.GenerationSettings

/**
 * One-time move of the legacy chat-screen keys into [UserPreferences] (audit 3.3).
 *
 * Before: `gen_temperature` and `gen_response_style` lived in the `airi_ui_state` preferences next to
 * the synced profile, and neither reached the model. After: [UserPreferences] is the only store.
 * Run right after the account profile is activated so the values land in the right account.
 */
object GenerationSettingsMigration {
    private const val UI_PREFS = "airi_ui_state"
    private const val DONE_PREFIX = "gen_settings_migrated_v1."
    private const val KEY_TEMPERATURE = "gen_temperature"
    private const val KEY_STYLE = "gen_response_style"

    fun run(context: Context, repository: UserProfileRepository, accountId: String?) {
        val prefs = context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
        val doneKey = DONE_PREFIX + (accountId ?: "local")
        if (prefs.getBoolean(doneKey, false)) return
        val style = prefs.getString(KEY_STYLE, null)
        val temperature = if (prefs.contains(KEY_TEMPERATURE)) prefs.getFloat(KEY_TEMPERATURE, Float.NaN) else Float.NaN
        // Only fill what the profile still has at its default, so a newer synced choice is never overwritten.
        val defaults = UserPreferences()
        repository.update {
            var next = this
            if (style != null && airiResponseLength == defaults.airiResponseLength) {
                next = next.copy(airiResponseLength = GenerationSettings.lengthFor(style))
            }
            if (!temperature.isNaN() && airiCreativityLevel == defaults.airiCreativityLevel) {
                next = next.copy(airiCreativityLevel = GenerationSettings.creativityFor(temperature))
            }
            next
        }
        prefs.edit().putBoolean(doneKey, true).apply()
        // Legacy keys are removed only once every account on this device could have migrated; keeping
        // them is harmless because nothing reads them any more.
    }
}
