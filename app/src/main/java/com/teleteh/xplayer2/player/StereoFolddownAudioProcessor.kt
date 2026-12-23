package com.teleteh.xplayer2.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * In-app 5.1/7.1 → stereo fold-down, VLC-style.
 *
 * Why this exists: Media3 never downmixes PCM — a 6-channel stream (our FFmpeg extension decodes
 * AC-3/E-AC-3/DTS to genuine 6ch PCM) goes to a 6-channel AudioTrack and the ANDROID PLATFORM
 * folds it down on stereo outputs. That platform fold-down is quiet by design (center at −3 dB
 * plus overall anti-clip scaling), FFmpeg's dialnorm attenuation stacks on top, and several OEM
 * audio pipelines (Samsung with Dolby processing off, MTK builds) attenuate or drop the center
 * channel outright — and in a 5.1 movie mix the center IS the dialogue. Field reports: "speech
 * inaudible, only music and effects" / "everything too quiet" on phone speakers, while glasses
 * (no fold-down) sound fine. VLC avoids all of this by downmixing itself — so do we now.
 *
 * Activation is decided per configure(): only when the input is 5.1/7.1 16-bit PCM and nobody
 * downstream can use the surround channels. Two parties can, and either one stands this processor
 * down:
 *  * [multichannelSinkAvailable] — a real surround sink (HDMI / USB-DAC / dock reporting ≥6
 *    channels) is attached, and the untouched 6/8-channel stream reaches it exactly as before;
 *  * [spatializerWillRender] — spatial sound is on in the system and the platform will render
 *    this track on the headphones it is going out to (see [platformWillSpatialize]). Folding first would leave it a stereo pair and nothing to
 *    place.
 *
 * Neither is a blanket exemption: both are asked again at every configure(), so a route that stops
 * being able to use six channels gets the fold-down back.
 *
 * Mixing matrix (ITU-R BS.775 style, LFE omitted as per ATSC practice):
 *   L = FL + 0.707·FC + 0.707·Ls(+0.707·Lb for 7.1)
 *   R = FR + 0.707·FC + 0.707·Rs(+0.707·Rb for 7.1)
 * scaled by [MASTER_GAIN] (partial normalization: full 1/(1+2·0.707) normalization is what makes
 * platform downmixes so quiet; we accumulate in float and hard-clamp instead, trading rare
 * loud-peak saturation for dialogue you can actually hear).
 *
 * The subwoofer channel is left out unless the user asked for it ([subwoofer]): then it goes to both
 * sides at the level of a front speaker, on top of the finished mix, and a [PeakLimiter] makes room
 * for it. Without it the mix fits already and the limiter changes no sample.
 *
 * Channel order (both FFmpeg's native 5.1(side)/5.1(back) and AOSP's canonical order):
 *   6ch: FL FR FC LFE SL/BL SR/BR      8ch: FL FR FC LFE BL BR SL SR
 */
@UnstableApi
class StereoFolddownAudioProcessor(
    private val multichannelSinkAvailable: () -> Boolean,
    private val spatializerWillRender: (channelCount: Int, sampleRate: Int) -> Boolean =
        { _, _ -> false },
    private val subwoofer: () -> Boolean = { false },
) : BaseAudioProcessor() {

    private var limiter: PeakLimiter? = null
    private var lfeGain = 0f
    private var lfeStep = 0f

    /** True while a film with a subwoofer channel is made stereo here. Read from the main thread. */
    @Volatile
    var foldsSurround = false
        private set

    /**
     * True while surround goes on to the platform's spatialiser. A reset of the sink leaves it: the
     * next [configure] decides, and until then an error of the output is still looked at by it.
     */
    @Volatile
    var handsToSpatializer = false
        private set

    /** Told on the audio thread when [handsToSpatializer] changes. */
    var onHandOverChanged: () -> Unit = {}

    /** Channels of the 5.1 or 7.1 film the last [configure] saw, 0 for any other sound. */
    @Volatile
    var surroundChannels = 0
        private set

    @Volatile
    var surroundRate = 0
        private set

    /** As [surroundChannels], but kept while the sink is set up anew: what the film has. */
    @Volatile
    var filmSurroundChannels = 0
        private set

    override fun onFlush() {
        foldsSurround = isActive
        if (!isActive) return
        val rate = outputAudioFormat.sampleRate
        limiter = PeakLimiter(rate, 2)
        lfeStep = (LFE_GAIN / (rate * LFE_FADE_SECONDS)).toFloat()
        lfeGain = if (subwoofer()) LFE_GAIN else 0f
    }

    override fun onQueueEndOfStream() {
        // Asked again while the last frames still wait to be read: they must stay.
        val limiter = limiter?.takeIf { it.pending > 0 } ?: return
        val out = replaceOutputBuffer(limiter.pending * 4)
        limiter.finish(out)
        out.flip()
    }

    override fun onReset() {
        foldsSurround = false
        surroundChannels = 0
    }

    private fun handOver(toSpatializer: Boolean) {
        if (handsToSpatializer == toSpatializer) return
        handsToSpatializer = toSpatializer
        onHandOverChanged()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // A processor that stands aside is never flushed, so what it says of itself is set here:
        // all at once after the decision, because the main thread reads it at any time.
        // The sink's built-in chain (ToInt16PcmAudioProcessor) runs before user processors, so
        // 16-bit is what we should see; anything else — stay out of the way.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return standAside(0)
        }
        // Only the layouts we can fold correctly by position (see channel-order note above).
        // Rarer 3/4/5-channel layouts keep the pre-existing platform behavior.
        if (inputAudioFormat.channelCount != 6 && inputAudioFormat.channelCount != 8) {
            return standAside(0)
        }
        surroundRate = inputAudioFormat.sampleRate
        if (multichannelSinkAvailable()) {
            // A real surround sink is attached — hand the full multichannel stream through.
            return standAside(inputAudioFormat.channelCount)
        }
        if (spatializerWillRender(inputAudioFormat.channelCount, inputAudioFormat.sampleRate)) {
            // The platform will spatialise this track on the route it is going out on, and it
            // needs the surround channels to do it — folding here would hand it a stereo pair
            // and leave it nothing to place. Stand aside, exactly as for a real surround sink:
            // this is the same "somebody downstream can use all six" case, and the somebody is
            // the OS. Not a blanket removal — [platformWillSpatialize] asks about *this* format
            // on *this* route, so the moment the answer is no the fold-down is back.
            return standAside(inputAudioFormat.channelCount, toSpatializer = true)
        }
        foldsSurround = true
        handOver(false)
        surroundChannels = inputAudioFormat.channelCount
        filmSurroundChannels = surroundChannels
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
    }

    private fun standAside(surround: Int, toSpatializer: Boolean = false): AudioProcessor.AudioFormat {
        foldsSurround = false
        handOver(toSpatializer)
        surroundChannels = surround
        filmSurroundChannels = surround
        return AudioProcessor.AudioFormat.NOT_SET
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val inChannels = inputAudioFormat.channelCount
        val frames = inputBuffer.remaining() / (2 * inChannels)
        if (frames == 0) return
        val limiter = limiter ?: return
        val lfeWanted = if (subwoofer()) LFE_GAIN else 0f
        val out = replaceOutputBuffer(frames * 2 * 2)
        val src = inputBuffer.asShortBuffer()
        var base = 0
        repeat(frames) {
            val fl = src.get(base).toFloat()
            val fr = src.get(base + 1).toFloat()
            val fc = src.get(base + 2).toFloat() * SIDE_GAIN
            // Turned on or off during a film it fades, a step would be heard as a click.
            if (lfeGain != lfeWanted) {
                lfeGain = if (lfeGain < lfeWanted) minOf(lfeWanted, lfeGain + lfeStep) else maxOf(lfeWanted, lfeGain - lfeStep)
            }
            val lfe = src.get(base + 3).toFloat() * lfeGain * MASTER_GAIN
            var l = fl + fc + src.get(base + 4).toFloat() * SIDE_GAIN
            var r = fr + fc + src.get(base + 5).toFloat() * SIDE_GAIN
            if (inChannels == 8) {
                l += src.get(base + 6).toFloat() * SIDE_GAIN
                r += src.get(base + 7).toFloat() * SIDE_GAIN
            }
            limiter.put(0, clampToShort(l * MASTER_GAIN) + lfe)
            limiter.put(1, clampToShort(r * MASTER_GAIN) + lfe)
            limiter.next(out)
            base += inChannels
        }
        inputBuffer.position(inputBuffer.position() + frames * 2 * inChannels)
        out.flip()
    }

    private fun clampToShort(v: Float): Short =
        v.coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat()).toInt().toShort()

    companion object {
        private const val SIDE_GAIN = 0.7071f   // −3 dB for center + surrounds
        private const val LFE_GAIN = 1f
        private const val LFE_FADE_SECONDS = 0.05
        private const val MASTER_GAIN = 0.59f   // partial normalization — see class doc

        /**
         * True when any attached audio output can take a ≥6-channel PCM stream — the "real
         * surround rig" cases where passthrough is what the user wants.
         *
         * The burden of proof differs by transport:
         *  - HDMI / ARC / eARC: an empty channel-count list means "unspecified/flexible" and IS
         *    treated as capable — TVs and AV receivers legitimately negotiate that way.
         *  - USB / dock: capable ONLY if the device EXPLICITLY reports ≥6 channels. XR glasses
         *    (RayNeo/XREAL/VITURE) are USB audio with a plain stereo DAC, and many of them ship
         *    descriptors with no channel counts at all. Treating "empty" as capable here handed
         *    the 6-ch stream to the platform fold-down — the exact quiet-center/no-dialogue OEM
         *    path this processor exists to replace (field report: RayNeo Air 4 Pro on a Samsung
         *    S20 Ultra, Russian dialogue inaudible; randomly OK when USB enumeration lost the
         *    race and the glasses weren't visible yet at configure time). Stereo-by-default is
         *    the safe side of that race: a genuine USB surround DAC that reports nothing loses
         *    passthrough, but keeps correct, audible audio.
         *
         * Phone speakers, Bluetooth and wired headsets are stereo by definition — for them (and
         * stereo USB glasses) the fold-down activates.
         */
        fun multichannelSinkAvailable(context: Context): Boolean {
            val am = context.getSystemService(AudioManager::class.java) ?: return false
            return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { d ->
                val explicitlyMultichannel = d.channelCounts.any { it >= 6 }
                when (d.type) {
                    AudioDeviceInfo.TYPE_HDMI,
                    AudioDeviceInfo.TYPE_HDMI_ARC,
                    -> explicitlyMultichannel || d.channelCounts.isEmpty()
                    AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_ACCESSORY,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_DOCK,
                    -> explicitlyMultichannel
                    else ->
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            d.type == AudioDeviceInfo.TYPE_HDMI_EARC &&
                            (explicitlyMultichannel || d.channelCounts.isEmpty())
                }
            }
        }

        /**
         * The output channel mask a [channelCount] of decoded PCM would be played with, or null
         * for a count this processor has no business speaking for.
         *
         * Only the two layouts [onConfigure] already accepts: the mask is what the platform is
         * asked about, so answering for a layout we would not pass through anyway could only
         * produce a yes we then ignore.
         */
        fun spatialChannelMask(channelCount: Int): Int? = when (channelCount) {
            6 -> AudioFormat.CHANNEL_OUT_5POINT1
            8 -> AudioFormat.CHANNEL_OUT_7POINT1_SURROUND
            else -> null
        }

        /**
         * True when the user has spatial sound switched on and the platform's spatialiser will
         * render this track on the headphones it is going out to — the glasses are such
         * headphones. Any doubt or failure is a no, and the film is mixed to stereo here.
         *
         * Headphones only: on the phone's own speakers the platform may offer the same, but there
         * our mix is what keeps speech audible, and the loudness the owner approved stands on it.
         *
         * Measured on the owner's XREAL Air 2 Pro on a Galaxy S23 Ultra: the glasses enumerate as
         * `TYPE_USB_HEADSET` and the platform says it can spatialise 5.1 on them. It does not turn
         * the scene with the head: the glasses' motion sensors are not known to it.
         *
         * Asked fresh every time: the answer depends on the current route and the system setting.
         */
        fun platformWillSpatialize(context: Context, channelCount: Int, sampleRate: Int): Boolean {
            // Spatializer arrived in 12L.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) return false
            val mask = spatialChannelMask(channelCount) ?: return false
            return try {
                val am = context.getSystemService(AudioManager::class.java) ?: return false
                val spatializer = am.spatializer
                // `isEnabled` is the user's switch in system settings, `isAvailable` is whether
                // the current output can be spatialised at all.
                if (!spatializer.isEnabled || !spatializer.isAvailable) return false
                // The same attributes the player builds its ExoPlayer with.
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(mask)
                    .build()
                playsIntoHeadphones(am, attributes) && spatializer.canBeSpatialized(attributes, format)
            } catch (_: Throwable) {
                false
            }
        }

        /** Where media goes now; before Android 13 only what is connected can be asked. */
        private fun playsIntoHeadphones(am: AudioManager, attributes: AudioAttributes): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val route = am.getAudioDevicesForAttributes(attributes)
                route.isNotEmpty() && route.all { isHeadphones(it.type) }
            } else {
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isHeadphones(it.type) }
            }

        /** XR glasses are a USB headset or a USB device. */
        fun isHeadphones(deviceType: Int): Boolean = when (deviceType) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            -> true
            else -> false
        }
    }
}
