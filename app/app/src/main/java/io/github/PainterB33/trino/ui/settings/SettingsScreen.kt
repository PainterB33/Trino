package io.github.PainterB33.trino.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.data.preferences.AppLocaleStore
import io.github.PainterB33.trino.data.preferences.SettingsStore
import io.github.PainterB33.trino.ui.components.TrinoButton
import io.github.PainterB33.trino.ui.components.TrinoButtonVariant
import io.github.PainterB33.trino.ui.components.TrinoChip
import io.github.PainterB33.trino.ui.theme.TrinoSpacing
import io.github.PainterB33.trino.ui.theme.trinoColors
import kotlinx.coroutines.launch

/**
 * Settings tab: app language (system default, English or Spanish),
 * demo mode toggle and the entry to credits & licenses.
 */
@Composable
fun SettingsScreen(
    settingsStore: SettingsStore,
    onCreditsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val demoMode by
        produceState(initialValue = false) {
            settingsStore.demoMode.collect { value = it }
        }
    var localeTag by remember { mutableStateOf(AppLocaleStore.get(context)) }

    fun selectLanguage(tag: String?) {
        AppLocaleStore.set(context, tag)
        localeTag = tag
        // API 33+ recreates itself via LocaleManager; below that the
        // attachBaseContext override needs a manual recreate.
        context
            .findActivity()
            ?.takeIf { Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU }
            ?.recreate()
    }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = TrinoSpacing.md),
        verticalArrangement = Arrangement.spacedBy(TrinoSpacing.lg),
    ) {
        Text(
            text = stringResource(R.string.nav_settings),
            style = MaterialTheme.typography.headlineMedium,
            color = trinoColors.paper,
            modifier = Modifier.padding(top = TrinoSpacing.sm),
        )

        LanguageSection(localeTag = localeTag, onSelect = ::selectLanguage)

        DemoSection(demoMode = demoMode, onToggle = { enabled ->
            scope.launch { settingsStore.setDemoMode(enabled) }
        })

        TrinoButton(
            text = stringResource(R.string.settings_credits),
            onClick = onCreditsClick,
            variant = TrinoButtonVariant.SECONDARY,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LanguageSection(
    localeTag: String?,
    onSelect: (String?) -> Unit,
) {
    SettingsSection(titleRes = R.string.settings_language) {
        Row(horizontalArrangement = Arrangement.spacedBy(TrinoSpacing.xs)) {
            LanguageOption.entries.forEach { option ->
                TrinoChip(
                    label = stringResource(option.labelRes),
                    selected = localeTag == option.tag,
                    onClick = { onSelect(option.tag) },
                )
            }
        }
    }
}

@Composable
private fun DemoSection(
    demoMode: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val colors = trinoColors
    SettingsSection(titleRes = R.string.settings_demo_mode) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_demo_mode),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.paper,
                )
                Text(
                    text = stringResource(R.string.demo_mode_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.mist,
                )
            }
            Switch(
                checked = demoMode,
                onCheckedChange = onToggle,
                colors =
                    SwitchDefaults.colors(
                        checkedTrackColor = colors.leaf,
                        checkedThumbColor = colors.onLeaf,
                        uncheckedTrackColor = colors.nightLine,
                        uncheckedThumbColor = colors.mist,
                        uncheckedBorderColor = colors.mist,
                    ),
            )
        }
    }
}

@Composable
private fun SettingsSection(
    titleRes: Int,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(TrinoSpacing.xs)) {
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.labelLarge,
            color = trinoColors.mist,
        )
        content()
    }
}

private enum class LanguageOption(
    val tag: String?,
    val labelRes: Int,
) {
    SYSTEM(null, R.string.lang_system),
    ENGLISH("en", R.string.lang_en),
    SPANISH("es", R.string.lang_es),
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
