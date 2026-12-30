package com.sadurni.attacca.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Plays a piece of audio on its own output track, apart from the player: the end of the track
 * being skipped, which goes on sounding while the player, which restarts its own output on every
 * skip, gets the next track going. It starts exactly where the player is heard ([playAligned]).
 */
object TailTrack {

    private const val TAG = "Crossfade"
    private val handler = Handler(Looper.getMainLooper())

    /** A piece of interleaved float audio for [playAligned]; [ready] is asked for the frames up to one before they are read. */
    class Audio(val samples: FloatArray, val frames: Int, val ready: (upTo: Int) -> Unit = {})

    /**
     * Plays a piece of audio that must line up with what is being heard, on a track of its own.
     * [make] is asked first, on the track's own thread, for the audio heard from an instant
     * (System.nanoTime) on, long enough to cover [frames] after the longest wait for the track
     * ([MAX_START_MS]). The track starts with silence; once its own timestamps say when a frame
     * written now will be heard (over Bluetooth that changes from one start to the next by tens of
     * milliseconds, too much to guess), the audio is written from that very instant on, [frames]
     * of it with [gainAt] (frame, frames played, frames wanted). [onSounds] then gets,
     * on the main thread, that instant, how long after the call it is (µs), how long the output
     * takes from mixing a sound to its being heard (µs; long over Bluetooth) and the output it went
     * to; or null when the track could not start, could not tell, or [make] gave nothing (nothing
     * plays then), with why. False when no track could be made.
     */
    fun playAligned(
        channels: Int,
        sampleRate: Int,
        frames: Int,
        gainAt: (f: Int, total: Int, wanted: Int) -> Float,
        make: (fromNanos: Long) -> Audio?,
        onSounds: (atNanos: Long?, afterUs: Long, behindUs: Long, output: String?, why: String?) -> Unit,
    ): Boolean {
        val mask = when (channels) {
            1 -> AudioFormat.CHANNEL_OUT_MONO
            2 -> AudioFormat.CHANNEL_OUT_STEREO
            else -> return false
        }
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(sampleRate)
            .setChannelMask(mask)
            .build()
        val min = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_FLOAT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(min, sampleRate * channels * 4 * BUFFER_MS / 1000))
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "no track for the skip tail", e)
            return false
        }
        val asked = System.nanoTime()
        Thread({
            var told = false
            var why = "it could not play"
            val ok = try {
                feed(track, channels, sampleRate, asked, frames, gainAt, make, { why = it }) { atNanos, behindUs ->
                    told = true
                    val output = outputOf(track.routedDevice)
                    handler.post { onSounds(atNanos, (atNanos - asked) / 1000, behindUs, output, null) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "the skip tail could not play", e)
                why = "it could not play ($e)"
                false
            }
            if (!ok) {
                runCatching { track.pause(); track.flush() }
                track.release()
            }
            if (!told) {
                val output = runCatching { outputOf(track.routedDevice) }.getOrNull()
                handler.post { onSounds(null, (System.nanoTime() - asked) / 1000, 0L, output, why) }
            }
        }, "skip tail").apply { priority = Thread.MAX_PRIORITY }.start()
        return true
    }

    /**
     * Runs on the tail's thread: silence until the track's timing is known, then [make]'s audio
     * from a frame a little ahead, written right after the silence; [starts] is told when that
     * frame will be heard and how far behind the mixing that is (µs), before the audio is written. False when it could not; when true, the
     * track is released once the audio has played.
     */
    private fun feed(track: AudioTrack, channels: Int, rate: Int, asked: Long, wanted: Int, gainAt: (Int, Int, Int) -> Float, make: (Long) -> Audio?, failed: (String) -> Unit, starts: (Long, Long) -> Unit): Boolean {
        // What will be heard, made before the track starts (no hurry then).
        val fromNanos = System.nanoTime()
        val audio = runCatching { make(fromNanos) }.getOrNull() ?: return false.also { failed("nothing kept to play") }
        val chunk = rate * CHUNK_MS / 1000
        val silence = FloatArray(chunk * channels)
        var written = 0L
        fun writeSilence(frames: Int): Boolean {
            var left = frames
            while (left > 0) {
                val n = minOf(left, chunk)
                val w = track.write(silence, 0, n * channels, AudioTrack.WRITE_BLOCKING)
                if (w <= 0) return false.also { failed("its output refused the audio ($w)") }
                written += w / channels
                left -= w / channels
            }
            return true
        }
        if (!writeSilence(chunk * 2)) return false
        track.play()
        // Until a timestamp has a frame actually played (Bluetooth starts late), then a little
        // longer so it has settled.
        val ts = android.media.AudioTimestamp()
        var firstSeen = 0L
        val behind = ArrayList<Long>()
        while (true) {
            if (System.nanoTime() - asked > MAX_WAIT_NS) return false.also { failed("its output did not tell its timing in ${MAX_WAIT_NS / 1_000_000} ms") }
            if (!writeSilence(chunk)) return false
            if (track.getTimestamp(ts) && ts.framePosition > 0) {
                behind += behindUs(track.playbackHeadPosition.toLong() and 0xFFFFFFFFL, ts.framePosition, ts.nanoTime, System.nanoTime(), rate)
                if (firstSeen == 0L) firstSeen = System.nanoTime()
                else if (System.nanoTime() - firstSeen > SETTLE_NS) break
            }
        }
        // The frame the audio starts on: a little ahead of what is written, so it is made meanwhile
        // (what the track holds keeps it sounding).
        val startFrame = written + rate * LEAD_MS / 1000
        val atNanos = ts.nanoTime + (startFrame - ts.framePosition) * 1_000_000_000L / rate
        // What was made, from that instant on.
        val offset = ((atNanos - fromNanos) * rate / 1_000_000_000L).toInt()
        val total = minOf(wanted, audio.frames - offset)
        if (offset < 0 || total <= rate / 10) return false.also { failed("it took too long to start (${(atNanos - fromNanos) / 1_000_000} ms)") }
        // Silence up to that frame exactly.
        if (!writeSilence((startFrame - written).toInt())) return false
        starts(atNanos, behind.sorted()[behind.size / 2])
        val out = FloatArray(chunk * channels)
        var f = 0
        while (f < total) {
            val n = minOf(chunk, total - f)
            audio.ready(offset + f + n)
            for (i in 0 until n) {
                val g = gainAt(f + i, total, wanted)
                val from = (offset + f + i) * channels
                for (c in 0 until channels) out[i * channels + c] = audio.samples[from + c] * g
            }
            val w = track.write(out, 0, n * channels, AudioTrack.WRITE_BLOCKING)
            if (w <= 0) break
            f += n
        }
        // Plays out what is left, then goes.
        runCatching { track.stop() }
        handler.postDelayed({ track.release() }, maxOf(0L, (atNanos - System.nanoTime()) / 1_000_000) + total * 1000L / rate + RELEASE_AFTER_MS)
        return true
    }

    /**
     * How long a sound mixed now takes to be heard, µs: [head] frames were taken by the mixer at
     * [nowNanos], when the one heard was [heardFrame], heard at [heardNanos], and on.
     */
    internal fun behindUs(head: Long, heardFrame: Long, heardNanos: Long, nowNanos: Long, rate: Int): Long =
        ((head - heardFrame) * 1_000_000L / rate - (nowNanos - heardNanos) / 1000).coerceIn(0L, MAX_BEHIND_US)

    /**
     * Which output media goes to now, as [outputOf] names it: Bluetooth when such a device is on
     * (each by its name: a car's differs from headphones), else wired or USB, else the speaker.
     */
    fun outputNow(context: Context): String {
        val devices = runCatching { context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return "speaker"
        return devices.firstNotNullOfOrNull { d -> outputOf(d)?.takeIf { it.startsWith("bluetooth") } }
            ?: devices.firstNotNullOfOrNull { d -> outputOf(d)?.takeIf { it == "wired" } }
            ?: "speaker"
    }

    /** A name for an output: "bluetooth <its name>", "wired", "speaker", or null (another kind). */
    fun outputOf(device: AudioDeviceInfo?): String? = when (device?.type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, BLE_HEADSET, BLE_SPEAKER, BLE_BROADCAST -> "bluetooth ${device.productName}"
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "wired"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
        else -> null
    }

    // (Bluetooth LE outputs, newer than the oldest Android the app runs on.)
    private const val BLE_HEADSET = 26
    private const val BLE_SPEAKER = 27
    private const val BLE_BROADCAST = 30

    /** No output is further behind than this. */
    private const val MAX_BEHIND_US = 1_500_000L

    private const val RELEASE_AFTER_MS = 500L

    /** The tail track's own buffer, ms (silence is written in [CHUNK_MS] pieces). */
    private const val BUFFER_MS = 100
    private const val CHUNK_MS = 10

    /** How long a track's timestamps are left to settle once it plays. */
    private const val SETTLE_NS = 60_000_000L

    /** How far ahead of what is written the audio starts. */
    private const val LEAD_MS = 30

    /** Given up when the track has not told its timing by then. */
    private const val MAX_WAIT_NS = 1_500_000_000L

    /** The longest from making the audio to its start: the wait above, the output's latency and a little. */
    const val MAX_START_MS = 2_500
}
