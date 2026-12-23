package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.util.AutoQuality

/** How a frame holds the picture: one, or one for each eye side by side or one over the other. */
enum class Packing { MONO, SBS, OU }

/**
 * Where the picture of a film ends up, in pixels of the screen that shows it.
 *
 * [splitForEyes]: each eye gets half of the width. [pixelAspect]: 2 where a pair shares an
 * ordinary 16:9 panel and each pixel is shown twice as wide, else 1. [zoom]: how much larger than
 * the view a pinned screen is, never below 1.
 */
data class VideoOutput(
    val width: Int,
    val height: Int,
    val splitForEyes: Boolean,
    val pixelAspect: Float,
    val packing: Packing,
    val zoom: Float,
    /** See [SourceLayoutRule.namesFullPair]. */
    val namedFull: Boolean = false
)

/**
 * Which sizes of a stream with several qualities are worth loading: a larger picture than the
 * screen can show only costs the network and the memory.
 */
object RenditionRule {
    /** [pixelRatio]: the width of a pixel to its height, as the stream says it. */
    data class Rendition(val width: Int, val height: Int, val pixelRatio: Float = 1f, val hdr: Boolean = false)

    /** 1920 lines of a panel may be 1918 of the film: a twentieth less still counts as enough. */
    private const val ENOUGH = 0.95f

    /**
     * Whether the frame holds every pixel the screen shows of one eye's picture. Both sides are
     * asked, so that a squeezed pair is not held to be enough for its long side alone.
     */
    fun covers(rendition: Rendition, output: VideoOutput): Boolean {
        val width = rendition.width.toFloat()
        val height = rendition.height.toFloat()
        if (width <= 0f || height <= 0f || output.width <= 0 || output.height <= 0) return false
        val ratio = rendition.pixelRatio.takeIf { it > 0f } ?: 1f
        val frameShape = width * ratio / height
        val eyeWidth = if (output.packing == Packing.SBS) width / 2 else width
        val eyeHeight = if (output.packing == Packing.OU) height / 2 else height
        val shape = if (output.packing == Packing.MONO) frameShape
        else SourceLayoutRule.eyeAspect(frameShape, output.packing == Packing.SBS, output.namedFull)
        // The largest rectangle of that shape in one eye's part of the screen, in panel pixels.
        val roomWidth = if (output.splitForEyes) output.width / 2f else output.width.toFloat()
        val roomHeight = output.height.toFloat()
        val panelShape = shape / output.pixelAspect
        val shownWidth = minOf(roomWidth, roomHeight * panelShape)
        val shownHeight = minOf(roomHeight, roomWidth / panelShape)
        val need = ENOUGH * maxOf(output.zoom, 1f)
        return eyeWidth >= shownWidth * need && eyeHeight >= shownHeight * need
    }

    /**
     * The indices of [renditions] to choose among: without the HDR copies where there are SDR ones
     * (see [AutoQuality.sdrOnly]), and up to the smallest size that covers [output]. All sizes stay
     * when none covers it, or the output is not known.
     */
    fun keep(renditions: List<Rendition>, output: VideoOutput?): List<Int> {
        val sdr = AutoQuality.sdrOnly(
            hdr = renditions.map { it.hdr },
            usable = renditions.map { true },
            heights = renditions.map { it.height }
        ) ?: renditions.indices.toList()
        if (output == null) return sdr
        fun area(index: Int) = renditions[index].width.toLong() * renditions[index].height
        val largest = sdr.filter { covers(renditions[it], output) }.minOfOrNull(::area) ?: return sdr
        return sdr.filter { renditions[it].width <= 0 || renditions[it].height <= 0 || area(it) <= largest }
    }
}
