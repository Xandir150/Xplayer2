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

    /** A full pair of 9:16 pictures side by side makes a 1.125 frame, which no film is. */
    private val UPRIGHT_PAIR_SIDE_BY_SIDE = 1.06f..1.2f

    /**
     * Two square pictures stacked in full, and two 9:16 ones. A half pair of an upright 18:9 clip
     * has the square frame too, but nobody makes one.
     */
    private val SQUARE_STACK = 0.48f..0.52f
    private const val UPRIGHT_STACK_MAX_ASPECT = 0.32f

    /**
     * Two square pictures side by side make a 2:1 frame, and so does a squeezed pair of a 2:1
     * film. Only the name can tell them apart: see [namesFullPair].
     */
    private val SQUARE_PAIR_SIDE_BY_SIDE = 1.96f..2.04f

    private val FULL_PAIR_NAME = Regex(
        "(?<![a-z0-9])(?:3d[ ._-]*)?(?:" +
            "f[ ._-]*sbs|full[ ._-]*(?:3d[ ._-]*)?(?:sbs|side[ ._-]*by[ ._-]*side)|sbs[ ._-]*full(?![ ._-]*hd)" +
            "|vr[ ._-]*180|180[ ._-]*(?:x[ ._-]*180|vr|sbs|lr|3dh)|(?:sbs|lr)[ ._-]*180" +
            ")(?![a-z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val HALF_PAIR_NAME = Regex("(?<![a-z0-9])(?:3d[ ._-]*)?(?:h|half)[ ._-]*(?:sbs|side)", RegexOption.IGNORE_CASE)

    /** Whether the name says that each eye has a whole picture, not a squeezed one. */
    fun namesFullPair(name: String?): Boolean {
        // A document's name can come with its folder.
        val own = name?.substringAfterLast('/') ?: return false
        return FULL_PAIR_NAME.containsMatchIn(own) && !HALF_PAIR_NAME.containsMatchIn(own)
    }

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
     * Square and upright pictures are known by frames that no squeezed pair has; [namedFull] is
     * what the name says, see [namesFullPair], for the one frame where the shape is not enough.
     */
    fun eyeAspect(frameAspect: Float, sbs: Boolean, namedFull: Boolean = false): Float {
        val half = if (sbs) frameAspect / 2f else frameAspect * 2f
        val squareOrUpright = if (sbs) frameAspect in UPRIGHT_PAIR_SIDE_BY_SIDE ||
            (namedFull && frameAspect in SQUARE_PAIR_SIDE_BY_SIDE)
        else frameAspect in SQUARE_STACK || (frameAspect > 0f && frameAspect < UPRIGHT_STACK_MAX_ASPECT)
        if (squareOrUpright) return half
        // Two pictures stacked in full make a frame no wider than about 1.2. A wider one holds two
        // squeezed ones, and doubling a 4:3 frame would show it twice as flat as it was made.
        val squeezed = !sbs && frameAspect > OU_FULL_MAX_ASPECT
        return if (!squeezed && half in 1.25f..2.8f) half else frameAspect
    }
}
