package io.github.PainterB33.trino.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * Trino button: ≥48 dp touch target, Lato label, leaf-green primary on
 * the night jungle page.
 */
@Composable
fun TrinoButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: TrinoButtonVariant = TrinoButtonVariant.PRIMARY,
    enabled: Boolean = true,
) {
    val colors = trinoColors
    val contentPadding = PaddingValues(horizontal = TrinoSpacing.lg, vertical = TrinoSpacing.sm)
    val label: @Composable () -> Unit = {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
        )
    }
    when (variant) {
        TrinoButtonVariant.PRIMARY ->
            Button(
                onClick = onClick,
                enabled = enabled,
                modifier = modifier.heightIn(min = MIN_TOUCH_TARGET),
                shape = MaterialTheme.shapes.medium,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colors.leafDeep,
                        contentColor = androidx.compose.ui.graphics.Color.White,
                        disabledContainerColor = colors.leafDeep.copy(alpha = DISABLED_ALPHA),
                        disabledContentColor = androidx.compose.ui.graphics.Color.White.copy(alpha = DISABLED_ALPHA),
                    ),
                contentPadding = contentPadding,
            ) { label() }

        TrinoButtonVariant.SECONDARY ->
            OutlinedButton(
                onClick = onClick,
                enabled = enabled,
                modifier = modifier.heightIn(min = MIN_TOUCH_TARGET),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(BORDER_WIDTH, colors.sun),
                colors =
                    ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.sun,
                        disabledContentColor = colors.mist.copy(alpha = DISABLED_ALPHA),
                    ),
                contentPadding = contentPadding,
            ) { label() }

        TrinoButtonVariant.GHOST ->
            TextButton(
                onClick = onClick,
                enabled = enabled,
                modifier = modifier.heightIn(min = MIN_TOUCH_TARGET),
                shape = MaterialTheme.shapes.medium,
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor = colors.mist,
                        disabledContentColor = colors.mist.copy(alpha = DISABLED_ALPHA),
                    ),
                contentPadding = contentPadding,
            ) { label() }
    }
}

private val MIN_TOUCH_TARGET = 48.dp
private val BORDER_WIDTH = 1.5.dp
private const val DISABLED_ALPHA = 0.38f
