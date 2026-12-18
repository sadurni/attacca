package com.sadurni.attaccaplg.ui

import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.diorama.Diorama
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongFacts
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.tv.TvGame
import com.sadurni.attacca.tv.TvProtocol
import com.sadurni.attacca.tv.TvWorld
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream

/** Attacca'em'up's levels: the monsters follow the song's loudness, the boss its loudest moment. */
class TvGameTest {
    // 200 s: quiet intro, a middling verse, a quiet bridge, a loud stretch peaking at 120-128 s, a middling end.
    private val bins = FloatArray(1000) { i ->
        val s = i * 0.2f
        when {
            s < 20 -> 0.1f
            s < 60 -> 0.5f
            s < 80 -> 0.05f
            s in 120f..128f -> 1.0f
            s < 150 -> 0.88f
            else -> 0.5f
        }
    }
    private val wave = SongWave(bins, 200_000, 0, 200_000)
    private val look = Looks.of(SongFacts(mood = Mood.TENSE, energy = 0.7f, positivity = 0.3f, seed = 5))
    private val peak = Diorama.Song("x", look, wave).peakMs

    private fun plan() = TvGame.plan("Canción “Ñandú”", look, wave, peak, 0, 200_000)

    @Test
    fun monstersFollowTheSong() {
        val p = plan()
        val fighting = p.events.filter { it.kind != TvGame.HEALTH && it.kind != TvGame.BOSS }
        assertTrue(p.events.all { it.atMs >= TvGame.GRACE_MS && it.atMs < 200_000 - TvGame.END_MS })
        // None in the quiet bridge; a first-aid kit in a quiet stretch.
        assertTrue(fighting.none { it.atMs in 62_000L until 78_000L })
        assertTrue(p.events.any { it.kind == TvGame.HEALTH && (it.atMs in 60_000L until 80_000L || it.atMs < 20_000L) })
        // Far more where loud than where middling.
        val loud = fighting.filter { it.atMs in 85_000L until 115_000L }.sumOf { it.count }
        val middling = fighting.filter { it.atMs in 25_000L until 55_000L }.sumOf { it.count }
        assertTrue("loud $loud, middling $middling", loud > 2 * middling)
        assertTrue(fighting.filter { it.atMs in 85_000L until 115_000L }.any { it.kind == TvGame.RUNNER })
        // Leapers where it suddenly grows (at 80 s).
        assertTrue(fighting.any { it.kind == TvGame.LEAPER && it.atMs in 79_000L until 84_000L })
        // One boss, a little before the loudest moment.
        val bosses = p.events.filter { it.kind == TvGame.BOSS }
        assertEquals(1, bosses.size)
        assertTrue("peak $peak, boss ${bosses[0].atMs}", kotlin.math.abs(bosses[0].atMs - (peak.toLong() - 6000)) <= 1000)
        assertEquals(TvGame.CRYPT, p.place)
        // The same song, the same level.
        assertEquals(p.events.map { listOf(it.atMs, it.kind, it.lane, it.strength, it.count) }, plan().events.map { listOf(it.atMs, it.kind, it.lane, it.strength, it.count) })
    }

    @Test
    fun eachListItsOwnLevelEachPlayALittleOther() {
        fun of(list: Long, play: Long) = TvGame.plan("Song", look, wave, peak, 0, 200_000, list, play).events.filter { it.kind != TvGame.BOSS }
        val a = of(1, 1)
        val again = of(1, 2)
        val other = of(2, 1)
        // The same list played again: the monsters' rhythm kept (each within 150 ms of before), a few touched.
        assertEquals(a.size, again.size)
        assertTrue(a.zip(again).all { (x, y) -> kotlin.math.abs(x.atMs - y.atMs) <= 300 })
        assertTrue(a.zip(again).any { (x, y) -> x.atMs != y.atMs || x.lane != y.lane || x.kind != y.kind })
        // Another list: another level.
        val same = a.count { x -> other.any { y -> kotlin.math.abs(x.atMs - y.atMs) <= 150 && kotlin.math.abs(x.lane - y.lane) <= 40 } }
        assertTrue("alike $same of ${a.size}", same < a.size / 2)
    }

    @Test
    fun theMessageReadsBack() {
        val p = plan()
        val m = TvGame.message(p, look)
        val d = DataInputStream(ByteArrayInputStream(m))
        assertEquals(m.size - 4, d.readInt())
        assertEquals(TvGame.GAME, d.readUnsignedByte())
        assertEquals(TvGame.VERSION, d.readUnsignedByte())
        assertEquals(0, d.readInt())
        assertEquals(200_000, d.readInt())
        val title = ByteArray(d.readUnsignedByte()).also { d.readFully(it) }
        assertEquals(TvProtocol.plain("Canción “Ñandú”"), String(title, Charsets.US_ASCII))
        d.skipBytes(2 + 21 + 20)
        assertEquals(p.peakMs.toInt(), d.readInt())
        assertEquals(p.bossAtMs.toInt(), d.readInt())
        val loudCount = d.readUnsignedShort()
        assertEquals(200_000 / 250 + 1, loudCount)
        d.skipBytes(loudCount)
        assertEquals(p.events.size, d.readUnsignedShort())
        d.skipBytes(p.events.size * 8)
        // The festive day (none), the Three Kings (no), a new year's night (no).
        assertEquals(0, d.readUnsignedByte())
        assertEquals(0, d.readUnsignedByte())
        assertEquals(0, d.readUnsignedByte())
        // No ways on.
        assertEquals(0, d.readUnsignedByte())
        assertEquals(0, d.available())
    }

    @Test
    fun theWaysOnAreTheNextACalmerAndALivelierOne() {
        val upcoming = listOf("Next" to 0.5f, "Soft" to 0.2f, "Same" to 0.55f, "Wild" to 0.9f, "Unknown" to null)
        val ways = TvGame.paths(0.5f, upcoming)
        assertEquals(listOf(1 to TvGame.ONWARD, 2 to TvGame.CALMER, 4 to TvGame.FIERCER), ways.map { it.offset to it.kind })
        assertEquals("Wild", ways[2].title)
        // Nothing clearly calmer or livelier: the next alone; nothing coming: none.
        assertEquals(1, TvGame.paths(0.5f, listOf("A" to 0.5f, "B" to 0.52f)).size)
        assertTrue(TvGame.paths(0.5f, emptyList()).isEmpty())
    }

    @Test
    fun theWaysOnGoInTheMessage() {
        val look = com.sadurni.attacca.diorama.Looks.of(com.sadurni.attacca.diorama.SongFacts(energy = 0.5f, seed = 1))
        val p = TvGame.plan("X", look, null, -1.0, 0, 60_000)
        val m = TvGame.message(p, look, paths = listOf(TvGame.Path(3, TvGame.FIERCER, 1f, "Wild")))
        val d = java.io.DataInputStream(m.inputStream(5, m.size - 5))
        assertEquals(TvGame.GAME, m[4].toInt())
        val all = d.readAllBytes()
        // The end: one way, three ahead, livelier, 255, "Wild".
        val tail = all.copyOfRange(all.size - 9, all.size)
        assertEquals(listOf(1, 3, TvGame.FIERCER, 255, 4), tail.take(5).map { it.toInt() and 0xFF })
        assertEquals("Wild", String(tail, 5, 4, Charsets.US_ASCII))
    }

    @Test
    fun goAndHoldCarryTheirNumber() {
        fun ask(t: String) = t.toByteArray().let { TvProtocol.request(it, it.size) }
        assertEquals("go 2", ask("ATV1 CMD go 17 2"))
        assertEquals("hold 61250", ask("ATV1 CMD hold 18 61250"))
        assertEquals(null, ask("ATV1 CMD go 19"))
        assertEquals(2L, TvProtocol.number("go 2"))
        assertEquals("restart", ask("ATV1 CMD restart 20"))
    }

    @Test
    fun aPlanOnceEachSong() {
        val input = TvWorld.Input().apply { songId = "a"; this.look = this@TvGameTest.look; this.wave = this@TvGameTest.wave; peakMs = peak }
        val feed = TvGame.Feed()
        assertNotNull(feed.step(input, "A", 200_000, 0))
        assertNull(feed.step(input, "A", 200_000, 0))
        input.songId = "b"
        assertNotNull(feed.step(input, "B", 200_000, 0))
        feed.reset()
        assertNotNull(feed.step(input, "B", 200_000, 0))
        assertTrue(TvProtocol.gameShown("ATVW 640 480 2 G 0 0"))
        assertTrue(!TvProtocol.gameShown("ATVW 640 480 2 WA 320 480"))
        assertEquals(false to false, TvProtocol.worldShows("ATVW 640 480 2 G 0 0"))
        assertEquals("restart", TvProtocol.request("ATV1 CMD restart 9".toByteArray(), 18))
    }
}
