package com.teleteh.xplayer2.ui.fold

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.window.layout.FoldingFeature

/** Adapts only the Activity's local video. Never attach this to an external Presentation. */
@UnstableApi
class FoldPlayerLayout(
    private val activity: ComponentActivity,
    private val root: View,
    private val playerView: PlayerView,
    private val glView: View?,
    private val enabled: () -> Boolean,
    private val onFold: () -> Unit,
) {
    private var fold: FoldingFeature? = null
    private var wasSplit = false
    private val normalTimeout = playerView.controllerShowTimeoutMs
    private val normalHideOnTouch = playerView.controllerHideOnTouch
    private var menuOpen = false
    private var covered = false
    private val content = playerView.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
    // Keep the original aspect-ratio layout centered inside a bounded pane. PlayerView retains
    // its references and all views stay in its subtree, including the custom control overlay.
    private val videoPane = FrameLayout(activity).also { host ->
        val index = playerView.indexOfChild(content)
        val params = content.layoutParams
        playerView.removeView(content)
        playerView.addView(host, index, FrameLayout.LayoutParams(-1, -1))
        host.addView(content, params)
    }
    private val controls = listOfNotNull(
        playerView.findViewById<View>(androidx.media3.ui.R.id.exo_controller),
        playerView.findViewById<View>(androidx.media3.ui.R.id.exo_overlay),
    )
    private val originals = (listOfNotNull(glView, videoPane) + controls).associateWith {
        FrameLayout.LayoutParams(it.layoutParams as FrameLayout.LayoutParams)
    }

    /** Half folded, as on a table. The film has its own half then, and the window must not turn. */
    val halfFolded: Boolean get() = fold?.state == FoldingFeature.State.HALF_OPENED

    fun start() {
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refresh() }
        observeFold(activity) { fold = it; refresh(); onFold() }
    }

    fun refresh() {
        val panes = if (enabled()) root.foldPanes(fold) else null
        if (panes == null) {
            if (!wasSplit) return
            originals.forEach { (view, params) -> view.layoutParams = FrameLayout.LayoutParams(params) }
        } else {
            glView?.placeIn(panes.first)
            videoPane.placeIn(panes.first)
            controls.forEach { it.placeIn(panes.second) }
        }
        if (wasSplit != (panes != null)) {
            wasSplit = panes != null
            updateControllerPolicy()
        }
    }

    fun setMenuOpen(open: Boolean) {
        if (menuOpen == open) return
        menuOpen = open
        updateControllerPolicy()
    }

    /** A list or a question is over the controls: they wait, or its button is gone on return. */
    fun setCovered(isCovered: Boolean) {
        // Controls that were hidden stay hidden: a subtitles key must not bring them up.
        val hold = isCovered && playerView.isControllerFullyVisible
        if (covered == hold) return
        covered = hold
        updateControllerPolicy()
    }

    private fun updateControllerPolicy() {
        val pinned = wasSplit || menuOpen || covered
        playerView.controllerShowTimeoutMs = if (pinned) 0 else normalTimeout
        playerView.controllerHideOnTouch = !pinned && normalHideOnTouch
        playerView.showController()
    }

    private fun View.placeIn(box: FoldGeometry.Box) {
        val params = layoutParams as FrameLayout.LayoutParams
        if (params.width == box.width && params.height == box.height &&
            params.leftMargin == box.left && params.topMargin == box.top &&
            params.gravity == (Gravity.TOP or Gravity.LEFT)) return
        layoutParams = FrameLayout.LayoutParams(box.width, box.height, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = box.left
            topMargin = box.top
        }
    }
}
