package com.sadurni.attacca.road

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The part of the day as the sun stands (worked out on the device from the time and place). */
enum class DayPart { NIGHT, DAWN, DAY, DUSK }

/**
 * The weather as the listener says it (chosen at the start, changed at any time); ANY leaves it
 * out. Kept apart from where it comes from: another source (none yet: Attacca stays offline) could
 * set it the same way.
 */
enum class Weather { ANY, SUNNY, CLOUDY, RAIN, STORM, FOG, SNOW }

/**
 * How the music meets the road: [ACCOMPANY] follows it (fast and open, wide and bright; night,
 * darker); [BALANCE] goes against what tires or upsets (calm and cheerful in a jam, rising little
 * by little on a long night drive to keep awake).
 */
enum class RoadCharacter { ACCOMPANY, BALANCE }

/** How a route is travelled. */
enum class Travel { FOOT, BIKE, CAR }

/** A tone to aim at: [energy] and [positivity] as the collection's percentiles (0 … 1). */
data class Tone(val energy: Float, val positivity: Float)

/** Where the sun stands, all on the device. */
object Sun {
    /** The sun's height over the horizon, degrees, at [timeMs] (UTC millis) in [lat], [lon] (NOAA's way, to a fraction of a degree). */
    fun elevation(lat: Double, lon: Double, timeMs: Long): Double {
        val jd = timeMs / 86_400_000.0 + 2_440_587.5
        val t = (jd - 2_451_545.0) / 36_525.0
        val l0 = (280.46646 + t * (36_000.76983 + t * 0.0003032)).mod(360.0)
        val m = 357.52911 + t * (35_999.05029 - 0.0001537 * t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val mr = m.rad()
        val c = sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t)) + sin(2 * mr) * (0.019993 - 0.000101 * t) + sin(3 * mr) * 0.000289
        val trueLong = l0 + c
        val omega = 125.04 - 1934.136 * t
        val lambda = trueLong - 0.00569 - 0.00478 * sin(omega.rad())
        val eps0 = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val eps = eps0 + 0.00256 * cos(omega.rad())
        val decl = asin(sin(eps.rad()) * sin(lambda.rad()))
        val y = Math.tan(eps.rad() / 2).let { it * it }
        val l0r = l0.rad()
        val eqTime = 4 * (y * sin(2 * l0r) - 2 * e * sin(mr) + 4 * e * y * sin(mr) * cos(2 * l0r) - 0.5 * y * y * sin(4 * l0r) - 1.25 * e * e * sin(2 * mr)) * 180 / PI
        val minutesUtc = (timeMs.mod(86_400_000L)) / 60_000.0
        val trueSolar = (minutesUtc + eqTime + 4 * lon).mod(1440.0)
        val hourAngle = (trueSolar / 4 - 180).rad()
        val latR = lat.rad()
        val cosZenith = sin(latR) * sin(decl) + cos(latR) * cos(decl) * cos(hourAngle)
        return 90 - Math.toDegrees(Math.acos(cosZenith.coerceIn(-1.0, 1.0)))
    }

    /** The part of the day at [timeMs] in [lat], [lon]: night under −6°, dawn or dusk near the horizon (up to 10°), day above. */
    fun dayPart(lat: Double, lon: Double, timeMs: Long): DayPart {
        val h = elevation(lat, lon, timeMs)
        if (h < -6) return DayPart.NIGHT
        if (h > 10) return DayPart.DAY
        // Rising or setting: a quarter of an hour later, higher or lower.
        return if (elevation(lat, lon, timeMs + 900_000L) >= h) DayPart.DAWN else DayPart.DUSK
    }

    /** Without a place: from the clock alone ([hour] 0 … 23, local). */
    fun dayPartOfHour(hour: Int): DayPart = when (hour) {
        in 6..8 -> DayPart.DAWN
        in 9..18 -> DayPart.DAY
        in 19..21 -> DayPart.DUSK
        else -> DayPart.NIGHT
    }

    private fun Double.rad() = this * PI / 180
}

/**
 * The tone the music aims at on the road: from the kind of way, the part of the day, the weather,
 * how long the drive has gone on and the character chosen. Moves at most [step] a track (see
 * [toward]), so the music turns as the road does, not with every traffic light.
 */
object RoadMood {
    /** How far the tone moves from one track to the next, at most. */
    const val STEP = 0.14f

    fun target(state: RoadState, day: DayPart, weather: Weather, character: RoadCharacter): Tone {
        var e: Float
        var p: Float
        val hours = state.drivenMs / 3_600_000f
        val night = day == DayPart.NIGHT || state.dark
        when (character) {
            RoadCharacter.ACCOMPANY -> {
                when (state.kind) {
                    RoadKind.STOPPED -> { e = 0.38f; p = 0.55f }
                    RoadKind.JAM -> { e = 0.36f; p = 0.5f }
                    RoadKind.TOWN -> { e = 0.46f; p = 0.6f }
                    RoadKind.ROAD -> { e = 0.6f; p = 0.62f }
                    RoadKind.MOTORWAY -> { e = 0.7f; p = 0.62f }
                    RoadKind.WINDING -> { e = 0.64f; p = 0.52f }
                    RoadKind.MOUNTAIN -> { e = if (state.climbMPerKm > 0) 0.68f else 0.56f; p = 0.56f }
                    // (On foot or by bike [onTheWay] reads the way; these only if asked here.)
                    RoadKind.STROLL, RoadKind.EASY -> { e = 0.42f; p = 0.62f }
                    RoadKind.WALK, RoadKind.RIDE -> { e = 0.52f; p = 0.62f }
                    RoadKind.BRISK, RoadKind.FAST -> { e = 0.64f; p = 0.62f }
                    RoadKind.CLIMB -> { e = 0.62f; p = 0.56f }
                    RoadKind.DESCENT -> { e = 0.5f; p = 0.66f }
                }
                when (day) {
                    DayPart.NIGHT -> { e -= 0.12f; p -= 0.14f }
                    DayPart.DAWN -> { e -= 0.06f; p += 0.12f }
                    DayPart.DUSK -> { e -= 0.04f; p += 0.06f }
                    DayPart.DAY -> Unit
                }
                if (state.dark && day != DayPart.NIGHT) { e -= 0.05f; p -= 0.06f }
                when (weather) {
                    Weather.ANY -> Unit
                    Weather.SUNNY -> { e += 0.03f; p += 0.1f }
                    Weather.CLOUDY -> { p -= 0.06f }
                    Weather.RAIN -> { e -= 0.08f; p -= 0.1f }
                    Weather.STORM -> { e += 0.1f; p -= 0.16f }
                    Weather.FOG -> { e -= 0.1f; p -= 0.08f }
                    Weather.SNOW -> { e -= 0.1f; p += 0.03f }
                }
            }
            RoadCharacter.BALANCE -> {
                when (state.kind) {
                    RoadKind.STOPPED -> { e = 0.4f; p = 0.65f }
                    // Calm and cheerful where the road upsets.
                    RoadKind.JAM -> { e = 0.3f; p = 0.78f }
                    RoadKind.TOWN -> { e = 0.36f; p = 0.72f }
                    RoadKind.ROAD -> { e = 0.55f; p = 0.62f }
                    // A long straight way tires: livelier the longer it goes on.
                    RoadKind.MOTORWAY -> { e = 0.56f + min(0.2f, 0.08f * hours); p = 0.62f }
                    // Bends ask for attention: steady, not wild.
                    RoadKind.WINDING, RoadKind.MOUNTAIN -> { e = 0.46f; p = 0.58f }
                    RoadKind.STROLL, RoadKind.EASY -> { e = 0.42f; p = 0.66f }
                    RoadKind.WALK, RoadKind.RIDE -> { e = 0.5f; p = 0.64f }
                    RoadKind.BRISK, RoadKind.FAST -> { e = 0.56f; p = 0.62f }
                    RoadKind.CLIMB -> { e = 0.66f; p = 0.6f }
                    RoadKind.DESCENT -> { e = 0.46f; p = 0.64f }
                }
                when (day) {
                    // At night, awake: not darker, a little livelier.
                    DayPart.NIGHT -> { e += 0.04f; p += 0.02f }
                    DayPart.DAWN -> { p += 0.06f }
                    DayPart.DUSK, DayPart.DAY -> Unit
                }
                when (weather) {
                    Weather.ANY, Weather.SUNNY -> Unit
                    Weather.CLOUDY -> { p += 0.04f }
                    // Bad weather asks for care and comfort: calmer, warmer.
                    Weather.RAIN, Weather.FOG, Weather.SNOW -> { e -= 0.1f; p += 0.08f }
                    Weather.STORM -> { e -= 0.12f; p += 0.1f }
                }
            }
        }
        // Long at the wheel in the dark: a touch more life either way (not to doze off).
        if (night && hours > 1.5f && state.kind in setOf(RoadKind.ROAD, RoadKind.MOTORWAY)) e += min(0.12f, 0.05f * (hours - 1.5f) + 0.04f)
        return Tone(e.coerceIn(0.05f, 0.95f), p.coerceIn(0.05f, 0.95f))
    }

    /**
     * The tone on foot or by bike: the pace against the usual one ([travel]'s), climbs and rests, the
     * part of the day and the weather. [RoadCharacter.ACCOMPANY] follows the way (a brisk pace and a
     * climb livelier, a descent lighter); [RoadCharacter.BALANCE] pushes on the climbs and keeps a long
     * outing going.
     */
    fun onTheWay(state: RoadState, day: DayPart, weather: Weather, character: RoadCharacter, travel: Travel): Tone {
        val usual = if (travel == Travel.BIKE) 18f else 5f
        val pace = ((state.speedKmh - usual) / usual).coerceIn(-0.6f, 0.6f)
        val climb = (state.climbMPerKm / 80f).coerceIn(-1f, 1f)
        val hours = state.drivenMs / 3_600_000f
        val resting = state.stoppedShare
        var e = if (travel == Travel.BIKE) 0.56f else 0.44f
        var p = 0.6f
        when (character) {
            RoadCharacter.ACCOMPANY -> {
                e += 0.25f * pace + 0.15f * max(0f, climb) - 0.06f * max(0f, -climb) - 0.15f * resting
                p += 0.06f * max(0f, -climb)
            }
            RoadCharacter.BALANCE -> {
                e += 0.22f * max(0f, climb) - 0.08f * max(0f, -climb) + min(0.15f, 0.06f * hours) - 0.1f * resting
                p += 0.05f
            }
        }
        when (day) {
            DayPart.NIGHT -> { e -= 0.08f; p -= 0.1f }
            DayPart.DAWN -> { p += 0.1f }
            DayPart.DUSK -> { p += 0.05f; e -= 0.03f }
            DayPart.DAY -> Unit
        }
        when (weather) {
            Weather.ANY -> Unit
            Weather.SUNNY -> { e += 0.03f; p += 0.1f }
            Weather.CLOUDY -> { p -= 0.05f }
            Weather.RAIN -> { e -= 0.05f; p -= 0.08f }
            Weather.STORM -> { e += 0.06f; p -= 0.12f }
            Weather.FOG -> { e -= 0.08f; p -= 0.06f }
            Weather.SNOW -> { e -= 0.06f; p += 0.04f }
        }
        return Tone(e.coerceIn(0.05f, 0.95f), p.coerceIn(0.05f, 0.95f))
    }

    /** From [from] toward [to], at most [step] each way (the first track: [to] as it is). */
    fun toward(from: Tone?, to: Tone, step: Float = STEP): Tone {
        if (from == null) return to
        fun go(a: Float, b: Float) = if (abs(b - a) <= step) b else a + step * (if (b > a) 1 else -1)
        return Tone(go(from.energy, to.energy), go(from.positivity, to.positivity))
    }

    /**
     * The [road]'s tone around a [seed]'s (the track a drive started from): the seed is the middle and
     * the road moves it half as much as it would from its usual tone.
     */
    fun around(seed: Tone, road: Tone): Tone = Tone(
        (seed.energy + (road.energy - USUAL.energy) * AROUND).coerceIn(0.02f, 0.98f),
        (seed.positivity + (road.positivity - USUAL.positivity) * AROUND).coerceIn(0.02f, 0.98f),
    )

    /** An ordinary way by day, the middle of the tones above. */
    private val USUAL = Tone(0.53f, 0.61f)
    private const val AROUND = 0.5f

    /** (A tone's distance, for tests and the display.) */
    fun distance(a: Tone, b: Tone): Float = max(abs(a.energy - b.energy), abs(a.positivity - b.positivity))
}
