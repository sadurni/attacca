package com.sadurni.attacca.road

/**
 * A small drawing of the way: what is [made] already (its last point: here), and each way that may
 * come ([ahead], from here on); whole, and [close] about here with every point there is.
 */
class RoadMap(val made: List<RoadFix>, val ahead: List<List<RoadFix>>, val close: Close? = null) {

    /** What is about [here], a square [acrossM] metres wide: the pieces of the way made and of those ahead that cross it. */
    class Close(val here: RoadFix, val acrossM: Double, val made: List<List<RoadFix>>, val ahead: List<List<RoadFix>>)

    /** Whether there is a line to draw. */
    val drawable: Boolean get() = made.size >= 2 || ahead.any { it.size >= 2 }

    companion object {
        /** More points than these do not show in a small drawing. */
        const val POINTS = 400

        /** A route travelled by its own clock only: [elapsedMs] after setting off. */
        fun at(plan: RoutePlan, elapsedMs: Long): RoadMap {
            val all = plan.fixes
            if (all.size < 2) return RoadMap(emptyList(), emptyList())
            val now = (all.first().timeMs + elapsedMs.coerceAtLeast(0L)).coerceAtMost(all.last().timeMs)
            var next = all.binarySearchBy(now) { it.timeMs }.let { if (it < 0) -it - 1 else it }
            while (next < all.size - 1 && all[next].timeMs <= now) next++
            next = next.coerceIn(1, all.size - 1)
            val a = all[next - 1]
            val b = all[next]
            val t = if (b.timeMs > a.timeMs) ((now - a.timeMs).toDouble() / (b.timeMs - a.timeMs)).coerceIn(0.0, 1.0) else 1.0
            val here = RoadFix(now, a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
            return of(all.subList(0, next) + here, listOf(listOf(here) + all.subList(next, all.size)), plan.travel)
        }

        /** Of the whole lines, as they come, gone as [travel]: thinned to be seen whole, and what is close. */
        fun of(made: List<RoadFix>, ahead: List<List<RoadFix>>, travel: Travel): RoadMap {
            val here = made.lastOrNull()
            val across = when (travel) {
                Travel.FOOT -> 500.0
                Travel.BIKE -> 1200.0
                Travel.CAR -> 3000.0
            }
            val close = here?.let { h -> Close(h, across, near(made, h, across / 2), ahead.flatMap { near(it, h, across / 2) }) }
            return RoadMap(thin(made), ahead.map { thin(it) }, close)
        }

        /** The pieces of [line] within [reachM] of [here] (north, south, east and west), each with the points just outside it. */
        fun near(line: List<RoadFix>, here: RoadFix, reachM: Double): List<List<RoadFix>> {
            val lat = reachM / 111_320.0
            val lon = lat / kotlin.math.cos(Math.toRadians(here.lat)).coerceAtLeast(0.01)
            fun inside(p: RoadFix) = kotlin.math.abs(p.lat - here.lat) <= lat && kotlin.math.abs(p.lon - here.lon) <= lon
            val out = ArrayList<List<RoadFix>>()
            var piece: ArrayList<RoadFix>? = null
            for ((i, p) in line.withIndex()) {
                if (inside(p)) {
                    val now = piece ?: ArrayList<RoadFix>().also { n ->
                        piece = n
                        if (i > 0) n.add(line[i - 1])
                    }
                    now.add(p)
                } else piece?.let {
                    it.add(p)
                    out.add(it)
                    piece = null
                }
            }
            piece?.let { out.add(it) }
            return out.filter { it.size >= 2 }
        }

        /** [points] with [most] of them at most, evenly taken, the first and the last always. */
        fun thin(points: List<RoadFix>, most: Int = POINTS): List<RoadFix> {
            if (points.size <= most) return points.toList()
            val last = points.size - 1
            return List(most) { points[(it.toLong() * last / (most - 1)).toInt()] }
        }
    }
}
