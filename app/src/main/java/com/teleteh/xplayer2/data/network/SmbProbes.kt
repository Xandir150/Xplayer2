package com.teleteh.xplayer2.data.network

import java.io.ByteArrayOutputStream
import java.net.InetAddress

/**
 * The messages of the three protocols by which SMB servers can be found. Everything parsed here comes
 * from whoever is on the network, so each parser returns nothing on anything it does not understand.
 */

private class Reader(val b: ByteArray, val end: Int, var pos: Int = 0) {
    fun u8(): Int {
        if (pos >= end) throw IndexOutOfBoundsException()
        return b[pos++].toInt() and 0xFF
    }
    fun u16() = (u8() shl 8) or u8()
    fun skip(n: Int) { if (n < 0 || pos + n > end) throw IndexOutOfBoundsException(); pos += n }
}

private fun ByteArrayOutputStream.u16(v: Int) { write(v ushr 8); write(v) }

private inline fun <T> parsing(otherwise: T, block: () -> T): T =
    try { block() } catch (_: RuntimeException) { otherwise } catch (_: java.net.UnknownHostException) { otherwise }

/** Bonjour: Macs, Synology, QNAP, TrueNAS and everything else that runs Avahi. */
internal object Mdns {
    const val PORT = 5353
    const val GROUP = "224.0.0.251"
    const val SMB_SERVICE = "_smb._tcp.local"

    /** [name] is what the user called the machine; [address] is null if the answer left it out. */
    data class Service(val name: String, val port: Int, val address: InetAddress?)

    /**
     * Sent from an ordinary port, this is a "legacy" query (RFC 6762, 6.7): the answer comes straight
     * back to us, so it works without joining the group.
     */
    fun query(service: String = SMB_SERVICE): ByteArray = ByteArrayOutputStream().apply {
        u16(0x5832); u16(0); u16(1); u16(0); u16(0); u16(0)
        for (label in service.split('.')) label.toByteArray().let { write(it.size); write(it) }
        write(0)
        u16(12)      // PTR
        u16(0x8001)  // IN, unicast answer welcome
    }.toByteArray()

    fun parse(data: ByteArray, length: Int, service: String = SMB_SERVICE): List<Service> = parsing(emptyList()) {
        val r = Reader(data, length)
        r.skip(2)
        if (r.u16() and 0x8000 == 0) return emptyList()
        val questions = r.u16()
        val records = r.u16() + r.u16() + r.u16()
        repeat(questions) { labels(r); r.skip(4) }
        val instances = LinkedHashMap<String, String>()
        val servers = HashMap<String, Pair<Int, String>>()
        val addresses = HashMap<String, InetAddress>()
        parsing(Unit) {   // a cut-off packet is still good for what came before the cut
            repeat(records) {
                val owner = labels(r)
                val type = r.u16()
                r.skip(6)
                val size = r.u16()
                val next = r.pos + size
                if (next > length) throw IndexOutOfBoundsException()
                val key = key(owner)
                when (type) {
                    12 -> if (key == service.lowercase()) labels(r).let { instances[key(it)] = it.firstOrNull().orEmpty() }
                    33 -> { r.skip(4); servers[key] = r.u16() to key(labels(r)) }
                    1 -> if (size == 4) addresses[key] = InetAddress.getByAddress(data.copyOfRange(r.pos, next))
                }
                r.pos = next
            }
        }
        return instances.mapNotNull { (key, name) ->
            val server = servers[key]
            if (server != null && server.first == 0) return@mapNotNull null   // "no such service here"
            Service(name.trim(), server?.first ?: 445, server?.let { addresses[it.second] })
        }
    }

    private fun key(labels: List<String>) = labels.joinToString(".").lowercase()

    private fun labels(r: Reader): List<String> {
        val out = ArrayList<String>()
        var after = -1
        var hops = 0
        while (true) {
            val n = r.u8()
            when {
                n == 0 -> break
                n and 0xC0 == 0xC0 -> {
                    val to = ((n and 0x3F) shl 8) or r.u8()
                    if (++hops > 32) throw IllegalArgumentException("pointer loop")
                    if (after < 0) after = r.pos
                    r.pos = to
                }
                n and 0xC0 != 0 || out.size > 32 -> throw IllegalArgumentException("bad name")
                else -> { val s = r.pos; r.skip(n); out.add(String(r.b, s, n, Charsets.UTF_8)) }
            }
        }
        if (after >= 0) r.pos = after
        return out
    }
}

/** NetBIOS names: the only way an old NAS or Windows with SMB1 makes itself known. */
internal object NetBios {
    const val PORT = 137

    /** Broadcast "is anybody there": every NetBIOS host answers it with its address. */
    fun anyoneQuery(): ByteArray = question(flags = 0x0010, type = 0x0020)

    /** Asks one host for all its names. */
    fun statusQuery(): ByteArray = question(flags = 0, type = 0x0021)

    private fun question(flags: Int, type: Int) = ByteArrayOutputStream().apply {
        u16(0x5832); u16(flags); u16(1); u16(0); u16(0); u16(0)
        write(32)
        write("CK".toByteArray())                    // "*", in the encoding of RFC 1001
        write("A".repeat(30).toByteArray())
        write(0)
        u16(type); u16(1)
    }.toByteArray()

    /** What a host answered: [name] is its file server name, null if it only said that it exists. */
    data class Answer(val isStatus: Boolean, val name: String?)

    fun parse(data: ByteArray, length: Int): Answer? = parsing(null) {
        val r = Reader(data, length)
        r.skip(2)
        val flags = r.u16()
        if (flags and 0x8000 == 0 || flags and 0x000F != 0) return null
        val questions = r.u16()
        if (questions != 0 || r.u16() == 0) return null
        r.skip(4)
        val n = r.u8()
        if (n and 0xC0 == 0xC0) r.skip(1) else { r.skip(n); while (true) { val l = r.u8(); if (l == 0) break; r.skip(l) } }
        val type = r.u16()
        r.skip(8)
        if (type == 0x0020) return Answer(false, null)
        if (type != 0x0021) return null
        repeat(r.u8()) {
            val start = r.pos
            r.skip(15)
            val suffix = r.u8()
            val group = r.u16() and 0x8000 != 0
            if (suffix == 0x20 && !group) {
                val name = String(data, start, 15, Charsets.ISO_8859_1).trimEnd(' ', '\u0000')
                if (name.isNotEmpty()) return Answer(true, name)
            }
        }
        return Answer(true, null)
    }
}

/** WS-Discovery: Windows 10 and later, and Samba with wsdd. They no longer answer to NetBIOS. */
internal object WsDiscovery {
    const val PORT = 3702
    const val GROUP = "239.255.255.250"

    data class Match(val endpoint: String, val addresses: List<String>)

    /** The prefix has to be `wsdp`: wsdd, which most Samba servers run, compares the type as text. */
    fun probe(messageId: String): ByteArray = envelope(
        to = "urn:schemas-xmlsoap-org:ws:2005:04:discovery",
        action = "http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe",
        messageId = messageId,
        body = "<d:Probe xmlns:d=\"http://schemas.xmlsoap.org/ws/2005/04/discovery\" " +
            "xmlns:wsdp=\"http://schemas.xmlsoap.org/ws/2006/02/devprof\"><d:Types>wsdp:Device</d:Types></d:Probe>"
    )

    /** Asks a computer that answered the probe for its description, which has its name. */
    fun get(endpoint: String, messageId: String): ByteArray = envelope(
        to = endpoint,
        action = "http://schemas.xmlsoap.org/ws/2004/09/transfer/Get",
        messageId = messageId,
        body = ""
    )

    private fun envelope(to: String, action: String, messageId: String, body: String) = (
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\" " +
            "xmlns:a=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\"><s:Header>" +
            "<a:To>${escape(to)}</a:To><a:Action>$action</a:Action>" +
            "<a:MessageID>urn:uuid:$messageId</a:MessageID>" +
            "<a:ReplyTo><a:Address>http://schemas.xmlsoap.org/ws/2004/08/addressing/role/anonymous" +
            "</a:Address></a:ReplyTo></s:Header><s:Body>$body</s:Body></s:Envelope>"
        ).toByteArray()

    /** A computer's answer to the probe. Printers and cameras answer too, and give null here. */
    fun parseMatch(xml: String): Match? {
        val types = text(xml, "Types") ?: return null
        if (types.split(Regex("\\s+")).none { it.substringAfter(':') == "Computer" }) return null
        return Match(
            endpoint = text(xml, "Address").orEmpty(),
            addresses = text(xml, "XAddrs").orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }
        )
    }

    /** `NAME/Workgroup:X` or `NAME\Domain:X`. */
    fun parseComputerName(xml: String): String? =
        text(xml, "Computer")?.substringBefore('/')?.substringBefore('\\')?.trim()?.takeIf { it.isNotEmpty() }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** Text of the last [tag] element, with or without a prefix. The last: headers have an Address too. */
    private fun text(xml: String, tag: String): String? {
        var at = xml.length
        while (at > 0) {
            val close = xml.lastIndexOf("$tag>", at - 1)
            if (close < 0) return null
            val slash = xml.lastIndexOf('<', close)
            if (slash >= 0 && xml.startsWith("</", slash) && xml.substring(slash + 2, close).let { it.isEmpty() || it.endsWith(':') }) {
                val open = xml.lastIndexOf('>', slash)
                if (open < 0) return null
                return xml.substring(open + 1, slash).trim()
                    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                    .replace("&amp;", "&")
            }
            at = close
        }
        return null
    }
}
