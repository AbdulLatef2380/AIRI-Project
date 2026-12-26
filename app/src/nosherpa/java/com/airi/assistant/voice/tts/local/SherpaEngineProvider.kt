package com.airi.assistant.voice.tts.local

import java.io.File

/** Compiled when app/libs has no sherpa-onnx AAR. */
internal object SherpaEngineProvider {
    const val AVAILABLE = false

    fun create(modelDir: File): LocalTtsEngine =
        throw UnsupportedOperationException("sherpa-onnx AAR not bundled: ${modelDir.name}")
}
