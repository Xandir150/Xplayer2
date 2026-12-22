package com.teleteh.xplayer2.data.network

import com.teleteh.xplayer2.util.crypto.ChaCha20Poly1305
import java.io.IOException

/**
 * The frames of a video connection on a session of encryption version 3, `protocol.md` §3.5:
 *
 * ```
 * "XPV2" | flags u8 | len u32be | pts_us u64be | ciphertext | tag(16)
 * ```
 *
 * ChaCha20-Poly1305 with the 17 header bytes as sent for the additional data, and the number of the
 * frame on this connection for the nonce: 0 for the first, one more for each next, picture and
 * sound together. The number is not on the wire, so a frame that was repeated, removed or moved
 * does not open. [key] belongs to one connection ([PcLinkSessionKeys.mediaKey]).
 *
 * Unlike [PcVideoFrameParser] there is no resync: another magic, a length that cannot be, or a tag
 * that does not verify ends the connection, and so does a frame after number 2^53 - 1. [nextFrame] throws, and keeps throwing the same error.
 * Nothing of a frame is handed out before its tag verified.
 */
class PcSealedFrameParser(
    private val key: ByteArray,
    private val maxPayloadLen: Int = PcLinkProtocol.MAX_PAYLOAD_LEN,
    /** The number of the next frame. A connection always starts at 0; only a test starts later. */
    private var frameNumber: Long = 0L
) : PcFrameParser() {

    private var failure: PcSealedFrameException? = null

    override fun nextFrame(): PcVideoFrame? {
        failure?.let { throw it }
        val avail = size - pos
        if (avail < PcLinkProtocol.SEALED_MAGIC.size) return null
        if (frameNumber > PcLinkEnvelope.MAX_COUNTER) throw die("counter", "a frame after the last number")
        if (!startsWith(PcLinkProtocol.SEALED_MAGIC, pos)) throw die("magic", "a frame that is not sealed")
        if (avail < PcLinkProtocol.HEADER_LEN) return null

        val len = readU32(pos + 5)
        if (len < ChaCha20Poly1305.TAG_LEN || len > maxPayloadLen) {
            throw die("length", "a sealed frame of $len bytes")
        }
        val sealedLen = len.toInt()
        if (avail < PcLinkProtocol.HEADER_LEN + sealedLen) return null

        val start = pos + PcLinkProtocol.HEADER_LEN
        val payload = ChaCha20Poly1305.open(
            key, PcLinkEnvelope.nonceFor(frameNumber),
            data = buf, offset = start, length = sealedLen,
            aadOffset = pos, aadLength = PcLinkProtocol.HEADER_LEN
        ) ?: throw die("tag", "a frame that failed authentication")
        val frame = PcVideoFrame(buf[pos + 4].toInt() and 0xFF, readU64(pos + 9), payload)
        frameNumber++
        pos = start + sealedLen
        return frame
    }

    private fun die(code: String, detail: String) =
        PcSealedFrameException(code, detail).also { failure = it }
}

/**
 * Why a sealed video connection ended; [code] is the name the test vectors use, where they have one. An [IOException],
 * so that it takes the same way out of the session as a dropped socket.
 */
class PcSealedFrameException(val code: String, detail: String) : IOException("$detail on the video connection")
