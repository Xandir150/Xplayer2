package com.teleteh.xplayer2.ui.network

import com.teleteh.xplayer2.data.network.NetworkItem.DlnaDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeDeviceTest {
    private val unnamed = DlnaDevice("", "http://h/desc.xml", "usn:1", null)
    private val named = DlnaDevice("NAS", "http://h/desc.xml", "usn:2", "http://h/icon.png")

    @Test fun aLaterSearchCompletesTheEntry() {
        val known = mutableListOf(unnamed)
        assertTrue(mergeDevice(known, named))
        // The first USN stays: the list tells rows apart by it.
        assertEquals(listOf(named.copy(usn = "usn:1")), known)
    }

    @Test fun aFailedDescriptionDoesNotEraseTheName() {
        val known = mutableListOf(named)
        assertFalse(mergeDevice(known, unnamed))
        assertEquals(listOf(named), known)
    }

    @Test fun anotherLocationIsAnotherDevice() {
        val known = mutableListOf(named)
        assertTrue(mergeDevice(known, named.copy(location = "http://h2/desc.xml")))
        assertEquals(2, known.size)
    }
}
