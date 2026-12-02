package com.sadurni.attacca.ui.art

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.sadurni.attacca.text.TextTone

/**
 * A part of a text written out as a picture for Art-tacca to paint, as it paints a cover: the
 * words large on paper washed in the part's colour (cool and pale when sombre and calm, warm and
 * deep when cheerful and lively), the ink darker in the same hue.
 */
object TextPage {
    const val W = 1200
    const val H = 900

    /** The part's words alone (ink on nothing), laid out as in [render], [WORDS_W] × [WORDS_H]: what Art-tacca writes over the painting. */
    fun words(text: String): Bitmap {
        val big = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        write(Canvas(big), text, paint)
        val small = Bitmap.createScaledBitmap(big, WORDS_W, WORDS_H, true)
        if (small !== big) big.recycle()
        return small
    }

    const val WORDS_W = 240
    const val WORDS_H = 180

    /** [text] as large as it fits within the margins, centred. */
    private fun write(c: Canvas, text: String, paint: TextPaint) {
        val margin = 90
        val boxW = W - 2 * margin
        val boxH = H - 2 * margin
        var size = 150f
        var layout: StaticLayout
        while (true) {
            paint.textSize = size
            layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, boxW).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.05f).build()
            if (layout.height <= boxH || size <= 28f) break
            size *= 0.92f
        }
        c.save()
        c.translate(margin.toFloat(), margin + (boxH - layout.height).coerceAtLeast(0) / 2f)
        layout.draw(c)
        c.restore()
    }

    /**
     * A whole text written out on one page as it reads: its parts one after the other (in columns
     * when it is long), all in the same hand, each on a wash of its own colour. [page] is it, [words]
     * its ink alone on nothing, [rects] each part's place on it (0 … 1).
     */
    class Laid(val page: Bitmap, val words: Bitmap, val rects: List<android.graphics.RectF>)

    fun layOut(parts: List<String>, tones: List<TextTone>): Laid {
        val margin = 70
        val gap = 34
        val pad = 30
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = PAGE_TEXT
        }
        fun layoutOf(text: String, width: Int) =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.08f).build()
        // As wide a page and as many columns as make it nearest a square (a short text on a narrow
        // page: its parts never long thin strips).
        class Plan(val width: Int, val colW: Int, val layouts: List<StaticLayout>, val col: IntArray, val top: IntArray, val height: Int)
        fun plan(cols: Int, pageW: Int): Plan {
            val colW = (pageW - 2 * margin - (cols - 1) * gap) / cols
            val layouts = parts.map { layoutOf(it, colW - 2 * pad) }
            val heights = layouts.map { it.height + 2 * pad }
            val target = (heights.sum() + gap * (parts.size - 1)) / cols.toFloat()
            val col = IntArray(parts.size)
            val top = IntArray(parts.size)
            var c = 0
            var y = 0
            var tallest = 0
            for (i in parts.indices) {
                // On to the next column once this one is full enough (the last takes the rest).
                if (y > 0 && c < cols - 1 && y + heights[i] / 2 > target) {
                    c++
                    y = 0
                }
                col[i] = c
                top[i] = y
                y += heights[i] + gap
                tallest = maxOf(tallest, y - gap)
            }
            return Plan(pageW, colW, layouts, col, top, tallest + 2 * margin)
        }
        val best = PAGE_WIDTHS.flatMap { pw -> (1..minOf(4, parts.size.coerceAtLeast(1))).map { plan(it, pw) } }
            .minByOrNull { kotlin.math.abs(kotlin.math.ln(it.height / it.width.toFloat())) }!!
        val pageW = best.width
        val h = best.height.coerceAtLeast(pageW / 3)
        val page = Bitmap.createBitmap(pageW, h, Bitmap.Config.ARGB_8888)
        val words = Bitmap.createBitmap(pageW, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(page)
        val cw = Canvas(words)
        c.drawColor(PAPER)
        val rects = ArrayList<android.graphics.RectF>()
        for (i in parts.indices) {
            val tone = tones.getOrElse(i) { tones.last() }
            val x = margin + best.col[i] * (best.colW + gap)
            val y = margin + best.top[i]
            val l = best.layouts[i]
            val bw = best.colW
            val bh = l.height + 2 * pad
            val hue = 220f - 200f * tone.positivity + 30f * tone.energy
            val wash1 = Color.HSVToColor(floatArrayOf((hue + 360) % 360, 0.18f + 0.35f * tone.energy, 0.97f - 0.12f * (1 - tone.positivity)))
            val wash2 = Color.HSVToColor(floatArrayOf((hue + 25 + 360) % 360, 0.3f + 0.4f * tone.energy, 0.85f - 0.2f * (1 - tone.positivity)))
            c.drawRect(x.toFloat(), y.toFloat(), (x + bw).toFloat(), (y + bh).toFloat(), Paint().apply { shader = LinearGradient(x.toFloat(), y.toFloat(), (x + bw).toFloat(), (y + bh).toFloat(), wash1, wash2, Shader.TileMode.CLAMP) })
            paint.color = Color.HSVToColor(floatArrayOf((hue + 360) % 360, 0.55f + 0.3f * tone.energy, 0.18f + 0.15f * tone.positivity))
            c.save()
            c.translate((x + pad).toFloat(), (y + pad).toFloat())
            l.draw(c)
            c.restore()
            paint.color = Color.BLACK
            cw.save()
            cw.translate((x + pad).toFloat(), (y + pad).toFloat())
            l.draw(cw)
            cw.restore()
            rects.add(android.graphics.RectF(x / pageW.toFloat(), y / h.toFloat(), (x + bw) / pageW.toFloat(), (y + bh) / h.toFloat()))
        }
        return Laid(page, words, rects)
    }

    /** A page's width, its writing's size and its paper. */
    private val PAGE_WIDTHS = listOf(1000, 1400, 1800)
    private const val PAGE_TEXT = 46f
    private const val PAPER = 0xFFF2EEE6.toInt()

    fun render(text: String, tone: TextTone): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val hue = 220f - 200f * tone.positivity + 30f * tone.energy
        val wash1 = Color.HSVToColor(floatArrayOf((hue + 360) % 360, 0.18f + 0.35f * tone.energy, 0.97f - 0.12f * (1 - tone.positivity)))
        val wash2 = Color.HSVToColor(floatArrayOf((hue + 25 + 360) % 360, 0.3f + 0.4f * tone.energy, 0.85f - 0.2f * (1 - tone.positivity)))
        val bg = Paint().apply { shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), wash1, wash2, Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), bg)
        val ink = Color.HSVToColor(floatArrayOf((hue + 360) % 360, 0.55f + 0.3f * tone.energy, 0.18f + 0.15f * tone.positivity))
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        write(c, text, paint)
        return bmp
    }
}
