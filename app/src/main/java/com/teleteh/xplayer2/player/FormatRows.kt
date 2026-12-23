package com.teleteh.xplayer2.player

/**
 * The rows that belong to one format, in one opening of the format sheet. A row that goes moves
 * the buttons of a scrolled sheet, so one that was shown stays and only turns inactive.
 */
internal class FormatRows {

    data class Shown(
        val shift: Boolean, val shiftActive: Boolean,
        val depth: Boolean, val depthActive: Boolean,
    )

    private var shift = false
    private var depth = false

    fun now(overUnder: Boolean, convert: Boolean): Shown {
        shift = shift || overUnder
        depth = depth || convert
        return Shown(shift, overUnder, depth, convert)
    }
}
