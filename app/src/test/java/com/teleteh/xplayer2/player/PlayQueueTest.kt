package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayQueueTest {
    @Test
    fun `it knows what stands around the open film`() {
        val first = PlayQueue.around(listOf("a", "b", "c"), "a", { it }) { _, _ -> null }!!
        assertFalse(first.hasPrevious)
        assertTrue(first.hasNext)
        assertNull(first.moved(-1))
        val last = first.moved(1)!!.moved(1)!!
        assertEquals(2, last.at)
        assertTrue(last.hasPrevious)
        assertFalse(last.hasNext)
        assertNull(last.moved(1))
    }

    @Test
    fun `one film alone or a stranger makes no queue`() {
        assertNull(PlayQueue.around(listOf("a"), "a", { it }) { _, _ -> null })
        assertNull(PlayQueue.around(listOf("a", "b"), "z", { it }) { _, _ -> null })
    }

    @Test
    fun `the parts of a series differ by a number`() {
        assertTrue(PlayQueue.sameSeries("Show E2.mp4", "Show E10.mp4"))
        assertTrue(PlayQueue.sameSeries("Show S01E01 - Pilot.mkv", "show.s01e02.The.Cat.1080p.mkv"))
        assertTrue(PlayQueue.sameSeries("Show S01E10", "Show S02E01"))
        assertTrue(PlayQueue.sameSeries("Фильм, часть 1", "Фильм, часть 2"))
        assertTrue(PlayQueue.sameSeries("第1話.mkv", "第2話.mkv"))
        assertTrue(PlayQueue.sameSeries("01 - Intro.mp4", "02 - Setup.mp4"))
    }

    @Test
    fun `other films beside one another are no series`() {
        assertFalse(PlayQueue.sameSeries("Alien.mkv", "Aliens.mkv"))
        assertFalse(PlayQueue.sameSeries("Heat (1995).mkv", "Up (2009).mkv"))
        assertFalse(PlayQueue.sameSeries("12 Monkeys.mkv", "300.mkv"))
        assertFalse(PlayQueue.sameSeries("3D Ocean.mp4", "3D Space.mp4"))
        assertFalse(PlayQueue.sameSeries("Film.mp4", "Film 2.mp4"))
        assertFalse(PlayQueue.sameSeries("Film.mp4", "Film.mkv"))
    }

    @Test
    fun `the queue says whether a neighbour belongs to the series`() {
        val queue = PlayQueue.around(listOf("Ep 1", "Ep 2", "Trailer"), "Ep 2", { it }) { _, _ -> null }!!
        assertTrue(queue.sameSeries(-1))
        assertFalse(queue.sameSeries(1))
        assertFalse(queue.sameSeries(5))
    }
}
