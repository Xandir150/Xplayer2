package com.teleteh.xplayer2.data.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaDiscoveryTest {

    private fun device(service: String) =
        "<root><device><friendlyName>Name</friendlyName><serviceList><service><serviceType>" +
            "urn:schemas-upnp-org:service:$service:1</serviceType></service></serviceList></device></root>"

    @Test
    fun `only what can hold files is a source`() {
        assertTrue(DlnaDiscovery.mayHoldFiles(device("ContentDirectory")))
        assertFalse(DlnaDiscovery.mayHoldFiles(device("RenderingControl")))
        assertFalse("a television", DlnaDiscovery.mayHoldFiles("<root><device></device></root>"))
    }

    @Test
    fun `an old server with a broken description stays in the list`() {
        assertTrue(DlnaDiscovery.mayHoldFiles(""))
        assertTrue(DlnaDiscovery.mayHoldFiles("<root><device><friendlyName>NAS"))
    }
}
