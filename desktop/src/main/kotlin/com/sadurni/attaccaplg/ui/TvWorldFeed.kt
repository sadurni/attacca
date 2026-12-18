package com.sadurni.attaccaplg.ui

import com.sadurni.attacca.diorama.Diorama
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongLook
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.diorama.World
import com.sadurni.attacca.tv.TvWorld

/**
 * What plays, told to a TV's Attacca World ([TvWorld]) as the window's World page tells its own:
 * the song's look (in the world chosen by hand, if any), its wave and loudest moment, the next
 * song's look as it will start, where the song starts on the land's timeline, and where it is now
 * with what is heard. Only from [TvLink]'s thread, one per TV.
 */
internal class TvWorldFeed(private val state: AppState) {
    private var id: String? = null
    private var shown: SongLook? = null
    private var prevLook: SongLook? = null
    private var origin = 0.0
    private var length = 0.0
    private val raw = FloatArray(3)
    private var waysFor: String? = null
    private var waysAt = 0L

    fun feed(world: TvWorld) {
        val p = state.player
        val queue = p.queue
        val index = p.index
        val item = queue.getOrNull(index)
        val nextItem = when {
            index < 0 || queue.isEmpty() -> null
            p.repeat == Repeat.ONE -> item
            index + 1 in queue.indices -> queue[index + 1]
            p.repeat == Repeat.ALL -> queue.first()
            else -> null
        }
        val lib = state.library
        val cutEnd = p.cutEndMs.takeIf { it > p.cutStartMs } ?: p.durationMs
        // Song after song: two alike in a row, the second in another look; where each starts on the land's timeline.
        if (item?.path != id) {
            prevLook = shown
            origin += length
            id = item?.path
        }
        length = (cutEnd - p.cutStartMs).toDouble().coerceAtLeast(0.0)
        val input = world.input
        if (item != null) {
            val look = lookOf(lib, item)
            val chosen = World.entries.firstOrNull { it.name == OramaShared.chosenWorld.value }
            val wave = item.waveform?.let { SongWave(it, item.durationMs, p.cutStartMs, cutEnd) }
            val own = Diorama.following(chosen?.let { Looks.inWorld(look, it) } ?: look, prevLook)
            // (The same object while the song and its look stay: the land is not made again.)
            if (shown == null || shown?.world != own.world || id != input.songId) shown = own
            val nextWave = nextItem?.waveform?.let { SongWave(it, nextItem.durationMs, 0L, nextItem.durationMs) }
            val next = nextItem?.let { n ->
                val l = lookOf(lib, n)
                Diorama.startOf(Diorama.following(chosen?.let { Looks.inWorld(l, it) } ?: l, shown), if (chosen == null) nextWave else null)
            }
            synchronized(input) {
                if (input.songId != item.path || input.wave?.endMs != wave?.endMs) input.wave = wave
                input.peakMs = if (wave != null) Diorama.Song(item.path, look, wave).peakMs.let { if (it >= 0) it + wave.startMs else it } else -1.0
                if (input.look !== shown) input.look = shown
                input.sectioned = chosen == null
                if (input.nextLook?.world != next?.world || input.nextLook?.traveller != next?.traveller) input.nextLook = next
                input.hasNext = nextItem != null
                input.originMs = origin
                input.songId = item.path
                input.title = item.title.ifBlank { java.io.File(item.path).nameWithoutExtension }
                input.lengthMs = length.toLong()
            }
            // The game in the World by bases: the ways on (the songs coming in the list), now and then.
            if (world.hunting && (waysFor != item.path || System.currentTimeMillis() - waysAt > 5000)) {
                waysFor = item.path
                waysAt = System.currentTimeMillis()
                input.ways = runCatching {
                    com.sadurni.attacca.tv.TvGame.paths(look.energy, (1..com.sadurni.attacca.tv.TvGame.AHEAD).mapNotNull { queue.getOrNull(index + it) }.map { s ->
                        s.title.ifBlank { java.io.File(s.path).nameWithoutExtension } to lookOf(lib, s).takeIf { it.known }?.energy
                    })
                }.getOrDefault(emptyList())
            }
        }
        val period = FestiveDesk.period
        input.festive = if (FestiveDesk.on) period?.festivity else null
        input.kings = FestiveDesk.on && period?.kings == true
        input.positionFor = item?.path
        input.positionMs = p.positionMs
        input.positionAtNs = System.nanoTime()
        input.playing = p.playing
        val heard = p.heardLevels(raw)
        if (heard) System.arraycopy(raw, 0, input.levels, 0, 3)
        input.heard = heard
    }
}
