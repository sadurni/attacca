package com.sadurni.attaccaplg.ui.art

import com.sadurni.attacca.text.TextTone
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage

/**
 * A part of a text written out as a picture for Art-tacca to paint, as it paints a cover (as on
 * the phone): the words large on paper washed in the part's colour, the ink darker in the same hue.
 */
object TextPageDesk {
    const val W = 1200
    const val H = 900

    /** The part's words alone (ink on nothing), laid out as in [render], [WORDS_W] × [WORDS_H]: what Art-tacca writes over the painting. */
    fun words(text: String): BufferedImage {
        val big = BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB)
        val g = big.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = Color.BLACK
        write(g, text)
        g.dispose()
        val small = BufferedImage(WORDS_W, WORDS_H, BufferedImage.TYPE_INT_ARGB)
        val s = small.createGraphics()
        s.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        s.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        s.drawImage(big.getScaledInstance(WORDS_W, WORDS_H, java.awt.Image.SCALE_SMOOTH), 0, 0, null)
        s.dispose()
        return small
    }

    const val WORDS_W = 240
    const val WORDS_H = 180

    fun render(text: String, tone: TextTone): BufferedImage {
        val img = BufferedImage(W, H, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        val hue = (220f - 200f * tone.positivity + 30f * tone.energy + 360f) % 360f / 360f
        val wash1 = Color.getHSBColor(hue, 0.18f + 0.35f * tone.energy, 0.97f - 0.12f * (1 - tone.positivity))
        val wash2 = Color.getHSBColor((hue + 25f / 360f) % 1f, 0.3f + 0.4f * tone.energy, 0.85f - 0.2f * (1 - tone.positivity))
        g.paint = GradientPaint(0f, 0f, wash1, W.toFloat(), H.toFloat(), wash2)
        g.fillRect(0, 0, W, H)
        g.color = Color.getHSBColor(hue, 0.55f + 0.3f * tone.energy, 0.18f + 0.15f * tone.positivity)
        write(g, text)
        g.dispose()
        return img
    }

    /** [text] as large as it fits within the margins, centred, in [g]'s colour. */
    private fun write(g: java.awt.Graphics2D, text: String) {
        val margin = 90
        val boxW = W - 2 * margin
        val boxH = H - 2 * margin
        // The largest size the words fit at, within margins.
        var size = 150f
        var lines: List<String>
        var font: Font
        while (true) {
            font = Font(Font.SERIF, Font.BOLD, size.toInt())
            val fm = g.getFontMetrics(font)
            lines = wrap(text, boxW) { fm.stringWidth(it) }
            if (lines.size * fm.height * 1.05f <= boxH || size <= 28f) break
            size *= 0.92f
        }
        g.font = font
        val fm = g.fontMetrics
        val lineH = (fm.height * 1.05f).toInt()
        var y = margin + (boxH - lines.size * lineH).coerceAtLeast(0) / 2 + fm.ascent
        for (line in lines) {
            g.drawString(line, margin + (boxW - fm.stringWidth(line)) / 2, y)
            y += lineH
        }
    }

    /** [text] in lines no wider than [width] (its own line breaks kept; scripts without spaces broken anywhere). */
    private fun wrap(text: String, width: Int, measure: (String) -> Int): List<String> {
        val out = ArrayList<String>()
        for (para in text.split('\n')) {
            val words = if (para.contains(' ')) para.split(' ') else para.map { it.toString() }
            val joiner = if (para.contains(' ')) " " else ""
            var cur = ""
            for (w in words) {
                val next = if (cur.isEmpty()) w else cur + joiner + w
                if (measure(next) <= width || cur.isEmpty()) cur = next else {
                    out.add(cur)
                    cur = w
                }
            }
            out.add(cur)
        }
        return out
    }
}
