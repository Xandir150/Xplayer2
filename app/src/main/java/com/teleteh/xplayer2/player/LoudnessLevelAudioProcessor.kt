package com.teleteh.xplayer2.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow

/**
 * What the sound of a film goes through, in this order: surround becomes stereo, and only then is
 * the film brought to the common loudness, as measured on what is really heard.
 */
@UnstableApi
internal fun filmSound(
    fold: StereoFolddownAudioProcessor, level: LoudnessLevelAudioProcessor,
): Array<AudioProcessor> {
    // Configured in this order, so the fold has decided before the level is asked.
    level.takesSurround = { fold.handsToSpatializer }
    return arrayOf(fold, level)
}

/**
 * Brings quiet films up to the loudness of the others.
 *
 * Films differ a lot: a 5.1 cinema mix folded to stereo was measured 16 dB under a stereo film
 * from the same server, and one boost for all of them cannot make up for that. This measures the
 * film while it plays ([LoudnessMeter]) and raises it towards [TARGET_LUFS], never lowers it.
 * Peaks that would go over full scale are turned down smoothly a few milliseconds ahead, so a loud
 * scene is not distorted. A film that is loud enough passes through with every sample unchanged.
 *
 * Runs after [StereoFolddownAudioProcessor]. Surround that goes on to the platform's spatialiser
 * is measured and raised too, every speaker by the same amount. Surround that goes on to a
 * receiver is left alone: there the volume is the receiver's.
 *
 * All raises kept here are as our stereo mix would need them. Every speaker of surround gets
 * [MIX_DOWN_DB] less, what the mix takes off all of them, so both ways have the same limits and a
 * loud film is as loud through the spatialiser as mixed here. This counts on the spatialiser
 * passing a speaker on at the level it came.
 */
@UnstableApi
class LoudnessLevelAudioProcessor(private val log: (String) -> Unit = {}) : BaseAudioProcessor() {

    private var meter: LoudnessMeter? = null
    private var limiter: PeakLimiter? = null

    /** What the film as a whole is raised by, dB. */
    private var filmDb = 0.0

    /** The most the scene of the moment may be raised by: a shot does not lower the talk after it for long. */
    private var sceneDb = MAX_GAIN_DB
    private var gain = 1f
    private var gainNow = 1f
    private var glide = 0f
    private var settled = false

    @Volatile private var startOver = false

    /** Whether 5.1 and 7.1 that reach this processor are to be raised, see [filmSound]. */
    internal var takesSurround: () -> Boolean = { false }

    /** What the film was raised by when the sound changed between stereo and surround. */
    private var carriedDb = 0.0

    /**
     * A film that was fully measured keeps its raise after a switch between the mix and surround,
     * until the new measurement has heard as much.
     */
    private var held = false

    /** What the sound of this shape gets less than [filmDb] says, dB. */
    private var downDb = 0.0

    /** The user's boost for surround: the system's effect for it raises the front pair only. */
    @Volatile
    var surroundBoostDb = 0.0

    private var boostDb = 0.0

    /** Another sound track: it is measured from the beginning. */
    fun startOver() {
        startOver = true
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && takes(inputAudioFormat.channelCount)) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }

    private fun takes(channels: Int) =
        channels in 1..2 || (channels == 6 || channels == 8) && takesSurround()

    override fun onFlush() {
        if (!isActive) return
        val rate = inputAudioFormat.sampleRate
        val channels = inputAudioFormat.channelCount
        // A jump in the film, or sound of another shape, keeps what is known about the film.
        // So does a reset: the sink is reset when the sound goes over to another output.
        val known = meter
        downDb = if (channels > 2) MIX_DOWN_DB else 0.0
        boostDb = if (channels > 2) surroundBoostDb else 0.0
        if (known != null && (known.channels > 2) == (channels > 2)) {
            known.flush(rate, channels)
        } else {
            // Our stereo mix and the surround itself are not measured on one scale: the film is
            // measured anew. Until then it keeps the raise it has.
            if (known != null && known.heardSeconds >= PROOF_TO) held = true
            carriedDb = filmDb
            settled = held
            meter = LoudnessMeter(rate, channels)
        }
        level(minOf(filmDb, sceneDb))
        // A hit in the subwoofer channel turns down that channel only, not the talk.
        limiter = PeakLimiter(rate, channels, apart = if (channels > 2) LFE_CHANNEL else -1)
        glide = (1.0 / (rate * GLIDE_SECONDS)).toFloat()
        gainNow = gain
    }

    override fun onQueueEndOfStream() {
        // Asked again while the last frames still wait to be read: they must stay.
        val limiter = limiter?.takeIf { it.pending > 0 } ?: return
        val out = replaceOutputBuffer(limiter.pending * 2 * inputAudioFormat.channelCount)
        limiter.finish(out)
        out.flip()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        val frames = inputBuffer.remaining() / (2 * channels)
        if (frames == 0) return
        if (startOver) {
            startOver = false
            meter = LoudnessMeter(inputAudioFormat.sampleRate, channels)
            filmDb = 0.0
            carriedDb = 0.0
            held = false
            level(0.0)
            settled = false
        }
        val meter = meter ?: return
        val limiter = limiter ?: return
        // Changed during the film, it glides like any other step.
        val boost = if (channels > 2) surroundBoostDb else 0.0
        if (boost != boostDb) {
            boostDb = boost
            level(minOf(filmDb, sceneDb))
        }
        val out = replaceOutputBuffer(frames * 2 * channels)
        val src = inputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        var i = 0
        repeat(frames) {
            // Each step is spread out, or it would be heard as a click.
            if (gainNow != gain) {
                gainNow += (gain - gainNow) * glide
                if (abs(gainNow - gain) < 1e-4f) gainNow = gain
            }
            for (c in 0 until channels) {
                val s = src.get(i++).toFloat()
                meter.add(c, s / FULL_SCALE)
                limiter.put(c, s * gainNow)
            }
            limiter.next(out)
            if (meter.endFrame()) follow(meter)
        }
        inputBuffer.position(inputBuffer.position() + frames * 2 * channels)
        out.flip()
    }

    /** Ten times a second of sound: one step towards the gain the film needs. */
    private fun follow(meter: LoudnessMeter) {
        if (meter.heardSeconds < FIRST_SECONDS) return
        val loudness = meter.loudness() ?: return
        // The first seconds are often quieter than the film: the full raise takes some proof.
        val proof = ((meter.heardSeconds - PROOF_FROM) / (PROOF_TO - PROOF_FROM)).coerceIn(0.0, 1.0)
        val most = maxOf(EARLY_GAIN_DB + (MAX_GAIN_DB - EARLY_GAIN_DB) * proof, carriedDb)
        val wantedDb = minOf(TARGET_LUFS - loudness + downDb, most).coerceAtLeast(0.0)
        if (meter.heardSeconds >= PROOF_TO) held = false
        // A kept level stands still: a few seconds after a switch say little about the film.
        if (!held) {
            val up = if (settled) SLOW_UP_DB else FIRST_UP_DB
            filmDb = wantedDb.coerceIn(filmDb - DOWN_DB, filmDb + up)
        }
        // A scene that is loud by itself is not raised beyond what loud scenes have.
        sceneDb = (TARGET_LUFS + LOUD_SCENE_LU - meter.sceneLoudness() + downDb).coerceIn(0.0, MAX_GAIN_DB)
            .coerceIn(sceneDb - SCENE_DOWN_DB, sceneDb + SCENE_UP_DB)
        level(minOf(filmDb, sceneDb))
        if (!settled && proof == 1.0 && abs(filmDb - wantedDb) < 0.01) {
            settled = true
            log("The film is at %.1f LUFS, raised by %.1f dB".format(java.util.Locale.ROOT, loudness, filmDb - downDb))
        }
    }

    private fun level(raise: Double) {
        val db = raise - downDb + boostDb
        gain = if (db == 0.0) 1f else 10.0.pow(db / 20).toFloat()
    }

    companion object {
        /** Where a normally mastered film stands on a phone. */
        const val TARGET_LUFS = -16.0

        /** More would mostly bring up noise. */
        const val MAX_GAIN_DB = 15.0

        private const val GLIDE_SECONDS = 0.05
        private const val FULL_SCALE = 32768f
        private const val FIRST_SECONDS = 2.0
        /** How much lower than the surround it was made of our stereo mix stands. */
        private const val MIX_DOWN_DB = 4.6
        private const val LFE_CHANNEL = 3
        private const val EARLY_GAIN_DB = 9.0
        private const val PROOF_FROM = 10.0
        private const val PROOF_TO = 30.0
        private const val LOUD_SCENE_LU = 6.0

        // For each tenth of a second.
        private const val FIRST_UP_DB = 0.6
        private const val SLOW_UP_DB = 0.05
        private const val DOWN_DB = 0.3
        private const val SCENE_DOWN_DB = 2.0
        private const val SCENE_UP_DB = 0.5
    }
}

/**
 * Keeps the peaks within 16 bits. It sees [AHEAD_SECONDS] ahead, so the gain is already down when
 * the peak comes. The sound comes out later by the same time, which nobody can see on the lips.
 * All channels are turned down together, except [apart], which is turned down on its own.
 */
internal class PeakLimiter(sampleRate: Int, private val channels: Int, private val apart: Int = -1) {

    private val ahead = (sampleRate * AHEAD_SECONDS).toInt().coerceAtLeast(1)
    private val release = (1.0 / (sampleRate * RELEASE_SECONDS)).toFloat()
    private val delay = FloatArray(ahead * channels)

    private val together = Envelope()
    private val alone = if (apart in 0 until channels) Envelope() else null
    private var frame = 0L
    private var at = 0
    private val current = FloatArray(channels)

    /** Frames taken and not yet written. */
    var pending = 0
        private set

    fun put(channel: Int, sample: Float) {
        current[channel] = sample
    }

    /** After the last frame: writes the ones still held back. */
    fun finish(out: ByteBuffer) {
        current.fill(0f)
        repeat(ahead - 1) { next(out) }
        pending = 0
    }

    /** Takes the frame that was put, and writes the one from [ahead] - 1 frames before, if there is one. */
    fun next(out: ByteBuffer) {
        var peak = 0f
        for (c in 0 until channels) if (c != apart) peak = maxOf(peak, abs(current[c]))
        together.take(peak)
        alone?.take(abs(current[apart]))
        for (c in 0 until channels) delay[at * channels + c] = current[c]
        at = (at + 1) % ahead
        frame++

        if (pending < ahead - 1) {
            pending++
            return
        }
        val g = together.gain()
        val own = alone?.gain() ?: g
        for (c in 0 until channels) {
            val v = delay[at * channels + c] * if (c == apart) own else g
            out.putShort(Math.round(v).coerceIn(-32768, 32767).toShort())
        }
    }

    /** How far the peaks of one group of channels turn it down. */
    private inner class Envelope {
        // The least gain within the window: a queue of falling candidates.
        private val candidates = FloatArray(ahead)
        private val candidateAt = LongArray(ahead)
        private var head = 0
        private var size = 0

        private val smooth = FloatArray(ahead) { 1f }
        private var smoothSum = ahead.toDouble()
        private var held = 1f

        /** The peak of the frame that goes into the window at [at]. */
        fun take(peak: Float) {
            val need = if (peak > CEILING) CEILING / peak else 1f
            while (size > 0 && candidates[(head + size - 1) % ahead] >= need) size--
            if (size > 0 && candidateAt[head] <= frame - ahead) {
                head = (head + 1) % ahead
                size--
            }
            val tail = (head + size) % ahead
            candidates[tail] = need
            candidateAt[tail] = frame
            size++

            held = minOf(candidates[head], held + (1f - held) * release)
            // The last thousandth is one step: added in ever smaller parts it would never be reached.
            if (held > 0.999f && candidates[head] == 1f) held = 1f
            smoothSum += held - smooth[at]
            smooth[at] = held
            // Once in a round the sum is taken anew, so rounding never adds up.
            if (at == ahead - 1) smoothSum = smooth.sumOf { it.toDouble() }
        }

        fun gain() = minOf(1f, (smoothSum / ahead).toFloat())
    }

    companion object {
        const val AHEAD_SECONDS = 0.005
        private const val RELEASE_SECONDS = 0.15

        // Full scale itself: a sample that fits is not touched.
        private const val CEILING = 32768f
    }
}
