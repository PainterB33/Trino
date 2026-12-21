package io.github.PainterB33.trino.inference

import android.content.Context
import io.github.PainterB33.trino.core.AlbumSpec
import org.json.JSONObject

/** Parsed contents of `assets/model/model_meta.json`. */
class ModelMeta(
    val albumSpec: AlbumSpec,
    val temperature: Double,
    val tau: Double,
    val modelVersion: String,
    val windowSamples: Int,
) {
    companion object {
        private const val ASSET_PATH = "model/model_meta.json"

        fun load(context: Context): ModelMeta {
            val json =
                context.assets
                    .open(ASSET_PATH)
                    .bufferedReader()
                    .use { it.readText() }
            val root = JSONObject(json)
            val labelsJson = root.getJSONArray("labels")
            val labels = (0 until labelsJson.length()).map { labelsJson.getString(it) }
            val calibration = root.getJSONObject("calibration")
            val audio = root.getJSONObject("audio")
            return ModelMeta(
                albumSpec = AlbumSpec.fromLabels(labels),
                temperature = calibration.getDouble("temperature"),
                tau = calibration.getDouble("threshold_tau"),
                modelVersion = root.getString("model_version"),
                windowSamples = audio.getInt("window_samples"),
            )
        }
    }
}
