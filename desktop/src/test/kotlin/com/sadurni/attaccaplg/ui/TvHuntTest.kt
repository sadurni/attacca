package com.sadurni.attaccaplg.ui

import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.diorama.Diorama
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongFacts
import com.sadurni.attacca.diorama.SongLook
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.tv.TvHunt
import com.sadurni.attacca.world.Draw
import com.sadurni.attacca.world.Mat4
import com.sadurni.attacca.world.WorldLand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream

/** Attacca'em'up in the World: the creatures come out of the land, the shots hit what was shown, the players fall. */
class TvHuntTest {
    private val bins = FloatArray(1000) { i ->
        val s = i * 0.2f
        when {
            s < 10 -> 0.1f
            s < 60 -> 0.6f
            s < 75 -> 0.05f
            s in 120f..128f -> 1.0f
            s < 150 -> 0.88f
            else -> 0.5f
        }
    }
    private val wave = SongWave(bins, 200_000, 0, 200_000)

    private class Run(val kills: Int, val hurts: Int, val downs: Int, val groans: Int, val score: Int, val bossCame: Boolean, val draws: Int)

    /** The song from [fromMs] to [toMs] at the TV's frames; [aim]: the first player shoots the nearest creature twice a second. */
    private fun play(look: SongLook, fromMs: Long, toMs: Long, aim: Boolean): Run {
        val land = WorldLand(wave, look, 11)
        val hunt = TvHunt()
        val peak = Diorama.Song("x", look, wave).peakMs
        var kills = 0; var hurts = 0; var downs = 0; var groans = 0; var draws = 0
        var boss = false
        var now = 1_000_000L
        var stamp = 0
        var pos = fromMs.toDouble()
        val aspect = 854f / 480f
        val fov = Math.toRadians(55.0).toFloat()
        while (pos < toMs) {
            val z = land.zAt(pos)
            val x = land.centerAt(z)
            val eye = floatArrayOf(x, land.pathAt(z) + 1.6f, z)
            val at = floatArrayOf(land.centerAt(z + 5f), eye[1] - 0.2f, z + 5f)
            val vp = Mat4.mul(Mat4.perspective(fov, aspect, 0.3f, 210f), Mat4.lookAt(eye[0], eye[1], eye[2], at[0], at[1], at[2]))
            if (aim && stamp % 500 == 0) {
                hunt.creatures().minByOrNull { (it[0] - eye[0]) * (it[0] - eye[0]) + (it[2] - eye[2]) * (it[2] - eye[2]) }?.let { c ->
                    val cw = vp[3] * c[0] + vp[7] * c[1] + vp[11] * c[2] + vp[15]
                    if (cw > 0.3f) {
                        val sx = ((vp[0] * c[0] + vp[4] * c[1] + vp[8] * c[2] + vp[12]) / cw + 1f) / 2f
                        val sy = (1f - (vp[1] * c[0] + vp[5] * c[1] + vp[9] * c[2] + vp[13]) / cw) / 2f
                        hunt.command("shot 0 $sx $sy ${stamp - 50}")
                    }
                }
            }
            if (stamp % 4000 == 0) hunt.command("reload 0")
            val out = ArrayList<Draw>()
            hunt.frame(land, look, wave, "song", "Song", 200_000, peak, pos, true, now, stamp, eye, at, vp, fov, aspect, emptyList(), out)
            draws = maxOf(draws, out.size)
            val m = DataInputStream(ByteArrayInputStream(hunt.message()))
            m.readInt(); assertEquals(TvHunt.HUNT, m.readByte().toInt())
            m.readByte(); val flags = m.readByte().toInt(); m.readByte()
            if (flags and 2 != 0) boss = true
            repeat(2) { m.readByte(); m.readByte(); m.readByte(); m.readByte(); m.readByte(); m.readByte(); m.readInt(); m.readFloat(); m.readFloat() }
            m.readByte()
            repeat(m.readUnsignedByte()) {
                when (m.readByte().toInt()) {
                    TvHunt.KILL -> kills++
                    TvHunt.HURT -> hurts++
                    TvHunt.LEVEL_DOWN -> downs++
                    TvHunt.GROAN -> groans++
                }
                m.readByte(); m.readFloat(); m.readFloat(); m.readInt()
            }
            pos += 50; now += 50; stamp += 50
        }
        return Run(kills, hurts, downs, groans, hunt.players[0].score, boss, draws)
    }

    private val worlds = listOf(
        SongFacts(mood = Mood.TENSE, energy = 0.8f, positivity = 0.2f, seed = 5),
        SongFacts(mood = Mood.CALM, energy = 0.4f, positivity = 0.7f, seed = 3),
        SongFacts(mood = Mood.CHEERFUL, energy = 0.6f, positivity = 0.9f, seed = 8),
        SongFacts(mood = Mood.ENERGETIC, energy = 0.85f, positivity = 0.7f, seed = 2),
    )

    @Test
    fun creaturesComeAndStrike() {
        for (facts in worlds) {
            val look = Looks.of(facts)
            val r = play(look, 0, 60_000, aim = false)
            assertTrue("${look.world}: creatures out (${r.groans})", r.groans >= 3)
            assertTrue("${look.world}: they strike (${r.hurts})", r.hurts >= 3)
            assertTrue("${look.world}: unanswered, the players fall (${r.downs})", r.downs >= 1)
        }
    }

    @Test
    fun shotsHitWhatWasShown() {
        for (facts in worlds) {
            val look = Looks.of(facts)
            val r = play(look, 0, 60_000, aim = true)
            println("${look.world} ${look.traveller}: kills ${r.kills}, hurt ${r.hurts}, down ${r.downs}, score ${r.score}")
            assertTrue("${look.world}: kills (${r.kills})", r.kills >= 5)
            assertTrue("${look.world}: score (${r.score})", r.score >= 500)
            assertTrue("${look.world}: drawn (${r.draws})", r.draws > 2)
        }
    }

    @Test
    fun theBossComes() {
        val look = Looks.of(worlds[0])
        val r = play(look, 95_000, 140_000, aim = true)
        assertTrue("boss", r.bossCame)
    }
}
