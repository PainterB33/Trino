package io.github.PainterB33.trino.ui.album

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Decoded species photos live in a small memory cache: the album grid
 * shows every species at once, and photos are tiny WebP assets, so a
 * bounded bitmap cache is enough (no image-loading dependency needed).
 */
private val photoCache =
    object : LruCache<String, Bitmap>(PHOTO_CACHE_BYTES) {
        override fun sizeOf(
            key: String,
            value: Bitmap,
        ): Int = value.byteCount
    }

private const val PHOTO_CACHE_BYTES = 24 * 1024 * 1024
private const val ASSET_ROOT = "species/"

/**
 * Loads `species/{file}` from assets as an [ImageBitmap], or null when
 * the file is missing. [sampleSize] > 1 decodes smaller (silhouettes).
 * Results are cached by asset path.
 */
suspend fun loadSpeciesPhoto(
    context: Context,
    file: String?,
    sampleSize: Int = 1,
): ImageBitmap? {
    val bitmap = file?.let { loadBitmap(context, it, sampleSize) }
    return bitmap?.asImageBitmap()
}

private suspend fun loadBitmap(
    context: Context,
    file: String,
    sampleSize: Int,
): Bitmap? {
    val key = "$file@$sampleSize"
    return photoCache.get(key) ?: decodeAndCache(context, file, key, sampleSize)
}

private suspend fun decodeAndCache(
    context: Context,
    file: String,
    key: String,
    sampleSize: Int,
): Bitmap? {
    val decoded =
        withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open(ASSET_ROOT + file).use { stream ->
                    val options =
                        BitmapFactory.Options().apply {
                            inSampleSize = sampleSize
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                    BitmapFactory.decodeStream(stream, null, options)
                }
            }.getOrNull()
        } ?: return null
    photoCache.put(key, decoded)
    return decoded
}

/** [loadSpeciesPhoto] as Compose state: null while decoding. */
@Composable
fun rememberSpeciesPhoto(
    file: String?,
    sampleSize: Int = 1,
): ImageBitmap? {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(initialValue = null, file, sampleSize) {
        value = loadSpeciesPhoto(context, file, sampleSize)
    }.value
}
