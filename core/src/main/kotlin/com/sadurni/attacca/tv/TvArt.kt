package com.sadurni.attacca.tv

/**
 * Art-tacca's painting for a TV that shows it: sent over the World's connection ([TvWorld], version
 * 2, when the TV's line says "A"), as a picture cut in squares of [PIECE] × [PIECE] pixels, only the
 * squares that changed since they were last sent.
 *
 * Message [ART] (then packed as the land is): the picture's width, height (u16, multiples of
 * [PIECE]), how many squares (u16), and each square: its column and row (u16), then its pixels row
 * after row, RGB565 (u16). A message with no squares keeps the TV's picture alive (it stops showing
 * one that has not been heard of for a few seconds).
 */
class TvArt {
    private var w = 0
    private var h = 0
    /** The squares as last sent (RGB565), by square, row after row. */
    private var sent: Array<ShortArray?> = emptyArray()
    private var startAt = 0
    private var lastMs = 0L

    /** Everything is sent again (a new connection, or another size). */
    fun reset() {
        w = 0
        h = 0
        sent = emptyArray()
    }

    /**
     * The messages for a new picture [argb] of [width] × [height] (multiples of [PIECE]): the squares
     * that changed, at most [most] of them (the rest next time), or a message keeping it alive.
     */
    fun changes(argb: IntArray, width: Int, height: Int, nowMs: Long, most: Int = 48): List<ByteArray> {
        require(width % PIECE == 0 && height % PIECE == 0 && argb.size >= width * height)
        if (width != w || height != h) {
            w = width
            h = height
            sent = arrayOfNulls((w / PIECE) * (h / PIECE))
            startAt = 0
        }
        val across = w / PIECE
        val count = sent.size
        val changed = ArrayList<Pair<Int, ShortArray>>()
        var k = 0
        while (k < count && changed.size < most) {
            val i = (startAt + k) % count
            k++
            val square = square(argb, i % across, i / across)
            if (differs(sent[i], square)) changed += i to square
        }
        startAt = (startAt + k) % count
        val out = ArrayList<ByteArray>()
        for (group in changed.chunked(PER_MESSAGE)) {
            out += TvWorld.message(ART) {
                writeShort(w); writeShort(h); writeShort(group.size)
                for ((i, sq) in group) {
                    writeShort(i % across); writeShort(i / across)
                    for (p in sq) writeShort(p.toInt())
                }
            }
            for ((i, sq) in group) sent[i] = sq
        }
        if (out.isEmpty() && nowMs - lastMs >= KEEP_ALIVE_MS) out += TvWorld.message(ART) { writeShort(w); writeShort(h); writeShort(0) }
        if (out.isNotEmpty()) lastMs = nowMs
        return out
    }

    private fun square(argb: IntArray, tx: Int, ty: Int): ShortArray {
        val sq = ShortArray(PIECE * PIECE)
        var n = 0
        for (y in 0 until PIECE) {
            val row = (ty * PIECE + y) * w + tx * PIECE
            for (x in 0 until PIECE) {
                val c = argb[row + x]
                sq[n++] = ((((c shr 19) and 0x1F) shl 11) or (((c shr 10) and 0x3F) shl 5) or ((c shr 3) and 0x1F)).toShort()
            }
        }
        return sq
    }

    /** Whether a square looks different from how it was sent: enough of its pixels moved by more than a step. */
    private fun differs(before: ShortArray?, now: ShortArray): Boolean {
        if (before == null) return true
        var moved = 0
        for (i in now.indices) {
            val a = before[i].toInt()
            val b = now[i].toInt()
            if (a == b) continue
            val dr = kotlin.math.abs(((a shr 11) and 0x1F) - ((b shr 11) and 0x1F))
            val dg = kotlin.math.abs(((a shr 5) and 0x3F) - ((b shr 5) and 0x3F)) / 2
            val db = kotlin.math.abs((a and 0x1F) - (b and 0x1F))
            if (dr > 1 || dg > 1 || db > 1) moved++
            if (moved > MOVED) return true
        }
        return false
    }

    companion object {
        const val ART = 8
        const val PIECE = 32
        private const val PER_MESSAGE = 40
        private const val MOVED = 12
        private const val KEEP_ALIVE_MS = 1000L

        /**
         * How often a new picture is taken: with each step of the painter, so that the TV's painting
         * moves as smoothly as the window's (a few squares at a time, not a burst twice a second).
         */
        const val EVERY_MS = 100L
    }
}
