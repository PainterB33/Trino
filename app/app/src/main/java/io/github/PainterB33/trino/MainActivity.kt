package io.github.PainterB33.trino

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.ui.album.AlbumController
import io.github.PainterB33.trino.ui.listen.FileAnalysisController
import io.github.PainterB33.trino.ui.listen.ListenController
import io.github.PainterB33.trino.ui.navigation.TrinoApp
import io.github.PainterB33.trino.ui.navigation.TrinoScreens
import io.github.PainterB33.trino.ui.theme.TrinoTheme
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var listenController: ListenController

    @Inject
    lateinit var fileAnalysisController: FileAnalysisController

    @Inject
    lateinit var albumController: AlbumController

    @Inject
    lateinit var speciesCatalog: SpeciesCatalog

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TrinoTheme {
                TrinoApp(
                    screens =
                        TrinoScreens(
                            listenController = listenController,
                            fileAnalysisController = fileAnalysisController,
                            albumController = albumController,
                            speciesCatalog = speciesCatalog,
                        ),
                )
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
