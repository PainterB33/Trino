package io.github.PainterB33.trino.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/** App-level preferences persisted with Preferences DataStore. */
@Singleton
class SettingsStore
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        val demoMode: Flow<Boolean> =
            context.settingsDataStore.data.map { it[Keys.DEMO_MODE] ?: false }

        suspend fun setDemoMode(enabled: Boolean) {
            context.settingsDataStore.edit { it[Keys.DEMO_MODE] = enabled }
        }

        private object Keys {
            val DEMO_MODE = booleanPreferencesKey("demo_mode")
        }
    }
