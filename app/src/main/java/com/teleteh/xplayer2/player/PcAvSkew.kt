package com.teleteh.xplayer2.player

/**
 * How far the sound of a PC's desktop is behind its picture, in milliseconds; negative when it is
 * ahead. Both carry the PC's clock.
 *
 * Measured at the moment a picture is shown, and kept until the next one. A desktop that stands still
 * sends a picture only now and then: compared later, the last one looks older with every moment, and
 * a stream in step was shown as half a second off.
 */
internal class PcAvSkew {
    @Volatile var ms: Long? = null
        private set

    /** A picture is on the screen. [soundPtsUs] is what is heard now, null or 0 without sound. */
    fun onPicture(picturePtsUs: Long, soundPtsUs: Long?) {
        ms = if (picturePtsUs > 0L && soundPtsUs != null && soundPtsUs > 0L) {
            (picturePtsUs - soundPtsUs) / 1000L
        } else null
    }

    fun reset() {
        ms = null
    }
}
