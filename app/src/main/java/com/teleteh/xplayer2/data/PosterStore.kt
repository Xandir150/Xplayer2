package com.teleteh.xplayer2.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.teleteh.xplayer2.data.network.NetLimits
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * One small picture for each film of the history, under the same key as its [RecentEntry]: the
 * poster its source or its file gave, else a frame of what was played. They are private to the app,
 * left out of backups, and kept until the film is removed from the history ([PosterFiles]).
 */
object PosterStore {
    private const val TAG = "PosterStore"
    private const val DIR = "posters"
    private const val MAX_SIDE = 960
    private const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024
    private const val TIMEOUT_MS = 5_000
    private const val DEADLINE_MS = 10_000L

    /** Goes up with every change, for a screen that shows pictures to notice. */
    private val changes = MutableStateFlow(0)
    val revision: StateFlow<Int> = changes

    private fun background(name: String) = Executors.newSingleThreadExecutor { r ->
        Thread(r, name).apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** All changes to the files are made here, one after another. */
    private val io = background("PosterStore")
    /** A slow server must not hold up the files. */
    private val net = background("PosterFetch")

    private val lookups = PosterLookup(io, net) { runCatching { io.submit {}.get() } }

    /** Its frame was taken before it was known whether the film is a pair. */
    internal fun isUnsure(context: Context, key: String): Boolean = files(context).isUnsure(key)

    private fun files(context: Context) = PosterFiles(File(context.filesDir, DIR))

    fun find(context: Context, key: String): File? = files(context).find(key)

    internal fun kept(context: Context, key: String): Kept = files(context).kept(key)

    /** A picture embedded in the film's own file, as the player reads it. */
    fun offerEmbedded(context: Context, key: String, bytes: ByteArray) {
        val files = files(context.applicationContext)
        io.execute {
            if (!files.poster(key).isFile) decode(bytes)?.let { write(files, files.poster(key), it) }
        }
    }

    /**
     * Looks for the film's poster: at [url], where its source named one, else by [search]. Both run
     * in the background, one film after another. Nothing is asked for a film that has its poster.
     * [search] gives null when there is none, and throws when it could not find out.
     */
    fun lookForPoster(context: Context, key: String, url: String?, search: () -> ByteArray?) {
        val files = files(context.applicationContext)
        lookups.look(
            key = key,
            hasPoster = { files.poster(key).isFile },
            named = {
                NetLimits.httpUrl(url)?.let { download(it) }?.let(::decode)
                    // YouTube puts a wide video's preview between black bars.
                    ?.let(::withoutBars)
                    // Some services name a black frame. The film's own first good one is better.
                    ?.takeUnless { FramePolicy.isFlat(sample(it)) }
            },
            search = { search()?.let(::decode) },
            publish = { write(files, files.poster(key), it) }
        )
    }

    /**
     * A frame of the film that is playing. [produce] makes the bitmap off the caller's thread; a
     * black, almost black or plain one is refused. The [first] one only fills in until a better.
     * [known] says that it was clear whether the film is a pair, so that this is one eye of it.
     */
    internal fun offerFrame(
        context: Context,
        key: String,
        first: Boolean,
        known: Boolean,
        capture: FrameCaptureOwner.Capture,
        discardBeforeProduce: () -> Unit = {},
        produce: () -> Bitmap?,
    ) {
        val files = files(context.applicationContext)
        io.execute {
            if (!capture.isCurrent() ||
                (first && files.kept(key).let { it == Kept.FRAME || it == Kept.POSTER })) {
                discardBeforeProduce()
                return@execute
            }
            // Both callers hand over an independently owned still, not a displayed bitmap.
            val bitmap = runCatching(produce).getOrNull() ?: return@execute
            var prepared: Bitmap? = null
            try {
                if (!capture.isCurrent() || saysNothing(bitmap)) return@execute
                val still = withoutBars(bitmap)
                prepared = still
                if (!capture.isCurrent()) return@execute
                val target = if (first) files.firstFrame(key) else files.frame(key)
                // Make an unknown frame's marker visible before the picture can become visible.
                // If this attempt never commits, don't leave its doubt on the preceding frame.
                val newDoubt = !known && files.markUnsure(key, true)
                var written = false
                try {
                    if (capture.isCurrent()) written = write(files, target, still, capture)
                } finally {
                    if (!written && newDoubt) files.markUnsure(key, false)
                }
                if (!written) return@execute
                if (known) files.markUnsure(key, false)
                if (!first) files.firstFrame(key).delete()
            } finally {
                prepared?.takeIf { it !== bitmap }?.recycle()
                bitmap.recycle()
            }
        }
    }

    /** The film has left the history: its pictures go with it. */
    fun delete(context: Context, key: String) {
        val files = files(context.applicationContext)
        lookups.mutate(key) {
            files.delete(key)
            changes.value++
        }
    }

    /** A film has turned up at another address, or its address went to another film. */
    fun move(context: Context, from: String, to: String) {
        val files = files(context.applicationContext)
        lookups.mutate(from, to) {
            files.move(from, to)
            changes.value++
        }
    }

    /** Drops the pictures of films that are not in [keys] any more. */
    fun prune(context: Context, keys: () -> Collection<String>) {
        val files = files(context.applicationContext)
        lookups.prune(keys, files::keepOnly)
    }

    /** [file] decoded no larger than [maxSide] needs. Blocking: not for the main thread. */
    fun load(file: File, maxSide: Int = MAX_SIDE): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        BitmapFactory.decodeFile(file.path, sampled(bounds, maxSide))
    }.getOrNull()

    private fun sampled(bounds: BitmapFactory.Options, maxSide: Int) = BitmapFactory.Options().apply {
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        inSampleSize = sample
    }

    private fun decode(bytes: ByteArray): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        // A small file can name a huge picture.
        if (bounds.outWidth <= 0 || bounds.outWidth.toLong() * bounds.outHeight > 40_000_000L) return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sampled(bounds, MAX_SIDE))
            ?: return null
        // Kept small: sampling only halves, so scale the rest of the way.
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_SIDE) bitmap else Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * MAX_SIDE / longest).coerceAtLeast(1),
            (bitmap.height * MAX_SIDE / longest).coerceAtLeast(1),
            true
        )
    }.getOrNull()

    private fun saysNothing(bitmap: Bitmap): Boolean =
        sample(bitmap).let { FramePolicy.isNearlyBlack(it) || FramePolicy.isFlat(it) }

    private fun sample(bitmap: Bitmap): IntArray {
        val pixels = IntArray(64 * 36)
        Bitmap.createScaledBitmap(bitmap, 64, 36, true).getPixels(pixels, 0, 64, 0, 0, 64, 36)
        return pixels
    }

    private fun withoutBars(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val bar = FramePolicy.barHeight(pixels, width)
        return if (bar == 0) bitmap else Bitmap.createBitmap(bitmap, 0, bar, width, height - 2 * bar)
    }

    private fun write(
        files: PosterFiles,
        target: File,
        bitmap: Bitmap,
        capture: FrameCaptureOwner.Capture? = null,
    ): Boolean {
        val written = files.write(target, publish = { rename -> capture?.publish(rename) ?: rename() }) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)
        }
        if (written) changes.value++ else if (capture?.isCurrent() != false) Log.w(TAG, "Picture not saved")
        return written
    }

    /**
     * The [length] bytes of the file at [url] that start at [from], or fewer at its end. Null when
     * the server does not give parts: the way to the end of a film would be all of it.
     */
    fun downloadPart(url: String, from: Long, length: Int): ByteArray? =
        NetLimits.httpUrl(url)?.let { download(it, from, length) }

    private fun download(url: String, from: Long = 0, length: Int = 0): ByteArray? = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("User-Agent", "XPlayer2/1.0 (Android)")
        val part = length > 0
        if (part) connection.setRequestProperty("Range", "bytes=$from-${from + length - 1}")
        val most = if (part) length else MAX_DOWNLOAD_BYTES
        var whole = false
        try {
            runBlocking {
                NetLimits.withDeadline(connection, DEADLINE_MS) { expired ->
                    val code = connection.responseCode
                    if (if (part) code != HttpURLConnection.HTTP_PARTIAL else code !in 200..299) return@withDeadline null
                    connection.inputStream.use { input ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (out.size() + n > most || expired()) {
                                return@withDeadline null
                            }
                            out.write(buffer, 0, n)
                        }
                        whole = true
                        out.toByteArray()
                    }
                }
            }
        } finally {
            // Read to its end, the connection serves the next part as well.
            if (!whole) connection.disconnect()
        }
    }.getOrNull()
}
