package com.teleteh.xplayer2.data.network

import com.teleteh.xplayer2.util.crypto.Hex
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * `protocol.md` §3.5 and §2.18.9 against `pclink_sealed_media_vectors.json`, a verbatim copy of the
 * server's `sealed_media_vectors.json`: the keys of video connections, whole sealed streams, what a
 * receiver must refuse, and the version marker in the handshake nonces.
 */
class PcLinkSealedMediaVectorsTest {

    private val doc = JSONObject(
        javaClass.classLoader!!.getResourceAsStream("pclink_sealed_media_vectors.json")!!
            .use { it.readBytes().toString(Charsets.UTF_8) }
    )

    private fun section(name: String): List<JSONObject> =
        doc.getJSONArray(name).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun JSONObject.hex(name: String): ByteArray = Hex.decode(getString(name))!!

    private fun key(name: String): ByteArray = section("keys").single { it.getString("name") == name }
        .let { PcLinkSessionKeys.derive(it.hex("ltk"), it.hex("nonceC"), it.hex("nonceS")).mediaKey(it.hex("token")) }

    private fun frames(v: JSONObject): List<JSONObject> =
        v.getJSONArray("frames").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    /** Feeds [wire] in chunks and returns the frames up to the end or the error. */
    private fun read(parser: PcFrameParser, wire: ByteArray, chunk: Int): Pair<List<PcVideoFrame>, PcSealedFrameException?> {
        val out = ArrayList<PcVideoFrame>()
        try {
            for (at in wire.indices step chunk) {
                parser.feed(wire, at, minOf(chunk, wire.size - at))
                while (true) out += parser.nextFrame() ?: break
            }
        } catch (e: PcSealedFrameException) {
            return out to e
        }
        return out to null
    }

    @Test
    fun keysOfVideoConnections() {
        assertEquals(3, section("keys").size)
        for (v in section("keys")) assertArrayEquals(v.getString("name"), v.hex("key"), key(v.getString("name")))
    }

    @Test
    fun streamsOpenHoweverTheyAreCut() {
        assertEquals(4, section("streams").size)
        for (v in section("streams")) {
            val expected = frames(v).map { PcVideoFrame(it.getInt("flags"), it.getLong("ptsUs"), it.hex("payload")) }
            val wire = frames(v).map { it.hex("wire") }.reduce(ByteArray::plus)
            for (chunk in listOf(1, 7, 17, wire.size)) {
                val parser = PcSealedFrameParser(key(v.getString("key")))
                val (got, error) = read(parser, wire, chunk)
                assertNull(v.getString("name"), error)
                assertEquals("${v.getString("name")} by $chunk", expected, got)
                assertEquals(0, parser.pendingBytes)
            }
        }
    }

    @Test
    fun refusalsEndTheConnection() {
        assertEquals(14, section("refusals").size)
        for (v in section("refusals")) {
            val name = v.getString("name")
            val wire = v.hex("wire")
            for (chunk in listOf(1, wire.size)) {
                val parser = PcSealedFrameParser(key(v.getString("key")))
                val (got, error) = read(parser, wire, chunk)
                assertEquals(name, v.getInt("framesBefore"), got.size)
                assertEquals(name, v.getString("error"), error?.code)
                // Nothing brings it back: not even a stream that is good from its first frame.
                parser.feed(frames(section("streams").first()).first().hex("wire"))
                try {
                    parser.nextFrame()
                    fail("$name: went on after the error")
                } catch (again: PcSealedFrameException) {
                    assertSame(name, error, again)
                }
            }
        }
    }

    @Test
    fun anUnsealedSessionDoesNotKnowSealedFrames() {
        val wire = frames(section("streams").first()).first().hex("wire")
        val parser = PcVideoFrameParser()
        parser.feed(wire)
        assertNull(parser.nextFrame())
        assertTrue(parser.skippedBytes > 0)
    }

    @Test
    fun versionMarkers() {
        val client = section("markers").filter { it.getString("checker") == "client" }
        assertEquals(7, client.size)
        for (v in client) {
            assertEquals(
                v.getString("name"),
                v.getString("expect") == "ok",
                PcLinkVersionMarker.allows(v.hex("nonce"), v.getInt("offered"), v.getInt("selected"))
            )
        }
        // What we send ourselves is what the server's vector calls "the offer as marked".
        val sent = section("markers").single { it.getString("name") == "the offer as marked" }.hex("nonce")
        val random = sent.copyOf().also { it.fill(0x11, 0, 4) }
        assertArrayEquals(sent, PcLinkVersionMarker.mark(random, PcLinkEnvelope.MEDIA))
        assertArrayEquals("no marker below version 3", random, PcLinkVersionMarker.mark(random, PcLinkEnvelope.AEAD))
    }
}
