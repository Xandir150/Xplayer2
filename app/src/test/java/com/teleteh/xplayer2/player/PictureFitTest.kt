package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Auto never changes a film's proportions, on any screen. A failure here is a broken picture. */
class PictureFitTest {

    private class Screen(val name: String, val panelW: Int, val panelH: Int, val perEye: Boolean) {
        val area = FitRect(0, 0, if (perEye) panelW / 2 else panelW, panelH)
        val pixelAspect = HeadLockMath.eyePixelAspect(perEye, panelW, panelH)
    }

    /** A decoded frame and the shape its picture has to be seen at. */
    private class Film(
        val name: String, val width: Int, val height: Int, val packing: Packing, val shape: Float,
        val namedFull: Boolean = false
    )

    private val screens = listOf(
        Screen("one picture on 1920x1080", 1920, 1080, perEye = false),
        Screen("glasses in 3D, 3840x1080", 3840, 1080, perEye = true),
        Screen("half-width pair on 1920x1080", 1920, 1080, perEye = true),
        Screen("pair on a phone lying down", 2400, 1080, perEye = true),
        Screen("upright phone", 1080, 2340, perEye = false),
    )

    private val films = listOf(
        Film("2.4:1", 1920, 800, Packing.MONO, 2.4f),
        Film("4:3", 1440, 1080, Packing.MONO, 4f / 3),
        Film("vertical", 1080, 1920, Packing.MONO, 9f / 16),
        Film("16:9", 1920, 1080, Packing.MONO, 16f / 9),
        Film("2.4:1, few pixels", 320, 134, Packing.MONO, 320f / 134),
        Film("4:3, few pixels", 160, 120, Packing.MONO, 4f / 3),
        Film("vertical, few pixels", 144, 256, Packing.MONO, 9f / 16),
        Film("half-SBS 16:9", 1920, 1080, Packing.SBS, 16f / 9),
        Film("half-SBS 2.4:1", 1920, 800, Packing.SBS, 2.4f),
        Film("full SBS 16:9", 3840, 1080, Packing.SBS, 16f / 9),
        Film("full SBS 4:3", 2880, 1080, Packing.SBS, 4f / 3),
        Film("half-OU 16:9", 1920, 1080, Packing.OU, 16f / 9),
        Film("half-OU 4:3", 1440, 1080, Packing.OU, 4f / 3),
        Film("full OU 16:9", 1920, 2160, Packing.OU, 16f / 9),
        Film("full OU 2.39:1", 1920, 1607, Packing.OU, 2.39f),
        Film("full SBS, square eyes", 3840, 1920, Packing.SBS, 1f, namedFull = true),
        Film("full SBS, upright eyes", 2160, 1920, Packing.SBS, 9f / 16),
        Film("full OU, square eyes", 1920, 3840, Packing.OU, 1f),
        Film("full OU, upright eyes", 1080, 3840, Packing.OU, 9f / 16),
        Film("half-SBS 2:1", 1920, 960, Packing.SBS, 2f),
    )

    private fun auto(film: Film, screen: Screen) = PictureFit.place(
        screen.area, 0, frameShape(film.width, film.height, 1f), film.packing, screen.pixelAspect, film.namedFull
    )

    @Test fun autoShowsEveryFilmAtItsOwnShapeOnEveryScreen() {
        for (screen in screens) for (film in films) {
            val rect = auto(film, screen)
            val seen = rect.width * screen.pixelAspect / rect.height
            assertEquals("${film.name} on ${screen.name}: $rect", 1f, seen / film.shape, 0.01f)
        }
    }

    @Test fun autoMakesThePictureAsLargeAsTheScreenAllowsAndCentresIt() {
        for (screen in screens) for (film in films) {
            val area = screen.area
            val rect = auto(film, screen)
            val where = "${film.name} on ${screen.name}: $rect in $area"
            assertTrue(where, rect.width == area.width || rect.height == area.height)
            assertTrue(where, rect.width <= area.width && rect.height <= area.height)
            assertTrue(where, abs((rect.x - area.x) * 2 + rect.width - area.width) <= 1)
            assertTrue(where, abs((rect.y - area.y) * 2 + rect.height - area.height) <= 1)
        }
    }

    @Test fun theOtherEyeGetsTheSameRectInItsOwnHalf() {
        val right = FitRect(1920, 0, 1920, 1080)
        assertEquals(FitRect(1920, 60, 1920, 960), PictureFit.place(right, 0, 2f, Packing.MONO, 1f))
    }

    @Test fun theShiftSwitchMovesThePicturesApartAndKeepsTheirShape() {
        val area = FitRect(1920, 0, 1920, 1080)
        val rect = FitRect(1920, 140, 1920, 800)
        assertEquals("as far as the bars go", FitRect(1920, 240, 1920, 800), PictureFit.shifted(rect, area, 0.25f, up = true))
        assertEquals(FitRect(1920, 40, 1920, 800), PictureFit.shifted(rect, area, 0.25f, up = false))
        assertEquals("switched off", rect, PictureFit.shifted(rect, area, 0f, up = true))
        val tight = FitRect(1920, 20, 1920, 1040)
        assertEquals("never cut off", FitRect(1920, 40, 1920, 1040), PictureFit.shifted(tight, area, 0.25f, up = true))
        assertEquals("no bars, no shift", area, PictureFit.shifted(area, area, 0.25f, up = false))
    }

    @Test fun aFormatTheViewerPicksDoesChangeTheShape() {
        val area = FitRect(0, 0, 1920, 1080)
        assertEquals(FitRect(240, 0, 1440, 1080), PictureFit.place(area, 2, 16f / 9, Packing.MONO, 1f))
    }

    @Test fun aSizeNotKnownYetFillsTheArea() {
        val area = FitRect(0, 0, 1920, 1080)
        assertEquals(area, PictureFit.place(area, 0, 0f, Packing.MONO, 1f))
    }

    /** Without glasses a flat film is drawn by the player view, which must keep fitting it. */
    @Test fun thePlainPlayerViewIsNeverToldToStretchOrCrop() {
        val root = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val stretches = Regex("""resize_mode="(?!fit")|RESIZE_MODE_(FILL|ZOOM|FIXED_)""")
        val found = root.walk()
            .filter { it.extension == "kt" || it.extension == "xml" }
            .flatMap { file -> file.readLines().filter { stretches.containsMatchIn(it) }.map { "${file.name}: ${it.trim()}" } }
            .toList()
        assertEquals("Auto keeps a film's shape", emptyList<String>(), found)
    }

    /**
     * The renderer draws through [PictureFit] and never asks itself whether the format is Auto:
     * a branch of its own for Auto is how a film came to be stretched before.
     */
    @Test fun theRendererHasNoRuleOfItsOwnForAuto() {
        val path = "src/main/java/com/teleteh/xplayer2/player/OuToSbsGlView.kt"
        val source = listOf(File(path), File("app/$path")).first { it.exists() }
        val allowed = listOf(
            Regex("""private var resizeMode: Int"""),
            Regex("""resizeMode = mode$"""),
            Regex("""resizeMode == RESIZE_MODE_SOURCE_ASPECT"""),
            Regex("""PictureFit\.place\(.*resizeMode"""),
        )
        assertTrue("The format has another name now: update this test", "PictureFit.place(" in source.readText())
        val other = source.readLines().map { it.trim() }
            .filterNot { it.startsWith("*") || it.startsWith("//") || it.startsWith("/*") }
            .filter { line -> "resizeMode" in allowed.fold(line) { rest, ok -> rest.replace(ok, "") } }
        assertEquals("Put a new rule for the picture's shape into PictureFit", emptyList<String>(), other)
    }
}
