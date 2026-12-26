package com.airi.assistant.voice.tts.local

import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File

/** Compiled only when app/libs holds the sherpa-onnx AAR. */
internal object SherpaEngineProvider {
    const val AVAILABLE = true

    fun create(modelDir: File): LocalTtsEngine {
        fun path(name: String) = File(modelDir, name).absolutePath
        val tts = OfflineTts(
            config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = path("duration_predictor.int8.onnx"),
                        textEncoder = path("text_encoder.int8.onnx"),
                        vectorEstimator = path("vector_estimator.int8.onnx"),
                        vocoder = path("vocoder.int8.onnx"),
                        ttsJson = path("tts.json"),
                        unicodeIndexer = path("unicode_indexer.bin"),
                        voiceStyle = path("voice.bin")
                    ),
                    numThreads = 2
                )
            )
        )
        return object : LocalTtsEngine {
            override fun generate(text: String, language: String, speed: Float, speakerId: Int): LocalTtsEngine.Audio {
                val audio = tts.generateWithConfig(
                    text,
                    GenerationConfig(sid = speakerId, speed = speed, extra = mapOf("lang" to language))
                )
                return LocalTtsEngine.Audio(audio.samples, audio.sampleRate)
            }

            override fun release() = tts.release()
        }
    }
}
