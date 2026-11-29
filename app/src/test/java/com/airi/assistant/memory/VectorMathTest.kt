package com.airi.assistant.memory

import com.airi.assistant.memory.embedding.VectorMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VectorMathTest {
    private fun bytes(vararg f: Float): ByteArray {
        val b = ByteBuffer.allocate(f.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        f.forEach { b.putFloat(it) }
        return b.array()
    }

    @Test fun matchesManualDotProduct() {
        assertEquals(1f * 4 + 2f * 5 + 3f * 6, VectorMath.dotLittleEndian(floatArrayOf(1f, 2f, 3f), bytes(4f, 5f, 6f), 3)!!, 1e-6f)
    }

    @Test fun shortBlobOrQueryIsRejectedNotThrown() {
        assertNull(VectorMath.dotLittleEndian(floatArrayOf(1f, 2f, 3f), bytes(1f, 2f), 3))
        assertNull(VectorMath.dotLittleEndian(floatArrayOf(1f), bytes(1f, 2f, 3f), 3))
        assertNull(VectorMath.dotLittleEndian(floatArrayOf(1f), bytes(1f), 0))
    }
}
