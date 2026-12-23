package com.sadurni.attaccaplg.ui.world

import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongFacts
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.world.Cast
import com.sadurni.attacca.world.Draw
import com.sadurni.attacca.world.Extras
import com.sadurni.attacca.world.LandMesher
import com.sadurni.attacca.world.Mesh
import com.sadurni.attacca.world.WorldLand
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.IdentityHashMap
import kotlin.math.sin

/**
 * Development (MEMORY_CHECK=1): the memory Attacca World keeps as songs follow one another, each
 * land going on from the last. With a table of every mesh drawn, as the phone's screen had in
 * 1.11.0, and without. Written to build/memory.txt.
 */
class MemoryCheck {
    private val bins = FloatArray(400) { i -> (0.45f + 0.3f * sin(i * 0.05f) + 0.15f * sin(i * 0.31f)).coerceIn(0.05f, 1f) }

    private fun used(): Long {
        repeat(3) { System.gc(); Thread.sleep(60) }
        return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } / 1_000_000
    }

    @Test
    fun memory() {
        assumeTrue(System.getenv("MEMORY_CHECK") != null)
        val out = StringBuilder()
        for (table in listOf(true, false)) {
            val kept = IdentityHashMap<Mesh, Float>()
            var land: WorldLand? = null
            var cast: Cast? = null
            var extras: Extras? = null
            val start = used()
            out.append(if (table) "with the table:   " else "without a table:  ")
            for (n in 0 until 40) {
                val mood = Mood.entries[n % Mood.entries.size]
                val look = Looks.of(SongFacts(mood = mood, energy = 0.3f + (n % 7) * 0.1f, positivity = 0.2f + (n % 5) * 0.15f, voice = 0.4f, seed = n * 7919))
                val before = land?.let { WorldLand.Before(it, it.endZ) }
                val l = WorldLand(SongWave(bins, 200_000L, 0L, 200_000L), look, n * 7919, true, before, null, 0.0, false, null)
                val c = Cast(l, look.traveller, n, n * 7919, false)
                val e = Extras(l, n * 7919)
                c.carryDogsFrom(cast)
                val draws = ArrayList<Draw>()
                var z = 0f
                while (z < 800f) {
                    draws.clear()
                    c.frame(z, z * 0.6, true, (z * 250).toLong(), draws)
                    e.frame(z, l.pathAt(z), (z * 250).toLong(), true, 0.5f, null, look.palette.accent, true, draws)
                    if (table) for (d in draws) for (b in d.rig.bones) kept[b.mesh] = b.mesh.reach
                    if ((z / 8).toInt() % 10 == 0) LandMesher.chunk(l, (z / LandMesher.CHUNK).toInt())
                    z += 8f
                }
                land = l; cast = c; extras = e
                if (n % 5 == 4) out.append(" ${n + 1}: ${used() - start} MB")
            }
            out.append("  (${kept.size} meshes, ${extras.hashCode() and 0})\n")
        }
        File("build/memory.txt").writeText(out.toString())
    }
}
