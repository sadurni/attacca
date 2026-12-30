package com.sadurni.attacca.world

import com.sadurni.attacca.road.RouteFollow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan
import kotlin.math.tanh

/**
 * Where the traveller is on a real route and how fast: [alongM] metres along [route] at the moment
 * [atNs] (System.nanoTime), going at [mps] metres a second.
 */
class RoadAhead(val id: String, val route: RouteFollow, val alongM: Double, val mps: Double, val atNs: Long) {
    /** How far along it is at [nowNs], going on as it was. */
    fun alongAt(nowNs: Long): Double = alongM + mps * ((nowNs - atNs) / 1e9).coerceIn(0.0, 300.0)
}

/**
 * The line of Attacca World's way when it goes like a real route: how far across it is and how much
 * it rises, row by row, for one song's land. The way always goes forward, so it is no map: a turn
 * of the route turns it to the same side at its moment and it comes straight again little by
 * little; the climbs are a slow rise under the music's own hills. Never changed once made: when the
 * route or the pace turn out otherwise, a new one keeps the rows already in sight (see [make]).
 */
class WayLine private constructor(
    private val first: Int,
    private val across: FloatArray,
    private val up: FloatArray,
    /** The route it follows; null: going back to the land's own way. */
    val id: String?,
    private val z0: Float,
    private val m0: Double,
    private val metresARow: Double,
) {
    /** How far across the way is at row [z]. */
    fun center(z: Float): Float = at(across, z)

    /** How much the route raises the way at row [z]. */
    fun rise(z: Float): Float = at(up, z)

    private fun at(a: FloatArray, z: Float): Float {
        val f = (z - first).coerceIn(0f, a.size - 1.001f)
        val i = f.toInt()
        return a[i] + (a[i + 1] - a[i]) * (f - i)
    }

    /** How many rows row [z] is off from where [road] will have the traveller by then ([zNow]: the row now). */
    fun offBy(road: RoadAhead, z: Float, zNow: Float, nowNs: Long): Float {
        val here = m0 + (z - z0) * metresARow
        val there = road.alongAt(nowNs) + (z - zNow) * road.mps / WorldLand.BLOCKS_PER_SECOND
        return (abs(there - here) / max(0.05, road.mps / WorldLand.BLOCKS_PER_SECOND)).toFloat()
    }

    companion object {
        /** Rows over which a line made again leaves the one before. */
        const val TURN_INTO = 60f

        /** Rows before the start and after the song's end it is known for (what is still seen as songs change). */
        private const val BEFORE = 120
        private const val AFTER = 260

        /** Rows it is worked out from before the first one kept, so nothing of its start shows. */
        private const val WARM = 200

        /** Farther across than this it does not go, and how high the route may raise it. */
        const val REACH = 24f
        const val RISE = 8f

        private const val STRAIGHTENS = 40f
        private const val COMES_BACK = 150f
        private const val STEEPEST = 0.72f

        /**
         * The line for [land]'s song: along [road] (null: the land's own way again), the traveller
         * at row [zNow] at [nowNs]. With [from] (the land this song has had until now) all is as
         * it was up to row [keepTo], then turns into the new line. Null when there is no need of one.
         */
        fun make(land: WorldLand, road: RoadAhead?, zNow: Float, nowNs: Long, from: WorldLand? = null, keepTo: Float = 0f): WayLine? {
            if (land.endZ > 1e6f || road == null && from?.line == null) return null
            val first = -BEFORE
            val n = BEFORE + land.endZ.toInt() + AFTER
            val across = FloatArray(n) { land.ownTurnsAt((first + it).toFloat()) }
            val up = FloatArray(n)
            var m0 = 0.0
            var perRow = 1.0
            if (road != null) {
                m0 = road.alongAt(nowNs)
                perRow = max(0.05, road.mps / WorldLand.BLOCKS_PER_SECOND)
                follow(road.route, m0 + (first - zNow) * perRow, perRow, across, up, land)
            }
            if (from != null) for (i in 0 until n) {
                val z = (first + i).toFloat()
                val k = ((z - keepTo) / TURN_INTO).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
                if (k >= 1f) break
                across[i] = from.lineAt(z) * (1 - k) + across[i] * k
                up[i] = (from.line?.rise(z) ?: 0f) * (1 - k) + up[i] * k
            }
            return WayLine(first, across, up, road?.id, zNow, m0, perRow)
        }

        /** Fills [across] and [up] along [route], from [m] metres along it, [perRow] metres each row. */
        private fun follow(route: RouteFollow, m: Double, perRow: Double, across: FloatArray, up: FloatArray, land: WorldLand) {
            // Where it heads: from a little before to a little after (a recorded trip's wobble is no bend).
            val half = max(8.0, perRow * 5)
            var last = Double.NaN
            var turn = 0f
            var x = 0f
            for (i in -WARM until across.size) {
                val h = route.headingAbout(m + i * perRow, half)
                if (!h.isNaN()) {
                    if (!last.isNaN()) {
                        var d = h - last
                        if (d > 180) d -= 360
                        if (d < -180) d += 360
                        turn += (d.coerceIn(-30.0, 30.0) / 180.0 * PI).toFloat() * 0.65f
                    }
                    last = h
                }
                turn = (turn - turn / STRAIGHTENS).coerceIn(-STEEPEST, STEEPEST)
                // (To the right on the screen is towards −x.)
                x += -tan(turn) - x / COMES_BACK
                if (i >= 0) {
                    val z = i - BEFORE.toFloat()
                    across[i] = REACH * tanh(x / REACH) + 1.1f * sin(z * 0.045f + land.swayPhase)
                }
            }
            // The climbs, against all that the song goes through (a flat way is not made a mountain).
            val high = DoubleArray(up.size) { route.altitudeAbout(m + it * perRow, max(30.0, perRow * 12)) }
            if (high.any { it.isNaN() }) return
            val low = high.min()
            val range = max(high.max() - low, max(12.0, up.size * perRow * 0.02))
            for (i in up.indices) up[i] = ((high[i] - low) / range).toFloat() * RISE
        }
    }
}
