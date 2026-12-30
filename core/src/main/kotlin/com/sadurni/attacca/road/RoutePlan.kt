package com.sadurni.attacca.road

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A route from a GPX file (a planned route or a recorded trip) read ahead: the way's kind, the
 * part of the day and so the tone at each moment of the drive, all before setting off.
 */
class RoutePlan private constructor(
    /** The route's fixes, timed (a planned route's times are guessed from its bends). */
    val fixes: List<RoadFix>,
    /** Whether the times came with the file (a recorded trip) or were guessed. */
    val timed: Boolean,
    /** The route's name in the file, if any. */
    val name: String?,
    /** How it is travelled: as asked, or (a recorded trip) as its speed shows. */
    val travel: Travel,
) {
    /** This route under another name (the one it is kept with). */
    fun named(name: String): RoutePlan = RoutePlan(fixes, timed, name, travel)

    /**
     * This route with only the points that tell its way and pace (a recorder's every second are
     * many times more): what is kept to follow it and to compare it.
     */
    fun light(): RoutePlan {
        val step = when (travel) {
            Travel.FOOT -> 6.0
            Travel.BIKE -> 10.0
            Travel.CAR -> 20.0
        }
        val out = ArrayList<RoadFix>()
        for ((i, f) in fixes.withIndex()) {
            val last = out.lastOrNull()
            if (last == null || i == fixes.size - 1 || RoadSense.metres(last, f) >= step || (timed && f.timeMs - last.timeMs >= LIGHT_MS)) out.add(f)
        }
        return RoutePlan(out, timed, name, travel)
    }

    /** Writes this route so that [read] gets it back at once (a GPX file's text takes long). */
    fun write(out: java.io.DataOutputStream) {
        out.writeBoolean(timed)
        out.writeUTF(name.orEmpty().take(500))
        out.writeUTF(travel.name)
        out.writeInt(fixes.size)
        for (f in fixes) {
            out.writeLong(f.timeMs)
            out.writeDouble(f.lat)
            out.writeDouble(f.lon)
            out.writeFloat(f.altitudeM.toFloat())
        }
    }

    /** The drive's length, milliseconds. */
    val durationMs: Long get() = if (fixes.size < 2) 0L else fixes.last().timeMs - fixes.first().timeMs

    /** The route's length, kilometres. */
    val distanceKm: Float by lazy { (fixes.zipWithNext { a, b -> RoadSense.metres(a, b) }.sum() / 1000.0).toFloat() }

    /**
     * The tone at each [stepMs] of the drive, starting at [departMs] (UTC millis: the part of the day
     * along the way), with [weather] and [character] as on the road; and the way's kind there.
     */
    fun tones(departMs: Long, weather: Weather, character: RoadCharacter, stepMs: Long = STEP_MS): List<Pair<Tone, RoadKind>> {
        if (fixes.size < 2) return emptyList()
        val sense = RoadSense(stillMps = when (travel) {
            Travel.FOOT -> 0.4
            Travel.BIKE -> 1.0
            Travel.CAR -> RoadSense.STILL_MPS
        }, travel = travel)
        val t0 = fixes.first().timeMs
        val out = ArrayList<Pair<Tone, RoadKind>>()
        var next = t0
        for (f in fixes) {
            sense.add(f)
            while (f.timeMs >= next) {
                val state = sense.state(f.timeMs)
                val at = departMs + (next - t0)
                val day = Sun.dayPart(f.lat, f.lon, at)
                val tone = if (travel == Travel.CAR) RoadMood.target(state, day, weather, character) else RoadMood.onTheWay(state, day, weather, character, travel)
                out.add(tone to state.kind)
                next += stepMs
            }
        }
        return out
    }

    companion object {
        /** In a light route, a point at least this often (a stop is still seen). */
        private const val LIGHT_MS = 15_000L

        /** A route written by [write], gone as [travel] (null: as it was); a planned one is timed for it. */
        fun read(input: java.io.DataInputStream, travel: Travel? = null): RoutePlan {
            val withTime = input.readBoolean()
            val name = input.readUTF().ifEmpty { null }
            val was = Travel.valueOf(input.readUTF())
            val points = List(input.readInt()) {
                RoadFix(input.readLong(), input.readDouble(), input.readDouble(), altitudeM = input.readFloat().toDouble())
            }
            return RoutePlan(if (withTime) points else timed(points, travel ?: was), withTime, name, travel ?: was)
        }

        /** A GPX file's route ([text]): its track points, else its route points, else its waypoints; null when it has fewer than two. */
        fun parse(text: String, travel: Travel? = null): RoutePlan? {
            val name = text.indexOf("<name>").takeIf { it >= 0 }?.let { from ->
                val to = text.indexOf("</name>", from)
                if (to < 0) null else text.substring(from + 6, to).trim().removePrefix("<![CDATA[").removeSuffix("]]>").trim()
                    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&").ifEmpty { null }
            }
            val points = sequenceOf("trkpt", "rtept", "wpt").map { tag -> points(text, tag) }.firstOrNull { it.size >= 2 } ?: return null
            val withTime = points.count { it.timeMs > 0 } >= points.size * 0.9
            val fixes = if (withTime) {
                points.filter { it.timeMs > 0 }.sortedBy { it.timeMs }.distinctBy { it.timeMs }
            } else timed(points, travel ?: Travel.CAR)
            if (fixes.size < 2) return null
            return RoutePlan(fixes, withTime, name, travel ?: if (withTime) travelOf(fixes) else Travel.CAR)
        }

        /** How a recorded trip was travelled, from its usual moving speed: walking, cycling or driving. */
        fun travelOf(fixes: List<RoadFix>): Travel {
            val speeds = fixes.zipWithNext { a, b ->
                val dt = (b.timeMs - a.timeMs) / 1000.0
                if (dt in 0.5..120.0) RoadSense.metres(a, b) / dt * 3.6 else -1.0
            }.filter { it > 1.5 }.sorted()
            if (speeds.isEmpty()) return Travel.CAR
            val usual = speeds[speeds.size / 2]
            return when {
                usual < 8.0 -> Travel.FOOT
                usual < 30.0 -> Travel.BIKE
                else -> Travel.CAR
            }
        }

        /** The points [tag] of a GPX file's text, gone through by hand: hundreds of long files may come at once. */
        private fun points(text: String, tag: String): List<RoadFix> {
            val out = ArrayList<RoadFix>()
            val open = "<$tag"
            val close = "</$tag>"
            var at = text.indexOf(open)
            while (at >= 0) {
                val from = at + open.length
                val end = text.indexOf('>', from)
                if (end < 0) break
                var next = end + 1
                if (text[from].isWhitespace()) {
                    var body = ""
                    if (text[end - 1] != '/') {
                        val to = text.indexOf(close, end)
                        if (to < 0) break
                        body = text.substring(end + 1, to)
                        next = to + close.length
                    }
                    val attrs = text.substring(from, end)
                    val lat = attribute(attrs, "lat")
                    val lon = attribute(attrs, "lon")
                    if (lat != null && lon != null) {
                        out.add(RoadFix(inside(body, "time")?.let(::isoMillis) ?: 0L, lat, lon, altitudeM = inside(body, "ele")?.toDoubleOrNull() ?: Double.NaN))
                    }
                }
                at = text.indexOf(open, next)
            }
            return out
        }

        /** The number of the attribute [name] (after a space; in either quotes, spaces about its =). */
        private fun attribute(attrs: String, name: String): Double? {
            var at = attrs.indexOf(name)
            while (at >= 0) {
                var i = at + name.length
                while (i < attrs.length && attrs[i].isWhitespace()) i++
                if (at > 0 && attrs[at - 1].isWhitespace() && i < attrs.length && attrs[i] == '=') {
                    i++
                    while (i < attrs.length && attrs[i].isWhitespace()) i++
                    val quote = attrs.getOrNull(i) ?: return null
                    val to = attrs.indexOf(quote, i + 1)
                    return if (to < 0) null else attrs.substring(i + 1, to).trim().toDoubleOrNull()
                }
                at = attrs.indexOf(name, i)
            }
            return null
        }

        /** What the first <[tag]> of [body] holds. */
        private fun inside(body: String, tag: String): String? {
            val from = body.indexOf("<$tag>")
            if (from < 0) return null
            val to = body.indexOf('<', from + tag.length + 2)
            return if (to < 0) null else body.substring(from + tag.length + 2, to).trim().ifEmpty { null }
        }

        /** An ISO 8601 time (as GPX has it) in UTC millis; 0 when it cannot be read. */
        fun isoMillis(s: String): Long = plainMillis(s) ?: runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }
            .recoverCatching { java.time.Instant.parse(s).toEpochMilli() }
            .recoverCatching { java.time.LocalDateTime.parse(s).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }
            .getOrDefault(0L)

        /** The usual "2026-12-29T14:35:38Z" (or with a fraction), read at once; null: another form. */
        private fun plainMillis(s: String): Long? {
            if (s.length < 20 || s.last() != 'Z' || s[4] != '-' || s[7] != '-' || s[10] != 'T' || s[13] != ':' || s[16] != ':') return null
            fun number(from: Int, to: Int): Int {
                var n = 0
                for (i in from until to) n = n * 10 + (s[i] - '0').also { if (it !in 0..9) return -1 }
                return n
            }
            val month = number(5, 7)
            val day = number(8, 10)
            val parts = intArrayOf(number(0, 4), number(11, 13), number(14, 16), number(17, 19))
            if (month !in 1..12 || day !in 1..28 && runCatching { java.time.LocalDate.of(parts[0], month, day) }.isFailure || parts.any { it < 0 } || parts[1] > 23 || parts[2] > 59 || parts[3] > 59) return null
            var ms = 0
            if (s.length > 20) {
                if (s[19] != '.') return null
                val digits = s.length - 21
                if (digits < 1) return null
                ms = number(20, 20 + minOf(3, digits))
                if (ms < 0 || (20 until s.length - 1).any { s[it] !in '0'..'9' }) return null
                repeat(3 - minOf(3, digits)) { ms *= 10 }
            }
            return java.time.LocalDate.of(parts[0], month, day).toEpochDay() * 86_400_000L + (parts[1] * 3600 + parts[2] * 60 + parts[3]) * 1000L + ms
        }

        /**
         * A planned route's points timed as a drive would go: the points made denser (every
         * [STEP_M] metres), then each stretch's speed from how much the way bends there (straight:
         * fast; tight bends: slow).
         */
        private fun timed(points: List<RoadFix>, travel: Travel): List<RoadFix> {
            val dense = ArrayList<RoadFix>()
            for (i in points.indices) {
                val a = points[i]
                dense.add(a)
                val b = points.getOrNull(i + 1) ?: break
                val d = RoadSense.metres(a, b)
                val n = (d / STEP_M).toInt()
                for (k in 1 until n) {
                    val t = k / n.toDouble()
                    val ele = if (a.altitudeM.isNaN() || b.altitudeM.isNaN()) Double.NaN else a.altitudeM + (b.altitudeM - a.altitudeM) * t
                    dense.add(RoadFix(0, a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t, altitudeM = ele))
                }
            }
            // Each point's bends: the heading's turns over some 300 m about it.
            val headings = DoubleArray(dense.size) { i -> if (i + 1 < dense.size) RoadSense.heading(dense[i], dense[i + 1]) else 0.0 }
            val turn = DoubleArray(dense.size)
            for (i in 1 until dense.size - 1) {
                var dh = abs(headings[i] - headings[i - 1])
                if (dh > 180) dh = 360 - dh
                turn[i] = if (dh < 120) dh else 0.0
            }
            val reach = max(1, (150 / STEP_M).toInt())
            var timeMs = 1L
            val out = ArrayList<RoadFix>(dense.size)
            for (i in dense.indices) {
                if (i > 0) {
                    val from = max(0, i - reach)
                    val to = min(dense.size - 1, i + reach)
                    var sum = 0.0
                    var len = 0.0
                    for (k in from + 1..to) {
                        sum += turn[k]
                        len += RoadSense.metres(dense[k - 1], dense[k])
                    }
                    val degPerKm = if (len > 50) sum / (len / 1000) else 0.0
                    val d = RoadSense.metres(dense[i - 1], dense[i])
                    val up = (dense[i].altitudeM - dense[i - 1].altitudeM).takeIf { !it.isNaN() } ?: 0.0
                    timeMs += when (travel) {
                        // Driving: slower the more it bends.
                        Travel.CAR -> d / ((115.0 / (1.0 + degPerKm / 160.0)).coerceIn(25.0, 115.0) / 3.6) * 1000
                        // Walking: 4.8 km/h on the flat, a minute more for every 10 m climbed.
                        Travel.FOOT -> d / (4.8 / 3.6) * 1000 + max(0.0, up) * 6_000
                        // Cycling: 18 km/h on the flat, slower uphill, a little faster down.
                        Travel.BIKE -> d / (18.0 / 3.6) * 1000 + max(0.0, up) * 1_500 - min(0.0, up).let { -it } * 200
                    }.toLong().coerceAtLeast(1L)
                }
                val p = dense[i]
                out.add(RoadFix(timeMs, p.lat, p.lon, altitudeM = p.altitudeM))
            }
            // The fixes' speeds as they were worked out (so the reading takes them as given).
            return out.mapIndexed { i, f ->
                if (i == 0) f else {
                    val dt = (f.timeMs - out[i - 1].timeMs) / 1000.0
                    f.copy(speedMps = if (dt > 0) (RoadSense.metres(out[i - 1], f) / dt).toFloat() else 0f)
                }
            }
        }

        private const val STEP_M = 50.0

        /** A route's tones are read every this long of the drive. */
        const val STEP_MS = 30_000L
    }
}
