package com.teleteh.xplayer2.player

/**
 * Turns many tiny sequential reads into few large ones. An extractor parses headers a byte at a
 * time, and jcifs sends every read to the server as it is, so without this each of those bytes
 * costs a network round trip.
 *
 * The fetch size starts at [initialFetch], so the first byte after a seek is not held up by a large
 * read, and doubles with every fetch up to [maxFetch] while the reading stays sequential. The array
 * is kept between opens: a player seeks often and always through the same instance.
 *
 * Not thread-safe, like the data source that owns it.
 */
internal class SmbReadAhead(
    private val initialFetch: Int = 64 * 1024,
    private val maxFetch: Int = 512 * 1024
) {
    /** Sequential input: returns how many bytes it stored (it may be fewer than asked), or -1 at the end. */
    fun interface Source {
        fun read(buffer: ByteArray, offset: Int, length: Int): Int
    }

    private var source: Source? = null

    /** Bytes the source may still be asked for. What is already in [data] is not counted. */
    private var unfetched = 0L
    private var fetchSize = initialFetch

    private var data = EMPTY
    private var start = 0
    private var end = 0

    /** Starts over on [source], which is already positioned and may be read for [length] bytes. */
    fun open(source: Source, length: Long) {
        close()
        this.source = source
        unfetched = length
    }

    fun close() {
        source = null
        unfetched = 0L
        fetchSize = initialFetch
        start = 0
        end = 0
    }

    /** Returns the number of bytes stored in [buffer], possibly fewer than [length], or -1 at the end. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (start == end) {
            if (unfetched == 0L) return -1
            // A read this large gains nothing from the buffer, only an extra copy.
            if (length >= fetchSize) return fetch(buffer, offset, length)
            if (data.size < fetchSize) data = ByteArray(fetchSize)
            val n = try {
                fetch(data, 0, fetchSize)
            } catch (e: Throwable) {
                // An interrupted read may still be answered later, and jcifs would then write the
                // answer into this array. Leave the array to it and use a new one next time.
                data = EMPTY
                throw e
            }
            if (n < 0) return -1
            start = 0
            end = n
        }
        val n = minOf(length, end - start)
        System.arraycopy(data, start, buffer, offset, n)
        start += n
        return n
    }

    private fun fetch(into: ByteArray, offset: Int, length: Int): Int {
        val n = source!!.read(into, offset, minOf(unfetched, length.toLong()).toInt())
        if (n <= 0) {
            // The file is shorter than it was at open. Zero counts as the end too: handing it on
            // would make the caller ask again forever.
            unfetched = 0L
            return -1
        }
        unfetched -= n
        fetchSize = minOf(fetchSize * 2, maxFetch)
        return n
    }

    private companion object {
        val EMPTY = ByteArray(0)
    }
}
