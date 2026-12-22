package com.teleteh.xplayer2.data.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.util.Random

class SmbProbesTest {
    private class Packet {
        val out = ByteArrayOutputStream()
        fun u8(v: Int) = apply { out.write(v) }
        fun u16(v: Int) = apply { out.write(v ushr 8); out.write(v) }
        fun raw(b: ByteArray) = apply { out.write(b) }
        fun label(s: String) = apply { val b = s.toByteArray(); u8(b.size); raw(b) }
        fun name(vararg labels: String) = apply { labels.forEach { label(it) }; u8(0) }
        fun ttl() = u16(0).u16(120)
        fun bytes(): ByteArray = out.toByteArray()
    }

    private fun mdnsAnswer(port: Int): ByteArray {
        val p = Packet().u16(0).u16(0x8400).u16(0).u16(1).u16(0).u16(2)
        val service = 12
        p.name("_smb", "_tcp", "local").u16(12).u16(1).ttl()
        val instance = p.out.size() + 2
        val label = "Старый NAS".toByteArray()
        p.u16(label.size + 3).label("Старый NAS").u16(0xC000 or service)
        p.u16(0xC000 or instance).u16(33).u16(0x8001).ttl()
        val target = p.out.size() + 2 + 6
        p.u16(6 + 11).u16(0).u16(0).u16(port).name("nas", "local")
        p.u16(0xC000 or target).u16(1).u16(0x8001).ttl().u16(4).raw(byteArrayOf(192.toByte(), 168.toByte(), 1, 7))
        return p.bytes()
    }

    @Test
    fun `mdns answer gives name, port and address`() {
        val b = mdnsAnswer(445)
        assertEquals(
            listOf(Mdns.Service("Старый NAS", 445, InetAddress.getByName("192.168.1.7"))),
            Mdns.parse(b, b.size)
        )
    }

    @Test
    fun `mdns service that is switched off is left out`() {
        val b = mdnsAnswer(0)
        assertEquals(emptyList<Mdns.Service>(), Mdns.parse(b, b.size))
    }

    @Test
    fun `mdns answer cut after the name still counts`() {
        val b = mdnsAnswer(445)
        val cut = b.size - 30
        assertEquals("Старый NAS", Mdns.parse(b, cut).single().name)
    }

    @Test(timeout = 5000)
    fun `mdns pointer loop ends`() {
        val b = Packet().u16(0).u16(0x8400).u16(0).u16(1).u16(0).u16(0).u16(0xC00C).u16(12).u16(1).bytes()
        assertEquals(emptyList<Mdns.Service>(), Mdns.parse(b, b.size))
    }

    private fun netBiosStatus(vararg names: Triple<String, Int, Int>): ByteArray {
        val p = Packet().u16(0x5832).u16(0x8400).u16(0).u16(1).u16(0).u16(0)
        p.u8(32).raw(("CK" + "A".repeat(30)).toByteArray()).u8(0).u16(0x21).u16(1).ttl().u16(1 + names.size * 18)
        p.u8(names.size)
        for ((n, suffix, flags) in names) p.raw(n.padEnd(15).toByteArray()).u8(suffix).u16(flags)
        return p.bytes()
    }

    @Test
    fun `netbios status gives the file server name`() {
        val b = netBiosStatus(Triple("NAS", 0, 0x0400), Triple("WORKGROUP", 0, 0x8400), Triple("NAS", 0x20, 0x0400))
        assertEquals(NetBios.Answer(true, "NAS"), NetBios.parse(b, b.size))
    }

    @Test
    fun `netbios host without file service has no name`() {
        val b = netBiosStatus(Triple("PRINTER", 0, 0x0400), Triple("GROUP", 0x20, 0x8400))
        assertEquals(NetBios.Answer(true, null), NetBios.parse(b, b.size))
    }

    @Test
    fun `netbios query has the wildcard name`() {
        val q = NetBios.statusQuery()
        assertEquals(50, q.size)
        assertEquals("CKAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", String(q, 13, 32))
        assertNull(NetBios.parse(q, q.size))
    }

    @Test
    fun `ws-discovery answer of a computer, not of a printer`() {
        fun match(types: String) = "<?xml version=\"1.0\"?><soap:Envelope><soap:Header><wsa:To>x</wsa:To></soap:Header>" +
            "<soap:Body><wsd:ProbeMatches><wsd:ProbeMatch><wsa:EndpointReference><wsa:Address>urn:uuid:1</wsa:Address>" +
            "</wsa:EndpointReference><wsd:Types>$types</wsd:Types><wsd:XAddrs>http://192.168.1.5:5357/a/ http://[fe80::1]:5357/a/</wsd:XAddrs>" +
            "</wsd:ProbeMatch></wsd:ProbeMatches></soap:Body></soap:Envelope>"
        assertEquals(
            WsDiscovery.Match("urn:uuid:1", listOf("http://192.168.1.5:5357/a/", "http://[fe80::1]:5357/a/")),
            WsDiscovery.parseMatch(match("wsdp:Device pub:Computer"))
        )
        assertNull(WsDiscovery.parseMatch(match("wsdp:Device wprt:PrintDeviceType")))
    }

    @Test
    fun `ws-discovery computer name`() {
        assertEquals("R&D", WsDiscovery.parseComputerName("<h><pub:Computer>R&amp;D/Workgroup:HOME</pub:Computer></h>"))
        assertEquals("PC", WsDiscovery.parseComputerName("<Computer>PC\\Domain:CORP</Computer>"))
        assertNull(WsDiscovery.parseComputerName("<h>MyComputer></h>"))
    }

    @Test(timeout = 20_000)
    fun `garbage from the network never throws`() {
        val r = Random(1)
        val good = listOf(mdnsAnswer(445), netBiosStatus(Triple("NAS", 0x20, 0)))
        repeat(20_000) {
            val b = good[it % 2].copyOf()
            repeat(1 + r.nextInt(6)) { b[r.nextInt(b.size)] = r.nextInt().toByte() }
            val n = r.nextInt(b.size + 1)
            Mdns.parse(b, n); NetBios.parse(b, n)
            WsDiscovery.parseMatch(String(b, Charsets.ISO_8859_1))
        }
    }

    private fun lan(prefix: Int) =
        Lan(InetAddress.getByName("192.168.1.22") as Inet4Address, prefix, null, null).neighbours().map { it.hostAddress }

    @Test
    fun `neighbours are the usable addresses but our own, never more than one block of 254`() {
        assertEquals(253, lan(24).size)
        assertEquals("192.168.1.1", lan(24).first())
        assertEquals("192.168.1.254", lan(24).last())
        assertEquals(lan(24), lan(16))
        assertArrayEquals(arrayOf("192.168.1.21"), lan(30).toTypedArray())
        assertEquals(emptyList<String>(), lan(32))
    }
}
