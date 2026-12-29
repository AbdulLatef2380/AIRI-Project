package com.airi.assistant.assistant

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/** Lets the person pick AIRI as the system's digital assistant. It does nothing until invoked. */
class AiriInteractionService : VoiceInteractionService()

class AiriSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AiriSession(this)
}
