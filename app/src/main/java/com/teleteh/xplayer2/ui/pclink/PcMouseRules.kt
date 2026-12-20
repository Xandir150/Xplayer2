package com.teleteh.xplayer2.ui.pclink

/**
 * The speed of a captured mouse on the PC's desktop, in fixed steps.
 *
 * A captured mouse reports raw counts with no acceleration, and how many counts a hand movement
 * makes depends on the mouse (its DPI) and on the phone. One fixed gain was too slow for some
 * Bluetooth mice: the user had to sweep the mouse across the desk to cross the desktop. The steps
 * are geometric, so each one feels like the same change, and the middle step is the old gain.
 */
object PcMouseSpeed {

    /** Gain per step. [DEFAULT_STEP] is 1.0, the gain before the slider existed. */
    val GAINS = floatArrayOf(0.25f, 0.35f, 0.5f, 0.7f, 1.0f, 1.4f, 2.0f, 2.8f, 4.0f)

    const val DEFAULT_STEP = 4

    val MAX_STEP = GAINS.size - 1

    /** A stored or slider step, kept inside the table. */
    fun clampStep(step: Int): Int = step.coerceIn(0, MAX_STEP)

    fun gainOf(step: Int): Float = GAINS[clampStep(step)]

    /** The figure next to the slider: "×1.0", "×0.35", "×4.0". */
    fun label(step: Int): String {
        val text = String.format(java.util.Locale.ROOT, "%.2f", gainOf(step))
        return "×" + if (text.endsWith("0")) text.dropLast(1) else text
    }
}

/**
 * When the remote must leave the mouse alone because the user is typing.
 *
 * Pointer capture is requested on a focused view. While the PC keyboard is up the hidden text view
 * has focus, and taking capture would pull focus off it and close the keyboard. But the text view
 * keeps focus after the keyboard goes away (the user closes it with the system Back or a swipe, so
 * this screen is not told), and the old rule "text view focused = keep away" then kept the mouse
 * uncaptured for the rest of the session. The keyboard being on screen is the real condition.
 *
 * Until the keyboard has been seen on screen, the rule waits up to [KEYBOARD_OPENING_MS] after the
 * request: a cold keyboard start on a slow phone can take seconds, and the one-second tick must not
 * take focus back before the keyboard opens. Once it was seen, the keyboard must be gone for
 * [KEYBOARD_GONE_MS] (two ticks) before the mouse is taken back: switching keyboards, or a keyboard
 * moving between docked, floating and split, can read "not visible" for one tick while the user
 * types, and taking focus then would close the keyboard.
 *
 * [insetsReliable] is false below API 30. There the IME visibility is only guessed from the bottom
 * inset, and a floating or split keyboard adds none, so "not visible" can be wrong and taking focus
 * would close the keyboard under the user's fingers. There "not visible" is trusted only after the
 * guess was positive once (a docked keyboard): a floating keyboard is never seen, and the old rule
 * (focused = wait) stays for it. The text view also drops its focus itself when Back closes the
 * keyboard (`PcTextInputView.onImeBack`).
 */
object PcCaptureRule {

    const val KEYBOARD_OPENING_MS = 5_000L
    const val KEYBOARD_GONE_MS = 1_500L

    /**
     * @param msSinceImeLastVisible time since a tick last saw the keyboard on screen after the last
     *   request for it; [Long.MAX_VALUE] when it was not seen since then.
     */
    fun yieldsToKeyboard(
        textFocused: Boolean,
        imeVisible: Boolean,
        msSinceImeLastVisible: Long,
        msSinceKeyboardAsked: Long,
        insetsReliable: Boolean
    ): Boolean {
        if (!textFocused) return false
        if (imeVisible) return true
        val seen = msSinceImeLastVisible != Long.MAX_VALUE
        if (seen) return msSinceImeLastVisible < KEYBOARD_GONE_MS
        if (!insetsReliable) return true
        return msSinceKeyboardAsked in 0 until KEYBOARD_OPENING_MS
    }
}
