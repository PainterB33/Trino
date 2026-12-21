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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import io.github.PainterB33.trino.R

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
        title = { Text(stringResource(R.string.perm_rationale_title)) },
        text = {
            Text(stringResource(R.string.perm_rationale_body))
        },
        confirmButton = {
            Button(onClick = onContinue) { Text(stringResource(R.string.perm_continue)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.perm_not_now)) }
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
        title = { Text(stringResource(R.string.perm_denied_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.perm_denied_body))
                Text(
                    stringResource(R.string.perm_denied_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = onOpenSettings) { Text(stringResource(R.string.perm_open_settings)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.perm_close)) }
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
