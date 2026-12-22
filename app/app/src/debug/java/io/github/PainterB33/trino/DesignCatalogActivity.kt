package io.github.PainterB33.trino

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.PainterB33.trino.ui.catalog.DesignCatalogScreen
import io.github.PainterB33.trino.ui.theme.TrinoTheme

/**
 * Debug-only screen showing the design-system catalog: palette, type
 * scale, spacing, shapes and base components. Not shipped in release.
 * Launch with:
 * adb shell am start -n io.github.PainterB33.trino/.DesignCatalogActivity
 */
class DesignCatalogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TrinoTheme {
                DesignCatalogScreen()
            }
        }
    }
}
