package com.sadurni.attaccaplg.ui.world

import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongFacts
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.diorama.World
import com.sadurni.attacca.world.PlaceKind
import com.sadurni.attacca.world.WorldCamera
import com.sadurni.attacca.world.WorldLand
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.sin

/**
 * Development (TRACK_SHOTS=<folder>): the train on its track up and down the land, out of a tunnel and into another, and the desert's
 * peak pyramid (behind the traveller and through the eyes, wide and upright), for a few songs.
 */
class TrackShotsCheck {
    private fun wave(k: Int) = SongWave(FloatArray(600) { i -> (0.5f + 0.35f * sin(i * 0.17f + k) + 0.15f * sin(i * 0.41f)).coerceIn(0.05f, 1f) }, 300_000L, 0L, 300_000L)

    private fun lookOf(world: World, k: Int) = Looks.inWorld(Looks.of(SongFacts(mood = Mood.CALM, energy = 0.5f, positivity = 0.6f, voice = 0.4f, seed = k * 31 + 5)), world)

    private fun originOf(k: Int) = k * 1_300_000.0

    /** The shots, some at a time (each goes at the clock's pace: the figures and the camera move by it). */
    private fun together(shots: List<() -> Unit>) {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        val all = shots.map { pool.submit(it) }
        pool.shutdown()
        all.forEach { it.get() }
    }

    private fun shoot(out: File, name: String, world: World, k: Int, atMs: Long, peakMs: Double?, eyes: Boolean, w: Int, h: Int, turn: Float = 0f) {
        val input = WorldInput()
        input.wave = wave(k)
        input.look = lookOf(world, k)
        input.songId = "song-$k"
        input.playing = true
        input.originMs = originOf(k)
        if (peakMs != null) input.peakMs = peakMs
        val camera = WorldCamera().also { it.firstPerson = eyes }
        val soft = SoftWorld(input, camera)
        val began = System.currentTimeMillis()
        var ms = atMs - 7_000L
        while (ms <= atMs) {
            input.positionMs = ms
            input.positionAtNs = System.nanoTime()
            if (turn != 0f && ms > atMs - 1_000L && ms <= atMs - 960L) camera.drag(turn, 0f, System.currentTimeMillis())
            soft.frame(if (ms > atMs - 40L) w else 64, if (ms > atMs - 40L) h else 36)
            ms += 33L
            val wait = began + (ms - atMs + 7_000L) - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
        }
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        if (soft.pixels.size >= w * h) img.setRGB(0, 0, w, h, soft.pixels, 0, w)
        ImageIO.write(img, "png", File(out, "$name.png"))
        soft.close()
    }

    @Test
    fun train() {
        val out = System.getenv("TRACK_SHOTS")?.let(::File)
        assumeTrue(out != null)
        out!!.mkdirs()
        var done = 0
        val shots = ArrayList<() -> Unit>()
        for (k in 0 until 60) {
            if (done == 2) break
            val world = if (k % 2 == 0) World.CANYON else World.CITY
            val land = WorldLand(wave(k), lookOf(world, k), "song-$k".hashCode(), true, null, null, originOf(k))
            val p = land.places.firstOrNull { it.kind == PlaceKind.STATION && it.z0 > 90f } ?: continue
            val name = "train-$done"
            for ((n, back) in listOf(55f, 53.5f, 52f, 50.5f, 20f, -45f).withIndex()) shots += { shoot(out, "$name-$n", world, k, ((p.z0 - back) * 250f).toLong(), null, false, 800, 450, if (back > 50f) p.side * -150f else p.side * -90f * (if (back < 0f) 1f else 0f)) }
            done++
        }
        together(shots)
        println("trains $done")
    }

    @Test
    fun pyramid() {
        val out = System.getenv("TRACK_SHOTS")?.let(::File)
        assumeTrue(out != null)
        out!!.mkdirs()
        val shots = ArrayList<() -> Unit>()
        for (k in 0 until 8) {
            val at = 60_000.0 + k * 23_000
            shots += { shoot(out, "pyramid-$k-behind", World.DESERT, k, at.toLong() + 1500, at, false, 640, 360) }
            shots += { shoot(out, "pyramid-$k-eyes", World.DESERT, k, at.toLong() + 1500, at, true, 640, 360) }
            shots += { shoot(out, "pyramid-$k-upright", World.DESERT, k, at.toLong() + 1500, at, false, 270, 480) }
        }
        together(shots)
    }
}
