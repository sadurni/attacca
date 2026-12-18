package com.sadurni.attaccaplg.ui

import com.sadurni.attacca.diorama.Diorama
import com.sadurni.attacca.diorama.DrawList
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongLook
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.diorama.World
import com.sadurni.attacca.tv.TvDraw

/**
 * Attacca O'rama for the TV: a landscape of its own (so the window's goes on as it is), drawn at
 * the TV's size for the song playing, in the world chosen here, and sent as [TvDraw] datagrams.
 * Only from [TvLink]'s thread.
 */
internal object TvOrama {
    private val diorama = Diorama()
    private val list = DrawList()
    private val raw = FloatArray(3)
    private var number = 0

    private var chosenFrom: SongLook? = null
    private var chosenName: String? = null
    private var chosenLook: SongLook? = null

    /** [look] in the world chosen by hand, if any (the same object while neither changes). */
    private fun shown(look: SongLook): SongLook {
        val name = OramaShared.chosenWorld.value ?: return look
        val world = World.entries.firstOrNull { it.name == name } ?: return look
        if (chosenFrom !== look || chosenName != name || chosenLook == null) {
            chosenLook = Looks.inWorld(look, world)
            chosenFrom = look
            chosenName = name
        }
        return chosenLook!!
    }

    /** The next frame, [w] × [h], as datagrams; null when nothing plays. */
    fun frame(state: AppState, w: Float, h: Float): List<ByteArray>? {
        val p = state.player
        val queue = p.queue
        val index = p.index
        val item = queue.getOrNull(index) ?: return null
        val nextItem = when {
            queue.isEmpty() -> null
            p.repeat == Repeat.ONE -> item
            index + 1 in queue.indices -> queue[index + 1]
            p.repeat == Repeat.ALL -> queue.first()
            else -> null
        }
        val nextPlace = when {
            nextItem == null -> null
            p.repeat == Repeat.ONE -> "${index + 1}/${queue.size}"
            index + 1 < queue.size -> "${index + 2}/${queue.size}"
            else -> "1/${queue.size}"
        }
        val lib = state.library
        val now = System.nanoTime() / 1_000_000L
        val cutEnd = p.cutEndMs.takeIf { it > p.cutStartMs } ?: p.durationMs
        val song = Diorama.Song(
            item.path, shown(lookOf(lib, item)), item.waveform?.let { SongWave(it, item.durationMs, p.cutStartMs, cutEnd) },
            item.album.ifBlank { item.title }, item.artist,
        )
        val next = nextItem?.let { n -> n.waveform?.let { SongWave(it, n.durationMs, n.soundStartMs ?: 0, n.soundEndMs ?: n.durationMs) } }
        val period = FestiveDesk.period
        diorama.festive(if (FestiveDesk.on) period?.festivity else null, period?.kings == true)
        diorama.show(song, next, now, nextItem?.title, nextPlace, nextItem?.let { lookOf(lib, it) })
        val heard = p.heardLevels(raw)
        diorama.draw(list, w, h, (p.positionMs - p.cutStartMs).coerceAtLeast(0), p.playing, if (heard) raw else null, now)
        return TvDraw.datagrams(list, ++number, w, h)
    }
}
