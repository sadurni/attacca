package com.sadurni.attacca.tv

import com.sadurni.attacca.diorama.SongLook
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.diorama.World
import com.sadurni.attacca.world.Cast
import com.sadurni.attacca.world.Draw
import com.sadurni.attacca.world.LandMesher
import com.sadurni.attacca.world.Mat4
import com.sadurni.attacca.world.Mesh
import com.sadurni.attacca.world.Props
import com.sadurni.attacca.world.WorldCamera
import com.sadurni.attacca.world.WorldLand
import com.sadurni.attacca.world.blob
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Attacca World for a TV that draws it itself (Attacca TV on a Wii): the same land, figures, camera
 * and light as the phone's and the computer's, worked out here, and sent as what the TV's graphics
 * need: each piece of land and each figure's parts once ([LAND], [FIGURE]; [DROP] when no longer
 * needed), then for each frame only the camera, the light, the sky and where each part is ([FRAME]).
 *
 * Messages (big-endian, as the Wii reads them), over a stream (TCP, [TvProtocol.WORLD_PORT]): length
 * of the rest (u32), type (u8), then:
 * - [LAND]: id (u32), z of its start (f32), points (u16): x, y, and z from its start (s16, hundredths)
 *   and r, g, b, glow (u8) each; triangles (u16): three point numbers (u16) each. Its colours are
 *   already lit (the land's light where it is). Made as the far land is (a TV shows no more).
 * - [FIGURE]: id (u32), size (f32: its corners' farthest reach), corners (u32): x, y, z (s16, of the
 *   size), r, g, b, glow (u8), normal (s8 × 3, 1 free) each, three corners a triangle. Lit by the TV
 *   with the frame's light (but glowing corners).
 * - [DROP]: id (u32).
 * - [FRAME]: eye x, y, z, look-at x, y, z, field of view (degrees), near, far; sun direction (3), sun
 *   light (3), sky light (3), brightness; haze colour (3), haze from, haze to; sky top (3), sky
 *   bottom (3); the sun on the screen x, y (0 … 1, or -1), its colour (3), night (all f32); land pieces
 *   (u16): id (u32), z shift (f32); parts (u16): id (u32), alpha (f32), place (3 × 4 f32, by rows).
 *
 * A TV that says it reads [version] 2 or later ("ATVW <width> <height> 2") is sent less, smoothly:
 * - the land and the figures deflated ([PACKED]: the length unpacked (u32), then raw deflate data of
 *   the message's type and the rest), and with the drops in one queue, sent a little each frame
 *   ([bulkBytes]), a message larger than what is left in slices ([SLICE]: whole length (u32),
 *   where this slice starts in it (u32), its bytes), so that frames never wait behind them;
 * - [FRAME2] instead of [FRAME], [frameMs] apart (fewer: the TV moves between them): when it was
 *   made (u32 ms, this side's clock), the same 36 numbers and land pieces, then parts (u16), the
 *   largest turning number (f32), and each part: id (u32), alpha (u8, of 255), its turn (3 × 3
 *   s16, by rows, of that largest number), where it is from the eye (3 × s16, hundredths);
 * - after each frame, [SKY]: rain, snow (f32, 0 … 1), a star on the screen x, y (f32, 0 … 1, or -1),
 *   a show in the sky (u8), the festive day (u8, its order + 1, or 0);
 * - the land farther than [FAR_STEP_FROM] coarser (its haze hides it), made finer as it comes near;
 * - playing Attacca'em'up in the World ([hunting]): [TvHunt.HUNT] after [SKY];
 * - to a TV that lifts its land with the beat ([swelling], "S" in what it shows), after each frame,
 *   [SWELL]: how the beat lifts the land, as the computer's World draws it
 *   ([com.sadurni.attacca.world.Swell]): the frame's time (u32 ms), the beat's pulse and the
 *   traveller's row z (f32), then [RINGS] rings each x, z (f32), when it started (u32 ms, this side's
 *   clock) and its strength (f32, 0 none). The figures come already lifted by the rings alone (not
 *   by the pulse, which lifts only the computer's hills); the TV lifts its land by the rings.
 *
 * Adapted from the computer's Attacca World (its picture-less half); one instance per TV, from one
 * thread at a time ([frame]).
 */
class TvWorld(val version: Int = 1) {

    /** How long between frames for this TV. */
    val frameMs: Long get() = if (version >= 2) 50L else 40L

    /** How much of the land, figures and drops goes with each frame (version 2), in bytes; the sender may change it to fit its network. */
    @Volatile var bulkBytes = 12 * 1024

    private val bulk = ArrayDeque<ByteArray>()
    private var sending: ByteArray? = null
    private var sentAt = 0
    private val bornNs = System.nanoTime()

    /** Bytes still waiting to go (version 2). */
    val waiting: Int get() = bulk.sumOf { it.size } + ((sending?.size ?: 0) - sentAt).coerceAtLeast(0)

    /** What plays, as the player tells it. */
    class Input {
        @Volatile var songId: String? = null
        @Volatile var look: SongLook? = null
        @Volatile var wave: SongWave? = null
        @Volatile var peakMs: Double = -1.0
        @Volatile var positionMs: Long = 0L
        @Volatile var positionFor: String? = null
        @Volatile var positionAtNs: Long = 0L
        @Volatile var playing: Boolean = false
        @Volatile var heard: Boolean = false
        val levels = FloatArray(3)
        @Volatile var sectioned: Boolean = true
        @Volatile var nextLook: SongLook? = null
        @Volatile var hasNext: Boolean = false
        @Volatile var originMs: Double = 0.0
        @Volatile var festive: com.sadurni.attacca.festive.Festivity? = null
        @Volatile var kings: Boolean = false
        @Volatile var vikram: Boolean = false
        /** For the game ([hunting]): the title as the state says it, the song's length as played, the ways on (by bases). */
        @Volatile var title: String = ""
        @Volatile var lengthMs: Long = 0L
        @Volatile var ways: List<TvGame.Path> = emptyList()
    }

    val input = Input()

    /**
     * Attacca'em'up in the World (the TV's line says "H"): seen through the traveller's eyes, the
     * game's creatures and shots among the figures, and [TvHunt.HUNT] after each frame.
     */
    @Volatile var hunting = false

    /** The TV lifts its land with the beat's rings ("S" in what it shows): [SWELL] after each frame. */
    @Volatile var swelling = false

    /** The game's own (see [TvHunt]). */
    val hunt = TvHunt()

    /** A line of the game from the TV ("shot p x y t" …), see [TvHunt.command]. */
    fun command(line: String) = hunt.command(line)
    private val camera = WorldCamera()

    private var land: WorldLand? = null
    private var landFor: Triple<String?, SongLook?, SongWave?>? = null
    private var cast: Cast? = null
    private var person = 0
    private var lastTz = 0f
    private var posMs = 0.0
    private var lastFrameNs = 0L
    private var level = 0.5f
    private var slowLevel = 0f
    private var pulse = 0f
    private var openness = 1f
    private var openTarget = 1f
    private var openAt = 0L
    private var extras: com.sadurni.attacca.world.Extras? = null
    private var oldCast: Cast? = null
    private var oldDz = 0f
    private var arrivedOn = false
    private var sightAt = 0L
    private var sight: FloatArray? = null
    private var placeGuardUntil = 0L
    private var beatGrid = -1L

    // The rings a strong beat sends over the land ([SWELL]): x, z, seconds since, strength each; and when each began (ms, [bornNs]'s clock).
    private val rings = FloatArray(RINGS * 4)
    private val ringAt = IntArray(RINGS)
    private var nextRing = 0
    private var lastRingMs = 0L

    private var cloudRigs: List<com.sadurni.attacca.world.Rig> = emptyList()
    private var cloudFor: SongLook? = null
    private val cloudPose = com.sadurni.attacca.world.Pose(1)
    private val skyEase = FloatArray(16)
    private var skyEaseNs = 0L
    private val sunDir = floatArrayOf(0.5f, 0.75f, -0.42f).also { normalize(it) }
    private val sunSky = floatArrayOf(-0.2f, 0.27f, 1f)

    /** A piece of land made: its id on the TV, its step, and the message carrying it. */
    private class Piece(val id: Int, val step: Float, val bytes: ByteArray)

    /** Pieces of land by their number along the way, for the land they were made for. */
    private val pieces = HashMap<Int, Piece>()
    private val pending = ConcurrentHashMap.newKeySet<Int>()
    private val ready = ConcurrentLinkedQueue<Triple<WorldLand, Int, Piece>>()
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "attacca-tv-world").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

    /** The figures' parts the TV has, by their mesh, and when each was last shown. */
    private val parts = IdentityHashMap<Mesh, Int>()
    private val partShown = HashMap<Int, Long>()
    private var nextId = 1

    /** Pieces and parts the TV has, which it no longer needs. */
    private val drops = ArrayList<Int>()

    fun close() {
        worker.shutdownNow()
    }

    /**
     * The TV starts afresh (a new connection): everything is sent again.
     */
    fun reset() {
        pieces.clear()
        pending.clear()
        ready.clear()
        parts.clear()
        partShown.clear()
        drops.clear()
        bulk.clear()
        sending = null
    }

    /** A message as it goes to this TV: as it is (version 1), or its body, the land and figures deflated. */
    private fun wire(m: ByteArray): ByteArray {
        if (version < 2) return m
        val type = m[4].toInt()
        if (type != LAND && type != FIGURE && type != TvArt.ART && type != TvGame.GAME) return m.copyOfRange(4, m.size)
        val d = java.util.zip.Deflater(6, true)
        d.setInput(m, 4, m.size - 4)
        d.finish()
        val packed = ByteArrayOutputStream(m.size / 3 + 64)
        val buf = ByteArray(16 * 1024)
        while (!d.finished()) {
            val n = d.deflate(buf)
            packed.write(buf, 0, n)
        }
        d.end()
        val body = ByteArrayOutputStream(packed.size() + 5)
        DataOutputStream(body).apply { writeByte(PACKED); writeInt(m.size - 4); write(packed.toByteArray()); flush() }
        return body.toByteArray()
    }

    /**
     * Version 2: another message to go with what waits (Art-tacca's picture, [TvArt]), packed as the
     * land is; from the thread that calls [frame] and [pump].
     */
    fun enqueue(m: ByteArray) {
        if (version >= 2) bulk.addLast(wire(m))
    }

    /** Version 2, while the World does not show: as much of what waits as goes now (no frame). */
    fun pump(): List<ByteArray> = ArrayList<ByteArray>().also { bulkInto(it) }

    /** Version 2: as much of what waits as goes with one frame, in order. */
    private fun bulkInto(out: MutableList<ByteArray>) {
        var budget = bulkBytes.coerceAtLeast(1024)
        while (budget > 0) {
            val cur = sending ?: (bulk.removeFirstOrNull() ?: break).also { sending = it; sentAt = 0 }
            val left = cur.size - sentAt
            if (sentAt == 0 && left <= budget) {
                out += framed(cur)
                budget -= left
                sending = null
                continue
            }
            val n = minOf(left, budget)
            out += message(SLICE) { writeInt(cur.size); writeInt(sentAt); write(cur, sentAt, n) }
            sentAt += n
            budget -= n
            if (sentAt >= cur.size) sending = null
        }
    }

    private fun skyEaseStep(): Float {
        val now = System.nanoTime()
        val dt = if (skyEaseNs == 0L) -1.0 else (now - skyEaseNs) / 1e6
        skyEaseNs = now
        return if (dt < 0) 1f else (1 - kotlin.math.exp(-dt.coerceIn(0.0, 250.0) / 450.0)).toFloat()
    }

    private fun eased(slot: Int, v: Float, k: Float): Float {
        skyEase[slot] += (v - skyEase[slot]) * k
        return skyEase[slot]
    }

    /**
     * The next frame for a TV whose picture is [w] × [h]: the messages to send, in order (what it
     * must have first, then the frame), or none while the song's look is not known.
     */
    fun frame(w: Int, h: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        // What the TV must have: before the frame (version 1), or queued, the nearest land first (version 2).
        fun send(b: ByteArray, first: Boolean = false) {
            if (version < 2) out += b else if (first) bulk.addFirst(b) else bulk.addLast(b)
        }
        val nowNs = System.nanoTime()
        val dtMs = if (lastFrameNs == 0L) 16L else ((nowNs - lastFrameNs) / 1_000_000L).coerceIn(1L, 100L)
        lastFrameNs = nowNs
        val nowMs = nowNs / 1_000_000L
        val songId: String?
        val feedLook: SongLook?
        val songWave: SongWave?
        val nextLook: SongLook?
        val origin: Double
        val sectioned: Boolean
        synchronized(input) {
            songId = input.songId; feedLook = input.look; songWave = input.wave
            nextLook = input.nextLook; origin = input.originMs; sectioned = input.sectioned
        }
        val look = feedLook ?: return out

        // A new land when the song, its look or its wave changes; another song goes on from the last one's land.
        val key = Triple(songId, feedLook, songWave)
        if (key != landFor || nextLook !== land?.next || origin != land?.originMs) {
            val old = land
            val sameSong = landFor?.first == songId
            val before = when {
                old == null || landFor?.first == null -> null
                sameSong -> old.before
                else -> WorldLand.Before(old, lastTz)
            }
            landFor = key
            val prevCast = cast
            val arrives = if (sameSong) arrivedOn else prevCast != null && before != null && prevCast.kind == look.traveller && !prevCast.leaves
            if (!sameSong) {
                oldCast = prevCast?.takeIf { before != null && it.leaves }
                oldDz = -(before?.atZ ?: 0f)
            }
            arrivedOn = arrives
            val cameIn = if (!sameSong && before != null) old?.lookAt(lastTz) else if (sameSong) old?.cameIn else null
            land = WorldLand(songWave, look, (songId ?: "").hashCode(), sectioned, before, nextLook, origin, arrives, cameIn)
            if (!sameSong) {
                posMs = (songWave?.startMs ?: 0L).toDouble()
                placeGuardUntil = nowMs + 2500
            }
            // The new land's pieces are all made afresh (the TV is told to let the old ones go).
            for (p in pieces.values) drops += p.id
            pieces.clear()
            pending.clear()
            ready.clear()
            cast = Cast(land!!, look.traveller, person, (songId ?: "").hashCode(), arrives).also { it.carryDogsFrom(prevCast) }
            extras = com.sadurni.attacca.world.Extras(land!!, (songId ?: "").hashCode())
        }
        val land = land ?: return out

        val target = input.positionMs + if (input.playing) (nowNs - input.positionAtNs) / 1_000_000.0 else 0.0
        val otherSong = input.positionFor.let { it != null && it != landFor?.first }
        if (otherSong || (nowMs < placeGuardUntil && target - posMs > 2500)) posMs += if (input.playing) dtMs.toDouble() else 0.0
        else if (abs(target - posMs) > 1500) posMs = target
        else posMs += (if (input.playing) dtMs.toDouble() else 0.0) + (target - posMs) * 0.08
        val tz = land.zAt(posMs)
        lastTz = tz
        val tx = land.centerAt(tz)
        val heading = land.headingAt(tz)
        val ty = land.pathAt(tz)
        cast?.let { person = it.personAt(tz) }

        // The beat, from what is heard (or the tempo).
        val low = if (input.heard) input.levels[1] else 0f
        level += ((if (input.heard) input.levels[0] else 0.5f) - level) * 0.15f
        slowLevel += (low - slowLevel) * 0.04f
        val rise = (low - slowLevel).coerceAtLeast(0f)
        pulse = max(pulse * 0.86f, rise * 2.5f)
        val bpm = look.bpm.takeIf { it in 40f..220f } ?: 100f
        val beatMs = 60_000.0 / bpm
        // A strong beat (a sharp rise of the low sound, or the tempo) sends a ring over the land, as on the computer.
        val ringNow = ((nowNs - bornNs) / 1_000_000L).toInt()
        fun ring(strength: Float) {
            val k = nextRing
            nextRing = (nextRing + 1) % RINGS
            rings[k * 4] = land.centerAt(tz); rings[k * 4 + 1] = tz; rings[k * 4 + 2] = 0f; rings[k * 4 + 3] = strength
            ringAt[k] = ringNow
        }
        if (input.playing && input.heard) {
            if (rise > 0.06f + slowLevel * 0.25f && nowMs - lastRingMs > beatMs * 0.7) {
                ring((rise * 5f).coerceIn(0.35f, 1.3f))
                lastRingMs = nowMs
            }
        }
        if (input.playing && !input.heard) {
            val n = (posMs / beatMs).toLong()
            if (n != beatGrid) {
                beatGrid = n
                pulse = max(pulse, if (n % 4 == 0L) 0.8f else 0.35f)
                ring(if (n % 4 == 0L) 0.9f else 0.4f)
            }
        }
        for (k in 0 until RINGS) rings[k * 4 + 2] = (ringNow - ringAt[k]) / 1000f
        val intensity = land.intensityAt(tz)
        val peak = if (input.peakMs >= 0) {
            val d = abs(posMs - input.peakMs)
            when {
                d < 3000 -> 1f
                d < 8000 -> (1 - (d - 3000) / 5000).toFloat()
                else -> 0f
            }
        } else 0f
        if (nowMs - openAt > 500) {
            openAt = nowMs
            var r = 0f
            for (k in 0 until 12) {
                val a = k * 0.5236f
                r += (land.heightAt(tx + cos(a) * 12f, tz + sin(a) * 12f) - ty).coerceAtLeast(0f)
            }
            openTarget = (1f - r / 12f / 7f).coerceIn(0f, 1f)
        }
        openness += (openTarget - openness) * 0.02f
        val ex = extras
        if (nowMs - sightAt > 400) {
            sightAt = nowMs
            sight = ex?.sight(tz)
        }
        val tunnel = ex?.tunnelAt(tz) == true
        val hunt = hunting
        cast?.throughEyes = hunt
        cast?.noDogs = hunt
        camera.firstPerson = hunt
        camera.steady = hunt
        camera.update(
            dtMs, nowMs, tx, ty, tz, heading, intensity, if (hunt) 0f else peak, { x, z -> land.heightAt(x, z) }, openness,
            { x, z -> maxOf(Props.topNear(land, x, z), cast?.topNear(x, z) ?: Float.NEGATIVE_INFINITY, ex?.topNear(x, z) ?: Float.NEGATIVE_INFINITY) },
            if (hunt) null else sight, if (ex?.tunnelNear(tz) == true) 1f else 0f, { x, z -> minOf(ex?.ceilingAt(x, z) ?: Float.POSITIVE_INFINITY, if (cast?.underwater == true) WorldLand.WATER - 0.8f else Float.POSITIVE_INFINITY) },
            { z -> land.centerAt(z) }, cast?.eye, ex?.peakSight(), null, if (hunt) null else cast?.dogsNear, if (hunt) 0 else cast?.dogsNearCount ?: 0,
            if (hunt) null else ex?.boardSight(tz),
            if (peak > 0.05f && look.world == World.CASTLE) kotlin.math.atan2(sunSky[0], sunSky[2]) else null,
        )

        // Pieces of land in sight: the nearest made at once, the rest on the worker.
        val first = floor((tz - 40) / LandMesher.CHUNK).toInt()
        val last = floor((tz + FAR) / LandMesher.CHUNK).toInt()
        for (k in pieces.keys.filter { it < first - 1 || it > last + 1 }) drops += pieces.remove(k)!!.id
        while (true) {
            val (forLand, k, p) = ready.poll() ?: break
            if (forLand !== land) continue
            pending.remove(k)
            if (k in first - 1..last + 1) {
                pieces.put(k, p)?.let { drops += it.id }
                send(p.bytes)
            }
        }
        val here = floor(tz / LandMesher.CHUNK).toInt()
        fun stepFor(k: Int) = if (version >= 2 && abs(k * LandMesher.CHUNK + 8 - tz) > FAR_STEP_FROM) FAR_STEP else STEP
        for (k in here - 1..here + 1) if (pieces[k] == null) {
            val p = piece(land, k, STEP)
            pieces.put(k, p)?.let { drops += it.id }
            pending.remove(k)
            send(p.bytes, first = true)
        }
        for (k in (first..last).sortedBy { abs(it * LandMesher.CHUNK + 8 - tz) }) {
            val step = stepFor(k)
            if (pieces[k]?.step != step && k !in pending && pending.size < 3) {
                pending += k
                val id = nextId++
                worker.execute { runCatching { ready += Triple(land, k, piece(land, k, step, id)) } }
            }
        }

        // Colours: the stretch's sky, a warm haze towards the horizon, darker at night.
        val (skyA, skyB, skyT) = land.lookBlend(tz)
        fun blend(a: Int, b: Int) = rgb(a).let { x -> if (skyT <= 0f) x else rgb(b).let { y -> FloatArray(3) { x[it] + (y[it] - x[it]) * skyT } } }
        val easeK = skyEaseStep()
        val night = eased(9, skyA.night + (skyB.night - skyA.night) * skyT, easeK)
        fun blendF(a: Float, b: Float) = a + (b - a) * skyT
        val skySun = eased(10, blendF(skyA.sun, skyB.sun), easeK)
        val skyStorm = eased(11, blendF(skyA.storm, skyB.storm), easeK)
        val skyClouds = eased(12, blendF(skyA.clouds, skyB.clouds), easeK)
        val under = camera.eyeY < WorldLand.WATER - 0.2f
        val top = if (under) floatArrayOf(0.04f, 0.2f, 0.34f) else blend(skyA.palette.skyTop, skyB.palette.skyTop).let { c -> FloatArray(3) { eased(it, c[it], easeK) } }
        val bottom = if (under) floatArrayOf(0.1f, 0.42f, 0.55f) else blend(skyA.palette.skyBottom, skyB.palette.skyBottom).let { c -> FloatArray(3) { eased(3 + it, c[it], easeK) } }
        val sunColour = blend(skyA.palette.light, skyB.palette.light).let { c -> FloatArray(3) { eased(6 + it, c[it], easeK) } }
        val haze = if (under) floatArrayOf(0.1f, 0.4f, 0.52f) else FloatArray(3) { bottom[it] * 0.8f + sunColour[it] * 0.2f }
        sunSky[1] = 0.07f + 0.2f * skySun
        val brightness = (1f - 0.5f * night) * (1f - 0.35f * skyStorm) * (0.9f + 0.18f * level + 0.08f * pulse.coerceAtMost(1f)) * (1f - 0.65f * (ex?.tunnelDepth(tz) ?: 0f))
        val sunLight = FloatArray(3) { (sunColour[it] * 0.55f + WARM[it] * 0.45f) * (1.05f - 0.4f * night) }
        val skyLight = FloatArray(3) { top[it] * 0.55f + 0.45f * COOL[it] }
        val fogNear = if (under) 12f else 45f
        val fogFar = if (under) FAR * 0.62f else FAR

        // The figures (and what lives and stands about), and the clouds.
        val draws = ArrayList<Draw>()
        cast?.santa = input.festive == com.sadurni.attacca.festive.Festivity.CHRISTMAS || input.festive == com.sadurni.attacca.festive.Festivity.ORTHODOX_CHRISTMAS
        cast?.frame(tz, posMs / beatMs, input.playing, nowMs, draws, ex?.darkAt(tz, night) == true, tunnel)
        oldCast?.let { if (land.before != null) it.parked(oldDz, draws) else oldCast = null }
        // The figures ride the land as the TV draws it: on the rings where it lifts its land, else (as before) the pulse.
        if (swelling) com.sadurni.attacca.world.Swell.liftFigures(land, draws, 0, rings, 0f, tz, cast?.eye)
        else com.sadurni.attacca.world.Swell.liftFigures(land, draws, 0, NO_RINGS, pulse, tz, cast?.eye)
        ex?.let { it.festivity = input.festive; it.kings = input.kings; it.vikram = input.vikram }
        ex?.frame(tz, ty, nowMs, input.playing, peak, if (input.peakMs >= 0) land.zAt(input.peakMs) else null, look.palette.accent, input.hasNext, draws)
        clouds(if (skyT < 0.5f) skyA else skyB, skyClouds, skyStorm, tz, nowMs, draws)

        // The camera (the sun's place on the picture, and the game's aim).
        val fov = if (w > h) 55f else 68f
        val view = Mat4.lookAt(camera.eyeX, camera.eyeY, camera.eyeZ, camera.atX, camera.atY, camera.atZ)
        val projection = Mat4.perspective(Math.toRadians(fov.toDouble()).toFloat(), w.toFloat() / h, NEAR, FAR + 60f)
        val vp = Mat4.mul(projection, view)
        val stamp = ((nowNs - bornNs) / 1_000_000L).toInt()
        if (hunt) this.hunt.frame(
            land, look, songWave, songId, input.title, input.lengthMs, input.peakMs, posMs, input.playing, nowMs, stamp,
            floatArrayOf(camera.eyeX, camera.eyeY, camera.eyeZ), floatArrayOf(camera.atX, camera.atY, camera.atZ), vp,
            Math.toRadians(fov.toDouble()).toFloat(), w.toFloat() / h, input.ways, draws,
        )

        // Each figure's parts: sent the first time, then only where they are.
        val placed = ArrayList<Triple<Int, Float, FloatArray>>()
        for (d in draws) {
            val rig = d.rig
            val m = Array(rig.bones.size) { FloatArray(16) }
            rig.matrices(d.base, d.pose, m)
            for ((j, bone) in rig.bones.withIndex()) {
                if (bone.mesh.vertices < 3) continue
                val id = parts[bone.mesh] ?: (nextId++).also { id ->
                    parts[bone.mesh] = id
                    send(wire(figure(id, bone.mesh)))
                }
                partShown[id] = nowMs
                placed += Triple(id, bone.alpha * d.alpha, m[j])
            }
        }
        // Parts not shown for a while: let go (on both sides).
        if (partShown.size > 64) {
            val old = partShown.filter { nowMs - it.value > PART_KEEP_MS }.keys
            if (old.isNotEmpty()) {
                parts.entries.removeIf { it.value in old }
                for (id in old) partShown.remove(id)
                drops += old
            }
        }
        for (id in drops) send(wire(message(DROP) { writeInt(id) }))
        drops.clear()

        // The sun on the screen (where the computer's and the phone's are drawn).
        val sun = project(vp, camera.eyeX - 0.2f * 500, camera.eyeY + sunSky[1] * 500, camera.eyeZ + 500f)

        out += message(if (version >= 2) FRAME2 else FRAME) {
            if (version >= 2) writeInt(stamp)
            for (v in floatArrayOf(camera.eyeX, camera.eyeY, camera.eyeZ, camera.atX, camera.atY, camera.atZ, fov, NEAR, FAR + 60f)) writeFloat(v)
            for (v in sunDir) writeFloat(v)
            for (v in sunLight) writeFloat(v)
            for (v in skyLight) writeFloat(v)
            writeFloat(brightness)
            for (v in haze) writeFloat(v)
            writeFloat(fogNear); writeFloat(fogFar)
            for (v in top) writeFloat(v)
            for (v in bottom) writeFloat(v)
            writeFloat(sun?.first ?: -1f); writeFloat(sun?.second ?: -1f)
            for (v in sunColour) writeFloat(v)
            writeFloat(night)
            writeShort(pieces.size)
            for (p in pieces.values) { writeInt(p.id); writeFloat(0f) }
            writeShort(placed.size)
            if (version >= 2) {
                // Smaller: the turns as parts of the largest, the places from the eye in hundredths.
                var most = 1e-6f
                for ((_, _, m) in placed) for (r in 0..2) for (c in 0..2) most = max(most, abs(m[c * 4 + r]))
                writeFloat(most)
                val eye = floatArrayOf(camera.eyeX, camera.eyeY, camera.eyeZ)
                for ((id, alpha, m) in placed) {
                    writeInt(id)
                    writeByte((alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt())
                    for (r in 0..2) for (c in 0..2) writeShort(kotlin.math.round(m[c * 4 + r] / most * 32767f).toInt().coerceIn(-32767, 32767))
                    for (r in 0..2) writeShort(kotlin.math.round((m[12 + r] - eye[r]) * 100f).toInt().coerceIn(-32768, 32767))
                }
            } else for ((id, alpha, m) in placed) {
                writeInt(id)
                writeFloat(alpha)
                // By rows (3 × 4), from the column-major matrix.
                for (r in 0..2) for (c in 0..3) writeFloat(m[c * 4 + r])
            }
        }
        if (version >= 2) {
            // The sky's weather and the festive days' (version 2): rain, snow, the star, the new year's show.
            val festive = input.festive
            val christmas = festive == com.sadurni.attacca.festive.Festivity.CHRISTMAS || festive == com.sadurni.attacca.festive.Festivity.ORTHODOX_CHRISTMAS
            val open = !under && look.world != World.SPACE && look.world != World.REEF && !tunnel
            val rain = if (open) blendF(skyA.rain, skyB.rain) else 0f
            val snow = if (open) max(blendF(skyA.snow, skyB.snow), if (christmas) 0.45f else 0f) else 0f
            // The star ahead of the eye, a little to the right and up (it leads the way, wherever the eye turns).
            val star = if (input.kings && !under) {
                val h = kotlin.math.atan2(camera.atX - camera.eyeX, camera.atZ - camera.eyeZ) + 0.28f
                project(vp, camera.eyeX + kotlin.math.sin(h) * 500f, camera.eyeY + 0.2f * 500f, camera.eyeZ + cos(h) * 500f)
            } else null
            val show = !under && com.sadurni.attacca.festive.FestiveNow.show() != null
            out += message(SKY) {
                writeFloat(rain); writeFloat(snow)
                writeFloat(star?.first ?: -1f); writeFloat(star?.second ?: -1f)
                writeByte(if (show) 1 else 0)
                writeByte(festive?.ordinal?.plus(1) ?: 0)
            }
            if (hunt) out += this.hunt.message()
            if (swelling) out += message(SWELL) {
                writeInt(stamp)
                writeFloat(pulse); writeFloat(tz)
                for (k in 0 until RINGS) {
                    writeFloat(rings[k * 4]); writeFloat(rings[k * 4 + 1])
                    writeInt(ringAt[k])
                    writeFloat(if (rings[k * 4 + 2] < 3f) rings[k * 4 + 3] else 0f)
                }
            }
            bulkInto(out)
        }
        return out
    }

    /** Clouds drifting high, as on the computer (rain and snow go with [SKY], drawn by the TV). */
    private fun clouds(look: SongLook, amount: Float, storm: Float, tz: Float, nowMs: Long, draws: MutableList<Draw>) {
        if (cloudFor !== look) {
            cloudFor = look
            cloudRigs = if (look.clouds > 0.05f && look.world != World.SPACE) List(3) { k ->
                com.sadurni.attacca.world.Rig(listOf(com.sadurni.attacca.world.Bone(cloudMesh(k, look), -1, 0f, 0f, 0f)))
            } else emptyList()
        }
        if (cloudRigs.isEmpty()) return
        val n = (amount * 14).toInt().coerceAtMost(14)
        for (c in 0 until n) {
            val drift = (nowMs / 1000f * 1.2f + c * 37f) % 300f
            val cz = (tz - 40f) + ((c * 53) % 260)
            val cx = -150f + drift + (c * 71 % 60)
            val cy = 46f + (c * 13 % 18) - storm * 12f
            draws += Draw(cloudRigs[c % 3], Mat4.model(cx, cy, cz, c * 1.3f, s = 1f + (c % 3) * 0.4f), cloudPose)
        }
    }

    private fun cloudMesh(k: Int, look: SongLook): Mesh {
        val out = com.sadurni.attacca.world.FloatList(8192)
        val white = if (look.storm > 0.3f) 0xFFA8A8B4.toInt() else if (look.night > 0.5f) 0xFF8A8CA8.toInt() else 0xFFF8F8FC.toInt()
        val r = java.util.Random(k * 31L + 5)
        for (i in 0 until 6) {
            val x = (r.nextFloat() - 0.5f) * 16f
            val z = (r.nextFloat() - 0.5f) * 8f
            val w = 5f + r.nextFloat() * 5f
            out.blob(x - w, -2f, z - w * 0.6f, x + w, 2.5f + r.nextFloat() * 2f, z + w * 0.6f, white, 10, 6)
        }
        return out.mesh()
    }

    private data class Key(val x: Float, val y: Float, val z: Float, val r: Float, val ny: Float)

    /** Piece [k] of the land, its points each once, lit with the light of the song's look there. */
    private fun piece(land: WorldLand, k: Int, step: Float, id: Int = nextId++): Piece {
        val mesh = LandMesher.chunk(land, k, step, if (step > 1f) 1.3f else 0f, if (step > 1f) Props.FAR_DETAIL else 1f)
        val n = mesh.vertices
        val d = mesh.data
        val ids = HashMap<Key, Int>(n / 4)
        val index = IntArray(n)
        val firstOf = IntArray(n)
        var count = 0
        for (i in 0 until n) {
            val o = i * Mesh.STRIDE
            val key = Key(d[o], d[o + 1], d[o + 2], d[o + 3], d[o + 7])
            index[i] = ids.getOrPut(key) { firstOf[count] = i; count++ }
        }
        val look = land.lookAt(k * LandMesher.CHUNK + 8f)
        val pal = look.palette
        val top = rgb(pal.skyTop)
        val sunC = rgb(pal.light)
        val sunL = FloatArray(3) { (sunC[it] * 0.55f + WARM[it] * 0.45f) * (1.05f - 0.4f * look.night) }
        val skyL = FloatArray(3) { top[it] * 0.55f + 0.45f * COOL[it] }
        // More points than one draw may have: the piece is cut into parts of whole triangles.
        val z0 = k * LandMesher.CHUNK.toFloat()
        val bytes = message(LAND) {
            writeInt(id)
            writeFloat(z0)
            val points = minOf(count, 65535)
            writeShort(points)
            fun q(v: Float) = writeShort((v * 100f).toInt().coerceIn(-32768, 32767))
            for (p in 0 until points) {
                val o = firstOf[p] * Mesh.STRIDE
                q(d[o]); q(d[o + 1]); q(d[o + 2] - z0)
                val cr = d[o + 3]; val cg = d[o + 4]; val cb = d[o + 5]
                var nx = d[o + 6]; var ny = d[o + 7]; var nz = d[o + 8]
                val nlen = sqrt(nx * nx + ny * ny + nz * nz)
                if (Props.swayOf(nlen) >= 0f || LandMesher.isSurface(nlen)) { nx /= nlen; ny /= nlen; nz /= nlen }
                val lit: FloatArray
                var glow = 0
                if (cr > 1.5f || cg > 1.5f || cb > 1.5f) {
                    glow = 1
                    lit = floatArrayOf(cr - 2f, cg - 2f, cb - 2f)
                } else if (ny > 1.5f) {
                    // Water: deep colour with the sky mirrored in it.
                    lit = FloatArray(3) { c -> (d[o + 3 + c] * (skyL[c] * 0.5f + sunL[c] * 0.35f)) * 0.55f + (top[c] * 0.9f + sunL[c] * 0.1f) * 0.45f }
                } else {
                    val sun = max(nx * sunDir[0] + ny * sunDir[1] + nz * sunDir[2], 0f)
                    val up = ny * 0.5f + 0.5f
                    var r = cr * (skyL[0] * (0.32f + 0.3f * up) + sunL[0] * sun)
                    var g = cg * (skyL[1] * (0.32f + 0.3f * up) + sunL[1] * sun)
                    var b = cb * (skyL[2] * (0.32f + 0.3f * up) + sunL[2] * sun)
                    val grey = r * 0.3f + g * 0.59f + b * 0.11f
                    r = grey + (r - grey) * 1.18f; g = grey + (g - grey) * 1.18f; b = grey + (b - grey) * 1.18f
                    lit = floatArrayOf(r, g, b)
                }
                for (c in lit) writeByte((c.coerceIn(0f, 1f) * 255f + 0.5f).toInt())
                writeByte(glow)
            }
            val tris = ArrayList<Int>(n)
            var i = 0
            while (i + 2 < n) {
                if (index[i] < points && index[i + 1] < points && index[i + 2] < points) { tris += index[i]; tris += index[i + 1]; tris += index[i + 2] }
                i += 3
            }
            writeShort(minOf(tris.size / 3, 65535))
            for (t in 0 until minOf(tris.size, 65535 * 3)) writeShort(tris[t])
        }
        return Piece(id, step, wire(bytes))
    }

    /** A figure's part: its triangles with their own colours and normals. */
    private fun figure(id: Int, mesh: Mesh): ByteArray = message(FIGURE) {
        val d = mesh.data
        val n = mesh.vertices / 3 * 3
        var reach = 1e-3f
        for (i in 0 until n) for (c in 0..2) reach = max(reach, abs(d[i * Mesh.STRIDE + c]))
        writeInt(id)
        writeFloat(reach)
        writeInt(n)
        fun q(v: Float) = writeShort((v / reach * 32767f).toInt().coerceIn(-32767, 32767))
        for (i in 0 until n) {
            val o = i * Mesh.STRIDE
            q(d[o]); q(d[o + 1]); q(d[o + 2])
            val cr = d[o + 3]; val cg = d[o + 4]; val cb = d[o + 5]
            val glow = cr > 1.5f || cg > 1.5f || cb > 1.5f
            val g = if (glow) 2f else 0f
            writeByte(((cr - g).coerceIn(0f, 1f) * 255f + 0.5f).toInt())
            writeByte(((cg - g).coerceIn(0f, 1f) * 255f + 0.5f).toInt())
            writeByte(((cb - g).coerceIn(0f, 1f) * 255f + 0.5f).toInt())
            writeByte(if (glow) 1 else 0)
            val nx = d[o + 6]; val ny = d[o + 7]; val nz = d[o + 8]
            val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
            writeByte((nx / l * 127f).toInt()); writeByte((ny / l * 127f).toInt()); writeByte((nz / l * 127f).toInt()); writeByte(0)
        }
    }

    private fun project(vp: FloatArray, x: Float, y: Float, z: Float): Pair<Float, Float>? {
        val cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12]
        val cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13]
        val cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
        if (cw <= 0.01f) return null
        val sx = (cx / cw + 1f) / 2f
        val sy = (1f - cy / cw) / 2f
        return if (sx in -0.2f..1.2f && sy in -0.2f..1.2f) sx to sy else null
    }

    private fun rgb(c: Int) = floatArrayOf(((c shr 16) and 0xFF) / 255f, ((c shr 8) and 0xFF) / 255f, (c and 0xFF) / 255f)

    private fun normalize(v: FloatArray) {
        val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        for (i in 0..2) v[i] /= l
    }

    companion object {
        const val LAND = 1
        const val FIGURE = 2
        const val DROP = 3
        const val FRAME = 4
        const val PACKED = 5
        const val SLICE = 6
        const val FRAME2 = 7
        const val SKY = 10
        const val SWELL = 12
        /** The rings kept at once ([SWELL]). */
        const val RINGS = 4
        private val NO_RINGS = FloatArray(RINGS * 4)

        /** Version 2: land farther than this (from the traveller) made with [FAR_STEP]. */
        const val FAR_STEP_FROM = 60f
        const val FAR_STEP = 4f
        const val FAR = 150f

        /** The land's step on the TV: as the far land's on the computer. */
        const val STEP = 2f
        const val NEAR = 0.3f
        private const val PART_KEEP_MS = 10_000L
        private val WARM = floatArrayOf(1f, 0.86f, 0.62f)
        private val COOL = floatArrayOf(0.62f, 0.72f, 0.95f)

        /** A message's [body] (its type and the rest) with its length before it. */
        fun framed(body: ByteArray): ByteArray {
            val all = ByteArrayOutputStream(body.size + 4)
            DataOutputStream(all).apply { writeInt(body.size); write(body); flush() }
            return all.toByteArray()
        }

        /** A message: its length, [type], then what [write] writes. */
        fun message(type: Int, write: DataOutputStream.() -> Unit): ByteArray {
            val body = ByteArrayOutputStream(256)
            DataOutputStream(body).apply { writeByte(type); write(); flush() }
            val all = ByteArrayOutputStream(body.size() + 4)
            DataOutputStream(all).apply { writeInt(body.size()); write(body.toByteArray()); flush() }
            return all.toByteArray()
        }
    }
}
