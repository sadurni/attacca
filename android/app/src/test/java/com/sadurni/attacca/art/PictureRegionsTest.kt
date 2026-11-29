package com.sadurni.attacca.art

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pieces that follow a picture: as many as asked, covering it, each beside others, a way through all. */
class PictureRegionsTest {
    private fun quadrants(w: Int = 120, h: Int = 80) = ArtCover(w, h, IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        when {
            x < w / 2 && y < h / 2 -> 0xFFE03020.toInt()
            x >= w / 2 && y < h / 2 -> 0xFF2040E0.toInt()
            x < w / 2 -> 0xFF20C040.toInt()
            else -> 0xFFF0E020.toInt()
        }
    })

    @Test
    fun piecesCoverThePictureAndLeadFromOneToTheNext() {
        val pic = quadrants()
        val r = PictureRegions.of(pic, 24)
        assertEquals(24, r.size)
        assertTrue(r.polygons.all { it.size >= 3 })
        // Their areas add up to the whole picture.
        val area = r.polygons.sumOf { p -> (p.indices.sumOf { k -> val a = p[k]; val b = p[(k + 1) % p.size]; (a.first * b.second - b.first * a.second).toDouble() } / 2).let { kotlin.math.abs(it) } }
        assertEquals(1.0, area, 0.01)
        assertTrue(r.neighbours.all { it.isNotEmpty() })
        val way = RegionReader.path(r, RegionReader.tones(pic, r))
        assertEquals((0 until 24).toSet(), way.toSet())
    }
}
