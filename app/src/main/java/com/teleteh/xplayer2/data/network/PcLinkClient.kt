package com.teleteh.xplayer2.data.network

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

// ---------------------------------------------------------------------------------------------
// Wire types
// ---------------------------------------------------------------------------------------------

/**
 * One decoded XPV1 video frame: an Annex-B access unit plus its flags and presentation timestamp.
 *
 * Not a data class on purpose — [payload] is a ByteArray, whose generated `equals` compares
 * identity; the tests round-trip frames, so value equality is written out by hand.
 */
class PcVideoFrame(val flags: Int, val ptsUs: Long, val payload: ByteArray) {

    val isIdr: Boolean get() = (flags and PcLinkProtocol.FLAG_IDR) != 0

    val hasCodecConfig: Boolean get() = (flags and PcLinkProtocol.FLAG_CODEC_CONFIG) != 0

    /**
     * The payload is an audio chunk (§3.3), not an Annex-B access unit.
     *
     * On such a frame the IDR/codec-config bits are reserved and meaningless — [isIdr] and
     * [hasCodecConfig] must never be consulted without checking this first, which is why the
     * reader routes on this bit before anything else looks at the frame.
     */
    val isAudio: Boolean get() = (flags and PcLinkProtocol.FLAG_AUDIO) != 0

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PcVideoFrame) return false
        return flags == other.flags && ptsUs == other.ptsUs && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int =
        (flags * 31 + ptsUs.hashCode()) * 31 + payload.contentHashCode()

    override fun toString(): String = "PcVideoFrame(flags=$flags, ptsUs=$ptsUs, len=${payload.size})"
}

/** One decoder the client advertises in `hello`, ordered by client preference. */
data class PcCodecCapability(
    val mime: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxFps: Int
)

/**
 * What this phone can play, advertised as `hello.audio` (§2.1).
 *
 * Presence of this object is the whole audio gate: a `hello` without it tells the server this
 * client predates audio, and the server then MUST NOT announce `config.audio` nor send a single
 * `0x04` frame. Sending it therefore means both "I can play this" and "send it to me".
 *
 * @param codecs most-preferred first; v1 defines only `pcm_s16le`.
 * @param rates sample rates we can play, most-preferred first.
 * @param channels the MAXIMUM channel count we can output — the server downmixes to fit.
 */
data class PcAudioCapability(
    val codecs: List<String>,
    val rates: List<Int>,
    val channels: Int
)

/**
 * The negotiated audio stream format from `config.audio` (§2.2) — the single wire truth for "is
 * audio flowing and in what format". Absent ⇔ no audio until a later `config` says otherwise.
 */
data class PcAudioFormat(
    val codec: String,
    val rate: Int,
    val channels: Int
) {
    /** Bytes per sample-frame; a chunk's length must be a whole number of these. */
    val bytesPerFrame: Int get() = channels * PcLinkProtocol.PCM_S16_BYTES

    val bytesPerSecond: Int get() = rate * bytesPerFrame

    /** Bytes of PCM holding [ms] milliseconds, rounded to whole sample-frames. */
    fun bytesForMs(ms: Int): Int = (rate * ms / 1000) * bytesPerFrame

    fun msForBytes(bytes: Int): Int =
        if (bytesPerSecond == 0) 0 else (bytes.toLong() * 1000L / bytesPerSecond).toInt()
}

/** `config.packing`: how the two eyes of an `"sbs"` frame are packed. */
enum class PcLinkPacking(val wire: String) {
    /** Each eye has its full width: the desktop is half the frame. */
    FULL("full"),

    /** Both eyes are squeezed into the desktop's own width: the desktop has the frame's shape. */
    HALF("half");

    companion object {
        fun of(wire: String): PcLinkPacking? =
            wire.trim().lowercase().let { name -> entries.firstOrNull { it.wire == name } }
    }
}

/**
 * The server's `config` message: the format of the video stream that follows, the geometry of the
 * virtual canvas, and the one-shot [videoToken] admitting our video connection.
 */
data class PcLinkStreamConfig(
    val mime: String,
    val width: Int,
    val height: Int,
    val fps: Float,
    /** `"sbs"` (packed left|right) or `"mono"`. Anything else is a protocol error. */
    val stereo: String,
    val canvasAngularWidthDeg: Float,
    val canvasDistanceM: Float,
    /** 64 lowercase hex chars = the 32 raw token bytes of the video preamble. */
    val videoToken: String,
    /**
     * The audio stream that accompanies this video, or null when the server is sending none —
     * either because it can't, because the user muted it on either end, or because it predates
     * audio entirely. Null must behave exactly like the pre-audio client did.
     */
    val audio: PcAudioFormat? = null,
    /**
     * Input passthrough on this session (§2.19.1), or null for "send none".
     *
     * The authoritative half of the negotiation, and null is by far the common answer: a server
     * includes it **iff** its operator enabled input *and* the session negotiated `encryption` ≥ 2,
     * so every plaintext session, every session with the switch off and every server built before
     * §2.19 leaves it out. Presence is the only cue this client has to enable its input UI.
     *
     * Repeated on every `config` while input is live, so a stereo switch or a mute does not
     * silently retract it — which also means its *disappearance* from a later `config` is the
     * operator switching input off, and is acted on as such.
     */
    val input: PcInputOffer? = null,
    /**
     * How a side-by-side pair is packed, or null when the server does not say (every server before
     * the field) or says something this app does not know. Null keeps the guess from the frame's
     * shape. Only ever set with `"sbs"`.
     */
    val packing: PcLinkPacking? = null,
    /** Where the PC sends the media over UDP from, or null for "over TCP" (§3.6). */
    val udp: PcUdpOffer? = null
) {
    val isSbs: Boolean get() = stereo == PcLinkProtocol.STEREO_SBS
}

/**
 * The credentials one session authenticates with: this phone's long-term identity and the stored
 * pairings to offer the server's proof against, most-likely-first.
 *
 * Resolved fresh for every connection attempt (see [PcLinkClient]'s `authProvider`) because the
 * store can change underneath a reconnect loop — the user forgetting the PC, or re-pairing it from
 * the connect screen, must take effect on the next attempt rather than at the next app launch.
 */
class PcLinkAuth(
    val identity: PcLinkPairingCrypto.Identity,
    val candidates: List<PcLinkPairing>,
    /**
     * Where a [PairingEffect.Persist] out of `auth_ok` goes — the §2.18.7 encryption pin, and the
     * only thing this path ever writes. Called on [Dispatchers.IO] before the session proceeds.
     *
     * It exists because this is the client's *only* chance to record the pin for a pairing whose
     * ceremony ran against a version-1 PC: that ceremony selected 1, so nothing but a later
     * reconnect can ever raise it. A phone that skipped this would re-open the downgrade window on
     * every single connection, which is exactly the hole §2.18.7 layer 3 exists to close.
     */
    val persist: (PairingEffect.Persist) -> Unit = {}
)

/** One desktop window on the canvas, from the server's `windows` message. */
data class PcLinkWindow(
    val id: Long,
    val title: String,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val depth: Float
)

/** A control-channel message we understand. Everything else parses to [Unknown] and is ignored. */
sealed class PcControlMessage {
    data class Config(val config: PcLinkStreamConfig) : PcControlMessage()
    data class Windows(val windows: List<PcLinkWindow>) : PcControlMessage()
    data class Ping(val tUs: Long) : PcControlMessage()
    data class Pong(val tUs: Long) : PcControlMessage()

    /** The 3D settings and whether they apply right now (§2.20.2) — the sliders' only truth. */
    data class Depth(val state: PcDepthState) : PcControlMessage()

    /** The PC's own figures for the stream (§2.21), about once a second while video flows. */
    data class Stats(val stats: PcStreamStats) : PcControlMessage()

    /** The motors of game controller [i], 0..255 each. It holds until the next one, a second at most. */
    data class PadRumble(val i: Int, val low: Int, val high: Int) : PcControlMessage()

    /** The color of a controller's light, 0xRRGGBB. */
    data class PadLight(val i: Int, val color: Int) : PcControlMessage()

    /** How often the PC wants to hear how a controller moves; 0 for not at all. */
    data class PadMotion(val i: Int, val hz: Int) : PcControlMessage()

    /** Whether the PC sends less than full quality because of the link. After each connect and on a change. */
    data class Link(val low: Boolean) : PcControlMessage()

    /** A known-syntax line whose `type` we don't implement (or a known type with bad fields). */
    object Unknown : PcControlMessage()
}

// ---------------------------------------------------------------------------------------------
// Pure protocol layer (no sockets, no Android UI — directly unit-testable)
// ---------------------------------------------------------------------------------------------

/**
 * Encoding/decoding for the XPlayer PC Link wire protocol v1 (`protocol.md`), kept deliberately
 * free of sockets so every rule below is exercised by JVM unit tests.
 *
 * Mirrors the reference Rust implementation (`crates/xpl-proto`): the same 8 MiB payload cap, the
 * same resync-by-rescanning behaviour ([PcVideoFrameParser]), the same 256 KiB control-line cap
 * ([PcLinkLineSplitter]), the same permissive hex token decode, and the same forward-compatibility
 * rule — unknown message types and unknown fields inside known types are ignored, never fatal.
 */
object PcLinkProtocol {

    /** The only wire protocol version this client speaks. */
    const val PROTOCOL_VERSION = 1

    /**
     * What `hello` calls this client family (§2.1).
     *
     * Optional and additive: it grants nothing and must not affect negotiation. It exists so a
     * PC-side UI can offer something that only applies to one client family.
     */
    const val PLATFORM = "android"

    // --- video framing (§3) ---

    /** Frame magic, "XPV1". */
    val MAGIC = byteArrayOf(0x58, 0x50, 0x56, 0x31)

    /** magic + flags + len + pts_us. */
    const val HEADER_LEN = 17

    /** Payload is an IDR (sync) frame. */
    const val FLAG_IDR = 0x01

    /** Payload starts with codec configuration (VPS/SPS/PPS). */
    const val FLAG_CODEC_CONFIG = 0x02

    /**
     * Payload is an audio chunk (§3.3) rather than an access unit.
     *
     * Strictly negotiation-gated: the server sends this only to a client whose `hello` carried
     * [PcAudioCapability]. That gate is not politeness — a client that fed these to its video
     * decoder would collapse into an IDR-request/decoder-reset loop (audio-design §4).
     */
    const val FLAG_AUDIO = 0x04

    /** Reserved for client→server microphone audio (§3.4). This client never sends it. */
    const val FLAG_MIC = 0x08

    /** Maximum accepted payload: frames declaring more are corruption (protocol v1 cap). */
    const val MAX_PAYLOAD_LEN = 8 * 1024 * 1024

    // --- audio (§3.3) ---

    /** The only audio codec v1 defines: interleaved little-endian signed 16-bit linear PCM. */
    const val AUDIO_CODEC_PCM_S16LE = "pcm_s16le"

    const val PCM_S16_BYTES = 2

    /**
     * A server MUST NOT put more than this much audio in one frame; longer chunks are content
     * errors we discard without resyncing (the header was valid — this is not corruption).
     */
    const val MAX_AUDIO_CHUNK_MS = 100

    // --- video preamble (§3.1) ---

    /** Frame magic of a sealed video connection, "XPV2" (§3.5). */
    val SEALED_MAGIC = byteArrayOf(0x58, 0x50, 0x56, 0x32)

    /** Video-connection preamble magic, "XPVT" — deliberately distinct from [MAGIC]. */
    val PREAMBLE_MAGIC = byteArrayOf(0x58, 0x50, 0x56, 0x54)

    const val TOKEN_LEN = 32
    const val TOKEN_HEX_LEN = 2 * TOKEN_LEN
    const val PREAMBLE_LEN = 4 + TOKEN_LEN

    // --- control channel (§2) ---

    /** Reference implementation's control line cap; longer lines are dropped. */
    const val MAX_LINE_LEN = 256 * 1024

    /** The extra screen of a PC that was told no `eye`. */
    val DEFAULT_EYE = 1920 to 1080

    const val STEREO_SBS = "sbs"
    const val STEREO_MONO = "mono"

    /**
     * The `hello` line (client → server), terminated by `\n`.
     *
     * Field names are normative — `clientName`, `protocolVersion`, `codecs[].mime/maxWidth/
     * maxHeight/maxFps` — and [codecs] is ordered most-preferred-first.
     */
    fun helloLine(
        clientName: String,
        codecs: List<PcCodecCapability>,
        protocolVersion: Int = PROTOCOL_VERSION,
        /**
         * What we can play, or null to ask for a silent session. Omitting the field is what tells
         * a server "this client predates audio" — so it is the one knob that keeps the stream
         * byte-identical to the pre-audio wire.
         */
        audio: PcAudioCapability? = null,
        /**
         * What this phone could drive the PC with (§2.19.1) — an advisory hint, on by default
         * because every Android phone qualifies: the remote's touchpad view is a pointer with no
         * mouse plugged in, and the IME is the text path with no keyboard.
         *
         * It rides the plaintext handshake, so it authorizes nothing and cannot: input is granted
         * only by `config.input`, which a server sends only on an encrypted session. What it buys
         * is the PC's UI being able to offer its "let this phone control me" switch at all, which
         * it cannot do for a phone that never said it had anything to drive with.
         */
        input: PcInputOffer? = PcLinkInputProtocol.CLIENT_OFFER,
        /**
         * Whether this client shows 3D controls and acts on `depth` messages (§2.20.1). Optional
         * and additive: absent — or false, which the server treats the same — means the server
         * never sends `depth`, byte-for-byte what a client built before the section saw. The
         * remote's sliders draw only from `depth`, so a `hello` without this has no sliders.
         */
        depth: Boolean = true,
        /** Same shape for `stats` (§2.21): asked for, or never sent. */
        stats: Boolean = true,
        /** And for `link`: whether this client shows that the PC had to lower the quality. */
        link: Boolean = true,
        /** And for the media over UDP (§3.6), which the PC grants or not. */
        udp: Boolean = true,
        /** Width and height of what the glasses show to one eye (§2.1); null when not known. */
        eye: Pair<Int, Int>? = null
    ): String {
        val arr = JSONArray()
        for (c in codecs) {
            arr.put(
                JSONObject()
                    .put("mime", c.mime)
                    .put("maxWidth", c.maxWidth)
                    .put("maxHeight", c.maxHeight)
                    .put("maxFps", c.maxFps)
            )
        }
        val obj = JSONObject()
            .put("type", "hello")
            .put("clientName", clientName)
            .put("protocolVersion", protocolVersion)
            .put("platform", PLATFORM)
            .put("codecs", arr)
        if (audio != null) {
            obj.put(
                "audio",
                JSONObject()
                    .put("codecs", JSONArray().also { a -> audio.codecs.forEach(a::put) })
                    .put("rates", JSONArray().also { a -> audio.rates.forEach(a::put) })
                    .put("channels", audio.channels)
            )
        }
        if (input != null) obj.put("input", input.toJson())
        // Only ever `true`: the `gate` vectors make `false` and absent the same answer, so there is
        // nothing a `false` could say that leaving the field out does not.
        if (depth) obj.put("depth", true)
        if (stats) obj.put("stats", true)
        if (link) obj.put("link", true)
        if (udp) obj.put("udp", JSONObject().put("v", PcLinkUdp.VERSION))
        // Last, where the servers' own vectors have it.
        if (eye != null) obj.put("eye", JSONArray().put(eye.first).put(eye.second))
        return obj.toString() + "\n"
    }

    /**
     * The `set_audio` line (client → server, §2.17): mute or unmute the audio stream at the source,
     * and optionally re-offer what this phone can play.
     *
     * Idempotent, and acknowledged only by the server re-sending `config` with (or without) its
     * `audio` field — there is no dedicated ack. Muting on the wire rather than locally is what
     * saves the 1.5 Mbit/s; the client gates locally as well so the button feels instant.
     *
     * [audio] is the **late offer**: the same object `hello` carries, sent again because this
     * phone's output route has changed since. A session whose `hello` could not describe an output
     * — glasses being plugged in at that exact moment — would otherwise be video-only until the
     * user tore it down and built another one, which is the field bug this exists for. Additive:
     * a server that predates the field ignores it and reads the message as the mute switch it
     * already was, so it is always safe to send.
     */
    fun setAudioLine(enabled: Boolean, audio: PcAudioCapability? = null): String =
        JSONObject().put("type", "set_audio").put("enabled", enabled).also { obj ->
            if (audio != null) {
                obj.put(
                    "audio",
                    JSONObject()
                        .put("codecs", JSONArray().also { a -> audio.codecs.forEach(a::put) })
                        .put("rates", JSONArray().also { a -> audio.rates.forEach(a::put) })
                        .put("channels", audio.channels)
                )
            }
        }.toString() + "\n"

    /** The `idr` line (client → server): "make the next frame a sync frame". */
    fun idrLine(): String = JSONObject().put("type", "idr").toString() + "\n"

    /**
     * The `glasses` line (client → server, §2.16): what the viewer's glasses are displaying.
     *
     * Advisory and additive — a server that predates it ignores the whole message under §2's
     * forward-compatibility rule, so this can be sent unconditionally. The spelling is "3d"/"2d"
     * because it describes the *panel*, not the stream: a mono stream going to glasses in 3D is
     * the ordinary case, and `config.stereo` is what describes the bytes.
     */
    fun glassesLine(is3d: Boolean): String =
        JSONObject().put("type", "glasses").put("mode", if (is3d) "3d" else "2d").toString() + "\n"

    /** The `ping` line. [tUs] is our own monotonic clock; the peer echoes it back verbatim. */
    fun pingLine(tUs: Long): String =
        JSONObject().put("type", "ping").put("t_us", tUs).toString() + "\n"

    /** The `pong` reply, echoing the peer's [tUs] unchanged (it is never interpreted). */
    fun pongLine(tUs: Long): String =
        JSONObject().put("type", "pong").put("t_us", tUs).toString() + "\n"

    /**
     * Parses one control line. Malformed JSON returns null (a protocol error the caller may treat
     * as fatal); a well-formed line whose `type` we don't know — or a known type with missing or
     * non-numeric fields — returns [PcControlMessage.Unknown], which callers ignore.
     */
    fun parseControlLine(line: String): PcControlMessage? {
        val obj = try { JSONObject(line.trim()) } catch (_: Exception) { return null }
        return when (obj.optString("type")) {
            "config" -> parseConfig(obj)?.let { PcControlMessage.Config(it) } ?: PcControlMessage.Unknown
            "windows" -> parseWindows(obj)?.let { PcControlMessage.Windows(it) }
                ?: PcControlMessage.Unknown
            "ping" -> readU64(obj, "t_us")?.let { PcControlMessage.Ping(it) } ?: PcControlMessage.Unknown
            "pong" -> readU64(obj, "t_us")?.let { PcControlMessage.Pong(it) } ?: PcControlMessage.Unknown
            "depth" -> PcLinkDepthProtocol.parseDepth(obj)?.let { PcControlMessage.Depth(it) }
                ?: PcControlMessage.Unknown
            "stats" -> PcLinkDepthProtocol.parseStats(obj)?.let { PcControlMessage.Stats(it) }
                ?: PcControlMessage.Unknown
            "pad_rumble" -> parsePadRumble(obj) ?: PcControlMessage.Unknown
            "pad_light" -> parsePadLight(obj) ?: PcControlMessage.Unknown
            "pad_motion" -> parsePadMotion(obj) ?: PcControlMessage.Unknown
            // Its optional `reason` says why, which the sign in the glasses has no words for.
            "link" -> when (obj.opt("quality")) {
                "low" -> PcControlMessage.Link(low = true)
                "full" -> PcControlMessage.Link(low = false)
                else -> PcControlMessage.Unknown
            }
            else -> PcControlMessage.Unknown
        }
    }

    private fun readByte(obj: JSONObject, name: String): Int? = (obj.opt(name) as? Int)?.takeIf { it in 0..255 }

    private fun parsePadRumble(obj: JSONObject): PcControlMessage.PadRumble? = PcControlMessage.PadRumble(
        readByte(obj, "i") ?: return null, readByte(obj, "lo") ?: return null, readByte(obj, "hi") ?: return null
    )

    private fun parsePadLight(obj: JSONObject): PcControlMessage.PadLight? {
        val i = readByte(obj, "i") ?: return null
        val (r, g, b) = listOf("r", "g", "b").map { readByte(obj, it) ?: return null }
        return PcControlMessage.PadLight(i, (r shl 16) or (g shl 8) or b)
    }

    private fun parsePadMotion(obj: JSONObject): PcControlMessage.PadMotion? = PcControlMessage.PadMotion(
        readByte(obj, "i") ?: return null, (obj.opt("hz") as? Int)?.takeIf { it in 0..65535 } ?: return null
    )

    /**
     * `config` → [PcLinkStreamConfig], or null if a required field is missing/invalid. Required:
     * a non-empty `mime`, positive `width`/`height`, a finite `fps`, a known `stereo`, and a
     * syntactically valid `videoToken` (§2.2 makes the token mandatory). Canvas geometry is
     * optional and defaults when *absent* — but a canvas field that is present and not a finite
     * number fails the message like any other, per §2.
     */
    fun parseConfig(obj: JSONObject): PcLinkStreamConfig? {
        val mime = obj.optString("mime").trim()
        if (mime.isEmpty()) return null
        val width = obj.optInt("width", -1)
        val height = obj.optInt("height", -1)
        if (width <= 0 || height <= 0) return null
        val fps = readFinite(obj, "fps") ?: return null
        val stereo = obj.optString("stereo").trim().lowercase()
        if (stereo != STEREO_SBS && stereo != STEREO_MONO) return null
        val token = obj.optString("videoToken").trim()
        if (decodeToken(token) == null) return null
        // Absent is fine and defaults; present-but-unusable is not (§2 forward compatibility).
        val canvasWidthDeg = readOptionalFinite(obj, "canvasAngularWidthDeg", 45f) ?: return null
        val canvasDistanceM = readOptionalFinite(obj, "canvasDistanceM", 3f) ?: return null
        return PcLinkStreamConfig(
            mime = mime,
            width = width,
            height = height,
            fps = fps,
            stereo = stereo,
            canvasAngularWidthDeg = canvasWidthDeg,
            canvasDistanceM = canvasDistanceM,
            videoToken = token,
            audio = parseAudioFormat(obj.optJSONObject("audio")),
            // Absent is the default and means "no input" — never an error, and never a reason to
            // refuse the `config` that carries the picture (§2.19.1, and the same reasoning as
            // `audio`: a capability that fails to negotiate must not take the desktop down).
            input = PcInputOffer.parse(obj.optJSONObject("input")),
            packing = if (stereo == STEREO_SBS) PcLinkPacking.of(obj.optString("packing")) else null,
            udp = PcUdpOffer.parse(obj.optJSONObject("udp"))
        )
    }

    /**
     * `config.audio` → [PcAudioFormat], or null when the field is absent, malformed, or names a
     * codec we don't implement.
     *
     * Deliberately NOT the "present-but-unusable drops the message" rule the canvas fields follow.
     * §3.3 is more specific for audio and it wins: audio degrades independently and a receiver
     * MUST keep rendering video regardless of the audio stream's health — refusing the whole
     * `config` over a bad `rate` would take the desktop down to protect a stream we can simply
     * not play.
     */
    private fun parseAudioFormat(obj: JSONObject?): PcAudioFormat? {
        if (obj == null) return null
        val codec = obj.optString("codec").trim().lowercase()
        if (codec != AUDIO_CODEC_PCM_S16LE) return null
        val rate = obj.optInt("rate", -1)
        val channels = obj.optInt("channels", -1)
        if (rate <= 0 || channels <= 0) return null
        return PcAudioFormat(codec = codec, rate = rate, channels = channels)
    }

    /** Null when any window carries an unusable `depth` — the whole message is then dropped. */
    private fun parseWindows(obj: JSONObject): List<PcLinkWindow>? {
        val arr = obj.optJSONArray("windows") ?: return emptyList()
        val out = ArrayList<PcLinkWindow>(arr.length())
        for (i in 0 until arr.length()) {
            val w = arr.optJSONObject(i) ?: continue
            out += PcLinkWindow(
                id = w.optLong("id", -1L),
                title = w.optString("title"),
                x = w.optInt("x", 0),
                y = w.optInt("y", 0),
                w = w.optInt("w", 0),
                h = w.optInt("h", 0),
                depth = readOptionalFinite(w, "depth", 0.5f) ?: return null
            )
        }
        return out
    }

    /** A number field that must be present and finite (§2: senders must not emit NaN/Infinity). */
    private fun readFinite(obj: JSONObject, key: String): Float? {
        if (!obj.has(key)) return null
        val v = obj.optDouble(key, Double.NaN)
        if (v.isNaN() || v.isInfinite()) return null
        return v.toFloat()
    }

    /**
     * An optional number: [fallback] when the field is absent, its value when present and finite,
     * and null when present but not a finite number.
     *
     * That last case is the point. §2 makes a non-finite or non-numeric value where a number is
     * specified a protocol error whose message MUST be dropped — so it cannot be quietly replaced
     * by the default, which is what a plain `readFinite(...) ?: fallback` did: a `config` claiming
     * `"canvasDistanceM": "NaN"` would have been rendered at 3 m as though the server had never
     * mentioned it. Only *absence* may default.
     */
    private fun readOptionalFinite(obj: JSONObject, key: String, fallback: Float): Float? {
        if (!obj.has(key)) return fallback
        return readFinite(obj, key)
    }

    private fun readU64(obj: JSONObject, key: String): Long? {
        if (!obj.has(key)) return null
        val v = obj.opt(key)
        return when (v) {
            is Number -> v.toLong()
            else -> null
        }
    }

    /**
     * Decodes a `videoToken` from its 64-char hex form into the 32 raw bytes carried by the video
     * preamble, or null when it isn't exactly [TOKEN_HEX_LEN] hex digits. Uppercase digits are
     * accepted (the reference decoder accepts `[0-9a-fA-F]`) even though servers must emit
     * lowercase.
     */
    fun decodeToken(hex: String): ByteArray? {
        if (hex.length != TOKEN_HEX_LEN) return null
        val out = ByteArray(TOKEN_LEN)
        for (i in 0 until TOKEN_LEN) {
            val hi = nibble(hex[2 * i]) ?: return null
            val lo = nibble(hex[2 * i + 1]) ?: return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun nibble(c: Char): Int? = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> null
    }

    /**
     * The 36 bytes a video connection must open with: `"XPVT"` + the raw token bytes. Returns null
     * for a token that isn't valid hex — nothing should be sent on the video socket then.
     */
    fun videoPreamble(tokenHex: String): ByteArray? {
        val token = decodeToken(tokenHex) ?: return null
        val out = ByteArray(PREAMBLE_LEN)
        System.arraycopy(PREAMBLE_MAGIC, 0, out, 0, PREAMBLE_MAGIC.size)
        System.arraycopy(token, 0, out, PREAMBLE_MAGIC.size, token.size)
        return out
    }

    /** Encodes one frame (used by tests and any future sender). */
    fun encodeFrame(flags: Int, ptsUs: Long, payload: ByteArray): ByteArray {
        val out = ByteArray(HEADER_LEN + payload.size)
        System.arraycopy(MAGIC, 0, out, 0, MAGIC.size)
        out[4] = flags.toByte()
        val len = payload.size
        out[5] = (len ushr 24).toByte()
        out[6] = (len ushr 16).toByte()
        out[7] = (len ushr 8).toByte()
        out[8] = len.toByte()
        for (i in 0 until 8) out[9 + i] = (ptsUs ushr (56 - 8 * i)).toByte()
        System.arraycopy(payload, 0, out, HEADER_LEN, payload.size)
        return out
    }
}

/**
 * What the two framings of the video connection have in common: the buffer. Feed arbitrary chunks and
 * drain with [nextFrame] until it returns null. The version of the session decides which one it is
 * before the first byte (§3.5): [PcVideoFrameParser] up to version 2, [PcSealedFrameParser] from 3.
 */
abstract class PcFrameParser {

    protected var buf = ByteArray(INITIAL_CAPACITY)
        private set
    protected var size = 0
        private set
    protected var pos = 0

    /** Total bytes discarded so far while resynchronizing. */
    var skippedBytes: Long = 0L
        protected set

    /** Bytes buffered but not yet consumed. */
    val pendingBytes: Int get() = size - pos

    /** Size of the backing buffer, for the tests. */
    internal val capacity: Int get() = buf.size

    /** The next complete frame, or null when more bytes are needed. Call until it returns null. */
    abstract fun nextFrame(): PcVideoFrame?

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size - offset) {
        if (length <= 0) return
        if (pos > 0) {
            // Drop the consumed prefix (the Rust decoder's `buf.drain(..pos)`).
            System.arraycopy(buf, pos, buf, 0, size - pos)
            size -= pos
            pos = 0
            // The buffer empties after almost every frame, so giving the memory back each time would
            // mean growing it again for the next one. Only what a rare huge frame needed goes back.
            if (size == 0 && buf.size > RETAINED_CAPACITY) buf = ByteArray(RETAINED_CAPACITY)
        }
        ensureCapacity(size + length)
        System.arraycopy(data, offset, buf, size, length)
        size += length
    }

    private fun ensureCapacity(needed: Int) {
        if (needed <= buf.size) return
        var cap = buf.size
        while (cap < needed) cap = cap shl 1
        buf = buf.copyOf(cap)
    }

    protected fun startsWith(magic: ByteArray, index: Int): Boolean {
        for (i in magic.indices) if (buf[index + i] != magic[i]) return false
        return true
    }

    protected fun readU32(index: Int): Long =
        ((buf[index].toLong() and 0xFF) shl 24) or
            ((buf[index + 1].toLong() and 0xFF) shl 16) or
            ((buf[index + 2].toLong() and 0xFF) shl 8) or
            (buf[index + 3].toLong() and 0xFF)

    protected fun readU64(index: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (buf[index + i].toLong() and 0xFF)
        return v
    }

    private companion object {
        const val INITIAL_CAPACITY = 64 * 1024

        /** Kept between frames: above a normal sync frame, small enough to hold for a session. */
        const val RETAINED_CAPACITY = 1024 * 1024
    }
}

/**
 * Incremental XPV1 frame parser — a byte-for-byte port of the reference `FrameDecoder`
 * (`xpl-proto/src/framing.rs`), which is the normative behaviour:
 *
 * * feed arbitrary chunks (TCP splits frames anywhere, including mid-magic) and drain with
 *   [nextFrame] until it returns null;
 * * bytes that aren't part of a well-formed frame are skipped while scanning forward for the next
 *   magic, keeping a partial magic at the buffer's tail in case the rest arrives next;
 * * a header whose `len` exceeds the cap is corruption: skip exactly ONE byte and rescan (so a
 *   valid frame later in the stream is still found), and never buffer for the claimed length;
 * * [skippedBytes] counts everything discarded, for diagnostics.
 *
 * Pure: no sockets, no Android types.
 */
class PcVideoFrameParser(
    private val maxPayloadLen: Int = PcLinkProtocol.MAX_PAYLOAD_LEN
) : PcFrameParser() {

    private fun magicAt(index: Int): Boolean = startsWith(PcLinkProtocol.MAGIC, index)

    override fun nextFrame(): PcVideoFrame? {
        while (true) {
            val avail = size - pos
            if (avail < PcLinkProtocol.MAGIC.size) return null

            if (!magicAt(pos)) {
                val offset = findMagic(avail)
                if (offset >= 0) {
                    skip(offset)
                    continue
                }
                // Everything up to a possible partial magic at the very end is garbage.
                skip(avail - partialMagicSuffix(avail))
                return null
            }

            if (avail < PcLinkProtocol.HEADER_LEN) return null

            val len = readU32(pos + 5)
            if (len > maxPayloadLen.toLong()) {
                // Corrupt or hostile length: drop this magic byte and rescan.
                skip(1)
                continue
            }
            val payloadLen = len.toInt()
            if (avail < PcLinkProtocol.HEADER_LEN + payloadLen) return null

            val flags = buf[pos + 4].toInt() and 0xFF
            val ptsUs = readU64(pos + 9)
            val start = pos + PcLinkProtocol.HEADER_LEN
            val payload = buf.copyOfRange(start, start + payloadLen)
            pos = start + payloadLen
            return PcVideoFrame(flags, ptsUs, payload)
        }
    }

    /** Index (relative to [pos], always >= 1) of the next full magic, or -1. */
    private fun findMagic(avail: Int): Int {
        val m = PcLinkProtocol.MAGIC
        var i = 1
        val last = avail - m.size
        while (i <= last) {
            if (magicAt(pos + i)) return i
            i++
        }
        return -1
    }

    /** Length (0..3) of the longest strict suffix that is a prefix of the magic — keep those. */
    private fun partialMagicSuffix(avail: Int): Int {
        val m = PcLinkProtocol.MAGIC
        for (keep in m.size - 1 downTo 1) {
            if (avail < keep) continue
            var ok = true
            for (i in 0 until keep) {
                if (buf[pos + avail - keep + i] != m[i]) { ok = false; break }
            }
            if (ok) return keep
        }
        return 0
    }

    private fun skip(n: Int) {
        pos += n
        skippedBytes += n.toLong()
    }
}

/**
 * Incremental newline splitter for the NDJSON control stream — port of the reference
 * `LineSplitter`. Lines longer than [maxLineLen] are discarded whole (and counted as soon as they
 * are known to be over-long) rather than buffered, so a peer that never sends a newline can't grow
 * our heap; invalid UTF-8 lines are dropped the same way. Pure.
 */
class PcLinkLineSplitter(private val maxLineLen: Int = PcLinkProtocol.MAX_LINE_LEN) {

    private var buf = ByteArray(4096)
    private var size = 0
    private var discarding = false

    var droppedLines: Long = 0L
        private set

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size - offset) {
        if (length <= 0) return
        if (size + length > buf.size) {
            var cap = buf.size
            while (cap < size + length) cap = cap shl 1
            buf = buf.copyOf(cap)
        }
        System.arraycopy(data, offset, buf, size, length)
        size += length
    }

    /** The next complete line without its terminator, or null when one hasn't arrived yet. */
    fun nextLine(): String? {
        while (true) {
            if (discarding) {
                val nl = indexOfNewline()
                if (nl < 0) { size = 0; return null }
                drain(nl + 1)
                discarding = false
                continue
            }
            val nl = indexOfNewline()
            if (nl < 0) {
                if (size > maxLineLen) {
                    // Already over the cap with no newline in sight: it is lost from here on, so
                    // count it now rather than when (or if) its newline ever arrives.
                    size = 0
                    discarding = true
                    droppedLines++
                }
                return null
            }
            if (nl > maxLineLen) {
                drain(nl + 1)
                droppedLines++
                continue
            }
            val raw = buf.copyOfRange(0, nl + 1)
            drain(nl + 1)
            val text = try {
                String(raw, Charsets.UTF_8).let {
                    // String(UTF_8) substitutes U+FFFD instead of failing, so validate explicitly:
                    // a line that doesn't round-trip wasn't valid UTF-8.
                    if (it.toByteArray(Charsets.UTF_8).contentEquals(raw)) it else null
                }
            } catch (_: Exception) {
                null
            }
            if (text == null) { droppedLines++; continue }
            return text.trimEnd('\n', '\r')
        }
    }

    private fun indexOfNewline(): Int {
        for (i in 0 until size) if (buf[i] == '\n'.code.toByte()) return i
        return -1
    }

    private fun drain(count: Int) {
        System.arraycopy(buf, count, buf, 0, size - count)
        size -= count
    }
}

// ---------------------------------------------------------------------------------------------
// Connection orchestrator
// ---------------------------------------------------------------------------------------------

/** What the UI needs to know about the link, reported on [Dispatchers.Main]. */
sealed class PcLinkState {
    /** Opening the control connection / waiting for `config`. */
    object Connecting : PcLinkState()

    /** Video is flowing (or about to: the preamble was accepted). */
    data class Streaming(val config: PcLinkStreamConfig) : PcLinkState()

    /** The session dropped; another attempt starts in [retryInMs]. */
    data class Reconnecting(val attempt: Int, val retryInMs: Long, val reason: String) : PcLinkState()

    /** Gave up after [PcLinkClient.MAX_RETRY_WINDOW_MS] of failures. Terminal. */
    data class Failed(val reason: String) : PcLinkState()

    /**
     * The PC refused our stored pairing. Terminal *without* retrying: another TCP connection would
     * present the same key and be refused the same way, and each attempt spends the server's
     * per-IP auth budget (design §8.5). Also the end of a sealed video connection that would not
     * verify time after time, as [PairingFailure.AUTH_FAILED].
     *
     * [reason] is what the UI must branch on, and only two branches matter:
     * [PairingFailure.UNKNOWN_TO_PC] may offer a fresh ceremony behind an explicit tap, everything
     * else — [PairingFailure.AUTH_FAILED] above all — must not (§8.4).
     */
    data class AuthFailed(val reason: PairingFailure) : PcLinkState()
}

/**
 * The PC Link client: owns the control (NDJSON) and video (XPV1 or XPV2) TCP connections for one session
 * and keeps re-establishing them while it runs.
 *
 * Shape of a session (protocol.md §4): connect control → `hello` → [authenticate, when paired] →
 * wait for `config` → connect video → 36-byte `"XPVT"` + token preamble → frames. Because the token
 * is single-use and bound to the control connection that issued it, losing *either* connection
 * restarts the whole session (fresh control handshake ⇒ fresh token) rather than reconnecting the
 * video socket alone — and, on a paired PC, that means a fresh authentication too: the protocol
 * allows exactly one attempt per TCP connection.
 *
 * Threading: everything runs on [Dispatchers.IO] under the scope passed to [connect], so
 * cancelling that scope (or calling [close]) tears the session down. [Listener.onState] is
 * dispatched on [Dispatchers.Main]; [Listener.onVideoFrame] is deliberately NOT — it is called on
 * the video reader coroutine so an access unit reaches the decoder without a main-thread hop.
 */
class PcLinkClient(
    context: Context?,
    private val host: String,
    private val controlPort: Int,
    private val videoPort: Int,
    listener: Listener,
    private val clientName: String = Build.MODEL ?: "XPlayer2",
    /** Injectable for tests; defaults to what this device's MediaCodecs can actually decode. */
    private val codecs: List<PcCodecCapability> = deviceCodecs(),
    private val nowMs: () -> Long = { SystemClock.elapsedRealtime() },
    /**
     * What this phone can play, or null to run a video-only session (which is also what a device
     * with no usable output falls back to). Injectable because the probe touches AudioTrack.
     */
    private val audioCapability: PcAudioCapability? = deviceAudio(),
    /**
     * The credentials for the next connection attempt, or null to speak the unauthenticated M1
     * flow. Called on [Dispatchers.IO] immediately after `hello`, once per attempt — so it may
     * touch the pairing store, and a pairing that appeared or was forgotten since the last attempt
     * is honoured by the next one.
     */
    private val authProvider: () -> PcLinkAuth? = { null }
) {

    interface Listener {
        /** Connection lifecycle, on the main thread. */
        fun onState(state: PcLinkState)

        /** A new stream format. Main thread, always before the first frame that uses it. */
        fun onConfig(config: PcLinkStreamConfig)

        /** One access unit, on the video reader coroutine (NOT the main thread). */
        fun onVideoFrame(frame: PcVideoFrame)

        /**
         * One audio chunk in the format most recently announced by `config.audio`, on the video
         * reader coroutine (the frames are interleaved on that one socket, §3).
         *
         * [ptsUs] is the presentation time of the chunk's FIRST sample, on the same server clock
         * as video `pts_us` — that shared clock is the whole of the A/V sync mechanism. Default
         * no-op so a listener that wants no audio simply doesn't override it.
         */
        fun onAudioChunk(ptsUs: Long, payload: ByteArray) {}

        /**
         * The server's `depth` (§2.20.2) — once after the first `config`, and again whenever anything
         * in it changes, including in answer to our own `set_depth`. Main thread. The same state is
         * readable at any time as [PcLinkClient.depthState]; this is for a screen that wants to
         * move a slider the moment the answer lands rather than on its next poll. Default no-op.
         */
        fun onDepth(state: PcDepthState) {}

        /** The PC's own stream figures (§2.21), at the message rate. Main thread. Default no-op. */
        fun onPcStats(stats: PcStreamStats) {}

        /** The PC lowered the quality for a weak link, or it is full again. Main thread. Default no-op. */
        fun onLinkQuality(low: Boolean) {}
    }

    @Volatile private var listener: Listener = listener

    private val appContext: Context? = context?.applicationContext

    /** Total payload+header bytes read off the video socket, for the bitrate readout. */
    val videoBytes = AtomicLong(0)

    /** Frames handed to [Listener.onVideoFrame]. */
    val videoFrames = AtomicLong(0)

    /** Bytes discarded by the frame parser resyncing: a corrupt stream. Always zero on a sealed one. */
    val resyncBytes = AtomicLong(0)

    /** Audio chunks handed to [Listener.onAudioChunk]. */
    val audioChunks = AtomicLong(0)

    /**
     * Audio frames thrown away before the audio path: either no `config.audio` is in force (a
     * benign race on a mute toggle, §2.16) or the chunk failed content validation (§3.3). Never a
     * resync — the framing was fine.
     */
    val audioDropped = AtomicLong(0)

    /**
     * Round-trip time of the most recent ping/pong pair, microseconds; **null until a pong has come
     * back**, which is at least one [PING_INTERVAL_MS] into a session (nothing pings at connect).
     *
     * Not a zero sentinel: `nowMs()` is millisecond-granular, so a same-millisecond round trip on a
     * LAN genuinely measures 0 µs, and a reader that treated 0 as "unknown" would hide the fastest
     * links forever while reporting an impossible perfect zero for every link that has never been
     * measured at all.
     */
    @Volatile var lastRttUs: Long? = null
        private set

    private var job: Job? = null

    // Sockets of the session in flight. Held so close()/cancellation can break a blocked read
    // instead of waiting out its timeout.
    @Volatile private var controlSocket: Socket? = null
    @Volatile private var videoSocket: Socket? = null
    @Volatile private var udpSocket: DatagramSocket? = null

    /** `config.udp` as it stands. */
    private val udpOffer = MutableStateFlow<PcUdpOffer?>(null)

    /** Both connections hand on their frames under this, one after the other. */
    private val handOnLock = Any()

    /** Null while there is only TCP, which keeps the order by itself. */
    private var newest: PcNewestFrames? = null

    /** Whether the last picture came over UDP. */
    @Volatile var overUdp = false
        private set

    /**
     * The control channel's §2.18 dress code for the session in flight. Replaced — never reused —
     * at the top of every [runSession]: the envelope keys are derived from that connection's own
     * handshake nonces, and its counters and its terminal failure die with it.
     */
    @Volatile private var link = PcLinkSessionLink(PeerRole.CLIENT)

    /** The keys of the handshake in flight, from [PairingEffect.EngageEncryption]. */
    private var sessionKeys: PcLinkSessionKeys? = null

    /** Whether picture and sound arrive encrypted; null until a session knows. */
    @Volatile var mediaEncrypted: Boolean? = null
        private set

    /**
     * True when they do not, although this PC encrypted them before: an older XPlayer Link was put
     * back. It is served all the same (§2.18.7), but the user should know.
     */
    @Volatile var mediaDowngraded: Boolean = false
        private set

    // Set by requestIdr(), which also wakes the control writer to drain it. A flag rather than a
    // queue: five "please resync" requests in a row still mean one IDR.
    @Volatile private var idrRequested = false

    // Whatever pong we owe the peer (its t_us, echoed verbatim), or null.
    @Volatile private var pendingPong: Long? = null

    // The glasses' display mode as last reported to us, and whether the server has been told.
    // A slot rather than a queue for the same reason as idrRequested: what the server needs is
    // the current state, not the history of how we got here.
    @Volatile private var glassesMode: Boolean? = null
    @Volatile private var glassesSent: Boolean? = null

    // Whether we want the PC to send audio at all, and what it was last told. `hello` carrying
    // audio caps already means "yes" (§2.1), so a fresh session starts implicitly enabled and
    // `set_audio` goes out only when the user has muted — including after a reconnect, which is
    // why `audioEnabledSent` is reset per session rather than tracked globally.
    @Volatile private var audioEnabled = true
    @Volatile private var audioEnabledSent: Boolean? = null

    // Set when this phone's output route has changed and the server should be told what we can
    // play now (§2.17's late offer). A one-shot flag rather than a queue: the server needs the
    // current capability, not the history of how the route got there.
    @Volatile private var audioReofferPending = false

    // The format `config.audio` most recently announced, or null for "no audio in this stream".
    // The reader consults it to drop stray chunks; §2.2 makes this the single wire truth.
    @Volatile private var audioFormat: PcAudioFormat? = null

    // The output-route watcher, registered for as long as a session runs. Held so it can be
    // unregistered: an AudioDeviceCallback outlives the session that wanted it otherwise.
    private var audioRouteWatcher: android.media.AudioDeviceCallback? = null

    /**
     * The §2.19 input path for the session in flight. Kept even after input is retracted, because
     * the releases it owes the PC still have to be written; [input] is what callers may use.
     */
    @Volatile
    private var inputSender: PcLinkInputSender? = null

    /**
     * Whether [inputSender] may still be *fed*. Goes true when the server grants input and the
     * video connection is up, false the moment either stops being true.
     */
    @Volatile
    private var inputLive = false

    /**
     * The input path, or null when this session has none — which is how every caller asks "may I
     * send input?", so there is no separate flag for anyone to keep in step with it.
     *
     * Non-null **only** once the server has granted input (`config.input`) *and* the video
     * connection is up. Both halves matter: the first is the negotiation, and the second is
     * §2.19's timing rule — an `input` arriving between `config` and the video connection is
     * dropped by the server, so a sender that started early would spend its first gestures on
     * nothing and look broken exactly when the user first tries it.
     */
    val input: PcLinkInputSender? get() = if (inputLive) inputSender else null

    /**
     * Whether input is live on this session and, when it is not, which of the two reasons applies —
     * for a UI that has to tell the user something they can act on. Null before the first `config`.
     */
    @Volatile
    var inputAvailability: PcInputAvailability? = null
        private set

    /**
     * Wakes the control writer between its ticks.
     *
     * Conflated, because it carries no information beyond "there is something to send": five
     * keystrokes queued in one tick still mean one flush. Without it a click would wait out
     * [WRITER_TICK_MS] — a fifth of a second of nothing happening after a tap, which reads as a
     * broken button rather than as latency.
     */
    private val writerWake = Channel<Unit>(Channel.CONFLATED)

    /**
     * The §2.20.3 path: the remote's sliders feed it, the control writer drains it at no more than
     * ten a second. One per client rather than per session — the sliders hold a reference for the
     * length of a drag — and emptied at the top of every session, because whatever was waiting was
     * meant for a server that is gone.
     *
     * Usable at any point after `hello` (a `set_depth` is itself the §2.20.1 hint), but the remote
     * only shows the sliders while [depthState] says the PC is converting, so nothing is sent into
     * a session that has no use for it.
     */
    val depth = PcLinkDepthSender(wake = { writerWake.trySend(Unit) })

    /** The game controllers of this phone. Kept over a reconnect, as they are. */
    val pads = PcLinkPads(wake = { writerWake.trySend(Unit) })

    /**
     * The last `depth` the server sent this session, or null before the first one — which is also
     * the answer against a server built before §2.20, and means "no sliders". Never assumed from
     * our own `set_depth`: the server clamps, and the window may have moved the same slider.
     */
    @Volatile
    var depthState: PcDepthState? = null
        private set

    /** The last `stats` the server sent this session (§2.21), or null before the first one. */
    @Volatile
    var pcStats: PcStreamStats? = null
        private set

    /** Starts the session loop in [scope]. Call once. */
    fun connect(scope: CoroutineScope): Job {
        val started = scope.launch(Dispatchers.IO) { runSessions() }
        job = started
        return started
    }

    /** Tears everything down; the client is not reusable afterwards. */
    /**
     * From here on this client reports to nobody. For one that is only kept open until its last
     * message is out, while its owner may already be listening to the next session.
     */
    fun detachListener() {
        listener = object : Listener {
            override fun onState(state: PcLinkState) = Unit
            override fun onConfig(config: PcLinkStreamConfig) = Unit
            override fun onVideoFrame(frame: PcVideoFrame) = Unit
        }
    }

    fun close() {
        job?.cancel()
        job = null
        closeSockets()
    }

    /** Asks the server for a sync frame (after a resync, a decoder reset, or a fresh surface). */
    fun requestIdr() {
        idrRequested = true
        // The picture stays broken until the sync frame arrives, so don't let the request wait out
        // an idle tick first.
        writerWake.trySend(Unit)
    }

    /** Notes the pong we owe the peer. Sent at once: the peer measures its round trip with it. */
    private fun owePong(tUs: Long) {
        pendingPong = tUs
        writerWake.trySend(Unit)
    }

    /**
     * Tells the server what the glasses are displaying (§2.16).
     *
     * Safe to call from any thread and as often as the glasses change; the writer sends it only
     * when it differs from what the server was last told. Re-sent on a reconnect, because a new
     * session starts with the server knowing nothing.
     */
    fun reportGlasses(is3d: Boolean) {
        glassesMode = is3d
        writerWake.trySend(Unit)
    }

    /** What `hello` says of the glasses, and what it said for the session in flight. */
    private val eyeLock = Any()
    private var eye: Pair<Int, Int>? = null
    private var eyeSent: Pair<Int, Int>? = null
    private var helloSent = false
    private var restartForEye = false

    /**
     * How many pixels the glasses show to one eye (§2.1), for the PC to size its extra screen by.
     *
     * Only `hello` can say it, so a size that differs from what the PC works with starts the
     * session again. Null, a panel that is away for the moment, changes nothing: that is what a
     * 2D/3D switch looks like, and the eye is the same after it. Safe from any thread.
     */
    fun reportEye(widthPx: Int, heightPx: Int) {
        synchronized(eyeLock) {
            val size = widthPx to heightPx
            eye = size
            if (!helloSent || restartForEye || size == (eyeSent ?: PcLinkProtocol.DEFAULT_EYE)) return
            restartForEye = true
        }
        closeSockets()
    }

    /** The size for the `hello` that is about to go out. */
    private fun eyeForHello(): Pair<Int, Int>? = synchronized(eyeLock) {
        helloSent = true
        eyeSent = eye
        eye
    }

    /** Ends the session's claim on [eyeSent]; true when it ended because the glasses are others. */
    private fun endedForEye(): Boolean = synchronized(eyeLock) {
        helloSent = false
        restartForEye.also { restartForEye = false }
    }

    /**
     * Mutes or unmutes the PC's audio at the source (§2.16 `set_audio`).
     *
     * Safe from any thread; the writer sends it only when it differs from what this session's
     * server was last told, and re-sends it after a reconnect (a new session starts unmuted,
     * because `hello` carrying audio caps is itself a request for audio).
     *
     * This is the wire half only — the caller mutes its own output the instant the user taps, so
     * the button never waits for the round trip.
     */
    fun setAudioEnabled(enabled: Boolean) {
        audioEnabled = enabled
        writerWake.trySend(Unit)
    }

    /**
     * Re-offers this phone's audio capabilities to the server (§2.17's late offer).
     *
     * For the moment a route appears that was not there at `hello` — the glasses plugged back in,
     * a USB DAC finished enumerating. The server negotiates against the offer exactly as it would
     * have at `hello` and answers with a `config` carrying `audio`, and the sound starts on the
     * connection that is already open: no reconnect, no rebuilt decoder, no interruption to the
     * picture. Safe from any thread and safe to call repeatedly; the writer sends one line.
     *
     * Only meaningful while the stream carries no audio — a session that already has some has
     * nothing to renegotiate — so the caller need not check, but the writer does.
     *
     * Deliberately does **not** unmute. A re-offer is new information about this phone, not a
     * change of mind on the user's behalf: someone who muted before plugging their glasses in
     * stays muted, and the server records the capability so that unmuting later is enough.
     */
    fun reofferAudio() {
        if (audioCapability == null) return
        audioReofferPending = true
        writerWake.trySend(Unit)
    }

    /** The audio format currently in force, or null when this stream carries none. */
    val currentAudioFormat: PcAudioFormat? get() = audioFormat

    private fun closeSockets() {
        try { controlSocket?.close() } catch (_: Throwable) { }
        try { videoSocket?.close() } catch (_: Throwable) { }
        try { udpSocket?.close() } catch (_: Throwable) { }
        controlSocket = null
        videoSocket = null
        udpSocket = null
    }

    /**
     * Reconnect policy: retry with exponential backoff (0.5 s → 5 s) for as long as failures keep
     * coming, and surface a terminal error once they have been continuous for
     * [MAX_RETRY_WINDOW_MS]. A session that actually streamed resets both the backoff and the
     * window, so a PC that drops once an hour never accumulates its way to "failed".
     *
     * A sealed connection that did not verify starts again the same way, with a whole new session and
     * so a new key, and with the version always offered. When that keeps happening it is not the
     * network (§3.5), and the client stops after [MAX_SEALED_FAILURES].
     */
    private suspend fun runSessions() {
        watchAudioRoute()
        try {
            runSessionsLoop()
        } finally {
            unwatchAudioRoute()
        }
    }

    private suspend fun runSessionsLoop() {
        var attempt = 0
        var failingSince = 0L
        var sealedFailures = 0
        while (currentCoroutineContext().isActive) {
            emitState(PcLinkState.Connecting)
            var reason = "disconnected"
            var sealBroken = false
            try {
                runSession()
            } catch (ce: CancellationException) {
                throw ce
            } catch (a: AuthRefusedException) {
                // Not a connectivity problem: the PC looked at our key and said no. Retrying can
                // only repeat the answer, so this ends the client and the UI takes over.
                emitState(PcLinkState.AuthFailed(a.failure))
                return
            } catch (t: Throwable) {
                reason = t.message ?: t.javaClass.simpleName
                sealBroken = t is PcSealedFrameException
            } finally {
                closeSockets()
            }
            if (!currentCoroutineContext().isActive) return
            val forEye = endedForEye()
            val streamedMs = if (sessionStreamed) nowMs() - sessionStartMs else 0L
            if (streamedMs >= SEALED_GOOD_SESSION_MS) sealedFailures = 0
            if (sealBroken && !forEye && ++sealedFailures >= MAX_SEALED_FAILURES) {
                emitState(PcLinkState.AuthFailed(PairingFailure.AUTH_FAILED))
                return
            }

            // "It worked" means frames actually arrived AND the session lasted: a server that
            // accepts the video connection and drops it a moment later (spent token, another
            // client holding the stream) must still back off and in the end reach the error
            // state instead of retrying twice a second forever. After a broken seal the wait before the
            // next attempt goes on growing, unless the session was a long one.
            if (streamedMs >= MIN_GOOD_SESSION_MS) failingSince = 0L
            if (streamedMs >= if (sealBroken) SEALED_GOOD_SESSION_MS else MIN_GOOD_SESSION_MS) attempt = 0
            if (forEye) {
                // Our own doing, not a failure: a beat for the PC to notice, and no backoff.
                delay(RECONNECT_BASE_DELAY_MS)
                continue
            }
            if (failingSince == 0L) failingSince = nowMs()
            if (nowMs() - failingSince >= MAX_RETRY_WINDOW_MS) {
                emitState(PcLinkState.Failed(reason))
                return
            }
            val backoff = min(
                RECONNECT_MAX_DELAY_MS,
                RECONNECT_BASE_DELAY_MS shl min(attempt, 8)
            )
            attempt++
            emitState(PcLinkState.Reconnecting(attempt, backoff, reason))
            delay(backoff)
        }
    }

    /**
     * Watches this phone's output routes for as long as the client runs, and re-offers audio
     * whenever one appears.
     *
     * The owner's sequence: unplug the glasses, plug them back in, connect. The route is still
     * switching when `hello` goes out, so whatever was advertised described a phone that no longer
     * exists a second later — and under §2.1 the server honours that description for the whole
     * session. A device arriving is exactly the moment to say so again.
     *
     * Deliberately not filtered by device type. "Which output is the sound going to" is the audio
     * framework's decision, not ours, and a re-offer costs one line of JSON that the server
     * ignores when it already has audio flowing.
     */
    private fun watchAudioRoute() {
        if (audioCapability == null) return
        val context = appContext ?: return
        val manager = try {
            context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        } catch (_: Throwable) {
            null
        } ?: return
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>?) {
                if (added.isNullOrEmpty()) return
                // Only while the stream carries no audio: a session that already has some has
                // nothing to renegotiate, and AudioTrack follows the default route on its own.
                if (audioFormat == null) reofferAudio()
            }
        }
        audioRouteWatcher = try {
            manager.registerAudioDeviceCallback(callback, null)
            callback
        } catch (_: Throwable) {
            null
        }
    }

    private fun unwatchAudioRoute() {
        val callback = audioRouteWatcher ?: return
        audioRouteWatcher = null
        val manager = try {
            appContext?.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        } catch (_: Throwable) {
            null
        }
        try {
            manager?.unregisterAudioDeviceCallback(callback)
        } catch (_: Throwable) {
            // Nothing to do: the callback outliving us is the only cost, and the process is the
            // same one that registered it.
        }
    }

    /**
     * One full session. Sets [sessionStreamed] once video actually started (which resets the
     * backoff); throws on any failure, and returns normally only when the caller cancelled us.
     */
    private suspend fun runSession() {
        sessionStreamed = false
        sessionStartMs = nowMs()
        idrRequested = false
        pendingPong = null
        // A fresh server knows nothing about our glasses (or that we are muted), so whatever we
        // last told the previous one has to be said again.
        glassesSent = null
        audioEnabledSent = null
        audioFormat = null
        audioReofferPending = false
        // A new session grants nothing until its own `config` says so, and whatever the previous
        // one was holding down died with it — the server released it on its own teardown.
        inputLive = false
        inputSender?.discard()
        inputSender = null
        pads.discard()
        inputAvailability = null
        // A new session says nothing about 3D until its own first `depth`, and the PC's numbers
        // for the old stream describe a stream that no longer exists.
        depthState = null
        pcStats = null
        depth.discard()
        unansweredPings = 0
        lastRxMs = nowMs()
        link = PcLinkSessionLink(PeerRole.CLIENT)
        sessionKeys = null
        mediaEncrypted = null
        mediaDowngraded = false

        // Resolved BEFORE the socket, not after `hello`: this reads the pairing store, and on the
        // first call of a session that can mean unsealing a Keystore key. A server running with
        // `--allow-unpaired` only holds its unpaired grace open briefly after `hello`, so a slow
        // store read used to be enough to land us on the interim unpaired path — where our late
        // `auth_challenge` is ignored and we spend the full authentication timeout waiting for a
        // reply that isn't coming. Whether we authenticate must be decided before we say anything.
        val auth = authProvider()

        val control = openSocket(controlPort, CONTROL_READ_TIMEOUT_MS)
        controlSocket = control
        try {
            val input = control.getInputStream()
            val output = control.getOutputStream()
            writeLine(
                output,
                PcLinkProtocol.helloLine(clientName, effectiveCodecs(), audio = audioCapability, eye = eyeForHello())
            )

            // §2.18.4's sizing rule: an envelope doubles its message and adds up to 96 bytes, so the
            // *outer* cap has to be `2·L + 96` for the inner cap L we still want to honour. Sized
            // for the envelope on every session, encrypted or not — an over-long line here is
            // dropped whole, and on an engaged session a dropped line is a counter gap one message
            // later, which is a correct death but a baffling one to read in a log.
            val splitter = PcLinkLineSplitter(
                PcLinkEnvelope.envelopeLineCapacity(PcLinkProtocol.MAX_LINE_LEN)
            )

            // Paired PC: authenticate before anything else. A server implementing §2.6 sends no
            // `config` at all until it has, and §2.2 forbids opening the video connection first.
            val admission = if (auth == null) null else authenticate(auth, input, output, splitter)

            val config = awaitConfig(input, splitter)
            audioFormat = config.audio
            withContext(Dispatchers.Main) { listener.onConfig(config) }

            // §2.2's rule is "whichever message most recently carried one". This reads as "config
            // wins", and the two coincide: `config` always follows `auth_ok` and its token field is
            // mandatory, and the only other way to be issued one — asking with `video_token`
            // (§2.15) — is something this client never does. So `config`'s token IS the most recent
            // one, whether the server repeated the still-unspent `auth_ok` token (the same token,
            // not a reuse) or minted a fresh one that supersedes it. `auth_ok`'s covers only the
            // case of a `config` arriving without a token of its own. Should this client ever send
            // `video_token`, that reply becomes the most recent and this has to become a slot the
            // later message overwrites rather than a two-way fallback.
            val videoToken = config.videoToken.ifEmpty { admission?.videoToken.orEmpty() }
            val preamble = PcLinkProtocol.videoPreamble(videoToken)
                ?: throw IOException("server sent an invalid videoToken")
            // Which framing it is follows from the session alone and is settled before the first byte
            // (§3.5). The key is made from the very token bytes this connection's preamble carries.
            val token = preamble.copyOfRange(PcLinkProtocol.PREAMBLE_MAGIC.size, preamble.size)
            val parser = admission?.mediaKeys?.let { PcSealedFrameParser(it.mediaKey(token)) } ?: PcVideoFrameParser()
            mediaEncrypted = parser is PcSealedFrameParser
            mediaDowngraded = admission?.downgraded == true
            val video = openSocket(videoPort, VIDEO_READ_TIMEOUT_MS)
            videoSocket = video
            video.getOutputStream().apply { write(preamble); flush() }

            lastRxMs = nowMs()
            // Only now, with the video connection made: §2.19 has the server drop any `input` that
            // arrives before it, so this is the first moment a gesture would actually land.
            applyInputOffer(config.input)
            emitState(PcLinkState.Streaming(config))
            newest = null
            overUdp = false
            udpOffer.value = config.udp

            // Any child ending (EOF throws) cancels the siblings and unwinds the session.
            coroutineScope {
                launch { readControl(input, splitter) }
                launch { writeControl(output) }
                launch { readVideo(video.getInputStream(), parser) }
                admission?.mediaKeys?.let { keys -> launch { readUdp(control.inetAddress, keys.udpKeys(token)) } }
            }
        } finally {
            closeSockets()
        }
    }

    /**
     * Runs the reconnect-authentication exchange (§2.11–§2.14) on the control socket and returns
     * what it admitted us with.
     *
     * Drives the very same [PairingSession] the pairing screen uses, in its `authenticate()` mode:
     * [PairingEffect.Send] effects become lines, received lines go to [PairingSession.onLine], and
     * the socket's poll timeout is what lets [PairingSession.onTick] fire the step deadlines. There
     * is no user in this branch, so there is no [PairingEffect.ShowSas] or [PairingEffect.Persist]
     * to service — which is exactly why the player can do this behind a spinner.
     *
     * Failures split by whether another connection could plausibly do better: a dropped link or a
     * silent server is an [IOException] and goes back through the normal reconnect backoff, while
     * an answer — `unknown_client`, `bad_proof`, a proof that didn't verify — is an
     * [AuthRefusedException] that ends the client.
     */
    private suspend fun authenticate(
        auth: PcLinkAuth,
        input: InputStream,
        output: OutputStream,
        splitter: PcLinkLineSplitter
    ): Admission {
        val session = PairingSession.authenticate(
            identity = auth.identity,
            candidates = auth.candidates,
            protocolVersion = PcLinkProtocol.PROTOCOL_VERSION,
            clock = nowMs
        )
        val buf = ByteArray(READ_BUFFER)
        var outcome = applyAuthEffects(session.start(), output, auth)

        while (outcome == null && currentCoroutineContext().isActive) {
            // Lines the previous read left buffered first — the server may well have packed
            // `auth_response` and everything after it into one TCP segment.
            outcome = drainAuthLines(session, splitter, output, auth)
            if (outcome != null) break
            outcome = applyAuthEffects(session.onTick(), output, auth)
            if (outcome != null) break

            val n = try {
                input.read(buf)
            } catch (_: SocketTimeoutException) {
                // Just the poll interval expiring: loop round so onTick() sees the clock.
                continue
            }
            if (n < 0) {
                outcome = applyAuthEffects(session.onDisconnected(), output, auth)
                    ?: PairingOutcome.Failure(PairingFailure.CONNECTION_LOST)
                break
            }
            splitter.feed(buf, 0, n)
        }

        return when (val result = outcome) {
            is PairingOutcome.Success -> Admission(
                videoToken = result.videoToken,
                mediaKeys = sessionKeys.takeIf { result.encryption >= PcLinkEnvelope.MEDIA },
                downgraded = result.encryption < PcLinkEnvelope.MEDIA && auth.candidates.any {
                    it.serverId == result.serverId && it.encryption >= PcLinkEnvelope.MEDIA
                }
            )
            is PairingOutcome.Failure -> throw authFailure(result.reason)
            // Only reachable by cancellation, which unwinds through the scope anyway.
            null -> throw CancellationException("cancelled")
        }
    }

    private fun drainAuthLines(
        session: PairingSession,
        splitter: PcLinkLineSplitter,
        output: OutputStream,
        auth: PcLinkAuth
    ): PairingOutcome? {
        while (true) {
            val line = splitter.nextLine() ?: return null
            // A stray newline is dropped while the channel is plaintext, exactly as v1 dropped it;
            // once the envelope is engaged §2.18.6 has no such tolerance and `accept` refuses it.
            if (!link.isEncrypted && line.isBlank()) continue
            // Throws PcLinkLinkException on any §2.18.6 failure, which unwinds the whole session:
            // there is no next line after a failed envelope, and certainly no next `auth_*`.
            applyAuthEffects(session.onLine(link.accept(line)), output, auth)?.let { return it }
        }
    }

    /** Performs one batch of effects in order; returns the outcome once the session is done. */
    private fun applyAuthEffects(
        effects: List<PairingEffect>,
        output: OutputStream,
        auth: PcLinkAuth
    ): PairingOutcome? {
        var outcome: PairingOutcome? = null
        for (effect in effects) {
            when (effect) {
                is PairingEffect.Send -> writeLine(output, effect.line + "\n")
                // In sequence, not sorted: the send above it was our last plaintext line and
                // everything after it is sealed (§2.18.4).
                is PairingEffect.EngageEncryption -> {
                    sessionKeys = effect.keys
                    link.engage(effect.keys)
                }
                // The §2.18.7 pin out of `auth_ok`, written before the session proceeds. Never a
                // new pairing: this path only ever raises the encryption version of one that is
                // already stored.
                is PairingEffect.Persist -> auth.persist(effect)
                is PairingEffect.Finished -> outcome = effect.outcome
                // The caller's `finally` closes both sockets on the way out; closing here as well
                // would only race it. ShowSas belongs to the pairing ceremony, which this client
                // never runs.
                else -> Unit
            }
        }
        return outcome
    }

    /**
     * Which failures end the client and which go back through the reconnect loop. Only the two
     * "nothing answered" cases are worth another TCP connection; every reason the PC actually
     * *gave* us would be given again.
     */
    private fun authFailure(reason: PairingFailure): Throwable = when (reason) {
        PairingFailure.CONNECTION_LOST -> IOException("control connection closed during authentication")
        PairingFailure.TIMEOUT -> IOException("no authentication reply within " +
            "${PairingSession.AUTH_TIMEOUT_MS} ms")
        else -> AuthRefusedException(reason)
    }

    /** What a verified handshake gives the video connection. */
    private class Admission(
        /** The `auth_ok` token, or null when the server sent none: `config` still carries one. */
        val videoToken: String?,
        /** Set when the session is of version 3: the frames are sealed. */
        val mediaKeys: PcLinkSessionKeys?,
        /** This PC has sealed its frames before and does not now. */
        val downgraded: Boolean
    )

    /** A terminal authentication answer, carried out to [runSessions] to become an error state. */
    private class AuthRefusedException(val failure: PairingFailure) :
        IOException("authentication refused: $failure")

    /** Waits out the `hello` → `config` exchange, ignoring anything else the server says first. */
    private suspend fun awaitConfig(input: InputStream, splitter: PcLinkLineSplitter): PcLinkStreamConfig {
        val buf = ByteArray(READ_BUFFER)
        val deadline = nowMs() + HANDSHAKE_TIMEOUT_MS
        while (currentCoroutineContext().isActive) {
            // Before reading: on an authenticated session `config` follows `auth_ok` closely enough
            // to share a TCP segment, so it is often already sitting in the splitter by now.
            while (true) {
                val line = splitter.nextLine() ?: break
                when (val msg = PcLinkProtocol.parseControlLine(link.accept(line))) {
                    is PcControlMessage.Config -> return msg.config
                    // Malformed JSON is a protocol error (§2) — the server is not speaking v1.
                    null -> throw IOException("malformed control JSON")
                    // ping before config is legal; the writer answers it as soon as it starts.
                    is PcControlMessage.Ping -> owePong(msg.tUs)
                    else -> Unit
                }
            }
            if (nowMs() > deadline) throw IOException("no config within ${HANDSHAKE_TIMEOUT_MS} ms")
            val n = try {
                input.read(buf)
            } catch (_: SocketTimeoutException) {
                continue
            }
            if (n < 0) throw IOException("control connection closed during handshake")
            splitter.feed(buf, 0, n)
        }
        throw CancellationException("cancelled")
    }

    private suspend fun readControl(input: InputStream, splitter: PcLinkLineSplitter) {
        val buf = ByteArray(READ_BUFFER)
        while (currentCoroutineContext().isActive) {
            val n = try {
                input.read(buf)
            } catch (_: SocketTimeoutException) {
                continue
            }
            if (n < 0) throw IOException("control connection closed")
            lastRxMs = nowMs()
            splitter.feed(buf, 0, n)
            while (true) {
                val line = splitter.nextLine() ?: break
                // §2.18.6, and the reason this is not a `runCatching`: an envelope that cannot be
                // accepted — a refused counter, a failed tag, a nested envelope, a plaintext line
                // spliced into an engaged session — ends the session. The exception unwinds this
                // coroutine, its siblings and the sockets with it, and the link stays dead even if
                // something downstream tries to send.
                when (val msg = PcLinkProtocol.parseControlLine(link.accept(line))) {
                    null -> throw IOException("malformed control JSON")
                    is PcControlMessage.Ping -> owePong(msg.tUs)
                    is PcControlMessage.Pong -> {
                        lastRttUs = (nowMs() * 1000L - msg.tUs).coerceAtLeast(0L)
                        unansweredPings = 0
                    }
                    is PcControlMessage.Config -> {
                        // §2.19.1 makes the server repeat `input` on every `config` while input is
                        // live, so this is a standing answer and not just the first one: the field
                        // going missing is the operator switching input off, and is acted on here
                        // rather than left to be discovered by gestures that quietly do nothing.
                        applyInputOffer(msg.config.input)
                        // A format change mid-session: the server keeps our video connection and
                        // follows this with a codec-config frame, so we only re-arm the decoder.
                        // A `config` that differs ONLY in `audio` is the mute ack (§2.16) and must
                        // not disturb video at all — the decoder no-ops an unchanged format, and
                        // the reader's gate flips here, before the listener sees anything.
                        audioFormat = msg.config.audio
                        udpOffer.value = msg.config.udp
                        withContext(Dispatchers.Main) { listener.onConfig(msg.config) }
                        pads.changed()   // the size of the desktop
                        emitState(PcLinkState.Streaming(msg.config))
                    }
                    is PcControlMessage.Depth -> {
                        // Stored before it is announced, so a screen that reads the field in
                        // answer to the callback finds the state the callback is about.
                        depthState = msg.state
                        withContext(Dispatchers.Main) { listener.onDepth(msg.state) }
                    }
                    is PcControlMessage.PadRumble -> pads.rumble(msg.i, msg.low, msg.high)
                    is PcControlMessage.PadLight -> pads.light(msg.i, msg.color)
                    is PcControlMessage.PadMotion -> pads.motionWanted(msg.i, msg.hz)
                    is PcControlMessage.Stats -> {
                        pcStats = msg.stats
                        withContext(Dispatchers.Main) { listener.onPcStats(msg.stats) }
                    }
                    is PcControlMessage.Link -> withContext(Dispatchers.Main) { listener.onLinkQuality(msg.low) }
                    // `windows` (per-window depth) is M2 — ignored for now, like any unknown type.
                    // When M2 starts rendering these: `title` is peer-supplied, but it arrives only
                    // after `auth_ok`, so it comes from the PC the user approved against a 6-digit
                    // code — not a spoofable string like an unauthenticated discovery reply, and
                    // distrusting it would only mangle legitimate window titles. What it does want
                    // is rendering hygiene: a length cap, control characters stripped, no markup.
                    else -> Unit
                }
            }
        }
    }

    /**
     * Applies the server's standing answer about input (§2.19.1) — `config.input` present or not.
     *
     * Three transitions, and the last is the one that matters:
     *
     * * **granted** — build the sender and let the UI in. The offer is what it will act on, so a
     *   server that grants pointer but not keys gets no key events rather than ignored ones.
     * * **still granted** — nothing to do; a `config` repeating `input` is a stereo switch or a
     *   mute, not an input change, and rebuilding the sender would drop what it is holding.
     * * **retracted** — the operator switched input off. Stop feeding it *and* release everything
     *   still down. §2.19.5 only makes the receiver release on the death of a session, and this
     *   session is not dying; without this, a Ctrl held at the moment the switch flipped stays down
     *   on that desktop for as long as the PC is up.
     */
    private fun applyInputOffer(received: PcInputOffer?) {
        inputAvailability = PcInputAvailability.of(received, link.isEncrypted)
        // Never feed input to a plaintext session, whatever the config claimed.
        val offer = (inputAvailability as? PcInputAvailability.Live)?.offer
        if (offer == null) {
            if (inputLive) {
                inputLive = false
                inputSender?.releaseAll()
                writerWake.trySend(Unit)
            }
            // After the mouse has gone: without a controller to give, they would become one.
            pads.onConfig(null)
            return
        }
        pads.onConfig(offer.pads)
        if (inputSender == null) {
            inputSender = PcLinkInputSender(offer) { writerWake.trySend(Unit) }
        }
        inputLive = true
        pads.changed()
    }

    /**
     * Keep-alive + outbound requests. Pings every [PING_INTERVAL_MS], answers the peer's pings,
     * flushes IDR requests, drains input (§2.19.5), and declares the peer dead per §2.5 (no traffic
     * for [LIVENESS_TIMEOUT_MS] with at least two unanswered pings).
     */
    private suspend fun writeControl(output: OutputStream) {
        var nextPingAt = nowMs() + PING_INTERVAL_MS
        // While this is in the future the loop runs at frame rate and stops listening for wakes —
        // see the tick at the bottom for why both halves are needed.
        var inputActiveUntil = 0L
        while (currentCoroutineContext().isActive) {
            pendingPong?.let { t ->
                pendingPong = null
                writeLine(output, PcLinkProtocol.pongLine(t))
            }
            if (idrRequested) {
                idrRequested = false
                writeLine(output, PcLinkProtocol.idrLine())
            }
            glassesMode?.let { mode ->
                if (glassesSent != mode) {
                    glassesSent = mode
                    writeLine(output, PcLinkProtocol.glassesLine(mode))
                }
            }
            // Only worth saying when we have audio caps to say it about: on a session whose
            // `hello` carried none the server ignores `set_audio` anyway (§2.16).
            if (audioCapability != null) {
                val want = audioEnabled
                // The late offer jumps the "only say it when it changed" rule, because it is not
                // a change of mind — it is new information about this phone. It goes out once per
                // route change, and only while the stream has no audio to renegotiate.
                if (audioReofferPending) {
                    audioReofferPending = false
                    if (audioFormat == null) {
                        audioEnabledSent = want
                        writeLine(output, PcLinkProtocol.setAudioLine(want, audioCapability))
                    }
                }
                // Sending "enabled" before anything was ever said is redundant — `hello` already
                // asked for audio — so only an unmute that follows a mute goes out.
                if (audioEnabledSent != want && !(audioEnabledSent == null && want)) {
                    audioEnabledSent = want
                    writeLine(output, PcLinkProtocol.setAudioLine(want))
                }
            }
            // §2.19.5: at most one `input` per rendered frame, everything sampled in the interval
            // in one message. The batching lives in the sender; all this has to do is take what it
            // has, and keep taking while a burst is still splitting across the 512-event cap.
            val sender = inputSender
            if (sender != null) {
                while (true) {
                    val batch = sender.drain() ?: break
                    writeLine(output, PcLinkInputProtocol.inputLine(batch))
                    inputActiveUntil = nowMs() + INPUT_ACTIVE_MS
                }
            }
            val padNews = pads.hasNews()
            pads.drain(nowMs())?.let { batch ->
                writeLine(output, PcLinkInputProtocol.inputLine(batch))
                // A held button alone is repeated from the idle pace.
                if (padNews) inputActiveUntil = nowMs() + INPUT_ACTIVE_MS
            }
            // §2.20.3: the latest slider value, at most ten times a second. The coalescing and the
            // throttle both live in the sender; this only asks what is due now, and the sleep at
            // the bottom asks how long until the next one is.
            depth.drain(nowMs())?.let { request ->
                writeLine(output, PcLinkDepthProtocol.setDepthLine(request))
            }
            if (nowMs() >= nextPingAt) {
                nextPingAt = nowMs() + PING_INTERVAL_MS
                unansweredPings++
                writeLine(output, PcLinkProtocol.pingLine(nowMs() * 1000L))
            }
            if (nowMs() - lastRxMs > LIVENESS_TIMEOUT_MS && unansweredPings >= 2) {
                throw IOException("server stopped responding")
            }
            // Two cadences, and the switch between them is what makes §2.19.5 work.
            //
            // **Idle** — the old fifth-of-a-second sleep, interrupted by a wake. There is nothing to
            // say more often, and waking sixty times a second to discover that costs a phone
            // battery. The wake is what keeps the *first* event of a gesture from waiting out the
            // 200 ms: without it a drag would start with a fifth of a second of nothing and then a
            // jump, which reads as a broken touchpad.
            //
            // **Active** — a frame at a time, deliberately *not* listening for wakes. This is the
            // coalescing: every sample taken during the frame is summed into one message rather
            // than each one dragging the loop awake and sealing an envelope of its own. It holds
            // for a moment past the last thing sent so that a gesture is not re-entered through the
            // idle path between two of its own samples.
            if (nowMs() < inputActiveUntil) {
                delay(INPUT_TICK_MS)
            } else {
                // A slider value held back by its throttle is due before the idle tick would
                // look again; sleep only until then, or the release value of a drag would land
                // on the PC a fifth of a second after the finger left the glass.
                val wait = listOfNotNull(depth.dueInMs(nowMs()), pads.dueInMs(nowMs())).minOrNull()
                    ?.coerceIn(1L, WRITER_TICK_MS) ?: WRITER_TICK_MS
                withTimeoutOrNull(wait) { writerWake.receive() }
            }
        }
    }

    /** Reads the video socket into the frame parser and pushes access units to the listener. */
    private suspend fun readVideo(input: InputStream, parser: PcFrameParser) {
        val buf = ByteArray(VIDEO_READ_BUFFER)
        var lastSkipped = 0L
        while (currentCoroutineContext().isActive) {
            val n = try {
                input.read(buf)
            } catch (_: SocketTimeoutException) {
                continue
            }
            if (n < 0) throw IOException("video connection closed")
            lastRxMs = nowMs()
            videoBytes.addAndGet(n.toLong())
            parser.feed(buf, 0, n)
            while (true) {
                // Throws on a sealed connection that was tampered with, which ends the session.
                val frame = parser.nextFrame() ?: break
                handOn(frame, udp = false)
            }
            if (parser.skippedBytes != lastSkipped) {
                // Resynced past corruption: whatever follows is likely a broken GOP, so ask for a
                // sync frame and let the decoder reject the rest (protocol.md §3, receiver rules).
                resyncBytes.addAndGet(parser.skippedBytes - lastSkipped)
                lastSkipped = parser.skippedBytes
                requestIdr()
            }
        }
    }

    /**
     * Takes picture and sound over UDP while the PC offers it (§3.6). The PC alone decides which way
     * they take, and nothing that happens here ends the session: without UDP they come over TCP.
     */
    private suspend fun readUdp(address: InetAddress, keys: Pair<ByteArray, ByteArray>) {
        val offer = udpOffer.filterNotNull().first()
        // From here on the frames of two connections have to be put in order.
        synchronized(handOnLock) { newest = PcNewestFrames() }
        val startNs = System.nanoTime()
        fun nowUs() = (System.nanoTime() - startNs) / 1_000L
        val client = PcLinkUdpClient(keys.first, keys.second, offer.id, UDP_SOUND_WAIT_US)
        val buf = ByteArray(PcLinkUdp.MAX_PACKET_LEN + 1)
        val packet = DatagramPacket(buf, buf.size)
        var offered = true
        while (currentCoroutineContext().isActive) {
            try {
                openUdpSocket(address, offer.port).use { socket ->
                    udpSocket = socket
                    while (currentCoroutineContext().isActive) {
                        val now = nowUs()
                        if ((udpOffer.value != null) != offered) {
                            offered = !offered
                            if (offered) client.startAgain(now) else client.stop()
                        }
                        while (true) handOn(client.nextPicture(now) ?: break, udp = true)
                        while (true) handOn(client.nextSound(now) ?: break, udp = true)
                        while (true) {
                            val out = client.nextPacket(now) ?: break
                            // One that does not get out is a lost one. The socket stays: its buffer
                            // holds a picture, and the PC sends to its port.
                            try { socket.send(DatagramPacket(out, out.size)) } catch (_: IOException) { }
                        }
                        // Not for ever: the offer may change meanwhile.
                        val waitMs = (client.idleUs(now) / 1_000L).coerceIn(1L, UDP_LOOK_MS).toInt()
                        if (socket.soTimeout != waitMs) socket.soTimeout = waitMs
                        packet.length = buf.size
                        try {
                            socket.receive(packet)
                        } catch (_: SocketTimeoutException) {
                            continue
                        } catch (_: PortUnreachableException) {
                            continue
                        }
                        if (client.take(nowUs(), buf, packet.length)) {
                            lastRxMs = nowMs()
                            videoBytes.addAndGet(packet.length.toLong())
                        }
                    }
                }
            } catch (_: IOException) {
                // The network is gone for a moment. The session closes this socket too, and then this
                // coroutine is cancelled.
            }
            delay(UDP_RETRY_MS)
        }
    }

    /** Gives a frame to its player, unless it came too late behind those of the other connection. */
    private fun handOn(frame: PcVideoFrame, udp: Boolean) {
        synchronized(handOnLock) {
            if (newest?.takes(frame) == false) return
            sessionStreamed = true
            // Route on the AUDIO bit BEFORE anything else touches the frame: an audio chunk
            // that reached the video decoder would be fed to MediaCodec as an access unit,
            // and 50 chunks/s would also overflow PcAuDropPolicy — the exact failure mode
            // audio-design §4 gates the whole feature on avoiding.
            if (frame.isAudio) {
                deliverAudio(frame)
                return
            }
            overUdp = udp
            videoFrames.incrementAndGet()
            listener.onVideoFrame(frame)
        }
    }

    /**
     * Content validation for one audio chunk (§3.3), then on to the audio path.
     *
     * Everything rejected here is dropped silently and counted: a chunk under no active
     * `config.audio` (the benign race when either side mutes), one whose length isn't a whole
     * number of sample-frames, and one carrying more than [PcLinkProtocol.MAX_AUDIO_CHUNK_MS].
     * None of them is a framing error, so the parser is never resynced and video never notices.
     */
    private fun deliverAudio(frame: PcVideoFrame) {
        val format = audioFormat
        if (format == null || format.bytesPerFrame <= 0) {
            audioDropped.incrementAndGet()
            return
        }
        val len = frame.payload.size
        if (len == 0 || len % format.bytesPerFrame != 0 ||
            format.msForBytes(len) > PcLinkProtocol.MAX_AUDIO_CHUNK_MS
        ) {
            audioDropped.incrementAndGet()
            return
        }
        audioChunks.incrementAndGet()
        listener.onAudioChunk(frame.ptsUs, frame.payload)
    }

    // Session bookkeeping, reset by runSession(): when the peer last sent anything (either
    // channel), how many pings it hasn't answered, and whether video ever started (which is what
    // resets the reconnect backoff).
    @Volatile private var lastRxMs = 0L

    /** How long the PC has said nothing. It answers a ping every [PING_INTERVAL_MS] at the latest. */
    val silentMs: Long get() = nowMs() - lastRxMs
    @Volatile private var unansweredPings = 0
    @Volatile private var sessionStreamed = false
    @Volatile private var sessionStartMs = 0L

    private fun effectiveCodecs(): List<PcCodecCapability> =
        codecs.ifEmpty { listOf(PcCodecCapability(MIME_AVC, 1920, 1080, 60)) }

    private suspend fun emitState(state: PcLinkState) {
        withContext(Dispatchers.Main) { listener.onState(state) }
    }

    /**
     * Writes one control line, dressed for whatever this session negotiated: sealed into a §2.18.4
     * envelope once encryption engaged, plain before that.
     *
     * Throws [PcLinkLinkException] once the link is dead — including on a *send*, which is the
     * point: §2.18.6 says a session with a failed envelope has nothing more to say, so a caller that
     * swallowed the read failure still cannot get another message out.
     */
    private fun writeLine(output: OutputStream, line: String) {
        output.write(link.seal(line).toByteArray(Charsets.UTF_8))
        output.flush()
    }

    /**
     * Opens one TCP connection, pinned to the LAN network for the same reason discovery pins its
     * UDP socket (an always-on VPN or an internet-less Wi-Fi otherwise routes us off the LAN).
     * [readTimeoutMs] keeps blocking reads interruptible so cancellation lands promptly.
     */
    private fun openSocket(port: Int, readTimeoutMs: Int): Socket {
        val socket = Socket()
        try {
            bindToLocalNetwork(socket)
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = readTimeoutMs
            return socket
        } catch (t: Throwable) {
            try { socket.close() } catch (_: Throwable) { }
            throw t
        }
    }

    /** Connected, so that only datagrams from the PC come in. */
    private fun openUdpSocket(address: InetAddress, port: Int): DatagramSocket {
        val socket = DatagramSocket()
        try {
            lanNetwork()?.let { runCatching { it.bindSocket(socket) } }
            // A picture comes in a burst, and what does not fit is lost. The system gives what it can.
            socket.receiveBufferSize = UDP_RECEIVE_BUFFER
            socket.connect(address, port)
            return socket
        } catch (t: Throwable) {
            socket.close()
            throw t
        }
    }

    private fun lanNetwork(): Network? =
        (appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.let(::pickLanNetwork)

    /** Best-effort; see PcLinkDiscovery.bindToLocalNetwork for the full why. */
    private fun bindToLocalNetwork(socket: Socket) {
        val network = lanNetwork() ?: return
        try {
            network.bindSocket(socket)
        } catch (_: Exception) {
            // Network vanished between the snapshot and the bind — the unbound socket still works
            // on a normal single-network phone.
        }
    }

    @Suppress("DEPRECATION") // allNetworks: a synchronous snapshot is what a one-shot bind needs
    private fun pickLanNetwork(cm: ConnectivityManager): Network? {
        val networks = try { cm.allNetworks } catch (_: Exception) { return null }
        var ethernet: Network? = null
        for (network in networks) {
            val caps = try { cm.getNetworkCapabilities(network) } catch (_: Exception) { null } ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return network
            if (ethernet == null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                ethernet = network
            }
        }
        return ethernet
    }

    companion object {
        const val MIME_HEVC = "video/hevc"
        const val MIME_AVC = "video/avc"

        const val CONNECT_TIMEOUT_MS = 5000
        const val HANDSHAKE_TIMEOUT_MS = 5000L

        /** §2.5: ping every few seconds so a silent link is noticed. */
        const val PING_INTERVAL_MS = 3000L
        /** A ping has gone unanswered: the connection is most likely gone, see [silentMs]. */
        const val SILENT_MS = PING_INTERVAL_MS + 2000L
        const val LIVENESS_TIMEOUT_MS = 10_000L

        const val RECONNECT_BASE_DELAY_MS = 500L
        const val RECONNECT_MAX_DELAY_MS = 5000L

        /**
         * How long failures may run back-to-back before the client gives up. Nothing restarts it
         * after that while the picture stays on the glasses, so this has to outlast a PC that
         * reboots or sleeps for a while. An attempt every few seconds costs next to nothing.
         */
        const val MAX_RETRY_WINDOW_MS = 30 * 60_000L

        /** Shorter than this (even with frames) counts as a failure, not a working session. */
        const val MIN_GOOD_SESSION_MS = 3000L

        /** Sessions ended by a frame that did not verify, with no good one between, before giving up. */
        const val MAX_SEALED_FAILURES = 4

        /** After a session this long, the next broken seal counts as the first. */
        const val SEALED_GOOD_SESSION_MS = 10 * 60_000L

        private const val CONTROL_READ_TIMEOUT_MS = 1000
        private const val VIDEO_READ_TIMEOUT_MS = 1000
        private const val WRITER_TICK_MS = 200L

        private const val UDP_RECEIVE_BUFFER = 1024 * 1024
        private const val UDP_LOOK_MS = 200L
        private const val UDP_RETRY_MS = 200L

        /** The sound waits for a lost chunk no longer than its player has something to play. */
        private const val UDP_SOUND_WAIT_US = 40_000L

        /**
         * The writer's tick while pointer motion is in flight — one rendered frame, which is
         * exactly §2.19.5's coalescing interval.
         */
        private const val INPUT_TICK_MS = 16L

        /**
         * How long after the last `input` the writer keeps ticking at frame rate.
         *
         * Long enough to cover the gap between two samples of one gesture — including the pause
         * while a finger is lifted and put back down — and short enough that a session nobody is
         * touching goes back to sleep within a blink.
         */
        private const val INPUT_ACTIVE_MS = 400L
        private const val READ_BUFFER = 8 * 1024
        private const val VIDEO_READ_BUFFER = 128 * 1024

        /**
         * What this device can actually decode, most-preferred first: HEVC before AVC (half the
         * bitrate for the same picture on a wireless link), each reported with the maxima of its
         * best hardware decoder. Software-only decoders are ignored — a 3840x1080 desktop stream
         * decoded on the CPU would melt the phone — unless nothing else exists.
         */
        fun deviceCodecs(): List<PcCodecCapability> =
            listOfNotNull(capabilityFor(MIME_HEVC), capabilityFor(MIME_AVC))

        /** Rates we ask for, most-preferred first — see [deviceAudio]. */
        private val AUDIO_RATE_PREFERENCE = intArrayOf(48_000, 44_100)

        /**
         * 48 kHz stereo PCM: what this phone offers when the probe below tells it nothing.
         *
         * Not a guess. It is the rate every server capture path can deliver, the rate both
         * shipped servers negotiate, and the format an [AudioTrack] opens on every Android device
         * this app runs on. Offering it costs nothing if it turns out to be wrong — the audio
         * player reports a failure and the wire goes quiet — and offering *nothing* costs the
         * whole session its sound.
         */
        private val DEFAULT_AUDIO = PcAudioCapability(
            codecs = listOf(PcLinkProtocol.AUDIO_CODEC_PCM_S16LE),
            rates = listOf(48_000),
            channels = 2
        )

        /**
         * What this phone can play back. **Never absent**, because absence is permanent.
         *
         * Probed rather than asserted, but the probe only ever *refines* the answer. That is the
         * field bug this used to have: `hello.audio` being absent tells the server "this client
         * predates audio", which the server then honours for the life of the session — so a probe
         * that came back empty for one second, because the glasses were being plugged in and the
         * output route was mid-switch, cost the user their sound for the whole film. A momentary
         * route state must not decide a session.
         *
         * So: every rate offered is one [AudioTrack] itself accepts for a 16-bit track at the
         * channel count we offer, and the native rate joins the list when it is something else, so
         * a 44.1 kHz-native phone can avoid a resampler if the PC can produce it — but an empty
         * or throwing probe falls back to [DEFAULT_AUDIO] rather than to silence.
         *
         * Mono is claimed only when the probe positively says so: stereo refused *and* mono
         * accepted. Both refused means the probe knows nothing, and guessing mono there would ask
         * the PC to downmix a stereo film for no reason.
         */
        fun deviceAudio(): PcAudioCapability = try {
            val stereo = minBufferSize(48_000, 2) > 0
            val channels = if (!stereo && minBufferSize(48_000, 1) > 0) 1 else 2
            val rates = ArrayList<Int>(3)
            AUDIO_RATE_PREFERENCE.forEach { rate ->
                if (minBufferSize(rate, channels) > 0) rates.add(rate)
            }
            val native = android.media.AudioTrack.getNativeOutputSampleRate(
                android.media.AudioManager.STREAM_MUSIC
            )
            if (native > 0 && !rates.contains(native) && minBufferSize(native, channels) > 0) {
                rates.add(native)
            }
            if (rates.isEmpty()) {
                if (channels == 2) DEFAULT_AUDIO else DEFAULT_AUDIO.copy(channels = 1)
            } else {
                PcAudioCapability(
                    codecs = listOf(PcLinkProtocol.AUDIO_CODEC_PCM_S16LE),
                    rates = rates,
                    channels = channels
                )
            }
        } catch (_: Throwable) {
            // The static AudioTrack entry points throw against the stubbed android.jar under JVM
            // unit tests, and can fail on a device mid-route-change. Neither is a reason to tell
            // the server this client cannot play sound.
            DEFAULT_AUDIO
        }

        /** AudioTrack's own answer for "can I open a 16-bit track like this?" (bytes, or <= 0). */
        private fun minBufferSize(rate: Int, channels: Int): Int = try {
            android.media.AudioTrack.getMinBufferSize(
                rate,
                if (channels >= 2) {
                    android.media.AudioFormat.CHANNEL_OUT_STEREO
                } else {
                    android.media.AudioFormat.CHANNEL_OUT_MONO
                },
                android.media.AudioFormat.ENCODING_PCM_16BIT
            )
        } catch (_: Throwable) {
            0
        }

        private fun capabilityFor(mime: String): PcCodecCapability? {
            val infos = try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            } catch (_: Throwable) {
                return null
            }
            var best: MediaCodecInfo.VideoCapabilities? = null
            var bestIsHardware = false
            for (info in infos) {
                if (info.isEncoder) continue
                if (!info.supportedTypes.any { it.equals(mime, ignoreCase = true) }) continue
                val hardware = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        info.isHardwareAccelerated && !info.isSoftwareOnly
                    } else true
                } catch (_: Throwable) { false }
                if (best != null && bestIsHardware && !hardware) continue
                val video = try {
                    info.getCapabilitiesForType(mime).videoCapabilities
                } catch (_: Throwable) { null } ?: continue
                if (best == null || (hardware && !bestIsHardware)) {
                    best = video
                    bestIsHardware = hardware
                }
            }
            val caps = best ?: return null
            return try {
                PcCodecCapability(
                    mime = mime,
                    maxWidth = caps.supportedWidths.upper,
                    maxHeight = caps.supportedHeights.upper,
                    maxFps = caps.supportedFrameRates.upper
                )
            } catch (_: Throwable) {
                null
            }
        }
    }
}
