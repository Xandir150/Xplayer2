package com.teleteh.xplayer2.data.depth

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import com.teleteh.xplayer2.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
 */
class DepthModelManager(
    private val appContext: Context,
    val model: DepthModel = activeModel(appContext),
) {

    /**
     * A depth model the app can run.
     *  - [inputSize]  the model's square input (and output) resolution.
     *  - [gpuSafe]    false → never run on the TFLite GPU delegate (e.g. DA-V2's ViT outputs constant
     *                 garbage on Adreno GPU, TF #93476) — NPU(NNAPI)/CPU only.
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
            256, true, 1.0f, 0.90f, R.string.depth_model_label_midas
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
    private fun connection(allowMetered: Boolean): HttpURLConnection? {
        val url = URL(model.url)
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
     * otherwise brick Lazy 3D forever (it passes the size check on every retry, and if its size
     * matches the remote the update check never replaces it either). Next enable re-downloads.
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

    /**
     * Check whether the remote file is a different size than our cached copy. Returns
     * true if an update is available (or if the user has no copy at all). HEAD request.
     */
    suspend fun isUpdateAvailable(): Boolean = withContext(Dispatchers.IO) {
        if (isBundled()) return@withContext false // we trust the bundled copy
        if (!isCached()) return@withContext true
        try {
            val conn = connection(allowMetered = false) ?: return@withContext false
            conn.requestMethod = "HEAD"
            conn.connectTimeout = 5_000
            conn.readTimeout = 5_000
            conn.instanceFollowRedirects = true
            try {
                val remote = conn.contentLengthLong
                // An oversized file would only be refused by the download, so it is no update.
                remote > 0 && !isTooLarge(remote) && remote != cachedFile.length()
            } finally {
                conn.disconnect()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Update check failed: ${e.message}")
            false
        }
    }

    /** Re-download even if we already have a copy. Returns true on success. */
    suspend fun forceUpdate(progress: ProgressListener? = null): Boolean =
        downloadMutex.withLock { downloadInternal(progress, allowMetered = false) }

    private suspend fun downloadInternal(progress: ProgressListener?, allowMetered: Boolean): Boolean = withContext(Dispatchers.IO) {
        val target = cachedFile
        val tmp = File(target.parentFile, target.name + ".part")
        var success = false
        try {
            val conn = connection(allowMetered) ?: return@withContext false
            conn.requestMethod = "GET"
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = true
            var expected = -1L
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    Log.w(TAG, "Download HTTP $code for ${model.url}")
                    return@withContext false
                }
                val total = conn.contentLengthLong
                expected = total
                if (isTooLarge(total)) {
                    Log.w(TAG, "Refusing a $total byte model from ${model.url}")
                    return@withContext false
                }
                conn.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var sent = 0L
                        var lastReport = 0L
                        while (true) {
                            // A cancelled conversion should release the single-flight lock even
                            // while a long transfer is in progress, as soon as the read returns.
                            ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            // Counted as well as announced: a chunked reply states no length, and
                            // an endless one would otherwise fill the storage. The .part file is
                            // deleted by the catch below.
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
            ensureActive()
            if (tmp.length() < 1_000_000) {
                Log.w(TAG, "Downloaded file too small (${tmp.length()} bytes), discarding")
                tmp.delete()
                return@withContext false
            }
            // A truncated body or an HTML interstitial from a proxy can exceed 1 MB — never let
            // either replace a working model.
            if (expected > 0 && tmp.length() != expected) {
                Log.w(TAG, "Downloaded ${tmp.length()} of $expected bytes (truncated), discarding")
                tmp.delete()
                return@withContext false
            }
            if (!hasTfliteMagic(tmp)) {
                Log.w(TAG, "Downloaded file is not a TFLite flatbuffer, discarding")
                tmp.delete()
                return@withContext false
            }
            if (target.exists()) target.delete()
            success = tmp.renameTo(target)
            if (!success) {
                Log.w(TAG, "Failed to rename ${tmp.path} -> ${target.path}")
                tmp.delete()
            } else {
                Log.i(TAG, "Depth model downloaded: ${model.filename} ${target.length()} bytes")
            }
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Download failed", e)
            tmp.delete()
        }
        success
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

        private val updateCheckClaimed = AtomicBoolean(false)

        /** Claim the once-per-process update check — true for the first caller only. */
        fun claimUpdateCheck(): Boolean = updateCheckClaimed.compareAndSet(false, true)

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
