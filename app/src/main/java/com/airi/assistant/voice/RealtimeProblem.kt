package com.airi.assistant.voice

/** Turns internal failure reasons into something the user can act on. */
enum class RealtimeProblem(val canRetry: Boolean) {
    MICROPHONE(true), KEY_REJECTED(false), QUOTA(false), NETWORK(true), INTERRUPTED(true), SETUP(false), UNKNOWN(true);

    companion object {
        fun from(reason: String): RealtimeProblem {
            val r = reason.lowercase()
            return when {
                "401" in r || "403" in r || "api key" in r || "api_key" in r -> KEY_REJECTED
                "429" in r || "quota" in r -> QUOTA
                "not_configured" in r -> SETUP
                r.startsWith("focus") || "microphone_taken" in r -> INTERRUPTED
                "microphone" in r || "audio_" in r || "record_audio" in r -> MICROPHONE
                "connect" in r || "timed out" in r || "websocket" in r || "host" in r -> NETWORK
                else -> UNKNOWN
            }
        }
    }
}
