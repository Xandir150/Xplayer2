package com.teleteh.xplayer2.ui.recent

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class RecentActionsTest {
    @Test fun firstRunActionsAreReachableInBothDirections() {
        val layout = sequenceOf("src/main", "app/src/main")
            .map { File(it, "res/layout/fragment_recent.xml") }.first { it.isFile }
        val buttons = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(layout).getElementsByTagName("com.google.android.material.button.MaterialButton")
        val actions = (0 until buttons.length).map { buttons.item(it) as Element }
            .associateBy { it.getAttribute("android:id") }
        val open = actions.getValue("@+id/btnRecentOpen")
        val network = actions.getValue("@+id/btnRecentNetwork")
        for (button in listOf(open, network)) {
            assertEquals("true", button.getAttribute("android:focusable"))
        }
        assertEquals("@id/btnRecentNetwork", open.getAttribute("android:nextFocusDown"))
        assertEquals("@id/btnRecentOpen", network.getAttribute("android:nextFocusUp"))
    }
}
