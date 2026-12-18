package com.sadurni.attaccaplg.ui

import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.diorama.Diorama
import com.sadurni.attacca.diorama.DrawList
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongFacts
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.tv.TvDraw
import com.sadurni.attacca.tv.TvProtocol
import kotlin.math.sin

/**
 * Development: the link as Attacca Desktop runs it, with a made-up song instead of the player, for
 * a TV on the network (or emulated on this computer) to show O'rama when it asks. Args: seconds.
 */
fun main(args: Array<String>) {
    val seconds = args.getOrNull(0)?.toLong() ?: 30
    val d = Diorama()
    val wave = FloatArray(512) { i -> (0.4f + 0.3f * sin(i * 0.2f)).coerceIn(0f, 1f) }
    val start = System.currentTimeMillis()
    d.show(Diorama.Song("live", Looks.of(SongFacts(mood = Mood.CHEERFUL, energy = 0.55f, positivity = 0.9f, voice = 0.7f)), SongWave(wave, 240_000, 0, 240_000), "Album", "Artist"), null, 0)
    val list = DrawList()
    val raw = FloatArray(3)
    var number = 0
    val commands = ArrayList<String>()
    TvLink.start(
        state = { TvProtocol.State("Live O'rama", "Attacca", "Desktop", System.currentTimeMillis() - start + 30_000, 240_000, true) },
        extra = { null },
        command = { synchronized(commands) { commands.add(it) } },
        orama = { w, h ->
            val t = System.currentTimeMillis() - start
            raw[0] = 0.3f; raw[1] = if (t % 500 < 80) 0.25f else 0.05f; raw[2] = 0.02f
            d.draw(list, w, h, 30_000 + t, true, raw, t)
            number++
            TvDraw.datagrams(list, number, w, h)
        },
        world = {
            val look = Looks.of(SongFacts(mood = Mood.ENERGETIC, energy = 0.8f, positivity = 0.7f, voice = 0.8f))
            val songWave = SongWave(wave, 240_000, 0, 240_000)
            val feed: (com.sadurni.attacca.tv.TvWorld) -> Unit = { world ->
                val input = world.input
                synchronized(input) {
                    if (input.songId == null) {
                        input.songId = "live"; input.look = look; input.wave = songWave; input.peakMs = 120_000.0
                    }
                }
                input.positionFor = "live"
                input.positionMs = System.currentTimeMillis() - start + 30_000
                input.positionAtNs = System.nanoTime()
                input.playing = true
            }
            feed
        },
        art = {
            // Art-tacca: a made-up song painted as the window paints, its changed squares sent.
            object : TvArtSource {
                val canvas = com.sadurni.attaccaplg.ui.art.ArtDeskCanvas()
                val art = com.sadurni.attacca.tv.TvArt()
                val song = com.sadurni.attacca.art.ArtSong(
                    id = "live", key = 4, keyClarity = 0.7f, brightness = 0.6f, roughness = 0.3f, voice = 0.6f,
                    energy = 0.7f, bpm = 120f, pulse = 0.7f, wave = SongWave(wave, 240_000, 0, 240_000), duration = 240_000,
                )
                var lastStep = 0L
                var lastPicture = 0L
                override fun step(w: Int, h: Int, nowMs: Long): List<ByteArray> {
                    if (nowMs - lastStep < 100) return emptyList()
                    lastStep = nowMs
                    val t = System.currentTimeMillis() - start
                    val img = canvas.frame(
                        song, (30_000 + t).toDouble(), true, 0.4f, if (t % 500 < 80) 0.5f else 0.1f, 0.1f, -1L, null, nowMs,
                        com.sadurni.attacca.art.ArtStyle.WATERCOLOUR, false, w, h,
                    ) { i, _ -> i.close() } ?: return emptyList()
                    if (nowMs - lastPicture < com.sadurni.attacca.tv.TvArt.EVERY_MS) { img.close(); return emptyList() }
                    lastPicture = nowMs
                    val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
                    val px = IntArray(w * h)
                    for (y in 0 until h) for (x in 0 until w) px[y * w + x] = bmp.getColor(x * img.width / w, y * img.height / h)
                    bmp.close()
                    img.close()
                    return art.changes(px, w, h, nowMs)
                }
                override fun close() = canvas.close()
            }
        },
    )
    Thread.sleep(seconds * 1000)
    println("frames drawn: $number, TV: ${TvLink.tv}, commands: ${synchronized(commands) { commands.toList() }}")
    TvLink.stop()
    System.exit(0)
}
