package com.sadurni.attacca.road

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class RoadSenseTest {
    /** A drive of [seconds] at 1 fix a second: speed (km/h) and turn (degrees a second) as [at] says for each second; climb m/s. */
    private fun drive(sense: RoadSense, seconds: Int, startMs: Long = 0L, at: (Int) -> Pair<Double, Double>, climb: Double = 0.0, from: DoubleArray = doubleArrayOf(41.0, 2.0, 0.0, 100.0)): DoubleArray {
        var lat = from[0]
        var lon = from[1]
        var heading = from[2]
        var alt = from[3]
        for (s in 0 until seconds) {
            val (kmh, turn) = at(s)
            heading += turn
            val m = kmh / 3.6
            lat += m * cos(heading * PI / 180) / 111_320.0
            lon += m * sin(heading * PI / 180) / (111_320.0 * cos(lat * PI / 180))
            alt += climb
            sense.add(RoadFix(startMs + s * 1000L, lat, lon, speedMps = m.toFloat(), altitudeM = alt))
        }
        return doubleArrayOf(lat, lon, heading, alt)
    }

    @Test
    fun motorway() {
        val s = RoadSense()
        drive(s, 400, at = { 120.0 to 0.0 })
        assertEquals(RoadKind.MOTORWAY, s.state().kind)
        assertTrue(s.state().distanceKm in 12f..14f)
    }

    @Test
    fun aReceiverThatSaysZeroWhileMoving() {
        // Some receivers (the emulator's among them) give a speed of 0 with every fix.
        val s = RoadSense()
        var lat = 41.0
        for (t in 0 until 400) {
            lat += 33.3 / 111_320.0
            s.add(RoadFix(t * 1000L, lat, 2.0, speedMps = 0f))
        }
        assertEquals(RoadKind.MOTORWAY, s.state().kind)
    }

    @Test
    fun openRoad() {
        val s = RoadSense()
        drive(s, 400, at = { 75.0 to (if (it % 40 < 4) 2.0 else 0.0) })
        assertEquals(RoadKind.ROAD, s.state().kind)
    }

    @Test
    fun winding() {
        val s = RoadSense()
        // Bends one way then the other, at 50 km/h.
        drive(s, 400, at = { 50.0 to (if ((it / 12) % 2 == 0) 6.0 else -6.0) })
        assertEquals(RoadKind.WINDING, s.state().kind)
    }

    @Test
    fun mountainPass() {
        val s = RoadSense()
        drive(s, 400, at = { 45.0 to (if ((it / 12) % 2 == 0) 6.0 else -6.0) }, climb = 0.8)
        assertEquals(RoadKind.MOUNTAIN, s.state().kind)
        assertTrue(s.state().climbMPerKm > 35f)
    }

    @Test
    fun town() {
        val s = RoadSense()
        // 40 s at 40 km/h, 20 s at a light, turning at corners.
        drive(s, 480, at = { t -> if (t % 60 < 40) 40.0 to (if (t % 60 == 39) 90.0 else 0.0) else 0.0 to 0.0 })
        assertEquals(RoadKind.TOWN, s.state().kind)
    }

    @Test
    fun jam() {
        val s = RoadSense()
        drive(s, 420, at = { t -> if (t % 30 < 6) 10.0 to 0.0 else 0.0 to 0.0 })
        assertEquals(RoadKind.JAM, s.state().kind)
    }

    @Test
    fun aLightDoesNotMakeAMotorwayATown() {
        val s = RoadSense()
        val end = drive(s, 400, at = { 120.0 to 0.0 })
        // A short slow-down (roadworks): still the motorway.
        val end2 = drive(s, 25, 400_000L, at = { 40.0 to 0.0 }, from = end)
        assertEquals(RoadKind.MOTORWAY, s.state().kind)
        drive(s, 60, 425_000L, at = { 120.0 to 0.0 }, from = end2)
        assertEquals(RoadKind.MOTORWAY, s.state().kind)
    }

    @Test
    fun stopped() {
        val s = RoadSense()
        val end = drive(s, 300, at = { 90.0 to 0.0 })
        drive(s, 60, 300_000L, at = { 0.0 to 0.0 }, from = end)
        assertEquals(RoadKind.STOPPED, s.state().kind)
    }

    @Test
    fun sunHeights() {
        // Barcelona, 21 June 2026 at 13:10 UTC (solar noon about 11:50 UTC): high; at midnight UTC, below.
        val noon = java.time.Instant.parse("2026-06-21T11:50:00Z").toEpochMilli()
        val h = Sun.elevation(41.39, 2.17, noon)
        assertTrue("noon $h", h in 70.0..73.5)
        val night = java.time.Instant.parse("2026-06-21T23:30:00Z").toEpochMilli()
        assertEquals(DayPart.NIGHT, Sun.dayPart(41.39, 2.17, night))
        val sunrise = java.time.Instant.parse("2026-06-21T04:30:00Z").toEpochMilli()
        assertEquals(DayPart.DAWN, Sun.dayPart(41.39, 2.17, sunrise))
        val sunset = java.time.Instant.parse("2026-06-21T19:30:00Z").toEpochMilli()
        assertEquals(DayPart.DUSK, Sun.dayPart(41.39, 2.17, sunset))
    }

    @Test
    fun characters() {
        val jam = RoadState(RoadKind.JAM, 8f, 0.7f, 0f, 0f, 3f, 600_000)
        val calmer = RoadMood.target(jam, DayPart.DAY, Weather.ANY, RoadCharacter.BALANCE)
        val along = RoadMood.target(jam, DayPart.DAY, Weather.ANY, RoadCharacter.ACCOMPANY)
        assertTrue(calmer.positivity > along.positivity)
        val night = RoadState(RoadKind.MOTORWAY, 120f, 0f, 10f, 0f, 300f, 3 * 3_600_000L)
        val early = night.copy(drivenMs = 600_000)
        assertTrue(RoadMood.target(night, DayPart.NIGHT, Weather.ANY, RoadCharacter.BALANCE).energy > RoadMood.target(early, DayPart.NIGHT, Weather.ANY, RoadCharacter.BALANCE).energy)
        val sunny = RoadMood.target(early, DayPart.DAY, Weather.SUNNY, RoadCharacter.ACCOMPANY)
        val rain = RoadMood.target(early, DayPart.DAY, Weather.RAIN, RoadCharacter.ACCOMPANY)
        assertTrue(sunny.positivity > rain.positivity && sunny.energy > rain.energy)
        // One step at a time.
        val stepped = RoadMood.toward(Tone(0.2f, 0.2f), Tone(0.9f, 0.9f))
        assertEquals(0.2f + RoadMood.STEP, stepped.energy, 1e-5f)
    }

    @Test
    fun walkingAndCycling() {
        // A planned 5 km walk: about an hour (a 100 m climb adds ten minutes).
        val walk = "<gpx><rte><rtept lat=\"41.0\" lon=\"2.0\"><ele>0</ele></rtept><rtept lat=\"41.045\" lon=\"2.0\"><ele>100</ele></rtept></rte></gpx>"
        val foot = RoutePlan.parse(walk, Travel.FOOT)!!
        assertTrue("${foot.durationMs}", foot.durationMs in 68 * 60_000L..74 * 60_000L)
        val bike = RoutePlan.parse(walk, Travel.BIKE)!!
        assertTrue("${bike.durationMs}", bike.durationMs in 17 * 60_000L..22 * 60_000L)
        // A recorded walk is known by its pace, and is not read as standing still.
        val timed = buildString {
            append("<gpx><trk><trkseg>")
            for (i in 0 until 900) append("<trkpt lat=\"${41.0 + i * 1.35 / 111_320.0}\" lon=\"2.0\"><time>${java.time.Instant.ofEpochMilli(1_780_000_000_000L + i * 1000L)}</time></trkpt>")
            append("</trkseg></trk></gpx>")
        }
        val plan = RoutePlan.parse(timed)!!
        assertEquals(Travel.FOOT, plan.travel)
        val tones = plan.tones(1_780_000_000_000L, Weather.ANY, RoadCharacter.ACCOMPANY)
        assertTrue(tones.last().first.energy > 0.3f)
        // Climbing on foot is livelier than coming down.
        val up = RoadMood.onTheWay(RoadState(RoadKind.TOWN, 4.5f, 0f, 0f, 60f, 3f, 3_600_000), DayPart.DAY, Weather.ANY, RoadCharacter.ACCOMPANY, Travel.FOOT)
        val down = RoadMood.onTheWay(RoadState(RoadKind.TOWN, 4.5f, 0f, 0f, -60f, 3f, 3_600_000), DayPart.DAY, Weather.ANY, RoadCharacter.ACCOMPANY, Travel.FOOT)
        assertTrue(up.energy > down.energy)
    }

    @Test
    fun onFootAndByBikeTheirOwnKinds() {
        // On foot: a walk, a stroll, a climb; never a jam or a town.
        val walk = RoadSense(stillMps = 0.4, travel = Travel.FOOT)
        drive(walk, 400, at = { 5.0 to 0.0 })
        assertEquals(RoadKind.WALK, walk.state().kind)
        val stroll = RoadSense(stillMps = 0.4, travel = Travel.FOOT)
        drive(stroll, 400, at = { (if (it % 60 < 25) 0.0 else 3.0) to 0.0 })
        assertEquals(RoadKind.STROLL, stroll.state().kind)
        val up = RoadSense(stillMps = 0.4, travel = Travel.FOOT)
        drive(up, 400, at = { 4.0 to 0.0 }, climb = 0.1)
        assertEquals(RoadKind.CLIMB, up.state().kind)
        // By bike: fast on the flat, going down.
        val fast = RoadSense(stillMps = 1.0, travel = Travel.BIKE)
        drive(fast, 400, at = { 30.0 to 0.0 })
        assertEquals(RoadKind.FAST, fast.state().kind)
        val down = RoadSense(stillMps = 1.0, travel = Travel.BIKE)
        drive(down, 400, at = { 25.0 to 0.0 }, climb = -0.5)
        assertEquals(RoadKind.DESCENT, down.state().kind)
    }

    @Test
    fun followingARoute() {
        // 5 km north on foot, climbing 100 m over its second half.
        val gpx = "<gpx><rte><name>Faro</name><rtept lat=\"41.0\" lon=\"2.0\"><ele>0</ele></rtept><rtept lat=\"41.0225\" lon=\"2.0\"><ele>0</ele></rtept><rtept lat=\"41.045\" lon=\"2.0\"><ele>100</ele></rtept></rte></gpx>"
        val f = RouteFollow(RoutePlan.parse(gpx, Travel.FOOT)!!)
        assertTrue(f.lengthM in 4900.0..5100.0)
        // Before any position: the whole of it left; the start flat.
        assertTrue(f.ahead(240_000, 4.8f).climbMPerKm < 5f)
        // 1 km along, a little off the line: found.
        assertTrue(f.locate(41.009, 2.0003))
        assertTrue("${f.leftM}", f.leftM in 3900.0..4100.0)
        // Far away: off the route.
        assertTrue(!f.locate(41.2, 2.3))
        // Back, in the climb: the stretch ahead climbs; slower, a shorter stretch.
        assertTrue(f.locate(41.03, 2.0))
        assertTrue(f.ahead(240_000, 4.8f).climbMPerKm > 30f)
        assertTrue(!f.arrived)
        // Near the end: the stretch reaches it, and then arrived.
        assertTrue(f.locate(41.0442, 2.0))
        assertTrue(f.ahead(240_000, 4.8f).toTheEnd)
        assertTrue(f.locate(41.0449, 2.0))
        assertTrue(f.arrived)
    }

    @Test
    fun gpx() {
        val timed = buildString {
            append("<?xml version=\"1.0\"?><gpx><trk><name>Coast</name><trkseg>")
            for (i in 0 until 600) {
                val t = java.time.Instant.ofEpochMilli(1_780_000_000_000L + i * 1000L)
                append("<trkpt lat=\"${41.0 + i * 0.0003}\" lon=\"2.0\"><ele>${10 + i * 0.01}</ele><time>$t</time></trkpt>")
            }
            append("</trkseg></trk></gpx>")
        }
        val plan = RoutePlan.parse(timed)!!
        assertTrue(plan.timed)
        assertEquals("Coast", plan.name)
        assertEquals(599_000L, plan.durationMs)
        val kinds = plan.tones(1_780_000_000_000L, Weather.ANY, RoadCharacter.ACCOMPANY).map { it.second }
        assertEquals(RoadKind.MOTORWAY, kinds.last())
        // A planned route (no times): timed from its bends.
        val planned = "<gpx><rte><rtept lat=\"41.0\" lon=\"2.0\"/><rtept lat=\"41.2\" lon=\"2.0\"/><rtept lat=\"41.4\" lon=\"2.0\"/></rte></gpx>"
        val p2 = RoutePlan.parse(planned)!!
        assertTrue(!p2.timed)
        // About 44 km straight at 115 km/h: some 23 minutes.
        assertTrue("${p2.durationMs}", p2.durationMs in 20 * 60_000L..26 * 60_000L)
    }
}
