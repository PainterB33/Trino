package io.github.PainterB33.trino

import android.os.Bundle
import android.widget.Toast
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import io.github.PainterB33.trino.audio.MicSourceOverride
import io.github.PainterB33.trino.core.AlbumRepository
import io.github.PainterB33.trino.ui.theme.TrinoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * Debug-only evidence screen for the speaker/latency protocol:
 * exports the local inference log (one row per analysis, including
 * `inferenceMs`) to a CSV under the app's external files dir so it can
 * be pulled with adb, and pins the microphone source for the
 * UNPROCESSED vs VOICE_RECOGNITION comparison. Not shipped in release.
 */
@AndroidEntryPoint
class InferenceLogActivity : ComponentActivity() {
    @Inject
    lateinit var repository: AlbumRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TrinoTheme {
                InferenceLogScreen(repository)
            }
        }
    }
}

@Composable
private fun InferenceLogScreen(repository: AlbumRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var listeningCount by remember { mutableIntStateOf(-1) }
    var exportedPath by remember { mutableStateOf<String?>(null) }
    var micOverride by remember { mutableStateOf(if (MicSourceOverride.isOverridden) "forced" else "auto") }

    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Inference log (debug)", style = MaterialTheme.typography.headlineSmall)

        Button(
            onClick = {
                scope.launch {
                    val records = repository.observeListenings(OWNER_ID).first()
                    listeningCount = records.count { !it.deleted }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (listeningCount < 0) {
                    "Count listenings"
                } else {
                    "$listeningCount listenings stored"
                },
            )
        }

        Button(
            onClick = {
                scope.launch {
                    val file = exportCsv(context, repository)
                    exportedPath = file?.absolutePath
                    val message = file?.absolutePath ?: "export failed"
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Export inference log CSV")
        }

        exportedPath?.let {
            Text("Exported to: $it", style = MaterialTheme.typography.bodySmall)
        }

        Text("Microphone source: $micOverride", style = MaterialTheme.typography.titleSmall)
        RowButtons(
            listOf("Auto", "UNPROCESSED", "VOICE_RECOGNITION"),
        ) { choice ->
            when (choice) {
                "UNPROCESSED" -> MicSourceOverride.forceUnprocessed()
                "VOICE_RECOGNITION" -> MicSourceOverride.forceVoiceRecognition()
                else -> MicSourceOverride.clear()
            }
            micOverride = choice.lowercase()
        }
    }
}

@Composable
private fun RowButtons(
    labels: List<String>,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEach { label ->
            Button(onClick = { onSelect(label) }, modifier = Modifier.fillMaxWidth()) {
                Text(label)
            }
        }
    }
}

private suspend fun exportCsv(
    context: android.content.Context,
    repository: AlbumRepository,
): File? {
    val records =
        repository
            .observeListenings(OWNER_ID)
            .first()
            .filter { !it.deleted }
    val dir = context.getExternalFilesDir("inference_logs") ?: return null
    val file = File(dir, "inference_log.csv")
    file.printWriter().use { out ->
        out.println(CSV_HEADER)
        for (r in records) {
            out.println(
                listOf(
                    r.id,
                    r.timestamp.toString(),
                    r.outcome.name,
                    r.speciesCode ?: "",
                    r.confidence?.let { "%.4f".format(it) } ?: "",
                    r.origin.name,
                    r.modelVersion,
                    r.durationMs,
                    r.inferenceMs?.let { "%.2f".format(it) } ?: "",
                ).joinToString(","),
            )
        }
    }
    return file
}

private const val OWNER_ID = "local"
private const val CSV_HEADER =
    "id,timestamp_utc,outcome,species_code,confidence,origin," +
        "model_version,duration_ms,inference_ms"
