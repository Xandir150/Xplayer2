package com.teleteh.xplayer2.data.glasses

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XrealHostTest {

    @Test
    fun aBeamIsAnXrealHostByEitherName() {
        assertTrue(isXrealHost("XREAL", "XREAL"))
        assertTrue(isXrealHost("Xreal", null))
        assertTrue(isXrealHost(null, "xreal"))
    }

    @Test
    fun aPhoneWithGlassesOverUsbIsNot() {
        assertFalse(isXrealHost("samsung", "samsung"))
        assertFalse(isXrealHost(null, null))
    }
}
