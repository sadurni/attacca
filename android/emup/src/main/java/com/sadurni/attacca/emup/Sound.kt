package com.sadurni.attacca.emup

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Attacca'em'up's sounds, made here at the start (no recordings): shots, an empty click, reloading,
 * hits, monsters groaning and falling, the boss's roar, being hurt, a first-aid kit, glass breaking, a
 * crate smashed, a prize; in the World, the other weapons' shots. Mixed into one
 * stream over Attacca's music (the game never asks for the sound to itself, so the music goes on).
 */
object Sound {
    const val SHOT = 0; const val EMPTY = 1; const val RELOAD = 2; const val HIT = 3; const val KILL = 4
    const val GROAN1 = 5; const val GROAN2 = 6; const val GROAN3 = 7; const val ROAR = 8; const val HURT = 9; const val KIT = 10; const val BELL = 11
    const val GLASS = 12; const val SMASH = 13; const val COIN = 14
    /** The other weapons' shots, in the World: a laser, a torpedo, a bow's string, a snowball thrown. */
    const val LASER = 15; const val TORPEDO = 16; const val TWANG = 17; const val THROW = 18
    private const val COUNT = 19
    private const val RATE = 32000
    private const val PI2 = (2 * Math.PI).toFloat()

    private val pcm = arrayOfNulls<FloatArray>(COUNT)
    private var seed = 12345

    private class Voice { var s: FloatArray? = null; var at = 0; var l = 0f; var r = 0f }
    private val voices = Array(10) { Voice() }
    @Volatile private var running = false
    private var thread: Thread? = null

    private fun noise(): Float { seed = seed * 1664525 + 1013904223; return ((seed ushr 9) and 0x7FFF) / 16384f - 1f }
    private fun saw(p: Float) = 2 * (p - floor(p)) - 1

    private fun make(id: Int, seconds: Float, f: (Int, Float) -> Float) {
        val n = (RATE * seconds).toInt()
        pcm[id] = FloatArray(n) { i -> f(i, i.toFloat() / RATE).coerceIn(-1f, 1f) * 0.92f }
    }

    /** A resonance of the throat (a two-pole band-pass at f Hz, bw Hz wide). */
    private class Reso {
        var a1 = 0f; var a2 = 0f; var g = 0f; var y1 = 0f; var y2 = 0f
        fun set(f: Float, bw: Float) {
            val rr = exp(-Math.PI.toFloat() * bw / RATE); val th = PI2 * f / RATE
            a1 = 2 * rr * cos(th); a2 = -rr * rr; g = 1 - rr
        }
        fun run(x: Float): Float { val y = g * x + a1 * y1 + a2 * y2; y2 = y1; y1 = y; return y }
    }

    /** A groan: a voice from deep in a rotten throat. Pulses of breath (a little uneven, rattling),
     *  shaped by the mouth from "oo" opening to "aa" and closing again, with air hissing through. */
    private fun groan(id: Int, pitch: Float, seconds: Float, rough: Float) {
        var ph = 0f; var jit = 0f; var prev = 0f
        val f1 = Reso(); val f2 = Reso(); val f3 = Reso()
        make(id, seconds) { i, t ->
            val k = t / seconds
            var env = min(t / 0.18f, 1f) * min((seconds - t) / 0.35f, 1f)
            env *= 0.75f + 0.25f * sin(k * Math.PI.toFloat())
            // The pitch: sagging, wavering, now and then catching.
            if (i % 160 == 0) jit = noise() * 0.06f * (0.5f + rough)
            val f0 = pitch * (1.08f - 0.22f * k) * (1 + 0.05f * sin(t * PI2 * 4.7f) + jit)
            ph += f0 / RATE
            if (ph >= 1) ph -= 1
            // A breath pulse: quick to open, quicker to shut.
            val pulse = if (ph < 0.4f) sin(ph / 0.4f * Math.PI.toFloat() * 0.5f) else if (ph < 0.55f) cos((ph - 0.4f) / 0.15f * Math.PI.toFloat() * 0.5f) else 0f
            var src = (pulse - prev) * 8
            prev = pulse
            // The rattle: the voice breaking up some 30 times a second.
            val rattle = 1 - rough * 0.7f * (0.5f + 0.5f * sin(t * PI2 * (27 + 6 * sin(t * 3))))
            src = src * rattle + noise() * (0.08f + 0.25f * rough) * (0.4f + pulse)
            // The mouth: oo, opening to aa, back to oh.
            val open = sin(min(1f, k * 1.4f) * Math.PI.toFloat()) * 0.9f + 0.1f
            f1.set(300 + 420 * open, 90f); f2.set(750 + 450 * open, 130f); f3.set(2400f, 220f)
            val v = f1.run(src) * 1.0f + f2.run(src) * 0.55f + f3.run(src) * 0.18f
            v * env * 2.2f
        }
    }

    private fun click(id: Int, seconds: Float, at2: Float) = make(id, seconds) { _, t ->
        var v = noise() * exp(-t * 300) * 0.8f + sin(t * PI2 * 2400) * exp(-t * 120) * 0.3f
        if (at2 > 0 && t >= at2) { val u = t - at2; v += noise() * exp(-u * 250) * 0.7f + sin(u * PI2 * 1700) * exp(-u * 30) * 0.35f }
        v
    }

    fun init() {
        if (pcm[SHOT] != null) return
        run { var low = 0f; var ph = 0f
            make(SHOT, 0.32f) { _, t -> low += (noise() - low) * 0.35f; ph += (90 - 40 * t) / RATE
                low * exp(-t * 22) * 1.3f + sin(ph * PI2) * exp(-t * 14) * 0.9f + noise() * exp(-t * 90) * 0.5f } }
        click(EMPTY, 0.05f, 0f)
        click(RELOAD, 0.3f, 0.14f)
        run { var low = 0f
            make(HIT, 0.16f) { _, t -> low += (noise() - low) * 0.2f
                sin(t * PI2 * (140 - 300 * t)) * exp(-t * 30) * 0.8f + low * exp(-t * 25) * 1.2f } }
        run { var low = 0f; var ph = 0f
            make(KILL, 0.55f) { _, t -> low += (noise() - low) * 0.12f; ph += (260 * exp(-t * 4) + 60) / RATE
                saw(ph) * exp(-t * 6) * 0.45f + low * exp(-t * 9) * 1.4f } }
        groan(GROAN1, 95f, 0.9f, 0.25f)
        groan(GROAN2, 130f, 0.7f, 0.35f)
        groan(GROAN3, 75f, 1.1f, 0.2f)
        groan(ROAR, 52f, 1.8f, 0.6f)
        run { var low = 0f
            make(HURT, 0.4f) { _, t -> low += (noise() - low) * 0.25f
                low * exp(-t * 10) * 1.2f + sin(t * PI2 * (220 - 200 * t)) * exp(-t * 7) * 0.6f } }
        val notes = floatArrayOf(660f, 880f, 1320f)
        make(KIT, 0.5f) { _, t -> var v = 0f; for (k in 0..2) { val u = t - k * 0.09f; if (u > 0) v += sin(u * PI2 * notes[k]) * exp(-u * 9) * 0.35f }; v }
        make(BELL, 1.2f) { _, t -> (sin(t * PI2 * 110) + 0.5f * sin(t * PI2 * 277) + 0.3f * sin(t * PI2 * 413)) * exp(-t * 3) * 0.45f }
        // Glass breaking: a crack, then bright bits tinkling down.
        run { var hi = 0f
            make(GLASS, 0.9f) { _, t -> val n = noise(); hi += (n - hi) * 0.9f
                var v = (n - hi) * exp(-t * 30) * 1.1f
                for (k in 0 until 7) { val u = t - (0.03f + k * 0.09f + (k % 3) * 0.02f); if (u > 0) v += sin(u * PI2 * (2600 + k * 530)) * exp(-u * 45) * 0.25f }
                v } }
        // A crate smashed: a woody crack and its splinters.
        run { var low = 0f
            make(SMASH, 0.45f) { _, t -> low += (noise() - low) * 0.3f
                var v = low * exp(-t * 14) * 1.3f + sin(t * PI2 * (420 - 500 * t)) * exp(-t * 25) * 0.5f
                if (t > 0.08f) v += noise() * exp(-(t - 0.08f) * 40) * 0.4f
                v } }
        // A prize: two bright notes.
        make(COIN, 0.35f) { _, t -> (if (sin(t * PI2 * (if (t < 0.07f) 988f else 1319f)) > 0) 0.3f else -0.3f) * exp(-t * 8) }
        // A laser: a bright tone falling fast, a little buzz.
        run { var ph = 0f
            make(LASER, 0.28f) { _, t -> ph += (1800 * exp(-t * 9) + 220) / RATE
                (sin(ph * PI2) * 0.6f + saw(ph * 0.5f) * 0.25f) * exp(-t * 11) } }
        // A torpedo: a low thump and a bubbling hiss going away.
        run { var low = 0f; var ph = 0f
            make(TORPEDO, 0.7f) { _, t -> low += (noise() - low) * 0.08f; ph += (70 - 30 * t) / RATE
                sin(ph * PI2) * exp(-t * 10) * 1.1f + low * 2.5f * exp(-t * 3) + sin(t * PI2 * (300 + 200 * sin(t * 60))) * 0.15f * exp(-t * 4) } }
        // A bow's string: a short twang.
        make(TWANG, 0.3f) { _, t -> val f = 160 + 40 * exp(-t * 30)
            (saw(t * f) * 0.5f + sin(t * PI2 * f * 2) * 0.3f) * exp(-t * 16) + noise() * exp(-t * 120) * 0.4f }
        // A snowball thrown: a soft whoosh.
        run { var low = 0f
            make(THROW, 0.25f) { _, t -> low += (noise() - low) * (0.05f + 0.3f * t); low * 2.2f * sin(t / 0.25f * Math.PI.toFloat()) } }
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread({ mix() }, "emup-sound").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    private fun mix() {
        val frames = 512
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(min, frames * 4 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        val out = ShortArray(frames * 2)
        while (running) {
            java.util.Arrays.fill(out, 0)
            synchronized(voices) {
                for (v in voices) {
                    val s = v.s ?: continue
                    var i = 0
                    while (i < frames && v.at < s.size) {
                        val x = s[v.at++]
                        out[i * 2] = (out[i * 2] + (x * v.l * 30000).toInt()).coerceIn(-32767, 32767).toShort()
                        out[i * 2 + 1] = (out[i * 2 + 1] + (x * v.r * 30000).toInt()).coerceIn(-32767, 32767).toShort()
                        i++
                    }
                    if (v.at >= s.size) v.s = null
                }
            }
            track.write(out, 0, out.size)
        }
        track.stop()
        track.release()
    }

    /** [pan] 0 left … 1 right, [volume] 0 … 1. */
    fun play(id: Int, pan0: Float, volume0: Float) {
        val s = pcm.getOrNull(id) ?: return
        val pan = pan0.coerceIn(0f, 1f); val volume = volume0.coerceIn(0f, 1f) * 0.8f
        synchronized(voices) {
            val v = voices.firstOrNull { it.s == null } ?: voices.minByOrNull { (it.s?.size ?: 0) - it.at } ?: return
            v.s = s; v.at = 0
            v.l = volume * min(1f, 2 * (1 - pan)); v.r = volume * min(1f, 2 * pan)
        }
    }
}
