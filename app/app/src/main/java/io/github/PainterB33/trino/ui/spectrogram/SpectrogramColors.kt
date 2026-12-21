package io.github.PainterB33.trino.ui.spectrogram

import kotlin.math.roundToInt

/**
 * Custom spectrogram colormap: luminance increases monotonically from
 * black (silence) through indigo, magenta and orange to pale yellow
 * (loud). Values are packed as ARGB ints so this stays usable from JVM
 * tests (no android.graphics dependency).
 */
object SpectrogramColors {
    private val STOPS =
        listOf(
            0.00f to 0x000004,
            0.20f to 0x1B0C41,
            0.40f to 0x4A0C6B,
            0.55f to 0x781C6D,
            0.70f to 0xA52C60,
            0.82f to 0xCF4446,
            0.91f to 0xED6925,
            0.96f to 0xFB9B06,
            1.00f to 0xFCFFA4,
        )

    /** Builds a [size]-entry ARGB lookup table, index 0 = quietest. */
    fun lut(size: Int = LUT_SIZE): IntArray {
        require(size > 1) { "lut size must be > 1" }
        return IntArray(size) { i ->
            val t = i.toFloat() / (size - 1)
            val start = STOPS.last { it.first <= t }
            val next = STOPS.firstOrNull { it.first > t }
            if (next == null) {
                argb(start.second)
            } else {
                val span = next.first - start.first
                val local = if (span <= 0f) 0f else (t - start.first) / span
                blend(start.second, next.second, local)
            }
        }
    }

    private fun blend(
        from: Int,
        to: Int,
        t: Float,
    ): Int {
        fun channel(shift: Int): Int =
            ((from shr shift) and CHANNEL_MASK) +
                (
                    (((to shr shift) and CHANNEL_MASK) - ((from shr shift) and CHANNEL_MASK)) * t
                ).roundToInt()
        return argb(
            (channel(RED_SHIFT) shl RED_SHIFT) or (channel(GREEN_SHIFT) shl GREEN_SHIFT) or
                channel(BLUE_SHIFT),
        )
    }

    private fun argb(rgb: Int): Int = (ALPHA_MASK shl ALPHA_SHIFT) or rgb

    private const val CHANNEL_MASK = 0xFF
    private const val RED_SHIFT = 16
    private const val GREEN_SHIFT = 8
    private const val BLUE_SHIFT = 0
    private const val ALPHA_MASK = 0xFF
    private const val ALPHA_SHIFT = 24

    const val LUT_SIZE = 256
}
