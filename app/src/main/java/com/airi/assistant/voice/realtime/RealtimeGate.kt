package com.airi.assistant.voice.realtime

/** Decides what the voice-chat button starts. Cloud audio needs a selection, a key and no local-only mode. */
object RealtimeGate {
    enum class Decision { LOCAL, REALTIME, BLOCKED_LOCAL_ONLY, MISSING_KEY }

    fun decide(providerId: String?, hasKey: Boolean, localOnly: Boolean): Decision = when {
        !RealtimeProviderFactory.isCloud(providerId) -> Decision.LOCAL
        localOnly -> Decision.BLOCKED_LOCAL_ONLY
        !hasKey -> Decision.MISSING_KEY
        else -> Decision.REALTIME
    }
}
