package com.teleteh.xplayer2.data

/**
 * Names as a person counts them: "Episode 2" before "Episode 10", case aside. The next film of a
 * folder is the next one in this order.
 */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (digit(a[i]) && digit(b[j])) {
                val one = run(a, i)
                val two = run(b, j)
                // By value: without the zeros in front, the longer number is the larger.
                val x = a.substring(i, one).trimStart('0')
                val y = b.substring(j, two).trimStart('0')
                val order = if (x.length != y.length) x.length - y.length else x.compareTo(y)
                if (order != 0) return order
                i = one
                j = two
            } else {
                val order = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (order != 0) return order
                i++
                j++
            }
        }
        val rest = (a.length - i) - (b.length - j)
        // "07" and "7" are equal by value: keep some order between them all the same.
        return if (rest != 0) rest else a.compareTo(b)
    }

    private fun digit(c: Char) = c in '0'..'9'

    private fun run(text: String, from: Int): Int {
        var end = from
        while (end < text.length && digit(text[end])) end++
        return end
    }
}
