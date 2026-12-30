package com.sadurni.attacca.road

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadMapTest {
    private val plan = RoutePlan.parse(
        buildString {
            append("<gpx><trk><trkseg>")
            for (i in 0..1000) append("<trkpt lat=\"${10 + i * 0.0001}\" lon=\"20\"><time>${java.time.Instant.ofEpochSecond(1_700_000_000L + i * 10)}</time></trkpt>")
            append("</trkseg></trk></gpx>")
        },
    )!!

    @Test
    fun `by its clock, the way made ends where the rest begins`() {
        val m = RoadMap.at(plan, 2_505_000L)
        assertEquals(10.02505, m.made.last().lat, 1e-6)
        assertEquals(m.made.last().lat, m.ahead.single().first().lat, 0.0)
        assertEquals(10.1, m.ahead.single().last().lat, 1e-6)
        assertTrue(m.made.zipWithNext().all { (a, b) -> b.lat >= a.lat })
        assertTrue(m.ahead.single().zipWithNext().all { (a, b) -> b.lat >= a.lat })
    }

    @Test
    fun `at the start and past the end`() {
        assertEquals(10.0, RoadMap.at(plan, 0).made.last().lat, 1e-9)
        assertEquals(10.1, RoadMap.at(plan, 99_000_000L).made.last().lat, 1e-9)
        assertTrue(RoadMap.at(plan, 0).drawable)
    }

    @Test
    fun `the clock goes along the whole route at its pace`() {
        val c = RouteClock(plan)
        val length = RouteFollow(plan).lengthM
        assertEquals(0.0, c.alongM(0), 1e-6)
        assertEquals(length / 2, c.alongM(5_000_000L), length * 0.001)
        assertEquals(length, c.alongM(99_000_000L), 1e-6)
        assertEquals(length / 10_000, c.ahead(2_000_000L, 0L).mps, 0.01)
    }

    @Test
    fun `close, only what crosses the square about here, with every point`() {
        val m = RoadMap.at(plan, 5_000_000L).close!!
        assertEquals(10.05, m.here.lat, 1e-9)
        for (l in m.made + m.ahead) assertTrue(l.all { kotlin.math.abs(it.lat - 10.05) * 111_320 <= m.acrossM / 2 + 12 })
        assertTrue(m.made.single().size > 15)
        // There and back: two pieces.
        val there = plan.fixes.subList(0, 400)
        assertEquals(2, RoadMap.near(there + there.reversed(), plan.fixes[100], 100.0).size)
    }

    @Test
    fun `thinned, the ends stay`() {
        val t = RoadMap.thin(plan.fixes, 50)
        assertEquals(50, t.size)
        assertEquals(plan.fixes.first(), t.first())
        assertEquals(plan.fixes.last(), t.last())
    }
}
