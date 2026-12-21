package io.github.PainterB33.trino.ui.listen

import android.app.Activity
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.core.RecognitionResult
import io.github.PainterB33.trino.core.SpeciesCandidate
import io.github.PainterB33.trino.ui.KeepScreenOn
import io.github.PainterB33.trino.ui.permission.MicPermissionDeniedDialog
import io.github.PainterB33.trino.ui.permission.MicPermissionFlow
import io.github.PainterB33.trino.ui.permission.MicPermissionRationaleDialog
import io.github.PainterB33.trino.ui.permission.hasMicPermission
import io.github.PainterB33.trino.ui.permission.openAppSettings
import io.github.PainterB33.trino.ui.permission.rememberMicPermissionFlow
import io.github.PainterB33.trino.ui.permission.rememberMicPermissionRequester
import io.github.PainterB33.trino.ui.spectrogram.SpectrogramView
import kotlin.math.roundToInt

/**
 * Main screen: listen/stop button, live spectrogram, top-3 candidates
 * with confidence and the uncertain / not-a-bird messages. First
 * identification takes a single tap once the mic permission is granted.
 */
@Composable
fun ListenScreen(
    controller: ListenController,
    fileController: FileAnalysisController,
    modifier: Modifier = Modifier,
) {
    val ui by controller.ui.collectAsState()
    val context = LocalContext.current
    KeepScreenOnWhileListening(ui.phase)

    val micGranted = hasMicPermission()
    val permissionFlow = rememberMicPermissionFlow()
    val requestPermission =
        rememberMicPermissionRequester { granted ->
            permissionFlow.onPermissionResult(granted)
            if (granted) controller.start()
        }

    Column(
        modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
        )

        Button(
            onClick = {
                when {
                    ui.phase == ListenController.Phase.LISTENING -> controller.stop()
                    micGranted -> controller.start()
                    else -> permissionFlow.request()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (ui.phase == ListenController.Phase.LISTENING) {
                        R.string.listen_stop
                    } else {
                        R.string.listen_start
                    },
                ),
            )
        }

        StatusText(ui)

        SpectrogramView(columns = controller.columns, modifier = Modifier.fillMaxWidth())

        ResultSection(ui)

        FileAnalysisSection(fileController)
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
    val text =
        when {
            ui.phase == ListenController.Phase.FAILED ->
                stringResource(R.string.mic_error, ui.failureReason ?: "?")
            ui.phase == ListenController.Phase.LISTENING && ui.silent ->
                stringResource(R.string.no_signal_message)
            ui.phase == ListenController.Phase.LISTENING ->
                stringResource(R.string.listening_status)
            ui.latestResult == null -> stringResource(R.string.listening_idle)
            else -> ""
        }
    if (text.isNotEmpty()) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    ui.discoveryBanner?.let { species ->
        Text(
            text = stringResource(R.string.new_discovery, species),
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ResultSection(ui: ListenController.UiState) {
    ui.latestResult?.let { RecognitionResultContent(it) }
}

@Composable
private fun RecognitionResultContent(result: RecognitionResult) {
    when (result) {
        is RecognitionResult.Accepted -> {
            Text(
                text = stringResource(R.string.candidates_header),
                style = MaterialTheme.typography.titleSmall,
            )
            result.candidates.forEach { CandidateRow(it) }
        }
        RecognitionResult.Uncertain ->
            Text(
                text = stringResource(R.string.uncertain_message),
                style = MaterialTheme.typography.bodyLarge,
            )
        RecognitionResult.NotBird ->
            Text(
                text = stringResource(R.string.not_bird_message),
                style = MaterialTheme.typography.bodyLarge,
            )
    }
}

@Composable
private fun FileAnalysisSection(controller: FileAnalysisController) {
    val ui by controller.ui.collectAsState()
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) controller.analyze(uri)
        }
    Button(
        onClick = { picker.launch(arrayOf("audio/*")) },
        enabled = ui.phase != FileAnalysisController.Phase.ANALYZING,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(
                if (ui.phase == FileAnalysisController.Phase.ANALYZING) {
                    R.string.analyzing_file
                } else {
                    R.string.analyze_file
                },
            ),
        )
    }
    FileAnalysisResult(ui)
}

@Composable
private fun FileAnalysisResult(ui: FileAnalysisController.UiState) {
    when (ui.phase) {
        FileAnalysisController.Phase.IDLE,
        FileAnalysisController.Phase.ANALYZING,
        -> Unit
        FileAnalysisController.Phase.FAILED ->
            Text(
                text =
                    stringResource(
                        if (ui.failure == FileAnalysisController.Failure.TOO_LONG) {
                            R.string.file_too_long
                        } else {
                            R.string.file_error
                        },
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        FileAnalysisController.Phase.DONE -> {
            Text(
                text = stringResource(R.string.file_analysis_header),
                style = MaterialTheme.typography.titleSmall,
            )
            val result = ui.result
            if (result == null) {
                Text(
                    text = stringResource(R.string.file_no_sound),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                RecognitionResultContent(result)
            }
        }
    }
}

@Composable
private fun CandidateRow(candidate: SpeciesCandidate) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Provisional photo placeholder until F3 ships real species photos.
        Box(
            modifier =
                Modifier
                    .size(56.dp)
                    .background(provisionalColor(candidate.speciesCode), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = candidate.speciesCode.take(2).uppercase(),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Column {
            Text(candidate.speciesCode, style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(
                    R.string.confidence_format,
                    (candidate.probability * PERCENT).roundToInt(),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Stable per-species placeholder hue so each candidate looks distinct. */
private fun provisionalColor(speciesCode: String): Color =
    Color.hsv(
        hue = Math.floorMod(speciesCode.hashCode(), HUE_STEPS) / HUE_STEPS.toFloat(),
        saturation = PLACEHOLDER_SATURATION,
        value = PLACEHOLDER_VALUE,
    )

private const val PERCENT = 100.0
private const val HUE_STEPS = 360
private const val PLACEHOLDER_SATURATION = 0.55f
private const val PLACEHOLDER_VALUE = 0.75f
