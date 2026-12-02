package com.sadurni.attacca.art

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A picture's main lines, as a quick sketch: only its general shapes (the edges that stay when it
 * is seen blurred), each a line of points (0 … 1 of the picture's width and height). Drawn faint
 * on a mosaic still to paint, it shows what the whole picture will be.
 */
object PictureSketch {
    fun lines(picture: ArtCover): List<List<Pair<Float, Float>>> {
        val w = picture.w
        val h = picture.h
        val k = GRID / max(w, h).toFloat()
        val gw = max(8, (w * k).roundToInt())
        val gh = max(8, (h * k).roundToInt())
        val n = gw * gh
        // Lightness and two colour differences, blurred so that only the larger shapes are left.
        val ch = Array(3) { FloatArray(n) }
        for (y in 0 until gh) for (x in 0 until gw) {
            val p = picture.argb[min(h - 1, ((y + 0.5f) * h / gh).toInt()) * w + min(w - 1, ((x + 0.5f) * w / gw).toInt())]
            val r = ((p shr 16) and 0xff) / 255f
            val g = ((p shr 8) and 0xff) / 255f
            val b = (p and 0xff) / 255f
            ch[0][y * gw + x] = 0.3f * r + 0.59f * g + 0.11f * b
            ch[1][y * gw + x] = 0.5f * (r - g)
            ch[2][y * gw + x] = 0.5f * ((r + g) / 2f - b)
        }
        val soft = Array(3) { gauss(ch[it], gw, gh, BLUR) }
        // How much and which way the picture changes at each cell (all three together).
        val mag = FloatArray(n)
        val dir = FloatArray(n)
        for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
            var jxx = 0f
            var jyy = 0f
            var jxy = 0f
            for (c in 0 until 3) {
                val a = soft[c]
                val i = y * gw + x
                val gx = (a[i - gw + 1] + 2 * a[i + 1] + a[i + gw + 1]) - (a[i - gw - 1] + 2 * a[i - 1] + a[i + gw - 1])
                val gy = (a[i + gw - 1] + 2 * a[i + gw] + a[i + gw + 1]) - (a[i - gw - 1] + 2 * a[i - gw] + a[i - gw + 1])
                jxx += gx * gx
                jyy += gy * gy
                jxy += gx * gy
            }
            val tr = jxx + jyy
            val det = sqrt(max(0f, (jxx - jyy) * (jxx - jyy) + 4 * jxy * jxy))
            mag[y * gw + x] = sqrt(max(0f, (tr + det) / 2f))
            dir[y * gw + x] = 0.5f * atan2(2 * jxy, jxx - jyy)
        }
        // Only the ridge of each edge.
        val thin = FloatArray(n)
        for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
            val i = y * gw + x
            val m = mag[i]
            if (m <= 0f) continue
            var a = dir[i]
            if (a < 0) a += Math.PI.toFloat()
            val sector = ((a / (Math.PI.toFloat() / 4f)) + 0.5f).toInt() % 4
            val (dx, dy) = when (sector) {
                0 -> 1 to 0
                1 -> 1 to 1
                2 -> 0 to 1
                else -> -1 to 1
            }
            if (m >= mag[i + dy * gw + dx] && m >= mag[i - dy * gw - dx]) thin[i] = m
        }
        val kept = thin.filter { it > 0f }.sorted()
        if (kept.isEmpty()) return emptyList()
        val high = max(kept[(kept.size * HIGH).toInt().coerceIn(0, kept.size - 1)], kept.last() * 0.12f)
        val low = high * 0.45f
        // Strong edges, and the weaker ones joined to them.
        val edge = BooleanArray(n)
        val todo = ArrayDeque<Int>()
        for (i in 0 until n) if (thin[i] >= high) {
            edge[i] = true
            todo.add(i)
        }
        while (todo.isNotEmpty()) {
            val i = todo.removeFirst()
            val x = i % gw
            val y = i / gw
            for (yy in max(0, y - 1)..min(gh - 1, y + 1)) for (xx in max(0, x - 1)..min(gw - 1, x + 1)) {
                val j = yy * gw + xx
                if (!edge[j] && thin[j] >= low) {
                    edge[j] = true
                    todo.add(j)
                }
            }
        }
        // Edges into lines: from their ends first, then what is left (closed loops).
        fun around(i: Int): List<Int> {
            val x = i % gw
            val y = i / gw
            val out = ArrayList<Int>(8)
            for (yy in max(0, y - 1)..min(gh - 1, y + 1)) for (xx in max(0, x - 1)..min(gw - 1, x + 1)) {
                val j = yy * gw + xx
                if (j != i && edge[j]) out.add(j)
            }
            return out
        }
        val used = BooleanArray(n)
        val lines = ArrayList<List<Int>>()
        fun walk(s: Int) {
            val line = arrayListOf(s)
            used[s] = true
            var at = s
            var px = 0
            var py = 0
            while (true) {
                // On to an unused neighbour, as straight on as can be.
                val next = around(at).filter { !used[it] }.maxByOrNull { j ->
                    val dx = j % gw - at % gw
                    val dy = j / gw - at / gw
                    (dx * px + dy * py) * 2f - (abs(dx) + abs(dy)) * 0.5f
                } ?: break
                px = next % gw - at % gw
                py = next / gw - at / gw
                used[next] = true
                line.add(next)
                at = next
            }
            lines.add(line)
        }
        for (i in 0 until n) if (edge[i] && !used[i] && around(i).size <= 1) walk(i)
        for (i in 0 until n) if (edge[i] && !used[i]) walk(i)
        // Only the longer lines, the longest first, up to a few picture widths of them in all.
        val least = (GRID * SHORTEST).toInt()
        var budget = GRID * BUDGET
        val out = ArrayList<List<Pair<Float, Float>>>()
        for (line in lines.filter { it.size >= least }.sortedByDescending { it.size }) {
            if (budget <= 0) break
            budget -= line.size
            val pts = line.map { (it % gw + 0.5f) to (it / gw + 0.5f) }
            out.add(simplify(pts).map { (x, y) -> x / gw to y / gh })
        }
        return out
    }

    /** [p] with only the points it needs to stay within a cell of itself. */
    private fun simplify(p: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        if (p.size <= 2) return p
        val keep = BooleanArray(p.size)
        keep[0] = true
        keep[p.size - 1] = true
        val stack = ArrayDeque(listOf(0 to p.size - 1))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            if (b - a < 2) continue
            val (ax, ay) = p[a]
            val (bx, by) = p[b]
            val dx = bx - ax
            val dy = by - ay
            val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-6f)
            var worst = -1f
            var at = -1
            for (i in a + 1 until b) {
                val d = abs((p[i].first - ax) * dy - (p[i].second - ay) * dx) / len
                if (d > worst) {
                    worst = d
                    at = i
                }
            }
            if (worst > 0.8f) {
                keep[at] = true
                stack.add(a to at)
                stack.add(at to b)
            }
        }
        return p.filterIndexed { i, _ -> keep[i] }
    }

    /** [a] blurred (a gaussian of [sigma] cells, both ways). */
    private fun gauss(a: FloatArray, gw: Int, gh: Int, sigma: Float): FloatArray {
        val r = (sigma * 2.5f).toInt().coerceAtLeast(1)
        val kern = FloatArray(2 * r + 1) { val d = it - r; kotlin.math.exp(-d * d / (2 * sigma * sigma)) }
        val tmp = FloatArray(a.size)
        val out = FloatArray(a.size)
        for (y in 0 until gh) for (x in 0 until gw) {
            var s = 0f
            var ws = 0f
            for (k in -r..r) {
                val xx = x + k
                if (xx < 0 || xx >= gw) continue
                s += a[y * gw + xx] * kern[k + r]
                ws += kern[k + r]
            }
            tmp[y * gw + x] = s / ws
        }
        for (y in 0 until gh) for (x in 0 until gw) {
            var s = 0f
            var ws = 0f
            for (k in -r..r) {
                val yy = y + k
                if (yy < 0 || yy >= gh) continue
                s += tmp[yy * gw + x] * kern[k + r]
                ws += kern[k + r]
            }
            out[y * gw + x] = s / ws
        }
        return out
    }

    /** The picture is read this many cells its longer way. */
    private const val GRID = 200

    /** How blurred (cells) it is seen: only the general shapes stay. */
    private const val BLUR = 1.6f

    /** The strong edges: the top part of them (above this fraction). */
    private const val HIGH = 0.7f

    /** Lines shorter than this (of the longer way) are left out; at most this many longer ways of lines in all. */
    private const val SHORTEST = 0.05f
    private const val BUDGET = 11
}
