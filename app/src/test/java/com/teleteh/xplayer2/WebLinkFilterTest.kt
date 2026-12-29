package com.teleteh.xplayer2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Google Play reads a browsable filter with a host as a link to a site, and checks that the site
 * is ours. "Any host" can never pass that check: every file type in such a filter is then listed
 * as a broken deep link. A link that says it is a film is taken by the filters that name no host.
 * One without a type goes to the browser on Android 12 and newer anyway; on Android 10 and 11 the
 * filter by extension takes it only when the sender does not ask for a browsable activity.
 */
class WebLinkFilterTest {

    private val android = "http://schemas.android.com/apk/res/android"

    private fun filters(): List<Element> {
        val manifest = File(checkNotNull(System.getProperty("xplayer2.mergedManifest")) {
            "run through Gradle, which hands over the merged manifest"
        })
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifest)
        val nodes = document.getElementsByTagName("intent-filter")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.values(tag: String, attribute: String): List<String> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length)
            .map { (nodes.item(it) as Element).getAttributeNS(android, attribute) }
            .filter { it.isNotEmpty() }
    }

    private val Element.browsable: Boolean
        get() = "android.intent.category.BROWSABLE" in values("category", "name")

    @Test
    fun `no browsable filter claims every host`() {
        val all = filters()
        assertTrue("the manifest was not read", all.any { it.browsable })
        val claiming = all.filter { it.browsable && "*" in it.values("data", "host") }
        assertEquals(emptyList<List<String>>(), claiming.map { it.values("data", "pathSuffix") })
    }

    @Test
    fun `links to a film by its extension are still taken`() {
        val byExtension = filters().filter { ".mp4" in it.values("data", "pathSuffix") }
        assertEquals(1, byExtension.size)
        assertEquals(listOf("http", "https"), byExtension.single().values("data", "scheme"))
    }
}
