package com.sadurni.attacca.playback

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.sadurni.attacca.Background
import com.sadurni.attacca.analysis.AheadDecoder
import com.sadurni.attacca.analysis.TailDecoder
import com.sadurni.attacca.dsp.CrossfadePlan
import com.sadurni.attacca.dsp.CrossfadeShape
import com.sadurni.attacca.dsp.CrossfadeTail
import com.sadurni.attacca.dsp.DspEngine
import com.sadurni.attacca.dsp.FileEnd
import com.sadurni.attacca.dsp.PcmConvert
import com.sadurni.attacca.dsp.SkipTail
import com.sadurni.attacca.dsp.TransitionLog
import com.sadurni.attacca.dsp.dbToLinear
import com.sadurni.attacca.library.MediaItems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Crossfade on a skip by hand: the next seconds of the playing track, from where it is heard, are
 * left in [DspEngine.skipTail] right before the skip, so the crossfade stage blends them into the
 * track skipped to. While a track plays they are kept decoded a little ahead ([AheadDecoder]), so a
 * skip finds them at once; decoding them only when asked took a second or more on some files and
 * phones, longer than a skip can wait. That stays as the fallback.
 */
@OptIn(UnstableApi::class)
class SkipCrossfade(
    private val context: android.content.Context,
    private val player: ExoPlayer,
    private val engine: DspEngine,
    private val scope: CoroutineScope,
    /** Length of the blend; 0 = off. */
    val lengthMs: () -> Int,
) {
    private var ahead: AheadDecoder? = null
    private var aheadPeriod: Any? = null

    /** A blend planned for the end of the playing track (a joint decided while it plays), ms; 0: none. Kept decoded ahead too. */
    @Volatile var plannedMs = 0

    /** The next blend, its length and its curves, instead of a skip's (that planned joint, when it comes). Main thread. */
    var nextBlend: CrossfadePlan? = null

    /** How long the own track last took to be heard on each output, ms. Main thread. */
    private val startMs = HashMap<String, Long>()

    /** How long before a planned joint to ask for it, ms: what its own track takes to be heard on the output in use. */
    fun earlyMs(): Long {
        val output = TailTrack.outputNow(context)
        return startMs[output] ?: if (output.startsWith("bluetooth")) BLUETOOTH_START_MS else START_MS
    }

    /** How long the next blend lasts: the planned one's, else a skip's. */
    fun wantedMs(): Int = nextBlend?.lengthMs ?: lengthMs()

    init {
        scope.launch {
            while (isActive) {
                delay(TICK_MS)
                runCatching { keepAhead() }.onFailure { Log.w(TAG, "decoding ahead failed", it) }
            }
        }
    }

    private class OwnTail(val period: Any?, val lengthMs: Int, val shape: CrossfadeShape, val gain: Float, val headroomDb: Float, val decoder: AheadDecoder?, val what: String)

    /** A skip blend to play on its own track when the skip happens. Main thread. */
    private var ownTail: OwnTail? = null

    /**
     * Plays on, on a track of its own, what this track still had waiting in the output (effects
     * and all), continued from what was decoded ahead when the blend is longer, fading out along
     * the blend; it starts with a [crossMs] fade-in, lined up with the music the player will be
     * playing when it sounds (the track tells exactly when that is: [TailTrack.playAligned]).
     * [onSounds] gets, on the main thread, in how many milliseconds the player should fade over to
     * it (so that the fade is heard when it sounds; [level] is the player's volume under its fades), or null when it does not play: the blend is then made inside the
     * player from what was decoded ahead, for a skip [dipMs] later (or, without it, none). False
     * (and no call) when there is no such blend. Main thread.
     */
    fun startOwnTail(crossMs: Int, dipMs: Int, level: Float, onSounds: (Long?) -> Unit): Boolean {
        val own = ownTail ?: return false
        ownTail = null
        if (engine.heard?.period != own.period) return false
        val ch = engine.tap.channels
        val rate = engine.tap.sampleRate
        if (rate <= 0) return false
        var fromFile = false
        var fileGain = 1f
        return TailTrack.playAligned(ch, rate, frames = (own.lengthMs.toLong() * rate / 1000).toInt(), gainAt = { f, total, wanted -> level * blendGain(own.shape, f, total, wanted, rate, crossMs) }, make = { fromNanos -> tailFrom(own, fromNanos, ch, rate, { fromFile = true }, { fileGain = it }) }) { atNanos, afterUs, behindUs, output, why ->
            if (atNanos == null) {
                val inside = insideBlend(own, dipMs)
                engine.skipTail = inside
                Log.d(TAG, "skip blend on its own track: not played ($why)")
                com.sadurni.attacca.dsp.TransitionLog.note("  its own track did not play: $why, after ${afterUs / 1000} ms (on ${output ?: "?"}); ${if (inside != null) "blended inside the player instead" else "a short dip instead"}")
                onSounds(null)
                return@playAligned
            }
            Log.d(TAG, "skip blend on its own track: heard ${afterUs / 1000} ms after starting on $output, the file's part off by ${20 * kotlin.math.log10(fileGain)} dB")
            TransitionLog.note("  its own track lined up, heard ${afterUs / 1000} ms after starting (on ${output ?: "?"}, ${behindUs / 1000} ms behind)${if (fromFile) ", its start from the file" else ""}, ${TransitionLog.shapeName(own.shape)}, the file's part, with the effects, off by ${"%+.1f".format(java.util.Locale.ROOT, 20 * kotlin.math.log10(fileGain))} dB")
            if (output != null) startMs[output] = afterUs / 1000
            // The player's volume changes where the sound is mixed, heard only [behindUs] later (some
            // tenths of a second over Bluetooth): it fades that much before, or both would be heard
            // together meanwhile, twice as loud.
            onSounds(maxOf(0L, (atNanos - System.nanoTime() - behindUs * 1000) / 1_000_000 - OUTPUT_LATENCY_MS))
        }
    }

    /**
     * The own track could not play: the blend from what was decoded ahead, made inside the player
     * for a skip [dipMs] from now; null without it (or the track gone on meanwhile).
     */
    private fun insideBlend(own: OwnTail, dipMs: Int): SkipTail? {
        val decoder = own.decoder ?: return null
        if (currentPeriod() != own.period) return null
        val heard = engine.heard?.takeIf { it.period == own.period } ?: return null
        val tail = decoder.tail(heard.fileUsAt(System.nanoTime()) + dipMs * 1000L, own.lengthMs * 1000L) ?: return null
        val wanted = (own.lengthMs.toLong() * tail.sampleRate / 1000).toInt()
        val frames = minOf(tail.frames - tail.clipEndFrame, wanted)
        if (frames <= tail.sampleRate / 10) return null
        return SkipTail(tail, tail.clipEndFrame, own.gain, own.shape, frames = frames, what = own.what)
    }

    /**
     * The music heard from [fromNanos] on (System.nanoTime), as long as the blend and the longest
     * the own track may take to start, without the blend's gains ([blendGain]); or null. On the
     * tail track's thread (the tap and the decoder may be read from any).
     */
    private fun tailFrom(own: OwnTail, fromNanos: Long, ch: Int, rate: Int, onFromFile: () -> Unit, onMatched: (Float) -> Unit): TailTrack.Audio? {
        val heard = engine.heard?.takeIf { it.period == own.period } ?: return null
        // The music the player will be playing when the track sounds; when the output has not got
        // that far yet (its buffer shorter than the track's start takes), all of it from the file.
        val piece = engine.tap.since(heard.rendererUsAt(fromNanos))?.takeIf { it.channels == ch && it.sampleRate == rate }
        if (piece == null) onFromFile()
        val wanted = ((own.lengthMs + TailTrack.MAX_START_MS) * rate / 1000).toInt()
        val out = FloatArray(wanted * ch)
        var total = minOf(piece?.frames ?: 0, wanted)
        if (piece != null) System.arraycopy(piece.samples, 0, out, 0, total * ch)
        var ready: (Int) -> Unit = {}
        val end = if (total < wanted) fileEnd(own, heard.fileUsAt(fromNanos), wanted, ch, rate) else null
        if (end != null && end.frames > total) {
            // The rest from the decoded file, with the same gain and effects: they run from the
            // start of the part above, so they come to the joint as the player's did.
            val same = FloatArray(total * 2)
            end.read(same, 0, total)
            // What little may still differ.
            val n = minOf(total, rate * MATCH_MS / 1000)
            val matched = if (n < rate / 10) 1f else levelRatio(out, (total - n) * 2, same, (total - n) * 2, n * 2, 1f)
            onMatched(matched)
            val join = minOf(JOIN_FRAMES, total)
            for (f in 0 until join) {
                val w = f.toFloat() / join
                for (c in 0 until 2) {
                    val at = (total - join + f) * 2 + c
                    out[at] = out[at] * (1 - w) + same[at] * matched * w
                }
            }
            var made = total
            total = minOf(end.frames, wanted)
            ready = { upTo ->
                val to = minOf(upTo, total)
                if (to > made) {
                    end.read(out, made, to - made)
                    for (at in made * 2 until to * 2) out[at] *= matched
                    made = to
                }
            }
        }
        if (total <= rate / 10) return null
        return TailTrack.Audio(out, total, ready)
    }

    /** The playing file from [fileUs] on, as the player would sound it in the output's format; null when not decoded. */
    private fun fileEnd(own: OwnTail, fileUs: Long, frames: Int, ch: Int, rate: Int): FileEnd? {
        if (ch != 2) return null
        val raw = own.decoder?.tail(fileUs, frames * 1_000_000L / rate) ?: return null
        val from = raw.clipEndFrame * raw.channels
        val samples = raw.samples.copyOfRange(from, raw.frames * raw.channels)
        val n = raw.frames - raw.clipEndFrame
        val out = if (raw.channels == ch && raw.sampleRate == rate) samples else PcmConvert.convert(samples, n, raw.channels, raw.sampleRate, ch, rate)
        return FileEnd(out, out.size / ch, own.gain, rate, own.headroomDb) { engine.settings }
    }

    /** The blend's gain at frame [f] of [total] (of the [wanted] it would last): faded in over [crossMs], out along the blend, to silence at the very end. */
    private fun blendGain(shape: CrossfadeShape, f: Int, total: Int, wanted: Int, rate: Int, crossMs: Int): Float {
        val rampIn = rate * crossMs / 1000
        val rampOut = maxOf(1, rate / 100)
        var g = shape.outGain(f.toDouble() / wanted).toFloat()
        if (f < rampIn) g *= f.toFloat() / rampIn
        val left = total - f
        if (left < rampOut) g *= left.toFloat() / rampOut
        return g
    }

    /** The file instant heard now, µs; the player's own position is only updated now and then. */
    private fun heardFileUs(period: Any?, clipStartMs: Long): Long {
        val heard = engine.heard
        return if (heard != null && heard.period == period) heard.fileUsAt(System.nanoTime())
        else (clipStartMs + player.currentPosition) * 1000
    }

    /** Keeps the next seconds of the playing track decoded, from where it is heard. Main thread. */
    private suspend fun keepAhead() {
        val item = player.currentMediaItem
        val length = maxOf(lengthMs(), plannedMs)
        if (item == null || length <= 0 || item.mediaId.contains("://")) {
            closeAhead()
            return
        }
        if (!player.isPlaying) return
        val period = currentPeriod()
        val heardUs = heardFileUs(period, MediaItems.clipStartMs(item) ?: 0L)
        var decoder = ahead
        if (decoder == null || aheadPeriod != period || decoder.file.path != item.mediaId || !decoder.covers(heardUs, RESTART_SLACK_US)) {
            closeAhead()
            val fresh = AheadDecoder(File(item.mediaId))
            ahead = fresh
            aheadPeriod = period
            if (!withContext(Background.ahead) { fresh.start(heardUs) }) {
                // Not decodable here: leave it (the fallback decodes on demand); try again on the next track.
                return
            }
            decoder = fresh
        }
        val until = heardUs + (length + MARGIN_MS + AHEAD_MS) * 1000L
        withContext(Background.ahead) {
            decoder.decodeUntil(until) { ahead !== decoder }
            decoder.dropBefore(heardUs - KEEP_BEHIND_US)
        }
    }

    private fun closeAhead() {
        val old = ahead ?: return
        ahead = null
        aheadPeriod = null
        // On its own thread, after any decoding it is doing (which stops, as it is no longer the one).
        scope.launch(Background.ahead) { old.release() }
    }
    /**
     * Prepares the blend for a skip that happens [dipMs] after [onReady] is called. [onReady]
     * gets whether there is a blend; it is always called, on the main thread, unless [cancelled].
     */
    fun prepare(dipMs: Int, cancelled: () -> Boolean, onReady: (Boolean) -> Unit) {
        val item = player.currentMediaItem
        val planned = nextBlend
        nextBlend = null
        val length = planned?.lengthMs ?: lengthMs()
        // A planned joint keeps the curves planned for it: a skip's bring the next track up quickly,
        // and over an end that is still loud the two together were heard as a rise.
        val shape = planned?.shape ?: CrossfadeShape.SKIP
        val what = if (planned != null) "planned joint" else "skip by hand"
        if (item == null || length <= 0 || item.mediaId.contains("://")) {
            onReady(false)
            return
        }
        val file = File(item.mediaId)
        val clipStart = MediaItems.clipStartMs(item) ?: 0L
        val period = currentPeriod()
        // The file instant heard now; the player's own position is only updated now and then.
        fun heardFileMs(): Long {
            val heard = engine.heard
            return if (heard != null && heard.period == period) heard.fileUsAt(System.nanoTime()) / 1000
            else clipStart + player.currentPosition
        }
        val fileMsAtRequest = heardFileMs()
        Log.d(TAG, "skip asked at ${fileMsAtRequest} ms of the file (player says ${clipStart + player.currentPosition} ms)")
        val index = player.currentMediaItemIndex
        val gain = dbToLinear(engine.currentGainDb())
        val started = System.nanoTime()
        // What is still waiting in the output, as it would sound, plays on on its own track (see
        // startOwnTail); the track skipped to only fades in. The player restarts its output on a
        // skip, so blending inside it left a pause in the middle of the blend.
        val heard = engine.heard
        val tapRate = engine.tap.sampleRate
        if (heard != null && heard.period == period && heard.speed == 1f && tapRate > 0) {
            val frames = (length.toLong() * tapRate / 1000).toInt()
            val silent = CrossfadeTail(FloatArray(frames * engine.tap.channels), frames, engine.tap.channels, tapRate, 0)
            ownTail = OwnTail(period, length, shape, gain, engine.currentHeadroomDb(), ahead?.takeIf { aheadPeriod == period }, what)
            engine.skipTail = SkipTail(silent, 0, 1f, shape, frames = frames, what = "$what (on its own track)", ownTrack = true)
            Log.d(TAG, "skip blend on its own track prepared")
            onReady(true)
            return
        }
        // Already decoded ahead: the blend is ready now.
        val decoder = ahead
        if (decoder != null && aheadPeriod == period) {
            val tail = decoder.tail((fileMsAtRequest + dipMs) * 1000, length * 1000L)
            if (tail != null) {
                val wanted = (length.toLong() * tail.sampleRate / 1000).toInt()
                val frames = minOf(tail.frames - tail.clipEndFrame, wanted)
                if (frames >= wanted * 9 / 10 || (decoder.finished && frames > tail.sampleRate / 10)) {
                    engine.skipTail = SkipTail(tail, tail.clipEndFrame, gain, shape, frames = frames, what = what)
                    Log.d(TAG, "skip tail decoded ahead, ${frames * 1000L / tail.sampleRate} ms")
                    onReady(true)
                    return
                }
            }
            Log.d(TAG, "skip tail not decoded ahead yet (decoded up to ${decoder.endUs / 1000} ms)")
        }
        scope.launch {
            val tail = withTimeoutOrNull(MAX_WAIT_MS) {
                withContext(Background.urgent) {
                    val t0 = System.nanoTime()
                    TailDecoder.decode(file, fileMsAtRequest * 1000, (length + MARGIN_MS) * 1000L, leadUs = SKIP_LEAD_US).also {
                        Log.d(TAG, "skip tail decoded in ${(System.nanoTime() - t0) / 1_000_000} ms")
                    }
                }
            }
            if (cancelled()) return@launch
            if (tail == null || player.currentMediaItemIndex != index || !player.isPlaying) {
                Log.d(TAG, "no skip blend: tail ${if (tail == null) "missing" else "ok"} after ${(System.nanoTime() - started) / 1_000_000} ms, same track ${player.currentMediaItemIndex == index}, playing ${player.isPlaying}")
                onReady(false)
                return@launch
            }
            // Heard meanwhile, plus the dip before the skip: the blend starts there.
            val elapsedMs = heardFileMs() - fileMsAtRequest + dipMs
            val startFrame = tail.clipEndFrame + (elapsedMs * tail.sampleRate / 1000).toInt()
            val frames = minOf(tail.frames - startFrame, (length.toLong() * tail.sampleRate / 1000).toInt())
            if (frames <= tail.sampleRate / 10) {
                Log.d(TAG, "no skip blend: $frames frames left (tail ${tail.frames}, from $startFrame)")
                onReady(false)
                return@launch
            }
            engine.skipTail = SkipTail(tail, startFrame, gain, shape, frames = frames, what = what)
            Log.d(TAG, "skip tail ready in ${(System.nanoTime() - started) / 1_000_000} ms, ${frames * 1000L / tail.sampleRate} ms from $elapsedMs ms on")
            onReady(true)
        }
    }

    private fun currentPeriod(): Any? {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return null
        val window = timeline.getWindow(player.currentMediaItemIndex, androidx.media3.common.Timeline.Window())
        return timeline.getUidOfPeriod(window.firstPeriodIndex)
    }

    internal companion object {
        /** The level of [n] samples of [a] over that of [b] times [gain]; 1 when either is all but silent. */
        fun levelRatio(a: FloatArray, aFrom: Int, b: FloatArray, bFrom: Int, n: Int, gain: Float): Float {
            var ea = 0.0
            var eb = 0.0
            for (i in 0 until n) {
                ea += a[aFrom + i].toDouble() * a[aFrom + i]
                val v = b[bFrom + i].toDouble() * gain
                eb += v * v
            }
            if (ea < n * 1e-8 || eb < n * 1e-8) return 1f
            return kotlin.math.sqrt(ea / eb).toFloat().coerceIn(0.25f, 4f)
        }

        /** What the own track takes to be heard, before it is known for an output, ms. */
        const val START_MS = 450L
        const val BLUETOOTH_START_MS = 1_200L

        /** How much of the two parts is compared to give them the same level, ms. */
        const val MATCH_MS = 1_000

        const val TAG = "Crossfade"
        const val MAX_WAIT_MS = 700L
        const val TICK_MS = 500L

        /** About how long a volume change of the player takes to be heard, ms. */
        const val OUTPUT_LATENCY_MS = 20L

        /** Where the output's audio and the decoded file's are joined: a short crossfade. */
        const val JOIN_FRAMES = 882


        /** Decoded beyond the blend's length, so the next ticks find it already there. */
        const val AHEAD_MS = 2_000

        /** Kept before the heard instant (a skip asked a moment ago). */
        const val KEEP_BEHIND_US = 500_000L

        /** How far the heard instant may be past the decoded part before decoding starts again there (a seek). */
        const val RESTART_SLACK_US = 1_500_000L
        const val MARGIN_MS = 1_200

        /** Decoded before the skip point only to let the decoder settle (nothing is matched there). */
        const val SKIP_LEAD_US = 300_000L
    }
}
