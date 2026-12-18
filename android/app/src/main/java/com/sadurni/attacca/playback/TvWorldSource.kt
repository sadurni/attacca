package com.sadurni.attacca.playback

import android.content.Context
import com.sadurni.attacca.AttaccaApp
import com.sadurni.attacca.diorama.Diorama
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongLook
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.diorama.World
import com.sadurni.attacca.tv.TvWorld
import com.sadurni.attacca.ui.orama.OramaShared
import com.sadurni.attacca.ui.orama.songLook

/**
 * Attacca World for a TV that draws it (Attacca TV on a Wii), through the Attacca TV app: a world of
 * its own ([TvWorld]), whatever the phone shows meanwhile, fed with the song playing (its look, in
 * the world chosen by hand if any; its wave; the next song's look as it starts) and the sound heard
 * now. What it makes goes to the companion, which passes it on; Attacca itself sends nothing over
 * the network. For Attacca'em'up, the game, the plan of each song ([com.sadurni.attacca.tv.TvGame])
 * goes the same way. Only from one thread at a time.
 */
internal class TvWorldSource(private val context: Context) {

    private val app get() = context.applicationContext as AttaccaApp
    private var world = TvWorld()
    private var id: String? = null
    private var shown: SongLook? = null
    private var prevLook: SongLook? = null
    private var origin = 0.0
    private var length = 0.0
    private val raw = FloatArray(3)
    private val plans = com.sadurni.attacca.tv.TvGame.Feed()

    /** How long between frames for the TV now. */
    val frameMs: Long get() = world.frameMs

    /** A new connection from the TV, which reads [version] of the World's messages: everything afresh. */
    fun restart(version: Int) {
        world.close()
        world = TvWorld(version)
        shown = null
        plans.reset()
    }

    fun close() = world.close()

    /** What still waits to go to the TV, bytes. */
    val waiting: Int get() = world.waiting

    /** Art-tacca's squares ([com.sadurni.attacca.tv.TvArt]), to go with what waits. */
    fun enqueue(m: ByteArray) = world.enqueue(m)

    /** While the World does not show (Art-tacca alone): what waits, as much as goes now. */
    fun pump(): List<ByteArray> = world.pump()

    private fun look(id: String?): SongLook? = id?.let { kotlinx.coroutines.runBlocking { songLook(context, it) } }

    /** Attacca'em'up in the World (the TV's line says "WH"). */
    var hunting: Boolean
        get() = huntingNow
        set(v) { huntingNow = v; world.hunting = v }
    @Volatile private var huntingNow = false

    /** The TV lifts its land with the beat (its line says "S"). */
    var swelling: Boolean
        get() = swellingNow
        set(v) { swellingNow = v; world.swelling = v }
    @Volatile private var swellingNow = false

    /** A line of the game from the TV (any thread). */
    fun command(line: String) = world.command(line)

    private var waysFor: String? = null
    private var waysAt = 0L

    /**
     * The messages for the next frame, [w] × [h], with what plays in [m]; [upcoming] the songs
     * coming (id, title), for the game's ways on.
     */
    fun frame(m: TvOrama.Moment, w: Int, h: Int, upcoming: List<Pair<String, String>> = emptyList()): List<ByteArray> {
        feed(m)
        world.hunting = huntingNow
        world.swelling = swellingNow
        if (huntingNow && (waysFor != m.id || System.currentTimeMillis() - waysAt > 5000)) {
            waysFor = m.id
            waysAt = System.currentTimeMillis()
            val energy = world.input.look?.energy ?: 0.5f
            world.input.ways = runCatching {
                com.sadurni.attacca.tv.TvGame.paths(energy, upcoming.map { (id, title) -> title to look(id)?.takeIf { it.known }?.energy })
            }.getOrDefault(emptyList())
        }
        return world.frame(w, h)
    }

    /**
     * Attacca'em'up: the plan of what plays in [m] (once a song), to go with what waits; its times from
     * the song's start as played, as the companion's state counts the position.
     */
    fun game(m: TvOrama.Moment, upcoming: List<Pair<String, String>>) {
        feed(m)
        val clipEnd = m.clipEndMs ?: app.analysisResults.value[m.id]?.durationMs ?: 0L
        val length = m.durationMs.takeIf { it > 0 } ?: (clipEnd - m.clipStartMs)
        // The ways on (for the game by bases): the songs coming, [upcoming] (id, title), and how lively each is.
        plans.step(world.input, m.title, length, 0L, m.list) {
            upcoming.map { (id, title) -> title to look(id)?.takeIf { it.known }?.energy }
        }?.let(world::enqueue)
    }

    private val waves = HashMap<String, SongWave>()

    /** A song's wave between [startMs] and [endMs], made once (two kept: this song's and the next's). */
    private fun waveOf(id: String, bins: FloatArray, fileMs: Long, startMs: Long, endMs: Long): SongWave {
        val key = "$id|$startMs|$endMs|${bins.size}"
        waves[key]?.let { return it }
        if (waves.size >= 4) waves.clear()
        return SongWave(bins, fileMs, startMs, endMs).also { waves[key] = it }
    }

    private var peakKey: Pair<String, Long>? = null
    private var peak = -1.0

    /** The song's loudest moment, worked out once a song (and its wave's end), not every frame. */
    private inline fun peakFor(id: String, endMs: Long, work: () -> Double): Double {
        val key = id to endMs
        if (key != peakKey) { peak = work(); peakKey = key }
        return peak
    }

    /** What plays in [m], told to the World's input. */
    private fun feed(m: TvOrama.Moment) {
        val analyses = app.analysisResults.value
        val analysis = analyses[m.id]
        val next = m.nextId?.let { analyses[it] }
        val clipEnd = m.clipEndMs ?: analysis?.durationMs ?: 0L
        if (m.id != id) {
            prevLook = shown
            origin += length
            id = m.id
        }
        length = (clipEnd - m.clipStartMs).toDouble().coerceAtLeast(0.0)
        val input = world.input
        val own = look(m.id)
        if (own != null) {
            val chosen = World.entries.firstOrNull { it.name == OramaShared.chosenWorld.value }
            val wave = analysis?.let { waveOf(m.id, it.waveform, it.durationMs, m.clipStartMs, clipEnd) }
            val now = Diorama.following(chosen?.let { Looks.inWorld(own, it) } ?: own, prevLook)
            if (shown == null || shown?.world != now.world || input.songId != m.id) shown = now
            val nextWave = next?.let { waveOf(m.nextId!!, it.waveform, it.durationMs, 0L, it.durationMs) }
            val nextLook = look(m.nextId)?.let { l ->
                Diorama.startOf(Diorama.following(chosen?.let { Looks.inWorld(l, it) } ?: l, shown), if (chosen == null) nextWave else null)
            }
            synchronized(input) {
                if (input.songId != m.id || input.wave?.endMs != wave?.endMs || (input.wave == null) != (wave == null)) input.wave = wave
                // (In the file's own time, as the land's timeline and the place below.)
                input.peakMs = if (wave == null) -1.0 else peakFor(m.id, wave.endMs) { Diorama.Song(m.id, own, wave).peakMs }.let { if (it >= 0) it + wave.startMs else it }
                if (input.look !== shown) input.look = shown
                input.sectioned = chosen == null
                if (input.nextLook?.world != nextLook?.world || input.nextLook?.traveller != nextLook?.traveller) input.nextLook = nextLook
                input.hasNext = m.nextId != null
                input.originMs = origin
                input.songId = m.id
                input.title = m.title
                input.lengthMs = length.toLong()
            }
        }
        val festive = com.sadurni.attacca.festive.FestiveState.period.value
        val on = com.sadurni.attacca.festive.FestiveState.on.value
        input.festive = if (on) festive?.festivity else null
        input.kings = on && festive?.kings == true
        input.positionFor = m.id
        // (The player counts from where the song starts sounding; the land from the file's start.)
        input.positionMs = m.clipStartMs + m.positionMs
        input.positionAtNs = System.nanoTime()
        input.playing = m.playing
        val heard = app.dspEngine.heardLevels(raw)
        if (heard) System.arraycopy(raw, 0, input.levels, 0, 3)
        input.heard = heard
    }
}
