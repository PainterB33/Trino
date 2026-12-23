package io.github.PainterB33.trino.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Extended palette tokens beyond Material's color scheme: the paper stock
 * used by specimen cards and the tropical accent colors that live outside
 * the primary/secondary roles.
 */
@Immutable
data class TrinoColors(
    val night: Color,
    val nightRaised: Color,
    val nightLine: Color,
    val paper: Color,
    val paperShade: Color,
    val paperLine: Color,
    val ink: Color,
    val inkSoft: Color,
    val mist: Color,
    val mistDeep: Color,
    val leaf: Color,
    val leafDeep: Color,
    val onLeaf: Color,
    val sun: Color,
    val sunDeep: Color,
    val onSun: Color,
    val aqua: Color,
    val clay: Color,
    val clayDeep: Color,
)

val NightTrinoColors =
    TrinoColors(
        night = Night,
        nightRaised = NightRaised,
        nightLine = NightLine,
        paper = Paper,
        paperShade = PaperShade,
        paperLine = PaperLine,
        ink = Ink,
        inkSoft = InkSoft,
        mist = Mist,
        mistDeep = MistDeep,
        leaf = Leaf,
        leafDeep = LeafDeep,
        onLeaf = LeafInk,
        sun = Sun,
        sunDeep = SunDeep,
        onSun = SunInk,
        aqua = Aqua,
        clay = Clay,
        clayDeep = ClayDeep,
    )

internal val LocalTrinoColors = staticCompositionLocalOf { NightTrinoColors }

/** Spacing scale for layout rhythm (4 dp base grid). */
object TrinoSpacing {
    val xxs: Dp = 2.dp
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 16.dp
    val lg: Dp = 24.dp
    val xl: Dp = 32.dp
    val xxl: Dp = 48.dp
}

val TrinoShapes =
    Shapes(
        extraSmall = RoundedCornerShape(6.dp),
        small = RoundedCornerShape(10.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(22.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )

private val NightColorScheme =
    darkColorScheme(
        primary = Leaf,
        onPrimary = LeafInk,
        primaryContainer = LeafDeep,
        onPrimaryContainer = Paper,
        secondary = Aqua,
        onSecondary = Night,
        secondaryContainer = NightRaised,
        onSecondaryContainer = Leaf,
        tertiary = Sun,
        onTertiary = SunInk,
        background = Night,
        onBackground = Ink,
        surface = NightRaised,
        onSurface = Color.White,
        surfaceVariant = NightSunken,
        onSurfaceVariant = Ink,
        surfaceTint = Leaf,
        inverseSurface = Paper,
        inverseOnSurface = Ink,
        inversePrimary = LeafDeep,
        outline = NightLine,
        outlineVariant = NightLine,
        error = ErrorSoft,
        onError = Night,
        errorContainer = ClayDeep,
        onErrorContainer = Paper,
        scrim = NightSunken,
    )

/**
 * Trino's theme: always the «field notebook in the jungle» scheme — a
 * deep emerald night page with warm paper cards and tropical
 * leaf/aqua/sun/clay accents. There is no light variant; the identity
 * is the night page.
 */
@Composable
fun TrinoTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTrinoColors provides NightTrinoColors) {
        MaterialTheme(
            colorScheme = NightColorScheme,
            typography = Typography,
            shapes = TrinoShapes,
            content = content,
        )
    }
}

val trinoColors: TrinoColors
    @Composable
    @ReadOnlyComposable
    get() = LocalTrinoColors.current
