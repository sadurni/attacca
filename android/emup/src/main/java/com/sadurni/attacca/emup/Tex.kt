package com.sadurni.attacca.emup

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The textures, made once from noise and a few rules (nothing is loaded): 64 × 64 greys that repeat
 * seamlessly (their brightness also how much they cover), with their smaller copies for the distance.
 * The colours come from the scenery and the monsters; the textures give them grain, joints and wear.
 */
object Tex {
    const val PLAIN = 0; const val ASPHALT = 1; const val PAVE = 2; const val BRICK = 3; const val PLASTER = 4
    const val WINDOW = 5; const val DOOR = 6; const val STONE = 7; const val FLAGS = 8; const val WOOD = 9
    const val METAL = 10; const val SKIN = 11; const val CLOTH = 12; const val BOARDS = 13; const val SHUTTER = 14
    /** From here on, soft shapes. */
    const val GLOW = 15; const val SPLAT = 16; const val HOLE = 17; const val FOG = 18; const val WEB = 19
    const val FONT = 20
    const val COUNT = 21

    private const val N = 64
    val ids = IntArray(COUNT)

    /** Metres of surface each repeat covers. */
    val metres = floatArrayOf(1f, 2.2f, 1.6f, 1.3f, 2.6f, 1f, 1f, 2.4f, 1.8f, 1.2f, 1f, 0.6f, 0.7f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f)

    private fun hash2(x: Int, y: Int, s: Int): Int {
        var h = (x and (N - 1)) * 374761393 + (y and (N - 1)) * 668265263 + s * -2048144789
        h = (h xor (h ushr 13)) * 1274126177
        return h xor (h ushr 16)
    }

    private fun cell(x: Int, y: Int, s: Int) = (hash2(x, y, s) and 0xFFFF) / 65535f

    private fun noise(x: Float, y: Float, size: Int, s: Int): Float {
        val fx = x / size; val fy = y / size
        val ix = floor(fx).toInt(); val iy = floor(fy).toInt()
        var tx = fx - ix; var ty = fy - iy
        tx = tx * tx * (3 - 2 * tx); ty = ty * ty * (3 - 2 * ty)
        val period = N / size
        val x0 = ((ix % period) + period) % period; val y0 = ((iy % period) + period) % period
        val x1 = (x0 + 1) % period; val y1 = (y0 + 1) % period
        val a = cell(x0, y0, s); val b = cell(x1, y0, s); val c = cell(x0, y1, s); val d = cell(x1, y1, s)
        return a + (b - a) * tx + (c - a) * ty + (a - b - c + d) * tx * ty
    }

    private fun fbm(x: Int, y: Int, s: Int): Float {
        val fx = x.toFloat(); val fy = y.toFloat()
        return noise(fx, fy, 16, s) * 0.5f + noise(fx, fy, 8, s + 1) * 0.25f + noise(fx, fy, 4, s + 2) * 0.15f + noise(fx, fy, 2, s + 3) * 0.1f
    }

    private fun grain(x: Int, y: Int, s: Int) = cell(x, y, s + 77)

    private fun crack(x: Int, y: Int, s: Int): Float {
        val v = abs(noise(x.toFloat(), y.toFloat(), 16, s) - 0.5f) + abs(noise(x.toFloat(), y.toFloat(), 8, s + 5) - 0.5f) * 0.4f
        return if (v < 0.025f) 1 - v / 0.025f else 0f
    }

    private fun n(x: Int, y: Int, size: Int, s: Int) = noise(x.toFloat(), y.toFloat(), size, s)

    private fun brick(x: Int, y: Int): Float {
        val row = y / 8; val off = (row % 2) * 8
        val bx = ((x + off) % 64) / 16; val gx = (x + off) % 16; val gy = y % 8
        var v = 0.68f + (cell(bx, row, 31) - 0.5f) * 0.35f + (fbm(x, y, 32) - 0.5f) * 0.2f + (grain(x, y, 33) - 0.5f) * 0.18f
        if (gx < 1 || gy < 1) v = 0.42f + grain(x, y, 34) * 0.1f
        if (cell(bx, row, 35) > 0.93f && gy > 1 && gx > 1) v *= 0.75f
        return v
    }

    private fun wood(x: Int, y: Int): Float {
        val plank = y / 16; val gy = y % 16
        val ring = sin((x + cell(plank, 0, 91) * 64) * 0.35f + n(x, y, 8, 92) * 6) * 0.5f + 0.5f
        var v = 0.55f + (cell(plank, 1, 93) - 0.5f) * 0.25f + ring * 0.18f + (grain(x, y, 94) - 0.5f) * 0.08f
        if (gy < 1) v *= 0.4f
        return v
    }

    private fun radial(x: Int, y: Int): Float { val dx = (x - 31.5f) / 31.5f; val dy = (y - 31.5f) / 31.5f; return sqrt(dx * dx + dy * dy) }

    private fun pattern(t: Int, x: Int, y: Int): Float = when (t) {
        PLAIN -> 0.5f
        ASPHALT -> {
            var v = 0.62f + (fbm(x, y, 11) - 0.5f) * 0.35f + (grain(x, y, 12) - 0.5f) * 0.32f
            if (grain(x, y, 13) > 0.97f) v += 0.25f
            v - crack(x, y, 14) * 0.35f
        }
        PAVE -> {
            val gx = x % 32; val gy = y % 32; val slab = (x / 32) + (y / 32) * 2
            var v = 0.7f + (cell(slab, 0, 21) - 0.5f) * 0.18f + (fbm(x, y, 22) - 0.5f) * 0.25f + (grain(x, y, 23) - 0.5f) * 0.15f
            if (gx < 1 || gy < 1) v *= 0.45f else if (gx < 2 || gy < 2) v *= 0.8f
            v - crack(x, y, 24) * 0.3f
        }
        BRICK -> brick(x, y)
        PLASTER -> {
            var v = 0.72f + (fbm(x, y, 41) - 0.5f) * 0.3f + (grain(x, y, 42) - 0.5f) * 0.1f
            val stain = n(x, y, 32, 43)
            if (stain > 0.62f) v -= (stain - 0.62f) * 0.9f
            if (n(x, y, 16, 44) > 0.74f) v = brick(x, y) * 0.85f
            v - crack(x, y, 45) * 0.4f
        }
        WINDOW -> {
            val frame = x < 5 || x > 58 || y < 5 || y > 58
            val bar = abs(x - 32) < 3 || abs(y - 30) < 3
            if (frame) 0.35f + grain(x, y, 51) * 0.1f else if (bar) 0.3f else 0.8f + (n(x, y, 16, 52) - 0.5f) * 0.3f + if (y < 30) 0.06f else 0f
        }
        DOOR -> {
            var v = 0.55f + (noise(x / 3f, y * 2f, 8, 61) - 0.5f) * 0.25f
            val px = x % 32; val py = y % 32
            if (px < 3 || py < 3 || px > 29 || py > 29) v *= 0.6f
            if (abs(x - 50) < 3 && abs(y - 32) < 3) v = 0.95f
            v
        }
        STONE -> {
            val row = y / 16; val gy = y % 16
            val w = 16 + (cell(row, 0, 71) * 3).toInt() * 8
            val off = (cell(row, 1, 72) * 64).toInt()
            val gx = (x + off) % w; val block = (x + off) / w
            var v = 0.62f + (cell(block, row, 73) - 0.5f) * 0.3f + (fbm(x, y, 74) - 0.5f) * 0.3f + (grain(x, y, 75) - 0.5f) * 0.12f
            if (gx < 2 || gy < 2) v *= 0.5f
            v - crack(x, y, 76) * 0.3f
        }
        FLAGS -> {
            val row = y / 21; val off = (row % 2) * 13
            val gx = (x + off) % 32; val gy = y % 21; val flag = (x + off) / 32 + row * 3
            var v = 0.6f + (cell(flag, 0, 81) - 0.5f) * 0.3f + (fbm(x, y, 82) - 0.5f) * 0.35f
            if (gx < 2 || gy < 2) v *= 0.4f
            if (n(x, y, 8, 83) > 0.7f) v *= 0.85f
            v
        }
        WOOD -> wood(x, y)
        METAL -> {
            var v = 0.6f + (noise(x.toFloat(), y * 8f, 16, 101) - 0.5f) * 0.15f + (grain(x, y, 102) - 0.5f) * 0.1f
            if (n(x, y, 16, 103) > 0.68f) v -= 0.25f
            val rx = x % 32; val ry = y % 32
            if ((rx - 4) * (rx - 4) + (ry - 4) * (ry - 4) < 5) v = 0.95f
            v
        }
        SKIN -> {
            var v = 0.7f + (fbm(x, y, 111) - 0.5f) * 0.45f + (grain(x, y, 112) - 0.5f) * 0.12f
            if (abs(n(x, y, 16, 113) - 0.5f) < 0.03f) v -= 0.2f
            if (n(x, y, 8, 114) > 0.75f) v -= 0.25f
            v
        }
        CLOTH -> {
            val weave = (if ((x + y) % 4 < 2) 0.08f else -0.08f) + (if ((x - y + 64) % 4 < 2) 0.04f else -0.04f)
            var v = 0.66f + weave + (fbm(x, y, 121) - 0.5f) * 0.4f
            if (n(x, y, 16, 122) > 0.72f) v *= 0.55f
            if (n(x, y, 8, 123) > 0.8f) v = 0.12f
            v
        }
        BOARDS -> {
            val gx = x % 16
            var v = wood(y, x) * 0.95f
            if (gx < 2) v = 0.15f
            if ((abs(y - 8) < 2 || abs(y - 55) < 2) && abs(gx - 8) < 2) v = 0.9f
            v
        }
        SHUTTER -> {
            var v = 0.6f + (if (y % 6 < 1) -0.3f else if (y % 6 < 2) 0.15f else 0f) + (fbm(x, y, 131) - 0.5f) * 0.25f
            if (n(x, y, 16, 132) > 0.7f) v -= 0.2f
            v
        }
        GLOW -> { val v = 1 - radial(x, y); (v * v * (0.6f + 0.4f * v)).coerceIn(0f, 1f) }
        SPLAT -> {
            val dx = x - 31.5f; val dy = y - 31.5f
            val a = atan2(dy, dx); val r = sqrt(dx * dx + dy * dy) / 31.5f
            val edge = 0.45f + 0.25f * sin(a * 5 + 1) * sin(a * 3 + 2) + (noise(cos(a) * 20 + 32, sin(a) * 20 + 32, 8, 141) - 0.5f) * 0.3f
            var v = if (r < edge) 0.95f else 0f
            for (i in 0 until 9) {
                val da = cell(i, 0, 142) * 6.283f; val dr = 0.6f + cell(i, 1, 142) * 0.32f; val rr = 2 + cell(i, 2, 142) * 3
                val px = 31.5f + cos(da) * dr * 31.5f; val py = 31.5f + sin(da) * dr * 31.5f
                if ((x - px) * (x - px) + (y - py) * (y - py) < rr * rr) v = 0.9f
            }
            v
        }
        HOLE -> {
            val r = radial(x, y); val a = atan2(y - 31.5f, x - 31.5f)
            if (r < 0.16f) 1f else {
                val rays = abs(sin(a * 3.5f + 0.7f)).pow(12) * (if (r < 0.7f) 1f else 0f) * (1 - r)
                val ring = if (r < 0.42f) 0.55f * (1 - r / 0.42f) else 0f
                (ring + rays * 0.8f).coerceIn(0f, 1f)
            }
        }
        FOG -> ((1 - radial(x, y)) * (0.55f + fbm(x, y, 151) * 0.9f)).coerceIn(0f, 1f)
        WEB -> {
            val r = sqrt((x * x + y * y).toFloat()); val a = atan2(y.toFloat(), x.toFloat())
            val spoke = if (abs(sin(a * 7)) < 0.06f) 1f else 0f
            val ring = if (abs(sin(r * 0.55f)) < 0.08f) 0.8f else 0f
            ((spoke + ring) * (1 - r / 64).coerceIn(0f, 1f)).coerceIn(0f, 1f)
        }
        else -> 1f
    }

    fun init() {
        GLES20.glGenTextures(COUNT, ids, 0)
        for (t in 0 until FONT) {
            val data = ByteBuffer.allocateDirect(N * N * 2).order(ByteOrder.nativeOrder())
            for (y in 0 until N) for (x in 0 until N) {
                val v = (pattern(t, x, y).coerceIn(0f, 1f) * 255 + 0.5f).toInt().toByte()
                data.put(v); data.put(v)
            }
            data.position(0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[t])
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE_ALPHA, N, N, 0, GLES20.GL_LUMINANCE_ALPHA, GLES20.GL_UNSIGNED_BYTE, data)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            val wrap = if (t >= GLOW) GLES20.GL_CLAMP_TO_EDGE else GLES20.GL_REPEAT
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        }
    }

    /** Words made into a texture of their own (any script), white on clear: its texture, its size in pixels. */
    class Word(val id: Int, val w: Int, val h: Int)

    const val WORD_H = 40
    private val words = object : LinkedHashMap<String, Word>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Word>): Boolean {
            if (size <= 96) return false
            GLES20.glDeleteTextures(1, intArrayOf(eldest.value.id), 0)
            return true
        }
    }
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        textSize = 30f
    }

    /** How wide [s] is, in pixels of [WORD_H] high. */
    fun measure(s: String) = paint.measureText(s)

    fun word(s: String): Word {
        words[s]?.let { return it }
        val w = (paint.measureText(s).toInt() + 4).coerceIn(4, 2048)
        val bmp = android.graphics.Bitmap.createBitmap(w, WORD_H, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bmp).drawText(s, 2f, 30f, paint)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        android.opengl.GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return Word(ids[0], w, WORD_H).also { words[s] = it }
    }

    /** After the GL context was made anew: every texture is gone. */
    fun forget() = words.clear()
}
