package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random
import kotlin.math.min
import kotlin.math.roundToInt

class StereoFrameDetectorTest {

    private val n = 256

    /** A scene of random patches of all sizes; [shiftOf] moves a patch sideways, as the other eye sees it. */
    private fun scene(seed: Long, w: Int, h: Int, eye: Float = 0f): Array<IntArray> {
        val r = Random(seed)
        val out = Array(h) { IntArray(w) { 90 } }
        repeat(700) {
            val near = r.nextFloat()
            val pw = 2 + r.nextInt(w / 6)
            val ph = 2 + r.nextInt(h / 6)
            val x = r.nextInt(w) - pw / 2 + (eye * near * w).roundToInt()
            val y = r.nextInt(h) - ph / 2
            val v = 20 + r.nextInt(230)
            for (yy in y.coerceAtLeast(0) until min(h, y + ph)) for (xx in x.coerceAtLeast(0) until min(w, x + pw)) out[yy][xx] = v
        }
        return out
    }

    private fun frame(pixel: (Int, Int) -> Int) = IntArray(n * n) { i ->
        val v = pixel(i % n, i / n)
        (255 shl 24) or (v shl 16) or (v shl 8) or v
    }

    private fun flat(seed: Long) = scene(seed, n, n).let { s -> frame { x, y -> s[y][x] } }
    private fun sbs(seed: Long, depth: Float = 0.03f): IntArray {
        val l = scene(seed, n / 2, n); val r = scene(seed, n / 2, n, depth)
        return frame { x, y -> if (x < n / 2) l[y][x] else r[y][x - n / 2] }
    }
    private fun ou(seed: Long): IntArray {
        val l = scene(seed, n, n / 2); val r = scene(seed, n, n / 2, 0.03f)
        return frame { x, y -> if (y < n / 2) l[y][x] else r[y - n / 2][x] }
    }
    private fun bars(f: IntArray, inBar: (Int, Int) -> Boolean) =
        IntArray(n * n) { i -> if (inBar(i % n, i / n)) 255 shl 24 else f[i] }

    private fun detect(count: Int = 6, frames: (Long) -> IntArray): StereoMode? {
        val d = StereoFrameDetector()
        for (i in 1L..count) d.add(frames(i), n, n)
        return d.layout
    }

    @Test fun `each layout is told from the others`() {
        assertEquals(StereoMode.Off, detect { flat(it) })
        assertEquals(StereoMode.Sbs, detect { sbs(it) })
        assertEquals(StereoMode.Ou, detect { ou(it) })
        assertEquals("a pair without depth is still a pair", StereoMode.Sbs, detect { sbs(it, 0f) })
    }

    @Test fun `black bars prove nothing`() {
        assertEquals(StereoMode.Off, detect { bars(flat(it)) { _, y -> y < 34 || y > 221 } })
        assertEquals(StereoMode.Off, detect { bars(flat(it)) { x, _ -> x < 32 || x > 223 } })
        assertEquals(StereoMode.Sbs, detect { bars(sbs(it)) { _, y -> y < 34 || y > 221 } })
        assertEquals(StereoMode.Ou, detect { bars(ou(it)) { _, y -> y % 128 < 17 || y % 128 > 110 } })
    }

    @Test fun `a dark, empty or standing picture gives no answer`() {
        assertNull(detect { frame { _, _ -> 3 } })
        assertNull(detect { t -> frame { _, _ -> 100 + t.toInt() } })
        assertNull(detect { flat(7) })
        assertNull("only lines in one direction", detect { t -> frame { x, _ -> ((x + t.toInt() * 9) / 11 % 2) * 180 + 40 } })
    }

    @Test fun `what repeats is no pair`() {
        // A slow pan over a house front: windows of all periods, with some difference between them.
        for (period in 9..34) for (tall in listOf(12, 20, 32)) {
            val seen = detect(20) { t ->
                frame { x, y ->
                    val px = Math.floorMod(x + t.toInt() * 3, period)
                    val py = Math.floorMod(y + t.toInt(), tall)
                    val glass = px in period / 4..period * 3 / 4 && py in tall / 4..tall * 3 / 4
                    (if (glass) 60 + 5 * px else 190) + (x * 7 + y * 13) % 5
                }
            }
            assertNotEquals("windows $period x $tall", StereoMode.Sbs, seen)
            assertNotEquals("windows $period x $tall", StereoMode.Ou, seen)
        }
    }

    @Test fun `a name is not overruled by a short flat opening`() {
        val d = StereoFrameDetector().apply { pairExpected = true }
        for (i in 1L..11) d.add(flat(i), n, n)
        assertNull(d.layout)
        d.add(flat(12), n, n)
        assertEquals(StereoMode.Off, d.layout)
    }

    @Test fun `a wrong answer is taken back`() {
        val d = StereoFrameDetector()
        for (i in 1L..4) d.add(flat(i), n, n)
        assertEquals(StereoMode.Off, d.layout)
        for (i in 11L..18) d.add(sbs(i), n, n)
        assertEquals(StereoMode.Sbs, d.layout)
        for (i in 21L..25) d.add(flat(i), n, n)
        assertEquals("a flat scene is short", StereoMode.Sbs, d.layout)
        for (i in 26L..40) d.add(flat(i), n, n)
        assertEquals(StereoMode.Off, d.layout)
    }

    @Test fun `names`() {
        for (name in listOf("Film.3D.HSBS.mkv", "film half-sbs", "Mad Max (1080p24fpsH264FullSBS3D).mkv".replace("264Full", "264.Full"), "A 3D Side by Side B", "Film Full Side-by-Side", "x_h-sbs_y")) {
            assertEquals(name, StereoMode.Sbs, StereoMode.fromName(name))
        }
        for (name in listOf("DespicableMe3(2017)3D-halfOU(Ash61)", "Film.3D.H-OU.mkv", "Film.Half-TAB.mkv", "Film 3D OU", "Half Over-Under")) {
            assertEquals(name, StereoMode.Ou, StereoMode.fromName(name))
        }
        for (name in listOf(null, "", "24.mkv", "Vous ou moi", "Avatar 3D", "New Tab", "The Naked Gun (1988) MVO.mkv", "sbsd", "Half House", "Side by Side (2012)", "half side")) {
            assertNull("$name", StereoMode.fromName(name))
        }
    }

    @Test fun `one frame says what is kept as the picture`() {
        // Whatever the name says ("SBS" is a broadcaster too).
        assertEquals(StereoMode.Off, StillCut.layout(flat(1), n, n))
        assertEquals(StereoMode.Sbs, StillCut.layout(sbs(1), n, n))
        assertEquals(StereoMode.Ou, StillCut.layout(ou(1), n, n))
        assertNull(StillCut.layout(IntArray(n * n) { 255 shl 24 }, n, n))
    }

    @Test fun `the first eye keeps its own shape`() {
        assertNull(StillCut.firstEye(640, 360, StereoMode.Off))
        // Half-width and half-height pairs are widened back to 16:9.
        assertEquals(StillCut.Eye(320, 360, 640), StillCut.firstEye(640, 360, StereoMode.Sbs))
        assertEquals(StillCut.Eye(640, 180, 320), StillCut.firstEye(640, 360, StereoMode.Ou))
        // A full-width pair already has two whole pictures.
        assertEquals(StillCut.Eye(320, 180, 320), StillCut.firstEye(640, 180, StereoMode.Sbs))
    }
}
