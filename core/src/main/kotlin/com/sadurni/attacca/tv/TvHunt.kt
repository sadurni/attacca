package com.sadurni.attacca.tv

import com.sadurni.attacca.diorama.SongLook
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.world.Draw
import com.sadurni.attacca.world.Mat4
import com.sadurni.attacca.world.PlaceKind
import com.sadurni.attacca.world.Places
import com.sadurni.attacca.world.Pose
import com.sadurni.attacca.world.Props
import com.sadurni.attacca.world.Rig
import com.sadurni.attacca.world.WorldLand
import java.io.DataOutputStream
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Attacca'em'up in Attacca World: the game played on the World's own land, seen through the
 * traveller's eyes as it goes on with the song. Each song's level is planned as the em'up's are
 * ([TvGame.plan]: more and fiercer where the song is loud, a breather where it is quiet, leaping
 * ones where it suddenly grows, the boss at its loudest); the creatures are the world's own
 * ([HuntFigures.kindsOf]), and they come out of the land: from behind the trees and the houses,
 * climbing up a bridge, out of the water, down from the sky, from a tunnel's roof. They come at the
 * traveller and strike; the players (one or two, a sight each) shoot them with what the traveller
 * carries (a laser on the ship, torpedoes on the submarine, a revolver on a horse…, drawn before the
 * eyes). First-aid kits float where the song rests; crates and barrels stand by the way.
 *
 * The TV says where each shot went ([command]: "shot p x y t", where on its picture, 0 … 1, and the
 * frame it showed then, its [TvWorld.FRAME2] time): the hit is worked out on what it showed. After
 * each frame goes [HUNT]: version (u8), flags (u8: 1 by bases, 2 a boss out), the weapon (u8,
 * [HuntFigures.Weapon]'s order); for each of the two players: there (u8), life, most life, rounds,
 * rounds in all, reloading (u8 each), score (u32), the muzzle on the picture x, y (f32, 0 … 1, -1
 * not seen); the boss's life (u8, of 255); then what happened since the last (u8 count), each: what
 * ([SHOT] …), which player (u8, 255 none), where on the picture x, y (f32) and a number (s32).
 * [LEVEL_DOWN]: both fell, the TV asks Attacca for the song again ("restart"); [WAY] (by bases, an
 * arrow shot): it asks for that song next ("go" the number); [HOLD]: the base holds out as the song
 * ends, it asks for the song back to that moment ("hold" the number).
 */
class TvHunt {

    /** One player: a sight, a weapon, life and score. */
    class Player {
        var present = false
        var hp = MAX_HP
        var ammo = 0
        var reloadUntil = 0L
        var score = 0
        var aimX = 0.5f
        var aimY = 0.55f
        var aimAt = 0L
        var shotAt = -10_000L
        /** The muzzle on the picture after the last frame (-1 not seen). */
        var muzzleX = -1f
        var muzzleY = -1f
        val muzzle = FloatArray(3)
    }

    val players = arrayOf(Player().apply { present = true }, Player())

    /** By bases (see [TvGame]): the song held while its creatures are out, the ways on at its end. */
    @Volatile var bases = false

    private val commands = ConcurrentLinkedQueue<String>()

    /**
     * A line from the TV (any thread): "shot p x y t" (player 0 or 1; where on the picture, 0 … 1;
     * the frame shown, its [TvWorld.FRAME2] time), "aim p x y" (where the weapon points), "reload p",
     * "join p" (a fallen player back while the other stands), "bases 0|1".
     */
    fun command(line: String) {
        if (commands.size < 64) commands += line.trim()
    }

    private enum class From { SIDE, TREE, BRIDGE, WATER, SKY, ROOF, GROUND }

    private class Mob(val kind: HuntFigures.Kind, val index: Int, val rig: Rig, val points: Int, var hp: Int, val boss: Boolean) {
        val pose = Pose(rig.bones.size)
        var x = 0f; var y = 0f; var z = 0f; var yaw = 0f
        var from = From.SIDE
        var sx = 0f; var sy = 0f; var sz = 0f
        var ox = 0f; var oy = 0f; var oz = 0f
        var waitUntil = 0L
        var outAt = 0L
        var outMs = 900L
        var out = false
        var spread = 0f
        var nextAttack = 0L
        var attackAt = -10_000L
        var struck = true
        var dyingAt = 0L
        var moving = 0f
        var t = 0f
        var maxHp = hp
        var groaned = false
        val alive get() = dyingAt == 0L
    }

    private enum class ThingKind { KIT, CRATE, BARREL, RED, SIGN }

    private class Thing(val kind: ThingKind, var x: Float, var y: Float, var z: Float, val way: TvGame.Path? = null) {
        var gone = false
        var spin = 0f
    }

    private class Bit(var x: Float, var y: Float, var z: Float, val vx: Float, var vy: Float, val vz: Float, val born: Long, val rig: Rig, val size: Float, val life: Long)

    private class Flight(val x0: Float, val y0: Float, val z0: Float, val x1: Float, val y1: Float, val z1: Float, val born: Long, val ms: Long, val colour: Int, val beam: Boolean, val hit: (() -> Unit)?) {
        var done = false
    }

    /** What could be shot in one frame as it was sent: its time, its camera, and where each target was. */
    private class Shown(val stamp: Int, val vp: FloatArray, val fy: Float, val aspect: Float, val targets: List<Target>)
    private class Target(val what: Any, val x: Float, val y: Float, val z: Float, val r: Float)

    private val shown = ArrayDeque<Shown>()
    private val mobs = ArrayList<Mob>()
    private val things = ArrayList<Thing>()
    private val bits = ArrayList<Bit>()
    private val flights = ArrayList<Flight>()
    private val events = ArrayList<Pending>()

    private class Pending(val kind: Int, val player: Int, val x: Float, val y: Float, val z: Float, val value: Int, val screen: Boolean = false)

    private var planFor: Any? = null
    private var plan: TvGame.Plan? = null
    private var kinds: Array<HuntFigures.Kind> = emptyArray()
    private var weapon = HuntFigures.Weapon.CROSSBOW
    private var next = 0
    private var lastT = -1.0
    private var startMs = 0L
    private var lastCrate = 0L
    private var rnd = java.util.Random(1)
    private var downAt = 0L
    private var holdAt = 0L
    private var holding = false
    private var signsUp = false
    private var groanAt = 0L
    private var eyeZBefore = Float.NaN
    private var bpm = 110f
    private val weaponPose = Pose(2)

    /** Everything as at a song's start (another song, or the same again). */
    private fun clear() {
        mobs.clear(); things.clear(); bits.clear(); flights.clear()
        holding = false
        signsUp = false
        lastCrate = 0L
    }

    /** The players back, full (a level lost, or another song). */
    private fun revive(keepScore: Boolean) {
        for (p in players) {
            p.hp = MAX_HP
            p.ammo = weapon.rounds
            p.reloadUntil = 0L
            if (!keepScore) p.score = 0
        }
    }

    /**
     * One frame of the game, for the World's frame: the song ([land], [look], [wave], its id and
     * title, its length from its start and loudest moment from there), where it is ([posMs], file
     * time), the camera ([eye], [at], [vp], the field of view [fovY] and [aspect]), the frame's time
     * as the TV gets it ([stamp]); what is to draw goes into [draws]; [ways] the ways on (by bases).
     */
    fun frame(
        land: WorldLand, look: SongLook, wave: SongWave?, songId: String?, title: String, lengthMs: Long, peakMs: Double,
        posMs: Double, playing: Boolean, nowMs: Long, stamp: Int,
        eye: FloatArray, at: FloatArray, vp: FloatArray, fovY: Float, aspect: Float,
        ways: List<TvGame.Path>, draws: MutableList<Draw>,
    ) {
        val dt = if (lastNow == 0L) 0.05f else ((nowMs - lastNow) / 1000f).coerceIn(0.001f, 0.2f)
        lastNow = nowMs
        startMs = wave?.startMs ?: 0L
        val length = if (wave != null) wave.lengthMs else lengthMs
        // A new level for each song (or when its loudness comes).
        val key = Triple(songId, wave != null, length / 1000)
        if (key != planFor && length > 0) {
            planFor = key
            plan = TvGame.plan(title, look, wave, if (peakMs >= 0) peakMs - startMs else -1.0, 0L, length)
            kinds = HuntFigures.kindsOf(look.world)
            bpm = look.bpm.takeIf { it in 50f..220f } ?: 110f
            val w = HuntFigures.weaponOf(look.traveller)
            if (w != weapon) { weapon = w; for (p in players) p.ammo = w.rounds }
            rnd = java.util.Random((songId ?: "").hashCode().toLong() * 31 + 7)
            clear()
            next = 0
            lastT = -1.0
            if (players.any { it.ammo == 0 && it.reloadUntil == 0L }) for (p in players) p.ammo = weapon.rounds
        }
        val plan = plan ?: return
        val t = posMs - startMs
        val fx = at[0] - eye[0]
        val fz = at[2] - eye[2]
        val fl = sqrt(fx * fx + fz * fz).coerceAtLeast(1e-4f)
        val ahX = fx / fl
        val ahZ = fz / fl

        // The song went back (started again, or held): the level from there; held, the fight goes on where it was.
        if (lastT >= 0 && t < lastT - 2000) {
            if (holding) {
                val dz = eye[2] - eyeZBefore
                if (!dz.isNaN()) for (m in mobs) { m.z += dz; m.sz += dz; m.oz += dz; m.x = m.x - land.centerAt(m.z - dz) + land.centerAt(m.z) }
                holding = false
            } else {
                clear()
                next = plan.events.indexOfFirst { it.atMs - LEAD_MS > t }.let { if (it < 0) plan.events.size else it }
            }
        } else if (lastT >= 0 && t > lastT + 5000) {
            next = plan.events.indexOfFirst { it.atMs - LEAD_MS > t }.let { if (it < 0) plan.events.size else it }
        }
        lastT = t
        eyeZBefore = eye[2]

        doCommands(nowMs, land)

        // Both down: the level again (the TV asks for the song again), the players back after a moment.
        if (downAt == 0L && players.none { it.present && it.hp > 0 }) {
            downAt = nowMs
            events += Pending(LEVEL_DOWN, 255, 0.5f, 0.5f, 0f, 0, screen = true)
        }
        if (downAt != 0L && nowMs - downAt > 2500) {
            downAt = 0L
            revive(keepScore = true)
            for (m in mobs) if (m.alive) m.dyingAt = nowMs
        }

        // What the plan brings now.
        while (playing && downAt == 0L && next < plan.events.size && plan.events[next].atMs - LEAD_MS <= t) {
            val e = plan.events[next++]
            if (e.atMs < t - 4000) continue
            when (e.kind) {
                TvGame.HEALTH -> things += Thing(ThingKind.KIT, across(land, eye[2] + 13f, e.lane), eye[1] + 0.1f, eye[2] + 13f)
                TvGame.BOSS -> spawnBoss(land, eye, e, nowMs)
                else -> for (i in 0 until e.count.coerceIn(1, 3)) spawn(land, eye, e, i, nowMs)
            }
        }
        // Now and then a crate or a barrel by the way.
        if (playing && t - lastCrate > CRATE_EVERY_MS && t > 8000 && t < length - 6000) {
            lastCrate = t.toLong()
            val side = if (rnd.nextBoolean()) 1f else -1f
            val z = eye[2] + 22f
            val x = land.centerAt(z) + side * (2.6f + rnd.nextFloat())
            val r = rnd.nextFloat()
            val kind = if (r < 0.5f) ThingKind.CRATE else if (r < 0.8f) ThingKind.BARREL else ThingKind.RED
            things += Thing(kind, x, groundAt(land, x, z), z).also { it.spin = rnd.nextFloat() * 6f }
        }

        // By bases: the song held while they are out; its end with none: the ways on.
        val anyAlive = mobs.any { it.alive }
        if (bases && length > 40_000 && t > length - 9000 && (anyAlive || next < plan.events.size) && nowMs - holdAt > 8000 && downAt == 0L) {
            holdAt = nowMs
            holding = true
            events += Pending(HOLD, 255, 0.5f, 0.5f, 0f, holdTarget(plan, t).toInt(), screen = true)
        }
        if (bases && !signsUp && !anyAlive && next >= plan.events.size && t > length - 8000) {
            signsUp = true
            val list = ways.ifEmpty { listOf(TvGame.Path(1, TvGame.ONWARD, -1f, "")) }
            for (w in list.take(3)) {
                val ox = when (w.kind) { TvGame.CALMER -> -2.4f; TvGame.FIERCER -> 2.4f; else -> 0f }
                val z = eye[2] + 11f
                things += Thing(ThingKind.SIGN, land.centerAt(z) + ox, 0f, z, w)
            }
        }

        stepMobs(land, eye, ahX, ahZ, playing, nowMs, dt)
        stepThings(land, eye, playing, nowMs, dt)
        stepShots(nowMs, dt)
        drawAll(eye, at, fovY, aspect, nowMs, draws)

        // What could be shot in this frame, for the shots of the frames the TV shows later.
        val targets = ArrayList<Target>()
        for (m in mobs) if (m.alive) {
            val mid = HuntFigures.middleOf(m.kind)
            targets += Target(m, m.x, m.y + mid, m.z, HuntFigures.reachOf(m.kind) * 1.15f)
        }
        for (th in things) if (!th.gone) targets += when (th.kind) {
            ThingKind.KIT -> Target(th, th.x, th.y, th.z, 0.5f)
            ThingKind.SIGN -> Target(th, th.x, th.y + 2.1f, th.z, 0.95f)
            else -> Target(th, th.x, th.y + 0.5f, th.z, 0.6f)
        }
        val fy = 1f / tan(fovY / 2f)
        shown.addLast(Shown(stamp, vp.copyOf(), fy, aspect, targets))
        while (shown.size > HISTORY) shown.removeFirst()

        // The muzzles on the picture, for the TV's flash.
        for (p in players) {
            val s = if (p.present) project(vp, p.muzzle[0], p.muzzle[1], p.muzzle[2]) else null
            p.muzzleX = s?.get(0) ?: -1f
            p.muzzleY = s?.get(1) ?: -1f
        }
        lastVp = vp.copyOf()
    }

    private var lastNow = 0L

    /** Where each creature out is (x, the height of its middle, z), and whether it is the boss (1 in [3]); for checks. */
    fun creatures(): List<FloatArray> = mobs.filter { it.alive && it.out }.map {
        floatArrayOf(it.x, it.y + HuntFigures.middleOf(it.kind), it.z, if (it.boss) 1f else 0f)
    }
    private var lastVp = Mat4.identity()

    /** Across the way at [z] for a plan's lane (0 left … 255 right, as the player sees it). */
    private fun across(land: WorldLand, z: Float, lane: Int): Float = land.centerAt(z) - (lane / 255f - 0.5f) * 2f * 4.5f

    /** Where a creature stands: the land, a bridge's deck over it, the water's top. */
    private fun groundAt(land: WorldLand, x: Float, z: Float): Float {
        var y = land.heightAt(x, z)
        for (p in land.places) if (p.kind == PlaceKind.BRIDGE && z in p.z0..p.z1 && abs(x - land.centerAt(z)) < 2.2f) y = max(y, p.level)
        return y
    }

    private fun bridgeNear(land: WorldLand, z0: Float, z1: Float) = land.places.firstOrNull { it.kind == PlaceKind.BRIDGE && it.z1 > z0 && it.z0 < z1 }

    private fun spawn(land: WorldLand, eye: FloatArray, e: TvGame.Event, i: Int, nowMs: Long) {
        val index = when (e.kind) { TvGame.RUNNER -> 1; TvGame.LEAPER -> 2; else -> 0 }
        val kind = kinds.getOrNull(index) ?: return
        val hp = when (e.kind) { TvGame.LEAPER -> 2; TvGame.RUNNER -> 1; else -> 1 + e.strength / 150 }
        val m = Mob(kind, index, HuntFigures.rigOf(kind), POINTS[index], hp, false)
        m.spread = ((e.lane / 255f) - 0.5f) * 1.8f + (i - 1) * 0.7f
        val dist = 15f + rnd.nextFloat() * 8f + i * 1.5f
        var z = eye[2] + dist
        var x = across(land, z, (e.lane + (i - 1) * 40).coerceIn(0, 255))
        val ground = groundAt(land, x, z)
        val underwater = eye[1] < WorldLand.WATER - 0.2f
        m.waitUntil = nowMs + (rnd.nextFloat() * 900).toLong() + i * 350L
        val plan = kind.plan
        when {
            plan == HuntFigures.Plan.FLYER || plan == HuntFigures.Plan.FLOATER -> {
                m.from = From.SKY
                m.sx = x + (rnd.nextFloat() - 0.5f) * 6f; m.sy = eye[1] + 7f + rnd.nextFloat() * 3f; m.sz = z + 4f
                m.ox = x; m.oy = eye[1] + 0.4f; m.oz = z
                m.outMs = 1300
            }
            plan == HuntFigures.Plan.SWIMMER || underwater -> {
                m.from = From.WATER
                val top = if (underwater) eye[1] - 0.2f else WorldLand.WATER - 0.15f
                m.sx = x; m.sy = top - 2.2f; m.sz = z
                m.ox = x; m.oy = top; m.oz = z
                m.outMs = 1100
            }
            Places.tunnelAt(land.places, z) != null -> {
                m.from = From.ROOF
                m.sx = x; m.sy = ground + Places.TUNNEL_R + 0.6f; m.sz = z
                m.ox = x; m.oy = ground; m.oz = z
                m.outMs = 600
            }
            else -> {
                val bridge = bridgeNear(land, eye[2] + 8f, eye[2] + 28f)
                val tree = if (bridge == null) hidingPlace(land, x, eye[2] + 12f, eye[2] + 26f) else null
                when {
                    bridge != null && (i == 0 || rnd.nextBoolean()) -> {
                        // Up over the bridge's side, from the river below.
                        m.from = From.BRIDGE
                        z = (bridge.z0 + 1f + rnd.nextFloat() * (bridge.z1 - bridge.z0 - 2f).coerceAtLeast(0f)).coerceAtLeast(eye[2] + 8f)
                        val side = if (x >= land.centerAt(z)) 1f else -1f
                        x = land.centerAt(z) + side * 2.6f
                        m.sx = x + side * 0.4f; m.sy = bridge.level - 2.3f; m.sz = z
                        m.ox = land.centerAt(z) + side * 1.6f; m.oy = bridge.level; m.oz = z
                        m.outMs = 1400
                    }
                    tree != null -> {
                        // Behind a tree or a house, then a step out to one side.
                        m.from = From.TREE
                        val (tx, tz, r) = tree
                        val side = if (x >= tx) 1f else -1f
                        m.sx = tx; m.sz = tz + r + 0.35f; m.sy = groundAt(land, m.sx, m.sz)
                        m.ox = tx + side * (r + 0.9f); m.oz = tz + r * 0.2f; m.oy = groundAt(land, m.ox, m.oz)
                        m.outMs = if (e.kind == TvGame.LEAPER) 500 else 900
                    }
                    e.kind == TvGame.LEAPER -> {
                        m.from = From.GROUND
                        m.sx = x; m.sy = ground - 1.8f * kind.size; m.sz = z
                        m.ox = x; m.oy = ground; m.oz = z
                        m.outMs = 700
                    }
                    else -> {
                        // From off the way, out of sight to one side.
                        m.from = From.SIDE
                        val side = if (x >= land.centerAt(z)) 1f else -1f
                        m.sx = land.centerAt(z) + side * (9f + rnd.nextFloat() * 3f); m.sz = z; m.sy = groundAt(land, m.sx, m.sz)
                        m.ox = x; m.oz = z - 2f; m.oy = groundAt(land, m.ox, m.oz)
                        m.outMs = 1600
                    }
                }
            }
        }
        m.x = m.sx; m.y = m.sy; m.z = m.sz
        m.yaw = atan2(eye[0] - m.x, eye[2] - m.z)
        m.t = rnd.nextFloat() * 10f
        mobs += m
    }

    /** A tree or a house standing off the way near [x], between rows [z0] and [z1]: x, z, how far out it reaches. */
    private fun hidingPlace(land: WorldLand, x: Float, z0: Float, z1: Float): Triple<Float, Float, Float>? {
        val f = runCatching { Props.footprints(land, z0.toInt(), z1.toInt()) }.getOrNull() ?: return null
        var best: Triple<Float, Float, Float>? = null
        var bestD = 7f
        var i = 0
        while (i + 2 < f.size) {
            val px = f[i]; val pz = f[i + 1]; val r = f[i + 2]
            val off = abs(px - land.centerAt(pz))
            if (r in 0.3f..3.5f && off > 1.8f + r && off < 11f) {
                val d = abs(px - x) + rnd.nextFloat() * 1.5f
                if (d < bestD) { bestD = d; best = Triple(px, pz, r) }
            }
            i += 3
        }
        return best
    }

    private fun spawnBoss(land: WorldLand, eye: FloatArray, e: TvGame.Event, nowMs: Long) {
        val kind = kinds.getOrNull(3) ?: return
        val hp = (e.count * 0.6f).toInt().coerceAtLeast(20)
        val m = Mob(kind, 3, HuntFigures.rigOf(kind), POINTS[3], hp, true)
        val z = eye[2] + 24f
        val x = land.centerAt(z)
        val g = groundAt(land, x, z)
        val air = kind.plan == HuntFigures.Plan.FLYER || kind.plan == HuntFigures.Plan.FLOATER || kind.plan == HuntFigures.Plan.SWIMMER || eye[1] < WorldLand.WATER - 0.2f
        m.from = if (air) From.SKY else From.GROUND
        m.sx = x; m.sz = z + 4f; m.sy = if (air) eye[1] + 9f else g - 2.6f * kind.size
        m.ox = x; m.oz = z; m.oy = if (air) eye[1] + 0.8f else g
        m.outMs = 2200
        m.waitUntil = nowMs + 300
        m.x = m.sx; m.y = m.sy; m.z = m.sz
        m.yaw = atan2(eye[0] - m.x, eye[2] - m.z)
        mobs += m
        events += Pending(BOSS_COME, 255, x, m.oy + 1f, z, 0)
    }

    private fun stepMobs(land: WorldLand, eye: FloatArray, ahX: Float, ahZ: Float, playing: Boolean, nowMs: Long, dt: Float) {
        // (Attacca paused: the game waits too.)
        if (!playing) return
        val travel = WorldLand.BLOCKS_PER_SECOND
        val it = mobs.iterator()
        while (it.hasNext()) {
            val m = it.next()
            m.t += dt
            if (!m.alive) {
                val d = (nowMs - m.dyingAt) / DYING_MS.toFloat()
                if (d >= 1f) { it.remove(); continue }
                if (m.from == From.SKY || m.from == From.WATER) m.y -= dt * 2.5f else m.y -= dt * 0.4f * d
                continue
            }
            // Left behind: gone.
            if (m.z < eye[2] - 6f) { it.remove(); continue }
            if (!m.out) {
                if (nowMs < m.waitUntil) { m.moving = 0f; m.yaw = atan2(eye[0] - m.x, eye[2] - m.z); continue }
                if (m.outAt == 0L) {
                    m.outAt = nowMs
                    if (!m.groaned && nowMs - groanAt > 700) { m.groaned = true; groanAt = nowMs; events += Pending(GROAN, 255, m.x, m.y + 1f, m.z, m.index) }
                }
                val k = ((nowMs - m.outAt) / m.outMs.toFloat()).coerceIn(0f, 1f)
                val e = k * k * (3 - 2 * k)
                m.x = m.sx + (m.ox - m.sx) * e
                m.z = m.sz + (m.oz - m.sz) * e
                m.y = when (m.from) {
                    // Up the side and over (a hand over the rail, then the rest).
                    From.BRIDGE -> m.sy + (m.oy - m.sy) * (if (k < 0.7f) k / 0.7f else 1f)
                    From.GROUND -> m.sy + (m.oy - m.sy) * e + (if (m.index == 2) sin(k * Math.PI.toFloat()) * 1.2f else 0f)
                    From.ROOF -> m.sy + (m.oy - m.sy) * (k * k)
                    else -> m.sy + (m.oy - m.sy) * e
                }
                m.moving = if (m.from == From.TREE || m.from == From.SIDE) 1f else 0.5f
                m.yaw = atan2(eye[0] - m.x, eye[2] - m.z)
                if (k >= 1f) { m.out = true; m.nextAttack = nowMs + 900 }
                continue
            }
            // At the traveller: a little ahead of the eyes, each to its side; the boss farther.
            val reach = if (m.boss) 4.5f else 2.1f + HuntFigures.reachOf(m.kind) * 0.5f
            val side = m.spread.coerceIn(-1.4f, 1.4f)
            val gx = eye[0] + ahX * reach + ahZ * side
            val gz = eye[2] + ahZ * reach - ahX * side
            val dx = gx - m.x
            val dz = gz - m.z
            val d = sqrt(dx * dx + dz * dz)
            val speed = travel + when (m.index) { 1 -> 4.2f; 2 -> 3.2f; 3 -> 1.3f; else -> 1.8f } * (0.8f + 0.4f * min(1f, m.t / 6f))
            val step = min(d, speed * dt)
            if (d > 1e-3f) { m.x += dx / d * step; m.z += dz / d * step }
            m.moving = if (d > 0.4f) 1f else 0.2f
            val air = m.from == From.SKY || (m.from == From.WATER && eye[1] < WorldLand.WATER - 0.2f)
            val goalY = when {
                air -> eye[1] + (if (m.boss) 0.8f else -0.1f) + 0.25f * sin(m.t * 2.3f)
                m.from == From.WATER && m.kind.plan == HuntFigures.Plan.SWIMMER && land.heightAt(m.x, m.z) < WorldLand.WATER - 0.3f -> WorldLand.WATER - 0.15f
                else -> groundAt(land, m.x, m.z)
            }
            m.y += (goalY - m.y) * min(1f, dt * 6f)
            m.yaw = atan2(eye[0] - m.x, eye[2] - m.z)
            // Close enough: a blow now and then.
            if (d < 0.8f && downAt == 0L && nowMs >= m.nextAttack) {
                m.attackAt = nowMs
                m.struck = false
                m.nextAttack = nowMs + if (m.boss) 2200L else 1600L + rnd.nextInt(400)
            }
            if (!m.struck && nowMs - m.attackAt > ATTACK_HIT_MS) {
                m.struck = true
                for ((n, p) in players.withIndex()) if (p.present && p.hp > 0) {
                    p.hp = max(0, p.hp - 1)
                    events += Pending(HURT, n, 0.5f, 0.5f, 0f, p.hp, screen = true)
                }
            }
        }
    }

    private fun stepThings(land: WorldLand, eye: FloatArray, playing: Boolean, nowMs: Long, dt: Float) {
        val it = things.iterator()
        while (it.hasNext()) {
            val th = it.next()
            th.spin += dt * 1.6f
            if (th.kind == ThingKind.SIGN) {
                // The ways on stay ahead, waiting to be chosen.
                th.z = max(th.z, eye[2] + 9f)
                val off = when (th.way?.kind) { TvGame.CALMER -> -2.4f; TvGame.FIERCER -> 2.4f; else -> 0f }
                th.x = land.centerAt(th.z) + off
                th.y = groundAt(land, th.x, th.z)
            }
            if (th.kind == ThingKind.KIT) th.y += (eye[1] + 0.15f + 0.15f * sin(th.spin * 2f) - th.y) * min(1f, dt * 2f)
            if (th.gone || th.z < eye[2] - 3f) it.remove()
        }
        val b = bits.iterator()
        while (b.hasNext()) {
            val x = b.next()
            if (nowMs - x.born > x.life) { b.remove(); continue }
            x.x += x.vx * dt; x.y += x.vy * dt; x.z += x.vz * dt
            x.vy -= 9f * dt
        }
    }

    private fun stepShots(nowMs: Long, dt: Float) {
        for (f in flights) if (!f.done && nowMs - f.born >= f.ms) {
            f.done = true
            f.hit?.invoke()
        }
        flights.removeAll { it.done && nowMs - it.born > it.ms + (if (it.beam) BEAM_MS else 0L) }
    }

    // ---------- Shots ----------

    private fun doCommands(nowMs: Long, land: WorldLand) {
        while (true) {
            val line = commands.poll() ?: break
            val w = line.split(' ')
            val n = w.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..1 }
            when (w[0]) {
                "bases" -> bases = w.getOrNull(1) == "1"
                "aim" -> if (n != null) players[n].let { p ->
                    p.aimX = w.getOrNull(2)?.toFloatOrNull()?.coerceIn(-0.2f, 1.2f) ?: p.aimX
                    p.aimY = w.getOrNull(3)?.toFloatOrNull()?.coerceIn(-0.2f, 1.2f) ?: p.aimY
                    p.aimAt = nowMs
                }
                "reload" -> if (n != null) reload(n, nowMs)
                "join" -> if (n != null) players[n].let { p ->
                    if (!p.present || (p.hp == 0 && players[1 - n].let { o -> o.present && o.hp > 0 })) { p.present = true; p.hp = MAX_HP; p.ammo = weapon.rounds }
                }
                "shot" -> if (n != null) {
                    val x = w.getOrNull(2)?.toFloatOrNull() ?: continue
                    val y = w.getOrNull(3)?.toFloatOrNull() ?: continue
                    val at = w.getOrNull(4)?.toLongOrNull()?.toInt() ?: -1
                    shoot(n, x, y, at, nowMs, land)
                }
            }
        }
        for (p in players) if (p.reloadUntil != 0L && nowMs >= p.reloadUntil) { p.reloadUntil = 0L; p.ammo = weapon.rounds }
    }

    private fun reload(n: Int, nowMs: Long) {
        val p = players[n]
        if (!p.present || p.hp == 0 || p.reloadUntil != 0L || p.ammo == weapon.rounds) return
        p.reloadUntil = nowMs + weapon.reloadMs
        events += Pending(RELOAD, n, p.muzzleX, p.muzzleY, 0f, 0, screen = true)
    }

    private fun shoot(n: Int, sx: Float, sy: Float, at: Int, nowMs: Long, land: WorldLand) {
        val p = players[n]
        if (!p.present) { p.present = true; p.hp = MAX_HP; p.ammo = weapon.rounds }
        if (p.hp == 0 || downAt != 0L) return
        p.aimX = sx; p.aimY = sy; p.aimAt = nowMs
        if (p.reloadUntil != 0L) return
        if (p.ammo <= 0) {
            events += Pending(EMPTY, n, sx, sy, 0f, 0, screen = true)
            reload(n, nowMs)
            return
        }
        p.ammo--
        p.shotAt = nowMs
        events += Pending(SHOT, n, sx, sy, 0f, weapon.ordinal, screen = true)
        // What was at that place on the picture the TV showed then: the nearest.
        val frame = shown.minByOrNull { if (at < 0) -it.stamp.toLong() else abs(it.stamp.toLong() - at) } ?: return
        var best: Target? = null
        var bestW = Float.MAX_VALUE
        for (tg in frame.targets) {
            val cw = frame.vp[3] * tg.x + frame.vp[7] * tg.y + frame.vp[11] * tg.z + frame.vp[15]
            if (cw < 0.3f) continue
            val cx = (frame.vp[0] * tg.x + frame.vp[4] * tg.y + frame.vp[8] * tg.z + frame.vp[12]) / cw
            val cy = (frame.vp[1] * tg.x + frame.vp[5] * tg.y + frame.vp[9] * tg.z + frame.vp[13]) / cw
            val px = (cx + 1f) / 2f
            val py = (1f - cy) / 2f
            val ry = tg.r * frame.fy / cw / 2f * LENIENT
            val rx = ry / frame.aspect
            val ex = (sx - px) / rx
            val ey = (sy - py) / ry
            if (ex * ex + ey * ey <= 1f && cw < bestW) { bestW = cw; best = tg }
        }
        val m0 = p.muzzle
        val hitAt: FloatArray
        val target = best
        if (target != null) {
            val what = target.what
            hitAt = when (what) {
                is Mob -> floatArrayOf(what.x, what.y + HuntFigures.middleOf(what.kind), what.z)
                is Thing -> floatArrayOf(what.x, what.y + (if (what.kind == ThingKind.SIGN) 2.1f else 0.45f), what.z)
                else -> floatArrayOf(target.x, target.y, target.z)
            }
        } else {
            // A miss: on along where it was aimed.
            val ray = rayOf(sx, sy)
            hitAt = floatArrayOf(m0[0] + ray[0] * 40f, m0[1] + ray[1] * 40f, m0[2] + ray[2] * 40f)
        }
        val dx = hitAt[0] - m0[0]; val dy = hitAt[1] - m0[1]; val dz = hitAt[2] - m0[2]
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val speed = HuntFigures.shotSpeed(weapon)
        val ms = if (speed > 0f) (dist / speed * 1000f).toLong().coerceIn(30L, 1500L) else 0L
        val hit: (() -> Unit)? = target?.let { tg -> { hitWith(n, tg.what, nowMs, land) } }
        flights += Flight(m0[0], m0[1], m0[2], hitAt[0], hitAt[1], hitAt[2], nowMs, ms, HuntFigures.shotColour(weapon), speed == 0f, hit)
        if (ms == 0L) stepShots(nowMs, 0f)
    }

    private val damage get() = when (weapon) {
        HuntFigures.Weapon.TORPEDO -> 3
        HuntFigures.Weapon.RIFLE, HuntFigures.Weapon.HARPOON, HuntFigures.Weapon.CROSSBOW -> 2
        else -> 1
    }

    private fun hitWith(n: Int, what: Any, nowMs: Long, land: WorldLand) {
        val p = players[n]
        when (what) {
            is Mob -> {
                if (!what.alive) return
                what.hp -= damage
                val mid = HuntFigures.middleOf(what.kind)
                sparks(what.x, what.y + mid, what.z, what.kind.eyes, 4, nowMs, true)
                if (what.hp <= 0) {
                    what.dyingAt = nowMs
                    p.score += what.points
                    events += Pending(KILL, n, what.x, what.y + mid, what.z, what.points)
                    sparks(what.x, what.y + mid, what.z, what.kind.body, 8, nowMs, false)
                    if (what.boss) events += Pending(BOSS_DOWN, n, what.x, what.y + mid, what.z, what.points)
                } else events += Pending(HIT, n, what.x, what.y + mid, what.z, what.hp)
            }
            is Thing -> {
                if (what.gone) return
                when (what.kind) {
                    ThingKind.KIT -> {
                        what.gone = true
                        for (q in players) if (q.present && q.hp > 0) q.hp = min(MAX_HP, q.hp + 2)
                        events += Pending(KIT, n, what.x, what.y, what.z, 2)
                        sparks(what.x, what.y, what.z, 0xFFFF4040.toInt(), 6, nowMs, true)
                    }
                    ThingKind.SIGN -> {
                        val way = what.way ?: return
                        what.gone = true
                        for (o in things) if (o.kind == ThingKind.SIGN) o.gone = true
                        events += Pending(WAY, n, what.x, what.y + 2.1f, what.z, way.offset)
                        sparks(what.x, what.y + 2.1f, what.z, 0xFFFFF0A0.toInt(), 10, nowMs, true)
                    }
                    ThingKind.CRATE, ThingKind.BARREL -> {
                        what.gone = true
                        events += Pending(BREAK, n, what.x, what.y + 0.5f, what.z, 0)
                        sparks(what.x, what.y + 0.5f, what.z, if (what.kind == ThingKind.CRATE) 0xFFA87848.toInt() else 0xFF6A5A3A.toInt(), 10, nowMs, false)
                        val r = rnd.nextFloat()
                        if (what.kind == ThingKind.CRATE && r < 0.25f) {
                            for (q in players) if (q.present && q.hp > 0) q.hp = min(MAX_HP, q.hp + 1)
                            events += Pending(KIT, n, what.x, what.y + 0.5f, what.z, 1)
                        } else if (r < 0.6f) {
                            p.score += 500
                            events += Pending(KILL, n, what.x, what.y + 0.5f, what.z, 500)
                        }
                    }
                    ThingKind.RED -> {
                        what.gone = true
                        events += Pending(BOOM, n, what.x, what.y + 0.5f, what.z, 0)
                        sparks(what.x, what.y + 0.6f, what.z, 0xFFFFA020.toInt(), 16, nowMs, true)
                        for (m in mobs) if (m.alive && !m.boss) {
                            val dx = m.x - what.x; val dz = m.z - what.z
                            if (dx * dx + dz * dz < BOOM_R * BOOM_R) {
                                m.dyingAt = nowMs
                                p.score += m.points
                                events += Pending(KILL, n, m.x, m.y + 1f, m.z, m.points)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun sparks(x: Float, y: Float, z: Float, c: Int, count: Int, nowMs: Long, glowing: Boolean) {
        val rig = HuntFigures.bitRig(c, glowing)
        for (i in 0 until count) {
            val a = rnd.nextFloat() * 6.283f
            val s = 1.5f + rnd.nextFloat() * 2.5f
            bits += Bit(x, y, z, cos(a) * s, 1.5f + rnd.nextFloat() * 3f, sin(a) * s, nowMs, rig, 0.08f + rnd.nextFloat() * 0.08f, 500L + rnd.nextInt(300))
        }
        while (bits.size > 120) bits.removeAt(0)
    }

    // ---------- Drawing ----------

    private var camX = FloatArray(3)
    private var camY = FloatArray(3)
    private var camZ = FloatArray(3)
    private var tanY = 0.5f
    private var tanX = 0.8f

    /** The direction from the eye through a place on the picture (0 … 1). */
    private fun rayOf(sx: Float, sy: Float): FloatArray {
        // camX points to the picture's left.
        val a = -(sx - 0.5f) * 2f * tanX
        val b = -(sy - 0.5f) * 2f * tanY
        val r = FloatArray(3) { camZ[it] + camX[it] * a + camY[it] * b }
        val l = sqrt(r[0] * r[0] + r[1] * r[1] + r[2] * r[2])
        for (i in 0..2) r[i] /= l
        return r
    }

    private fun drawAll(eye: FloatArray, at: FloatArray, fovY: Float, aspect: Float, nowMs: Long, draws: MutableList<Draw>) {
        // The camera's own axes: forward, up, and to the picture's left (up × forward).
        for (i in 0..2) camZ[i] = at[i] - eye[i]
        norm(camZ)
        camX[0] = camZ[2]; camX[1] = 0f; camX[2] = -camZ[0]
        norm(camX)
        camY[0] = camZ[1] * camX[2] - camZ[2] * camX[1]
        camY[1] = camZ[2] * camX[0] - camZ[0] * camX[2]
        camY[2] = camZ[0] * camX[1] - camZ[1] * camX[0]
        tanY = tan(fovY / 2f)
        tanX = tanY * aspect

        for (m in mobs) {
            val dying = if (m.alive) 0f else ((nowMs - m.dyingAt) / DYING_MS.toFloat()).coerceIn(0f, 1f)
            val attack = if (m.alive && nowMs - m.attackAt < ATTACK_MS) sin((nowMs - m.attackAt) / ATTACK_MS.toFloat() * Math.PI.toFloat()) else 0f
            HuntFigures.pose(m.kind.plan, m.t, m.moving, attack, dying, m.pose)
            val alpha = m.kind.alpha * (if (dying > 0.5f) 1f - (dying - 0.5f) * 2f else 1f)
            val lean = if (m.from == From.BRIDGE && !m.out) -0.5f else 0f
            draws += Draw(m.rig, Mat4.model(m.x, m.y, m.z, m.yaw, lean), m.pose, alpha)
        }
        for (th in things) {
            val (rig, y, yaw) = when (th.kind) {
                ThingKind.KIT -> Triple(HuntFigures.kit, th.y, th.spin)
                ThingKind.CRATE -> Triple(HuntFigures.crate, th.y, th.spin)
                ThingKind.BARREL -> Triple(HuntFigures.barrel, th.y, th.spin)
                ThingKind.RED -> Triple(HuntFigures.redBarrel, th.y, th.spin)
                ThingKind.SIGN -> Triple(HuntFigures.signRig(th.way?.kind ?: TvGame.ONWARD), th.y, atan2(eye[0] - th.x, eye[2] - th.z))
            }
            draws += Draw(rig, Mat4.model(th.x, y, th.z, yaw), STILL)
        }
        for (b in bits) {
            val k = 1f - (nowMs - b.born).toFloat() / b.life
            draws += Draw(b.rig, Mat4.model(b.x, b.y, b.z, 0f, 0f, b.size * (0.4f + 0.6f * k)), STILL)
        }

        // The weapons before the eyes: the first player's on the right, the second's on the left, pointing where each aims.
        for ((n, p) in players.withIndex()) {
            if (!p.present) continue
            val side = if (n == 0) -1f else 1f
            val since = nowMs - p.aimAt
            val ease = if (since > 1500) ((since - 1500) / 1500f).coerceIn(0f, 1f) else 0f
            val ax = p.aimX + (0.5f - side * -0.08f - p.aimX) * ease
            val ay = p.aimY + (0.55f - p.aimY) * ease
            val dir = rayOf(ax.coerceIn(0f, 1f), ay.coerceIn(0f, 1f))
            val recoil = ((nowMs - p.shotAt) / RECOIL_MS.toFloat()).let { if (it in 0f..1f) 1f - it else 0f }
            val reloading = if (p.reloadUntil != 0L) 1f else 0f
            val down = if (p.hp == 0) 1f else 0f
            // Its own axes: forward along the aim, a little up when it kicks, down while reloading.
            val zf = FloatArray(3) { dir[it] + camY[it] * (0.12f * recoil - 0.5f * reloading - 0.9f * down) }
            norm(zf)
            val xf = floatArrayOf(camY[1] * zf[2] - camY[2] * zf[1], camY[2] * zf[0] - camY[0] * zf[2], camY[0] * zf[1] - camY[1] * zf[0])
            norm(xf)
            val yf = floatArrayOf(zf[1] * xf[2] - zf[2] * xf[1], zf[2] * xf[0] - zf[0] * xf[2], zf[0] * xf[1] - zf[1] * xf[0])
            val back = 0.12f * recoil
            val tx = eye[0] + camZ[0] * (0.58f - back) + camY[0] * (-0.26f - 0.1f * reloading) + camX[0] * side * 0.24f
            val ty = eye[1] + camZ[1] * (0.58f - back) + camY[1] * (-0.26f - 0.1f * reloading) + camX[1] * side * 0.24f
            val tz = eye[2] + camZ[2] * (0.58f - back) + camY[2] * (-0.26f - 0.1f * reloading) + camX[2] * side * 0.24f
            val base = floatArrayOf(
                xf[0], xf[1], xf[2], 0f,
                yf[0], yf[1], yf[2], 0f,
                zf[0], zf[1], zf[2], 0f,
                tx, ty, tz, 1f,
            )
            val muzzle = HuntFigures.muzzleOf(weapon)
            p.muzzle[0] = tx + zf[0] * muzzle; p.muzzle[1] = ty + zf[1] * muzzle; p.muzzle[2] = tz + zf[2] * muzzle
            weaponPose.reset()
            weaponPose.pitch[1] = -0.5f * recoil
            draws += Draw(HuntFigures.weaponRig(weapon), base, weaponPose)
        }

        // The shots on their way: a beam (a laser's, a moment), a streak, or what flies.
        for (f in flights) {
            val k = if (f.ms == 0L) 1f else ((nowMs - f.born) / f.ms.toFloat()).coerceIn(0f, 1f)
            if (f.beam) {
                if (nowMs - f.born > BEAM_MS) continue
                beam(f.x0, f.y0, f.z0, f.x1, f.y1, f.z1, 0.025f, f.colour, draws)
            } else if (!f.done) {
                val x = f.x0 + (f.x1 - f.x0) * k; val y = f.y0 + (f.y1 - f.y0) * k; val z = f.z0 + (f.z1 - f.z0) * k
                val tail = 0.08f
                val k0 = (k - tail).coerceAtLeast(0f)
                beam(f.x0 + (f.x1 - f.x0) * k0, f.y0 + (f.y1 - f.y0) * k0, f.z0 + (f.z1 - f.z0) * k0, x, y, z, 0.03f, f.colour, draws)
                draws += Draw(HuntFigures.bitRig(f.colour, true), Mat4.model(x, y, z, 0f, 0f, 0.09f), STILL)
            }
        }
    }

    /** A glowing bar from one point to another. */
    private fun beam(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, r: Float, c: Int, draws: MutableList<Draw>) {
        val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1e-3f) return
        val z = floatArrayOf(dx / len, dy / len, dz / len)
        val up = if (abs(z[1]) < 0.9f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
        val x = floatArrayOf(up[1] * z[2] - up[2] * z[1], up[2] * z[0] - up[0] * z[2], up[0] * z[1] - up[1] * z[0])
        norm(x)
        val y = floatArrayOf(z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0])
        val s = r * 2f
        val m = floatArrayOf(
            x[0] * s, x[1] * s, x[2] * s, 0f,
            y[0] * s, y[1] * s, y[2] * s, 0f,
            z[0] * len, z[1] * len, z[2] * len, 0f,
            x0, y0, z0, 1f,
        )
        draws += Draw(HuntFigures.beamRig(c), m, STILL)
    }

    private fun norm(v: FloatArray) {
        val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).coerceAtLeast(1e-6f)
        v[0] /= l; v[1] /= l; v[2] /= l
    }

    private fun project(vp: FloatArray, x: Float, y: Float, z: Float): FloatArray? {
        val cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
        if (cw <= 0.01f) return null
        val cx = (vp[0] * x + vp[4] * y + vp[8] * z + vp[12]) / cw
        val cy = (vp[1] * x + vp[5] * y + vp[9] * z + vp[13]) / cw
        return floatArrayOf((cx + 1f) / 2f, (1f - cy) / 2f)
    }

    /** Where to go back to, held: as loud as now, whole sixteen beats back, well before the end. */
    private fun holdTarget(plan: TvGame.Plan, t: Double): Long {
        val beat = 60_000.0 / bpm
        val bar = beat * 16
        fun loud(ms: Double): Float {
            val i = (ms / TvGame.LOUD_STEP_MS).toInt().coerceIn(0, max(0, plan.loudness.size - 1))
            return if (plan.loudness.isEmpty()) 0.5f else (plan.loudness[i].toInt() and 0xFF) / 255f
        }
        val here = loud(t)
        var best = plan.lengthMs / 3.0
        var bestScore = 9f
        var s = t - bar
        while (s > 12_000) {
            if (s < plan.lengthMs - 30_000) {
                val score = abs(loud(s) - here) + if (s > plan.lengthMs * 0.8) 0.3f else 0f
                if (score < bestScore) { bestScore = score; best = s }
            }
            s -= bar
        }
        return best.toLong().coerceAtLeast(0L)
    }

    // ---------- The message ----------

    /** [HUNT], with what happened since the last; [vp] the frame's camera (for where on the picture). */
    fun message(): ByteArray = TvWorld.message(HUNT) {
        writeByte(VERSION)
        val boss = mobs.firstOrNull { it.boss && it.alive }
        writeByte((if (bases) 1 else 0) or (if (boss != null) 2 else 0))
        writeByte(weapon.ordinal)
        for (p in players) {
            writeByte(if (p.present) 1 else 0)
            writeByte(p.hp)
            writeByte(MAX_HP)
            writeByte(p.ammo)
            writeByte(weapon.rounds)
            writeByte(if (p.reloadUntil != 0L) 1 else 0)
            writeInt(p.score)
            writeFloat(p.muzzleX)
            writeFloat(p.muzzleY)
        }
        writeByte(if (boss != null) (boss.hp.toFloat() / boss.maxHp * 255f).toInt().coerceIn(1, 255) else 0)
        val list = events.take(40)
        events.clear()
        writeByte(list.size)
        for (e in list) writeEvent(e)
    }

    private fun DataOutputStream.writeEvent(e: Pending) {
        writeByte(e.kind)
        writeByte(e.player)
        val s = if (e.screen) floatArrayOf(e.x, e.y) else project(lastVp, e.x, e.y, e.z) ?: floatArrayOf(-1f, -1f)
        writeFloat(s[0])
        writeFloat(s[1])
        writeInt(e.value)
    }

    companion object {
        const val HUNT = 11
        const val VERSION = 1

        const val SHOT = 1
        const val EMPTY = 2
        const val RELOAD = 3
        const val HIT = 4
        const val KILL = 5
        const val HURT = 6
        const val KIT = 7
        const val BOOM = 8
        const val BREAK = 9
        const val BOSS_COME = 10
        const val BOSS_DOWN = 11
        const val LEVEL_DOWN = 12
        const val GROAN = 13
        const val WAY = 14
        const val HOLD = 15

        const val MAX_HP = 5

        /** A creature comes out this long before its moment in the plan (to be at the traveller then). */
        const val LEAD_MS = 2500L
        private const val HISTORY = 30
        private const val LENIENT = 1.2f
        private const val DYING_MS = 700L
        private const val ATTACK_MS = 450L
        private const val ATTACK_HIT_MS = 260L
        private const val RECOIL_MS = 160L
        private const val BEAM_MS = 120L
        private const val CRATE_EVERY_MS = 18_000L
        private const val BOOM_R = 6f
        private val POINTS = intArrayOf(100, 150, 200, 2000)
        private val STILL = Pose(1)
    }
}
