package com.teleteh.xplayer2.data

import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalOrderTest {
    private fun sorted(vararg names: String) = names.toList().sortedWith(NaturalOrder)

    @Test
    fun `numbers count by value and case is set aside`() {
        assertEquals(
            listOf("episode 2.mkv", "Episode 10.mkv", "episode 11.mkv"),
            sorted("episode 11.mkv", "Episode 10.mkv", "episode 2.mkv")
        )
        assertEquals(listOf("S1E9", "S1E10", "S2E1"), sorted("S2E1", "S1E10", "S1E9"))
    }

    @Test
    fun `zeros in front do not change the value`() {
        assertEquals(listOf("part 007", "part 7", "part 8"), sorted("part 8", "part 7", "part 007"))
        assertEquals(listOf("a0", "a00", "a1"), sorted("a1", "a00", "a0"))
    }

    @Test
    fun `numbers longer than a long are compared`() {
        assertEquals(
            listOf("f99999999999999999998", "f99999999999999999999"),
            sorted("f99999999999999999999", "f99999999999999999998")
        )
    }
}
