package com.sadurni.attaccaplg.ui

import com.sadurni.attacca.chain.FamilyName
import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.chain.Trait
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongFacts
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.tv.TvWorld
import java.io.DataOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Development: Attacca World as it goes to a TV that draws it. A few worlds run for some seconds at
 * the TV's frame rate; prints what goes (pieces of land, figures' parts, frames), and writes the
 * stream to replay to a TV (`<world>.atvw`: for each message, wait ms (u32), then the message).
 * Args: output folder, seconds, width, height, version (what the TV reads, 1 or 2), festive ("kings": Christmas
 * with the star, "show": a new year's night), the worlds (comma-separated, default all).
 */
fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "build/tv-world" }).apply { mkdirs() }
    val seconds = args.getOrNull(1)?.toInt() ?: 20
    val w = args.getOrNull(2)?.toInt() ?: 854
    val h = args.getOrNull(3)?.toInt() ?: 480
    val version = args.getOrNull(4)?.toInt() ?: 1
    val festive = args.getOrNull(5) ?: ""
    val only = args.getOrNull(6)?.split(',')
    if (festive == "show") {
        com.sadurni.attacca.festive.FestiveNow.previewFrom = java.time.LocalDateTime.now()
        com.sadurni.attacca.festive.FestiveNow.previewUntil = System.currentTimeMillis() + 3_600_000L
    }
    val looks = linkedMapOf(
        "meadow" to SongFacts(mood = Mood.CALM, energy = 0.35f, positivity = 0.65f, voice = 0.4f),
        "city" to SongFacts(mood = Mood.ENERGETIC, energy = 0.8f, positivity = 0.7f, voice = 0.8f),
        "castle" to SongFacts(mood = Mood.TENSE, energy = 0.85f, positivity = 0.15f, voice = 0.5f, family = FamilyName(listOf(Trait.BASS to true, Trait.DISTORTION to true))),
        "coast" to SongFacts(mood = Mood.CHEERFUL, energy = 0.55f, positivity = 0.9f, voice = 0.7f),
    )
    val wave = FloatArray(512) { i ->
        val x = i / 511f
        val envelope = (x * 8f).coerceAtMost(1f) * ((1f - x) * 10f).coerceAtMost(1f)
        (envelope * (0.45f + (if (sin(x * 18.0) > 0.3) 0.35f else 0f) + 0.15f * abs(sin(x * 90.0).toFloat()) + 0.08f * Random(7).nextFloat())).coerceIn(0f, 1f)
    }
    for ((name, facts) in looks) {
        if (only != null && name !in only) continue
        val world = TvWorld(version)
        val frameMs = world.frameMs
        var total = 0L
        val input = world.input
        val look = Looks.of(facts)
        synchronized(input) {
            input.songId = name
            input.look = look
            input.wave = SongWave(wave, 240_000, 2_000, 236_000)
            input.peakMs = 120_000.0
            if (festive == "kings") { input.festive = com.sadurni.attacca.festive.Festivity.CHRISTMAS; input.kings = true }
        }
        input.playing = true
        var land = 0L; var lands = 0; var figures = 0L; var figureCount = 0; var frames = 0L; var drops = 0
        val start = System.nanoTime()
        var spent = 0L
        // What could be saved: big messages deflated, and parts' places the same as the frame before.
        var packed = 0L
        var bulk = 0L
        var same = 0L
        var placesAll = 0L
        var lastPlaces = HashMap<Pair<Int, Int>, String>()
        DataOutputStream(File(out, "$name.atvw").outputStream().buffered()).use { file ->
            val count = (seconds * 1000 / frameMs).toInt()
            for (k in 0 until count) {
                input.positionMs = 40_000L + k * frameMs
                input.positionAtNs = System.nanoTime()
                val t0 = System.nanoTime()
                val messages = world.frame(w, h)
                spent += System.nanoTime() - t0
                if (k % 50 == 49 && version >= 2) print(" ${world.waiting / 1024}K")
                for ((i, m) in messages.withIndex()) {
                    total += m.size
                    if (m[4].toInt() == TvWorld.LAND || m[4].toInt() == TvWorld.FIGURE) {
                        val d = java.util.zip.Deflater(6, true)
                        d.setInput(m, 4, m.size - 4)
                        d.finish()
                        val buf = ByteArray(m.size + 64)
                        var n = 0
                        while (!d.finished()) n += d.deflate(buf, n, buf.size - n)
                        d.end()
                        packed += n
                        bulk += m.size
                    }
                    if (m[4].toInt() == TvWorld.FRAME) {
                        val b = java.nio.ByteBuffer.wrap(m)
                        var o = 5 + 36 * 4
                        val pieces = b.getShort(o).toInt() and 0xFFFF
                        o += 2 + pieces * 8
                        val parts = b.getShort(o).toInt() and 0xFFFF
                        o += 2
                        val now = HashMap<Pair<Int, Int>, String>()
                        val seen = HashMap<Int, Int>()
                        for (q in 0 until parts) {
                            val id = b.getInt(o + q * 56)
                            val k = seen.merge(id, 1, Int::plus)!!
                            val place = m.copyOfRange(o + q * 56 + 4, o + q * 56 + 56).contentToString()
                            if (lastPlaces[id to k] == place) same++
                            placesAll++
                            now[id to k] = place
                        }
                        lastPlaces = now
                    }
                    when (m[4].toInt()) {
                        TvWorld.LAND -> { land += m.size; lands++ }
                        TvWorld.FIGURE -> { figures += m.size; figureCount++ }
                        TvWorld.DROP -> drops++
                        TvWorld.FRAME -> frames += m.size
                    }
                    file.writeInt(if (i == 0) frameMs.toInt() else 0)
                    file.write(m)
                }
                Thread.sleep(frameMs)
            }
            println(
                "%-7s land %3d pieces %6.0f KB, parts %4d %6.0f KB, %d dropped, frames %4.1f KB each (%3.0f KB/s); %.1f ms a frame".format(
                    name, lands, land / 1024.0, figureCount, figures / 1024.0, drops, frames / 1024.0 / count, frames / 1024.0 / count * 1000 / frameMs, spent / 1e6 / count,
                ),
            )
            println()
            println("        all sent: %.0f KB/s (version %d)".format(total / 1024.0 / seconds, version))
            println("        deflated: land and parts %.0f KB of %.0f KB (%.0f%%); parts in the same place as the frame before: %.0f%%".format(packed / 1024.0, bulk / 1024.0, packed * 100.0 / bulk, same * 100.0 / placesAll.coerceAtLeast(1)))
        }
        world.close()
        if (System.nanoTime() - start < 0) println()
    }
}
