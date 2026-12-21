package io.github.PainterB33.trino.ui

import android.view.Window
import android.view.WindowManager

/**
 * Keeps the screen on while listening. There is no background service:
 * the flag lives only while the listen flow is active and is released
 * when it stops or the activity is destroyed.
 */
class KeepScreenOn(
    private val window: Window,
) {
    private var listening = false

    fun setListening(active: Boolean) {
        if (active == listening) return
        listening = active
        if (active) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}
