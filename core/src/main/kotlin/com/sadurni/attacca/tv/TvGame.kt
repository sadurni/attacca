package com.sadurni.attacca.tv

import com.sadurni.attacca.diorama.SongLook
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.diorama.World
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Attacca'em'up, the shooting game for the Wii (two players, a gun each): each song is a level, and
 * what happens in it comes from the song. When a song starts, its plan goes to the Wii over the
 * World's connection ([TvProtocol.WORLD_PORT], the TV's line saying "G"): where the level is (from
 * the song's world), its colours and weather, how loud it is moment by moment, and every monster to
 * come, when, where, how fierce and how many: more and fiercer where the song is loud, none where
 * it is quiet (a breather, maybe a first-aid kit), leaping ones where it suddenly grows, runners in
 * its loudest stretches, the boss at its loudest moment. The Wii plays it in time with the song's
 * position (the state it is sent anyway); when both players fall it asks for the song again
 * ([TvProtocol.COMMANDS] "restart").
 *
 * The message ([GAME], over [TvWorld]'s stream, deflated like the land): version (u8); where the
 * state's position is at the song's start (s32 ms); the song's length (u32 ms); its title as the
 * state says it (u8 length, ASCII); the place (u8: [STREET], [CRYPT]); the world (u8, [World]'s
 * order); seven colours (r, g, b u8 each: sky top, sky bottom, far, middle, near, accent, light);
 * night, storm, rain, tempo (BPM), energy (f32 each); the loudest moment and the boss's coming (s32
 * ms from the start, -1 none); loudness every [LOUD_STEP_MS] (u16 count, u8 0 … 255 each); monsters
 * (u16 count), each: when (u32 ms from the start), kind (u8: [WALKER], [RUNNER], [LEAPER], [BOSS],
 * [HEALTH]), where across (u8, 0 left … 255 right), how fierce (u8), how many (u8; the boss: its
 * strength in hits); then the festive days (three u8) and the ways on (u8 count, each: how far on in
 * the list (u8, 1 the next song), which way ([ONWARD], [CALMER], [FIERCER]), how lively (u8), its
 * title (u8 length, ASCII)).
 *
 * The other way to play, by bases: the player stays at a base until its monsters are down, whatever
 * the song's time (the song is held: Attacca is asked to go back to a like moment of it on the beat,
 * "hold"), then shoots one of the arrows of the ways on; each is a song coming in the list (the next,
 * the calmest and the liveliest of the next few), and the one shot plays next ("go"): the paths
 * choose the music.
 */
object TvGame {
    const val GAME = 9
    const val VERSION = 1

    const val WALKER = 1
    const val RUNNER = 2
    const val LEAPER = 3
    const val BOSS = 4
    const val HEALTH = 5

    const val STREET = 0
    const val CRYPT = 1

    const val LOUD_STEP_MS = 250L

    /** The ways on from a base: the list's next song, a calmer one, a livelier one. */
    const val ONWARD = 0
    const val CALMER = 1
    const val FIERCER = 2

    /** How many songs ahead in the list the ways on are looked for. */
    const val AHEAD = 8

    /** One way on: [offset] songs ahead in the list (1 the next). */
    class Path(val offset: Int, val kind: Int, val energy: Float, val title: String)

    /**
     * The ways on, from the songs coming in the list ([upcoming], the next first: title and how
     * lively, null unknown) and how lively the playing one is ([energyNow]): the next song always;
     * the calmest of the next ones when clearly calmer, the liveliest when clearly livelier.
     */
    fun paths(energyNow: Float, upcoming: List<Pair<String, Float?>>): List<Path> {
        if (upcoming.isEmpty()) return emptyList()
        val ahead = upcoming.take(AHEAD)
        val out = ArrayList<Path>()
        out += Path(1, ONWARD, ahead[0].second ?: -1f, TvProtocol.plain(ahead[0].first))
        val known = ahead.withIndex().drop(1).filter { it.value.second != null }
        known.minByOrNull { it.value.second!! }?.takeIf { it.value.second!! < energyNow - 0.08f }?.let {
            out += Path(it.index + 1, CALMER, it.value.second!!, TvProtocol.plain(it.value.first))
        }
        known.maxByOrNull { it.value.second!! }?.takeIf { it.value.second!! > energyNow + 0.08f && out.none { o -> o.offset == it.index + 1 } }?.let {
            out += Path(it.index + 1, FIERCER, it.value.second!!, TvProtocol.plain(it.value.first))
        }
        return out
    }

    /** The first moments of a level: no monster yet. */
    const val GRACE_MS = 4000L

    /** Nor in its last ones. */
    const val END_MS = 3000L

    /** Quieter than this (the song's own range, 0 … 1): a breather. */
    const val QUIET = 0.16f

    /** At most this many monsters in a level. */
    const val MOST = 900

    class Event(val atMs: Long, val kind: Int, val lane: Int, val strength: Int, val count: Int)

    class Plan(
        val title: String,
        val zeroMs: Long,
        val lengthMs: Long,
        val place: Int,
        val world: World,
        val peakMs: Long,
        val bossAtMs: Long,
        val loudness: ByteArray,
        val events: List<Event>,
    )

    /** Where a song's world takes the level: its dark, closed worlds below ground, the rest out in the streets at night. */
    fun placeOf(world: World): Int = when (world) {
        World.CASTLE, World.DESERT, World.VOLCANO, World.WALL, World.JAPAN, World.REEF -> CRYPT
        else -> STREET
    }

    /**
     * The level of a song of [lengthMs] (from its start, as played: a cut song's own part), [title]
     * as the state says it, [zeroMs] the state's position at its start; [wave] its loudness (null
     * when not analysed: an even level as lively as its look), [peakMs] its loudest stretch from its
     * start (-1 unknown). [list] says which list it plays in: in another list the same song makes
     * another level (where and what each monster is, how far apart); [play] a little more for each
     * time it is played: in the same list, nearly the same level, never quite (a monster a little
     * sooner or later, from another side, now and then of another kind). The same song, list and
     * play: the same level.
     */
    fun plan(title: String, look: SongLook, wave: SongWave?, peakMs: Double, zeroMs: Long, lengthMs: Long, list: Long = 0L, play: Long = 0L): Plan {
        val length = max(0L, lengthMs)
        val rnd = java.util.Random((TvProtocol.plain(title).hashCode() * 31L + length / 1000) * 1_000_003L + list)
        val touch = java.util.Random(play * 7919L + list + 1)
        val energy = look.energy.coerceIn(0f, 1f)
        fun loud(t: Long): Float = wave?.shape((wave.startMs + t).toDouble(), 1500.0) ?: (0.3f + 0.5f * energy)
        val loudness = ByteArray((length / LOUD_STEP_MS + 1).toInt().coerceAtMost(65535)) { (loud(it * LOUD_STEP_MS) * 255f).toInt().coerceIn(0, 255).toByte() }
        val beatMs = if (look.bpm in 50f..220f) (60_000f / look.bpm).toLong() else 600L
        val grace = if (length < 40_000) GRACE_MS / 2 else GRACE_MS
        // The boss: a little before the loudest stretch (or the loudest 8 s when that was not worked out), with time left to beat it.
        val peak = when {
            peakMs >= 0 -> peakMs.toLong()
            wave != null && length >= 60_000 -> (15_000L until length - 15_000L step 1000L).maxByOrNull { loud(it + 4000) } ?: -1L
            else -> -1L
        }
        val bossAt = if (peak >= 0) max(peak - 6000L, grace + 15_000L).takeIf { length - it >= 20_000L } ?: -1L else -1L
        val events = ArrayList<Event>()
        var t = grace
        var quietFrom = -1L
        var kitGiven = false
        while (t < length - END_MS && events.size < MOST) {
            val v = loud(t)
            if (v < QUIET) {
                // A breather; in a long one, a first-aid kit.
                if (quietFrom < 0) { quietFrom = t; kitGiven = false }
                if (!kitGiven && t - quietFrom >= 5000) {
                    events += Event(t, HEALTH, 40 + rnd.nextInt(176), 0, 1)
                    kitGiven = true
                }
                t += 500
                continue
            }
            quietFrom = -1
            if (bossAt >= 0 && t in bossAt - 3000 until bossAt + 4000) { t += 500; continue }
            // (The whole song is known: how much it grows around now.)
            val rise = loud(t + 1000) - loud(t - 1500)
            val kind = when {
                rise > 0.3f -> LEAPER
                v > 0.6f && rnd.nextFloat() < 0.25f + 0.4f * energy -> RUNNER
                else -> WALKER
            }
            val count = if (kind != LEAPER && v > 0.75f && rnd.nextFloat() < 0.35f) 2 + (if (rnd.nextFloat() < 0.3f) 1 else 0) else 1
            val fierce = (0.25f + 0.45f * energy + 0.35f * v + 0.1f * look.storm).coerceIn(0f, 1f)
            // This play's own touch: a little sooner or later, a little to one side, now and then another kind.
            val kindNow = if (touch.nextFloat() < 0.12f) (if (kind == WALKER) RUNNER else WALKER) else kind
            val at = (t + touch.nextInt(301) - 150).coerceIn(grace, length - END_MS)
            val lane = (rnd.nextInt(256) + touch.nextInt(81) - 40).coerceIn(0, 255)
            events += Event(at, kindNow, lane, (fierce * 255).toInt(), count)
            // How soon the next: often where loud, seldom where calm (and while the boss is out); on the beat.
            var rate = (0.4f + 0.7f * energy) * (0.2f + 1.6f * v.pow(1.6f))
            if (bossAt in 0..t) rate *= 0.35f
            val gap = 1000f / rate * (0.6f + 0.8f * rnd.nextFloat())
            t += max(1L, (gap / beatMs).roundToLong()) * beatMs
        }
        if (bossAt >= 0) {
            val hits = (40 + 50 * energy + 0.5f * min(120f, (length - bossAt) / 1000f)).toInt().coerceIn(30, 255)
            events += Event(bossAt, BOSS, 128, (0.5f + 0.5f * energy).times(255).toInt().coerceAtMost(255), hits)
        }
        events.sortBy { it.atMs }
        return Plan(TvProtocol.plain(title), zeroMs, length, placeOf(look.world), look.world, peak, bossAt, loudness, events)
    }

    /** The message carrying [plan], with [look]'s colours and weather. */
    fun message(plan: Plan, look: SongLook, festive: com.sadurni.attacca.festive.Festivity? = null, kings: Boolean = false, show: Boolean = false, paths: List<Path> = emptyList()): ByteArray = TvWorld.message(GAME) {
        writeByte(VERSION)
        writeInt(plan.zeroMs.toInt())
        writeInt(plan.lengthMs.toInt())
        val title = plan.title.toByteArray(Charsets.US_ASCII)
        writeByte(title.size)
        write(title)
        writeByte(plan.place)
        writeByte(plan.world.ordinal)
        val p = look.palette
        for (c in intArrayOf(p.skyTop, p.skyBottom, p.far, p.mid, p.near, p.accent, p.light)) {
            writeByte((c shr 16) and 0xFF)
            writeByte((c shr 8) and 0xFF)
            writeByte(c and 0xFF)
        }
        writeFloat(look.night)
        writeFloat(look.storm)
        writeFloat(look.rain)
        writeFloat(look.bpm)
        writeFloat(look.energy)
        writeInt(plan.peakMs.toInt())
        writeInt(plan.bossAtMs.toInt())
        writeShort(plan.loudness.size)
        write(plan.loudness)
        writeShort(plan.events.size)
        for (e in plan.events) {
            writeInt(e.atMs.toInt())
            writeByte(e.kind)
            writeByte(e.lane)
            writeByte(e.strength)
            writeByte(e.count)
        }
        // The festive days (read when there): which (its order + 1, 0 none), the Three Kings, a new year's night.
        writeByte(festive?.ordinal?.plus(1) ?: 0)
        writeByte(if (kings) 1 else 0)
        writeByte(if (show) 1 else 0)
        val ways = paths.take(3)
        writeByte(ways.size)
        for (w in ways) {
            writeByte(w.offset.coerceIn(1, 255))
            writeByte(w.kind)
            writeByte((w.energy.coerceIn(0f, 1f) * 255).toInt())
            val t = w.title.take(60).toByteArray(Charsets.US_ASCII)
            writeByte(t.size)
            write(t)
        }
    }

    /**
     * For one TV playing the game: the plan of what plays, once each song (again when its loudness
     * comes, or its length changes). [step] with what the World's [TvWorld.Input] knows, the title as
     * the state says it, the song's length, and where the state's position is at its start.
     */
    class Feed {
        private var sentFor: Triple<String?, Boolean, Long>? = null
        private var plays = System.nanoTime()

        /** A new connection: the plan again. */
        fun reset() { sentFor = null }

        /**
         * [list]: a number of the list playing (its songs), so that each list makes its own levels;
         * [upcoming]: the songs coming in the list, for the ways on (see [paths]), asked only when a
         * plan goes.
         */
        fun step(input: TvWorld.Input, title: String, lengthMs: Long, zeroMs: Long, list: Long = 0L, upcoming: () -> List<Pair<String, Float?>> = { emptyList() }): ByteArray? {
            val look: SongLook
            val wave: SongWave?
            val peak: Double
            val id: String?
            val festive = input.festive
            val kings = input.kings
            synchronized(input) {
                look = input.look ?: return null
                wave = input.wave
                peak = input.peakMs
                id = input.songId
            }
            if (id == null || lengthMs <= 0) return null
            val key = Triple(id, wave != null, lengthMs)
            if (key == sentFor) return null
            sentFor = key
            val ways = runCatching { paths(look.energy, upcoming()) }.getOrDefault(emptyList())
            return message(plan(title, look, wave, peak, zeroMs, lengthMs, list, plays++), look, festive, kings, com.sadurni.attacca.festive.FestiveNow.show() != null, ways)
        }
    }
}
