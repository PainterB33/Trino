package io.github.PainterB33.trino.ui.album.detail

import android.content.Context
import android.media.MediaPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Plays the bundled sample song straight from assets — fully offline.
 * One instance per detail screen; call [release] when it leaves
 * composition. Errors collapse to [State.IDLE] so the UI never wedges.
 */
class SamplePlayer(
    private val context: Context,
) {
    enum class State {
        IDLE,
        PLAYING,
        PAUSED,
    }

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var cacheFile: File? = null
    private var assetPath: String? = null

    /** Toggles playback of [file] (path relative to `assets/species/`). */
    fun toggle(file: String?) {
        when (_state.value) {
            State.PLAYING -> pause()
            State.PAUSED -> resume()
            State.IDLE -> play(file)
        }
    }

    private fun play(file: String?) {
        if (file == null) return
        when {
            player == null || assetPath != file -> start(file)
            // Same track after completion: replay from the beginning.
            _state.value == State.IDLE -> restart()
            else -> resume()
        }
    }

    private fun restart() {
        runCatching {
            player?.seekTo(0)
            player?.start()
        }
        _state.value = State.PLAYING
    }

    private fun start(file: String) {
        releasePlayer()
        // assets.openFd() fails on aapt-compressed files, so the sample is
        // staged into the cache and played from its real path.
        val staged =
            runCatching { stageToCache(file) }.getOrNull()
                ?: return
        cacheFile = staged
        assetPath = file
        player =
            runCatching {
                MediaPlayer().apply {
                    setDataSource(staged.absolutePath)
                    setOnPreparedListener {
                        start()
                        _state.value = State.PLAYING
                    }
                    setOnCompletionListener { _state.value = State.IDLE }
                    setOnErrorListener { _, _, _ ->
                        _state.value = State.IDLE
                        true
                    }
                    prepareAsync()
                }
            }.getOrNull()
        if (player == null) {
            releasePlayer()
            _state.value = State.IDLE
        }
    }

    private fun stageToCache(file: String): File {
        val out = File(context.cacheDir, "sample_${file.replace('/', '_')}")
        context.assets.open("species/$file").use { input ->
            out.outputStream().use { input.copyTo(it) }
        }
        return out
    }

    private fun resume() {
        runCatching { player?.start() }
        _state.value = State.PLAYING
    }

    private fun pause() {
        runCatching { player?.pause() }
        _state.value = State.PAUSED
    }

    fun release() {
        releasePlayer()
        _state.value = State.IDLE
    }

    private fun releasePlayer() {
        player?.release()
        player = null
        cacheFile = null
        assetPath = null
    }
}
