package io.github.PainterB33.trino

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.ui.theme.TrinoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SpikeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TrinoTheme {
                SpikeScreen()
            }
        }
    }
}

@Composable
private fun SpikeScreen() {
    val context = LocalContext.current
    var result by remember { mutableStateOf<SpikeResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            result =
                withContext(Dispatchers.IO) {
                    SpikeRunner.run(context.assets)
                }
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("Spike check (debug)", style = MaterialTheme.typography.headlineSmall)
        when {
            error != null -> Text("ERROR: $error")
            result != null -> {
                val r = result!!
                Text(
                    buildString {
                        appendLine("max |logits diff| vs PC: ${"%.6f".format(r.maxAbsDiff)}")
                        appendLine("top-1 match: ${if (r.top1Match) "YES" else "NO"}")
                        appendLine(
                            "inference: ${"%.1f".format(r.meanInferenceMs)} ms " +
                                "(mean of ${r.timedRuns}, warmup ${r.warmupRuns})",
                        )
                        appendLine("model: ${r.onnxBytes / 1_000_000} MB")
                    },
                )
            }
            else -> Text("Running ONNX inference...")
        }
    }
}
