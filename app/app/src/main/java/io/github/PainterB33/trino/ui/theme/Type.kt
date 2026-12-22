package io.github.PainterB33.trino.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.PainterB33.trino.R

// Marcellus (SIL OFL) for display and headings — the inscriptional
// field-journal serif. Lato (SIL OFL) for text and labels — the humanist
// sans. Marcellus ships a single weight; larger sizes carry the titles.
// License texts ship in assets/licenses/ and are listed in CREDITS.md.

val MarcellusFamily =
    FontFamily(
        Font(R.font.marcellus_regular, FontWeight.Normal),
    )

val LatoFamily =
    FontFamily(
        Font(R.font.lato_regular, FontWeight.Normal),
        Font(R.font.lato_italic, FontWeight.Normal, FontStyle.Italic),
        Font(R.font.lato_bold, FontWeight.Bold),
        Font(R.font.lato_black, FontWeight.Black),
    )

private fun displayStyle(
    size: Int,
    weight: FontWeight,
    lineHeight: Int,
    letterSpacing: Double = 0.0,
) = TextStyle(
    fontFamily = MarcellusFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp,
)

private fun textStyle(
    size: Int,
    weight: FontWeight,
    lineHeight: Int,
    letterSpacing: Double = 0.0,
) = TextStyle(
    fontFamily = LatoFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp,
)

val Typography =
    Typography(
        displayLarge = displayStyle(57, FontWeight.Normal, 64, -0.25),
        displayMedium = displayStyle(45, FontWeight.Normal, 52, 0.0),
        displaySmall = displayStyle(36, FontWeight.Normal, 44, 0.0),
        headlineLarge = displayStyle(32, FontWeight.Normal, 40, 0.0),
        headlineMedium = displayStyle(28, FontWeight.Normal, 36, 0.0),
        headlineSmall = displayStyle(24, FontWeight.Normal, 32, 0.0),
        titleLarge = displayStyle(22, FontWeight.Normal, 28, 0.0),
        titleMedium = displayStyle(16, FontWeight.Normal, 24, 0.15),
        titleSmall = displayStyle(14, FontWeight.Normal, 20, 0.1),
        bodyLarge = textStyle(16, FontWeight.Normal, 24, 0.5),
        bodyMedium = textStyle(14, FontWeight.Normal, 20, 0.25),
        bodySmall = textStyle(12, FontWeight.Normal, 16, 0.4),
        labelLarge = textStyle(14, FontWeight.Bold, 20, 0.5),
        labelMedium = textStyle(12, FontWeight.Bold, 16, 0.5),
        labelSmall = textStyle(11, FontWeight.Bold, 16, 1.0),
    )
