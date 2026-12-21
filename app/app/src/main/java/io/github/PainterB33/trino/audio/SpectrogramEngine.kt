package io.github.PainterB33.trino.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10

/**
 * Streaming spectrogram for the live view (visual only — it does not
 * feed the model).
 *
 * Consumes 32 kHz mono chunks, applies a Hann window, runs a radix-2
 * FFT of [fftSize] with hop [hopSize], converts magnitudes to dB and
 * aggregates the spectrum into [rows] log-spaced frequency rows between
 * [fminHz] and [fmaxHz]. Each emitted column is a [FloatArray] of
 * [rows] dB values, index 0 = lowest frequency.
 *
 * With the defaults (1024/512 @ 32 kHz) the column rate is
 * 32000/512 = 62.5 columns per second.
 */
class SpectrogramEngine(
    val fftSize: Int = DEFAULT_FFT_SIZE,
    val hopSize: Int = DEFAULT_HOP_SIZE,
    val rows: Int = DEFAULT_ROWS,
    sampleRate: Int = DEFAULT_SAMPLE_RATE,
    fminHz: Double = DEFAULT_FMIN_HZ,
    fmaxHz: Double = DEFAULT_FMAX_HZ,
) {
    init {
        require(Fft.isPowerOfTwo(fftSize)) { "fftSize must be a power of two" }
        require(hopSize > 0 && hopSize <= fftSize) { "hopSize must be in 1..fftSize" }
        require(rows > 0) { "rows must be positive" }
        require(sampleRate > 0 && fminHz > 0 && fmaxHz > fminHz) {
            "invalid frequency range"
        }
    }

    private val window = FloatArray(fftSize) { hann(it) }
    private val re = FloatArray(fftSize)
    private val im = FloatArray(fftSize)
    private val binToRow = buildBinToRow(sampleRate, fminHz, fmaxHz)

    private var pending = FloatArray(INITIAL_PENDING)
    private var pendingLength = 0

    /** Feeds one chunk; returns the spectrogram columns it completes. */
    fun process(samples: FloatArray): List<FloatArray> {
        if (samples.isEmpty()) return emptyList()
        ensurePendingCapacity(pendingLength + samples.size)
        samples.copyInto(pending, pendingLength)
        pendingLength += samples.size

        val columns = mutableListOf<FloatArray>()
        var offset = 0
        while (pendingLength - offset >= fftSize) {
            loadFrame(offset)
            Fft.transform(re, im)
            columns += columnFromSpectrum()
            offset += hopSize
        }
        if (offset > 0) {
            pendingLength -= offset
            pending.copyInto(pending, 0, offset, offset + pendingLength)
        }
        return columns
    }

    fun reset() {
        pendingLength = 0
    }

    private fun ensurePendingCapacity(needed: Int) {
        if (needed <= pending.size) return
        var capacity = pending.size
        while (capacity < needed) capacity = capacity shl 1
        pending = pending.copyOf(capacity)
    }

    private fun loadFrame(offset: Int) {
        for (i in 0 until fftSize) {
            re[i] = pending[offset + i] * window[i]
            im[i] = 0f
        }
    }

    private fun columnFromSpectrum(): FloatArray {
        // Max (not mean) per row: a log-frequency row groups many bins and
        // a tonal source only heats a few of them; averaging in dB would
        // dilute the peak below the display floor.
        val peaks = FloatArray(rows) { EMPTY_CELL_DB }
        val half = fftSize / 2
        for (bin in 1..half) {
            val row = binToRow[bin]
            if (row < 0) continue
            val magnitude = hypot(re[bin].toDouble(), im[bin].toDouble()) / fftSize
            val db = (AMPLITUDE_TO_DB * log10(maxOf(magnitude, MAGNITUDE_FLOOR))).toFloat()
            if (db > peaks[row]) peaks[row] = db
        }
        return peaks
    }

    private fun buildBinToRow(
        sampleRate: Int,
        fmin: Double,
        fmax: Double,
    ): IntArray {
        val bins = fftSize / 2 + 1
        val hzPerBin = sampleRate.toDouble() / fftSize
        val logRange = ln(fmax / fmin)
        return IntArray(bins) { bin ->
            val freq = bin * hzPerBin
            when {
                freq < fmin || freq > fmax -> -1
                else ->
                    (rows * ln(freq / fmin) / logRange)
                        .toInt()
                        .coerceIn(0, rows - 1)
            }
        }
    }

    private fun hann(index: Int): Float = (HALF - HALF * cos(TAU * index / (fftSize - 1))).toFloat()

    private companion object {
        const val DEFAULT_FFT_SIZE = 1024
        const val DEFAULT_HOP_SIZE = 512
        const val DEFAULT_ROWS = 128
        const val DEFAULT_SAMPLE_RATE = 32_000
        const val DEFAULT_FMIN_HZ = 250.0
        const val DEFAULT_FMAX_HZ = 16_000.0
        const val INITIAL_PENDING = 8192
        const val MAGNITUDE_FLOOR = 1e-5
        const val EMPTY_CELL_DB = -120f
        const val AMPLITUDE_TO_DB = 20.0
        const val HALF = 0.5
        private val TAU = 2.0 * PI
    }
}
