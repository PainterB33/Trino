package io.github.PainterB33.trino

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.audio.AudioCapture
import io.github.PainterB33.trino.audio.SpectrogramEngine
import io.github.PainterB33.trino.ui.permission.MicPermissionDeniedDialog
import io.github.PainterB33.trino.ui.permission.MicPermissionRationaleDialog
import io.github.PainterB33.trino.ui.permission.hasMicPermission
import io.github.PainterB33.trino.ui.permission.openAppSettings
import io.github.PainterB33.trino.ui.permission.rememberMicPermissionFlow
import io.github.PainterB33.trino.ui.permission.rememberMicPermissionRequester
import io.github.PainterB33.trino.ui.spectrogram.SpectrogramController
import io.github.PainterB33.trino.ui.spectrogram.SpectrogramView
import io.github.PainterB33.trino.ui.theme.TrinoTheme

/**
 * Debug-only screen to eyeball the live spectrogram: start/stop button,
 * permission flow and the scrolling spectrogram. Not shipped in release.
 */
class SpectrogramActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TrinoTheme {
                SpectrogramDebugScreen()
            }
        }
    }
}

@Composable
private fun SpectrogramDebugScreen() {
    val context = LocalContext.current
    val capture = remember { AudioCapture(context.applicationContext) }
    val controller = remember { SpectrogramController(capture, SpectrogramEngine()) }
    DisposableEffect(controller) { onDispose { controller.release() } }

    var running by remember { mutableStateOf(controller.isRunning) }
    val micGranted = hasMicPermission()
    val permissionFlow = rememberMicPermissionFlow()
    val requestPermission =
        rememberMicPermissionRequester { granted ->
            permissionFlow.onPermissionResult(granted)
            if (granted) {
                controller.start()
                running = true
            }
        }

    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Spectrogram (debug)", style = MaterialTheme.typography.headlineSmall)
        Button(
            onClick = {
                if (running) {
                    controller.stop()
                    running = false
                } else if (micGranted) {
                    controller.start()
                    running = true
                } else {
                    permissionFlow.request()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (running) "Stop" else "Start listening")
        }
        SpectrogramView(columns = controller.columns, modifier = Modifier.fillMaxWidth())
        Text(
            if (running) "Listening — low frequencies at the bottom" else "Stopped — image stays static",
            style = MaterialTheme.typography.bodySmall,
        )
    }

    if (permissionFlow.showRationale) {
        MicPermissionRationaleDialog(
            onContinue = {
                permissionFlow.onRationaleAccepted()
                requestPermission()
            },
            onDismiss = permissionFlow::onRationaleDismissed,
        )
    }
    if (permissionFlow.showDenied) {
        MicPermissionDeniedDialog(
            onOpenSettings = { openAppSettings(context) },
            onDismiss = permissionFlow::dismissDenied,
        )
    }
}
