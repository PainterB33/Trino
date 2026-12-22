package io.github.PainterB33.trino

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.ui.theme.TrinoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Debug-only parity screen. See docs/evidence/parity_check.md. */
class ParityActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TrinoTheme {
                ParityScreen()
            }
        }
    }
}

@Composable
private fun ParityScreen() {
    val context = LocalContext.current
    var report by remember { mutableStateOf<ParityReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        try {
            report =
                withContext(Dispatchers.IO) {
                    ParityRunner.run(context) { done, t ->
                        progress = done
                        total = t
                    }
                }
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Text("Parity check (debug)", style = MaterialTheme.typography.headlineSmall)
        when {
            error != null -> Text("ERROR: $error")
            report != null -> {
                val r = report!!
                Text(
                    buildString {
                        appendLine("golden dir: ${r.goldenDir}")
                        appendLine("clips: ${r.clipsTotal}")
                        appendLine(
                            "top-1 match 32 kHz: ${r.top1Match32}/${r.clipsTotal} " +
                                "(${"%.1f".format(100.0 * r.top1Match32 / r.clipsTotal)}%)",
                        )
                        appendLine(
                            "top-1 match 48 kHz: ${r.top1Match48}/${r.clipsTotal} " +
                                "(${"%.1f".format(100.0 * r.top1Match48 / r.clipsTotal)}%)",
                        )
                        appendLine("max |logit diff| 32 kHz: ${"%.6f".format(r.maxDiff32)}")
                        appendLine("max |logit diff| 48 kHz: ${"%.6f".format(r.maxDiff48)}")
                        appendLine(
                            "inference: ${"%.1f".format(r.meanInferenceMs)} ms mean, " +
                                "${"%.1f".format(r.p95InferenceMs)} ms p95 " +
                                "(${r.inferenceRuns} runs)",
                        )
                        if (r.errors.isNotEmpty()) {
                            appendLine("errors (${r.errors.size}):")
                            r.errors.take(10).forEach { appendLine("  $it") }
                        }
                    },
                )
            }
            total > 0 -> Text("Running $progress/$total clips...")
            else -> Text("Running ONNX inference...")
        }
    }
}
