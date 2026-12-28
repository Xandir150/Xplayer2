package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.data.glasses.GlassesController.Brand
import com.teleteh.xplayer2.data.glasses.GlassesProtocol

/**
 * Tells glasses that change between 2D and 3D from glasses that are gone.
 *
 * To change the mode, glasses drop their display and bring up another one a second or two later.
 * Taking them off, or pulling the cable, drops the display as well, and then the film has to stop.
 * What differs is the rest of the glasses:
 *
 *  - **cable out**: the USB device is gone too;
 *  - **mode change**: the USB device stays (XREAL Air 2 Pro: gone for 1.7 to 1.9 s; xbx a01+: 1 to
 *    3 s, both without a USB detach) and the mode it reports is another one;
 *  - **taken off**: the USB device stays, and the mode is the same as before.
 *
 * Whether VITURE, RayNeo and Rokid keep their USB device through a change is not documented, so a
 * detach during a change that this app asked for is not taken for a pulled cable on those.
 */
internal object GlassesModeSwitch {

    /** From the command, or from the loss of the display, to the last moment it may come back. */
    const val LIMIT_MS = 7_000L

    /** The same for glasses that cannot say which mode they are in, so it may be a switch or not. */
    const val UNSURE_LIMIT_MS = 4_000L

    enum class Verdict { WAIT, GONE }

    /**
     * What a missing display means.
     *
     * @param requestedAgoMs since this app sent a mode command, or null when it did not
     * @param lostAgoMs since the display went away
     * @param usbAttached the glasses are on the USB bus now
     * @param modeBefore the mode they were known to be in, or null
     * @param modeNow the mode they report now, or null when they do not answer
     */
    fun judge(
        brand: Brand?,
        requestedAgoMs: Long?,
        lostAgoMs: Long,
        usbAttached: Boolean,
        modeBefore: Int?,
        modeNow: Int?,
    ): Verdict {
        val requested = requestedAgoMs != null && requestedAgoMs < LIMIT_MS
        val limit = when {
            requested -> if (usbAttached || brand != Brand.XREAL) LIMIT_MS else 0L
            !usbAttached -> 0L
            modeBefore == null || modeNow == null -> UNSURE_LIMIT_MS
            modeBefore != modeNow -> LIMIT_MS
            else -> 0L
        }
        val ago = if (requested) requestedAgoMs!! else lostAgoMs
        return if (ago < limit) Verdict.WAIT else Verdict.GONE
    }

    /**
     * The modes for a picture that needs both eyes, or one, out of those the picker offers for these
     * glasses ([offered]), the highest refresh rate first. Not every model has every mode, so when
     * one is not taken the next is tried.
     */
    fun modesFor(stereo: Boolean, offered: List<Int>): List<Int> =
        offered.filter { GlassesProtocol.is3DMode(it) == stereo }.sortedByDescending(GlassesProtocol::refreshRate)

    /**
     * The mode that shows the same as [mode], 2D or 3D, at [rate] Hz. Null when the glasses are in it,
     * or do not have it.
     */
    fun sameAtRate(mode: Int, rate: Int, offered: List<Int>): Int? = modesFor(GlassesProtocol.is3DMode(mode), offered)
        .firstOrNull { GlassesProtocol.refreshRate(it) == rate }
        ?.takeIf { mode in offered && it != mode }

    /** Whether the rate is a choice on these glasses. Most only have a switch between 2D and 3D. */
    fun hasRates(offered: List<Int>): Boolean = modesFor(stereo = false, offered).size > 1

    /**
     * Whether a screen of this size is what a phone falls back to when it cannot send the picture that
     * glasses ask for in 3D: 640 x 480 on some Samsung phones. The glasses stay black then.
     */
    fun isFallbackPicture(widthPx: Int, heightPx: Int): Boolean = widthPx > 0 && heightPx in 1 until 1080
}
