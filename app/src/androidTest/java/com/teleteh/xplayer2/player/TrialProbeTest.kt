package com.teleteh.xplayer2.player

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.data.network.PcHeadPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Trial build only: the made-up turns reach the link with the right signs, and then the sensor is back. */
class TrialProbeTest {
    @Test fun turnsRightUpAndBack() {
        val i = InstrumentationRegistry.getInstrumentation()
        i.runOnMainSync { TrialProbe.register(i.targetContext) }
        val real = PcHeadPose(1, 0, 5, 5, 5)
        assertEquals(real, TrialProbe.pose { real })
        i.uiAutomation.executeShellCommand(
            "am broadcast -a com.teleteh.xplayer2.TRIAL_HEAD --es turns 30,0,400;30,10,400;0,0,400"
        ).close()
        val seen = ArrayList<PcHeadPose>()
        val end = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < end) {
            val pose = TrialProbe.pose { real }!!
            if (pose != real) seen += pose else if (seen.isNotEmpty()) break
            SystemClock.sleep(8)
        }
        assertTrue("${seen.size} poses", seen.size > 40)
        assertTrue(seen.maxOf { it.yaw } in 2_800..3_000)
        assertTrue(seen.maxOf { it.pitch } in 850..1_000)
        assertTrue(seen.minOf { it.yaw } >= 0 && seen.minOf { it.pitch } >= 0)
        assertEquals(0, seen.last().yaw)
        assertEquals(1, seen.map { it.origin }.distinct().size)
    }
}
