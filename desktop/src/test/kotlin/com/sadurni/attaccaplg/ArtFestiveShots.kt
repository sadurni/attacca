package com.sadurni.attaccaplg

import com.sadurni.attacca.art.ArtSong
import com.sadurni.attacca.art.ArtStyle
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.festive.FestiveNow
import com.sadurni.attacca.festive.Festivity
import com.sadurni.attaccaplg.ui.art.ArtDeskCanvas
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/**
 * Development: Art-tacca's paintings on each festive day (and on a new year's night), in each style,
 * to look at: build/art-festive/<day>_<style>.png. Args: the styles (default all four).
 */
fun main(args: Array<String>) {
    val out = File("build/art-festive").apply { mkdirs() }
    val styles = if (args.isEmpty()) listOf(ArtStyle.WATERCOLOUR, ArtStyle.OIL, ArtStyle.INK, ArtStyle.PEN) else args.map { ArtStyle.valueOf(it) }
    val days = listOf("christmas" to Festivity.CHRISTMAS, "kings" to Festivity.CHRISTMAS, "diwali" to Festivity.DIWALI, "eid" to Festivity.EID,
        "lunar" to Festivity.LUNAR_NEW_YEAR, "shogatsu" to Festivity.SHOGATSU, "newyear" to null)
    val length = 90_000L
    val wave = FloatArray(450) { i -> 0.35f + 0.5f * kotlin.math.sin(i / 30f).let { it * it } }
    for ((name, f) in days) {
        FestiveNow.festivity = f
        FestiveNow.kings = name == "kings"
        FestiveNow.previewFrom = java.time.LocalDateTime.now()
        FestiveNow.previewUntil = if (name == "newyear") System.currentTimeMillis() + 3_600_000L else 0L
        for (style in styles) {
            val c = ArtDeskCanvas()
            val s = ArtSong("festive-$name-$style", 9, 0.6f, 0.6f, 0.4f, 0.5f, 0.6f, 120f, 0.5f, SongWave(wave, length, 0L, length), intArrayOf(0xFF8A5030.toInt(), 0xFF2050A0.toInt()))
            var now = 1_000_000L
            var img: org.jetbrains.skia.Image? = null
            fun at(songMs: Double) {
                val beat = (songMs % 500.0) < 40.0
                img = c.frame(s, songMs, true, 0.6f, if (beat) 0.9f else 0.4f, 0.3f, now - (songMs % 500.0).toLong(), null, now, style, false, 1280, 720) { _, _ -> }
                now += 33
            }
            at(0.0)
            // The middle at once, then the last seconds (and a little of the new year's fireworks) as they play.
            at(length - 8000.0)
            var t = length - 8000.0
            while (t < length + 1500) { at(t); t += 33.0 }
            repeat(40) { at(length.toDouble()) }
            File(out, "${name}_$style.png").writeBytes(img!!.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            println("$name $style")
        }
    }
}
