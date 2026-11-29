package com.sadurni.attacca.art

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A picture cut into pieces that follow it, as the glass of a stained-glass window: each piece
 * gathers an area of like colour, its edges straight. [seeds] are the pieces' centres and
 * [polygons] their outlines (both 0 … 1 of the picture's width and height), [neighbours] which
 * pieces share an edge.
 */
class PictureRegions(
    val seeds: List<Pair<Float, Float>>,
    val polygons: List<List<Pair<Float, Float>>>,
    val neighbours: List<Set<Int>>,
) {
    val size: Int get() = seeds.size

    /** Piece [i]'s box: left, top, right, bottom (0 … 1). */
    fun box(i: Int): FloatArray {
        val p = polygons[i]
        return floatArrayOf(p.minOf { it.first }, p.minOf { it.second }, p.maxOf { it.first }, p.maxOf { it.second })
    }

    /** The piece whose glass holds the point ([x], [y]) (0 … 1), on a picture of shape [aspect] (width over height). */
    fun pieceAt(x: Float, y: Float, aspect: Float): Int {
        var best = 0
        var bestD = Float.MAX_VALUE
        for ((i, s) in seeds.withIndex()) {
            val dx = (x - s.first) * aspect
            val dy = y - s.second
            val d = dx * dx + dy * dy
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }

    companion object {
        /**
         * About [count] pieces of [picture]: centres gathered where the colours are alike (a few
         * rounds of grouping by place and colour), then each piece all the picture nearer its centre
         * than any other's (so its edges are straight).
         */
        fun of(picture: ArtCover, count: Int): PictureRegions {
            val n = max(2, count)
            val w = picture.w
            val h = picture.h
            val aspect = w / h.toFloat()
            // Samples: about 96 across, their place (0 … 1, across in the picture's own shape) and colour.
            val step = max(1, max(w, h) / 96)
            val xs = ArrayList<Float>()
            val ys = ArrayList<Float>()
            val cs = ArrayList<FloatArray>()
            var y = step / 2
            while (y < h) {
                var x = step / 2
                while (x < w) {
                    val p = picture.argb[y * w + x]
                    xs.add(x / w.toFloat())
                    ys.add(y / h.toFloat())
                    cs.add(floatArrayOf(((p shr 16) and 0xff) / 255f, ((p shr 8) and 0xff) / 255f, (p and 0xff) / 255f))
                    x += step
                }
                y += step
            }
            // Centres start on a grid of the picture's shape, then gather by place and colour.
            val (cols, rows) = PictureReader.gridFor(n, w, h)
            val sx = FloatArray(n)
            val sy = FloatArray(n)
            val sc = Array(n) { FloatArray(3) }
            for (i in 0 until n) {
                val c = i % cols
                val r = min(rows - 1, i / cols)
                sx[i] = (c + 0.5f) / cols
                sy[i] = (r + 0.5f) / rows
            }
            fun nearest(k: Int, colour: Float): Int {
                var best = 0
                var bestD = Float.MAX_VALUE
                for (i in 0 until n) {
                    val dx = (xs[k] - sx[i]) * aspect
                    val dy = ys[k] - sy[i]
                    val c = cs[k]
                    val dc = (c[0] - sc[i][0]) * (c[0] - sc[i][0]) + (c[1] - sc[i][1]) * (c[1] - sc[i][1]) + (c[2] - sc[i][2]) * (c[2] - sc[i][2])
                    val d = dx * dx + dy * dy + colour * dc
                    if (d < bestD) {
                        bestD = d
                        best = i
                    }
                }
                return best
            }
            // The colour counts as much as a place a piece's width away.
            val spacing = sqrt(aspect / n)
            val colourWeight = spacing * spacing * COLOUR
            for (round in 0 until ROUNDS) {
                val ax = FloatArray(n)
                val ay = FloatArray(n)
                val ac = Array(n) { FloatArray(3) }
                val count0 = IntArray(n)
                for (k in xs.indices) {
                    val i = nearest(k, if (round == 0) 0f else colourWeight)
                    ax[i] += xs[k]
                    ay[i] += ys[k]
                    for (ch in 0 until 3) ac[i][ch] += cs[k][ch]
                    count0[i]++
                }
                for (i in 0 until n) if (count0[i] > 0) {
                    sx[i] = ax[i] / count0[i]
                    sy[i] = ay[i] / count0[i]
                    for (ch in 0 until 3) sc[i][ch] = ac[i][ch] / count0[i]
                }
            }
            // Each piece: the picture cut by the line halfway to every other centre.
            val polygons = ArrayList<List<Pair<Float, Float>>>(n)
            val neighbours = List(n) { HashSet<Int>() }
            for (i in 0 until n) {
                var poly = listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f)
                for (j in 0 until n) {
                    if (j == i) continue
                    val cut = clip(poly, sx[i], sy[i], sx[j], sy[j], aspect)
                    if (cut !== poly) neighbours[i].add(j)
                    poly = cut
                    if (poly.isEmpty()) break
                }
                polygons.add(poly)
            }
            // (A neighbour is one whose halfway line is part of the outline.)
            val shared = List(n) { i -> neighbours[i].filter { j -> touches(polygons[i], sx[i], sy[i], sx[j], sy[j], aspect) }.toSet() }
            return PictureRegions(List(n) { sx[it] to sy[it] }, polygons, shared)
        }

        /** [poly] kept on [ax], [ay]'s side of the line halfway between it and [bx], [by]. */
        private fun clip(poly: List<Pair<Float, Float>>, ax: Float, ay: Float, bx: Float, by: Float, aspect: Float): List<Pair<Float, Float>> {
            // Points p with (p − m)·(b − a) ≤ 0, in the picture's own shape (across scaled by aspect).
            val dx = (bx - ax) * aspect * aspect
            val dy = by - ay
            val mx = (ax + bx) / 2
            val my = (ay + by) / 2
            fun side(p: Pair<Float, Float>) = (p.first - mx) * dx + (p.second - my) * dy
            if (poly.all { side(it) <= 0f }) return poly
            val out = ArrayList<Pair<Float, Float>>(poly.size + 1)
            for (k in poly.indices) {
                val p = poly[k]
                val q = poly[(k + 1) % poly.size]
                val sp = side(p)
                val sq = side(q)
                if (sp <= 0f) out.add(p)
                if ((sp <= 0f) != (sq <= 0f)) {
                    val t = sp / (sp - sq)
                    out.add((p.first + (q.first - p.first) * t) to (p.second + (q.second - p.second) * t))
                }
            }
            return out
        }

        /** Whether [poly] has an edge on the line halfway between ([ax], [ay]) and ([bx], [by]). */
        private fun touches(poly: List<Pair<Float, Float>>, ax: Float, ay: Float, bx: Float, by: Float, aspect: Float): Boolean {
            val dx = (bx - ax) * aspect * aspect
            val dy = by - ay
            val mx = (ax + bx) / 2
            val my = (ay + by) / 2
            val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-6f)
            return poly.count { kotlin.math.abs((it.first - mx) * dx + (it.second - my) * dy) / len < 1e-4f } >= 2
        }

        private const val ROUNDS = 8

        /** How much a colour difference weighs against a place difference when gathering. */
        private const val COLOUR = 6f
    }
}

/** Reading pieces: their tones, and a way through them each next to the one before. */
object RegionReader {
    /** The tone of each piece of [regions] over [picture] (read in its box), half its own and half its place among the others. */
    fun tones(picture: ArtCover, regions: PictureRegions): List<PictureTone> {
        // Each piece's tone from its own box, its colour from its own pixels: read as a small picture.
        val own = (0 until regions.size).map { i ->
            val b = regions.box(i)
            PictureReader.tone(picture, PictureRegion((b[0] * picture.w).toInt(), (b[1] * picture.h).toInt(), (b[2] * picture.w).toInt() + 1, (b[3] * picture.h).toInt() + 1))
        }
        val e = ranks(own.map { it.energy })
        val p = ranks(own.map { it.positivity })
        return own.mapIndexed { i, t -> PictureTone(0.5f * t.energy + 0.5f * e[i], 0.5f * t.positivity + 0.5f * p[i]) }
    }

    /**
     * A way through the pieces: from the top-left one, each time to the neighbour of the closest
     * tone not visited yet (the nearest piece when none is left beside it).
     */
    fun path(regions: PictureRegions, tones: List<PictureTone>): List<Int> {
        val n = regions.size
        val seen = BooleanArray(n)
        val out = ArrayList<Int>(n)
        var at = (0 until n).minBy { regions.seeds[it].first + regions.seeds[it].second }
        while (true) {
            out.add(at)
            seen[at] = true
            if (out.size == n) break
            val here = tones[at]
            val next = regions.neighbours[at].filter { !seen[it] }.minByOrNull {
                kotlin.math.abs(tones[it].energy - here.energy) + kotlin.math.abs(tones[it].positivity - here.positivity)
            } ?: (0 until n).filter { !seen[it] }.minBy {
                val a = regions.seeds[it]
                val b = regions.seeds[at]
                (a.first - b.first) * (a.first - b.first) + (a.second - b.second) * (a.second - b.second)
            }
            at = next
        }
        return out
    }

    private fun ranks(values: List<Float>): List<Float> {
        if (values.size < 2) return values.map { 0.5f }
        val order = values.indices.sortedBy { values[it] }
        val out = FloatArray(values.size)
        order.forEachIndexed { rank, i -> out[i] = rank / (values.size - 1f) }
        return out.toList()
    }
}
