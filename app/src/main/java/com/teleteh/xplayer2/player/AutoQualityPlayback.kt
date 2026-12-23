package com.teleteh.xplayer2.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.teleteh.xplayer2.util.AutoQuality
import com.teleteh.xplayer2.util.VideoStreamExtractor

/** The player's side of "Auto", see [AutoQuality]. */

/** One for the process: the next film starts at the speed the last one measured. */
@androidx.annotation.OptIn(UnstableApi::class)
private var autoMeter: DefaultBandwidthMeter? = null

@androidx.annotation.OptIn(UnstableApi::class)
fun autoBandwidthMeter(context: Context): DefaultBandwidthMeter =
    autoMeter ?: DefaultBandwidthMeter.Builder(context.applicationContext)
        .setInitialBitrateEstimate(AutoQuality.START_BITRATE)
        .build()
        .also { autoMeter = it }

/** The playlist's address does not always say what it is. */
fun MediaItem.Builder.setVariant(variant: VideoStreamExtractor.StreamVariant?): MediaItem.Builder =
    if (variant?.adaptive == true) setMimeType(MimeTypes.APPLICATION_M3U8) else this

/**
 * YouTube lists the HDR and the SDR picture of a film under one codec, and the player would change
 * between them as the speed changes. Keeps it to SDR, see [AutoQuality.sdrOnly].
 */
@androidx.annotation.OptIn(UnstableApi::class)
fun Player.keepSdrRenditions(tracks: Tracks) {
    for (group in tracks.groups) {
        if (group.type != C.TRACK_TYPE_VIDEO || group.length < 2) continue
        val formats = (0 until group.length).map { group.getTrackFormat(it) }
        // One codec only: what is chosen here is not checked again for going together.
        val playing = formats.indices.firstOrNull { group.isTrackSelected(it) } ?: continue
        val codec = formats[playing].sampleMimeType
        val keep = AutoQuality.sdrOnly(
            hdr = formats.map { ColorInfo.isTransferHdr(it.colorInfo) || AutoQuality.isHdrCodec(it.codecs) },
            usable = formats.mapIndexed { i, format ->
                group.isTrackSupported(i) && format.sampleMimeType == codec &&
                    (format.frameRate == Format.NO_VALUE.toFloat() || format.frameRate >= AutoQuality.MIN_FRAME_RATE)
            },
            heights = formats.map { it.height }
        ) ?: continue
        val override = TrackSelectionOverride(group.mediaTrackGroup, keep)
        if (trackSelectionParameters.overrides[group.mediaTrackGroup] == override) continue
        trackSelectionParameters = trackSelectionParameters.buildUpon().setOverrideForType(override).build()
    }
}
