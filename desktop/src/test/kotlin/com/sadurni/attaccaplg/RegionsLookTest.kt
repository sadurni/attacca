package com.sadurni.attaccaplg

import com.sadurni.attacca.art.ArtCover
import com.sadurni.attacca.art.PictureRegions
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** With ART_REGIONS=<picture file>: its stained-glass pieces drawn over it, into build/regions.png, to look at. */
class RegionsLookTest {
    @Test
    fun drawsTheGlassOfAPicture() {
        val path = System.getenv("ART_REGIONS") ?: return
        val src = ImageIO.read(File(path))
        val k = 256f / maxOf(src.width, src.height)
        val w = (src.width * k).toInt()
        val h = (src.height * k).toInt()
        val small = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        small.createGraphics().apply { drawImage(src, 0, 0, w, h, null); dispose() }
        val r = PictureRegions.of(ArtCover(w, h, small.getRGB(0, 0, w, h, null, 0, w)), (System.getenv("ART_PIECES") ?: "60").toInt())
        val out = java.awt.image.BufferedImage(w * 4, h * 4, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.drawImage(src, 0, 0, w * 4, h * 4, null)
        g.color = java.awt.Color(40, 36, 32)
        g.stroke = java.awt.BasicStroke(4f)
        for (p in r.polygons) {
            g.drawPolygon(p.map { (it.first * w * 4).toInt() }.toIntArray(), p.map { (it.second * h * 4).toInt() }.toIntArray(), p.size)
        }
        g.dispose()
        ImageIO.write(out, "png", File("build/regions.png"))
        // With ART_REGIONS_JSON: the pieces and their way, for a hand-made job.
        System.getenv("ART_REGIONS_JSON")?.let { json ->
            val small2 = ArtCover(w, h, small.getRGB(0, 0, w, h, null, 0, w))
            val order = com.sadurni.attacca.art.RegionReader.path(r, com.sadurni.attacca.art.RegionReader.tones(small2, r))
            val pieces = r.polygons.joinToString(",", "[", "]") { p -> p.joinToString(",", "[", "]") { "${it.first},${it.second}" } }
            File(json).writeText("{\"pieces\":$pieces,\"order\":${order.joinToString(",", "[", "]")}}")
        }
    }
}
