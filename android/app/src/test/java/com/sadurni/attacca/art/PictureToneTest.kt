package com.sadurni.attacca.art

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pictures read for lists: their tones, grids and the way through the tiles. */
class PictureToneTest {
    private fun flat(argb: Int, w: Int = 40, h: Int = 30) = ArtCover(w, h, IntArray(w * h) { argb })

    /** Stripes of two colours: busy. */
    private fun stripes(a: Int, b: Int, w: Int = 40, h: Int = 30) = ArtCover(w, h, IntArray(w * h) { i -> if ((i % w) / 2 % 2 == 0) a else b })

    @Test
    fun darkAndCoolIsSadderThanLightAndWarm() {
        val night = PictureReader.tone(flat(0xFF101830.toInt()))
        val sunny = PictureReader.tone(flat(0xFFF0C060.toInt()))
        assertTrue("$night vs $sunny", night.positivity < sunny.positivity - 0.3f)
    }

    @Test
    fun vividAndBusyIsLivelierThanGreyAndSmooth() {
        val grey = PictureReader.tone(flat(0xFF808080.toInt()))
        val vivid = PictureReader.tone(stripes(0xFFFF2010.toInt(), 0xFF2040FF.toInt()))
        assertTrue("$grey vs $vivid", vivid.energy > grey.energy + 0.3f)
    }

    @Test
    fun gridsAreExactWhenTheyCanBe() {
        assertEquals(15 to 10, PictureReader.gridFor(150, 3000, 2000))
        assertEquals(10 to 15, PictureReader.gridFor(150, 2000, 3000))
        val (c, r) = PictureReader.gridFor(7, 100, 100)
        assertEquals(7, c * r)
    }

    @Test
    fun theWayGoesFromEachTileToItsNeighbour() {
        val way = PictureReader.path(3, 2)
        assertEquals(listOf(0, 1, 2, 5, 4, 3), way)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), PictureReader.path(3, 2, reading = true))
    }

    @Test
    fun tilesSpreadFromDarkestToLightest() {
        // Left half dark, right half light: the tiles' tones keep that order and spread out.
        val w = 40
        val pic = ArtCover(w, 20, IntArray(w * 20) { i -> if (i % w < w / 2) 0xFF202020.toInt() else 0xFFE0E0E0.toInt() })
        val tones = PictureReader.tones(pic, PictureReader.tiles(pic, 2, 1))
        assertTrue(tones[0].positivity < tones[1].positivity)
    }
}
