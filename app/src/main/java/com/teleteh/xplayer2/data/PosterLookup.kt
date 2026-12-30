package com.teleteh.xplayer2.data

import java.util.concurrent.Executor

/** Owns asynchronous poster searches, separately from the serial work that changes their files. */
internal class PosterLookup(
    private val io: Executor,
    private val net: Executor,
    private val awaitFiles: () -> Unit,
) {
    private class Request(val key: String)

    private val lock = Any()
    private var wanted: Request? = null
    /** Successful searches that found no picture. A failed or superseded search remembers nothing. */
    private val without = HashSet<String>()

    private fun begin(key: String) = synchronized(lock) { Request(key).also { wanted = it } }

    private fun owns(request: Request) = synchronized(lock) { wanted === request }

    private fun without(key: String) = synchronized(lock) { key in without }

    private fun rememberMiss(request: Request) = synchronized(lock) {
        if (wanted === request) without.add(request.key)
    }

    /** Invalidate and enqueue together, before a later search can queue its initial barrier. */
    fun mutate(vararg keys: String, change: () -> Unit) = synchronized(lock) {
        if (wanted?.key in keys) wanted = null
        io.execute {
            change()
            synchronized(lock) { keys.forEach { without.remove(it) } }
        }
    }

    /** Prune the earlier request if it is no longer in the actual history snapshot. */
    fun prune(keys: () -> Collection<String>, change: (Collection<String>) -> Unit) = synchronized(lock) {
        val earlier = wanted
        io.execute {
            val live = keys()
            synchronized(lock) {
                // A request scheduled after this prune is a new open, and already waits for the
                // file queue. It must not be retired against an older history snapshot.
                if (wanted === earlier && earlier?.key !in live) wanted = null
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
            if (!owns(request) || hasPoster()) return@fetch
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
                // The lookup can be superseded even at the same address, or deleted/moved while
                // the network was busy. The decision belongs to the serialized file operation.
                if (!owns(request)) return@finish
                if (result != null) publish(result)
                else rememberMiss(request)
            }
        }
    }
}
