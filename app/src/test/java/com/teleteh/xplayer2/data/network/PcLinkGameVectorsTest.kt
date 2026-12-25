package com.teleteh.xplayer2.data.network

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** `pclink_game_vectors.json` is a verbatim copy of the server's `crates/xpl-proto/test-vectors/game_vectors.json`. */
class PcLinkGameVectorsTest {
    private val doc = JSONObject(
        javaClass.classLoader!!.getResourceAsStream("pclink_game_vectors.json")!!.use { it.reader().readText() }
    )

    private fun lines(name: String): Map<String, String> = doc.getJSONArray(name).let { all ->
        (0 until all.length()).map(all::getJSONObject).associate { it.getString("name") to it.getString("line") }
    }

    @Test
    fun `every line about controllers is spelled as the server spells it`() {
        val seen = HashSet<String>()
        for ((name, line) in lines("client_lines")) {
            val all = JSONObject(line).getJSONArray("ev")
            // This app does not send the head yet.
            val events = (0 until all.length()).map { event(all.getJSONObject(it)) ?: return@map null }
            if (null in events) continue
            seen += (0 until all.length()).map { all.getJSONObject(it).getString("t") }
            assertEquals(name, line, PcLinkInputProtocol.inputLine(events.filterNotNull()))
        }
        assertEquals(setOf("ga", "g", "gx", "gt", "gm", "gb"), seen)
    }

    @Test
    fun `what the server says`() {
        assertEquals(
            mapOf(
                "rumble" to PcControlMessage.PadRumble(0, 0, 255),
                "the color of the light" to PcControlMessage.PadLight(0, 0x0040FF),
                "motion is wanted" to PcControlMessage.PadMotion(0, 60),
                "motion is not wanted any more" to PcControlMessage.PadMotion(0, 0)
            ),
            lines("server_lines").mapValues { PcLinkProtocol.parseControlLine(it.value) }
        )
        for (junk in listOf(
            """{"type":"pad_light","i":0,"r":0,"g":64}""", """{"type":"pad_light","i":0,"r":0,"g":64,"b":256}""",
            """{"type":"pad_motion","i":0}""", """{"type":"pad_motion","i":0,"hz":-1}"""
        )) assertEquals(junk, PcControlMessage.Unknown, PcLinkProtocol.parseControlLine(junk))
    }

    private fun event(e: JSONObject): PcInputEvent? {
        val i = e.optInt("i")
        return when (e.getString("t")) {
            "g" -> PcInputEvent.Pad(
                i, PcPadState(
                    e.getInt("b"), e.getInt("lt"), e.getInt("rt"),
                    e.getInt("lx"), e.getInt("ly"), e.getInt("rx"), e.getInt("ry")
                )
            )
            "ga" -> PcInputEvent.PadKind(i, e.getString("kind"))
            "gx" -> PcInputEvent.PadGone(i)
            "gt" -> e.getJSONArray("f").let { PcInputEvent.PadTouch(i, PcPadTouch(finger(it, 0), finger(it, 1))) }
            "gm" -> PcInputEvent.PadMotion(i, PcPadMotion(ints(e.getJSONArray("g")), ints(e.getJSONArray("a"))))
            "gb" -> PcInputEvent.PadBattery(i, PcPadBattery(e.getInt("p"), e.getBoolean("c")))
            else -> null
        }
    }

    private fun ints(array: JSONArray) = (0 until array.length()).map(array::getInt)

    private fun finger(places: JSONArray, at: Int) =
        places.optJSONArray(at)?.let { PcPadTouch.Finger(it.getInt(0), it.getInt(1)) }
}
