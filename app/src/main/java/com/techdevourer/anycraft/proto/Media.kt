package com.techdevourer.anycraft.proto

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Puts the radio pieces of each JPEG picture back together. Incomplete or damaged pictures are dropped. */
class VideoAssembler(private val onPicture: (ByteArray) -> Unit) {
    private var frame = -1
    private var picture = ByteArray(0)
    private var pieces = BooleanArray(0)
    private var missing = 0
    private var crc = 0L

    fun reset() {
        frame = -1
        missing = 0
    }

    fun feed(p: ByteArray) {
        if (p.size <= HEADER) return
        val header = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN)
        val number = header.short.toInt() and 0xFFFF
        val index = header.get().toInt() and 0xFF
        val count = header.get().toInt() and 0xFF
        val total = header.int
        val pictureCrc = header.int.toLong() and 0xFFFFFFFFL
        val offset = header.int
        val length = p.size - HEADER
        if (total !in 1..MAX_PICTURE || index >= count || offset < 0 || offset > total - length) return

        if (number != frame) {
            // A late piece of a picture that was already given up. A big step back is a restarted craft.
            val step = (number - frame).toShort().toInt()
            if (frame >= 0 && step in -LATE_FRAMES until 0) return
            frame = number
            picture = ByteArray(total)
            pieces = BooleanArray(count)
            missing = count
            crc = pictureCrc
        }
        if (missing == 0 || total != picture.size || count != pieces.size || pieces[index]) return
        pieces[index] = true
        p.copyInto(picture, offset, HEADER, p.size)
        if (--missing == 0 && Checksums.crc32(picture) == crc) onPicture(picture)
    }

    private companion object {
        const val HEADER = 16
        const val MAX_PICTURE = 400_000
        const val LATE_FRAMES = 16
    }
}

/** The craft's sound: G.711 mu-law, 8000 samples a second, mono. */
object MuLaw {
    const val SAMPLE_RATE = 8000
    private const val HEADER = 4
    private const val FORMAT = 1

    private val table = ShortArray(256) { raw ->
        val b = raw.inv() and 0xFF
        val magnitude = ((((b and 15) shl 3) + 0x84) shl ((b shr 4) and 7)) - 0x84
        (if (b and 0x80 != 0) -magnitude else magnitude).toShort()
    }

    /** Decodes an AUDIO message, or returns null when it is not in the known format. */
    fun decode(p: ByteArray): ShortArray? {
        if (p.size <= HEADER || p[2].toInt() != FORMAT) return null
        return ShortArray(p.size - HEADER) { table[p[HEADER + it].toInt() and 0xFF] }
    }
}
