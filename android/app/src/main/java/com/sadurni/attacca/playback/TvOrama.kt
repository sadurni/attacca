package com.sadurni.attacca.playback

import android.content.Context
import com.sadurni.attacca.AttaccaApp
import com.sadurni.attacca.diorama.Diorama
import com.sadurni.attacca.diorama.DrawList
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongLook
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.diorama.World
import com.sadurni.attacca.tv.TvDraw
import com.sadurni.attacca.ui.orama.OramaShared
import com.sadurni.attacca.ui.orama.songLook

/**
 * Attacca O'rama for a TV shown through Attacca TV (the companion app): a landscape of its own,
 * whatever the phone shows meanwhile, drawn at the TV's size for the song playing with the sound
 * heard now, as [TvDraw] datagrams that the companion only passes on. Attacca itself sends nothing
 * over the network. Only from one thread at a time ([PlaybackService]'s own).
 */
internal class TvOrama(private val context: Context) {

    /** What plays, read on the player's thread. */
    data class Moment(
        val id: String,
        val title: String,
        val artist: String?,
        val album: String?,
        val positionMs: Long,
        val playing: Boolean,
        val clipStartMs: Long,
        val clipEndMs: Long?,
        val nextId: String?,
        val nextTitle: String?,
        val nextPlace: String?,
        /** The song's length as played (a cut song's own part), when the player knows it. */
        val durationMs: Long = 0L,
        /** A number of the list playing (its songs), for Attacca'em'up's levels. */
        val list: Long = 0L,
    )

    private val app get() = context.applicationContext as AttaccaApp
    private val diorama = Diorama()
    private val list = DrawList()
    private val raw = FloatArray(3)
    private var number = 0

    private var chosenFrom: SongLook? = null
    private var chosenName: String? = null
    private var chosenLook: SongLook? = null

    /** [look] in the world chosen by hand in O'rama, if any (the same object while neither changes). */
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

    private fun look(id: String?): SongLook? = id?.let { kotlinx.coroutines.runBlocking { songLook(context, it) } }

    /** The next frame, [w] × [h]. */
    fun frame(m: Moment, w: Float, h: Float): List<ByteArray> {
        val analyses = app.analysisResults.value
        val analysis = analyses[m.id]
        val next = m.nextId?.let { analyses[it] }
        val clipEnd = m.clipEndMs ?: analysis?.durationMs ?: 0L
        val song = Diorama.Song(
            m.id, shown(look(m.id) ?: Diorama.NEUTRAL), analysis?.let { a -> SongWave(a.waveform, a.durationMs, m.clipStartMs, clipEnd) },
            m.album?.takeIf { it.isNotBlank() } ?: m.title, m.artist,
        )
        val festive = com.sadurni.attacca.festive.FestiveState.period.value
        diorama.festive(if (com.sadurni.attacca.festive.FestiveState.on.value) festive?.festivity else null, festive?.kings == true)
        val now = System.nanoTime() / 1_000_000L
        diorama.show(
            song,
            next?.let { a -> SongWave(a.waveform, a.durationMs, a.audioStartMs, a.audioEndMs.takeIf { it > a.audioStartMs } ?: a.durationMs) },
            now, m.nextTitle, m.nextPlace, look(m.nextId),
        )
        val heard = app.dspEngine.heardLevels(raw)
        diorama.draw(list, w, h, m.positionMs, m.playing, if (heard) raw else null, now)
        return TvDraw.datagrams(list, ++number, w, h)
    }
}
