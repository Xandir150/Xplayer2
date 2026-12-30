package com.teleteh.xplayer2.player

import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerControlView
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R

/** Fit the SurfaceView without resizing the controls, changing decoders or enabling GL. */
@UnstableApi
class VideoPlayerView(context: Context, attrs: AttributeSet?) : PlayerView(context, attrs) {
    private var sourceAspect = 0f

    var pictureMode = 0
        set(value) {
            field = value
            val frame = findViewById<AspectRatioFrameLayout>(R.id.exo_content_frame)
            frame?.setAspectRatio(getTargetAspectRatio(value, sourceAspect))
        }

    /** Whether controls, subtitles, a cover or a message lie over the picture right now. */
    fun showsAnything(): Boolean =
        overlays.any { it.visibility == VISIBLE } || player?.currentCues?.cues?.isNotEmpty() == true

    private val overlays: List<View> by lazy {
        listOf(R.id.exo_controller, R.id.exo_buffering, R.id.exo_error_message, R.id.exo_artwork, R.id.exo_image)
            .mapNotNull { findViewById(it) }
    }

    private val controls: PlayerControlView? = findViewById(R.id.exo_controller)
    private var fingerDown = false

    private val leavePausedPicture = object : Runnable {
        override fun run() {
            if (!isPaused() || controls?.isVisible != true) return
            val screenReader = context.getSystemService(AccessibilityManager::class.java)
                ?.isTouchExplorationEnabled == true
            if (PausedControls.mustStay(controllerShowTimeoutMs, screenReader)) {
                // Pinned for now: look again, for nothing tells when the pin goes.
                postDelayed(this, PausedControls.TIMEOUT_MS.toLong())
            } else {
                hideController()
            }
        }
    }

    private val playWatch = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = countDownIfPaused()
        override fun onPlaybackStateChanged(playbackState: Int) = countDownIfPaused()
    }

    init {
        controls?.addVisibilityListener { countDownIfPaused() }
    }

    override fun setPlayer(player: Player?) {
        this.player?.removeListener(playWatch)
        super.setPlayer(player)
        player?.addListener(playWatch)
        countDownIfPaused()
    }

    /** Also when they are up already: whatever asked for them again wants its full time. */
    override fun showController() {
        super.showController()
        countDownIfPaused()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            // A finger on the seek bar holds the controls, however long it takes.
            MotionEvent.ACTION_DOWN -> fingerDown = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> fingerDown = false
            else -> return handled
        }
        countDownIfPaused()
        return handled
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handled = super.dispatchKeyEvent(event)
        countDownIfPaused()
        return handled
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(leavePausedPicture)
        fingerDown = false
        super.onDetachedFromWindow()
    }

    private fun isPaused(): Boolean =
        player?.let { PausedControls.held(it.playWhenReady, it.playbackState) } == true

    private fun countDownIfPaused() {
        removeCallbacks(leavePausedPicture)
        if (!fingerDown && isPaused()) postDelayed(leavePausedPicture, PausedControls.TIMEOUT_MS.toLong())
    }

    override fun onContentAspectRatioChanged(contentFrame: AspectRatioFrameLayout?, aspectRatio: Float) {
        // A new track or a surface rebind can update Media3's aspect after a manual selection.
        // Remember the latest native ratio (including pixel aspect) for switching back to Auto.
        sourceAspect = aspectRatio
        super.onContentAspectRatioChanged(contentFrame, getTargetAspectRatio(pictureMode, aspectRatio))
    }
}
