package com.teleteh.xplayer2.player

/**
 * How the phone's screen lies while a film plays on it. The app itself is always upright; only a
 * film shown on the phone's own screen may lie down, and only when its picture is wide.
 */
internal enum class FilmOrientation {
    /** As the rest of the app: upright on a phone, and lying on a television box. */
    UPRIGHT,

    /** On its side, either side, even with the phone's own rotation switched off. */
    LYING,

    /**
     * As the phone is held. A pair is one picture on an upright phone and two on a lying one (for a
     * headset or mirrored glasses, see [SourceLayoutRule.tooNarrowForPair]): both have a use.
     */
    AS_HELD,

    /** As the phone is held, unless its owner has switched rotation off. */
    AS_USER;

    companion object {
        /**
         * The PC's desktop. In the glasses it leaves the phone an upright remote. On the phone's own
         * screen it is wide, and glasses may show that screen mirrored: upright it is a thin strip in both.
         */
        fun ofDesktop(onPhone: Boolean): FilmOrientation = if (onPhone) AS_USER else UPRIGHT

        /** From here on a picture is wide; a square, or nearly one, gains nothing from turning. */
        private const val WIDE = 1.2f

        /**
         * [onPhone] is false while the picture is in the glasses or is about to go there (the phone is
         * the remote then), on a device that is no phone, and on a phone half folded on a table. [width] and [height] are the frame's, turned
         * upright. Null means to leave the screen as it is: the size or [stereo]
         * is unknown for a moment whenever the film is loaded anew, for another quality or after an error.
         */
        fun of(
            onPhone: Boolean, soundOnly: Boolean, width: Int, height: Int, stereo: StereoMode?, namedFull: Boolean = false
        ): FilmOrientation? {
            if (!onPhone || soundOnly) return UPRIGHT
            if (width <= 0 || height <= 0 || stereo == null) return null
            val frame = width.toFloat() / height
            val picture = if (stereo == StereoMode.Off) frame
            else SourceLayoutRule.eyeAspect(frame, stereo == StereoMode.Sbs, namedFull)
            return when {
                picture < WIDE -> UPRIGHT
                stereo == StereoMode.Off -> LYING
                else -> AS_HELD
            }
        }
    }
}
