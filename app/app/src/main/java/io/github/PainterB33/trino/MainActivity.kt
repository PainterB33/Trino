package io.github.PainterB33.trino

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import dagger.hilt.android.AndroidEntryPoint
import io.github.PainterB33.trino.ui.listen.FileAnalysisController
import io.github.PainterB33.trino.ui.listen.ListenController
import io.github.PainterB33.trino.ui.listen.ListenScreen
import io.github.PainterB33.trino.ui.theme.TrinoTheme
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var listenController: ListenController

    @Inject
    lateinit var fileAnalysisController: FileAnalysisController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TrinoTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ListenScreen(
                        controller = listenController,
                        fileController = fileAnalysisController,
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // No background listening: the mic and inference stop when the
        // app leaves the foreground.
        listenController.stop()
        fileAnalysisController.reset()
    }
}
