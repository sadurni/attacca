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
