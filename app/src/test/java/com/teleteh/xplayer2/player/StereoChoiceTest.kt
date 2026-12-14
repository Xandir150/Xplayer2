package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StereoChoiceTest {
    @Test fun `only explicit conversion requires depth and every choice is directly selectable`() {
        assertEquals(listOf(StereoChoice.Convert), StereoChoice.entries.filter { it.depth })
        for (choice in StereoChoice.entries) {
            assertEquals(choice, StereoChoice.current(choice.manual, choice.depth))
        }
    }

    @Test fun `after a model failure native modes work for untagged 16 by 9 without depth`() {
        val fallback = StereoChoice.current(StereoChoice.Convert.manual, depth = false)
        assertEquals(StereoChoice.Flat, fallback)
        val shape = SourceLayoutRule.guess(1920, 1080)
        for (choice in listOf(StereoChoice.Sbs, StereoChoice.Ou)) {
            assertFalse(choice.depth)
            val mode = StereoMode.resolve(choice.manual, null, shape, ultrawide = false)
            assertEquals(if (choice == StereoChoice.Sbs) StereoMode.Sbs else StereoMode.Ou, mode)
        }
    }

    @Test fun `auto resumes detection and conversion always starts from an unsplit frame`() {
        assertFalse(StereoChoice.Auto.depth)
        assertTrue(StereoChoice.Convert.depth)
        val shape = SourceLayoutRule.OU
        assertEquals(StereoMode.Ou, StereoMode.resolve(StereoChoice.Auto.manual, null, shape, true))
        assertEquals(StereoMode.Off, StereoMode.resolve(StereoChoice.Convert.manual, null, shape, true))
    }
}
