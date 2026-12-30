package com.airi.assistant.assistant

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.airi.assistant.voice.HotwordService

/**
 * Lets the person pick AIRI as the system's digital assistant. While picked, it may restart the
 * wake-word listener in the background and show the assistant bar when the phrase is heard.
 */
class AiriInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        active = this
        HotwordService.resumeIfEnabled(this)
    }

    override fun onShutdown() {
        active = null
        super.onShutdown()
    }

    companion object {
        @Volatile private var active: AiriInteractionService? = null

        /** False when AIRI is not the system assistant, so the caller must use another way. */
        fun showFromWake(): Boolean {
            val service = active ?: return false
            return runCatching {
                service.showSession(Bundle().apply { putBoolean(HotwordService.EXTRA_FROM_WAKE_WORD, true) }, 0)
            }.isSuccess
        }
    }
}

class AiriSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AiriSession(this)
}
