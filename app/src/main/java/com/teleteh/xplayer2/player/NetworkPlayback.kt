package com.teleteh.xplayer2.player

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException

/** The buffer of a film from the network, see [NetworkBuffer]. */
@androidx.annotation.OptIn(UnstableApi::class)
fun networkLoadControl(context: Context, uri: Uri): DefaultLoadControl {
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    val bytes = NetworkBuffer.targetBytes(Runtime.getRuntime().maxMemory(), memory.totalMem)
    val resumeMs = NetworkBuffer.resumeMs(uri.scheme, uri.host)
    Log.i(
        "XPlayer2",
        "Network buffer: up to ${NetworkBuffer.AHEAD_MS / 1000} s or ${bytes / (1024 * 1024)} MB, " +
            "goes on after a stop with ${resumeMs / 1000} s"
    )
    return DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            NetworkBuffer.AHEAD_MS, NetworkBuffer.AHEAD_MS, NetworkBuffer.START_MS, resumeMs
        )
        .setTargetBufferBytes(bytes)
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()
}

/**
 * Writes the stops of a film to the log, so that "it stutters" can be told apart: the data did not
 * come in time (a stop with little ahead, load errors), or the device did not show the frames in time
 * (dropped frames, a stop with much ahead). No address and no error message is written.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class StallLog(private val player: Player) : AnalyticsListener {
    private val tracker = StallTracker()

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        val at = eventTime.currentPlaybackPositionMs / 1000
        val ahead = eventTime.totalBufferedDurationMs
        when (state) {
            Player.STATE_BUFFERING ->
                if (tracker.buffering(eventTime.realtimeMs, player.playWhenReady)) {
                    Log.w("XPlayer2", "Film stopped at $at s with $ahead ms ahead")
                }
            Player.STATE_READY -> tracker.ready(eventTime.realtimeMs)?.let {
                Log.w("XPlayer2", "Film goes on after $it ms, $ahead ms ahead")
            }
            else -> tracker.reset()
        }
    }

    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: IOException,
        wasCanceled: Boolean
    ) {
        // The causes too: "socket timed out" is what tells a slow network from a broken file.
        val causes = generateSequence<Throwable>(error) { it.cause }.take(4)
            .joinToString(" < ") { it.javaClass.simpleName }
        Log.w("XPlayer2", "Load error at ${eventTime.currentPlaybackPositionMs / 1000} s: $causes")
    }

    override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
        Log.w("XPlayer2", "Film failed at ${eventTime.currentPlaybackPositionMs / 1000} s: ${error.errorCodeName}")
    }

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int
    ) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) tracker.reset()
    }

    override fun onMediaItemTransition(eventTime: AnalyticsListener.EventTime, mediaItem: MediaItem?, reason: Int) {
        tracker.reset()
    }

    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
        Log.w(
            "XPlayer2",
            "$droppedFrames frames dropped in $elapsedMs ms at ${eventTime.currentPlaybackPositionMs / 1000} s"
        )
    }
}
