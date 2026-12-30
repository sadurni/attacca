package com.sadurni.attacca.road

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

/** Several routes followed at once: points in metres east and north of a corner, so the ways are easy to read. */
class RoutesFollowTest {

    private fun lat(n: Double) = 41.0 + n / 111_195.0
    private fun lon(e: Double) = 2.0 + e / (111_195.0 * cos(Math.toRadians(41.0)))

    private fun plan(name: String, vararg p: Triple<Int, Int, Int>, travel: Travel = Travel.FOOT): RoutePlan = RoutePlan.parse(
        "<gpx><rte><name>$name</name>" + p.joinToString("") { (e, n, up) -> "<rtept lat=\"${lat(n.toDouble())}\" lon=\"${lon(e.toDouble())}\"><ele>$up</ele></rtept>" } + "</rte></gpx>",
        travel,
    )!!

    private fun way(name: String, vararg p: Triple<Int, Int, Int>, chosen: Boolean = false, times: Int = 0, travel: Travel = Travel.FOOT) =
        RoutesFollow.Way(name, plan(name, *p, travel = travel), chosen, times)

    /** Goes along [p] (east, north), a position every [step] metres, each a few metres off as a phone's are. */
    private fun RoutesFollow.go(vararg p: Pair<Int, Int>, step: Double = 6.0) {
        var k = 0
        for ((a, b) in p.toList().zipWithNext()) {
            val len = kotlin.math.hypot((b.first - a.first).toDouble(), (b.second - a.second).toDouble())
            var d = 0.0
            while (d <= len) {
                val t = d / len
                val off = listOf(0.0, 5.0, -4.0, 7.0, -6.0)[k++ % 5]
                locate(lat(a.second + (b.second - a.second) * t + off), lon(a.first + (b.first - a.first) * t - off))
                d += step
            }
        }
    }

    // Loops from home (0, 0): all go north 1 km; the hill turns east and climbs, the river goes on
    // north, the park turns west; all come back by the same last stretch.
    private fun walks(chosen: Boolean = false, hillTimes: Int = 0) = RoutesFollow(listOf(
        way("hill", Triple(0, 0, 0), Triple(0, 1000, 0), Triple(1000, 1000, 150), Triple(1000, 0, 0), Triple(0, 0, 0), chosen = chosen, times = hillTimes),
        way("river", Triple(0, 0, 0), Triple(0, 1000, 0), Triple(0, 2000, 0), Triple(1000, 2000, 0), Triple(1000, 0, 0), Triple(0, 0, 0), chosen = chosen),
        way("park", Triple(0, 0, 0), Triple(0, 1000, 0), Triple(-800, 1000, 0), Triple(-800, 0, 0), Triple(0, 0, 0), chosen = chosen),
    ))

    private fun RoutesFollow.names() = possible.map { it.id }.toSet()

    @Test
    fun `where the walks share the way all are possible, and past the fork only the one taken`() {
        val f = walks()
        assertFalse(f.onRoute)
        f.go(0 to 0, 0 to 900)
        assertEquals(setOf("hill", "river", "park"), f.names())
        assertNull(f.sure)
        f.go(0 to 900, 0 to 1000, 200 to 1000)
        assertEquals("hill", f.sure?.id)
        assertTrue(f.ahead(240_000, 4.8f)!!.climbMPerKm > 80f)
    }

    @Test
    fun `before a fork the climb of one of the ways counts by how often it is taken`() {
        val seldom = walks().apply { go(0 to 0, 0 to 950) }.ahead(240_000, 4.8f)!!.climbMPerKm
        val often = walks(hillTimes = 9).apply { go(0 to 0, 0 to 950) }.ahead(240_000, 4.8f)!!.climbMPerKm
        assertTrue("$seldom $often", seldom in 15f..75f && often > seldom * 1.8f)
    }

    @Test
    fun `a way left comes back when its way is taken again`() {
        val f = walks()
        f.go(0 to 0, 0 to 2000)
        assertEquals("river", f.sure?.id)
        f.go(0 to 2000, 1000 to 2000, 1000 to 900)
        // The last stretch is the hill's too.
        f.go(1000 to 900, 1000 to 400)
        assertEquals(setOf("hill", "river"), f.names())
        // Both end as far: how much is left is known.
        val left = f.leftM!!
        assertTrue("$left", left.endInclusive - left.start < 60 && left.start in 1300.0..1500.0)
    }

    @Test
    fun `a loop's start is not taken for its end, and arrives only at the end`() {
        val f = walks(chosen = true)
        f.go(0 to 0, 0 to 60)
        assertFalse(f.arrived)
        assertTrue(f.ways.joinToString { "${it.id} ${it.follow.alongM}/${it.follow.lengthM} ${it.follow.onRoute} ${it.follow.against}" }, f.leftM!!.start > 3000)
        f.go(0 to 60, 0 to 1000, 1000 to 1000, 1000 to 0, 30 to 0)
        assertTrue(f.ways.joinToString { "${it.id} ${it.possible} ${it.follow.alongM}/${it.follow.lengthM} ${it.follow.onRoute} ${it.follow.against} ${it.follow.awayM}" }, f.arrived)
    }

    @Test
    fun `a crossing, or the same way the other way round, is not that route`() {
        val f = RoutesFollow(listOf(way("lane", Triple(-1000, 500, 0), Triple(1000, 500, 0)), way("back", Triple(0, 1000, 0), Triple(0, 0, 0))))
        f.go(0 to 0, 0 to 1000)
        assertFalse(f.names().toString(), f.onRoute)
    }

    @Test
    fun `on none of them the road as it comes, until one is found again`() {
        val f = walks()
        f.go(0 to 0, 0 to 1000, 0 to 1500, -700 to 1500)
        assertFalse(f.onRoute)
        assertNull(f.ahead(240_000, 4.8f))
        // Down to the park's way back.
        f.go(-700 to 1500, -800 to 1500, -800 to 1000, -800 to 600)
        assertEquals("park", f.sure?.id)
    }

    @Test
    fun `a trip keeps to the routes chosen, and takes a kept one only when it leaves them`() {
        val f = RoutesFollow(listOf(
            way("coast", Triple(0, 0, 0), Triple(20_000, 0, 0), Triple(20_000, 20_000, 0), chosen = true, travel = Travel.CAR),
            way("inland", Triple(0, 0, 0), Triple(0, 20_000, 0), Triple(20_000, 20_000, 0), chosen = true, travel = Travel.CAR),
            way("granny", Triple(0, 0, 0), Triple(5_000, 0, 0), Triple(5_000, 12_000, 0), times = 50, travel = Travel.CAR),
        ))
        // Before setting off: the ones chosen.
        assertEquals(setOf("coast", "inland"), f.names())
        assertNull(f.leftToArrivalM)
        f.go(0 to 0, 4_900 to 0, step = 30.0)
        assertEquals("coast", f.sure?.id)
        assertNotNull(f.leftToArrivalM)
        f.go(5_000 to 0, 5_000 to 3_000, step = 30.0)
        assertEquals("granny", f.sure?.id)
        // (A way not chosen ends nothing.)
        f.go(5_000 to 3_000, 5_000 to 12_000, step = 30.0)
        assertFalse(f.arrived)
        assertNull(f.leftToArrivalM)
    }

    @Test
    fun `going out and back over the same way knows which way it goes`() {
        val f = RoutesFollow(listOf(way("pier", Triple(0, 0, 0), Triple(0, 1500, 0), Triple(0, 0, 0), chosen = true)))
        f.go(0 to 0, 0 to 1400)
        assertTrue("${f.leftM}", f.leftM!!.start in 1500.0..1750.0)
        f.go(0 to 1400, 0 to 1500, 0 to 700)
        assertEquals("pier", f.sure?.id)
        assertTrue("${f.leftM}", f.leftM!!.start in 600.0..800.0)
    }
}
