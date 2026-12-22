package io.github.PainterB33.trino.ui.album.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.data.species.SpeciesInfo
import io.github.PainterB33.trino.ui.components.FichaCard
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors

/**
 * Sample-song player card: circular aqua play/pause button plus the
 * track label. Plays the bundled Ogg from assets — no network needed.
 */
@Composable
fun PlayerCard(info: SpeciesInfo) {
    val colors = trinoColors
    val context = LocalContext.current
    val player = remember { SamplePlayer(context) }
    val state by player.state.collectAsState()
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }

    FichaCard {
        Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm)) {
            Text(
                text = stringResource(R.string.detail_sample_song).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.clayDeep,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
            ) {
                PlayButton(
                    playing = state == SamplePlayer.State.PLAYING,
                    contentDescription =
                        stringResource(
                            if (state == SamplePlayer.State.PLAYING) {
                                R.string.detail_pause
                            } else {
                                R.string.detail_play
                            },
                        ),
                    onClick = { player.toggle(info.sample.file) },
                )
                Text(
                    text =
                        stringResource(
                            if (state == SamplePlayer.State.PLAYING) {
                                R.string.detail_pause
                            } else {
                                R.string.detail_play
                            },
                        ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.ink,
                )
            }
        }
    }
}

@Composable
private fun PlayButton(
    playing: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val colors = trinoColors
    Surface(
        modifier =
            Modifier
                .size(PLAY_BUTTON_SIZE)
                .semantics { this.contentDescription = contentDescription }
                .clickable(role = Role.Button, onClick = onClick),
        shape = CircleShape,
        color = colors.aqua,
    ) {
        Icon(
            painter =
                painterResource(
                    if (playing) R.drawable.ic_pause else R.drawable.ic_play,
                ),
            contentDescription = null,
            tint = colors.night,
            modifier = Modifier.padding(PLAY_ICON_PADDING).size(PLAY_ICON_SIZE),
        )
    }
}

/** Photo and song credits with author, license and a source link. */
@Composable
fun CreditsCard(info: SpeciesInfo) {
    val colors = trinoColors
    val uriHandler = LocalUriHandler.current
    FichaCard {
        Text(
            text = stringResource(R.string.detail_credits).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.clayDeep,
        )
        CreditRow(
            label = stringResource(R.string.detail_photo_credit, info.photo.author, info.photo.license),
            url = info.photo.url,
            onOpen = { uriHandler.openUri(it) },
        )
        CreditRow(
            label = stringResource(R.string.detail_song_credit, info.sample.author, info.sample.license),
            url = info.sample.url,
            onOpen = { uriHandler.openUri(it) },
        )
    }
}

@Composable
private fun CreditRow(
    label: String,
    url: String,
    onOpen: (String) -> Unit,
) {
    val colors = trinoColors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.xs),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSoft,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onOpen(url) }) {
            Text(
                text = stringResource(R.string.detail_view_source),
                style = MaterialTheme.typography.labelMedium,
                // clayDeep keeps ≥4.5:1 contrast on paper (AA for small text)
                color = colors.clayDeep,
            )
        }
    }
}

private val PLAY_BUTTON_SIZE = 56.dp
private val PLAY_ICON_SIZE = 28.dp
private val PLAY_ICON_PADDING = 14.dp
