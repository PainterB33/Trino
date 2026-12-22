package io.github.PainterB33.trino.ui.listen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.ui.album.AlbumController
import io.github.PainterB33.trino.ui.components.NatureFrame
import io.github.PainterB33.trino.ui.components.TrinoButton
import io.github.PainterB33.trino.ui.components.TrinoButtonVariant
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import java.util.Locale

/**
 * Upload tab: analyze an audio file picked from the device. Results are
 * shown here only — they never mix with live-mic results. A file can
 * also discover a new species, but only after the user confirms it.
 */
@Composable
fun UploadScreen(
    controller: FileAnalysisController,
    catalog: SpeciesCatalog,
    albumController: AlbumController,
    modifier: Modifier = Modifier,
) {
    val ui by controller.ui.collectAsState()
    val albumUi by albumController.ui.collectAsState()
    val locale = LocalConfiguration.current.locales[0]
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) controller.analyze(uri)
        }

    NatureFrame(modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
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

            PendingDiscoveryCard(ui, albumUi, locale, controller)
        }

        CelebrationOverlay(ui, catalog, albumUi, locale, controller::dismissCelebration)
    }
}

@Composable
private fun CelebrationOverlay(
    ui: FileAnalysisController.UiState,
    catalog: SpeciesCatalog,
    albumUi: AlbumController.UiState,
    locale: Locale,
    onDismiss: () -> Unit,
) {
    ui.celebration?.let { discovery ->
        DiscoveryCelebration(
            discovery = discovery,
            catalog = catalog,
            album = albumUi,
            locale = locale,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun PendingDiscoveryCard(
    ui: FileAnalysisController.UiState,
    albumUi: AlbumController.UiState,
    locale: Locale,
    controller: FileAnalysisController,
) {
    ui.pendingDiscovery?.let { pending ->
        albumUi.entries
            .firstOrNull { it.code == pending.speciesCode }
            ?.let { entry ->
                DiscoveryConfirmCard(
                    entry = entry,
                    locale = locale,
                    onConfirm = controller::confirmPendingDiscovery,
                    onDismiss = controller::dismissPendingDiscovery,
                )
            }
    }
}

@Composable
private fun UploadHeader() {
    val colors = trinoColors
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = TrinoSpacing.sm),
        shape = MaterialTheme.shapes.medium,
        color = colors.nightRaised,
        border = BorderStroke(1.dp, colors.nightLine),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(TrinoSpacing.xs),
            modifier = Modifier.padding(TrinoSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.nav_upload),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.mist,
            )
            Text(
                text = stringResource(R.string.file_analysis_header),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.mist,
            )
        }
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
                color = trinoColors.paper,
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
