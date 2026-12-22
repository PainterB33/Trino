package io.github.PainterB33.trino.ui.listen

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.ui.KeepScreenOn
import io.github.PainterB33.trino.ui.album.AlbumController
import io.github.PainterB33.trino.ui.components.NatureFrame
import io.github.PainterB33.trino.ui.components.TrinoButton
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
 * Listen tab: microphone capture only — start/stop button, live
 * spectrogram and the recognition cards. File analysis lives on the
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
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = TrinoSpacing.md),
            verticalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
        ) {
            Surface(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = TrinoSpacing.sm),
                shape = MaterialTheme.shapes.medium,
                color = trinoColors.nightRaised,
                border = BorderStroke(1.dp, trinoColors.nightLine),
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = trinoColors.paper,
                    modifier = Modifier.padding(TrinoSpacing.md),
                )
            }

            ListenControls(ui, controller)

            StatusText(ui)

            // The confirm card must stay near the top: below the
            // spectrogram + result cards it was clipped off-screen.
            PendingDiscoveryCard(ui, albumUi, locale, controller)

            Text(
                text = stringResource(R.string.spectrogram_title),
                style = MaterialTheme.typography.labelLarge,
                color = trinoColors.aqua,
            )
            SpectrogramView(columns = controller.columns, modifier = Modifier.fillMaxWidth())

            ui.latestResult?.let { result ->
                RecognitionResultCards(result, catalog, locale)
            }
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

/** Start/stop button plus the mic-permission flow it triggers. */
@Composable
private fun ListenControls(
    ui: ListenController.UiState,
    controller: ListenController,
) {
    val context = LocalContext.current
    val micGranted = hasMicPermission()
    val permissionFlow = rememberMicPermissionFlow()
    val requestPermission =
        rememberMicPermissionRequester { granted ->
            permissionFlow.onPermissionResult(granted)
            if (granted) controller.start()
        }

    TrinoButton(
        text =
            stringResource(
                if (ui.phase == ListenController.Phase.LISTENING) {
                    R.string.listen_stop
                } else {
                    R.string.listen_start
                },
            ),
        onClick = {
            when {
                ui.phase == ListenController.Phase.LISTENING -> controller.stop()
                micGranted -> controller.start()
                else -> permissionFlow.request()
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )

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
                stringResource(R.string.mic_error, ui.failureReason ?: "?") to colors.clay
            ui.phase == ListenController.Phase.LISTENING && ui.silent ->
                stringResource(R.string.no_signal_message) to colors.sun
            ui.phase == ListenController.Phase.LISTENING ->
                stringResource(R.string.listening_status) to colors.leaf
            ui.latestResult == null ->
                stringResource(R.string.listening_idle) to colors.paper
            else -> "" to colors.mist
        }
    if (text.isNotEmpty()) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
