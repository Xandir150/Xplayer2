package com.teleteh.xplayer2.data

import java.util.concurrent.Executor

/** Owns asynchronous poster searches, separately from the serial work that changes their files. */
internal class PosterLookup(
    private val io: Executor,
    private val net: Executor,
    private val awaitFiles: () -> Unit,
) {
    private class Request(val key: String, val number: Long)

    private val lock = Any()
    /** The film opened last: a search for an earlier one that has not begun is not worth its wait. */
    private var opened: Request? = null
    private var requests = 0L
    /** The searches under way whose result may still be put on disk, by film. */
    private val searching = HashMap<String, Request>()
    /** Successful searches that found no picture. A failed or retired search remembers nothing. */
    private val without = HashSet<String>()

    /** A film opened again takes over its own search under way, and that one is then owed. */
    private fun begin(key: String) = synchronized(lock) {
        Request(key, ++requests).also {
            opened = it
            if (key in searching) searching[key] = it
        }
    }

    private fun start(request: Request) = synchronized(lock) {
        (opened === request || searching[request.key] === request)
            .also { if (it) searching[request.key] = request }
    }

    private fun owns(request: Request) = synchronized(lock) { searching[request.key] === request }

    private fun end(request: Request) = synchronized(lock) {
        if (searching[request.key] === request) searching.remove(request.key)
    }

    private fun without(key: String) = synchronized(lock) { key in without }

    private fun rememberMiss(request: Request) = synchronized(lock) {
        if (searching[request.key] === request) without.add(request.key)
    }

    /** Invalidate and enqueue together, before a later search can queue its initial barrier. */
    fun mutate(vararg keys: String, change: () -> Unit) = synchronized(lock) {
        if (opened?.key in keys) opened = null
        keys.forEach { searching.remove(it) }
        io.execute {
            change()
            synchronized(lock) { keys.forEach { without.remove(it) } }
        }
    }

    /** Prune the earlier requests whose films are no longer in the actual history snapshot. */
    fun prune(keys: () -> Collection<String>, change: (Collection<String>) -> Unit) = synchronized(lock) {
        val earlier = opened
        val asked = requests
        io.execute {
            val live = keys()
            synchronized(lock) {
                // A request scheduled after this prune is a new open, and already waits for the
                // file queue. It must not be retired against an older history snapshot.
                if (opened === earlier && earlier?.key !in live) opened = null
                // Also one that was still waiting for its turn when the prune was asked for.
                searching.values.removeAll { it.number <= asked && it.key !in live }
                without.retainAll(live.toSet())
            }
            change(live)
        }
    }

    fun <Picture : Any> look(
        key: String,
        hasPoster: () -> Boolean,
        named: () -> Picture?,
        search: () -> Picture?,
        publish: (Picture) -> Unit,
    ) {
        val request = begin(key)
        net.execute fetch@{
            // Earlier serial file work may have installed or removed a picture.
            awaitFiles()
            // Once begun, it is seen through: another film opened meanwhile does not undo it.
            if (!start(request)) return@fetch
            var handedOver = false
            try {
                if (hasPoster()) return@fetch
                var picture = named()
                var miss = false
                if (picture == null && owns(request) && !without(key)) {
                    val found = runCatching(search)
                    picture = found.getOrNull()
                    miss = picture == null && found.isSuccess
                }
                val result = picture
                if (result == null && !miss) return@fetch
                io.execute finish@{
                    // The film can be deleted or moved while the network was busy. The decision
                    // belongs to the serialized file operation.
                    if (!owns(request)) return@finish
                    if (result != null) publish(result)
                    else rememberMiss(request)
                    end(request)
                }
                handedOver = true
            } finally {
                if (!handedOver) end(request)
            }
        }
    }
}
