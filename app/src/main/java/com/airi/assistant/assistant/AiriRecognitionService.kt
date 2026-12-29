package com.airi.assistant.assistant

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Android requires an assistant to name a recognizer, and may make it the phone's default. This one
 * hands every request to the recognizer already installed, so voice typing keeps working.
 */
class AiriRecognitionService : RecognitionService() {
    private var delegate: SpeechRecognizer? = null

    private fun otherRecognizer(): ComponentName? = packageManager
        .queryIntentServices(Intent(SERVICE_INTERFACE), 0)
        .map { it.serviceInfo }
        .filter { it.packageName != packageName }
        .sortedByDescending { it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM }
        .firstOrNull()
        ?.let { ComponentName(it.packageName, it.name) }

    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        release()
        val target = otherRecognizer()
        if (target == null) {
            runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
            return
        }
        delegate = SpeechRecognizer.createSpeechRecognizer(this, target).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { runCatching { listener.readyForSpeech(params ?: Bundle()) } }
                override fun onBeginningOfSpeech() { runCatching { listener.beginningOfSpeech() } }
                override fun onRmsChanged(rmsdB: Float) { runCatching { listener.rmsChanged(rmsdB) } }
                override fun onBufferReceived(buffer: ByteArray?) { buffer?.let { runCatching { listener.bufferReceived(it) } } }
                override fun onEndOfSpeech() { runCatching { listener.endOfSpeech() } }
                override fun onError(error: Int) { runCatching { listener.error(error) } }
                override fun onResults(results: Bundle?) { runCatching { listener.results(results ?: Bundle()) } }
                override fun onPartialResults(partial: Bundle?) { runCatching { listener.partialResults(partial ?: Bundle()) } }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            startListening(recognizerIntent)
        }
    }

    override fun onStopListening(listener: Callback) { delegate?.stopListening() }

    override fun onCancel(listener: Callback) = release()

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        delegate?.destroy()
        delegate = null
    }
}
