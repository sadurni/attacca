package com.sadurni.attacca.road

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A position on the way: when ([timeMs]), where ([lat], [lon], degrees), how fast the receiver
 * says ([speedMps], NaN when it does not), how high ([altitudeM], NaN when unknown) and the air
 * pressure ([pressureHpa], NaN without a barometer: a steadier height than the satellites').
 */
data class RoadFix(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val speedMps: Float = Float.NaN,
    val altitudeM: Double = Double.NaN,
    val pressureHpa: Float = Float.NaN,
)

/** What kind of way it is, as the driving shows it (no map: only speed, stops and turns). */
enum class RoadKind {
    /** Not moving (a stop, filling up, parked with the music on). */
    STOPPED,

    /** Crawling, mostly still: a jam. */
    JAM,

    /** Slow with stops: streets, a town. */
    TOWN,

    /** An open road, at a road's speed. */
    ROAD,

    /** Fast and straight, steady: a motorway. */
    MOTORWAY,

    /** Many bends. */
    WINDING,

    /** Many bends climbing or coming down: a mountain pass. */
    MOUNTAIN,

    // On foot or by bike (no jams or motorways there):

    /** On foot, slowly or with many stops: a stroll. */
    STROLL,

    /** On foot at a walking pace. */
    WALK,

    /** On foot, fast: a brisk pace or running. */
    BRISK,

    /** By bike, slowly or with stops. */
    EASY,

    /** By bike at a usual pace. */
    RIDE,

    /** By bike, fast. */
    FAST,

    /** On foot or by bike, going up. */
    CLIMB,

    /** On foot or by bike, going down. */
    DESCENT,
}

/**
 * The way now: its [kind], how fast while moving ([speedKmh]), how much of the time still
 * ([stoppedShare]), how much it turns ([bendsDegPerKm]) and climbs ([climbMPerKm], up positive,
 * down negative), the whole trip's [distanceKm] and [drivenMs] (from the first fix), and the
 * daylight sensor's say ([dark]: dark for a while in daytime, a tunnel or a dark sky).
 */
data class RoadState(
    val kind: RoadKind,
    val speedKmh: Float,
    val stoppedShare: Float,
    val bendsDegPerKm: Float,
    val climbMPerKm: Float,
    val distanceKm: Float,
    val drivenMs: Long,
    val dark: Boolean = false,
)

/**
 * Reads the way from the positions as they come ([add]), all on the device: the last minutes'
 * speed, stops, bends and climbs make the [state]. A kind changes only once the new one holds a
 * while, so a traffic light does not make a motorway a town.
 */
class RoadSense(
    /** The minutes looked at for the kind of way. */
    private val windowMs: Long = WINDOW_MS,
    /** How long a new kind must hold before it is taken. */
    private val holdMs: Long = HOLD_MS,
    /** Slower than this (m/s) is standing still (walking is slower than a car's crawl). */
    private val stillMps: Double = STILL_MPS,
    /** How the way is travelled: on foot or by bike its kinds are its own. */
    private val travel: Travel = Travel.CAR,
) {
    private val fixes = ArrayDeque<RoadFix>()
    private var firstMs = -1L
    private var lastKept: RoadFix? = null
    private var distanceM = 0.0
    private var kind = RoadKind.STOPPED
    private var known = false
    private var candidate: RoadKind? = null
    private var candidateSinceMs = 0L
    private var darkSinceMs = -1L
    private var dark = false

    /** The first fix's time, or -1. */
    val startedMs: Long get() = firstMs

    /** The whole trip's distance so far, metres. */
    val distanceMeters: Double get() = distanceM

    /** A new position (in time order; one older than the last is left out). */
    fun add(fix: RoadFix) {
        val last = fixes.lastOrNull()
        if (last != null && fix.timeMs <= last.timeMs) return
        if (firstMs < 0) firstMs = fix.timeMs
        // The distance from fixes far enough apart (the receiver's wander while still is not driving).
        val kept = lastKept
        if (kept == null) {
            lastKept = fix
        } else {
            val d = metres(kept, fix)
            if (d >= MIN_STEP_M) {
                distanceM += d
                lastKept = fix
            }
        }
        fixes.addLast(fix)
        while (fixes.size > 2 && fixes.first().timeMs < fix.timeMs - max(windowMs, JAM_WINDOW_MS)) fixes.removeFirst()
        settle(fix.timeMs)
    }

    /** The daylight sensor's reading [lux] at [timeMs] ([daytime]: the sun up, so dark means a tunnel or a dark sky). */
    fun light(timeMs: Long, lux: Float, daytime: Boolean) {
        if (!daytime || lux >= DARK_LUX) {
            darkSinceMs = -1
            dark = false
            return
        }
        if (darkSinceMs < 0) darkSinceMs = timeMs
        dark = timeMs - darkSinceMs >= DARK_HOLD_MS
    }

    /** The way as it stands at [nowMs] (STOPPED with nothing known yet). */
    fun state(nowMs: Long = fixes.lastOrNull()?.timeMs ?: 0L): RoadState {
        val m = measure(nowMs, windowMs)
        return RoadState(
            kind = kind,
            speedKmh = m.movingKmh,
            stoppedShare = m.stopped,
            bendsDegPerKm = m.bends,
            climbMPerKm = m.climb,
            distanceKm = (distanceM / 1000.0).toFloat(),
            drivenMs = if (firstMs < 0) 0L else max(0L, nowMs - firstMs),
            dark = dark,
        )
    }

    private fun settle(nowMs: Long) {
        val raw = classify(measure(nowMs, windowMs), measure(nowMs, JAM_WINDOW_MS), measure(nowMs, STILL_WINDOW_MS))
        if (!known) {
            // The first reading is taken as it is (after a little while of fixes).
            if (fixes.size >= 2 && nowMs - fixes.first().timeMs >= FIRST_MS) {
                kind = raw
                known = true
            }
            return
        }
        if (raw == kind) {
            candidate = null
            return
        }
        if (raw != candidate) {
            candidate = raw
            candidateSinceMs = nowMs
        }
        // Stopping counts at once (a stop is a stop); the rest once it holds.
        val hold = if (raw == RoadKind.STOPPED) STOP_HOLD_MS else holdMs
        if (nowMs - candidateSinceMs >= hold) {
            kind = raw
            candidate = null
        }
    }

    /** What the fixes of the last [spanMs] say. */
    private class Measure(val movingKmh: Float, val stopped: Float, val bends: Float, val climb: Float, val metres: Double, val avgKmh: Float, val spanS: Float)

    private fun measure(nowMs: Long, spanMs: Long): Measure {
        val from = nowMs - spanMs
        val span = fixes.filter { it.timeMs >= from }
        if (span.size < 2) return Measure(0f, 1f, 0f, 0f, 0.0, 0f, 0f)
        var movingS = 0.0
        var stoppedS = 0.0
        var movingM = 0.0
        for (i in 1 until span.size) {
            val a = span[i - 1]
            val b = span[i]
            val dt = (b.timeMs - a.timeMs) / 1000.0
            if (dt <= 0 || dt > MAX_GAP_S) continue
            val d = metres(a, b)
            // The receiver's speed when it gives one; a zero it gives while the fixes plainly move
            // (some receivers never fill it in) gives way to the distance covered.
            val moved = d / dt
            val told = b.speedMps.takeIf { !it.isNaN() }?.toDouble()
            val v = if (told == null || (told < stillMps && moved > MOVED_MPS)) moved else told
            if (v < stillMps) stoppedS += dt else {
                movingS += dt
                movingM += if (told != null && v == told) v * dt else d
            }
        }
        val total = movingS + stoppedS
        // Bends: the heading's turns between points some metres apart (the receiver's wander left out).
        val points = ArrayList<RoadFix>()
        for (f in span) if (points.isEmpty() || metres(points.last(), f) >= BEND_STEP_M) points.add(f)
        var turned = 0.0
        var bendM = 0.0
        for (i in 2 until points.size) {
            val h1 = heading(points[i - 2], points[i - 1])
            val h2 = heading(points[i - 1], points[i])
            var dh = abs(h2 - h1)
            if (dh > 180) dh = 360 - dh
            // (A U-turn or a jump is a glitch or a manoeuvre, not a bend of the road.)
            if (dh < 120) turned += dh
            bendM += metres(points[i - 1], points[i])
        }
        // Climb: from the air pressure when there is a barometer, else the satellites' height.
        val heights = span.mapNotNull { f ->
            when {
                !f.pressureHpa.isNaN() && f.pressureHpa > 0 -> 44_330.0 * (1.0 - (f.pressureHpa / 1013.25).pow(1.0 / 5.255))
                !f.altitudeM.isNaN() -> f.altitudeM
                else -> null
            }
        }
        val pathM = points.zipWithNext { a, b -> metres(a, b) }.sum()
        val climb = if (heights.size >= 4 && pathM > when (travel) {
                // (Walking covers little in the window: a climb read over less way.)
                Travel.FOOT -> 120
                Travel.BIKE -> 200
                Travel.CAR -> 300
            }) {
            val k = max(1, heights.size / 4)
            val start = heights.take(k).average()
            val end = heights.takeLast(k).average()
            ((end - start) / (pathM / 1000.0)).toFloat()
        } else 0f
        return Measure(
            movingKmh = if (movingS > 0) (movingM / movingS * 3.6).toFloat() else 0f,
            stopped = if (total > 0) (stoppedS / total).toFloat() else 1f,
            bends = if (bendM > 200) (turned / (bendM / 1000.0)).toFloat() else 0f,
            climb = climb,
            metres = pathM,
            avgKmh = if (total > 0) (movingM / total * 3.6).toFloat() else 0f,
            spanS = total.toFloat(),
        )
    }

    private fun classify(m: Measure, long: Measure, recent: Measure): RoadKind = if (travel != Travel.CAR) onTheWay(m, recent) else when {
        m.spanS < 20 || (m.stopped > 0.85f && m.metres < 60) -> RoadKind.STOPPED
        // Still for the last half minute, and not crawling in a jam: a stop.
        recent.stopped > 0.95f && !(long.avgKmh < 12f && long.stopped > 0.3f && long.stopped < 0.9f) -> RoadKind.STOPPED
        long.spanS > JAM_WINDOW_MS / 2000f && long.avgKmh < 12f && long.stopped > 0.3f && m.movingKmh < 30f -> RoadKind.JAM
        m.bends > WINDING_DEG_PER_KM && m.movingKmh in 20f..95f -> if (abs(m.climb) > MOUNTAIN_M_PER_KM) RoadKind.MOUNTAIN else RoadKind.WINDING
        m.movingKmh >= MOTORWAY_KMH && m.stopped < 0.05f && m.bends < WINDING_DEG_PER_KM / 2 -> RoadKind.MOTORWAY
        m.movingKmh < TOWN_KMH || m.stopped > 0.2f -> RoadKind.TOWN
        else -> RoadKind.ROAD
    }

    /** On foot or by bike: still, going up or down, or the pace. */
    private fun onTheWay(m: Measure, recent: Measure): RoadKind {
        val foot = travel == Travel.FOOT
        val steep = if (foot) FOOT_STEEP_M_PER_KM else BIKE_STEEP_M_PER_KM
        return when {
            m.spanS < 20 || (m.stopped > 0.85f && m.metres < 30) -> RoadKind.STOPPED
            recent.stopped > 0.95f -> RoadKind.STOPPED
            m.climb > steep -> RoadKind.CLIMB
            m.climb < -steep -> RoadKind.DESCENT
            foot && (m.movingKmh < STROLL_KMH || m.stopped > 0.3f) -> RoadKind.STROLL
            foot && m.movingKmh < BRISK_KMH -> RoadKind.WALK
            foot -> RoadKind.BRISK
            m.movingKmh < EASY_KMH || m.stopped > 0.3f -> RoadKind.EASY
            m.movingKmh < FAST_KMH -> RoadKind.RIDE
            else -> RoadKind.FAST
        }
    }

    companion object {
        const val STROLL_KMH = 3.5f
        const val BRISK_KMH = 6.5f
        const val EASY_KMH = 13f
        const val FAST_KMH = 26f
        const val FOOT_STEEP_M_PER_KM = 50f
        const val BIKE_STEEP_M_PER_KM = 35f
        const val WINDOW_MS = 150_000L
        const val JAM_WINDOW_MS = 300_000L
        const val STILL_WINDOW_MS = 30_000L
        const val HOLD_MS = 45_000L
        const val STOP_HOLD_MS = 20_000L
        const val FIRST_MS = 30_000L
        const val MIN_STEP_M = 8.0
        const val BEND_STEP_M = 25.0
        const val STILL_MPS = 1.5
        const val MOVED_MPS = 4.0
        const val MAX_GAP_S = 30.0
        const val WINDING_DEG_PER_KM = 220f
        const val MOUNTAIN_M_PER_KM = 35f
        const val MOTORWAY_KMH = 88f
        const val TOWN_KMH = 48f
        const val DARK_LUX = 15f
        const val DARK_HOLD_MS = 90_000L

        /** Metres between two fixes (haversine). */
        fun metres(a: RoadFix, b: RoadFix): Double = metres(a.lat, a.lon, b.lat, b.lon)

        fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val p1 = lat1 * PI / 180
            val p2 = lat2 * PI / 180
            val dp = p2 - p1
            val dl = (lon2 - lon1) * PI / 180
            val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
            return 2 * r * atan2(sqrt(h), sqrt(max(0.0, 1 - h)))
        }

        /** The heading from [a] to [b], degrees 0 … 360. */
        fun heading(a: RoadFix, b: RoadFix): Double {
            val p1 = a.lat * PI / 180
            val p2 = b.lat * PI / 180
            val dl = (b.lon - a.lon) * PI / 180
            val y = sin(dl) * cos(p2)
            val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
            return (atan2(y, x) * 180 / PI + 360) % 360
        }

        /** (For speeds kept within the receiver's sense.) */
        internal fun clamp(v: Float, lo: Float, hi: Float) = min(hi, max(lo, v))
    }
}
