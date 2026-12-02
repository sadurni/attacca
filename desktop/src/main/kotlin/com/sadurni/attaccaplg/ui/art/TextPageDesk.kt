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

    /**
     * A whole text written out on one page as it reads (as on the phone): its parts one after the
     * other (in columns when it is long), all in the same hand, each on a wash of its own colour.
     * [page] is it, [words] its ink alone on nothing, [rects] each part's place on it (0 … 1: left, top, right, bottom).
     */
    class Laid(val page: BufferedImage, val words: BufferedImage, val rects: List<FloatArray>)

    fun layOut(parts: List<String>, tones: List<TextTone>): Laid {
        val margin = 70
        val gap = 34
        val pad = 30
        val font = Font(Font.SERIF, Font.BOLD, PAGE_TEXT)
        val probe = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics()
        probe.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        val fm = probe.getFontMetrics(font)
        val lineH = (fm.height * 1.08f).toInt()
        // As wide a page and as many columns as make it nearest a square (a short text on a narrow
        // page: its parts never long thin strips).
        class Plan(val width: Int, val colW: Int, val lines: List<List<String>>, val col: IntArray, val top: IntArray, val height: Int)
        fun plan(cols: Int, pageW: Int): Plan {
            val colW = (pageW - 2 * margin - (cols - 1) * gap) / cols
            val lines = parts.map { wrap(it, colW - 2 * pad) { t -> fm.stringWidth(t) } }
            val heights = lines.map { it.size * lineH + 2 * pad }
            val target = (heights.sum() + gap * (parts.size - 1)) / cols.toFloat()
            val col = IntArray(parts.size)
            val top = IntArray(parts.size)
            var c = 0
            var y = 0
            var tallest = 0
            for (i in parts.indices) {
                if (y > 0 && c < cols - 1 && y + heights[i] / 2 > target) {
                    c++
                    y = 0
                }
                col[i] = c
                top[i] = y
                y += heights[i] + gap
                tallest = maxOf(tallest, y - gap)
            }
            return Plan(pageW, colW, lines, col, top, tallest + 2 * margin)
        }
        val best = PAGE_WIDTHS.flatMap { pw -> (1..minOf(4, parts.size.coerceAtLeast(1))).map { plan(it, pw) } }
            .minByOrNull { kotlin.math.abs(kotlin.math.ln(it.height / it.width.toFloat())) }!!
        val pageW = best.width
        probe.dispose()
        val h = best.height.coerceAtLeast(pageW / 3)
        val page = BufferedImage(pageW, h, BufferedImage.TYPE_INT_RGB)
        val words = BufferedImage(pageW, h, BufferedImage.TYPE_INT_ARGB)
        val g = page.createGraphics()
        val gw = words.createGraphics()
        for (gg in listOf(g, gw)) {
            gg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            gg.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            gg.font = font
        }
        g.color = Color(0xF2, 0xEE, 0xE6)
        g.fillRect(0, 0, pageW, h)
        gw.color = Color.BLACK
        val rects = ArrayList<FloatArray>()
        for (i in parts.indices) {
            val tone = tones.getOrElse(i) { tones.last() }
            val x = margin + best.col[i] * (best.colW + gap)
            val y = margin + best.top[i]
            val lines = best.lines[i]
            val bw = best.colW
            val bh = lines.size * lineH + 2 * pad
            val hue = (220f - 200f * tone.positivity + 30f * tone.energy + 360f) % 360f / 360f
            val wash1 = Color.getHSBColor(hue, 0.18f + 0.35f * tone.energy, 0.97f - 0.12f * (1 - tone.positivity))
            val wash2 = Color.getHSBColor((hue + 25f / 360f) % 1f, 0.3f + 0.4f * tone.energy, 0.85f - 0.2f * (1 - tone.positivity))
            g.paint = GradientPaint(x.toFloat(), y.toFloat(), wash1, (x + bw).toFloat(), (y + bh).toFloat(), wash2)
            g.fillRect(x, y, bw, bh)
            g.color = Color.getHSBColor(hue, 0.55f + 0.3f * tone.energy, 0.18f + 0.15f * tone.positivity)
            var ly = y + pad + fm.ascent
            for (line in lines) {
                g.drawString(line, x + pad, ly)
                gw.drawString(line, x + pad, ly)
                ly += lineH
            }
            rects.add(floatArrayOf(x / pageW.toFloat(), y / h.toFloat(), (x + bw) / pageW.toFloat(), (y + bh) / h.toFloat()))
        }
        g.dispose()
        gw.dispose()
        return Laid(page, words, rects)
    }

    /** A page's width and its writing's size. */
    private val PAGE_WIDTHS = listOf(1000, 1400, 1800)
    private const val PAGE_TEXT = 46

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
