package com.teleteh.xplayer2.player

import android.app.Dialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.util.UnstableApi
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.Sbs3dDialog

/** One window per interactive screen. The player owns the failure across pause and remote handoff. */
@UnstableApi
internal class PlaybackFailureDialog(private val host: AppCompatActivity) {
    private var dialog: Dialog? = null
    private var active = false

    fun resume(player: PlayerActivity?) {
        active = true
        update(player)
    }

    fun pause() {
        active = false
        dismiss()
    }

    private fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    fun update(player: PlayerActivity?) {
        dismiss()
        val failure = player?.playbackFailure ?: return
        if (!active || host.isFinishing || host.isDestroyed) return
        val action = if (failure.reselect) R.string.playback_choose_file else R.string.playback_retry
        dialog = Sbs3dDialog.builder(host)
            .setTitle(R.string.playback_error_title)
            .setMessage(failure.cause.message)
            .setPositiveButton(action) { _, _ -> player.respondToFailure(failure, retry = true) }
            .setNegativeButton(R.string.stop) { _, _ -> player.respondToFailure(failure, retry = false) }
            .show().apply {
                setCanceledOnTouchOutside(false)
                setOnCancelListener { player.respondToFailure(failure, retry = false) }
            }
    }
}

/** A distinct instance for each failure prevents a late click retrying the next film. */
internal class PendingPlaybackFailure(
    val cause: PlaybackFailure,
    val positionMs: Long?,
    val reselect: Boolean,
)
