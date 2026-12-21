package io.github.PainterB33.trino.ui.permission

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Microphone permission flow for the listening screen.
 *
 * - [rememberMicPermissionRequester] launches the system prompt.
 * - [MicPermissionRationaleDialog] explains why the mic is needed before
 *   asking (show it when [shouldShowRationale] is true or on first use).
 * - [MicPermissionDeniedDialog] is shown after a denial: it explains what
 *   is lost and offers a button to the app's system settings page. The
 *   app never crashes and never closes because of a "no".
 */

@Composable
fun rememberMicPermissionRequester(onResult: (Boolean) -> Unit): () -> Unit {
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            onResult(granted)
        }
    return { launcher.launch(Manifest.permission.RECORD_AUDIO) }
}

@Composable
fun shouldShowMicRationale(): Boolean {
    val context = LocalContext.current
    val activity = context as? androidx.activity.ComponentActivity ?: return false
    return ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
}

@Composable
fun hasMicPermission(): Boolean {
    val context = LocalContext.current
    return ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
}

@Composable
fun MicPermissionRationaleDialog(
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Microphone access") },
        text = {
            Text(
                "Trino listens to birds through your microphone to recognize " +
                    "species and build your album. Audio is processed on this " +
                    "device only and is never uploaded.",
            )
        },
        confirmButton = {
            Button(onClick = onContinue) { Text("Continue") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Not now") }
        },
    )
}

@Composable
fun MicPermissionDeniedDialog(
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Microphone is off") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Without the microphone Trino cannot hear birds, so " +
                        "listening and new discoveries are unavailable. " +
                        "You can turn the permission on later in system settings.",
                )
                Text(
                    "Open Settings → Apps → Trino → Permissions → Microphone.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = onOpenSettings) { Text("Open settings") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

/** Small state holder for the permission flow used by the listen screen. */
class MicPermissionFlow {
    var showRationale by mutableStateOf(false)
        private set
    var showDenied by mutableStateOf(false)
        private set

    fun request() {
        showRationale = true
    }

    fun onRationaleAccepted() {
        showRationale = false
    }

    fun onRationaleDismissed() {
        showRationale = false
        showDenied = true
    }

    fun onPermissionResult(granted: Boolean) {
        if (!granted) showDenied = true
    }

    fun dismissDenied() {
        showDenied = false
    }
}

@Composable
fun rememberMicPermissionFlow(): MicPermissionFlow = remember { MicPermissionFlow() }

fun openAppSettings(context: android.content.Context) {
    val intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    context.startActivity(intent)
}
