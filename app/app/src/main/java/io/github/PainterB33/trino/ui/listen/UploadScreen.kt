package io.github.PainterB33.trino.ui.listen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.ui.components.NatureFrame
import io.github.PainterB33.trino.ui.components.TrinoButton
import io.github.PainterB33.trino.ui.components.TrinoButtonVariant
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import java.util.Locale

/**
 * Upload tab: analyze an audio file picked from the device. Results are
 * shown here only — they never mix with live-mic results and never
 * change the album (ListeningOrigin.FILE).
 */
@Composable
fun UploadScreen(
    controller: FileAnalysisController,
    catalog: SpeciesCatalog,
    modifier: Modifier = Modifier,
) {
    val ui by controller.ui.collectAsState()
    val locale = LocalConfiguration.current.locales[0]
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) controller.analyze(uri)
        }

    NatureFrame(modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = TrinoSpacing.md),
            verticalArrangement = Arrangement.spacedBy(TrinoSpacing.md),
        ) {
            UploadHeader()

            TrinoButton(
                text =
                    stringResource(
                        if (ui.phase == FileAnalysisController.Phase.ANALYZING) {
                            R.string.analyzing_file
                        } else {
                            R.string.analyze_file
                        },
                    ),
                onClick = { picker.launch(arrayOf("audio/*")) },
                variant = TrinoButtonVariant.SECONDARY,
                enabled = ui.phase != FileAnalysisController.Phase.ANALYZING,
                modifier = Modifier.fillMaxWidth(),
            )

            when (ui.phase) {
                FileAnalysisController.Phase.ANALYZING -> AnalyzingContent()
                FileAnalysisController.Phase.FAILED ->
                    StateCard(
                        message =
                            stringResource(
                                if (ui.failure == FileAnalysisController.Failure.TOO_LONG) {
                                    R.string.file_too_long
                                } else {
                                    R.string.file_error
                                },
                            ),
                    )
                FileAnalysisController.Phase.DONE -> UploadResult(ui, catalog, locale)
                FileAnalysisController.Phase.IDLE -> Unit
            }
        }
    }
}

@Composable
private fun UploadHeader() {
    Column(
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.xs),
        modifier = Modifier.padding(top = TrinoSpacing.sm),
    ) {
        Text(
            text = stringResource(R.string.nav_upload),
            style = MaterialTheme.typography.headlineMedium,
            color = trinoColors.mist,
        )
        Text(
            text = stringResource(R.string.file_analysis_header),
            style = MaterialTheme.typography.bodyMedium,
            color = trinoColors.mist,
        )
    }
}

@Composable
private fun AnalyzingContent() {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = TrinoSpacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TrinoSpacing.sm),
        ) {
            CircularProgressIndicator(color = trinoColors.aqua)
            Text(
                text = stringResource(R.string.analyzing_file),
                style = MaterialTheme.typography.bodyMedium,
                color = trinoColors.mist,
            )
        }
    }
}

@Composable
private fun UploadResult(
    ui: FileAnalysisController.UiState,
    catalog: SpeciesCatalog,
    locale: Locale,
) {
    val result = ui.result
    if (result == null) {
        StateCard(message = stringResource(R.string.file_no_sound))
        return
    }
    RecognitionResultCards(result, catalog, locale)
}
