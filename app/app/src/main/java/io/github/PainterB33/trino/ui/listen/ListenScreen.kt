package io.github.PainterB33.trino.ui.listen

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.ui.KeepScreenOn
import io.github.PainterB33.trino.ui.album.AlbumController
import io.github.PainterB33.trino.ui.components.NatureFrame
import io.github.PainterB33.trino.ui.permission.MicPermissionDeniedDialog
import io.github.PainterB33.trino.ui.permission.MicPermissionFlow
import io.github.PainterB33.trino.ui.permission.MicPermissionRationaleDialog
import io.github.PainterB33.trino.ui.permission.hasMicPermission
import io.github.PainterB33.trino.ui.permission.openAppSettings
import io.github.PainterB33.trino.ui.permission.rememberMicPermissionFlow
import io.github.PainterB33.trino.ui.permission.rememberMicPermissionRequester
import io.github.PainterB33.trino.ui.spectrogram.SpectrogramView
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import java.util.Locale

/**
 * Listen tab: microphone capture only — floating record button, live
 * spectrogram and recognition cards. File analysis lives on the
 * separate upload tab so the two result sets never mix.
 */
@Composable
fun ListenScreen(
    controller: ListenController,
    catalog: SpeciesCatalog,
    albumController: AlbumController,
    modifier: Modifier = Modifier,
) {
    val ui by controller.ui.collectAsState()
    val albumUi by albumController.ui.collectAsState()
    val locale = LocalConfiguration.current.locales[0]
    KeepScreenOnWhileListening(ui.phase)

    NatureFrame(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = TrinoSpacing.md)
                    .padding(bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
            ) {
                WelcomeHeader()

                StatusText(ui)

                Text(
                    text = stringResource(R.string.spectrogram_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = trinoColors.ink,
                    modifier = Modifier.padding(top = TrinoSpacing.xs),
                )

                SpectrogramView(columns = controller.columns, modifier = Modifier.fillMaxWidth())

                // Discovery confirm card appears BELOW the spectrogram and ABOVE candidates
                PendingDiscoveryCard(ui, albumUi, locale, controller)

                ui.latestResult?.let { result ->
                    RecognitionResultCards(result, catalog, locale)
                }
            }

            // Floating bottom record button
            ListenControls(
                ui = ui,
                controller = controller,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = TrinoSpacing.md),
            )
        }

        ui.celebration?.let { discovery ->
            DiscoveryCelebration(
                discovery = discovery,
                catalog = catalog,
                album = albumUi,
                locale = locale,
                onDismiss = controller::dismissCelebration,
            )
        }
    }
}

@Composable
private fun WelcomeHeader() {
    Text(
        text = stringResource(R.string.listening_idle),
        style = MaterialTheme.typography.titleLarge,
        color = trinoColors.ink,
        textAlign = TextAlign.Start,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = TrinoSpacing.md, bottom = TrinoSpacing.xs),
    )
}

@Composable
private fun PendingDiscoveryCard(
    ui: ListenController.UiState,
    albumUi: AlbumController.UiState,
    locale: Locale,
    controller: ListenController,
) {
    ui.pendingDiscovery?.let { pending ->
        albumUi.entries
            .firstOrNull { it.code == pending.speciesCode }
            ?.let { entry ->
                DiscoveryConfirmCard(
                    entry = entry,
                    locale = locale,
                    onConfirm = controller::confirmPendingDiscovery,
                    onDismiss = controller::dismissPendingDiscovery,
                )
            }
    }
}

/** Floating start/stop record button plus the mic-permission flow it triggers. */
@Composable
private fun ListenControls(
    ui: ListenController.UiState,
    controller: ListenController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val micGranted = hasMicPermission()
    val permissionFlow = rememberMicPermissionFlow()
    val requestPermission =
        rememberMicPermissionRequester { granted ->
            permissionFlow.onPermissionResult(granted)
            if (granted) controller.start()
        }

    val isListening = ui.phase == ListenController.Phase.LISTENING
    val buttonColor = if (isListening) RecordButtonActive else RecordButtonIdle
    val textRes = if (isListening) R.string.listen_stop else R.string.listen_start
    val iconRes = if (isListening) R.drawable.ic_stop else R.drawable.ic_play

    Surface(
        onClick = {
            when {
                isListening -> controller.stop()
                micGranted -> controller.start()
                else -> permissionFlow.request()
            }
        },
        modifier = modifier.heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = buttonColor,
        shadowElevation = 8.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
            modifier = Modifier.padding(horizontal = TrinoSpacing.xl, vertical = TrinoSpacing.md),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
            Text(
                text = stringResource(textRes),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
            )
        }
    }

    MicPermissionDialogs(
        flow = permissionFlow,
        onRationaleContinue = {
            permissionFlow.onRationaleAccepted()
            requestPermission()
        },
        context = context,
    )
}

@Composable
private fun KeepScreenOnWhileListening(phase: ListenController.Phase) {
    val view = LocalView.current
    val keepScreenOn = remember { KeepScreenOn((view.context as Activity).window) }
    DisposableEffect(phase) {
        keepScreenOn.setListening(phase == ListenController.Phase.LISTENING)
        onDispose { keepScreenOn.setListening(false) }
    }
}

@Composable
private fun MicPermissionDialogs(
    flow: MicPermissionFlow,
    onRationaleContinue: () -> Unit,
    context: Context,
) {
    if (flow.showRationale) {
        MicPermissionRationaleDialog(
            onContinue = onRationaleContinue,
            onDismiss = flow::onRationaleDismissed,
        )
    }
    if (flow.showDenied) {
        MicPermissionDeniedDialog(
            onOpenSettings = { openAppSettings(context) },
            onDismiss = flow::dismissDenied,
        )
    }
}

@Composable
private fun StatusText(ui: ListenController.UiState) {
    val colors = trinoColors
    val (text, color) =
        when {
            ui.phase == ListenController.Phase.FAILED ->
                stringResource(R.string.mic_error, ui.failureReason ?: "?") to colors.clayDeep
            ui.phase == ListenController.Phase.LISTENING && ui.silent ->
                stringResource(R.string.no_signal_message) to colors.sunDeep
            ui.phase == ListenController.Phase.LISTENING ->
                stringResource(R.string.listening_status) to colors.onLeaf
            else -> "" to colors.ink
        }
    if (text.isNotEmpty()) {
        Text(
            text = text,
            style =
                MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                ),
            color = color,
            textAlign = TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private val RecordButtonIdle = Color(0xFFD32F2F)
private val RecordButtonActive = Color(0xFFE57373)
