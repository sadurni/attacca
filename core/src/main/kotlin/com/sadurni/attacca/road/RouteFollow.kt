package com.sadurni.attacca.road

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A GPX route followed live: where on the route the traveller is (the nearest point about where
 * the last one and the way made since say, going the route's way), how far is left, and what the
 * stretch ahead is like (its bends and climbs, read from the route itself) for the time a song
 * lasts at the real pace. Off the route (farther than [REACH_M]), nothing is known until it is
 * found again. Of several routes followed at once, see [RoutesFollow].
 */
class RouteFollow(val plan: RoutePlan) {
    private val fixes = evenly(plan.fixes)

    /** Each point's distance from the start, metres. */
    private val along = DoubleArray(fixes.size).also { d ->
        for (i in 1 until fixes.size) d[i] = d[i - 1] + RoadSense.metres(fixes[i - 1], fixes[i])
    }

    /** The route's length, metres. */
    val lengthM: Double get() = along.last()

    /** The point last found (−1: not yet). */
    var at: Int = -1
        private set

    /** Whether the last position was on the route. */
    var onRoute: Boolean = false
        private set

    /** Whether the end has been reached. */
    var arrived: Boolean = false
        private set

    /** How far from the route the last position was, metres (only told apart up to [REACH_M]). */
    var awayM: Double = Double.MAX_VALUE
        private set

    /** Whether the traveller goes against the route's way there (known after some metres). */
    var against: Boolean = false
        private set

    private var lastFix: RoadFix? = null

    /** The last position far enough back to tell where the traveller heads. */
    private var headFrom: RoadFix? = null
    private var heading = Double.NaN

    /** The distance left to the end, metres (the whole route before the first position). */
    val leftM: Double get() = if (at < 0) lengthM else max(0.0, lengthM - along[at])

    /** How far along the route the traveller is, metres. */
    val alongM: Double get() = if (at < 0) 0.0 else along[at]

    /** The route from the traveller on (all of it before the first position). */
    fun rest(): List<RoadFix> = fixes.subList(at.coerceAtLeast(0), fixes.size)

    private val latFrom = fixes.minOf { it.lat }
    private val latTo = fixes.maxOf { it.lat }
    private val lonFrom = fixes.minOf { it.lon }
    private val lonTo = fixes.maxOf { it.lon }

    /**
     * A position: found on the route (about where the last one and the way made since say, else
     * anywhere on it), or off it. Returns whether it is on the route.
     */
    fun locate(lat: Double, lon: Double): Boolean {
        val probe = RoadFix(0, lat, lon)
        val moved = lastFix?.let { RoadSense.metres(it, probe) } ?: 0.0
        lastFix = probe
        val from = headFrom
        if (from == null) headFrom = probe
        else if (RoadSense.metres(from, probe) >= HEADING_M) {
            heading = RoadSense.heading(from, probe)
            headFrom = probe
        }
        val best = (if (at >= 0 && onRoute) near(probe, moved) else -1).let { if (it >= 0) it else anywhere(probe) }
        awayM = if (best >= 0) RoadSense.metres(probe, fixes[best]) else Double.MAX_VALUE
        onRoute = best >= 0
        if (onRoute) {
            at = best
            against = opposed(best)
            if (leftM < ARRIVE_M && along[at] > lengthM * 0.6) arrived = true
        }
        return onRoute
    }

    /**
     * The point about where the traveller should be by now, or −1. (A way that comes back over
     * itself has two points at the same place: the one the way made so far points to.)
     */
    private fun near(probe: RoadFix, moved: Double): Int {
        val expected = along[at] + (if (against) -moved else moved)
        var best = -1
        var bestCost = Double.MAX_VALUE
        val to = along[at] + moved * 3 + AHEAD_M
        for (i in nearIndex(along[at] - BACK_M - moved) until fixes.size) {
            if (along[i] > to) break
            val d = RoadSense.metres(probe, fixes[i])
            if (d > REACH_M) continue
            val cost = d + abs(along[i] - expected) * 0.1 + if (opposed(i)) AGAINST_COST_M else 0.0
            if (cost < bestCost) {
                bestCost = cost
                best = i
            }
        }
        return best
    }

    /** The nearest point of the whole route, going its way if there is one, the first of a loop's two ends at the start; or −1. */
    private fun anywhere(probe: RoadFix): Int {
        // (Far from all of it: nothing to look for.)
        val lonM = REACH_M / 111_000.0 / max(0.05, kotlin.math.cos(Math.toRadians(probe.lat)))
        val latM = REACH_M / 110_000.0
        if (probe.lat < latFrom - latM || probe.lat > latTo + latM || probe.lon < lonFrom - lonM || probe.lon > lonTo + lonM) return -1
        var best = -1
        var bestCost = Double.MAX_VALUE
        for (i in fixes.indices) {
            val f = fixes[i]
            if (abs(f.lat - probe.lat) > latM || abs(f.lon - probe.lon) > lonM) continue
            val d = RoadSense.metres(probe, f)
            if (d > REACH_M) continue
            val later = if (at < 0) min(along[i] * 0.01, 60.0) else if (along[i] < along[at]) 30.0 else 0.0
            val cost = d + later + if (opposed(i)) AGAINST_COST_M else 0.0
            if (cost < bestCost) {
                bestCost = cost
                best = i
            }
        }
        return best
    }

    /** Whether the traveller heads against the route's way at point [i]. */
    private fun opposed(i: Int): Boolean {
        if (heading.isNaN()) return false
        val a = fixes[max(0, i - 1)]
        val b = fixes[min(fixes.size - 1, i + 1)]
        if (RoadSense.metres(a, b) < 1.0) return false
        var d = abs(RoadSense.heading(a, b) - heading)
        if (d > 180) d = 360 - d
        return d > 120
    }

    /** The first point at least [m] metres along. */
    private fun nearIndex(m: Double): Int {
        var lo = 0
        var hi = along.size - 1
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (along[mid] < m) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** The place [m] metres along (its ends beyond them): latitude, longitude, altitude. */
    private fun placeAt(m: Double): DoubleArray {
        val i = nearIndex(m)
        val b = fixes[i]
        if (i == 0 || along[i] <= m) return doubleArrayOf(b.lat, b.lon, b.altitudeM)
        val a = fixes[i - 1]
        val t = ((m - along[i - 1]) / (along[i] - along[i - 1])).coerceIn(0.0, 1.0)
        return doubleArrayOf(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t, a.altitudeM + (b.altitudeM - a.altitudeM) * t)
    }

    /** Where the route heads about [m] metres along (degrees, clockwise from north), from [half] metres before to as many after; NaN past its ends. */
    fun headingAbout(m: Double, half: Double): Double {
        val a = placeAt(m - half)
        val b = placeAt(m + half)
        val from = RoadFix(0, a[0], a[1])
        val to = RoadFix(0, b[0], b[1])
        return if (RoadSense.metres(from, to) < half * 0.2) Double.NaN else RoadSense.heading(from, to)
    }

    /** How high the route is about [m] metres along, metres (NaN: the file does not say). */
    fun altitudeAbout(m: Double, half: Double): Double {
        var s = 0.0
        for (k in -3..3) s += placeAt(m + half * k / 3)[2]
        return s / 7
    }

    /**
     * The stretch ahead from where the traveller is, as far as [ms] take at [speedKmh]: its bends
     * (degrees a km) and climb (metres a km, up positive), and whether it ends at the arrival.
     */
    fun ahead(ms: Long, speedKmh: Float, fromMs: Long = 0L): Stretch {
        // (From where it will be in [fromMs]: a song chosen before the one playing ends.)
        val here = max(0, at)
        val start = if (fromMs <= 0L) here else nearIndex(min(lengthM, along[here] + speedKmh / 3.6 * fromMs / 1000.0)).coerceAtLeast(here)
        val reach = speedKmh / 3.6 * ms / 1000.0
        val endM = min(lengthM, along[start] + max(200.0, reach))
        val end = nearIndex(endM).coerceAtLeast(min(fixes.size - 1, start + 1))
        var turned = 0.0
        var last: RoadFix? = null
        var lastHeading = Double.NaN
        for (i in start..end) {
            val f = fixes[i]
            val l = last
            if (l == null || RoadSense.metres(l, f) >= 25.0) {
                if (l != null) {
                    val h = RoadSense.heading(l, f)
                    if (!lastHeading.isNaN()) {
                        var dh = abs(h - lastHeading)
                        if (dh > 180) dh = 360 - dh
                        if (dh < 120) turned += dh
                    }
                    lastHeading = h
                }
                last = f
            }
        }
        val km = max(0.05, (along[end] - along[start]) / 1000.0)
        val a0 = fixes[start].altitudeM
        val a1 = fixes[end].altitudeM
        val climb = if (a0.isNaN() || a1.isNaN()) 0f else ((a1 - a0) / km).toFloat()
        return Stretch((turned / km).toFloat(), climb, end >= fixes.size - 1 || along[end] >= lengthM - ARRIVE_M)
    }

    /** The stretch ahead: bends a km, climb a km, and whether it reaches the end. */
    data class Stretch(val bendsDegPerKm: Float, val climbMPerKm: Float, val toTheEnd: Boolean)

    companion object {
        /** Farther than this from the route is off it. */
        const val REACH_M = 150.0
        private const val BACK_M = 100.0
        private const val AHEAD_M = 300.0
        private const val HEADING_M = 20.0
        private const val AGAINST_COST_M = 60.0

        /** The route's points are taken between these far apart, metres. */
        private const val CLOSEST_M = 8.0
        private const val FARTHEST_M = 30.0

        /** Closer than this to the end is arrived. */
        const val ARRIVE_M = 80.0

        /** [fixes] neither crowded (a trip recorded every second) nor far apart (a motorway's), so the nearest one tells where the way is. */
        internal fun evenly(fixes: List<RoadFix>): List<RoadFix> {
            val out = ArrayList<RoadFix>()
            for ((i, f) in fixes.withIndex()) {
                val last = out.lastOrNull()
                if (last == null) {
                    out.add(f)
                    continue
                }
                val d = RoadSense.metres(last, f)
                if (d < CLOSEST_M && i < fixes.size - 1) continue
                val n = kotlin.math.ceil(d / FARTHEST_M).toInt()
                for (k in 1 until n) {
                    val t = k / n.toDouble()
                    val ele = if (last.altitudeM.isNaN() || f.altitudeM.isNaN()) Double.NaN else last.altitudeM + (f.altitudeM - last.altitudeM) * t
                    out.add(RoadFix(0, last.lat + (f.lat - last.lat) * t, last.lon + (f.lon - last.lon) * t, altitudeM = ele))
                }
                out.add(f)
            }
            return out
        }
    }
}
