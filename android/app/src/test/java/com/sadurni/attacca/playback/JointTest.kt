package com.sadurni.attacca.playback

import com.sadurni.attacca.dsp.OutputTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** The joints made while a track plays: what is copied of its end, and when the player fades over to it. */
class JointTest {

    private val rate = 44_100

    /** [seconds] of one value, pushed as the player does: in small buffers with their times. */
    private fun OutputTap.play(value: Float, seconds: Double, fromUs: Long, track: Int) {
        val chunk = 441
        val buffer = FloatArray(chunk * 2) { value }
        repeat((seconds * 100).toInt()) { push(buffer, chunk, fromUs + it * 10_000L, track) }
    }

    @Test
    fun `the end of a track is copied without the start of the next one waiting in the output`() {
        val tap = OutputTap()
        tap.configure(rate, 2)
        tap.play(0.5f, 3.0, 0L, track = 1)
        tap.play(0.9f, 1.5, 3_000_000L, track = 2)
        val end = tap.since(1_500_000L)!!
        assertEquals(rate * 3 / 2, end.frames)
        assertTrue(end.samples.all { it == 0.5f })
        // From the next track on, up to the newest.
        val next = tap.since(3_500_000L)!!
        assertEquals(rate, next.frames)
        assertTrue(next.samples.all { it == 0.9f })
    }

    @Test
    fun `how far behind an output is comes from what it took and what is heard`() {
        // One second taken by the mixer; 0.5 s of it heard 100 ms ago, so 0.6 s by now.
        assertEquals(400_000L, TailTrack.behindUs(44_100, 22_050, 1_000_000_000L, 1_100_000_000L, rate))
        assertEquals(0L, TailTrack.behindUs(100, 22_050, 0L, 0L, rate))
    }

    @Test
    fun `the output's delay decides whether both copies are heard together`() {
        // The own track is heard from 0 on; the player's volume, changed where it is mixed, is
        // heard [behind] later. The loudest moment of the sum, both copies being the same music.
        fun loudest(behindMs: Int, early: Int): Float = (-1000..1000).maxOf { t ->
            val own = ((t) / 60f).coerceIn(0f, 1f)
            val player = 1f - ((t - behindMs + early) / 60f).coerceIn(0f, 1f)
            own + player
        }
        assertEquals(2f, loudest(behindMs = 400, early = 0), 0.01f)
        assertEquals(1f, loudest(behindMs = 400, early = 400), 0.01f)
    }

    @Test
    fun `the part from the file takes the level the effects give`() {
        val raw = FloatArray(rate) { sin(2 * PI * 440 * it / rate).toFloat() * 0.5f }
        val heard = FloatArray(rate) { raw[it] * 0.4f }
        assertEquals(0.5f, SkipCrossfade.levelRatio(heard, 0, raw, 0, rate, gain = 0.8f), 0.001f)
        assertEquals(1f, SkipCrossfade.levelRatio(FloatArray(rate), 0, raw, 0, rate, gain = 1f), 0f)
    }
}
