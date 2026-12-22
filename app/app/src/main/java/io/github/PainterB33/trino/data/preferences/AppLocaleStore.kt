package io.github.PainterB33.trino.data.preferences

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList

/**
 * Per-app language override. On API 33+ the framework
 * [LocaleManager] stores the choice (and the system per-app language
 * page sees it); below that a SharedPreferences tag is applied in
 * [MainActivity.attachBaseContext]. This store must not depend on
 * Hilt — it is read before injection is available.
 */
object AppLocaleStore {
    private const val PREFS_NAME = "app_locale"
    private const val KEY_TAG = "tag"

    /** BCP-47 tag ("en", "es") or null when the system language applies. */
    fun get(context: Context): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            systemLocales(context).firstTagOrNull()
        } else {
            context
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_TAG, null)
                .takeIf { !it.isNullOrEmpty() }
        }

    /** Applies [tag] (null/empty = system default). Caller recreates the UI. */
    fun set(
        context: Context,
        tag: String?,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context
                .getSystemService(LocaleManager::class.java)
                ?.applicationLocales = LocaleList.forLanguageTags(tag.orEmpty())
        } else {
            context
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .apply {
                    if (tag.isNullOrEmpty()) remove(KEY_TAG) else putString(KEY_TAG, tag)
                }.apply()
        }
    }

    private fun systemLocales(context: Context): LocaleList =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales
                ?: LocaleList.getEmptyLocaleList()
        } else {
            LocaleList.getEmptyLocaleList()
        }

    private fun LocaleList.firstTagOrNull(): String? = if (isEmpty) null else this[0]?.toLanguageTag()
}
