package com.airi.assistant.voice.tts.local

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Mono 16-bit PCM WAV, so local audio plays through the same player as cloud audio. */
object WavEncoder {
    fun encode(samples: FloatArray, sampleRate: Int): ByteArray {
        val data = samples.size * 2
        val out = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        out.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        out.putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        out.put("data".toByteArray()).putInt(data)
        for (s in samples) out.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        return out.array()
    }
}
