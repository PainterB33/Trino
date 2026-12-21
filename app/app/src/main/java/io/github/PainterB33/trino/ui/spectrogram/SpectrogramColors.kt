package io.github.PainterB33.trino.ui.spectrogram

import kotlin.math.roundToInt

/**
 * Custom spectrogram colormap designed for the sky-blue panel
 * background: silence maps EXACTLY to the panel background color so a
 * quiet scene shows plain blue, and energy ramps through mint and
 * light greens to a deep green. On a light background the loud end
 * must be DARK to keep contrast — the ramp is inverted compared to
 * the usual dark-theme inferno maps. Keep STOPS[0] in sync with
 * `spectrogramBackground` in SpectrogramView.
 * Values are packed as ARGB ints so this stays usable from JVM tests
 * (no android.graphics dependency).
 */
object SpectrogramColors {
    private val STOPS =
        listOf(
            // Must equal spectrogramBackground (0xFFB7DDF2) so silence
            // renders as the plain panel color.
            0.00f to 0xB7DDF2,
            0.15f to 0xC4E6D2,
            0.35f to 0x93D0A6,
            0.55f to 0x54B56B,
            0.75f to 0x2E8F4E,
            0.88f to 0x1B6B3C,
            1.00f to 0x0C4A26,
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
