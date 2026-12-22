package io.github.PainterB33.trino.ui.navigation

/** Top-level destinations of the app, used as NavHost routes. */
object TrinoDestinations {
    const val LISTEN = "listen"
    const val UPLOAD = "upload"
    const val ALBUM = "album"

    /** Species ficha pushed on top of the album tab. */
    const val SPECIES = "album/{code}"

    const val SPECIES_ARG = "code"

    fun speciesRoute(code: String): String = "album/$code"
}
