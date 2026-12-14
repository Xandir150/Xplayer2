package com.teleteh.xplayer2.ui.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerStubTest {
    /** Android TV without DocumentsUI answers OPEN_DOCUMENT with this stub: a toast, then "cancelled". */
    @Test fun `the TV framework stub is not a picker`() {
        assertTrue(isPickerStub("com.android.tv.frameworkpackagestubs"))
    }

    /** A real picker, and an intent nobody resolved (left to the launch itself), both go ahead. */
    @Test fun `a real picker or an unresolved intent is launched`() {
        assertFalse(isPickerStub("com.google.android.documentsui"))
        assertFalse(isPickerStub(null))
    }
}
