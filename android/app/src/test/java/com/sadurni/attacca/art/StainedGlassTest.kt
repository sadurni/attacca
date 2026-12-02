package com.sadurni.attacca.art

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class StainedGlassTest {
    /** A blue picture with a red disc in the middle and a yellow square at the bottom left. */
    private fun picture(w: Int = 240, h: Int = 180): ArtCover {
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val dx = x - w / 2f
            val dy = y - h / 2f
            when {
                dx * dx + dy * dy < 50f * 50f -> 0xFFD02020.toInt()
                x < 60 && y > h - 60 -> 0xFFE8D020.toInt()
                else -> 0xFF2040B0.toInt()
            }
        }
        return ArtCover(w, h, px)
    }

    /** How many times [rings] wind round (x, y). */
    private fun winding(rings: List<List<Pair<Float, Float>>>, x: Float, y: Float): Int {
        var wn = 0
        for (r in rings) for (i in r.indices) {
            val (x1, y1) = r[i]
            val (x2, y2) = r[(i + 1) % r.size]
            val cross = (x2 - x1) * (y - y1) - (x - x1) * (y2 - y1)
            if (y1 <= y) {
                if (y2 > y && cross > 0) wn++
            } else if (y2 <= y && cross < 0) wn--
        }
        return wn
    }

    @Test
    fun theWindowCoversThePictureOnceInPiecesOfItsColours() {
        val pic = picture()
        val glass = StainedGlass.of(pic, 12)
        assertTrue("pieces ${glass.pieceRings.size}", glass.pieceRings.size in 60..110)
        assertTrue("parts ${glass.parts.size}", glass.parts.size in 9..12)
        // Every piece in one part, every part with a neighbour.
        assertTrue(glass.parts.flatten().sorted() == glass.pieceRings.indices.toList())
        assertTrue(glass.regions.neighbours.all { it.isNotEmpty() })
        var once = 0
        var right = 0
        var all = 0
        for (j in 0 until 30) for (i in 0 until 40) {
            val x = (i + 0.5f) / 40
            val y = (j + 0.5f) / 30
            all++
            val inside = glass.pieceRings.indices.filter { p -> winding(glass.pieceRings[p].map { glass.rings[it] }, x, y) != 0 }
            if (inside.size == 1) {
                once++
                val c = glass.colours[inside[0]]
                val want = pic.argb[(y * pic.h).toInt() * pic.w + (x * pic.w).toInt()]
                val d = abs(((c shr 16) and 0xff) - ((want shr 16) and 0xff)) + abs(((c shr 8) and 0xff) - ((want shr 8) and 0xff)) + abs((c and 0xff) - (want and 0xff))
                if (d < 120) right++
            }
        }
        assertTrue("covered once: $once of $all", once >= all * 0.97)
        assertTrue("its colour: $right of $once", right >= once * 0.93)
    }

    @Test
    fun aPartIsItsPiecesOutlines() {
        val glass = StainedGlass.of(picture(), 6)
        for (t in glass.parts.indices) assertTrue(glass.partRings(t).size >= glass.parts[t].size)
    }

    @Test
    fun theSketchFollowsTheShapes() {
        val pic = picture()
        val lines = PictureSketch.lines(pic)
        assertTrue(lines.isNotEmpty())
        // Its points lie on the disc's rim or the square's sides, not in the plain blue.
        val pts = lines.flatten()
        val near = pts.count { (x, y) ->
            val px = x * pic.w
            val py = y * pic.h
            val r = sqrt((px - pic.w / 2f) * (px - pic.w / 2f) + (py - pic.h / 2f) * (py - pic.h / 2f))
            abs(r - 50f) < 8f || (abs(px - 60f) < 8f && py > pic.h - 68) || (abs(py - (pic.h - 60f)) < 8f && px < 68)
        }
        assertTrue("near the shapes: $near of ${pts.size}", near >= pts.size * 0.85)
    }
}
