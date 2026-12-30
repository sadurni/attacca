package com.sadurni.attacca.dsp

import com.sadurni.attacca.settings.DspSettings

/**
 * The end of a track decoded from its file ([raw], interleaved stereo), given the same sound as
 * the player's: its [gain], then every effect in the same order ([EffectsChain]). Read bit by bit
 * ([read]), so a long end costs nothing before it starts. Without the effects, where it took over
 * from what the output still held it was heard as a change of level: a compressor no longer held
 * the loud parts, and a bass boost was gone.
 */
class FileEnd(
    private val raw: FloatArray,
    /** Frames there are. */
    val frames: Int,
    private val gain: Float,
    sampleRate: Int,
    headroomDb: Float,
    private val settings: () -> DspSettings,
) {
    private val chain = EffectsChain(sampleRate).also { it.headroomDb = headroomDb }
    private val block = FloatArray(BLOCK * 2)
    private var pos = 0

    init {
        // What the limiter holds back comes out first: silence from before the start.
        var left = chain.latencyFrames
        while (left > 0) {
            val n = minOf(left, BLOCK)
            next(n)
            left -= n
        }
    }

    /** The next [n] frames into [out], from its frame [at] on. */
    fun read(out: FloatArray, at: Int, n: Int) {
        var done = 0
        while (done < n) {
            val k = minOf(BLOCK, n - done)
            next(k)
            System.arraycopy(block, 0, out, (at + done) * 2, k * 2)
            done += k
        }
    }

    private fun next(n: Int) {
        for (i in 0 until n * 2) {
            val from = pos * 2 + i
            block[i] = if (from < frames * 2) raw[from] * gain else 0f
        }
        pos += n
        // The preamp is in the gain already.
        chain.process(block, n, settings().copy(preampEnabled = false))
    }

    private companion object {
        const val BLOCK = 256
    }
}

/**
 * The fade-in of a track whose blend has the track before on an output of its own: given at the
 * very end of the chain. Before the effects, a compressor took the quiet start for a quiet
 * passage and brought it up, over a track before that was still at its level.
 */
class LateFade(private val shape: CrossfadeShape, private val seconds: Double) {
    private var done = 0.0

    /** Fades [frames] of [buffer] on; true once the fade is over. */
    fun process(buffer: FloatArray, frames: Int, channels: Int, sampleRate: Int): Boolean {
        val from = shape.inGain(done / seconds).toFloat()
        val each = 1.0 / sampleRate
        var f = 0
        var g = from
        while (f < frames && done < seconds) {
            val n = minOf(BLOCK, frames - f)
            val to = shape.inGain((done + n * each) / seconds).toFloat()
            val step = (to - g) / n
            for (k in 0 until n) {
                for (c in 0 until channels) buffer[(f + k) * channels + c] *= g
                g += step
            }
            f += n
            done += n * each
        }
        return done >= seconds
    }

    private companion object {
        const val BLOCK = 32
    }
}
