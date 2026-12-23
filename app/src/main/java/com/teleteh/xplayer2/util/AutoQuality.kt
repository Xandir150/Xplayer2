package com.teleteh.xplayer2.util

import com.teleteh.xplayer2.util.VideoStreamExtractor.StreamVariant

/**
 * Film streams that hold several qualities (HLS and DASH): the player starts at a middle one and
 * follows the speed of the link. Where a source also has fixed qualities (VK, OK, Yandex Disk) the
 * adaptive one is listed as "Auto" and needs a way back to them when it does not play.
 */
object AutoQuality {
    const val LABEL = "Auto"

    /**
     * The speed assumed before any has been measured. The player spends 70 % of it, which is the
     * 480p of VK (0.8 to 2 Mbit/s) or a cheap 720p.
     */
    const val START_BITRATE = 2_900_000L

    /** Below this a rendition is a slideshow (YouTube has a 720p one at 1 frame a second). */
    const val MIN_FRAME_RATE = 10

    /** Media3's `ERROR_CODE_IO_NETWORK_CONNECTION_FAILED` and `..._TIMEOUT`. */
    private val NO_CONNECTION = 2001..2002

    /** Media3's parsing (3000) and decoding (4000) errors. */
    private val CANNOT_PLAY = 3000..4999

    fun withAuto(fixed: List<StreamVariant>, playlistUrl: String?): List<StreamVariant> =
        if (playlistUrl == null || !playlistUrl.startsWith("http")) fixed
        else listOf(StreamVariant(LABEL, playlistUrl)) + fixed

    /** The quality a film opens with: the first, or a fixed one after Auto failed for this film. */
    fun startIndex(variants: List<StreamVariant>, autoFailed: Boolean): Int =
        if (!autoFailed) 0 else variants.indexOfFirst { !it.adaptive }.coerceAtLeast(0)

    /**
     * The fixed quality to go to after an error of the one at [current], or null to show the error.
     * [opened] says whether that one has played: then only a film the player cannot read or decode
     * is its fault. Without a connection the fixed quality would fail too.
     */
    fun fallbackIndex(variants: List<StreamVariant>, current: Int, opened: Boolean, errorCode: Int): Int? {
        if (variants.getOrNull(current)?.adaptive != true) return null
        if (errorCode in NO_CONNECTION || (opened && errorCode !in CANNOT_PLAY)) return null
        return variants.indexOfFirst { !it.adaptive }.takeIf { it >= 0 }
    }

    /**
     * Whether `CODECS` of a stream speaks of 10 bit, which HDR comes in: VP9 profiles 2 and 3, HEVC
     * Main 10, AV1 at 10 bit. An HLS list says nothing else about it that Media3 keeps.
     */
    fun isHdrCodec(codecs: String?): Boolean = codecs != null && HDR_CODECS.containsMatchIn(codecs)

    private val HDR_CODECS = Regex("""vp09\.0[23]\.|(hvc1|hev1)\.2\.|av01\.\d\.\d\d[MH]\.1[02]""")

    /**
     * For a list that holds HDR and SDR ([hdr]) under one codec: the SDR ones that can play
     * ([usable]), so that the picture does not change its colours with its size. Null when there is
     * nothing to leave out, or the SDR ones stop below the [heights] of the others: then they are
     * not the same film a second time.
     */
    fun sdrOnly(hdr: List<Boolean>, usable: List<Boolean>, heights: List<Int>): List<Int>? {
        if (hdr.none { it }) return null
        val sdr = hdr.indices.filter { !hdr[it] && usable[it] }
        val tallest = hdr.indices.filter { hdr[it] && usable[it] }.maxOfOrNull { heights[it] } ?: return null
        return sdr.takeIf { list -> list.any { heights[it] >= tallest } }
    }
}
