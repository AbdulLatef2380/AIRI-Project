package com.airi.assistant.voice.tts.local

/** A downloadable speech model, pinned by exact size and SHA-256. */
data class LocalTtsModel(
    val id: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val requiredFiles: Set<String>
)

/**
 * Supertonic 3 int8 as published by sherpa-onnx. Weights are under OpenRAIL-M.
 * If upstream replaces the asset in place, verification fails on purpose.
 */
val SUPERTONIC_3 = LocalTtsModel(
    id = "supertonic-3-int8-2026-05-11",
    url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/" +
        "sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
    sha256 = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427",
    sizeBytes = 128_774_318L,
    requiredFiles = setOf(
        "duration_predictor.int8.onnx",
        "text_encoder.int8.onnx",
        "vector_estimator.int8.onnx",
        "vocoder.int8.onnx",
        "tts.json",
        "unicode_indexer.bin",
        "voice.bin"
    )
)
