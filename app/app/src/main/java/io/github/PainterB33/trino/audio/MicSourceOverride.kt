package io.github.PainterB33.trino.audio

import android.media.MediaRecorder

/**
 * Debug-only override for the microphone audio source.
 *
 * When [forcedSource] is null, [AudioCapture] picks UNPROCESSED when the
 * device reports support and VOICE_RECOGNITION otherwise. Debug builds
 * can pin a source to A/B test capture paths (speaker-test protocol);
 * release builds never set it.
 */
object MicSourceOverride {
    @Volatile
    var forcedSource: Int? = null

    val isOverridden: Boolean
        get() = forcedSource != null

    fun forceUnprocessed() {
        forcedSource = MediaRecorder.AudioSource.UNPROCESSED
    }

    fun forceVoiceRecognition() {
        forcedSource = MediaRecorder.AudioSource.VOICE_RECOGNITION
    }

    fun clear() {
        forcedSource = null
    }
}
