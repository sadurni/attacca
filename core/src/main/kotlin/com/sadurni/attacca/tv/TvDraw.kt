package com.sadurni.attacca.tv

import com.sadurni.attacca.diorama.DrawList
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Attacca O'rama on the TV: the computer draws each frame (a [DrawList], at the TV's own size) and
 * sends it to the TV, which only paints it. A frame goes in a few datagrams to [TvProtocol.STATE_PORT],
 * each whole in itself (shapes are not cut across them), so the TV paints a frame once all of its
 * datagrams are in and keeps the last whole one meanwhile.
 *
 * Datagram: "ATVD", frame number (u32), datagram index and count (u8, u8), 2 bytes free; the first
 * one then has the camera (zoom, pivot x, y, shift x, y: f32). Then shapes, each: kind (u8, as
 * [DrawList.Kind]), colour (ARGB, u32), and by kind, with lengths in quarter pixels (s16) and
 * turns in thousandths of a radian (s16):
 * - POLYGON: count (u16), points x, y…; LINE: width, count, points…
 * - RECT: left, top, right, bottom; GRADIENT: bottom colour (u32), left, top, right, bottom
 * - CIRCLE: x, y, radius; RING: width, x, y, radius
 * - COVER: x, y, side, turn; TEXT: x, y, height, turn, length (u8), characters (ASCII).
 * All big-endian, as the Wii reads it.
 */
object TvDraw {
    const val MAGIC = 0x41545644 // "ATVD"
    const val HEADER = 12
    const val CAMERA = 20

    /**
     * Room for shapes in one datagram (so that it goes as one network packet); a shape bigger than
     * that (a long polygon) goes alone in a bigger one.
     */
    const val ROOM = 1400

    /** The most one shape may take. */
    const val BIGGEST = 16_000

    /** Points closer than this to the one kept before (in pixels) are left out: the TV cannot show them apart. */
    private const val CLOSE = 2f

    private fun q(v: Float): Short = (v * 4f).roundToInt().coerceIn(-32768, 32767).toShort()

    /** One shape's bytes into [out] (cleared first); false for a shape the TV does not paint. */
    private fun shape(list: DrawList, i: Int, out: ByteBuffer, w: Float, h: Float): Boolean {
        out.clear()
        val c = list.coords
        val s = list.starts[i]
        val n = list.counts[i]
        val kind = list.kinds[i]
        if ((list.colors[i] ushr 24) == 0 && kind != DrawList.Kind.GRADIENT) return false
        out.put(kind.toByte())
        out.putInt(list.colors[i])
        when (kind) {
            DrawList.Kind.POLYGON, DrawList.Kind.LINE -> {
                if (kind == DrawList.Kind.LINE) out.putShort(q(list.widths[i]))
                val countAt = out.position()
                out.putShort(0)
                var kept = 0
                var lastX = Float.NaN
                var lastY = Float.NaN
                var k = 0
                while (k + 1 < n) {
                    val x = c[s + k]
                    val y = c[s + k + 1]
                    val last = k + 2 >= n
                    if (lastX.isNaN() || last || abs(x - lastX) + abs(y - lastY) >= CLOSE) {
                        if (out.remaining() < 4) return false
                        out.putShort(q(x)); out.putShort(q(y))
                        lastX = x; lastY = y
                        kept++
                    }
                    k += 2
                }
                if (kept < (if (kind == DrawList.Kind.LINE) 2 else 3)) return false
                out.putShort(countAt, kept.toShort())
            }
            DrawList.Kind.RECT -> for (k in 0 until 4) out.putShort(q(c[s + k]))
            DrawList.Kind.GRADIENT -> {
                out.putInt(list.colors2[i])
                for (k in 0 until 4) out.putShort(q(c[s + k]))
            }
            DrawList.Kind.CIRCLE -> {
                // Off the screen altogether: left out.
                if (c[s] + c[s + 2] < 0 || c[s] - c[s + 2] > w || c[s + 1] + c[s + 2] < 0 || c[s + 1] - c[s + 2] > h * 2) return false
                for (k in 0 until 3) out.putShort(q(c[s + k]))
            }
            DrawList.Kind.RING -> {
                out.putShort(q(list.widths[i]))
                for (k in 0 until 3) out.putShort(q(c[s + k]))
            }
            DrawList.Kind.COVER -> {
                for (k in 0 until 3) out.putShort(q(c[s + k]))
                out.putShort((c[s + 3] * 1000f).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            DrawList.Kind.TEXT -> {
                for (k in 0 until 3) out.putShort(q(c[s + k]))
                out.putShort((c[s + 3] * 1000f).roundToInt().coerceIn(-32768, 32767).toShort())
                val text = TvProtocol.plain(list.texts[i] ?: "", 60).toByteArray(Charsets.US_ASCII)
                out.put(text.size.toByte())
                out.put(text)
            }
            else -> return false
        }
        out.flip()
        return true
    }

    /**
     * [list], drawn at [w] × [h], as the datagrams of frame [number]. Shapes beyond what fits are
     * left out (the last ones drawn: things in front), which a frame of O'rama never comes near.
     */
    fun datagrams(list: DrawList, number: Int, w: Float, h: Float, maxDatagrams: Int = 64): List<ByteArray> {
        val packets = ArrayList<ByteBuffer>()
        fun fresh(): ByteBuffer = ByteBuffer.allocate(HEADER + CAMERA + BIGGEST).also {
            it.putInt(MAGIC); it.putInt(number); it.putShort(0); it.putShort(0)
            packets.add(it)
        }
        var packet = fresh()
        packet.putFloat(list.zoom); packet.putFloat(list.pivotX); packet.putFloat(list.pivotY)
        packet.putFloat(list.shiftX); packet.putFloat(list.shiftY)
        val one = ByteBuffer.allocate(BIGGEST)
        val emptyAt = HEADER
        for (i in 0 until list.size) {
            if (!shape(list, i, one, w, h)) continue
            val inPacket = packet.position() - emptyAt - (if (packets.size == 1) CAMERA else 0)
            if (inPacket > 0 && inPacket + one.remaining() > ROOM) {
                if (packets.size == maxDatagrams) break
                packet = fresh()
            }
            packet.put(one)
        }
        val count = packets.size
        return packets.mapIndexed { index, b ->
            b.put(8, index.toByte())
            b.put(9, count.toByte())
            b.array().copyOf(b.position())
        }
    }
}
