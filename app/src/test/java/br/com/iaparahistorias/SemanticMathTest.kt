package br.com.iaparahistorias

import org.junit.Assert.*
import org.junit.Test

class SemanticMathTest {
    @Test fun anglesAndScale() {
        val x = floatArrayOf(1f, 0f)
        assertEquals(1.0, cosine(x, floatArrayOf(3f, 0f))!!, 1e-12)
        assertEquals(0.0, cosine(x, floatArrayOf(0f, 5f))!!, 1e-12)
        assertEquals(-1.0, cosine(x, floatArrayOf(-2f, 0f))!!, 1e-12)
        assertEquals(0.6, cosine(x, floatArrayOf(3f, 4f))!!, 1e-12)
        assertEquals(1.0, cosine(floatArrayOf(Float.MAX_VALUE), floatArrayOf(Float.MIN_VALUE))!!, 1e-12)
    }

    @Test fun invalidVectors() {
        val x = floatArrayOf(1f)
        for (invalid in listOf(null, floatArrayOf(), floatArrayOf(0f), floatArrayOf(1f, 2f),
            floatArrayOf(Float.NaN), floatArrayOf(Float.NEGATIVE_INFINITY), floatArrayOf(Float.POSITIVE_INFINITY))) {
            assertNull(cosine(x, invalid))
            assertNull(cosine(invalid, x))
        }
        assertNull(decodeVector(null, 1))
        assertNull(decodeVector(byteArrayOf(), 1))
        assertNull(decodeVector(ByteArray(3), 1))
        assertArrayEquals(x, decodeVector(byteArrayOf(0, 0, -128, 63), 1), 0f)
    }
}
