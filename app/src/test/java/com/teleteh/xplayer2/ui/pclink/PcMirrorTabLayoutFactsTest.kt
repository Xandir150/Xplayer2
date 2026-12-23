package com.teleteh.xplayer2.ui.pclink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The PC-Mirror tab's layout facts, read straight out of the XML.
 *
 * These are the things about the tab that are only wrong by eye — a card with an invisible edge, a
 * header 8dp out of line with the rows under it, an empty state promising something this screen
 * cannot do. Nothing here can be caught by the compiler and the local unit tests have no inflater
 * (no Robolectric), so they are pinned the way `PcLinkRemoteManifestTest` pins the manifest: by
 * parsing the resource file itself. The instrumented [PcMirrorTabLayoutTest] covers inflation.
 */
class PcMirrorTabLayoutFactsTest {

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val APP = "http://schemas.android.com/apk/res-auto"
    }

    private fun resource(path: String): File =
        listOf(File(path), File("app/$path")).firstOrNull { it.isFile }
            ?: error("$path not found from ${File(".").absolutePath}")

    private fun layout(name: String): Document =
        DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(resource("src/main/res/layout/$name"))

    private fun Document.elements(): List<Element> {
        val nodes = getElementsByTagName("*")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Document.byId(id: String): Element = elements().firstOrNull {
        it.getAttributeNS(ANDROID, "id") in setOf("@+id/$id", "@id/$id")
    } ?: error("no view with id $id")

    private val tab: Document by lazy { layout("fragment_pc_mirror.xml") }

    /**
     * `strokeWidth` alone buys nothing: MaterialCardView defaults the colour when the attribute is
     * absent, so the 1dp the layout asks for is drawn in a colour nobody chose — and the "a session
     * is running" card is the one place on this tab where a card has to read as a card.
     */
    @Test
    fun `a card that asks for an outline says what colour it is`() {
        val cards = tab.elements().filter { it.tagName.endsWith("MaterialCardView") }
        assertTrue("fragment_pc_mirror has no MaterialCardView", cards.isNotEmpty())
        for (card in cards) {
            if (card.getAttributeNS(APP, "strokeWidth").isEmpty()) continue
            assertTrue(
                "strokeWidth without strokeColor leaves the card's edge to a Material default",
                card.getAttributeNS(APP, "strokeColor").isNotEmpty()
            )
        }
    }

    /** Neither is drawn until the store has been read, or everyone with computers sees it flash. */
    @Test
    fun `the view for no computers starts hidden`() {
        assertEquals("gone", tab.byId("emptyPcs").getAttributeNS(ANDROID, "visibility"))
    }

    /** A running session's card and the list of computers take turns on one column. */
    @Test
    fun `the session card and the list have the same side padding`() {
        for (side in listOf("paddingStart", "paddingEnd")) {
            assertEquals(
                tab.byId("rvPairedPcs").getAttributeNS(ANDROID, side),
                tab.byId("scrollSession").getAttributeNS(ANDROID, side),
            )
        }
    }
}
