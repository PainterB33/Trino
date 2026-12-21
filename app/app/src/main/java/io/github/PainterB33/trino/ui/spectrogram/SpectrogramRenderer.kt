package io.github.PainterB33.trino.ui.spectrogram

import kotlin.math.pow

/**
 * Turns spectrogram columns into ARGB pixels for the Canvas.
 *
 * Columns are stored in a ring buffer: new columns enter on the right
 * and the image scrolls left. [renderPixels] maps dB values through
 * [SpectrogramColors] with a fixed display range ([DB_FLOOR]..0 dB).
 * Row 0 of a column is the lowest frequency and is drawn at the bottom.
 *
 * Pure Kotlin (no android.graphics) so it is JVM-testable; the view
 * uploads [renderPixels] into a Bitmap.
 */
class SpectrogramRenderer(
    val width: Int = DEFAULT_WIDTH,
    val rows: Int = DEFAULT_ROWS,
) {
    init {
        require(width > 0 && rows > 0) { "width and rows must be positive" }
    }

    private val columns = FloatArray(width * rows) { EMPTY_CELL_DB }
    private val pixels = IntArray(width * rows)
    private val lut = SpectrogramColors.lut()

    /** Index where the next column is written; also the oldest once full. */
    private var nextColumn = 0
    private var filled = 0

    @Volatile
    private var dirty = true

    val isDirty: Boolean get() = dirty

    fun push(column: FloatArray) {
        require(column.size == rows) { "column must have $rows rows" }
        column.copyInto(columns, nextColumn * rows)
        nextColumn = (nextColumn + 1) % width
        filled = minOf(filled + 1, width)
        dirty = true
    }

    fun reset() {
        columns.fill(EMPTY_CELL_DB)
        nextColumn = 0
        filled = 0
        dirty = true
    }

    fun consumeDirty() {
        dirty = false
    }

    /**
     * Returns width*rows ARGB pixels, row-major, top row = highest
     * frequency. Reuse the returned array; it is overwritten next call.
     */
    fun renderPixels(): IntArray {
        for (x in 0 until width) {
            val storage = if (filled < width) x else (nextColumn + x) % width
            val base = storage * rows
            for (r in 0 until rows) {
                val linear =
                    ((columns[base + r] - DB_FLOOR) / DISPLAY_RANGE).toFloat().coerceIn(0f, 1f)
                // Gamma lift: quiet signals sit in the dark half of the
                // colormap; boosting them keeps faint birds visible.
                val t = linear.pow(GAMMA)
                // Bitmap.setPixels expects row-major pixels[y * width + x].
                pixels[(rows - 1 - r) * width + x] = lut[(t * (lut.size - 1)).toInt()]
            }
        }
        return pixels
    }

    private companion object {
        const val DEFAULT_WIDTH = 512
        const val DEFAULT_ROWS = 128
        const val DB_FLOOR = -95f
        const val DISPLAY_RANGE = 95f
        const val EMPTY_CELL_DB = -120f
        const val GAMMA = 0.7f
    }
}
