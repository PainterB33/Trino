package io.github.PainterB33.trino

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import io.github.PainterB33.trino.data.preferences.AppLocaleStore
import io.github.PainterB33.trino.data.preferences.SettingsStore
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.ui.account.AccountController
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

    @Inject
    lateinit var settingsStore: SettingsStore

    @Inject
    lateinit var accountController: AccountController

    /**
     * Applies the in-app language override on API < 33 (on 33+ the
     * framework LocaleManager already applied it before this runs).
     * Runs before Hilt injection, so it reads the store directly.
     */
    override fun attachBaseContext(newBase: Context) {
        val tag = AppLocaleStore.get(newBase)
        if (tag == null) {
            super.attachBaseContext(newBase)
        } else {
            val config = Configuration(newBase.resources.configuration)
            config.setLocale(java.util.Locale.forLanguageTag(tag))
            super.attachBaseContext(newBase.createConfigurationContext(config))
        }
    }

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
                            settingsStore = settingsStore,
                            accountController = accountController,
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
