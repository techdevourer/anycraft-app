package com.techdevourer.anycraft.proto

import java.util.zip.CRC32

/** One message in either direction. See USB_PROTOCOL.md, section 2. */
class Frame(val type: Int, val seq: Int, val payload: ByteArray)

object Checksums {
    private val crc8Table = IntArray(256) { start ->
        var c = start
        repeat(8) { c = if (c and 0x80 != 0) (c shl 1) xor 0x07 else c shl 1 }
        c and 0xFF
    }

    /** CRC-8, polynomial 0x07, start 0, not reflected. */
    fun crc8(bytes: ByteArray, from: Int, to: Int): Int {
        var c = 0
        for (i in from until to) c = crc8Table[c xor (bytes[i].toInt() and 0xFF)]
        return c
    }

    /** The normal zip CRC-32, as an unsigned value. */
    fun crc32(bytes: ByteArray, from: Int = 0, length: Int = bytes.size): Long =
        CRC32().apply { update(bytes, from, length) }.value
}

object Frames {
    const val SYNC0 = 0xAC
    const val SYNC1 = 0x55
    const val HEADER_SIZE = 7
    const val CRC_SIZE = 4
    const val MAX_PAYLOAD = 2048

    fun encode(type: Int, seq: Int, payload: ByteArray): ByteArray {
        require(payload.size <= MAX_PAYLOAD) { "payload too long" }
        val out = ByteArray(HEADER_SIZE + payload.size + CRC_SIZE)
        out[0] = SYNC0.toByte()
        out[1] = SYNC1.toByte()
        out[2] = type.toByte()
        out[3] = seq.toByte()
        out[4] = payload.size.toByte()
        out[5] = (payload.size shr 8).toByte()
        out[6] = Checksums.crc8(out, 0, 6).toByte()
        payload.copyInto(out, HEADER_SIZE)
        val end = HEADER_SIZE + payload.size
        val crc = Checksums.crc32(out, 0, end)
        for (i in 0 until CRC_SIZE) out[end + i] = (crc shr (8 * i)).toByte()
        return out
    }
}

/** Cuts the incoming byte stream into frames, skipping boot text and anything damaged. */
class FrameParser(private val onFrame: (Frame) -> Unit) {
    private val buffer = ByteArray(64 * 1024)
    private var start = 0
    private var end = 0

    fun reset() {
        start = 0
        end = 0
    }

    fun feed(bytes: ByteArray, count: Int = bytes.size) {
        var taken = 0
        while (taken < count) {
            if (start > 0) {
                buffer.copyInto(buffer, 0, start, end)
                end -= start
                start = 0
            }
            // parse() never leaves more than one unfinished frame behind, so there is always room.
            val part = minOf(count - taken, buffer.size - end)
            bytes.copyInto(buffer, end, taken, taken + part)
            end += part
            taken += part
            parse()
        }
    }

    private fun at(index: Int) = buffer[start + index].toInt() and 0xFF

    private fun parse() {
        while (true) {
            while (start < end && at(0) != Frames.SYNC0) start++
            val available = end - start
            if (available < Frames.HEADER_SIZE) return
            val length = at(4) or (at(5) shl 8)
            val headerGood = at(1) == Frames.SYNC1 && length <= Frames.MAX_PAYLOAD &&
                Checksums.crc8(buffer, start, start + 6) == at(6)
            if (!headerGood) {
                start++
                continue
            }
            val bodyEnd = Frames.HEADER_SIZE + length
            if (available < bodyEnd + Frames.CRC_SIZE) return
            var expected = 0L
            for (i in 0 until Frames.CRC_SIZE) expected = expected or (at(bodyEnd + i).toLong() shl (8 * i))
            if (Checksums.crc32(buffer, start, bodyEnd) != expected) {
                start++
                continue
            }
            val frame = Frame(at(2), at(3), buffer.copyOfRange(start + Frames.HEADER_SIZE, start + bodyEnd))
            start += bodyEnd + Frames.CRC_SIZE
            onFrame(frame)
        }
    }
}
