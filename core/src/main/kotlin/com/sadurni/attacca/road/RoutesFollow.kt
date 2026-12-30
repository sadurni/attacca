package com.sadurni.attacca.road

import kotlin.math.max

/**
 * Several GPX routes followed at once, without knowing which one will be taken: those chosen for
 * the drive ([Way.chosen]: ways to get there) and others kept on the device (the usual walks,
 * recognised as they are made). Where they share the way, all of them are possible and the
 * stretch ahead is what they say between them, the likelier ones more; once the traveller has
 * left one for a while it is out, until its way is taken again. The chosen ones come first: the
 * others only count while none of those is being travelled. On none, the road as it comes.
 */
class RoutesFollow(ways: List<Way>) {

    /** A route that may be travelled: an [id] of the caller's, whether it was [chosen] for this drive, and how many times it was travelled before. */
    class Way(val id: String, val plan: RoutePlan, val chosen: Boolean, val times: Int = 0) {
        val follow = RouteFollow(plan)

        /** Metres made on it in a row, going its way. */
        var withM = 0.0
            internal set

        /** Metres made since last on it. */
        internal var awayForM = 0.0

        /** It is being travelled, as far as is known. */
        var possible = false
            internal set
    }

    val ways: List<Way> = ways

    private var last: RoadFix? = null

    /** The distance a route was last looked for from afar at, metres made. */
    private var madeM = 0.0
    private var lookedAtM = Double.NEGATIVE_INFINITY

    /** The routes chosen for the drive. */
    val chosen: List<Way> get() = ways.filter { it.chosen }

    /** The routes the traveller may be on now, the likeliest first; before any position, those chosen. */
    @Volatile
    var possible: List<Way> = chosen
        private set

    /** Whether a position has come. */
    @Volatile
    var located: Boolean = false
        private set

    /** Whether the traveller is on (or about to set off on) at least one of them. */
    val onRoute: Boolean get() = possible.isNotEmpty()

    /** The likeliest route now, or null. */
    val likeliest: Way? get() = possible.firstOrNull()

    /** The only route that can be, or null while there are several (or none). */
    val sure: Way? get() = possible.singleOrNull()

    /** The end of a route chosen has been reached, with no other possible one going on from there. */
    @Volatile
    var arrived: Boolean = false
        private set

    /** A position. */
    fun locate(lat: Double, lon: Double) {
        val here = RoadFix(0, lat, lon)
        val before = last
        val moved = if (before == null) 0.0 else RoadSense.metres(before, here)
        // (Standing still, the position wanders: those metres are not made.)
        if (before != null && moved < STEP_M) return
        last = here
        madeM += moved
        // A route not being travelled is looked for now and then only (all of it is searched).
        val look = madeM - lookedAtM >= LOOK_M
        if (look) lookedAtM = madeM
        for (w in ways) if (w.follow.onRoute || look) w.follow.locate(lat, lon)
        val nearest = ways.filter { it.follow.onRoute && !it.follow.against }.minOfOrNull { it.follow.awayM } ?: Double.MAX_VALUE
        val lost = ways.none { it.chosen && it.possible }
        for (w in ways) {
            val f = w.follow
            val tell = tellApartM(w.plan.travel)
            // On it: within reach, and not clearly farther than the way another one follows.
            val on = f.onRoute && !f.against && f.awayM <= max(tell, nearest + tell)
            if (on) {
                w.withM += moved
                w.awayForM = 0.0
                // (One chosen counts at once while on none of them; any other, after a good while on
                // it: a crossing or a few metres in common are not that way.)
                if (!w.possible && (w.chosen && lost || w.withM >= joinM(w.plan.travel))) w.possible = true
            } else {
                w.awayForM += moved
                if (w.awayForM >= leaveM(w.plan.travel) || !w.possible) {
                    w.possible = false
                    w.withM = 0.0
                }
            }
        }
        located = true
        val now = ways.filter { it.possible }
        val mine = now.filter { it.chosen }.ifEmpty { now }
        possible = mine.sortedByDescending { weight(it, mine) }
        if (mine.isNotEmpty() && mine.all { it.chosen && it.follow.arrived }) arrived = true
    }

    /** How likely [w] is among [all] (not a share: only to compare): the times it was travelled, and how much of the way made was its own. */
    private fun weight(w: Way, all: List<Way>): Double {
        val most = all.maxOf { it.withM }
        return (1.0 + w.times) * if (most <= 0) 1.0 else 0.25 + 0.75 * w.withM / most
    }

    /**
     * What is ahead ([RouteFollow.ahead]) on the routes still possible, between them by how likely
     * each is; the end only when all reach theirs. Null when on none.
     */
    fun ahead(ms: Long, speedKmh: Float, fromMs: Long = 0L): RouteFollow.Stretch? {
        val now = possible
        if (now.isEmpty()) return null
        var bends = 0.0
        var climb = 0.0
        var sum = 0.0
        var end = true
        for (w in now) {
            val s = w.follow.ahead(ms, speedKmh, fromMs)
            val k = weight(w, now)
            bends += s.bendsDegPerKm * k
            climb += s.climbMPerKm * k
            sum += k
            end = end && s.toTheEnd
        }
        return RouteFollow.Stretch((bends / sum).toFloat(), (climb / sum).toFloat(), end && now.all { it.chosen })
    }

    /** The distance left, metres: the least and the most of the routes possible; null when on none. */
    val leftM: ClosedFloatingPointRange<Double>?
        get() = possible.takeIf { it.isNotEmpty() }?.let { p -> p.minOf { it.follow.leftM }..p.maxOf { it.follow.leftM } }

    /** The distance left to the arrival when it is known: on routes chosen, whose ends are as far; else null. */
    val leftToArrivalM: Double?
        get() {
            val now = possible
            if (now.isEmpty() || !located || now.any { !it.chosen }) return null
            val left = leftM ?: return null
            return left.endInclusive.takeIf { left.endInclusive - left.start <= max(SAME_END_M, left.endInclusive * 0.1) }
        }

    private companion object {
        /** Positions closer than this to the last one are not a move, metres. */
        const val STEP_M = 4.0
        const val LOOK_M = 20.0

        /** Ends this alike are the same arrival, metres. */
        const val SAME_END_M = 200.0

        /** Two ways this far from each other are told apart, metres. */
        fun tellApartM(t: Travel) = when (t) {
            Travel.FOOT -> 35.0
            Travel.BIKE -> 45.0
            Travel.CAR -> 70.0
        }

        /** Off a route for this long, it is not the one being travelled, metres. */
        fun leaveM(t: Travel) = when (t) {
            Travel.FOOT -> 40.0
            Travel.BIKE -> 80.0
            Travel.CAR -> 200.0
        }

        /** On a route not chosen for this long, it may be the one being travelled, metres. */
        fun joinM(t: Travel) = when (t) {
            Travel.FOOT -> 80.0
            Travel.BIKE -> 200.0
            Travel.CAR -> 600.0
        }
    }
}
