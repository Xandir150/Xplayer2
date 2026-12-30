package com.teleteh.xplayer2.data.mediaserver

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tells a server where its film is, so that it is continued on any device from there. The player only
 * says where it is; this sends it on, one report after another, and lives longer than the screens.
 */
object PlaybackReports {
    private const val TAG = "PlaybackReports"
    private const val SETTLE_MS = 5_000L

    private class Opened(val api: MediaServerApi, val playback: MediaPlayback) {
        var started = false
    }

    private sealed class Message
    private class Report(val film: Opened, val state: PlayState, val positionMs: Long) : Message()
    private class Mark(val reached: CompletableDeferred<Unit>) : Message()

    /** The films of this process by their link; a few, as the player and the one before it. */
    private val opened = object : LinkedHashMap<String, Opened>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Opened>) = size > 4
    }

    // A server that answers slowly gets the latest positions, not a queue of old ones.
    private val reports = Channel<Message>(8, BufferOverflow.DROP_OLDEST)

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (report in reports) {
                if (report is Mark) report.reached.complete(Unit)
                if (report !is Report) continue
                try {
                    report.film.api.report(report.film.playback, report.state, report.positionMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The position is kept on the phone anyway.
                    Log.w(TAG, "The server did not take the position (${e.javaClass.simpleName})")
                }
            }
        }
    }

    /** Returns once what was said so far has been passed on, or after a few seconds. */
    suspend fun settle() {
        val reached = CompletableDeferred<Unit>()
        reports.trySend(Mark(reached))
        withTimeoutOrNull(SETTLE_MS) { reached.await() }
    }

    @Synchronized
    internal fun opened(link: String, api: MediaServerApi, playback: MediaPlayback) {
        opened[link] = Opened(api, playback)
    }

    @Synchronized
    fun progress(link: String, positionMs: Long, paused: Boolean) {
        val film = opened[link] ?: return
        if (!film.started) {
            film.started = true
            reports.trySend(Report(film, PlayState.STARTED, positionMs))
        }
        reports.trySend(Report(film, if (paused) PlayState.PAUSED else PlayState.PLAYING, positionMs))
    }

    /** The film was closed. Nothing is said of one that never began. */
    @Synchronized
    fun stopped(link: String, positionMs: Long) {
        val film = opened[link]?.takeIf { it.started } ?: return
        film.started = false
        reports.trySend(Report(film, PlayState.STOPPED, positionMs))
    }
}
