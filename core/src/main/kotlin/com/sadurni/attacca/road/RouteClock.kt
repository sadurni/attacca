package com.sadurni.attacca.road

import com.sadurni.attacca.world.RoadAhead

/** A route travelled by its own clock, without positions: where on it one is some time after setting off, for Attacca World's way. */
class RouteClock(val plan: RoutePlan) {
    private val follow = RouteFollow(plan)

    /** Each fix's distance from the start, metres. */
    private val along = DoubleArray(plan.fixes.size).also { d ->
        for (i in 1 until d.size) d[i] = d[i - 1] + RoadSense.metres(plan.fixes[i - 1], plan.fixes[i])
    }

    /** How far along the route it is [elapsedMs] after setting off, metres (of [follow]'s length). */
    fun alongM(elapsedMs: Long): Double {
        val all = plan.fixes
        if (all.size < 2 || along.last() <= 0.0) return 0.0
        val now = (all.first().timeMs + elapsedMs.coerceAtLeast(0L)).coerceAtMost(all.last().timeMs)
        val next = all.binarySearchBy(now) { it.timeMs }.let { if (it < 0) -it - 1 else it }.coerceIn(1, all.size - 1)
        val (a, b) = all[next - 1].timeMs to all[next].timeMs
        val t = if (b > a) ((now - a).toDouble() / (b - a)).coerceIn(0.0, 1.0) else 1.0
        return (along[next - 1] + (along[next] - along[next - 1]) * t) * follow.lengthM / along.last()
    }

    /** The place [elapsedMs] after setting off and the pace of the next minute, at the moment [atNs] (System.nanoTime). */
    fun ahead(elapsedMs: Long, atNs: Long): RoadAhead {
        val here = alongM(elapsedMs)
        return RoadAhead("list", follow, here, (alongM(elapsedMs + PACE_MS) - here) / (PACE_MS / 1000.0), atNs)
    }

    private companion object {
        const val PACE_MS = 60_000L
    }
}
