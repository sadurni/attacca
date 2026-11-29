package com.sadurni.attacca.road

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * A drive's route drawn as Art-tacca would: on paper, each stretch in the colour of the track
 * that played there (its tone: warm and light when cheerful, cool when sombre, deeper the more
 * energy), laid on in several loose strokes; signed below with [title] and "Art-tacca".
 */
object RouteDrawing {
    private const val W = 1600
    private const val H = 1200
    private const val MARGIN = 120f

    fun draw(points: List<RoadSession.RoutePoint>, tones: List<Tone?>, title: String? = null): Bitmap? {
        if (points.size < 2) return null
        val lat0 = points.map { it.lat }.average()
        val k = cos(lat0 * PI / 180)
        val xs = points.map { it.lon * k }
        val ys = points.map { -it.lat }
        val minX = xs.min()
        val maxX = xs.max()
        val minY = ys.min()
        val maxY = ys.max()
        val spanX = max(1e-9, maxX - minX)
        val spanY = max(1e-9, maxY - minY)
        // The route's shape decides the paper's: wide or tall.
        val wide = spanX >= spanY
        val w = if (wide) W else H
        val h = if (wide) H else W
        val scale = min((w - 2 * MARGIN) / spanX, (h - 2 * MARGIN - 60) / spanY)
        val ox = (w - spanX * scale) / 2
        val oy = (h - 60 - spanY * scale) / 2
        fun px(i: Int) = (ox + (xs[i] - minX) * scale).toFloat()
        fun py(i: Int) = (oy + (ys[i] - minY) * scale).toFloat()

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(242, 237, 227))
        val rnd = kotlin.random.Random(points.size * 7919 + tones.size)
        // A faint grain on the paper.
        val grain = Paint().apply { isAntiAlias = false }
        repeat(9000) {
            grain.color = Color.argb(rnd.nextInt(6, 18), 90, 80, 60)
            c.drawPoint(rnd.nextFloat() * w, rnd.nextFloat() * h, grain)
        }
        val paint = Paint().apply {
            isAntiAlias = true
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        // The drive's own range of tones, so its songs stand apart (a drive's tones are often near).
        val known = tones.filterNotNull()
        val eLo = known.minOfOrNull { it.energy } ?: 0f
        val eHi = known.maxOfOrNull { it.energy } ?: 1f
        val pLo = known.minOfOrNull { it.positivity } ?: 0f
        val pHi = known.maxOfOrNull { it.positivity } ?: 1f
        fun spread(v: Float, lo: Float, hi: Float) = if (hi - lo < 0.08f) v else ((v - lo) / (hi - lo)).coerceIn(0f, 1f)
        // Stretch by stretch (a stretch: the points of one track), several loose strokes each.
        var start = 0
        while (start < points.size - 1) {
            var end = start + 1
            while (end < points.size - 1 && points[end].track == points[start].track) end++
            val tone = tones.getOrNull(points[start].track.coerceAtLeast(0)) ?: Tone(0.5f, 0.5f)
            val color = colorOf(Tone(spread(tone.energy, eLo, eHi), spread(tone.positivity, pLo, pHi)))
            for (pass in 0 until 4) {
                val jitter = 2.5f + pass * 1.5f
                val path = Path()
                path.moveTo(px(start) + rnd.nextFloat() * jitter - jitter / 2, py(start) + rnd.nextFloat() * jitter - jitter / 2)
                for (i in start + 1..end) path.lineTo(px(i) + rnd.nextFloat() * jitter - jitter / 2, py(i) + rnd.nextFloat() * jitter - jitter / 2)
                paint.color = color
                paint.alpha = when (pass) { 0 -> 70; 1 -> 110; 2 -> 160; else -> 220 }
                paint.strokeWidth = when (pass) { 0 -> 26f; 1 -> 16f; 2 -> 10f; else -> 5f } * (0.8f + 0.5f * tone.energy)
                c.drawPath(path, paint)
            }
            start = end
        }
        // The start and the end: a dot each.
        val dot = Paint().apply { isAntiAlias = true; color = Color.rgb(60, 52, 44) }
        c.drawCircle(px(0), py(0), 9f, dot)
        dot.style = Paint.Style.STROKE
        dot.strokeWidth = 4f
        c.drawCircle(px(points.size - 1), py(points.size - 1), 12f, dot)
        // Signed.
        val text = Paint().apply {
            isAntiAlias = true
            color = Color.argb(200, 60, 52, 44)
            textSize = 30f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.ITALIC)
        }
        title?.let { c.drawText(it, MARGIN, h - 46f, text) }
        text.textAlign = Paint.Align.RIGHT
        c.drawText("Art-tacca", w - MARGIN, h - 46f, text)
        return bmp
    }

    /** A tone's colour: calm blue to lively red by energy, lighter and warmer the more cheerful. */
    fun colorOf(t: Tone): Int {
        val e = t.energy.coerceIn(0f, 1f)
        val p = t.positivity.coerceIn(0f, 1f)
        val hue = 225f - 225f * e + 25f * p * (1f - e)
        val sat = 0.5f + 0.4f * e
        val value = 0.55f + 0.35f * p
        return Color.HSVToColor(floatArrayOf((hue + 360) % 360, sat, value))
    }
}
