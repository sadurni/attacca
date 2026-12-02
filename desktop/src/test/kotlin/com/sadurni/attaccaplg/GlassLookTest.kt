package com.sadurni.attaccaplg

import com.sadurni.attacca.art.ArtCover
import com.sadurni.attacca.art.PictureSketch
import com.sadurni.attacca.art.StainedGlass
import org.junit.Test
import java.awt.geom.Path2D
import java.io.File
import javax.imageio.ImageIO

/**
 * With ART_GLASS=<picture file>: the picture as a stained-glass window (build/glass.png, ART_SONGS
 * songs, its parts' outlines in red) and its faint sketch on paper (build/sketch.png), to look at.
 */
class GlassLookTest {
    @Test
    fun drawsAWindowAndASketch() {
        val path = System.getenv("ART_GLASS") ?: return
        val src = ImageIO.read(File(path))
        val k = 256f / maxOf(src.width, src.height)
        val w = (src.width * k).toInt()
        val h = (src.height * k).toInt()
        val small = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        small.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(src, 0, 0, w, h, null)
            dispose()
        }
        val cover = ArtCover(w, h, small.getRGB(0, 0, w, h, null, 0, w))
        val songs = (System.getenv("ART_SONGS") ?: "20").toInt()
        val t0 = System.nanoTime()
        val glass = StainedGlass.of(cover, songs)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("glass: ${glass.pieceRings.size} pieces, ${glass.parts.size} parts, ${glass.rings.size} rings, $ms ms")
        val s = 1200f / maxOf(w, h)
        val ow = (w * s).toInt()
        val oh = (h * s).toInt()
        val out = java.awt.image.BufferedImage(ow * 2, oh, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        g.drawImage(src, ow, 0, ow, oh, null)
        g.color = java.awt.Color(46, 42, 38)
        g.fillRect(0, 0, ow, oh)
        fun pathOf(rings: List<List<Pair<Float, Float>>>) = Path2D.Float(Path2D.WIND_NON_ZERO).apply {
            for (r in rings) {
                r.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * ow, y * oh) else lineTo(x * ow, y * oh) }
                closePath()
            }
        }
        for ((p, rs) in glass.pieceRings.withIndex()) {
            g.color = java.awt.Color(glass.colours[p], true)
            g.fill(pathOf(rs.map { glass.rings[it] }))
        }
        g.color = java.awt.Color(46, 42, 38)
        g.stroke = java.awt.BasicStroke(3.5f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        for (r in glass.rings) g.draw(pathOf(listOf(r)))
        if (System.getenv("ART_PARTS") != null) {
            g.color = java.awt.Color(220, 30, 30)
            g.stroke = java.awt.BasicStroke(2f)
            for (t in glass.parts.indices) g.draw(pathOf(glass.partRings(t)))
        }
        g.dispose()
        ImageIO.write(out, "png", File("build/glass.png"))

        val lines = PictureSketch.lines(cover)
        println("sketch: ${lines.size} lines")
        val sk = java.awt.image.BufferedImage(ow * 2, oh, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g2 = sk.createGraphics()
        g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        g2.color = java.awt.Color(0xF2, 0xEE, 0xE6)
        g2.fillRect(0, 0, ow, oh)
        g2.drawImage(src, ow, 0, ow, oh, null)
        g2.color = java.awt.Color(60, 52, 44, (System.getenv("ART_SKETCH_ALPHA") ?: "60").toInt())
        g2.stroke = java.awt.BasicStroke(maxOf(1.5f, ow / 700f), java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        for (l in lines) {
            val p = Path2D.Float()
            l.forEachIndexed { i, (x, y) -> if (i == 0) p.moveTo(x * ow, y * oh) else p.lineTo(x * ow, y * oh) }
            g2.draw(p)
        }
        g2.dispose()
        ImageIO.write(sk, "png", File("build/sketch.png"))
    }
}
