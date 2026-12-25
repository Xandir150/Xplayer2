package com.teleteh.xplayer2.data.network

import com.teleteh.xplayer2.util.crypto.Hex
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** The media over UDP, `protocol.md` §3.6: the server's vectors, and what the app does on a bad network. */
class PcLinkUdpTest {

    private val vectors = JSONObject(javaClass.getResource("/pclink_udp_vectors.json")!!.readText())
    private val id = vectors.getLong("id")
    private val downKey: ByteArray
    private val upKey: ByteArray

    init {
        val keys = PcLinkSessionKeys.derive(bytes("ltk"), bytes("nonceC"), bytes("nonceS")).udpKeys(bytes("token"))
        downKey = keys.first
        upKey = keys.second
    }

    private fun bytes(name: String, from: JSONObject = vectors) = Hex.decode(from.getString(name))!!
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private val pc = PcUdpSealer(downKey, id)
    private val client = PcLinkUdpClient(downKey, upKey, id, soundWaitUs = 60_000)
    private val atPc = PcUdpOpener(upKey, id)

    private fun cut(flags: Int, frame: Long, ptsUs: Long, payload: ByteArray): List<ByteArray> {
        val parts = maxOf(1, (payload.size + PcLinkUdp.PART_LEN - 1) / PcLinkUdp.PART_LEN)
        return (0 until parts).map { part ->
            val from = part * PcLinkUdp.PART_LEN
            text(flags, frame, part, parts, ptsUs, payload.copyOfRange(from, minOf(payload.size, from + PcLinkUdp.PART_LEN)))
        }
    }

    private fun text(flags: Int, frame: Long, part: Int, parts: Int, ptsUs: Long, body: ByteArray): ByteArray =
        ByteBuffer.allocate(PcLinkUdp.MEDIA_HEADER_LEN + body.size).put(flags.toByte()).putInt(frame.toInt())
            .putShort(part.toShort()).putShort(parts.toShort()).putLong(ptsUs).put(body).array()

    private fun payload(frame: Long, len: Int) = ByteArray(len) { (it * 7 + frame * 31).toByte() }

    private fun media(nowUs: Long, text: ByteArray) = client.take(nowUs, pc.seal(PcLinkUdp.MEDIA, text)!!)

    /** Everything the client wants to send now. */
    private fun sent(nowUs: Long): List<PcUdpPacket> = generateSequence { client.nextPacket(nowUs) }.map { atPc.open(it)!! }.toList()

    private fun reports(nowUs: Long) = sent(nowUs).filter { it.kind == PcLinkUdp.REPORT }.map { report(it.text) }

    private fun report(text: ByteArray): PcUdpReport = ByteBuffer.wrap(text).run {
        fun u32() = getInt().toLong() and 0xFFFF_FFFFL
        fun u16() = getShort().toInt() and 0xFFFF
        PcUdpReport(getLong(), u32(), getLong(), u32(), u32(), get().toInt() == 1, List(get().toInt()) {
            PcUdpMissing(get().toInt() == 1, u32(), u16(), u16())
        })
    }

    // ---- the vectors ---------------------------------------------------------------------------

    @Test
    fun theKeysAreThoseOfTheVectors() {
        assertArrayEquals(bytes("s2cKey"), downKey)
        assertArrayEquals(bytes("c2sKey"), upKey)
    }

    @Test
    fun everyPacketIsSealedAndOpenedAsInTheVectors() {
        val openers = mapOf("s2c" to PcUdpOpener(downKey, id), "c2s" to PcUdpOpener(upKey, id))
        for (v in vectors.getJSONArray("packets").objects()) {
            val name = v.getString("name")
            val opened = openers.getValue(v.getString("direction")).open(bytes("packet", v))
            assertNotNull(name, opened)
            assertEquals(name, v.getInt("kind"), opened!!.kind)
            assertEquals(name, v.getLong("seq"), opened.seq)
            assertArrayEquals(name, bytes("text", v), opened.text)
        }
        // The first packet of each direction, sealed here.
        for (v in vectors.getJSONArray("packets").objects().filter { it.getLong("seq") == 0L }) {
            val key = if (v.getString("direction") == "s2c") downKey else upKey
            assertArrayEquals(v.getString("name"), bytes("packet", v), PcUdpSealer(key, id).seal(v.getInt("kind"), bytes("text", v)))
        }
    }

    @Test
    fun theFramesOfTheVectorsComeOut() {
        val packets = vectors.getJSONArray("packets").objects()
        for (v in vectors.getJSONArray("frames").objects()) {
            packets.drop(v.getInt("first")).take(v.getInt("parts")).forEach { client.take(0, bytes("packet", it)) }
        }
        val got = generateSequence { client.nextPicture(0) }.toList() + generateSequence { client.nextSound(0) }.toList()
        val want = vectors.getJSONArray("frames").objects()
            .map { PcVideoFrame(it.getInt("flags"), it.getLong("ptsUs"), bytes("payload", it)) }
        assertEquals(want.filter { !it.isAudio } + want.filter { it.isAudio }, got)
    }

    @Test
    fun theReportsAreWrittenAsInTheVectors() {
        for (v in vectors.getJSONArray("reports").objects()) {
            val report = PcUdpReport(
                v.getLong("seq"), v.getLong("heldUs"), v.getLong("bytes"), v.getLong("picture"), v.getLong("sound"),
                v.getBoolean("needsIdr"), v.getJSONArray("missing").objects().map {
                    PcUdpMissing(it.getBoolean("audio"), it.getLong("frame"), it.getInt("part"), it.getInt("count"))
                }
            )
            assertEquals(v.getString("name"), v.getString("text"), Hex.encode(report.encode()))
        }
    }

    @Test
    fun whatTheVectorsRefuseIsDropped() {
        val opener = PcUdpOpener(downKey, id)
        for (v in vectors.getJSONArray("refused").objects()) assertNull(v.getString("name"), opener.open(bytes("packet", v)))
        // And none of them did any harm.
        assertNotNull(opener.open(bytes("packet", vectors.getJSONArray("packets").getJSONObject(0))))
    }

    // ---- packets -------------------------------------------------------------------------------

    @Test
    fun everyPacketIsTakenOnceInAnyOrder() {
        val opener = PcUdpOpener(downKey, id)
        val packets = List(5000) { pc.seal(PcLinkUdp.MEDIA, byteArrayOf(1))!! }
        for (n in listOf(3, 1, 0, 2, 4, 200, 100, 4096)) {
            assertNotNull("$n", opener.open(packets[n]))
            assertNull("$n again", opener.open(packets[n]))
        }
        // 4096 numbers before the highest are still known, and no more.
        assertNotNull(opener.open(packets[5]))
        assertNotNull(opener.open(packets[4999]))
        assertNull(opener.open(packets[6]))
        assertNotNull(opener.open(packets[4999 - 4095]))
        assertNull("seen before the jump", opener.open(packets[4096]))
    }

    @Test
    fun aMediaTextThatContradictsItselfIsRefused() {
        val full = ByteArray(PcLinkUdp.PART_LEN)
        assertNotNull(PcUdpMedia.decode(text(0, 1, 0, 2, 5, full)))
        assertNotNull("an empty frame", PcUdpMedia.decode(text(0, 1, 0, 1, 5, ByteArray(0))))
        assertNull("not the last and not full", PcUdpMedia.decode(text(0, 1, 0, 2, 5, ByteArray(9))))
        assertNull("an empty last part", PcUdpMedia.decode(text(0, 1, 1, 2, 5, ByteArray(0))))
        assertNull("behind the last", PcUdpMedia.decode(text(0, 1, 2, 2, 5, full)))
        assertNull("no parts", PcUdpMedia.decode(text(0, 1, 0, 0, 5, full)))
        assertNull("longer than any frame", PcUdpMedia.decode(text(0, 1, 0, PcLinkUdp.MAX_PARTS + 1, 5, full)))
        assertNull(PcUdpMedia.decode(ByteArray(PcLinkUdp.MEDIA_HEADER_LEN - 1)))
    }

    @Test
    fun onlyAnOfferOfThisVersionCounts() {
        assertEquals(PcUdpOffer(48632, 4294967295), PcUdpOffer.parse(JSONObject("""{"v":1,"port":48632,"id":4294967295}""")))
        for (no in listOf("""{"v":2,"port":48632,"id":1}""", """{"v":1,"port":0,"id":1}""", """{"v":1,"port":70000,"id":1}""",
            """{"v":1,"port":48632}""", """{"v":1,"port":48632,"id":-1}""", """{"v":1,"port":48632,"id":4294967296}""")) {
            assertNull(no, PcUdpOffer.parse(JSONObject(no)))
        }
        assertNull(PcUdpOffer.parse(null))
    }

    // ---- frames --------------------------------------------------------------------------------

    @Test
    fun aGapIsAskedForSoonAndAgainAfterARoundTrip() {
        val parts = cut(PcLinkProtocol.FLAG_IDR, 0, 1, payload(0, 5 * PcLinkUdp.PART_LEN))
        sent(0)
        media(0, parts[0])
        media(0, parts[2])
        assertTrue("one later packet may be reordering", reports(0).all { it.missing.isEmpty() })
        media(100, parts[3])
        media(200, parts[4])
        val gap = listOf(PcUdpMissing(false, 0, 1, 1))
        assertEquals(gap, reports(200).flatMap { it.missing })
        // 20 ms are counted with before the first probe came back.
        assertEquals(emptyList<PcUdpMissing>(), reports(29_000).flatMap { it.missing })
        assertEquals(gap, reports(30_300).flatMap { it.missing })
        assertNull(client.nextPicture(30_300))
        media(31_000, parts[1])
        assertArrayEquals(payload(0, 5 * PcLinkUdp.PART_LEN), client.nextPicture(31_000)!!.payload)
    }

    @Test
    fun afterALostPictureNothingIsShownUntilAnIdr() {
        fun picture(nowUs: Long, frame: Long, flags: Int = 0) =
            cut(flags, frame, frame, payload(frame, 10)).forEach { media(nowUs, it) }
        picture(0, 0, PcLinkProtocol.FLAG_IDR)
        assertEquals(0L, client.nextPicture(0)!!.ptsUs)
        picture(0, 2)
        assertNull(client.nextPicture(149_000))
        assertNull(client.nextPicture(150_000))
        assertTrue(reports(150_000).last().needsIdr)
        picture(160_000, 3)
        assertNull(client.nextPicture(160_000))
        picture(170_000, 4, PcLinkProtocol.FLAG_IDR)
        assertEquals(4L, client.nextPicture(170_000)!!.ptsUs)
        assertFalse(reports(170_000).last().needsIdr)
        picture(180_000, 5)
        assertEquals(5L, client.nextPicture(180_000)!!.ptsUs)
    }

    @Test
    fun anIdrOfWhichSomethingCameIsWaitedForUntilThePcMaySendAnother() {
        fun idr(frame: Long) = cut(PcLinkProtocol.FLAG_IDR, frame, frame, payload(frame, 2 * PcLinkUdp.PART_LEN))
        media(0, idr(0)[0])
        media(0, cut(0, 1, 1, payload(1, 10))[0])
        assertNull(client.nextPicture(499_000))
        assertFalse(reports(499_000).last().needsIdr)
        media(499_000, idr(0)[1])
        assertEquals(listOf(0L, 1L), generateSequence { client.nextPicture(499_000) }.map { it.ptsUs }.toList())
        // And the same while one is needed.
        media(500_000, cut(0, 3, 3, payload(3, 10))[0])
        assertNull(client.nextPicture(650_000))
        media(650_000, idr(4)[0])
        media(650_000, cut(0, 5, 5, payload(5, 10))[0])
        assertNull(client.nextPicture(1_149_000))
        media(1_149_000, idr(4)[1])
        assertEquals(4L, client.nextPicture(1_149_000)!!.ptsUs)
    }

    @Test
    fun aWholeIdrDoesNotWaitForWhatIsBeforeIt() {
        media(0, cut(PcLinkProtocol.FLAG_IDR, 3, 3, payload(3, 10))[0])
        assertEquals(3L, client.nextPicture(0)!!.ptsUs)
    }

    @Test
    fun aMissingChunkOfSoundHoldsTheOthersBackOnlyForAWhile() {
        for (chunk in listOf(0L, 2L)) media(0, cut(PcLinkProtocol.FLAG_AUDIO, chunk, chunk, payload(chunk, 10))[0])
        assertEquals(0L, client.nextSound(0)!!.ptsUs)
        assertNull(client.nextSound(59_000))
        assertEquals(2L, client.nextSound(60_000)!!.ptsUs)
        assertFalse("sound needs no IDR", reports(60_000).last().needsIdr)
    }

    @Test
    fun numbersFarAheadDoNotFillTheMemory() {
        for (flags in listOf(0, PcLinkProtocol.FLAG_AUDIO)) for (frame in listOf(10L, 0xFFFF_FFFEL)) {
            assertTrue(media(0, text(flags, frame, 0, 1, 0, byteArrayOf(1))))
        }
        // Pictures that claim the full length: a little over 8 MiB each, so one fits.
        val other = PcLinkUdpClient(downKey, upKey, id, 60_000)
        repeat(12) { frame ->
            other.take(0, pc.seal(PcLinkUdp.MEDIA, text(0, frame.toLong(), 0, PcLinkUdp.MAX_PARTS, 0, ByteArray(PcLinkUdp.PART_LEN)))!!)
        }
        assertNull(other.nextPicture(0))
        val last = generateSequence { other.nextPacket(0) }.map { atPc.open(it)!! }.last { it.kind == PcLinkUdp.REPORT }
        assertTrue(report(last.text).needsIdr)
        assertEquals("all were given up", 12L, report(last.text).picture)
    }

    /** Loses, doubles and reorders a tenth of the packets each, and answers what is asked for. */
    @Test
    fun aBadNetworkCostsTimeAndNoData() {
        val random = java.util.Random(12_345)
        fun frame(audio: Boolean, n: Long) = if (audio) cut(PcLinkProtocol.FLAG_AUDIO, n, n, payload(n, 1920))
        else cut(if (n == 0L) PcLinkProtocol.FLAG_IDR else 0, n, n, payload(n, 500 + (n.toInt() * 7919) % 30_000))
        val patient = PcLinkUdpClient(downKey, upKey, id, soundWaitUs = 100_000)
        var wire = listOf<Pair<Long, ByteArray>>()
        var pictures = 0L
        var sounds = 0L
        for (ms in 0L until FRAMES * 16 + 1_000) {
            val now = ms * 1_000
            val out = ArrayList<ByteArray>()
            fun send(kind: Int, text: ByteArray) { out += pc.seal(kind, text)!! }
            if (ms % 16 == 0L && ms / 16 < FRAMES) frame(false, ms / 16).forEach { send(PcLinkUdp.MEDIA, it) }
            if (ms % 10 == 0L && ms / 10 < CHUNKS) frame(true, ms / 10).forEach { send(PcLinkUdp.MEDIA, it) }
            while (true) {
                val packet = atPc.open(patient.nextPacket(now) ?: break)!!
                if (packet.kind == PcLinkUdp.PROBE) send(PcLinkUdp.PROBE_ANSWER, packet.text)
                else for (gap in report(packet.text).missing) {
                    val texts = frame(gap.audio, gap.frame)
                    texts.drop(gap.part).take(if (gap.count == 0) texts.size else gap.count).forEach { send(PcLinkUdp.MEDIA, it) }
                }
            }
            // The server repeats the end when nothing follows.
            if (ms >= FRAMES * 16 && ms % 20 == 0L) {
                send(PcLinkUdp.MEDIA, frame(false, FRAMES - 1).last())
                send(PcLinkUdp.MEDIA, frame(true, CHUNKS - 1).last())
            }
            for (packet in out) wire = wire + when (random.nextInt(10)) {
                0 -> emptyList()
                1 -> listOf(now + 2_000 to packet, now + 3_000 to packet)
                2 -> listOf(now + 6_000 to packet)
                else -> listOf(now + 2_000 to packet)
            }
            val (due, later) = wire.partition { it.first <= now }
            wire = later
            due.forEach { patient.take(now, it.second) }
            while (true) {
                val got = patient.nextPicture(now) ?: break
                assertEquals(pictures, got.ptsUs)
                assertArrayEquals(payload(pictures, 500 + (pictures.toInt() * 7919) % 30_000), got.payload)
                pictures++
            }
            while (true) {
                val got = patient.nextSound(now) ?: break
                assertArrayEquals(payload(got.ptsUs, 1920), got.payload)
                sounds++
            }
        }
        assertEquals(FRAMES to CHUNKS, pictures to sounds)
    }

    /**
     * The server encodes nothing while three or more pictures stay unconfirmed for over 50 ms and a round
     * trip. Lost packets and lost reports must not bring it there, or the picture stops for no reason.
     */
    @Test
    fun lostPacketsAndReportsDoNotMakeThePcWait() {
        val random = java.util.Random(7)
        fun lost() = random.nextInt(100) < 3
        var down = listOf<Pair<Long, ByteArray>>()
        var up = listOf<Pair<Long, ByteArray>>()
        val sentAt = java.util.TreeMap<Long, Long>()
        var next = 0L
        var held = 0
        var shown = 0L
        var confirmedAt = 0L
        fun frame(n: Long) = cut(if (n == 0L) PcLinkProtocol.FLAG_IDR else 0, n, n, payload(n, 40_000))
        for (step in 0L until 20 * 2_000) {
            val now = step * 500
            fun send(kind: Int, text: ByteArray) {
                val packet = pc.seal(kind, text)!!
                if (!lost()) down = down + (now + 3_000 + random.nextInt(2_000) to packet)
            }
            if (now % 16_500 == 0L) {
                val waiting = sentAt.values.count { now - it > 50_000 + ROUND_TRIP_US }
                if (sentAt.size >= 3 && waiting > 0) held++ else {
                    sentAt[next] = now
                    frame(next++).forEach { send(PcLinkUdp.MEDIA, it) }
                }
            }
            if (sentAt.isNotEmpty() && now - maxOf(confirmedAt, sentAt.lastEntry()!!.value) > 2 * ROUND_TRIP_US) {
                confirmedAt = now
                send(PcLinkUdp.MEDIA, frame(next - 1).last())
            }
            val arrived = up.filter { it.first <= now }
            up = up.filter { it.first > now }
            for ((_, bytes) in arrived) {
                val packet = atPc.open(bytes)!!
                if (packet.kind == PcLinkUdp.PROBE) { send(PcLinkUdp.PROBE_ANSWER, packet.text); continue }
                val report = report(packet.text)
                if (sentAt.headMap(report.picture).isNotEmpty()) { sentAt.headMap(report.picture).clear(); confirmedAt = now }
                for (gap in report.missing) frame(gap.frame).drop(gap.part)
                    .take(if (gap.count == 0) PcLinkUdp.MAX_PARTS else gap.count).forEach { send(PcLinkUdp.MEDIA, it) }
            }
            val due = down.filter { it.first <= now }
            down = down.filter { it.first > now }
            due.forEach { client.take(now, it.second) }
            while (client.nextPicture(now) != null) shown++
            while (true) { val packet = client.nextPacket(now) ?: break; if (!lost()) up = up + (now + 4_000 to packet) }
        }
        assertEquals(0, held)
        assertTrue("$next", next > 1200)
        assertTrue("$shown of $next: none was given up", shown >= next - 3)
    }

    // ---- probes and reports --------------------------------------------------------------------

    @Test
    fun theWayIsProbedOftenAtFirstAndThenSeldom() {
        val at = (0L..40_000L step 5).filter { ms -> sent(ms * 1_000).any { it.kind == PcLinkUdp.PROBE } }
        assertEquals((0 until 20).map { it * 50L } + listOf(950L + 30_000), at)
    }

    @Test
    fun anAnswerIsReportedAtOnceAndStopsTheQuickProbes() {
        val probe = sent(0).single()
        assertEquals(PcLinkUdp.MAX_TEXT_LEN, probe.text.size)
        assertEquals("nothing came yet, so there is nothing to report", PcLinkUdp.PROBE, probe.kind)
        assertFalse("a short answer shows nothing", client.take(3_000, pc.seal(PcLinkUdp.PROBE_ANSWER, probe.text.copyOf(8))!!))
        assertTrue(client.take(4_000, pc.seal(PcLinkUdp.PROBE_ANSWER, probe.text)!!))
        assertEquals(1, reports(4_000).size)
        assertEquals(emptyList<PcUdpPacket>(), sent(900_000))
        assertEquals("three more, a second apart", listOf(PcLinkUdp.PROBE), sent(1_004_000).map { it.kind }.filter { it == PcLinkUdp.PROBE })
    }

    @Test
    fun withoutAnOfferNothingIsProbedAndWithANewOneItStartsAgain() {
        sent(0)
        client.stop()
        assertEquals(emptyList<PcUdpPacket>(), sent(60_000_000))
        client.startAgain(61_000_000)
        assertEquals(20, (0 until 40).count { n -> sent(61_000_000 + n * 50_000L).any { it.kind == PcLinkUdp.PROBE } })
    }

    @Test
    fun theFramesOfBothWaysComeInTheirOrder() {
        val newest = PcNewestFrames()
        fun takes(ptsUs: Long, flags: Int = 0) = newest.takes(PcVideoFrame(flags, ptsUs, ByteArray(0)))
        assertTrue(takes(10))
        assertTrue(takes(30))
        assertFalse(takes(20))
        assertTrue("sound has its own order", takes(20, PcLinkProtocol.FLAG_AUDIO))
        assertTrue("the same time again", takes(30))
    }

    private companion object {
        const val FRAMES = 300L
        const val CHUNKS = 400L
        const val ROUND_TRIP_US = 8_000L
    }
}
