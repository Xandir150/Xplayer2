package com.teleteh.xplayer2.player

/** The size of the picture inside a decoder's buffer, along one side. */
internal object PcVideoSize {
    /** [first] and [last] are the visible lines, both included; without them the [buffer] is the picture. */
    fun of(buffer: Int?, first: Int?, last: Int?): Int {
        val whole = buffer ?: 0
        if (first == null || last == null) return whole
        val visible = last - first + 1
        return if (first >= 0 && visible > 0 && (whole <= 0 || visible <= whole)) visible else whole
    }
}
