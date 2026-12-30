package com.teleteh.xplayer2.data.mediaserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaServerParsingTest {

    private val client = ClientIdentity("device-1", "Phone", "1.0")

    private fun account(kind: ServerKind) =
        MediaServerAccount(kind, "srv", "Home", "http://192.168.1.5:8096", "user-1", "ann", "secret-token")

    private val jellyfin = EmbyApi(account(ServerKind.JELLYFIN), client)

    @Test
    fun `an account never prints its token`() {
        assertTrue("secret-token" !in account(ServerKind.JELLYFIN).toString())
    }

    @Test
    fun `an episode of jellyfin is named by its series and number`() {
        val entry = jellyfin.entry(
            JSONObject(
                """{"Id":"e1","Name":"Pilot","Type":"Episode","SeriesName":"Show","ParentIndexNumber":1,
                "IndexNumber":2,"RunTimeTicks":600000000,"SeriesId":"s1","SeriesPrimaryImageTag":"t",
                "UserData":{"PlaybackPositionTicks":300000000,"Played":false}}""",
            ),
        )!!
        assertEquals(EntryType.EPISODE, entry.type)
        assertEquals("Show S01E02", entry.subtitle)
        assertEquals(60_000, entry.durationMs)
        assertEquals(30_000, entry.resumeMs)
        assertEquals("http://192.168.1.5:8096/Items/s1/Images/Primary?maxWidth=480&tag=t", entry.imageUrl)
    }

    @Test
    fun `music and photos are left out`() {
        assertNull(jellyfin.entry(JSONObject("""{"Id":"a","Name":"Song","Type":"Audio"}""")))
        assertNull(jellyfin.entry(JSONObject("""{"Id":"p","Name":"Picture","Type":"Photo"}""")))
    }

    @Test
    fun `a film of jellyfin gets its stream, place and subtitle files`() {
        val playback = jellyfin.parsePlayback(
            JSONObject(
                """{"Id":"m1","Name":"Film","Type":"Movie","RunTimeTicks":72000000000,"Video3DFormat":"HalfSideBySide",
                "UserData":{"PlaybackPositionTicks":50000000,"LastPlayedDate":"2026-01-02T03:04:05.0000000Z"}}""",
            ),
            JSONObject(
                """{"PlaySessionId":"ps","MediaSources":[{"Id":"src","Path":"/films/Film.mkv","MediaStreams":[
                {"Type":"Subtitle","IsExternal":true,"Codec":"subrip","Index":3,"Language":"eng"},
                {"Type":"Subtitle","IsExternal":false,"Codec":"subrip","Index":4},
                {"Type":"Subtitle","IsExternal":true,"Codec":"pgssub","Index":5}]}]}""",
            ),
        )
        assertEquals("http://192.168.1.5:8096/Videos/m1/stream?static=true&mediaSourceId=src", playback.url)
        assertEquals("Film 3D HSBS", playback.title)
        assertEquals(5_000, playback.resumeMs)
        assertEquals(1_767_323_045_000, playback.playedAtMs)
        assertEquals("ps", playback.playSessionId)
        assertTrue("secret-token" in playback.headers.values.joinToString())
        val subtitle = playback.subtitles.single()
        assertEquals("eng.srt", subtitle.name)
        assertEquals(
            "http://192.168.1.5:8096/Videos/m1/src/Subtitles/3/Stream.srt?ApiKey=secret-token",
            subtitle.url,
        )
    }

    @Test
    fun `a film of plex gets its file, place and subtitle files`() {
        val plex = PlexApi(account(ServerKind.PLEX), client)
        val playback = plex.parsePlayback(
            JSONObject(
                """{"ratingKey":"42","title":"Pilot","type":"episode","grandparentTitle":"Show","parentIndex":1,
                "index":1,"viewOffset":1000,"lastViewedAt":1700000000,"duration":5000,
                "grandparentThumb":"/library/metadata/7/thumb/1","Media":[{"Part":[{"id":9,
                "key":"/library/parts/9/file.mkv","file":"/tv/Show.S01E01.mkv","Stream":[
                {"streamType":3,"codec":"srt","key":"/library/streams/5","languageTag":"ru"},
                {"streamType":3,"codec":"srt"}]}]}]}""",
            ),
        )
        assertEquals("http://192.168.1.5:8096/library/parts/9/file.mkv", playback.url)
        assertEquals("Show S01E01 Pilot", playback.title)
        assertEquals(1_700_000_000_000, playback.playedAtMs)
        assertEquals("ru.srt", playback.subtitles.single().name)
        assertTrue(playback.posterUrl!!.contains("url=%2Flibrary%2Fmetadata%2F7%2Fthumb%2F1"))
    }

    @Test
    fun `of several versions the 3D one is played`() {
        val playback = jellyfin.parsePlayback(
            JSONObject("""{"Id":"m1","Name":"Film","Type":"Movie","UserData":{"Played":true}}"""),
            JSONObject(
                """{"MediaSources":[{"Id":"flat","Path":"/f/Film.mkv"},
                {"Id":"deep","Path":"/f/Film.mkv","Video3DFormat":"FullSideBySide"}]}""",
            ),
        )
        assertEquals("deep", playback.mediaSourceId)
        assertEquals("Film 3D FSBS", playback.title)
        assertTrue(playback.played)
    }

    @Test
    fun `a film the server has no file of is not there`() {
        val error = runCatching {
            PlexApi(account(ServerKind.PLEX), client).parsePlayback(JSONObject("""{"ratingKey":"1"}"""))
        }.exceptionOrNull()
        assertEquals(404, (error as MediaServerException).code)
    }

    @Test
    fun `the player is told the layout of a 3D film`() {
        assertEquals("Film.Half-SBS", playerTitle("Film", "/m/Film.Half-SBS.mkv", null))
        assertEquals("Film 3D HOU", playerTitle("Film", "C:\\m\\film.mkv", "HalfTopAndBottom"))
        assertEquals("Film", playerTitle("Film", "/m/film.mkv", null))
    }

    @Test
    fun `values go into a URL whole`() {
        assertEquals("a%20b%26c", encodePart("a b&c"))
        assertEquals("a,b", encodePart("a,b", ","))
    }

    @Test
    fun anEpisodeNamedAfterItsFileIsNotNamedTwice() {
        assertEquals("Show S01E02", episodeTitle("Show", 1, 2, "Show S01E02"))
        assertEquals("Show S01E02 Pilot", episodeTitle("Show", 1, 2, "Pilot"))
        assertEquals("Pilot", episodeTitle(null, null, null, "Pilot"))
    }
}
