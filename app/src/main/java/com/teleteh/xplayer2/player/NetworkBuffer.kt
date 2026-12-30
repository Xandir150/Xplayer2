package com.teleteh.xplayer2.player

/**
 * How much of a film from the network is held ahead. Media3's own limit is 144 MB, half a minute
 * of a 37 Mbit/s film, and after a stop the film goes on with 2 s of it. A pause of the Wi-Fi or
 * of the server then stops it again and again.
 *
 * From the internet a stop still ends after 2 s: there the link may be slower than the film, and a
 * longer wait at each stop would be worse.
 */
object NetworkBuffer {
    const val AHEAD_MS = 60_000
    const val START_MS = 1_000
    const val RESUME_MS = 10_000
    const val RESUME_INTERNET_MS = 2_000

    /** What Media3 holds on its own (2200 parts of 64 KB): never less than that. */
    const val MIN_BYTES = 2200 * 64 * 1024

    /** A minute of a 40 Mbit/s film. */
    const val MAX_BYTES = 288 * 1024 * 1024

    /** How much of the film is gathered before it goes on after a stop. */
    fun resumeMs(scheme: String?, host: String?): Int =
        if (isHome(scheme, host)) RESUME_MS else RESUME_INTERNET_MS

    /** Whether a film is read from a server in the network at home. */
    fun isHome(scheme: String?, host: String?): Boolean =
        when (scheme?.lowercase()) {
            "smb" -> true
            "http", "https", "ftp" -> isHomeHost(host)
            // content://media/… is on the device, though "media" could be the name of a server.
            else -> false
        }

    private fun isHomeHost(host: String?): Boolean {
        val name = host.orEmpty().trim('[', ']').lowercase()
        if (name.isEmpty()) return false
        if (':' in name) return name.startsWith("fe80:") || name.startsWith("fc") || name.startsWith("fd")
        val parts = name.split('.')
        val numbers = parts.mapNotNull { part -> part.toIntOrNull()?.takeIf { it in 0..255 } }
        if (parts.size == 4 && numbers.size == 4) {
            val (a, b) = numbers
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
        }
        return parts.size == 1 || name.endsWith(".local")
    }

    /** The buffer lives in the Java heap, which the depth model and the pictures also need. */
    fun targetBytes(maxHeapBytes: Long, totalRamBytes: Long): Int =
        minOf(maxHeapBytes / 2, totalRamBytes / 16)
            .coerceIn(MIN_BYTES.toLong(), MAX_BYTES.toLong())
            .toInt()
}

/**
 * Tells the stops of a playing film from the waits everyone expects: the first fill and the one
 * after a seek.
 */
class StallTracker {
    private var playing = false
    private var stoppedAtMs: Long? = null

    /** The film can play. Returns how long it stood, if this ends a stop. */
    fun ready(nowMs: Long): Long? {
        val stood = stoppedAtMs?.let { nowMs - it }
        stoppedAtMs = null
        playing = true
        return stood
    }

    /** The film waits for data. True if this is a stop of a film that was playing. */
    fun buffering(nowMs: Long, playWhenReady: Boolean): Boolean {
        if (!playing || !playWhenReady) return false
        playing = false
        stoppedAtMs = nowMs
        return true
    }

    /** A seek or another source: the wait that follows is expected. */
    fun reset() {
        playing = false
        stoppedAtMs = null
    }
}
