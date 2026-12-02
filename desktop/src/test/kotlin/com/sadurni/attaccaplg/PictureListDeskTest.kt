package com.sadurni.attaccaplg

import com.sadurni.attacca.art.ArtSong
import com.sadurni.attacca.art.ArtStyle
import com.sadurni.attacca.art.ArtSubject
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attaccaplg.ui.art.ArtDeskCanvas
import com.sadurni.attaccaplg.ui.art.ArtStoreDesk
import com.sadurni.attaccaplg.ui.art.PictureJobsDesk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * A list from a picture on the desktop: a mosaic job made from a picture (a grid and stained glass),
 * each place painted whole by its song and put into the mosaic, the finished mosaic into the drawer.
 */
class PictureListDeskTest {
    private fun song(id: String) = ArtSong(
        id, 9, 0.7f, 0.6f, 0.4f, 0.5f, 0.7f, 120f, 0.7f,
        SongWave(FloatArray(400) { i -> 0.4f + 0.4f * kotlin.math.sin(i / 30f).let { it * it } }, 60_000L, 0L, 60_000L),
    )

    private fun picture(dir: File): File {
        val w = 300
        val h = 200
        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, if (x < w / 2) 0xD03020 else if (y < h / 2) 0x2050D0 else 0xF0E040)
        return File(dir, "picture.png").also { ImageIO.write(img, "png", it) }
    }

    private fun paintAll(glass: Boolean, out: File, window: Boolean = false) {
        PictureJobsDesk.root = File(out, "jobs")
        ArtStoreDesk.testDir = File(out, "drawer").apply { mkdirs() }
        val prepared = PictureJobsDesk.prepare(PictureJobsDesk.Mode.MOSAIC, listOf(picture(out)), 6, false, glass, window = window)
        assertNotNull(prepared)
        if (window) assertTrue(prepared!!.energies.size in 5..6) else assertEquals(6, prepared!!.energies.size)
        val tracks = List(prepared.energies.size) { "track$it" }
        PictureJobsDesk.bind(prepared.jobId!!, tracks)
        val canvas = ArtDeskCanvas()
        var now = 1_000_000L
        for (place in tracks.indices) {
            val job = PictureJobsDesk.current()!!
            val part = PictureJobsDesk.partFor(job, place, tracks[place])!!
            canvas.frame(song(tracks[place]), 0.0, false, 0f, 0f, 0f, 0L, null, now, ArtStyle.WATERCOLOUR, false, 1280, 720, ArtSubject.FREE, 1f, part = part, complete = true) { _, _ -> }
            canvas.handPart(now) { pt, pic, pigment, whole ->
                assertTrue("painted whole", whole)
                PictureJobsDesk.finish(pt, pic, pigment, "LEAD")
            }
            now += 33
        }
        assertTrue(PictureJobsDesk.current()!!.finished)
        assertTrue(File(PictureJobsDesk.root, "${prepared.jobId}/painting.png").isFile)
        assertTrue("the mosaic in the drawer", ArtStoreDesk.testDir!!.listFiles()!!.any { it.name.endsWith(".png") })
    }

    @Test
    fun aMosaicIsPaintedTileByTile() {
        org.junit.Assume.assumeTrue("painting tests run locally", System.getenv("CI") == null)
        val out = File("build/picture-desk/grid").apply { deleteRecursively(); mkdirs() }
        paintAll(glass = false, out)
    }

    @Test
    fun stainedGlassIsPaintedPieceByPiece() {
        org.junit.Assume.assumeTrue("painting tests run locally", System.getenv("CI") == null)
        val out = File("build/picture-desk/glass").apply { deleteRecursively(); mkdirs() }
        paintAll(glass = true, out)
    }

    @Test
    fun aTextIsPaintedOnItsPage() {
        org.junit.Assume.assumeTrue("painting tests run locally", System.getenv("CI") == null)
        val out = File("build/picture-desk/text").apply { deleteRecursively(); mkdirs() }
        PictureJobsDesk.root = File(out, "jobs")
        ArtStoreDesk.testDir = File(out, "drawer").apply { mkdirs() }
        val text = "The sea was calm that morning, and the light came slowly over the hills.\n\n" +
            "Then the storm broke: wind and rain, the boats thrown against the harbour wall.\n\n" +
            "We waited, frightened, in the dark of the old house, listening.\n\n" +
            "At last the sun returned, warm and bright, and the children ran laughing to the shore."
        val reading = com.sadurni.attacca.text.TextReader.read(text, 8, com.sadurni.attacca.text.TextReader.Mode.PARTS, "en")!!
        val prepared = PictureJobsDesk.prepareText(reading, "The storm", true)!!
        val tracks = List(prepared.energies.size) { "track$it" }
        PictureJobsDesk.bind(prepared.jobId!!, tracks)
        val job0 = PictureJobsDesk.current()!!
        assertEquals("one piece for each part of the text", reading.parts.size, job0.pieces.size)
        assertTrue("its whole page", File(PictureJobsDesk.root, "${prepared.jobId}/picture.jpg").isFile)
        val canvas = ArtDeskCanvas()
        var now = 1_000_000L
        for (place in tracks.indices) {
            val job = PictureJobsDesk.current()!!
            val part = PictureJobsDesk.partFor(job, place, tracks[place])!!
            canvas.frame(song(tracks[place]), 0.0, false, 0f, 0f, 0f, 0L, null, now, ArtStyle.WATERCOLOUR, false, 1280, 720, ArtSubject.FREE, 1f, part = part, complete = true) { _, _ -> }
            canvas.handPart(now) { pt, pic, pigment, whole ->
                assertTrue("painted whole", whole)
                PictureJobsDesk.finish(pt, pic, pigment, "SOFT")
            }
            // (The page part way, to look at.)
            if (place == tracks.size / 2) PictureJobsDesk.mosaic(PictureJobsDesk.current()!!, "SOFT")?.makeImageSnapshot()?.encodeToData()?.bytes?.let { File(out, "halfway.png").writeBytes(it) }
            now += 33
        }
        assertTrue(PictureJobsDesk.current()!!.finished)
        assertTrue(File(PictureJobsDesk.root, "${prepared.jobId}/painting.png").isFile)
        assertTrue("the page in the drawer", ArtStoreDesk.testDir!!.listFiles()!!.any { it.name.endsWith(".png") })
    }

    @Test
    fun aWindowIsPaintedPartByPart() {
        org.junit.Assume.assumeTrue("painting tests run locally", System.getenv("CI") == null)
        val out = File("build/picture-desk/window").apply { deleteRecursively(); mkdirs() }
        paintAll(glass = false, out, window = true)
        val job = PictureJobsDesk.root.listFiles()!!.first { it.isDirectory }
        assertTrue("its coloured glass", File(job, "glass.png").isFile)
    }
}
