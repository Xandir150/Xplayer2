package com.teleteh.xplayer2.data.mediaserver

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import java.io.IOException

/**
 * Plex servers are signed in to through the user's account at plex.tv: the app asks for a code, the
 * user allows it on Plex's own page, and plex.tv then names the user's servers with a token for each.
 * The password never passes through the app.
 */
object PlexAccount {
    private const val PLEX_TV = "https://plex.tv/api/v2"
    private const val POLL_MS = 2_000L
    private const val WAIT_MS = 10 * 60_000L

    fun headers(client: ClientIdentity, token: String?): Map<String, String> = buildMap {
        put("Accept", "application/json")
        put("X-Plex-Product", ClientIdentity.PRODUCT)
        put("X-Plex-Version", ClientIdentity.header(client.version))
        put("X-Plex-Client-Identifier", client.deviceId)
        put("X-Plex-Device-Name", ClientIdentity.header(client.device))
        put("X-Plex-Platform", "Android")
        token?.let { put("X-Plex-Token", it) }
    }

    /** A code asked for, and the page where the user allows it. */
    class Pin(val id: String, val code: String, val page: String)

    /** [short]: a code of four characters, for typing at plex.tv/link. */
    suspend fun requestPin(client: ClientIdentity, short: Boolean = false): Pin {
        val answer = ServerHttp.json("$PLEX_TV/pins?strong=${!short}", headers(client, null), "POST")
        val code = answer.getString("code")
        val page = "https://app.plex.tv/auth#?clientID=${encodePart(client.deviceId)}&code=${encodePart(code)}" +
            "&context%5Bdevice%5D%5Bproduct%5D=${ClientIdentity.PRODUCT}"
        return Pin(answer.get("id").toString(), code, page)
    }

    /** Waits for the user to allow [pin]; null when they did not within ten minutes. */
    suspend fun awaitToken(pin: Pin, client: ClientIdentity): String? {
        val until = System.nanoTime() + WAIT_MS * 1_000_000
        while (System.nanoTime() < until) {
            delay(POLL_MS)
            try {
                val answer = ServerHttp.json("$PLEX_TV/pins/${encodePart(pin.id)}", headers(client, null))
                answer.text("authToken")?.let { return it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: MediaServerException) {
                if (e.code == 404) return null // the code has expired
            } catch (_: IOException) {
                // The phone is on its way to the browser and back.
            }
        }
        return null
    }

    /** The account's token and name of [server], or null when the account has no such server. */
    suspend fun signIn(server: FoundServer, userToken: String, client: ClientIdentity): MediaServerAccount? {
        val answer = JSONArray(ServerHttp.text("$PLEX_TV/resources?includeHttps=1", headers(client, userToken)))
        for (i in 0 until answer.length()) {
            val resource = answer.optJSONObject(i) ?: continue
            if (resource.text("clientIdentifier") != server.id) continue
            val token = resource.text("accessToken") ?: continue
            // The address it was found at, if it takes plain connections; else the one Plex names
            // for the home network, which has a certificate.
            val secure = resource.objects("connections").filter { it.optBoolean("local") }.mapNotNull { it.text("uri") }
            // The plain one gets the token only after it has said that it is this server.
            val found = server.address.takeIf { MediaServerDiscovery.askPlex(it)?.id == server.id }
            val address = (listOfNotNull(found) + secure).firstOrNull { works(it, token, client) } ?: continue
            return MediaServerAccount(
                kind = ServerKind.PLEX,
                id = server.id,
                name = resource.text("name") ?: server.name,
                address = address.trimEnd('/'),
                userId = "",
                userName = "",
                token = token,
            )
        }
        return null
    }

    private suspend fun works(address: String, token: String, client: ClientIdentity): Boolean = try {
        ServerHttp.json("${address.trimEnd('/')}/library/sections", headers(client, token), deadlineMs = 6_000)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}
