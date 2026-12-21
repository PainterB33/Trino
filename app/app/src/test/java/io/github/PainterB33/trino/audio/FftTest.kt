package io.github.PainterB33.trino.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class FftTest {
    private fun magnitude(
        re: FloatArray,
        im: FloatArray,
        bin: Int,
    ): Float = sqrt(re[bin] * re[bin] + im[bin] * im[bin])

    @Test
    fun deltaTransformsToFlatSpectrum() {
        val n = 8
        val re = FloatArray(n)
        val im = FloatArray(n)
        re[0] = 1f

        Fft.transform(re, im)

        for (bin in 0 until n) {
            assertEquals(1f, magnitude(re, im, bin), 1e-5f)
            assertEquals(0f, im[bin], 1e-5f)
        }
    }

    @Test
    fun cosinePeaksAtItsBin() {
        val n = 8
        val k = 2
        val re = FloatArray(n) { cos(2.0 * Math.PI * k * it / n).toFloat() }
        val im = FloatArray(n)

        Fft.transform(re, im)

        // A real cosine splits its energy between bins k and n-k.
        assertEquals(n / 2f, magnitude(re, im, k), 1e-4f)
        assertEquals(n / 2f, magnitude(re, im, n - k), 1e-4f)
        for (bin in 0 until n) {
            if (bin != k && bin != n - k) {
                assertEquals(0f, magnitude(re, im, bin), 1e-4f)
            }
        }
    }

    @Test
    fun sinePeaksAtItsBin() {
        val n = 16
        val k = 3
        val re = FloatArray(n) { sin(2.0 * Math.PI * k * it / n).toFloat() }
        val im = FloatArray(n)

        Fft.transform(re, im)

        assertEquals(n / 2f, magnitude(re, im, k), 1e-3f)
        assertEquals(n / 2f, magnitude(re, im, n - k), 1e-3f)
    }

    @Test
    fun rejectsNonPowerOfTwo() {
        val re = FloatArray(6)
        val im = FloatArray(6)
        var thrown = false
        try {
            Fft.transform(re, im)
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        assertTrue(thrown)
    }
}
