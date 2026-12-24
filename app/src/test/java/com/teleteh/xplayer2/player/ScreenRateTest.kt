package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenRateTest {
    private val s23 = listOf(120.00001f, 96.00001f, 60.000004f, 48.000004f, 30.000002f, 24.000002f, 10f)

    @Test
    fun `a cinema film gets twice its rate, not its own, which is too slow for the remote`() {
        assertEquals(48f, ScreenRate.forFilm(24f, s23), 0.01f)
        assertEquals(48f, ScreenRate.forFilm(23.976f, s23), 0.01f)
    }

    @Test
    fun `others get what shows each of their frames equally long`() {
        assertEquals(60f, ScreenRate.forFilm(29.97f, s23), 0.01f)
        assertEquals(60f, ScreenRate.forFilm(59.94f, s23), 0.01f)
        assertEquals(120f, ScreenRate.forFilm(24f, listOf(60f, 90f, 120f)), 0.01f)
    }

    @Test
    fun `nothing is asked for when no rate fits or the film's is not known`() {
        assertEquals(0f, ScreenRate.forFilm(25f, s23), 0f)
        assertEquals(0f, ScreenRate.forFilm(24f, listOf(60f)), 0f)
        assertEquals(0f, ScreenRate.forFilm(0f, s23), 0f)
        assertEquals(0f, ScreenRate.forFilm(24f, emptyList()), 0f)
    }

    /** Moments in whole milliseconds, as Matroska stores them. */
    private fun FilmRate.play(fps: Double, frames: Int, from: Long = 0): Long {
        repeat(frames) { add(from + Math.round(it * 1000 / fps) * 1_000) }
        return from + Math.round(frames * 1000 / fps) * 1_000
    }

    @Test
    fun `the film's rate is measured from its moments`() {
        for (fps in listOf(23.976, 24.0, 25.0, 29.97, 59.94)) {
            val rate = FilmRate()
            rate.play(fps, FilmRate.STEPS)
            assertEquals(0f, rate.rate, 0f)
            rate.play(fps, 3 * FilmRate.STEPS, from = 10_000_000)
            assertEquals(fps.toFloat(), rate.rate, 0.05f)
        }
    }

    @Test
    fun `a pause and a jump back keep the known rate`() {
        val rate = FilmRate()
        val end = rate.play(24.0, 200)
        rate.play(24.0, 10, from = end + 5_000_000)
        rate.play(24.0, 10, from = 0)
        assertEquals(24f, rate.rate, 0.05f)
    }

    @Test
    fun `lost frames do not change the known rate`() {
        val rate = FilmRate()
        repeat(2000) {
            if (it % 57 != 0) rate.add(Math.round(it * 1000 / 23.976) * 1_000)
            if (it > 400) assertEquals(23.976f, rate.rate, 0.05f)
        }
    }

    @Test
    fun `another steady rate replaces it, an unsteady one does not`() {
        val rate = FilmRate()
        var at = rate.play(24.0, 200)
        for (fps in listOf(30.0, 24.0, 30.0, 24.0, 30.0)) at = rate.play(fps, FilmRate.STEPS, at)
        assertEquals(24f, rate.rate, 0.05f)
        rate.play(30.0, 200, at)
        assertEquals(30f, rate.rate, 0.05f)
    }

    @Test
    fun `a film without a steady rate has none`() {
        val rate = FilmRate()
        var at = 0L
        for (fps in listOf(24.0, 30.0, 24.0, 30.0)) at = rate.play(fps, FilmRate.STEPS, at)
        assertEquals(0f, rate.rate, 0f)
    }
}
