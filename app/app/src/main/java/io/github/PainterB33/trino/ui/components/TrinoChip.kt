package io.github.PainterB33.trino.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * Filter/choice chip for the night page. Selected state fills with amber
 * and reads as ink; unselected is a hairline mist outline.
 */
@Composable
fun TrinoChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = trinoColors
    val shape = RoundedCornerShape(CHIP_CORNER)
    val background =
        if (selected) colors.leaf else colors.paper.copy(alpha = UNSELECTED_FILL_ALPHA)
    val contentColor =
        if (selected) colors.onLeaf else colors.mist
    val border =
        if (selected) {
            null
        } else {
            BorderStroke(CHIP_BORDER, colors.mist.copy(alpha = CHIP_BORDER_ALPHA))
        }

    Surface(
        modifier =
            modifier
                .heightIn(min = MIN_TOUCH_TARGET)
                .clickable(
                    enabled = enabled,
                    role = Role.Checkbox,
                    onClick = onClick,
                ),
        shape = shape,
        color = background,
        border = border,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) contentColor else contentColor.copy(alpha = DISABLED_ALPHA),
            modifier = Modifier.padding(horizontal = TrinoSpacing.md, vertical = TrinoSpacing.xs),
        )
    }
}

private val CHIP_CORNER = 10.dp
private val CHIP_BORDER = 1.dp
private val MIN_TOUCH_TARGET = 48.dp
private const val UNSELECTED_FILL_ALPHA = 0.08f
private const val CHIP_BORDER_ALPHA = 0.6f
private const val DISABLED_ALPHA = 0.38f
