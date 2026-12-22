package io.github.PainterB33.trino.ui.components

import androidx.compose.ui.graphics.Color

/** Selected-state colors for [TrinoChip]; null fields fall back to leaf/onLeaf. */
data class ChipAccent(
    val container: Color? = null,
    val content: Color? = null,
)
