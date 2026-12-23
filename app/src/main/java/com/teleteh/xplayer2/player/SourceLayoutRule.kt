package com.teleteh.xplayer2.player

/**
 * Guessing, from its shape alone, whether a video is an ordinary picture or a stereo pair — for
 * files that carry no stereo metadata, which is most of them.
 *
 * The shapes that give a pair away are the ones no ordinary film has: twice as wide as a film
 * (side by side) or a film stacked on itself (over-under, close to square). The trap is a phone
 * held upright: its video is taller than it is wide too, and was being taken for an over-under
 * pair — so the 2D→3D conversion, offered only for ordinary pictures, never appeared for it.
 * Two things tell them apart. A camera stores an upright recording as a landscape frame plus a
 * rotation, and nothing mastered as a stereo film is stored rotated. And an upright phone frame is
 * narrower than any stacked film: 9:16 is 0.56, while the tallest stack in use, two 4:3 pictures,
 * is 0.67.
 */
object SourceLayoutRule {
    const val UNKNOWN = -1
    const val MONO = 0
    const val SBS = 1
    const val OU = 2

    /** At or above this a frame is two films side by side (32:9 is 3.56; a single scope film 2.39). */
    private const val SBS_MIN_ASPECT = 2.6f

    /** At or below this a frame is a film stacked on itself (two 16:9 pictures are 0.89). */
    private const val OU_MAX_ASPECT = 1.05f

    /** Below this it is an upright phone frame, not a stack. */
    private const val OU_MIN_ASPECT = 0.62f
    private const val OU_FULL_MAX_ASPECT = 1.25f

    /**
     * [width] × [height] as displayed (rotation already applied); [rotationDegrees] is the
     * rotation the container asked for, 0 when it asked for none. [watched] says that the picture
     * itself is looked at and corrects a wrong guess. Where nothing does, a shape that an ordinary
     * clip has as well is one, or a square clip would lose its lower half.
     */
    fun guess(width: Int, height: Int, rotationDegrees: Int = 0, watched: Boolean = true): Int {
        if (width <= 0 || height <= 0) return UNKNOWN
        if (rotationDegrees % 180 != 0) return MONO
        val aspect = width.toFloat() / height
        return when {
            !watched && mayBeOrdinary(aspect) -> MONO
            aspect >= SBS_MIN_ASPECT -> SBS
            aspect < OU_MIN_ASPECT -> MONO
            aspect <= OU_MAX_ASPECT -> OU
            else -> MONO
        }
    }

    /** Tall frames that an ordinary clip has as well: 4:5, 3:4, a square. Two 16:9 pictures are 0.89. */
    fun mayBeOrdinary(frameAspect: Float): Boolean = frameAspect in OU_MIN_ASPECT..OU_MAX_ASPECT && frameAspect !in 0.86f..0.92f

    /**
     * Whether a window on the phone itself is too narrow for both pictures side by side. Lying down
     * the pair stays: the phone may be mirrored to glasses, or sit in a headset.
     */
    fun tooNarrowForPair(width: Int, height: Int): Boolean = width < height * 1.5f

    /**
     * The shape one eye should see. Half of the frame has it, unless that gives a shape no film
     * has: then both pictures were squeezed to fit an ordinary frame, and it is the frame's own.
     */
    fun eyeAspect(frameAspect: Float, sbs: Boolean): Float {
        val half = if (sbs) frameAspect / 2f else frameAspect * 2f
        // Two pictures stacked in full make a frame no wider than about 1.2. A wider one holds two
        // squeezed ones, and doubling a 4:3 frame would show it twice as flat as it was made.
        val squeezed = !sbs && frameAspect > OU_FULL_MAX_ASPECT
        return if (!squeezed && half in 1.25f..2.8f) half else frameAspect
    }
}
