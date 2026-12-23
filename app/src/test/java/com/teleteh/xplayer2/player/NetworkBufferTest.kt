package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkBufferTest {
    private val mb = 1024L * 1024
    private val gb = 1024L * mb

    @Test
    fun aPhoneWithABigHeapHoldsAboutAMinuteOfAHeavyFilm() {
        assertEquals((256 * mb).toInt(), NetworkBuffer.targetBytes(512 * mb, 12 * gb))
    }

    @Test
    fun aSmallHeapKeepsWhatTheFilmHadBefore() {
        assertEquals(NetworkBuffer.MIN_BYTES, NetworkBuffer.targetBytes(256 * mb, 3 * gb))
    }

    @Test
    fun aDeviceWithLittleMemoryTakesASixteenthOfIt() {
        assertEquals((192 * mb).toInt(), NetworkBuffer.targetBytes(512 * mb, 3 * gb))
    }

    @Test
    fun theBufferStopsGrowingAtItsLimit() {
        assertEquals(NetworkBuffer.MAX_BYTES, NetworkBuffer.targetBytes(1024 * mb, 16 * gb))
    }

    @Test
    fun aFilmFromTheHomeNetworkGathersTenSecondsAfterAStop() {
        for (host in listOf("192.168.1.100", "10.0.0.5", "172.16.4.1", "172.31.255.1", "169.254.2.1",
            "pi.local", "nas", "fd12::5", "fe80::1", "[fd12::5]")) {
            assertEquals(host, 10_000, NetworkBuffer.resumeMs("http", host))
        }
        assertEquals(10_000, NetworkBuffer.resumeMs("smb", "nas.example.com"))
    }

    @Test
    fun aFilmFromTheInternetGoesOnAsSoonAsBefore() {
        for (host in listOf("vk.com", "vkvd1.okcdn.ru", "172.32.0.1", "8.8.8.8", "10.example.com",
            "2a00:1450::1", "fdomain.com", "", null)) {
            assertEquals("$host", 2_000, NetworkBuffer.resumeMs("https", host))
        }
    }

    @Test fun whatIsOnTheDeviceIsNoServerAtHome() {
        org.junit.Assert.assertFalse(NetworkBuffer.isHome("content", "media"))
        org.junit.Assert.assertFalse(NetworkBuffer.isHome("file", null))
        org.junit.Assert.assertFalse(NetworkBuffer.isHome("https", "example.com"))
        org.junit.Assert.assertTrue(NetworkBuffer.isHome("HTTP", "192.168.1.100"))
        org.junit.Assert.assertTrue(NetworkBuffer.isHome("smb", "NAS"))
    }
}
