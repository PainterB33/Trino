package io.github.PainterB33.trino.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * In-place iterative radix-2 complex FFT (decimation in time).
 *
 * [re] and [im] must have the same power-of-two length on entry and hold
 * the real/imaginary parts; on return they hold the transform. Used by
 * [SpectrogramEngine] for the live spectrogram — visualization only,
 * never feeds the model.
 */
object Fft {
    fun isPowerOfTwo(n: Int): Boolean = n > 0 && (n and (n - 1)) == 0

    fun transform(
        re: FloatArray,
        im: FloatArray,
    ) {
        val n = re.size
        require(n == im.size && isPowerOfTwo(n)) { "FFT needs equal power-of-two lengths" }
        bitReverse(re, im)
        var length = 2
        while (length <= n) {
            butterflyPass(re, im, length)
            length = length shl 1
        }
    }

    private fun bitReverse(
        re: FloatArray,
        im: FloatArray,
    ) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = re[i]
                re[i] = re[j]
                re[j] = tr
                val ti = im[i]
                im[i] = im[j]
                im[j] = ti
            }
        }
    }

    private fun butterflyPass(
        re: FloatArray,
        im: FloatArray,
        length: Int,
    ) {
        val n = re.size
        val half = length shr 1
        val angleStep = -PI / (length shr 1).toDouble()
        val wReStep = cos(angleStep).toFloat()
        val wImStep = sin(angleStep).toFloat()
        var block = 0
        while (block < n) {
            var wRe = 1f
            var wIm = 0f
            for (k in 0 until half) {
                val even = block + k
                val odd = even + half
                val vRe = re[odd] * wRe - im[odd] * wIm
                val vIm = re[odd] * wIm + im[odd] * wRe
                val uRe = re[even]
                val uIm = im[even]
                re[even] = uRe + vRe
                im[even] = uIm + vIm
                re[odd] = uRe - vRe
                im[odd] = uIm - vIm
                val nextRe = wRe * wReStep - wIm * wImStep
                wIm = wRe * wImStep + wIm * wReStep
                wRe = nextRe
            }
            block += length
        }
    }
}
