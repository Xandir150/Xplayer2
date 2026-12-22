package com.teleteh.xplayer2.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class SmbReadAheadTest {

    /** Serves [file] from [position] on and records the size of every request it gets. */
    private class FakeFile(
        val file: ByteArray,
        var position: Int = 0,
        val maxPerRead: Int = Int.MAX_VALUE
    ) : SmbReadAhead.Source {
        val requests = ArrayList<Int>()
        val targets = ArrayList<ByteArray>()
        var failNext = false

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            requests += length
            targets += buffer
            if (failNext) {
                failNext = false
                throw IOException("connection lost")
            }
            if (position >= file.size) return -1
            val n = minOf(length, file.size - position, maxPerRead)
            System.arraycopy(file, position, buffer, offset, n)
            position += n
            return n
        }
    }

    private fun bytes(size: Int) = ByteArray(size) { (it * 31 + it / 251).toByte() }

    private fun readAhead() = SmbReadAhead(initialFetch = 8, maxFetch = 32)

    /** Reads to the end with the given request sizes, repeated as often as needed. */
    private fun SmbReadAhead.drain(vararg sizes: Int): ByteArray {
        val out = ArrayList<Byte>()
        var i = 0
        while (true) {
            val buffer = ByteArray(sizes[i++ % sizes.size])
            val n = read(buffer, 0, buffer.size)
            if (n < 0) return out.toByteArray()
            assertTrue("a read must make progress", n > 0)
            for (k in 0 until n) out += buffer[k]
        }
    }

    @Test
    fun smallReadsShareGrowingFetches() {
        val source = FakeFile(bytes(100))
        val buffer = readAhead().apply { open(source, 100) }

        assertArrayEquals(source.file, buffer.drain(1))
        // 8, 16, 32, 32 and the 12 bytes that are left.
        assertEquals(listOf(8, 16, 32, 32, 12), source.requests)
    }

    @Test
    fun aLargeReadGoesStraightToTheCallersArray() {
        val source = FakeFile(bytes(100))
        val buffer = readAhead().apply { open(source, 100) }

        val target = ByteArray(50)
        assertEquals(50, buffer.read(target, 0, 50))
        assertSame(target, source.targets.single())
        assertArrayEquals(source.file.copyOf(50), target)
    }

    @Test
    fun aLargeReadFirstReturnsWhatIsBuffered() {
        val source = FakeFile(bytes(100))
        val buffer = readAhead().apply { open(source, 100) }

        buffer.read(ByteArray(1), 0, 1)
        val target = ByteArray(60)
        assertEquals(7, buffer.read(target, 3, 50))
        assertArrayEquals(source.file.copyOfRange(1, 8), target.copyOfRange(3, 10))
        assertEquals(1, source.requests.size)
    }

    @Test
    fun shortReadsFromTheServerAreAccepted() {
        val source = FakeFile(bytes(100), maxPerRead = 5)
        val buffer = readAhead().apply { open(source, 100) }

        assertArrayEquals(source.file, buffer.drain(3, 40))
    }

    @Test
    fun mixedReadsKeepThePosition() {
        val source = FakeFile(bytes(1000), position = 100, maxPerRead = 29)
        val buffer = readAhead().apply { open(source, 900) }

        assertArrayEquals(source.file.copyOfRange(100, 1000), buffer.drain(1, 7, 64, 2, 32, 5))
    }

    @Test
    fun neverAsksForMoreThanTheRequestedLength() {
        val source = FakeFile(bytes(100))
        val buffer = readAhead().apply { open(source, 10) }

        assertArrayEquals(source.file.copyOf(10), buffer.drain(3))
        assertEquals(10, source.requests.sum())

        source.position = 0
        buffer.open(source, 10)
        assertEquals(10, buffer.read(ByteArray(50), 0, 50))
        assertEquals(-1, buffer.read(ByteArray(50), 0, 50))
    }

    @Test
    fun anEarlyEndOfFileEndsTheInput() {
        val source = FakeFile(bytes(10))
        val buffer = readAhead().apply { open(source, 100) }

        assertArrayEquals(source.file, buffer.drain(3))
        val asked = source.requests.size
        assertEquals(-1, buffer.read(ByteArray(1), 0, 1))
        assertEquals("the end is remembered", asked, source.requests.size)
    }

    @Test
    fun aSourceThatReturnsNothingEndsTheInput() {
        val buffer = readAhead().apply { open({ _, _, _ -> 0 }, 100) }

        assertEquals(-1, buffer.read(ByteArray(1), 0, 1))
        buffer.open({ _, _, _ -> 0 }, 100)
        assertEquals(-1, buffer.read(ByteArray(50), 0, 50))
    }

    @Test
    fun anEmptyReadAsksForNothing() {
        val source = FakeFile(bytes(10))
        val buffer = readAhead().apply { open(source, 10) }

        assertEquals(0, buffer.read(ByteArray(0), 0, 0))
        assertTrue(source.requests.isEmpty())
    }

    @Test
    fun openForgetsOldDataAndStartsSmallAgainInTheSameArray() {
        val first = FakeFile(bytes(100))
        val buffer = readAhead().apply { open(first, 100) }
        // 25 bytes take the fetches of 8, 16 and 32, so the array has its full size and leftovers.
        repeat(25) { buffer.read(ByteArray(1), 0, 1) }

        val second = FakeFile(bytes(200), position = 150)
        buffer.open(second, 50)
        val one = ByteArray(1)
        assertEquals(1, buffer.read(one, 0, 1))
        assertEquals(second.file[150], one[0])
        assertEquals(listOf(8), second.requests)
        assertSame(first.targets.last(), second.targets.single())
    }

    @Test
    fun closeDropsBufferedData() {
        val buffer = readAhead().apply { open(FakeFile(bytes(100)), 100) }
        buffer.read(ByteArray(1), 0, 1)
        buffer.close()

        assertEquals(-1, buffer.read(ByteArray(1), 0, 1))
    }

    @Test
    fun anArrayFromAFailedFetchIsNotUsedAgain() {
        val source = FakeFile(bytes(100)).apply { failNext = true }
        val buffer = readAhead().apply { open(source, 100) }
        try {
            buffer.read(ByteArray(1), 0, 1)
            fail("the error must reach the caller")
        } catch (_: IOException) {
        }

        assertArrayEquals(source.file, buffer.drain(1))
        // jcifs may still write a late answer into the array of the failed request.
        assertTrue(source.targets.drop(1).none { it === source.targets.first() })
    }
}
