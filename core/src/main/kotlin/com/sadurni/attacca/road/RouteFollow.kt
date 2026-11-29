package com.sadurni.attacca.road

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A GPX route followed live: where on the route the traveller is (the nearest point ahead of the
 * last one, within reach), how far is left, and what the stretch ahead is like (its bends and
 * climbs, read from the route itself) for the time a song lasts at the real pace. Off the route
 * (farther than [REACH_M]), nothing is known until it is found again.
 */
class RouteFollow(val plan: RoutePlan) {
    private val fixes = plan.fixes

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

    /** The distance left to the end, metres (the whole route before the first position). */
    val leftM: Double get() = if (at < 0) lengthM else max(0.0, lengthM - along[at])

    /**
     * A position: found on the route (the nearest point from a little before the last one on, or
     * anywhere when lost), or off it. Returns whether it is on the route.
     */
    fun locate(lat: Double, lon: Double): Boolean {
        val probe = RoadFix(0, lat, lon)
        var best = -1
        var bestD = Double.MAX_VALUE
        val from = if (at < 0 || !onRoute) 0 else nearIndex(along[at] - BACK_M)
        for (i in from until fixes.size) {
            // (Looking ahead only so far: a route that comes back on itself is not skipped.)
            if (at >= 0 && onRoute && along[i] - along[at] > AHEAD_M) break
            val d = RoadSense.metres(probe, fixes[i])
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        onRoute = best >= 0 && bestD <= REACH_M
        if (onRoute) {
            at = best
            if (leftM < ARRIVE_M && along[at] > lengthM * 0.6) arrived = true
        }
        return onRoute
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
        private const val AHEAD_M = 3_000.0

        /** Closer than this to the end is arrived. */
        const val ARRIVE_M = 80.0
    }
}
