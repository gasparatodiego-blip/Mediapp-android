package it.mediapp.android

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal class WebFullscreenHost(private val window: Window) {
    private var overlay: FrameLayout? = null
    private var callback: WebChromeClient.CustomViewCallback? = null
    private var previousBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT

    var active by mutableStateOf(false)
        private set

    fun show(view: View, exit: WebChromeClient.CustomViewCallback) {
        val decor = window.decorView as? ViewGroup
        if (overlay != null || view.parent != null || decor == null) {
            exit.onCustomViewHidden()
            return
        }

        val frame = FrameLayout(decor.context).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        overlay = frame
        callback = exit
        decor.addView(frame, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val insets = WindowCompat.getInsetsController(window, decor)
        previousBarsBehavior = insets.systemBarsBehavior
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        active = true
    }

    fun hide() {
        val frame = overlay ?: return
        val exit = callback
        overlay = null
        callback = null
        active = false
        frame.removeAllViews()
        (frame.parent as? ViewGroup)?.removeView(frame)
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.systemBarsBehavior = previousBarsBehavior
        insets.show(WindowInsetsCompat.Type.systemBars())
        exit?.onCustomViewHidden()
    }
}
