package com.sadurni.attacca.art

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What a picture (or a part of it) asks of music: how much [energy] and how bright a mood
 * ([positivity]), both 0 … 1 as the collection's own percentiles are, read from its colours and
 * its detail: light and warm make it brighter, vivid colours and much detail livelier.
 */
class PictureTone(val energy: Float, val positivity: Float) {
    override fun toString() = "energy %.2f positivity %.2f".format(java.util.Locale.ROOT, energy, positivity)
}

/** A part of a picture, in its own pixels: [x0] … [x1) across, [y0] … [y1) down. */
class PictureRegion(val x0: Int, val y0: Int, val x1: Int, val y1: Int)

/**
 * Reading pictures for lists: the tone of a picture, of its parts (a grid for a mosaic, strips
 * from left to right to read it as a score) and the way through a grid's tiles, each next to
 * the one before.
 */
object PictureReader {
    /** The measures of a region: lightness, saturation, warmth (−1 cool … 1 warm), detail, contrast. */
    class Measures(val light: Float, val saturation: Float, val warmth: Float, val detail: Float, val contrast: Float)

    fun measure(picture: ArtCover, r: PictureRegion = PictureRegion(0, 0, picture.w, picture.h)): Measures {
        val w = picture.w
        val x0 = r.x0.coerceIn(0, w - 1)
        val x1 = r.x1.coerceIn(x0 + 1, w)
        val y0 = r.y0.coerceIn(0, picture.h - 1)
        val y1 = r.y1.coerceIn(y0 + 1, picture.h)
        // (About 64 × 64 samples whatever the size.)
        val step = max(1, max(x1 - x0, y1 - y0) / 64)
        var n = 0
        var light = 0.0
        var light2 = 0.0
        var sat = 0.0
        var warm = 0.0
        var warmWeight = 0.0
        var detail = 0.0
        var detailN = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val p = picture.argb[y * w + x]
                val rr = ((p shr 16) and 0xff) / 255f
                val gg = ((p shr 8) and 0xff) / 255f
                val bb = (p and 0xff) / 255f
                val l = 0.3f * rr + 0.59f * gg + 0.11f * bb
                val hi = max(rr, max(gg, bb))
                val lo = min(rr, min(gg, bb))
                val s = if (hi <= 0f) 0f else (hi - lo) / hi
                light += l
                light2 += l * l
                sat += s
                // Warmth: reds, oranges and yellows against blues and cyans, as much as the colour is there.
                if (hi - lo > 0.06f) {
                    val h = ArtSong.hueOf((rr * 255).toInt(), (gg * 255).toInt(), (bb * 255).toInt())
                    val wv = when {
                        h < 70f || h > 330f -> 1f
                        h in 170f..260f -> -1f
                        h in 70f..170f -> -0.2f
                        else -> 0.3f
                    }
                    warm += wv * s
                    warmWeight += s
                }
                // Detail: how much the lightness changes from the sample beside and below.
                if (x + step < x1 && y + step < y1) {
                    val right = picture.argb[y * w + x + step]
                    val below = picture.argb[(y + step) * w + x]
                    detail += abs(l - lum(right)) + abs(l - lum(below))
                    detailN++
                }
                n++
                x += step
            }
            y += step
        }
        val mean = (light / n).toFloat()
        val sd = sqrt(max(0.0, light2 / n - mean.toDouble() * mean)).toFloat()
        return Measures(
            light = mean,
            saturation = (sat / n).toFloat(),
            warmth = if (warmWeight > 0) (warm / warmWeight).toFloat() else 0f,
            detail = if (detailN > 0) ((detail / detailN) / 0.25).toFloat().coerceIn(0f, 1f) else 0f,
            contrast = (sd / 0.3f).coerceIn(0f, 1f),
        )
    }

    /** The tone [m] asks for, spread out over 0 … 1 as the collection's percentiles are. */
    fun toneOf(m: Measures): PictureTone {
        val warm = (m.warmth + 1f) / 2f
        val energy = 0.4f * m.saturation + 0.3f * m.detail + 0.15f * warm + 0.15f * m.contrast
        val positivity = 0.5f * m.light + 0.3f * warm + 0.2f * m.saturation
        return PictureTone(spread(energy, 0.32f), spread(positivity, 0.45f))
    }

    /** The tone of the whole [picture] or of a region of it. */
    fun tone(picture: ArtCover, r: PictureRegion = PictureRegion(0, 0, picture.w, picture.h)): PictureTone = toneOf(measure(picture, r))

    /**
     * The grid of about [count] tiles for a picture [w] × [h] (cells as square as they come):
     * columns × rows, their product as near [count] as the shape allows (exactly when it can).
     */
    fun gridFor(count: Int, w: Int, h: Int): Pair<Int, Int> {
        val n = max(1, count)
        val aspect = w.toFloat() / max(1, h)
        var best = 1 to n
        var bestScore = Float.MAX_VALUE
        for (cols in 1..n) {
            val rows = (n + cols - 1) / cols
            val cellAspect = (aspect / cols) / (1f / rows)
            // Exact counts first, then cells as square as possible.
            val waste = cols * rows - n
            val score = waste * 4f + abs(kotlin.math.ln(cellAspect.toDouble())).toFloat()
            if (score < bestScore) {
                bestScore = score
                best = cols to rows
            }
        }
        return best
    }

    /** The tiles of a [cols] × [rows] grid over [picture], row after row. */
    fun tiles(picture: ArtCover, cols: Int, rows: Int): List<PictureRegion> = List(cols * rows) { i ->
        val c = i % cols
        val r = i / cols
        PictureRegion(c * picture.w / cols, r * picture.h / rows, (c + 1) * picture.w / cols, (r + 1) * picture.h / rows)
    }

    /**
     * A way through the tiles of a [cols] × [rows] grid, each next to the one before: row by row,
     * every other row backwards (so the music moves from a tile to its neighbour). With
     * [reading], row by row from the left.
     */
    fun path(cols: Int, rows: Int, reading: Boolean = false): List<Int> = buildList {
        for (r in 0 until rows) {
            val back = !reading && r % 2 == 1
            for (k in 0 until cols) add(r * cols + if (back) cols - 1 - k else k)
        }
    }

    /**
     * The tones of [count] strips of [picture] from left to right (the picture read as a score),
     * smoothed so the music moves slowly, leaning towards the whole picture's tone.
     */
    fun score(picture: ArtCover, count: Int): List<PictureTone> {
        val n = max(1, count)
        val whole = tone(picture)
        val strips = List(n) { i -> tone(picture, PictureRegion(i * picture.w / n, 0, max(i * picture.w / n + 1, (i + 1) * picture.w / n), picture.h)) }
        val reach = max(1, n / 8)
        return List(n) { i ->
            var e = 0f
            var p = 0f
            var k = 0
            for (j in max(0, i - reach)..min(n - 1, i + reach)) {
                e += strips[j].energy
                p += strips[j].positivity
                k++
            }
            PictureTone(0.4f * whole.energy + 0.6f * e / k, 0.4f * whole.positivity + 0.6f * p / k)
        }
    }

    /**
     * The tones of the tiles [regions], each half its own and half its place among the others
     * (so a picture all dark still moves from its darkest to its lightest tiles).
     */
    fun tones(picture: ArtCover, regions: List<PictureRegion>): List<PictureTone> {
        val own = regions.map { tone(picture, it) }
        val e = ranks(own.map { it.energy })
        val p = ranks(own.map { it.positivity })
        return own.mapIndexed { i, t -> PictureTone(0.5f * t.energy + 0.5f * e[i], 0.5f * t.positivity + 0.5f * p[i]) }
    }

    private fun ranks(values: List<Float>): List<Float> {
        if (values.size < 2) return values.map { 0.5f }
        val order = values.indices.sortedBy { values[it] }
        val out = FloatArray(values.size)
        order.forEachIndexed { rank, i -> out[i] = rank / (values.size - 1f) }
        return out.toList()
    }

    /** [v] around [middle] stretched over 0 … 1 (pictures mostly sit in the middle). */
    private fun spread(v: Float, middle: Float): Float = (0.5f + (v - middle) * 1.8f).coerceIn(0.02f, 0.98f)

    private fun lum(p: Int) = (0.3f * ((p shr 16) and 0xff) + 0.59f * ((p shr 8) and 0xff) + 0.11f * (p and 0xff)) / 255f
}
