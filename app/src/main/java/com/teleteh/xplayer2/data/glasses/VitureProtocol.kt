package com.teleteh.xplayer2.data.glasses

/**
 * The USB HID protocols of VITURE glasses, as far as this app needs them: 2D or 3D, set and read.
 * No code or library of VITURE is used. Where the facts come from: NOTICE.md.
 *
 * Both generations name the display modes the same way ([MODE_2D], [MODE_3D]) and pack them
 * differently.
 */
object VitureProtocol {

    enum class Generation {
        /** One, One Lite, Pro, Luma, Luma Pro, Luma Cyber: `FF FE` frames with a CRC. */
        FIRST {
            override fun setMode(mode: Int) = firstFrame(FIRST_SET_MODE, byteArrayOf(mode.toByte()))
            override fun getMode() = firstFrame(FIRST_GET_MODE, ByteArray(0))
            override fun modeFromReply(packet: ByteArray, length: Int) = firstModeFromReply(packet, length)
        },

        /** Pro 2, Beast: frames that start with `10 00` and carry a plain sum. */
        SECOND {
            override fun setMode(mode: Int) = secondFrame(SECOND_SET_MODE, byteArrayOf(mode.toByte()))
            override fun getMode() = secondFrame(SECOND_GET_MODE, ByteArray(0))
            override fun modeFromReply(packet: ByteArray, length: Int) = secondModeFromReply(packet, length)
        };

        abstract fun setMode(mode: Int): ByteArray
        abstract fun getMode(): ByteArray

        /** The display mode out of the answer to [getMode], or null when the packet is something else. */
        abstract fun modeFromReply(packet: ByteArray, length: Int): Int?
    }

    const val PACKET_SIZE = 64

    /** 1920 x 1080 at 60 Hz. */
    const val MODE_2D = 0x31

    /** 3840 x 1080 at 60 Hz, half for each eye. */
    const val MODE_3D = 0x32

    /** The first generation takes commands on this interface; motion comes from number 0. */
    const val FIRST_COMMAND_INTERFACE = 1

    /** 3840 wide at 60 and 90 Hz, 1080 or 1200 high. */
    private val MODES_3D = setOf(MODE_3D, 0x35, 0x42, 0x45)

    fun is3d(mode: Int): Boolean = mode in MODES_3D

    // --- first generation ---
    // FF FE | crc u16 | length u16 | 8 zero bytes | command u16 | 2 zero bytes | data, zeros to 64.
    // Little endian. The length counts from byte 6 on, the CRC runs over the length field and that.
    private const val FIRST_GET_MODE = 0x07
    private const val FIRST_SET_MODE = 0x08
    private const val FIRST_DATA = 18

    private fun firstFrame(command: Int, data: ByteArray): ByteArray {
        val frame = ByteArray(PACKET_SIZE)
        frame[0] = 0xFF.toByte()
        frame[1] = 0xFE.toByte()
        val length = FIRST_DATA - 6 + data.size
        frame.putU16(4, length)
        frame.putU16(14, command)
        data.copyInto(frame, FIRST_DATA)
        frame.putU16(2, crc16(frame, 4, length + 2))
        return frame
    }

    /** An answer has `FF FD`, the command again, a status (0: done) and then the value. */
    private fun firstModeFromReply(packet: ByteArray, length: Int): Int? {
        if (length < FIRST_DATA + 2 || packet[0] != 0xFF.toByte() || packet[1] != 0xFD.toByte()) return null
        if (packet.u16(14) != FIRST_GET_MODE || packet[FIRST_DATA] != 0.toByte()) return null
        return packet[FIRST_DATA + 1].toInt() and 0xFF
    }

    /** CRC-16 with the polynomial 0x1021, from 0. */
    private fun crc16(bytes: ByteArray, from: Int, count: Int): Int {
        var crc = 0
        for (i in from until from + count) {
            crc = crc xor ((bytes[i].toInt() and 0xFF) shl 8)
            repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1 }
            crc = crc and 0xFFFF
        }
        return crc
    }

    // --- second generation ---
    // 10 00 | message u16 | payload length u16 | sum of the payload u16 | payload. Little endian.
    private const val SECOND_GET_MODE = 0x3141
    private const val SECOND_SET_MODE = 0x0141
    private const val SECOND_REPLY = 0x2000   // added to the message that is answered
    private const val SECOND_DATA = 8

    private fun secondFrame(message: Int, data: ByteArray): ByteArray {
        val frame = ByteArray(SECOND_DATA + data.size)
        frame[0] = 0x10
        frame.putU16(2, message)
        frame.putU16(4, data.size)
        frame.putU16(6, data.sumOf { it.toInt() and 0xFF })
        data.copyInto(frame, SECOND_DATA)
        return frame
    }

    private fun secondModeFromReply(packet: ByteArray, length: Int): Int? {
        if (length < SECOND_DATA + 2 || packet.u16(0) != 0x0010) return null
        if (packet.u16(2) != SECOND_GET_MODE + SECOND_REPLY || packet[SECOND_DATA] != 0.toByte()) return null
        return packet[SECOND_DATA + 1].toInt() and 0xFF
    }

    private fun ByteArray.u16(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

    private fun ByteArray.putU16(at: Int, value: Int) {
        this[at] = value.toByte()
        this[at + 1] = (value shr 8).toByte()
    }
}
