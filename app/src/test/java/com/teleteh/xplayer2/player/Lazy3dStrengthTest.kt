package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class Lazy3dStrengthTest {
    @Test
    fun `it only gets stronger than the default, and comes back to it`() {
        assertEquals(125, Lazy3dStrength.step(Lazy3dStrength.MIN, 1))
        assertEquals(Lazy3dStrength.MIN, Lazy3dStrength.step(125, -1))
        assertEquals(Lazy3dStrength.MIN, Lazy3dStrength.step(Lazy3dStrength.MIN, -1))
        assertEquals(Lazy3dStrength.MAX, Lazy3dStrength.step(Lazy3dStrength.MAX, 1))
        assertEquals(Lazy3dStrength.MIN, Lazy3dStrength.sane(50))
    }

    /** What the warp may shift one eye by, at the extreme of the depth map and of the setting. */
    @Test
    fun `the strongest setting stays below the clamp of the shader`() {
        val strongest = PlayerActivity.LAZY3D_DIVERGENCE * Lazy3dStrength.sane(Int.MAX_VALUE) / 100f
        assertEquals(true, strongest < 0.045f)
    }
}
