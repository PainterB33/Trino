package io.github.PainterB33.trino.audio

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Streaming polyphase resampler to 32 kHz for arbitrary input rates
 * (48000, 44100, ...). The filter is a Kaiser-windowed sinc designed per
 * rate pair, split into `up` polyphase branches; each output sample is a
 * dot product of one branch against the input tail, matching
 * `scipy.signal.resample_poly` semantics with zero padding at both ends.
 *
 * Feed 100 ms chunks with [process] and call [flush] at end of stream;
 * chunked output is identical to resampling the whole signal at once.
 * Reference: app/scripts/gen_resampler_vectors.py.
 */
class PolyphaseResampler(
    val inputRate: Int,
    val outputRate: Int = OUTPUT_RATE,
) {
    init {
        require(inputRate > 0 && outputRate > 0) { "rates must be positive" }
        require(inputRate != outputRate) { "resampler requires different rates" }
    }

    private val up: Int
    private val down: Int
    private val branches: Array<DoubleArray>

    // Pending input: buf[i] holds the sample with global index base + i.
    private var buf = DoubleArray(INITIAL_CAPACITY)
    private var base = 0L
    private var length = 0
    private var nextOut = 0L
    private var flushed = false

    // Output staging for the current process()/flush() call.
    private var outBuf = FloatArray(INITIAL_OUT)
    private var outLen = 0

    init {
        val g = FilterMath.gcd(inputRate, outputRate)
        up = outputRate / g
        down = inputRate / g
        branches = designBranches()
    }

    /** Appends a chunk and returns all output samples that are now complete. */
    fun process(chunk: FloatArray): FloatArray {
        check(!flushed) { "process() called after flush()" }
        require(chunk.isNotEmpty()) { "cannot process an empty chunk" }
        outLen = 0
        append(chunk)
        while (centerInput(nextOut) <= base + length - 1) emitNext()
        compact()
        return outBuf.copyOf(outLen)
    }

    /** Emits the remaining outputs, zero-padding the input tail. */
    fun flush(): FloatArray {
        if (flushed) return FloatArray(0)
        flushed = true
        outLen = 0
        val totalOut = FilterMath.ceilDiv((base + length) * up, down.toLong())
        while (nextOut < totalOut) emitNext()
        return outBuf.copyOf(outLen)
    }

    private fun append(chunk: FloatArray) {
        ensureInputCapacity(length + chunk.size)
        for (i in chunk.indices) buf[length + i] = chunk[i].toDouble()
        length += chunk.size
    }

    /** Global input index that output [n] is centered on (its newest tap). */
    private fun centerInput(n: Long): Long {
        val r = (n * down) % up
        return (n * down - r) / up
    }

    private fun emitNext() {
        val n = nextOut
        val r = ((n * down) % up).toInt()
        val c = centerInput(n)
        val taps = branches[r]
        var acc = 0.0
        for (t in taps.indices) {
            val i = c - t - base
            if (i >= 0 && i < length) acc += taps[t] * buf[i.toInt()]
        }
        nextOut++
        ensureOutputCapacity(outLen + 1)
        outBuf[outLen++] = acc.toFloat()
    }

    /** Drops input samples that no future output can still read. */
    private fun compact() {
        val needed = centerInput(nextOut) - (TAPS_PER_PHASE - 1)
        val drop = (needed - base).coerceIn(0, length.toLong())
        if (drop <= 0) return
        val d = drop.toInt()
        System.arraycopy(buf, d, buf, 0, length - d)
        length -= d
        base += drop
    }

    private fun designBranches(): Array<DoubleArray> {
        val nTaps = TAPS_PER_PHASE * up
        val fc = minOf(inputRate, outputRate) / 2.0 / (inputRate * up)
        val center = (nTaps - 1) / 2.0
        val h = DoubleArray(nTaps)
        for (n in 0 until nTaps) {
            val x = n - center
            h[n] = 2.0 * fc * FilterMath.sinc(2.0 * fc * x) * FilterMath.kaiser(n, nTaps) * up
        }
        return Array(up) { p ->
            DoubleArray(TAPS_PER_PHASE) { t -> h[p + up * t] }
        }
    }

    private fun ensureInputCapacity(needed: Int) {
        if (needed <= buf.size) return
        var cap = buf.size
        while (cap < needed) cap *= 2
        buf = buf.copyOf(cap)
    }

    private fun ensureOutputCapacity(needed: Int) {
        if (needed <= outBuf.size) return
        var cap = outBuf.size
        while (cap < needed) cap *= 2
        outBuf = outBuf.copyOf(cap)
    }

    companion object {
        const val OUTPUT_RATE = 32_000
        private const val TAPS_PER_PHASE = 32
        private const val INITIAL_CAPACITY = 16_384
        private const val INITIAL_OUT = 4_096
    }
}

/** Windowed-sinc filter math shared by the resampler design. */
private object FilterMath {
    private const val KAISER_BETA = 5.0
    private const val I0_THRESHOLD = 3.75

    fun gcd(
        a: Int,
        b: Int,
    ): Int {
        var x = a
        var y = b
        while (y != 0) {
            val t = x % y
            x = y
            y = t
        }
        return x
    }

    fun ceilDiv(
        a: Long,
        b: Long,
    ): Long = (a + b - 1) / b

    fun sinc(x: Double): Double = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)

    /** Kaiser window with beta [KAISER_BETA]. */
    fun kaiser(
        n: Int,
        nTaps: Int,
    ): Double {
        val x = 2.0 * n / (nTaps - 1) - 1.0
        return i0(KAISER_BETA * sqrt(maxOf(0.0, 1.0 - x * x))) / i0(KAISER_BETA)
    }

    /** Modified Bessel function I0 (Numerical Recipes approximation). */
    @Suppress("MagicNumber")
    private fun i0(x: Double): Double {
        val ax = kotlin.math.abs(x)
        return if (ax < I0_THRESHOLD) {
            val y = (x / I0_THRESHOLD) * (x / I0_THRESHOLD)
            1.0 +
                y *
                (
                    3.5156229 +
                        y *
                        (
                            3.0899424 +
                                y *
                                (1.2067492 + y * (0.2659732 + y * (0.0360768 + y * 0.0045813)))
                        )
                )
        } else {
            val y = I0_THRESHOLD / ax
            val poly =
                0.39894228 +
                    y *
                    (
                        0.01328592 +
                            y *
                            (
                                0.00225319 +
                                    y *
                                    (
                                        -0.00157565 +
                                            y *
                                            (
                                                0.00916281 +
                                                    y *
                                                    (
                                                        -0.02057706 +
                                                            y *
                                                            (0.02635537 + y * (-0.01647633 + y * 0.00392377))
                                                    )
                                            )
                                    )
                            )
                    )
            kotlin.math.exp(ax) / sqrt(ax) * poly
        }
    }
}
