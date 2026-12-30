@file:androidx.annotation.OptIn(UnstableApi::class)

package com.teleteh.xplayer2.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.ForwardingTrackSelection
import androidx.media3.exoplayer.trackselection.MappingTrackSelector
import com.teleteh.xplayer2.util.AutoQuality

/**
 * The player's usual choice of tracks, with the video sizes the player may change between held to
 * those of [RenditionRule]. The narrowing is made as the choice is made, so the first load already
 * keeps to it. A choice by hand (a track override) is not touched.
 */
class RenditionTrackSelector(context: Context, onVideoReset: () -> Unit = {}) :
    DefaultTrackSelector(context, videoResets(onVideoReset)) {

    /** Written on the main thread, read where the player chooses tracks. */
    @Volatile
    private var output: VideoOutput? = null

    /** Where the picture goes now. Chooses again only when that has changed. */
    fun show(newOutput: VideoOutput) {
        if (newOutput == output) return
        output = newOutput
        invalidate(null)
    }

    override fun selectVideoTrack(
        mappedTrackInfo: MappingTrackSelector.MappedTrackInfo,
        rendererFormatSupports: Array<Array<IntArray>>,
        mixedMimeTypeSupports: IntArray,
        params: DefaultTrackSelector.Parameters,
        selectedAudioLanguage: String?
    ): android.util.Pair<ExoTrackSelection.Definition, Int>? {
        val chosen = super.selectVideoTrack(
            mappedTrackInfo, rendererFormatSupports, mixedMimeTypeSupports, params, selectedAudioLanguage
        ) ?: return null
        val definition = chosen.first
        // One track is a single quality, a file or a pick: there is nothing to narrow.
        if (definition.tracks.size < 2) return chosen
        val renditions = definition.tracks.map { index ->
            val format = definition.group.getFormat(index)
            RenditionRule.Rendition(
                width = format.width,
                height = format.height,
                pixelRatio = format.pixelWidthHeightRatio,
                hdr = ColorInfo.isTransferHdr(format.colorInfo) || AutoQuality.isHdrCodec(format.codecs)
            )
        }
        val kept = RenditionRule.keep(renditions, output)
        if (kept.size == definition.tracks.size) return chosen
        val tracks = IntArray(kept.size) { definition.tracks[kept[it]] }
        return android.util.Pair.create(
            ExoTrackSelection.Definition(definition.group, tracks, definition.type), chosen.second
        )
    }
}

/**
 * ExoPlayerImplInternal.resetRendererPosition notifies the selections on the playback thread,
 * before the renderer can release another frame. This covers the time bar and MediaSession too.
 * Keep Media3's default fixed/adaptive selections and forward their own reset as usual.
 */
private fun videoResets(reset: () -> Unit): ExoTrackSelection.Factory {
    val factory = AdaptiveTrackSelection.Factory()
    return ExoTrackSelection.Factory { definitions, bandwidth, period, timeline ->
        val selections = factory.createTrackSelections(definitions, bandwidth, period, timeline)
        for (i in selections.indices) {
            val selection = selections[i] ?: continue
            if (selection.trackGroup.type == C.TRACK_TYPE_VIDEO) {
                selections[i] = VideoSelection(selection, reset)
            }
        }
        selections
    }
}

internal class VideoSelection(
    selection: ExoTrackSelection,
    private val reset: () -> Unit,
) : ForwardingTrackSelection(selection) {
    override fun onDiscontinuity() {
        super.onDiscontinuity()
        reset()
    }
}
