package com.teleteh.xplayer2.ui.nav

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A list under a floating add button must end above it: else the button covers the last row. */
class AddButtonClearanceTest {
    private fun roomUnder(layout: String, list: String): Int {
        val xml = File("src/main/res/layout/$layout.xml").readText()
        val tag = xml.substring(xml.indexOf("@+id/$list\"")).substringBefore("/>")
        return Regex("paddingBottom=\"(\\d+)dp\"").find(tag)?.groupValues?.get(1)?.toInt() ?: 0
    }

    // 56dp button + 16dp margin + a gap
    @Test
    fun `network sources end above the add button`() =
        assertTrue(roomUnder("fragment_network", "rvNetwork") >= 80)

    @Test
    fun `paired PCs end above the add button`() =
        assertTrue(roomUnder("fragment_pc_mirror", "rvPairedPcs") >= 64)
}
