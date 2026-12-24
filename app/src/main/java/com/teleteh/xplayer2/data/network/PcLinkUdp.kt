package com.teleteh.xplayer2.data.network

import com.teleteh.xplayer2.util.crypto.ChaCha20Poly1305
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.TreeMap

/**
 * Picture and sound over UDP, `protocol.md` §3.6, without a socket and without a clock: the caller
 * hands in datagrams and the time in microseconds.
 *
 * ```
 * packet = kind u8 | id u32be | seq u64be | ciphertext | tag(16)     (the first 13 bytes are the AAD)
 * ```
 *
 * Every number is used once: a packet that is sent again gets a new one. Anyone can send a datagram,
 * so one that does not fit is dropped without a word and never ends the session.
 */
object PcLinkUdp {
    /** `udp.v` of `hello` and `config`. */
    const val VERSION = 1

    const val MAX_PACKET_LEN = 1200
    const val HEADER_LEN = 13
    const val MAX_TEXT_LEN = MAX_PACKET_LEN - HEADER_LEN - ChaCha20Poly1305.TAG_LEN
    const val MEDIA_HEADER_LEN = 17

    /** What every part of a frame but the last carries. */
    const val PART_LEN = MAX_TEXT_LEN - MEDIA_HEADER_LEN

    const val S2C_INFO = "XPL2 v3 udp s2c"
    const val C2S_INFO = "XPL2 v3 udp c2s"

    const val MEDIA = 1
    const val REPORT = 2
    const val PROBE = 3
    const val PROBE_ANSWER = 4

    const val MAX_PARTS = (PcLinkProtocol.MAX_PAYLOAD_LEN + PART_LEN - 1) / PART_LEN
}

/** `config.udp`: the port of the PC to send to, and the number every packet of the session starts with. */
data class PcUdpOffer(val port: Int, val id: Long) {
    companion object {
        /** Null for anything that is not an offer this app can take: the stream then stays on TCP. */
        fun parse(obj: JSONObject?): PcUdpOffer? {
            if (obj == null || obj.optInt("v") != PcLinkUdp.VERSION) return null
            val port = obj.optInt("port", -1)
            val id = obj.optLong("id", -1L)
            return PcUdpOffer(port, id).takeIf { port in 1..0xFFFF && id in 0..0xFFFF_FFFFL }
        }
    }
}

/** A packet whose tag was verified and that was not seen before. */
class PcUdpPacket(val kind: Int, val seq: Long, val text: ByteArray)

/** Seals the packets of one direction. One for the whole session, whatever way the media take meanwhile. */
class PcUdpSealer(private val key: ByteArray, private val id: Long) {
    private var next = 0L

    /** Null once the numbers are spent. */
    fun seal(kind: Int, text: ByteArray): ByteArray? {
        require(text.size <= PcLinkUdp.MAX_TEXT_LEN)
        if (next > PcLinkEnvelope.MAX_COUNTER) return null
        val seq = next++
        val header = ByteBuffer.allocate(PcLinkUdp.HEADER_LEN).put(kind.toByte()).putInt(id.toInt()).putLong(seq).array()
        return header + ChaCha20Poly1305.seal(key, PcLinkEnvelope.nonceFor(seq), text, aad = header)
    }
}

/** Opens the packets of one direction, each once. */
class PcUdpOpener(key: ByteArray, private val id: Long) {
    private val cipher = ChaCha20Poly1305.Opener(key)

    /** The highest number seen plus one, and which of the [WINDOW] before it were seen. */
    private var top = 0L
    private val seen = LongArray(WINDOW / 64)

    /** Null for everything that is not a new packet of this direction. */
    fun open(datagram: ByteArray, length: Int = datagram.size): PcUdpPacket? {
        if (length !in PcLinkUdp.HEADER_LEN + ChaCha20Poly1305.TAG_LEN..PcLinkUdp.MAX_PACKET_LEN) return null
        val header = ByteBuffer.wrap(datagram, 0, PcLinkUdp.HEADER_LEN)
        val kind = header.get().toInt()
        if (header.getInt().toLong() and 0xFFFF_FFFFL != id || kind !in PcLinkUdp.MEDIA..PcLinkUdp.PROBE_ANSWER) return null
        val seq = header.getLong()
        if (seq !in 0..PcLinkEnvelope.MAX_COUNTER || !isNew(seq)) return null
        val text = cipher.open(
            PcLinkEnvelope.nonceFor(seq), datagram, PcLinkUdp.HEADER_LEN, length - PcLinkUdp.HEADER_LEN,
            aadOffset = 0, aadLength = PcLinkUdp.HEADER_LEN
        ) ?: return null
        mark(seq)
        return PcUdpPacket(kind, seq, text)
    }

    private fun word(seq: Long) = (seq % WINDOW / 64).toInt()
    private fun bit(seq: Long) = 1L shl (seq % 64).toInt()

    private fun isNew(seq: Long) = seq >= top || (top - seq <= WINDOW && seen[word(seq)] and bit(seq) == 0L)

    private fun mark(seq: Long) {
        if (seq >= top) {
            if (seq - top >= WINDOW) seen.fill(0L)
            else for (passed in top until seq) seen[word(passed)] = seen[word(passed)] and bit(passed).inv()
            top = seq + 1
        }
        seen[word(seq)] = seen[word(seq)] or bit(seq)
    }

    private companion object {
        const val WINDOW = 4096
    }
}

/** The text of a media packet; the bytes of the frame start at [PcLinkUdp.MEDIA_HEADER_LEN] of [text]. */
class PcUdpMedia private constructor(
    val flags: Int,
    /** Pictures and sound are counted apart. */
    val frame: Long,
    val part: Int,
    val parts: Int,
    val ptsUs: Long,
    val text: ByteArray
) {
    val isAudio: Boolean get() = flags and PcLinkProtocol.FLAG_AUDIO != 0
    val bodyLen: Int get() = text.size - PcLinkUdp.MEDIA_HEADER_LEN

    companion object {
        /** Null when the numbers and the length do not go together. */
        fun decode(text: ByteArray): PcUdpMedia? {
            if (text.size < PcLinkUdp.MEDIA_HEADER_LEN) return null
            val head = ByteBuffer.wrap(text)
            val media = PcUdpMedia(
                flags = head.get().toInt() and 0xFF,
                frame = head.getInt().toLong() and 0xFFFF_FFFFL,
                part = head.getShort().toInt() and 0xFFFF,
                parts = head.getShort().toInt() and 0xFFFF,
                ptsUs = head.getLong(),
                text = text
            )
            val fits = if (media.part + 1 == media.parts) media.bodyLen > 0 || media.parts == 1
            else media.bodyLen == PcLinkUdp.PART_LEN
            return media.takeIf { fits && it.part < it.parts && it.parts <= PcLinkUdp.MAX_PARTS && it.bodyLen <= PcLinkUdp.PART_LEN }
        }
    }
}

/** Parts of one frame that did not come. A [count] of 0 is the whole frame, whose length nobody knows here. */
data class PcUdpMissing(val audio: Boolean, val frame: Long, val part: Int, val count: Int)

/** What the client says about what arrived. */
data class PcUdpReport(
    /** The highest number received, and how long ago. */
    val seq: Long,
    val heldUs: Long,
    /** All bytes received over UDP in this session. */
    val bytes: Long,
    /** Every picture below this number is whole or given up, and the same for the sound. */
    val picture: Long,
    val sound: Long,
    /** A picture was given up: only an IDR helps. */
    val needsIdr: Boolean,
    val missing: List<PcUdpMissing>
) {
    fun encode(): ByteArray {
        val out = ByteBuffer.allocate(REPORT_LEN + missing.size * MISSING_LEN)
            .putLong(seq).putInt(heldUs.toInt()).putLong(bytes).putInt(picture.toInt()).putInt(sound.toInt())
            .put(if (needsIdr) 1 else 0).put(missing.size.toByte())
        for (m in missing) {
            out.put(if (m.audio) 1 else 0).putInt(m.frame.toInt()).putShort(m.part.toShort()).putShort(m.count.toShort())
        }
        return out.array()
    }

    companion object {
        /** How many missing stretches one report can name. The next one names the others. */
        const val MAX_MISSING = 32
        private const val REPORT_LEN = 30
        private const val MISSING_LEN = 9
    }
}

/** One frame that is being put together. */
private class PartialFrame {
    /** Null until the first part came. */
    var have: BooleanArray? = null
    var flags = 0
    private var count = 0
    private var ptsUs = 0L
    private var data = ByteArray(0)
    private var length = 0

    /** Since when, and for how many packets, something of it is known to be missing. */
    var gapSinceUs: Long? = null
    var gapPackets = 0
    var askedUs: Long? = null

    val bytes: Int get() = data.size
    val isWhole: Boolean get() = have.let { it != null && count == it.size }
    val isIdr: Boolean get() = have != null && flags and PcLinkProtocol.FLAG_IDR != 0

    /** Something before the part [sent] did not come. Null: all of it was sent. */
    fun hasGap(sent: Int?): Boolean {
        if (sent == null) return !isWhole
        val have = have ?: return false
        return (0 until minOf(sent, have.size)).any { !have[it] }
    }

    /** False when the packet does not belong to the frame that its first part announced. */
    fun add(media: PcUdpMedia): Boolean {
        val have = have ?: BooleanArray(media.parts).also {
            have = it
            data = ByteArray(media.parts * PcLinkUdp.PART_LEN)
            length = data.size
            flags = media.flags
            ptsUs = media.ptsUs
        }
        if (have.size != media.parts || flags != media.flags || ptsUs != media.ptsUs) return false
        if (!have[media.part]) {
            have[media.part] = true
            count++
            val from = media.part * PcLinkUdp.PART_LEN
            media.text.copyInto(data, from, PcLinkUdp.MEDIA_HEADER_LEN)
            if (media.part + 1 == media.parts) length = from + media.bodyLen
        }
        return true
    }

    fun toFrame() = PcVideoFrame(flags, ptsUs, if (length == data.size) data else data.copyOf(length))
}

/** Pictures or sound: frames with numbers of their own. */
private class Lane(private val isAudio: Boolean) {
    /** The first frame that is neither handed out nor given up. */
    var next = 0L
        private set

    /** Every frame from [next] to the furthest one. */
    val frames = TreeMap<Long, PartialFrame>()

    /** The furthest part that came. All before it was sent. */
    private var topFrame = -1L
    private var topPart = 0

    val first: PartialFrame? get() = frames.firstEntry()?.value
    val hasGap: Boolean get() = frames.values.any { it.gapSinceUs != null }

    fun add(nowUs: Long, media: PcUdpMedia) {
        for (number in next..media.frame) if (number !in frames) frames[number] = PartialFrame()
        if (!frames.getValue(media.frame).add(media)) return
        if (media.frame > topFrame || (media.frame == topFrame && media.part > topPart)) {
            topFrame = media.frame
            topPart = media.part
        }
        for ((number, frame) in frames) {
            if (frame.hasGap(topPart.takeIf { number == topFrame })) {
                if (frame.gapSinceUs == null) frame.gapSinceUs = nowUs
                frame.gapPackets++
            } else {
                frame.gapSinceUs = null
                frame.gapPackets = 0
            }
        }
    }

    /** Gives up every frame below [number]. */
    fun skipTo(number: Long) {
        frames.headMap(number).clear()
        next = maxOf(next, number)
    }

    fun take(): PcVideoFrame? {
        val frame = frames.pollFirstEntry()?.value ?: return null
        next++
        return frame.toFrame()
    }

    /** The first frame has waited in vain for its missing parts. */
    fun isLate(nowUs: Long, waitUs: Long): Boolean = first?.gapSinceUs?.let { nowUs - it >= waitUs } == true

    /** The first frame that is not whole. */
    fun confirmed(): Long = next + frames.values.asSequence().takeWhile { it.isWhole }.count()

    fun ask(nowUs: Long, rttUs: Long, out: MutableList<PcUdpMissing>) {
        for ((number, frame) in frames) {
            val since = frame.gapSinceUs ?: continue
            val asked = frame.askedUs
            val due = if (asked == null) frame.gapPackets >= GAP_PACKETS || nowUs - since >= GAP_US
            else nowUs - asked >= rttUs + rttUs / 2
            if (!due) continue
            if (out.size == PcUdpReport.MAX_MISSING) return
            frame.askedUs = nowUs
            val have = frame.have
            if (have == null) {
                out += PcUdpMissing(isAudio, number, 0, 0)
                continue
            }
            // Of the newest frame only what was sent before the furthest part.
            val sent = if (number == topFrame) topPart else have.size
            var part = 0
            while (part < sent && out.size < PcUdpReport.MAX_MISSING) {
                val from = part
                while (part < sent && !have[part]) part++
                if (part > from) out += PcUdpMissing(isAudio, number, from, part - from) else part++
            }
        }
    }

    private companion object {
        /** A gap is asked for after so many later packets, or after this time. */
        const val GAP_PACKETS = 3
        const val GAP_US = 5_000L
    }
}

/**
 * The client's side of the media over UDP: what it makes of the datagrams that come, and what it sends
 * when. The caller takes the frames out and sends what [nextPacket] gives after every datagram, and
 * again after [idleUs]. One thread at a time.
 */
class PcLinkUdpClient(downKey: ByteArray, upKey: ByteArray, id: Long, private val soundWaitUs: Long) {
    private val opener = PcUdpOpener(downKey, id)
    private val sealer = PcUdpSealer(upKey, id)
    private val pictures = Lane(isAudio = false)
    private val sound = Lane(isAudio = true)

    /** A picture was given up: nothing is handed on before the next IDR. */
    private var needsIdr = false
    private var toldNeedsIdr = false

    private var topSeq = -1L
    private var topAtUs = 0L
    private var bytes = 0L

    private var rttUs = FIRST_RTT_US
    private val rtts = ArrayDeque<Long>()

    private var probes = 0
    /** Null while the PC does not offer UDP. */
    private var probeAtUs: Long? = 0L
    private var reportAtUs = 0L
    private var reportsLeft = 0
    private var reportNow = false

    /** The PC does not offer UDP any more. What still comes is taken. */
    fun stop() {
        probeAtUs = null
    }

    /** The PC offers it again. */
    fun startAgain(nowUs: Long) {
        probes = 0
        probeAtUs = nowUs
    }

    /** Takes a datagram. False when it is not one of this session. */
    fun take(nowUs: Long, datagram: ByteArray, length: Int = datagram.size): Boolean {
        val packet = opener.open(datagram, length) ?: return false
        when (packet.kind) {
            PcLinkUdp.MEDIA -> {
                add(nowUs, PcUdpMedia.decode(packet.text) ?: return false)
                reportsLeft = LAST_REPORTS
            }
            PcLinkUdp.PROBE_ANSWER -> {
                // Of full size, or it does not show that the way carries full packets.
                if (packet.text.size != PcLinkUdp.MAX_TEXT_LEN) return false
                if (rtts.size == RTT_SAMPLES) rtts.removeFirst()
                rtts += (nowUs - ByteBuffer.wrap(packet.text).getLong()).coerceAtLeast(MIN_RTT_US)
                rttUs = rtts.min()
                if (probeAtUs != null) probeAtUs = nowUs + if (rtts.size < RTT_SAMPLES) RTT_PROBE_US else PROBE_US
                probes = FIRST_PROBES
                reportNow = true
            }
            else -> return false
        }
        if (packet.seq > topSeq) {
            topSeq = packet.seq
            topAtUs = nowUs
        }
        bytes += length
        return true
    }

    private fun add(nowUs: Long, media: PcUdpMedia) {
        if (media.isAudio) {
            if (media.frame < sound.next) return
            // Far ahead of the first missing chunk: the oldest are given up.
            if (media.frame - sound.next >= MAX_SOUNDS) sound.skipTo(media.frame - MAX_SOUNDS + 1)
            sound.add(nowUs, media)
            return
        }
        if (media.frame < pictures.next) return
        val more = if (pictures.frames[media.frame]?.have != null) 0 else media.parts * PcLinkUdp.PART_LEN
        if (media.frame - pictures.next >= MAX_PICTURES || pictures.frames.values.sumOf { it.bytes } + more > MAX_PICTURE_BYTES) {
            pictures.skipTo(media.frame)
            needsIdr = true
        }
        pictures.add(nowUs, media)
    }

    /** The next picture for the decoder, in order. Call it until it returns null. */
    fun nextPicture(nowUs: Long): PcVideoFrame? {
        if (!needsIdr) {
            if (pictures.first?.isWhole == true) return handOnPicture()
            if (isPictureLate(nowUs)) {
                pictures.skipTo(pictures.next + 1)
                needsIdr = true
            }
        }
        // A whole IDR needs nothing of what is before it.
        pictures.frames.entries.firstOrNull { it.value.isIdr && it.value.isWhole }?.let {
            pictures.skipTo(it.key)
            needsIdr = false
            return handOnPicture()
        }
        // What follows a lost picture and is no IDR is of no use, and is not asked for.
        while (needsIdr) {
            val first = pictures.first ?: break
            val useless = first.have != null && !first.isIdr
            if (!useless && !isPictureLate(nowUs)) break
            pictures.skipTo(pictures.next + 1)
        }
        return null
    }

    private fun isPictureLate(nowUs: Long) =
        pictures.isLate(nowUs, if (pictures.first?.isIdr == true) IDR_WAIT_US else PICTURE_WAIT_US)

    private fun handOnPicture(): PcVideoFrame? {
        reportNow = true
        return pictures.take()
    }

    /** The next chunk of sound for the player, in order. Call it until it returns null. */
    fun nextSound(nowUs: Long): PcVideoFrame? {
        while (true) {
            val first = sound.first ?: return null
            if (first.isWhole) return sound.take()
            if (!sound.isLate(nowUs, soundWaitUs)) return null
            sound.skipTo(sound.next + 1)
        }
    }

    /** The next datagram to send. Call it until it returns null. */
    fun nextPacket(nowUs: Long): ByteArray? {
        probeAtUs?.let { at ->
            if (nowUs < at) return@let
            probes++
            probeAtUs = nowUs + if (probes < FIRST_PROBES) FIRST_PROBE_US else PROBE_US
            return sealer.seal(PcLinkUdp.PROBE, ByteBuffer.allocate(PcLinkUdp.MAX_TEXT_LEN).putLong(nowUs).array())
        }
        if (topSeq < 0) return null
        // The sound first: it has less time.
        val missing = ArrayList<PcUdpMissing>()
        sound.ask(nowUs, rttUs, missing)
        pictures.ask(nowUs, rttUs, missing)
        val due = reportNow || missing.isNotEmpty() || (needsIdr && !toldNeedsIdr) || nowUs >= reportAtUs + reportEveryUs()
        toldNeedsIdr = needsIdr
        if (!due) return null
        reportNow = false
        reportAtUs = nowUs
        if (reportsLeft > 0) reportsLeft--
        val report = PcUdpReport(
            topSeq, (nowUs - topAtUs).coerceIn(0L, 0xFFFF_FFFFL), bytes, pictures.confirmed(), sound.confirmed(), needsIdr, missing
        )
        return sealer.seal(PcLinkUdp.REPORT, report.encode())
    }

    private fun reportEveryUs() = if (reportsLeft > 0) REPORT_US else IDLE_REPORT_US

    /** How long nothing is to be done when no datagram comes. */
    fun idleUs(nowUs: Long): Long {
        if (pictures.hasGap || sound.hasGap) return LOOK_US
        val next = minOf(probeAtUs ?: Long.MAX_VALUE, if (topSeq < 0) Long.MAX_VALUE else reportAtUs + reportEveryUs())
        return (next - nowUs).coerceAtLeast(0L)
    }

    private companion object {
        /** What is held of unfinished frames at most, whatever the packets claim. */
        const val MAX_PICTURES = 16
        const val MAX_PICTURE_BYTES = 16 * 1024 * 1024
        const val MAX_SOUNDS = 64

        /** An incomplete picture is given up so long after later packets came. */
        const val PICTURE_WAIT_US = 150_000L

        /** An IDR of which something came: the PC sends another one only after this long. */
        const val IDR_WAIT_US = 500_000L

        /** The round trip to count with before the first answer, and the least to believe. */
        const val FIRST_RTT_US = 20_000L
        const val MIN_RTT_US = 1_000L

        /** The shortest of the last answers counts: one of them may have waited in a pause of the network. */
        const val RTT_SAMPLES = 4
        const val RTT_PROBE_US = 1_000_000L

        const val FIRST_PROBES = 20
        const val FIRST_PROBE_US = 50_000L
        /** A way that does not work may work later. */
        const val PROBE_US = 30_000_000L

        /** While media come, for so many reports after the last of them, and then. */
        const val REPORT_US = 20_000L
        const val LAST_REPORTS = 5
        const val IDLE_REPORT_US = 1_000_000L

        /** While something is missing. */
        const val LOOK_US = 5_000L
    }
}

/**
 * Lets the frames of both ways through in the order of their time. What was still in the TCP connection
 * when the stream moved to UDP comes later than the first frames there, and the decoder has already
 * started again with the IDR.
 */
class PcNewestFrames {
    private var pictureUs = Long.MIN_VALUE
    private var soundUs = Long.MIN_VALUE

    /** False for a frame that came too late, whichever way it took. */
    fun takes(frame: PcVideoFrame): Boolean {
        if (frame.ptsUs < (if (frame.isAudio) soundUs else pictureUs)) return false
        if (frame.isAudio) soundUs = frame.ptsUs else pictureUs = frame.ptsUs
        return true
    }
}
