package com.teleteh.xplayer2.player

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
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

    override fun onContentAspectRatioChanged(contentFrame: AspectRatioFrameLayout?, aspectRatio: Float) {
        // A new track or a surface rebind can update Media3's aspect after a manual selection.
        // Remember the latest native ratio (including pixel aspect) for switching back to Auto.
        sourceAspect = aspectRatio
        super.onContentAspectRatioChanged(contentFrame, getTargetAspectRatio(pictureMode, aspectRatio))
    }
}
