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
     * The one small request for the poster a network source named. Nothing is asked for a film
     * that has its poster already.
     */
    fun fetchPoster(context: Context, key: String, url: String) {
        val files = files(context.applicationContext)
        val checked = NetLimits.httpUrl(url) ?: return
        net.execute {
            if (files.poster(key).isFile) return@execute
            val bytes = download(checked) ?: return@execute
            io.execute { decode(bytes)?.let { write(files, files.poster(key), it) } }
        }
    }

    /**
     * A frame of the film that is playing. [produce] makes the bitmap off the caller's thread; a
     * black, almost black or plain one is refused. The [first] one only fills in until a better.
     */
    fun offerFrame(context: Context, key: String, first: Boolean, produce: () -> Bitmap?) {
        val files = files(context.applicationContext)
        io.execute {
            if (first && files.kept(key) != Kept.NOTHING) return@execute
            val bitmap = runCatching(produce).getOrNull() ?: return@execute
            if (saysNothing(bitmap)) return@execute
            if (first) write(files, files.firstFrame(key), withoutBars(bitmap))
            else if (write(files, files.frame(key), withoutBars(bitmap))) files.firstFrame(key).delete()
        }
    }

    /** The film has left the history: its pictures go with it. */
    fun delete(context: Context, key: String) {
        val files = files(context.applicationContext)
        io.execute {
            files.delete(key)
            changes.value++
        }
    }

    /** Drops the pictures of films that are not in [keys] any more. */
    fun prune(context: Context, keys: () -> Collection<String>) {
        val files = files(context.applicationContext)
        io.execute { files.keepOnly(keys()) }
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

    private fun saysNothing(bitmap: Bitmap): Boolean {
        val small = Bitmap.createScaledBitmap(bitmap, 64, 36, true)
        val pixels = IntArray(64 * 36)
        small.getPixels(pixels, 0, 64, 0, 0, 64, 36)
        return FramePolicy.isNearlyBlack(pixels) || FramePolicy.isFlat(pixels)
    }

    private fun withoutBars(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val bar = FramePolicy.barHeight(pixels, width)
        return if (bar == 0) bitmap else Bitmap.createBitmap(bitmap, 0, bar, width, height - 2 * bar)
    }

    private fun write(files: PosterFiles, target: File, bitmap: Bitmap): Boolean {
        val written = files.write(target) { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        if (written) changes.value++ else Log.w(TAG, "Picture not saved")
        return written
    }

    private fun download(url: String): ByteArray? = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("User-Agent", "XPlayer2/1.0 (Android)")
        try {
            runBlocking {
                NetLimits.withDeadline(connection, DEADLINE_MS) { expired ->
                    if (connection.responseCode !in 200..299) return@withDeadline null
                    connection.inputStream.use { input ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (out.size() + n > MAX_DOWNLOAD_BYTES || expired()) {
                                return@withDeadline null
                            }
                            out.write(buffer, 0, n)
                        }
                        out.toByteArray()
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
