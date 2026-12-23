package com.teleteh.xplayer2.data

/** The elements a Matroska file is made of. The bytes are not trusted. */
internal object Ebml {
    const val HEAD = 0x1A45DFA3L
    const val SEGMENT = 0x18538067L
    const val CLUSTER = 0x1F43B675L

    /** [size] is -1 when the file does not say it (a live recording). */
    class Element(val id: Long, val start: Int, val size: Long) {
        val next: Long get() = start + size
    }

    /** The element header at [at], or null when it is damaged or not all there. */
    fun element(b: ByteArray, at: Int, end: Int = b.size): Element? {
        if (at >= end) return null
        val idLength = Integer.numberOfLeadingZeros(b[at].toInt() and 0xFF) - 23
        if (idLength > 4 || at + idLength >= end) return null
        var id = 0L
        for (i in 0 until idLength) id = (id shl 8) or (b[at + i].toLong() and 0xFF)

        val sizeAt = at + idLength
        val first = b[sizeAt].toInt() and 0xFF
        val sizeLength = Integer.numberOfLeadingZeros(first) - 23
        if (sizeLength > 8 || sizeAt + sizeLength > end) return null
        var size = (first and (0xFF shr sizeLength)).toLong()
        var unknown = size == (0xFF shr sizeLength).toLong()
        for (i in 1 until sizeLength) {
            val v = b[sizeAt + i].toLong() and 0xFF
            if (v != 0xFFL) unknown = false
            size = (size shl 8) or v
        }
        return Element(id, sizeAt + sizeLength, if (unknown) -1 else size)
    }
}
