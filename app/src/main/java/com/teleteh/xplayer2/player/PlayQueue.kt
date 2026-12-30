package com.teleteh.xplayer2.player

import android.content.Context
import android.content.Intent
import com.teleteh.xplayer2.data.network.SmbClient
import java.util.UUID

/**
 * The films of the list one was picked from, in its order, and which of them is open. Each is
 * opened the way the list itself opens it: [items] build the same intents.
 */
class PlayQueue(private val items: List<Item>, private val names: List<String>, val at: Int) {
    /** The intent that opens a film, or null when its address cannot be had just now. */
    fun interface Item {
        suspend fun intent(context: Context): Intent?
    }

    init {
        require(at in items.indices && names.size == items.size)
    }

    val hasPrevious: Boolean get() = at > 0
    val hasNext: Boolean get() = at < items.lastIndex

    /** The queue with the film [step] places on, or null when there is none. */
    fun moved(step: Int): PlayQueue? = if (at + step in items.indices) PlayQueue(items, names, at + step) else null

    /**
     * Whether the film [step] places on is another part of what the open one is a part of. Only then
     * does it follow by itself, and only then is it shown in the 3D form picked for this one.
     */
    fun sameSeries(step: Int): Boolean =
        names.getOrNull(at + step)?.let { sameSeries(names[at], it) } == true

    suspend fun intent(context: Context): Intent? = items[at].intent(context)

    companion object {
        const val EXTRA_QUEUE = "com.teleteh.xplayer2.extra.QUEUE"

        /** A few: the player on the phone and the one before it that the system may still hold. */
        private const val KEPT = 4

        private val kept = object : LinkedHashMap<String, PlayQueue>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PlayQueue>) = size > KEPT
        }

        /**
         * Sends [queue] with [intent]. The list stays in this process: thousands of names do not
         * fit into an intent, and after a restart the film simply has no neighbours.
         */
        fun attach(intent: Intent, queue: PlayQueue): Intent {
            val id = UUID.randomUUID().toString()
            synchronized(kept) { kept[id] = queue }
            return intent.putExtra(EXTRA_QUEUE, id)
        }

        fun of(intent: Intent?): PlayQueue? {
            val id = intent?.getStringExtra(EXTRA_QUEUE) ?: return null
            return synchronized(kept) { kept[id] }
        }

        /**
         * The queue of a list: [list] in its order, [picked] the one that was opened. Null when
         * there is nothing beside it.
         */
        fun <T> around(
            list: List<T>, picked: T, name: (T) -> String, open: suspend (Context, T) -> Intent?,
        ): PlayQueue? {
            val at = list.indexOf(picked)
            if (at < 0 || list.size < 2) return null
            return PlayQueue(list.map { film -> Item { context -> open(context, film) } }, list.map(name), at)
        }

        /**
         * Two names of one series are the same up to a number. A number that a name starts with is
         * often a part of a title ("12 Monkeys"), so there the numbers must follow one another.
         */
        fun sameSeries(one: String, other: String): Boolean {
            val a = parts(one)
            val b = parts(other)
            val at = (0 until minOf(a.size, b.size)).firstOrNull { a[it] != b[it] } ?: return false
            val first = a[at].toBigIntegerOrNull() ?: return false
            val second = b[at].toBigIntegerOrNull() ?: return false
            return at > 0 || (first - second).abs() == java.math.BigInteger.ONE
        }

        private fun parts(name: String): List<String> {
            val bare = if (SmbClient.isMedia(name)) name.substringBeforeLast('.') else name
            return PART.findAll(bare.lowercase()).map { it.value }.toList()
        }

        private val PART = Regex("""\d+|\p{L}+""")
    }
}
