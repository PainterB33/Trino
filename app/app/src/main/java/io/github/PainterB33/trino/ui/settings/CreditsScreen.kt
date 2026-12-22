package io.github.PainterB33.trino.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * Credits & licenses screen (RN-07/RN-08): datasets, species media,
 * fonts, libraries and the noncommercial license notice. Per-species
 * photo/song credits stay on each species page.
 */
@Composable
fun CreditsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = trinoColors
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = TrinoSpacing.md),
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.xs),
            modifier = Modifier.padding(top = TrinoSpacing.sm),
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = stringResource(R.string.detail_back),
                    tint = colors.paper,
                )
            }
            Text(
                text = stringResource(R.string.credits_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.paper,
            )
        }

        CreditSection(R.string.credits_datasets_title, R.string.credits_datasets_body)
        CreditSection(R.string.credits_media_title, R.string.credits_media_body)
        CreditSection(R.string.credits_fonts_title, R.string.credits_fonts_body)
        CreditSection(R.string.credits_libraries_title, R.string.credits_libraries_body)
        CreditSection(R.string.credits_license_title, R.string.credits_license_body)
    }
}

@Composable
private fun CreditSection(
    @StringRes titleRes: Int,
    @StringRes bodyRes: Int,
) {
    val colors = trinoColors
    Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.xxs)) {
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.labelLarge,
            color = colors.leaf,
        )
        Text(
            text = stringResource(bodyRes),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.mist,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
