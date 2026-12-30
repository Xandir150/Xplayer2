package com.teleteh.xplayer2.data.depth

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import com.teleteh.xplayer2.BuildConfig
import com.teleteh.xplayer2.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the on-device depth model used by [DepthEstimator]. Supports MORE THAN ONE model so the
 * beta can A/B them (see [DepthModel]); the active one is a user choice persisted in prefs and
 * resolved per-instance. Each model resolves to its own cache file + download URL + input geometry.
 *
 * Resolution order per model: bundled asset (if shipped) → cached download (`filesDir/<filename>`)
 * from its GitHub-release URL, fetched on first use. Downloads are validated (Content-Length match
 * + TFLite "TFL3" magic) and single-flighted; a model that fails to load is invalidated and re-fetched.
 * A cached model is replaced when the published file changes: see [keepCurrent] and [DepthModelUpdate].
 */
class DepthModelManager(
    private val appContext: Context,
    val model: DepthModel = activeModel(appContext),
) {

    /**
     * A depth model the app can run.
     *  - [inputSize]  the model's square input (and output) resolution.
     *  - [gpuSafe]    false → never run on the TFLite GPU delegate (e.g. DA-V2's ViT outputs constant
     *                 garbage on Adreno GPU, TF #93476) — CPU only.
     *  - [divergenceScale] multiplier on the base stereo divergence — models whose depth histogram
     *                 is inherently flatter (DA-V2 family: "foreground looks slightly flat", per
     *                 iw3's own README) need a stronger warp for the same perceived 3D.
     *  - [convergencePct] percentile of the final depth map that the dynamic convergence tracks —
     *                 the "screen plane" locks onto the main subject (iw3 --convergence-mode /
     *                 Apple spatial-photo style): subject at the window, scene recedes behind it.
     *  - [selectable] false → a dormant stub: hidden from the model picker and never resolved by
     *                 [activeModel] (a persisted pick of it silently falls back to MIDAS). Keeps
     *                 the whole multi-model machinery compiled and one flag away from a re-test.
     */
    enum class DepthModel(
        val filename: String,
        val url: String,
        val inputSize: Int,
        val gpuSafe: Boolean,
        val divergenceScale: Float,
        val convergencePct: Float,
        val uiLabelRes: Int,
        val selectable: Boolean = true,
    ) {
        // As of 1.0.11: the file served at this slot's URL is no longer stock MiDaS — it's
        // V-Model 2, our own EfficientNet-Lite3 + FeatureFusion conv student, trained via DA3-Large
        // distillation + a real-stereo photometric calibration pass (see project memory
        // project_own_depth_student.md). Kept the MIDAS enum name/filename/cache slot as-is
        // (existing installs already auto-update through it — renaming would just mean shipping
        // a second copy under a new name for no benefit).
        MIDAS(
            "midas_v21_small.tflite", "$REL/midas_v21_small.tflite",
            256, true, 1.0f, 0.85f, R.string.depth_model_label_midas
        ),
        // DORMANT (selectable=false, asset no longer bundled): the ORIGINAL "V-Model" — our
        // first DA-V2 distillation attempt — lost its beta A/B to tuned MiDaS and was pulled in
        // 1.0.10b5. Superseded by V-Model 2 (see MIDAS above), not by anything in this slot.
        // Left dormant as a re-test hook for a possible future THIRD model: flip selectable,
        // drop a .tflite in assets (or publish at [url]), done. gpuSafe never verified (possible
        // DA-V2 ViT remnant, TF #93476).
        V_MODEL(
            "v_model_fp16.tflite", "$REL/v_model_fp16.tflite",
            448, false, 1.5f, 0.85f, R.string.depth_model_label_v_model,
            selectable = false,
        );

        /**
         * Per-model depth "mapper" (iw3 terminology) applied to normalised inverse depth
         * (0 = far, 1 = near) before it feeds the stereo warp. DepthEstimator bakes this into
         * a LUT, so the shape here can be arbitrary math.
         */
        fun mapDepth(d: Float): Float = when (this) {
            // Identity. The old pow(d, 0.7) curve here was hand-tuned to compensate STOCK
            // MiDaS's specific background/midground compression weakness — applying it to
            // V-Model 2 (which doesn't share that weakness; its own richness gate already
            // matches the DA3-Large teacher's contrast) over-corrected and visibly hurt quality
            // in on-device A/B. Richness comes from the model now, not a post-hoc curve.
            MIDAS -> d
            // V-Model: iw3's mul_1 softplus (bias 0.343, scale 12) — expands the foreground's
            // share of the disparity range and flattens the far background, countering the
            // DA-V2-family's compressed near-field histogram (the "3D looks weak" complaint).
            V_MODEL -> {
                val y = Math.log1p(Math.exp(((d - 0.343f) * 12f).toDouble())).toFloat()
                ((y - SOFTPLUS_MUL1_MIN) / (SOFTPLUS_MUL1_MAX - SOFTPLUS_MUL1_MIN)).coerceIn(0f, 1f)
            }
        }
    }

    enum class State { Missing, BundledInAssets, Cached, Downloading, Failed }

    fun interface ProgressListener {
        /** [bytesRead]/[total] downloaded so far. [total] may be -1 if server didn't say. */
        fun onProgress(bytesRead: Long, total: Long)
    }

    private fun automaticNetwork(): Network? {
        return try {
            val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return null
            val network = cm.activeNetwork ?: return null
            val caps = cm.getNetworkCapabilities(network) ?: return null
            network.takeIf {
                allowAutomaticDownload(
                    validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                )
            }
        } catch (_: SecurityException) {
            null
        }
    }

    fun canDownloadAutomatically() = automaticNetwork() != null

    // Recheck after waiting for the shared download lock. Pin automatic transfers to that
    // network so losing Wi-Fi can't silently move a new request onto cellular.
    private fun connection(allowMetered: Boolean, address: String = model.url): HttpURLConnection? {
        val url = URL(address)
        if (allowMetered) return url.openConnection() as HttpURLConnection
        return automaticNetwork()?.openConnection(url) as? HttpURLConnection
    }

    val cachedFile: File get() = File(appContext.filesDir, model.filename)

    /** Host the active model downloads from — for surfacing a network error to the user. */
    fun downloadHost(): String = runCatching { URL(model.url).host }.getOrNull() ?: "the server"

    fun isBundled(): Boolean = try {
        appContext.assets.openFd(model.filename).close(); true
    } catch (_: Throwable) { false }

    fun isCached(): Boolean =
        cachedFile.exists() && cachedFile.length() > 1_000_000 && hasTfliteMagic(cachedFile)

    fun isAvailable(): Boolean = isBundled() || isCached()

    /**
     * Delete the cached model. Called when [DepthEstimator] fails to load it on EVERY backend —
     * a plain CPU Interpreter only rejects a corrupt flatbuffer, and a corrupt cached file would
     * otherwise brick Lazy 3D until another model is published (it passes the download checks on
     * every retry). Next enable re-downloads.
     */
    fun invalidateCache() {
        if (cachedFile.exists()) {
            Log.w(TAG, "Invalidating cached depth model ${model.filename} (${cachedFile.length()} bytes) — failed to load")
            cachedFile.delete()
        }
    }

    fun currentState(): State = when {
        isBundled() -> State.BundledInAssets
        isCached() -> State.Cached
        else -> State.Missing
    }

    /**
     * Ensure the model is present locally — does nothing if it is, otherwise downloads from
     * [DepthModel.url] into the cache file. Network blocking work happens on Dispatchers.IO.
     * Returns true on success / already-present, false if download failed.
     */
    suspend fun ensureAvailable(allowMetered: Boolean = false, progress: ProgressListener? = null): Boolean {
        if (isAvailable()) return true
        // Single-flight per file: the on-demand enable, the MainActivity prefetch and the update
        // check used to download CONCURRENTLY into the same .part file, each opening it with O_TRUNC.
        return downloadMutex.withLock {
            if (isAvailable()) true else downloadInternal(progress, allowMetered)
        }
    }

    /** Fetch the published model if the cached one is missing or differs. Never over a metered network. */
    private suspend fun update(): DepthModelUpdate.Result = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            if (isBundled()) return@withLock DepthModelUpdate.Result.UpToDate // we trust it
            val prefs = appContext.getSharedPreferences(MODEL_PREFS, Context.MODE_PRIVATE)
            // Per app version: an app update can bring a runtime that loads what this one cannot.
            val rejectedKey = "$KEY_REJECTED${BuildConfig.VERSION_CODE}_${model.filename}"
            val fetchedKey = KEY_FETCHED + model.filename
            try {
                DepthModelUpdate(
                    target = cachedFile,
                    publishedSha256 = { readPublishedSha256 { ensureActive() } },
                    remoteLength = ::readRemoteLength,
                    download = { transfer(it, allowMetered = false) },
                    loads = ::loads,
                    rejected = { prefs.getString(rejectedKey, null) },
                    reject = { prefs.edit().putString(rejectedKey, it).apply() },
                    fetched = { prefs.getString(fetchedKey, null) },
                    remember = { prefs.edit().putString(fetchedKey, it).apply() },
                ).run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Out of memory too: this runs behind the app and must not take it down.
                Log.w(TAG, "Model update failed: ${e.message}")
                DepthModelUpdate.Result.Failed
            }
        }
    }

    private fun readPublishedSha256(checkCancelled: () -> Unit): String? = try {
        checkCancelled()
        val startedAtNs = System.nanoTime()
        connection(allowMetered = false, address = RELEASE_API)?.let { conn ->
            conn.connectTimeout = MODEL_METADATA_READ_TIMEOUT_MS
            conn.readTimeout = MODEL_METADATA_READ_TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("Accept-Encoding", "identity")
            try {
                val code = conn.responseCode
                checkCancelled()
                if (code != 200 || System.nanoTime() - startedAtNs >= MODEL_METADATA_TIMEOUT_NS ||
                    conn.contentLengthLong > MODEL_METADATA_MAX_BYTES) null
                else conn.inputStream.use { input ->
                    readModelMetadata(input, conn.contentLengthLong, startedAtNs, checkCancelled = checkCancelled)
                        ?.let { publishedSha256(it, model.filename) }
                }.also { checkCancelled() }
            } finally {
                conn.disconnect()
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        checkCancelled()
        Log.w(TAG, "Could not read the published model hash: ${e.message}")
        null
    }

    private fun readRemoteLength(): Long = try {
        connection(allowMetered = false)?.let { conn ->
            conn.requestMethod = "HEAD"
            conn.connectTimeout = 5_000
            conn.readTimeout = 5_000
            conn.instanceFollowRedirects = true
            try {
                if (conn.responseCode in 200..299) conn.contentLengthLong else -1L
            } finally {
                conn.disconnect()
            }
        } ?: -1L
    } catch (e: Exception) {
        Log.w(TAG, "Update check failed: ${e.message}")
        -1L
    }

    /**
     * A model the app can run: a TFLite file with the shapes and types that [DepthEstimator]
     * writes and reads. Tried on the CPU only. Running out of memory is not an answer and is thrown.
     */
    private fun loads(file: File): Boolean = try {
        file.length() >= 1_000_000 && hasTfliteMagic(file) && Interpreter(file).use { interpreter ->
            val input = interpreter.getInputTensor(0)
            val output = interpreter.getOutputTensor(0)
            input.dataType() == DataType.FLOAT32 && output.dataType() == DataType.FLOAT32 &&
                input.shape().contentEquals(intArrayOf(1, model.inputSize, model.inputSize, 3)) &&
                output.numElements() == model.inputSize * model.inputSize
        }
    } catch (e: Exception) {
        Log.w(TAG, "The new model does not load: ${e.message}")
        false
    }

    /** Fetch the published file into [tmp]. False, or an exception, for an incomplete one. */
    private fun transfer(
        tmp: File,
        allowMetered: Boolean,
        progress: ProgressListener? = null,
        checkCancelled: () -> Unit = {},
    ): Boolean {
        val conn = connection(allowMetered) ?: return false
        conn.requestMethod = "GET"
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        var expected = -1L
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "Download HTTP $code for ${model.url}")
                return false
            }
            val total = conn.contentLengthLong
            expected = total
            if (isTooLarge(total)) {
                Log.w(TAG, "Refusing a $total byte model from ${model.url}")
                return false
            }
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var sent = 0L
                    var lastReport = 0L
                    while (true) {
                        // A cancelled conversion should release the single-flight lock even
                        // while a long transfer is in progress, as soon as the read returns.
                        checkCancelled()
                        val n = input.read(buf)
                        if (n < 0) break
                        // Counted as well as announced: a chunked reply states no length, and
                        // an endless one would otherwise fill the storage. The .part file is
                        // deleted by the caller.
                        if (isTooLarge(sent + n)) throw IOException("Model larger than $MAX_MODEL_BYTES bytes")
                        out.write(buf, 0, n)
                        sent += n
                        if (sent - lastReport > 64 * 1024) {
                            lastReport = sent
                            progress?.onProgress(sent, total)
                        }
                    }
                    progress?.onProgress(sent, total)
                }
            }
        } finally {
            conn.disconnect()
        }
        checkCancelled()
        if (expected > 0 && tmp.length() != expected) {
            Log.w(TAG, "Downloaded ${tmp.length()} of $expected bytes (truncated), discarding")
            return false
        }
        return true
    }

    private suspend fun downloadInternal(progress: ProgressListener?, allowMetered: Boolean): Boolean = withContext(Dispatchers.IO) {
        val target = cachedFile
        try {
            val success = publishFirstDepthModel(
                target = target,
                allowMetered = allowMetered,
                transfer = { file, consent -> transfer(file, consent, progress) { ensureActive() } },
                loads = ::loads,
                checkCancelled = { ensureActive() }
            )
            if (success) {
                Log.i(TAG, "Depth model downloaded: ${model.filename} ${target.length()} bytes")
            }
            success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Download failed", e)
            false
        }
    }

    companion object {
        internal fun allowAutomaticDownload(validated: Boolean, unmetered: Boolean) =
            validated && unmetered

        /** Today's model is about 65 MB; this leaves room for a bigger one without an app update. */
        internal const val MAX_MODEL_BYTES = 256L * 1024 * 1024

        /** False for -1, an unknown length: the transfer itself is counted then. */
        internal fun isTooLarge(bytes: Long) = bytes > MAX_MODEL_BYTES

        private const val TAG = "DepthModelManager"
        // softplus((0−0.343)·12) and softplus((1−0.343)·12) — the normalisation ends of the
        // iw3 mul_1 mapper above, precomputed.
        private val SOFTPLUS_MUL1_MIN = Math.log1p(Math.exp(-0.343 * 12.0)).toFloat()
        private val SOFTPLUS_MUL1_MAX = Math.log1p(Math.exp(0.657 * 12.0)).toFloat()
        private const val REMOTE_VERSION = "models-v1"
        private const val REL =
            "https://github.com/Xandir150/Xplayer2/releases/download/$REMOTE_VERSION"
        /** The description of the same release, with the hash of each file in it. */
        private const val RELEASE_API =
            "https://api.github.com/repos/Xandir150/Xplayer2/releases/tags/$REMOTE_VERSION"

        /** Bundled-asset filename for the default model (kept for the assets-resolution path). */
        const val MODEL_FILENAME = "midas_v21_small.tflite"

        private const val MODEL_PREFS = "lazy3d_model"
        private const val KEY_ACTIVE = "active"

        /** The model the user picked (TEMPORARY beta switch). Defaults to the fast MiDaS. */
        fun activeModel(context: Context): DepthModel {
            val name = context.getSharedPreferences(MODEL_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ACTIVE, null)
            // selectable filter: a persisted pick of a since-retired model (e.g. V_MODEL after
            // 1.0.10b5) silently falls back to MIDAS instead of resurrecting the stub.
            return DepthModel.values().firstOrNull { it.name == name && it.selectable }
                ?: DepthModel.MIDAS
        }

        fun setActiveModel(context: Context, m: DepthModel) {
            context.getSharedPreferences(MODEL_PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ACTIVE, m.name).apply()
        }

        /** Serializes ALL model downloads process-wide (instances are created ad hoc everywhere). */
        private val downloadMutex = Mutex()

        private const val KEY_REJECTED = "rejected_"
        private const val KEY_FETCHED = "fetched_"

        private val updateCheckClaimed = AtomicBoolean(false)

        /** Not tied to a screen: leaving one must not cancel a model that is on its way. */
        private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * In the background, on an unmetered network: fetch the model if there is none, and
         * otherwise look once per process for a newly published one. A check that could not
         * reach the server is made again at the next call; a failed transfer is not.
         */
        fun keepCurrent(context: Context) {
            val appContext = context.applicationContext
            updateScope.launch {
                val manager = DepthModelManager(appContext)
                if (!manager.canDownloadAutomatically() || manager.isBundled()) return@launch
                if (!manager.isCached()) {
                    // The same path as an update, so a file that does not load is remembered.
                    manager.update()
                } else if (updateCheckClaimed.compareAndSet(false, true)) {
                    if (manager.update() == DepthModelUpdate.Result.Unreachable) updateCheckClaimed.set(false)
                }
            }
        }

        /** TFLite flatbuffers carry the "TFL3" file identifier at bytes 4..7. */
        private fun hasTfliteMagic(f: File): Boolean = try {
            RandomAccessFile(f, "r").use { raf ->
                raf.seek(4)
                val b = ByteArray(4)
                raf.readFully(b)
                b[0] == 'T'.code.toByte() && b[1] == 'F'.code.toByte() &&
                        b[2] == 'L'.code.toByte() && b[3] == '3'.code.toByte()
            }
        } catch (_: Throwable) {
            false
        }
    }
}
