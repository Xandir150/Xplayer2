package com.teleteh.xplayer2.data

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor

class PosterLookupTest {
    @get:Rule val folder = TemporaryFolder()

    private class Queue : Executor {
        private val pending = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { pending.addLast(command) }
        fun one() = pending.removeFirst().run()
        fun drain() { while (pending.isNotEmpty()) one() }
    }

    private inner class Fixture {
        val files = PosterFiles(File(folder.root, "posters"))
        val io = Queue()
        val net = Queue()
        val lookup = PosterLookup(io, net, io::drain)
        fun put(key: String, picture: String) =
            assertTrue(files.write(files.poster(key)) { it.write(picture.toByteArray()); true })
        fun text(key: String) = files.find(key)?.readText()
        fun look(key: String, named: () -> String? = { null }, search: () -> String?) =
            lookup.look(key, { files.poster(key).isFile }, named, search) { put(key, it) }
        fun delete(key: String) = lookup.mutate(key) { files.delete(key) }
        fun move(from: String, to: String) = lookup.mutate(from, to) { files.move(from, to) }
        fun prune(keys: Collection<String>) = lookup.prune({ keys }, files::keepOnly)
        fun drain() { net.drain(); io.drain() }
    }

    @Test fun deletedKeyCannotBeRecreatedByAnOlderLookup() {
        val f = Fixture()
        f.look("a") { f.delete("a"); f.io.drain(); "old" }
        f.drain()
        assertNull(f.text("a"))
    }

    @Test fun deletionAfterFetchButBeforePublishDiscardsTheResult() {
        val f = Fixture()
        f.look("a") { "old" }
        f.net.one()
        f.delete("a")
        f.drain()
        assertNull(f.text("a"))
    }

    @Test fun moveSourceCannotBeRecreatedAndMovedDestinationCannotBeOverwritten() {
        val f = Fixture()
        f.look("a") { f.move("a", "b"); f.io.drain(); "old" }
        f.drain()
        assertNull(f.text("a"))
        f.put("b", "right")
        f.look("a") { f.move("b", "a"); f.io.drain(); "old" }
        f.drain()
        assertEquals("right", f.text("a"))
        assertNull(f.text("b"))
    }

    @Test fun aNewLookupAtTheSameAddressOwnsItsResult() {
        val f = Fixture()
        f.look("a") { f.look("a") { "new" }; "old" }
        f.drain()
        assertEquals("new", f.text("a"))
    }

    @Test fun aStaleMissCannotPoisonALaterLookup() {
        val f = Fixture()
        f.look("a") { f.delete("a"); f.io.drain(); f.look("a") { "new" }; null }
        f.drain()
        assertEquals("new", f.text("a"))
    }

    @Test fun supersededFilmDoesNotHoldUpTheNewFilmWithStaleFileWork() {
        val f = Fixture()
        f.look("a") { f.look("b") { "new" }; "old" }
        f.drain()
        assertNull(f.text("a"))
        assertEquals("new", f.text("b"))
    }

    @Test fun queuedSearchForAnEarlierFilmDoesNotEvenStart() {
        val f = Fixture()
        var started = 0
        f.look("a") { started++; "old" }
        f.look("b") { "new" }
        f.drain()
        assertEquals(0, started)
        assertNull(f.text("a"))
        assertEquals("new", f.text("b"))
    }

    @Test fun pruneRetiresOnlyAnEarlierRequestNotInItsActualSnapshot() {
        val f = Fixture()
        f.look("a") { f.prune(emptyList()); f.io.drain(); "old" }
        f.drain()
        assertNull(f.text("a"))

        f.look("kept") { f.prune(listOf("kept")); f.io.drain(); "valid" }
        f.drain()
        assertEquals("valid", f.text("kept"))

        f.prune(emptyList())
        f.look("fresh") { "new" }
        f.drain()
        assertEquals("new", f.text("fresh"))
    }

    @Test fun normalSuccessfulNamedAndFallbackLookupsKeepTheirCache() {
        val f = Fixture()
        f.look("a", named = { "named" }) { error("fallback not needed") }
        f.drain()
        f.look("a", named = { error("cached") }) { error("cached") }
        f.drain()
        assertEquals("named", f.text("a"))
        f.look("b") { "fallback" }
        f.drain()
        assertEquals("fallback", f.text("b"))
    }

    @Test fun aRealMissIsRememberedUntilMutationButAnExceptionIsRetryable() {
        val f = Fixture()
        var searches = 0
        f.look("a") { searches++; null }
        f.drain()
        f.look("a") { searches++; "unexpected" }
        f.drain()
        assertEquals(1, searches)
        assertNull(f.text("a"))
        f.delete("a")
        f.look("a") { searches++; "new" }
        f.drain()
        assertEquals(2, searches)
        assertEquals("new", f.text("a"))

        f.look("b") { throw IOException("server offline") }
        f.drain()
        f.look("b") { "recovered" }
        f.drain()
        assertEquals("recovered", f.text("b"))
    }
}
