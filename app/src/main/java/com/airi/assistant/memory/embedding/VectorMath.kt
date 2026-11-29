package com.airi.assistant.memory.embedding

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Allocation-free vector helpers for the semantic-memory scan (audit 8.7). */
object VectorMath {
    /**
     * Dot product of [query] with a vector stored as [dim] little-endian floats in [bytes].
     * Returns null when the stored blob is shorter than [dim] floats or [query] is too short.
     */
    fun dotLittleEndian(query: FloatArray, bytes: ByteArray, dim: Int): Float? {
        if (dim <= 0 || query.size < dim || bytes.size < dim * 4) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var dot = 0f
        for (i in 0 until dim) dot += query[i] * buf.getFloat(i * 4)
        return dot
    }
}
