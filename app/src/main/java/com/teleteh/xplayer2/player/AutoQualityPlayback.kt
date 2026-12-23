@file:androidx.annotation.OptIn(UnstableApi::class)

package com.teleteh.xplayer2.player

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.teleteh.xplayer2.util.AutoQuality
import com.teleteh.xplayer2.util.VideoStreamExtractor

/** The player's side of "Auto", see [AutoQuality]. */

/** One for the process: the next film starts at the speed the last one measured. */
private var autoMeter: DefaultBandwidthMeter? = null

fun autoBandwidthMeter(context: Context): DefaultBandwidthMeter =
    autoMeter ?: DefaultBandwidthMeter.Builder(context.applicationContext)
        .setInitialBitrateEstimate(AutoQuality.START_BITRATE)
        .build()
        .also { autoMeter = it }

/** The playlist's address does not always say what it is. */
fun MediaItem.Builder.setVariant(variant: VideoStreamExtractor.StreamVariant?): MediaItem.Builder =
    if (variant?.adaptive == true) setMimeType(MimeTypes.APPLICATION_M3U8) else this
