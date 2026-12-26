package com.airi.assistant.voice.tts

import android.content.Context
import com.airi.assistant.auth.SecureStorage
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.execution.ExecutionMode

/**
 * Opt-in settings for cloud speech output. [Config.enabled] is only set after
 * the user accepts that spoken replies are sent to Microsoft Azure.
 */
object CloudVoiceSettings {
    private const val PREFS = "airi_cloud_tts"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_REGION = "region"
    private const val KEY_ARABIC_VOICE = "arabic_voice"
    private const val SECRET_ID = "azure_speech"

    data class Config(val enabled: Boolean, val region: String, val arabicVoice: String)

    fun load(context: Context): Config {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Config(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            region = prefs.getString(KEY_REGION, "").orEmpty(),
            arabicVoice = prefs.getString(KEY_ARABIC_VOICE, null) ?: AzureSpeechRequest.DEFAULT_ARABIC_VOICE
        )
    }

    fun save(context: Context, config: Config) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putString(KEY_REGION, config.region.trim().lowercase(java.util.Locale.ROOT))
            .putString(KEY_ARABIC_VOICE, config.arabicVoice)
            .apply()
    }

    /** Encrypted at rest; never logged. */
    fun apiKey(context: Context): String? =
        SecureStorage(context).getLlmKey(SECRET_ID)?.takeIf { it.isNotBlank() }

    fun saveApiKey(context: Context, key: String) {
        val storage = SecureStorage(context)
        if (key.isBlank()) storage.clearLlmKey(SECRET_ID) else storage.saveLlmKey(SECRET_ID, key.trim())
    }

    /** The app-wide "local only" mode always wins over this opt-in. */
    fun blockedByLocalOnly(): Boolean =
        runCatching { ServiceLocator.execModePrefs.effectiveMode == ExecutionMode.LOCAL_ONLY }.getOrDefault(true)
}
