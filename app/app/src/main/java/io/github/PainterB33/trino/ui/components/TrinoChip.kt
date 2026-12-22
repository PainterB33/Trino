package io.github.PainterB33.trino.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * Filter/choice chip for the night page. Selected state fills with the
 * accent container color (leaf by default) and reads as its content
 * color; unselected is a raised night surface with a mist hairline so
 * it stays visible against the page.
 */
@Composable
fun TrinoChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: ChipAccent? = null,
) {
    val colors = trinoColors
    val shape = RoundedCornerShape(CHIP_CORNER)
    val background =
        if (selected) accent?.container ?: colors.leaf else colors.nightRaised
    val contentColor =
        if (selected) accent?.content ?: colors.onLeaf else colors.mist
    val border =
        if (selected) {
            null
        } else {
            BorderStroke(CHIP_BORDER, colors.mist.copy(alpha = CHIP_BORDER_ALPHA))
        }

    // selectable (not clickable) exposes the checked state to TalkBack;
    // RadioButton fits these single-choice groups.
    Surface(
        modifier =
            modifier.selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        shape = shape,
        color = background,
        border = border,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            modifier =
                Modifier
                    .heightIn(min = MIN_TOUCH_TARGET)
                    .wrapContentHeight(Alignment.CenterVertically)
                    .padding(horizontal = TrinoSpacing.md, vertical = TrinoSpacing.xs),
        )
    }
}

private val CHIP_CORNER = 10.dp
private val CHIP_BORDER = 1.dp
private val MIN_TOUCH_TARGET = 48.dp
private const val CHIP_BORDER_ALPHA = 0.6f
