package com.sadurni.attacca.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import com.google.common.collect.ImmutableList
import com.sadurni.attacca.settings.DspSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** A blend whose ending track sounds on an output of its own, with effects that follow the level. */
class OwnTrackBlendTest {

    private val rate = 44_100
    private val loud = DspSettings(
        compressorEnabled = true, compressorThresholdDb = -24f, compressorRatio = 3f, compressorAutoMakeup = true,
        bassEnabled = true,
    )

    /** Low and middle notes, louder from [louderAt] on. */
    private fun music(frames: Int, louderAt: Int = Int.MAX_VALUE) = FloatArray(frames * 2) {
        val f = it / 2
        val v = 0.1 * sin(2 * PI * 60 * f / rate) + 0.1 * sin(2 * PI * 900 * f / rate)
        (v * if (f >= louderAt) 2.5 else 1.0).toFloat()
    }

    private fun db(x: FloatArray, from: Int, to: Int): Double {
        var e = 0.0
        for (i in from * 2 until to * 2) e += x[i].toDouble() * x[i]
        return 20 * log10(sqrt(e / ((to - from) * 2)))
    }

    @Test
    fun `the file's end sounds as the player's, however it is read`() {
        val song = music(rate * 6, louderAt = rate * 4)
        val gain = 0.7f
        val player = FileEnd(song, rate * 6, gain, rate, 0f) { loud }
        val whole = FloatArray(rate * 12)
        player.read(whole, 0, rate * 6)
        // From two seconds in, read in the small pieces of the output.
        val end = FileEnd(song.copyOfRange(rate * 4, song.size), rate * 4, gain, rate, 0f) { loud }
        val part = FloatArray(rate * 8)
        var at = 0
        while (at < rate * 4) { end.read(part, at, minOf(441, rate * 4 - at)); at += 441 }
        // Once its effects have come to it, the same all along, the louder part included.
        for (i in rate * 2 until rate * 8) assertEquals(whole[rate * 4 + i], part[i], 0.02f)
        // At a fixed level that part went up by nearly 8 dB; the compressor lets through far less.
        assertTrue(db(part, rate * 3, rate * 4) - db(part, rate, rate * 2) < 4.0)
    }

    @Test
    fun `the new track's fade-in is not undone by a compressor`() {
        fun blended(settings: DspSettings): FloatArray {
            val engine = DspEngine(settings)
            val pipeline = AudioProcessingPipeline(ImmutableList.of<AudioProcessor>(CrossfadeProcessor(engine), CompressorProcessor(engine), LimiterProcessor(engine)))
            pipeline.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT))
            pipeline.flush()
            val length = rate * 2
            engine.skipTail = SkipTail(CrossfadeTail(FloatArray(length * 2), length, 2, rate, 0), 0, 1f, CrossfadeShape.CROSSFADE, frames = length, ownTrack = true)
            engine.streamGeneration++
            pipeline.flush()
            val song = music(rate * 4)
            val input = ByteBuffer.allocateDirect(song.size * 4).order(ByteOrder.nativeOrder())
            song.forEach(input::putFloat)
            input.flip()
            val out = ArrayList<Float>()
            while (input.hasRemaining()) {
                val piece = input.duplicate().order(ByteOrder.nativeOrder())
                piece.limit(minOf(input.limit(), input.position() + 4096))
                while (piece.hasRemaining()) pipeline.queueInput(piece)
                input.position(piece.position())
                val o = pipeline.output
                while (o.hasRemaining()) out.add(o.getFloat())
            }
            assertTrue(engine.lateFade == null)
            return out.toFloatArray()
        }
        for (settings in listOf(DspSettings(), loud.copy(bassEnabled = false))) {
            val out = blended(settings)
            val full = db(out, rate * 3, rate * 7 / 2)
            for (tenth in 2..18 step 4) {
                val f = rate * tenth / 10
                val wanted = 20 * log10(CrossfadeShape.CROSSFADE.inGain((tenth + 0.5) / 20))
                assertTrue("$tenth: ${db(out, f, f + rate / 10) - full} for $wanted", abs(db(out, f, f + rate / 10) - full - wanted) < 0.6)
            }
        }
    }
}
