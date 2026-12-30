package com.sadurni.attacca.road

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * Tells whether two routes are the same way: nearly all of each goes where the other does, in the
 * same order and direction, with no stretch of its own long enough to be a variant. (A receiver's
 * error is some metres to some tens: two streets closer than that cannot be told apart.)
 */
object SameRoute {

    /** How far apart the same way may be, the longest stretch elsewhere, the least worth keeping and the longest unknown stretch, metres. */
    private class Limits(val apart: Double, val aside: Double, val least: Double, val gap: Double)

    /**
     * How lenient the comparison is: the share of the way that may be missing at its [ends] (the
     * recorder started late or stopped early), the share that may go elsewhere between them
     * ([off]), and how many times the usual the longest stretch elsewhere ([aside]) and the
     * distance between the same way's two recordings ([apart]) may be.
     */
    class Margins(val ends: Double = 0.0, val off: Double = 0.05, val aside: Double = 1.0, val apart: Double = 1.0)

    /** The margins used unless others are asked for: a recording begun late or ended early is the same way. */
    val USUAL = Margins(ends = 0.20)

    /** All of the way must be there. */
    val WHOLE = Margins()

    private fun limits(t: Travel, m: Margins) = limits(t).let { Limits(it.apart * m.apart, it.aside * m.aside, it.least, it.gap) }

    private fun limits(t: Travel) = when (t) {
        Travel.FOOT -> Limits(35.0, 150.0, 500.0, 100.0)
        Travel.BIKE -> Limits(45.0, 250.0, 1000.0, 200.0)
        Travel.CAR -> Limits(70.0, 500.0, 2000.0, 600.0)
    }

    /** How both are compared: as the recorded one was travelled; two planned ones as walks, the strictest. Null: travelled otherwise, not the same. */
    private fun travelOf(a: RoutePlan, b: RoutePlan): Travel? = when {
        a.timed && b.timed -> a.travel.takeIf { it == b.travel }
        a.timed -> a.travel
        b.timed -> b.travel
        else -> Travel.FOOT
    }

    /** Whether lengths [aKm] and [bKm] could be of the same way at all (so the rest need not be looked at). */
    fun mayBe(aKm: Float, bKm: Float, margins: Margins = USUAL): Boolean = abs(aKm - bKm) <= max(aKm, bKm) * (0.15f + margins.ends.toFloat()) + 0.5f

    fun same(a: RoutePlan, b: RoutePlan, margins: Margins = USUAL): Boolean {
        val how = travelOf(a, b) ?: return false
        val l = limits(how, margins)
        // How far apart the ends may be, and how unlike the lengths, with what may be missing.
        val missing = margins.ends * max(a.distanceKm, b.distanceKm) * 1000
        if (RoadSense.metres(a.fixes.first(), b.fixes.first()) > l.aside + missing || RoadSense.metres(a.fixes.last(), b.fixes.last()) > l.aside + missing) return false
        if (abs(a.distanceKm - b.distanceKm) * 1000 > max(a.distanceKm, b.distanceKm) * 150 + l.aside + missing) return false
        val ofA = along(a, b, l, margins) ?: return false
        val ofB = along(b, a, l, margins) ?: return false
        // (What is missing at an end is missing from one of them; each with its own there, they are two ways.)
        return minOf(ofA.first, ofB.first) <= l.aside && minOf(ofA.second, ofB.second) <= l.aside
    }

    /**
     * Whether [added], just come, takes the place of [kept], the same way: the later one
     * ([isLater]), unless one of them lacks a stretch at an end; then the fuller one.
     */
    fun takesPlace(added: RoutePlan, kept: RoutePlan): Boolean {
        if (kept.timed && !added.timed) return false
        if (same(added, kept, WHOLE)) return isLater(added, kept)
        val (new, old) = added.distanceKm to kept.distanceKm
        return if (abs(new - old) > max(new, old) * 0.03f) new > old else isLater(added, kept)
    }

    /**
     * Whether [added] is from later than [kept], the same way: a recorded one by its
     * date, and never a planned one in a recorded one's place (its real times would be lost).
     */
    fun isLater(added: RoutePlan, kept: RoutePlan): Boolean = when {
        !added.timed -> !kept.timed
        !kept.timed -> true
        else -> added.fixes.first().timeMs > kept.fixes.first().timeMs
    }

    /** Whether [part] is only a stretch of [whole] (stopped half way, or set off from half way). */
    fun isPart(part: RoutePlan, whole: RoutePlan): Boolean {
        val how = travelOf(part, whole) ?: return false
        return part.distanceKm < whole.distanceKm && along(part, whole, limits(how), WHOLE) != null
    }

    /** Whether [a] goes along [b], its way, but for a small part of it and no long stretch: the metres of [a] that [b] lacks at its start and at its end; null when it does not. */
    private fun along(a: RoutePlan, b: RoutePlan, l: Limits, margins: Margins): Pair<Double, Double>? {
        val follow = RouteFollow(b)
        val mine = RouteFollow.evenly(a.fixes)
        val whole = a.distanceKm * 1000.0
        val allowed = max(50.0, whole * margins.off)
        val ends = whole * margins.ends
        // The stretches on it and off it by turns, metres (the first one on, may be nothing).
        val runs = arrayListOf(0.0)
        var off = 0.0
        for (i in mine.indices) {
            val step = if (i == 0) 0.0 else RoadSense.metres(mine[i - 1], mine[i])
            val on = follow.locate(mine[i].lat, mine[i].lon) && !follow.against && follow.awayM <= l.apart
            if (on == (runs.size % 2 == 1)) runs[runs.size - 1] += step else runs.add(step)
            if (!on) {
                off += step
                if (off > allowed + ends || runs.last() > max(l.aside, ends)) return null
            }
        }
        // What the other lacks at its start and its end. (Setting off and coming back by the same
        // street, a start that is missing looks for a moment like the end: a short stretch on it there is none.)
        var from = 0
        var to = runs.size
        var missing = 0.0
        var atStart = 0.0
        if (ends > 0) {
            var k = 1
            while (k < runs.size && runs[k - 1] < BRIEF_M) {
                val more = runs[k - 1] + runs[k]
                if (missing + more > ends) break
                missing += more
                from = k + 1
                k += 2
            }
            atStart = missing
            k = if (runs.size % 2 == 0) runs.size - 1 else runs.size - 2
            while (k > from && (k + 1 >= to || runs[k + 1] < BRIEF_M)) {
                val more = runs[k] + (if (k + 1 < to) runs[k + 1] else 0.0)
                if (missing + more > ends) break
                missing += more
                to = k
                k -= 2
            }
        }
        var aside = 0.0
        for (k in from until to) if (k % 2 == 1) {
            aside += runs[k]
            if (runs[k] > l.aside) return null
        }
        return if (to > from && aside <= allowed) atStart to missing - atStart else null
    }

    /** On the other route for less than this, metres, between two stretches off it: by chance. */
    private const val BRIEF_M = 80.0

    /** Whether a drive recorded as [fixes] is worth keeping as a route: long enough, and known nearly all the way. */
    fun worthKeeping(fixes: List<RoadFix>, travel: Travel): Boolean {
        val l = limits(travel)
        var all = 0.0
        var unknown = 0.0
        for ((a, b) in fixes.zipWithNext()) {
            val d = RoadSense.metres(a, b)
            all += d
            if (d > l.gap) unknown += d
        }
        return all >= l.least && unknown <= all * 0.2
    }

    /** [fixes] with steadier heights: the barometer's rises and falls about the satellites' height when there is one, else theirs evened out. */
    fun steadyHeights(fixes: List<RoadFix>): List<RoadFix> {
        val known = fixes.filter { !it.altitudeM.isNaN() }
        if (known.isEmpty()) return fixes
        if (fixes.all { !it.pressureHpa.isNaN() && it.pressureHpa > 0 }) {
            fun air(f: RoadFix) = 44_330.0 * (1.0 - (f.pressureHpa / 1013.25).pow(1.0 / 5.255))
            val base = known.map { it.altitudeM - air(it) }.average()
            return fixes.map { it.copy(altitudeM = air(it) + base) }
        }
        return fixes.mapIndexed { i, f ->
            val near = (maxOf(0, i - 6)..minOf(fixes.size - 1, i + 6)).map { fixes[it].altitudeM }.filter { !it.isNaN() }
            if (near.isEmpty()) f else f.copy(altitudeM = near.average())
        }
    }

    /** [fixes] as a GPX file's text, named [name]. */
    fun gpx(name: String, fixes: List<RoadFix>): String = buildString {
        val shown = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Attacca\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n<trk><name>").append(shown).append("</name><trkseg>\n")
        for (f in fixes) {
            append(String.format(java.util.Locale.ROOT, "<trkpt lat=\"%.6f\" lon=\"%.6f\">", f.lat, f.lon))
            if (!f.altitudeM.isNaN()) append(String.format(java.util.Locale.ROOT, "<ele>%.1f</ele>", f.altitudeM))
            append("<time>").append(java.time.Instant.ofEpochMilli(f.timeMs)).append("</time></trkpt>\n")
        }
        append("</trkseg></trk>\n</gpx>\n")
    }
}
