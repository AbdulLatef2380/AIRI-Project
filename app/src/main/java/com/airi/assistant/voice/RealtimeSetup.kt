package com.airi.assistant.voice

import android.content.Context
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.security.SecureApiKeyStore
import com.airi.assistant.voice.realtime.GeminiLiveProvider
import com.airi.assistant.voice.realtime.OpenAIRealtimeProvider
import com.airi.assistant.voice.realtime.RealtimeGate
import com.airi.assistant.voice.realtime.RealtimeProviderFactory
import com.airi.assistant.voice.tts.CloudVoiceSettings

/** Reads the saved selection, key presence and local-only mode for [RealtimeGate]. */
object RealtimeSetup {
    fun cloudProvider(providerId: String?): CloudProvider? =
        when (RealtimeProviderFactory.create(providerId)) {
            is GeminiLiveProvider -> CloudProvider.GEMINI
            is OpenAIRealtimeProvider -> CloudProvider.OPENAI
            else -> null
        }

    fun decision(context: Context): RealtimeGate.Decision {
        val id = VoicePreferencesStore.current(context).cloudVoiceProvider
        val hasKey = cloudProvider(id)?.let { SecureApiKeyStore(context.applicationContext).hasKey(it) } == true
        return RealtimeGate.decide(id, hasKey, CloudVoiceSettings.blockedByLocalOnly())
    }
}
