package com.teleteh.xplayer2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The app does not turn with the phone; only the player turns itself for a film on the phone's own
 * screen (FilmOrientationTest). "portrait" is for the remotes, which only a phone shows;
 * "nosensor" is portrait on a phone and landscape on a TV box.
 */
class PortraitOnlyTest {

    private val android = "http://schemas.android.com/apk/res/android"

    /** Library activities that show nothing of their own. */
    private val withoutScreen = setOf("androidx.media3.session.BluetoothValidationActivity")

    private fun activities(): Map<String, String> {
        val manifest = File(checkNotNull(System.getProperty("xplayer2.mergedManifest")) {
            "run through Gradle, which hands over the merged manifest"
        })
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifest)
        val nodes = document.getElementsByTagName("activity")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .associate { it.getAttributeNS(android, "name") to it.getAttributeNS(android, "screenOrientation") }
    }

    @Test
    fun `no activity follows the rotation of the phone`() {
        val all = activities()
        assertTrue("the manifest was not read: $all", all.keys.any { it.endsWith(".MainActivity") })
        val turning = all.filter { (name, orientation) ->
            name !in withoutScreen && orientation != "portrait" && orientation != "nosensor"
        }
        assertEquals(emptyMap<String, String>(), turning)
    }

    @Test
    fun `no code but the player changes the orientation at run time`() {
        val sources = File("src")
        assertTrue("run from the app module", sources.isDirectory)
        val offenders = sources.walkTopDown()
            .filter { "Test.kt" !in it.name && (it.extension == "kt" || it.extension == "java") }
            .filter { Regex("""requestedOrientation\s*=(?!=)|setRequestedOrientation\(""").containsMatchIn(it.readText()) }
            .map { it.name }.toList()
        assertEquals(listOf("PlayerActivity.kt"), offenders)
    }
}
