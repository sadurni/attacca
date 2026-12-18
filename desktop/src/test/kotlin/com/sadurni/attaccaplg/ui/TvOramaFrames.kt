package com.sadurni.attaccaplg.ui

import com.sadurni.attacca.chain.FamilyName
import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.chain.Trait
import com.sadurni.attacca.diorama.Diorama
import com.sadurni.attacca.diorama.DrawList
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongFacts
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.tv.TvDraw
import androidx.compose.foundation.layout.fillMaxSize
import java.io.DataOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Development: Attacca O'rama as it goes to the TV. A few worlds run for some seconds at the TV's
 * frame rate; prints how much each frame takes, and writes the datagrams to replay to a TV
 * (`<world>.atvd`: for each, wait ms (u32), length (u16), bytes). Args: output folder, seconds,
 * width, height.
 */
fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "build/tv-orama" }).apply { mkdirs() }
    val seconds = args.getOrNull(1)?.toInt() ?: 8
    val w = args.getOrNull(2)?.toFloat() ?: 854f
    val h = args.getOrNull(3)?.toFloat() ?: 480f
    val looks = linkedMapOf(
        "meadow" to SongFacts(mood = Mood.CALM, energy = 0.35f, positivity = 0.65f, voice = 0.4f),
        "city" to SongFacts(mood = Mood.ENERGETIC, energy = 0.8f, positivity = 0.7f, voice = 0.8f),
        "castle" to SongFacts(mood = Mood.TENSE, energy = 0.85f, positivity = 0.15f, voice = 0.5f, family = FamilyName(listOf(Trait.BASS to true, Trait.DISTORTION to true))),
        "coast" to SongFacts(mood = Mood.CHEERFUL, energy = 0.55f, positivity = 0.9f, voice = 0.7f),
        "ice" to SongFacts(mood = Mood.MELANCHOLIC, energy = 0.25f, positivity = 0.2f, voice = 0.3f),
        "space" to SongFacts(mood = Mood.CALM, energy = 0.08f, positivity = 0.5f, voice = 0.1f),
        "w-reef" to SongFacts(mood = Mood.CALM, energy = 0.35f, positivity = 0.6f, voice = 0.4f, genre = "ambient"),
    )
    val wave = shape(Random(7))
    val nextWave = shape(Random(11))
    val frameMs = 40L
    for ((name, facts) in looks) {
        val d = Diorama()
        val start = 30_000L
        d.show(Diorama.Song(name, Looks.of(facts), SongWave(wave, 240_000, 2_000, 236_000), "Album", "Artist"), SongWave(nextWave, 200_000, 1_000, 199_000), start, "Next song", "2/12")
        val list = DrawList()
        val raw = FloatArray(3)
        var bytes = 0L
        var datagrams = 0
        var biggest = 0
        var shapes = 0
        val frames = (seconds * 1000 / frameMs).toInt()
        DataOutputStream(File(out, "$name.atvd").outputStream().buffered()).use { file ->
            for (k in 0 until frames) {
                val t = start + k * frameMs
                val beat = (t % 500) < 80
                raw[0] = 0.2f + (if (beat) 0.2f else 0f)
                raw[1] = if (beat) 0.25f else 0.05f
                raw[2] = 0.02f + 0.01f * sin(t / 50.0).toFloat()
                d.draw(list, w, h, 60_000L + k * frameMs, true, raw, t)
                val packets = TvDraw.datagrams(list, k + 1, w, h)
                shapes += list.size
                for ((i, p) in packets.withIndex()) {
                    file.writeInt(if (i == 0) frameMs.toInt() else 0)
                    file.writeShort(p.size)
                    file.write(p)
                    bytes += p.size
                    biggest = maxOf(biggest, p.size)
                }
                datagrams += packets.size
                // How the computer itself paints it, a few moments in (to set beside the TV's).
                if (k + 1 in listOf(100, 200)) reference(File(out, "$name-${k + 1}.png"), list, w.toInt(), h.toInt())
            }
        }
        println(
            "%-8s %4d shapes, %5.1f KB in %4.1f datagrams a frame (biggest %d B): %4.0f KB/s at %d fps".format(
                name, shapes / frames, bytes / 1024.0 / frames, datagrams.toDouble() / frames, biggest, bytes / 1024.0 / frames * 1000 / frameMs, 1000 / frameMs,
            ),
        )
    }
}

private fun reference(file: File, list: DrawList, w: Int, h: Int) {
    val scene = androidx.compose.ui.ImageComposeScene(w, h, androidx.compose.ui.unit.Density(1f)) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.fillMaxSize()) { paint(list, androidx.compose.ui.graphics.Path(), null, measurer) }
    }
    file.writeBytes(scene.render(0).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
    scene.close()
}

private fun shape(r: Random): FloatArray = FloatArray(512) { i ->
    val x = i / 511f
    val envelope = (x * 8f).coerceAtMost(1f) * ((1f - x) * 10f).coerceAtMost(1f)
    val chorus = if (sin(x * 18.0).toFloat() > 0.3f) 0.35f else 0f
    (envelope * (0.45f + chorus + 0.15f * abs(sin(x * 90.0).toFloat()) + 0.08f * r.nextFloat())).coerceIn(0f, 1f)
}
