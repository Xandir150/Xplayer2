package com.teleteh.xplayer2.ui.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypingTest {

    private val aosp = "com.android.inputmethod.latin/.LatinIME"

    @Test
    fun theAndroidSourcesKeyboardWithoutATouchScreenCannotBeUsed() {
        assertTrue(Typing.systemKeyboardIgnoresKeys(false, aosp))
    }

    @Test
    fun aFingerWorksItFine() {
        assertFalse(Typing.systemKeyboardIgnoresKeys(true, aosp))
    }

    @Test
    fun otherKeyboardsAreLeftInCharge() {
        assertFalse(Typing.systemKeyboardIgnoresKeys(false, "com.google.android.inputmethod.latin/.LatinIME"))
        assertFalse(Typing.systemKeyboardIgnoresKeys(false, "com.google.android.leanback.ime/.LeanbackImeService"))
        assertFalse(Typing.systemKeyboardIgnoresKeys(false, null))
    }
}
