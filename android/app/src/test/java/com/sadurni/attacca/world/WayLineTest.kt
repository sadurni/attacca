package com.sadurni.attacca.world

import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongFacts
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.diorama.World
import com.sadurni.attacca.road.RouteFollow
import com.sadurni.attacca.road.RoutePlan
import com.sadurni.attacca.road.Travel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Attacca World's way going like a real route. */
class WayLineTest {

    private fun route(vararg p: Triple<Int, Int, Int>) = RouteFollow(RoutePlan.parse(
        "<gpx><rte>" + p.joinToString("") { (e, n, up) ->
            "<rtept lat=\"${41.0 + n / 111_195.0}\" lon=\"${2.0 + e / (111_195.0 * cos(Math.toRadians(41.0)))}\"><ele>$up</ele></rtept>"
        } + "</rte></gpx>", Travel.FOOT)!!)

    private val wave = SongWave(FloatArray(480) { 0.5f + 0.4f * sin(it * 0.17f) }, 240_000L, 0L, 240_000L)
    private val look = Looks.inWorld(Looks.of(SongFacts(mood = Mood.CALM, energy = 0.5f, positivity = 0.6f, voice = 0.4f, seed = 7)), World.MEADOW)

    private fun land(before: WorldLand.Before? = null, line: ((WorldLand) -> WayLine?)? = null) =
        WorldLand(wave, look, 1234, false, before, lineOf = line)

    // North 120 m, then right (east) 120 m, then left (north) up a hill. At 1.2 m/s a row is 0.3 m.
    private val walk = route(Triple(0, 0, 100), Triple(0, 120, 100), Triple(120, 120, 100), Triple(120, 320, 140))
    private fun road(m: Double = 0.0, r: RouteFollow = walk, mps: Double = 1.2) = RoadAhead("walk", r, m, mps, 0L)

    @Test
    fun `the way turns to the route's side at its moment`() {
        val l = land { WayLine.make(it, road(), 0f, 0L) }
        // The corners are at rows 400 and 800; to the right is towards -x.
        assertTrue(abs(l.headingAt(300f)) < 0.12f)
        assertTrue("right ${l.headingAt(415f)}", l.headingAt(415f) < -0.25f)
        assertTrue("left ${l.headingAt(815f)}", l.headingAt(815f) > 0.25f)
        assertTrue(l.centerAt(440f) < l.centerAt(380f) - 6f)
    }

    @Test
    fun `it stays on the land and no turn is sharper than the figures can take`() {
        // A block gone round again and again, on foot and by car.
        val p = (0..40).map { k -> listOf(Triple(0, 0, 0), Triple(0, 90, 5), Triple(90, 90, 9), Triple(90, 0, 5))[k % 4] }.toTypedArray()
        for (mps in listOf(1.2, 8.0, 30.0)) {
            val l = land { WayLine.make(it, road(r = route(*p), mps = mps), 0f, 0L) }
            for (z in -60..1000) {
                assertTrue(abs(l.centerAt(z.toFloat())) < WayLine.REACH + 1.2f)
                assertTrue(abs(l.centerAt(z + 1f) - l.centerAt(z.toFloat())) < 1f)
                assertTrue(l.line!!.rise(z.toFloat()) in 0f..WayLine.RISE)
            }
        }
    }

    @Test
    fun `the route's climb goes under the music's hills`() {
        val own = land()
        val l = land { WayLine.make(it, road(), 0f, 0L) }
        for (z in 0..950 step 7) {
            // (A bridge is level.)
            if (own.places.any { it.kind == PlaceKind.BRIDGE && z > it.z0 - 8f && z < it.z1 + 8f }) continue
            assertEquals(own.pathAt(z.toFloat()) + l.line!!.rise(z.toFloat()), l.pathAt(z.toFloat()), 0.001f)
        }
        assertTrue(l.line!!.rise(950f) > l.line!!.rise(700f) + 1f)
    }

    @Test
    fun `made again, what is in sight stays as it was`() {
        val was = land { WayLine.make(it, road(), 0f, 0L) }
        // Stood still for a while at row 200: the route is behind what was thought.
        val late = road(m = 10.0)
        assertTrue(was.line!!.offBy(late, 390f, 200f, 0L) > 100f)
        val now = land { WayLine.make(it, late, 200f, 0L, was, 390f) }
        for (z in 0..390) {
            assertEquals(was.centerAt(z.toFloat()), now.centerAt(z.toFloat()), 0.001f)
            assertEquals(was.pathAt(z.toFloat()), now.pathAt(z.toFloat()), 0.001f)
        }
        for (z in 390..900) assertTrue(abs(now.centerAt(z + 1f) - now.centerAt(z.toFloat())) < 1.2f)
        // The corner, 110 m on from row 200, comes at row 567.
        assertTrue("${now.headingAt(585f)}", now.headingAt(585f) < -0.25f)
        assertEquals(0f, now.line!!.offBy(late, 600f, 200f, 0L), 0.01f)
    }

    @Test
    fun `off the route it goes back to its own way, and switched on it leaves it`() {
        val own = land()
        assertNull(land { WayLine.make(it, null, 0f, 0L) }.line)
        val on = land { WayLine.make(it, road(), 100f, 0L, own, 290f) }
        for (z in 0..290) assertEquals(own.centerAt(z.toFloat()), on.centerAt(z.toFloat()), 0.001f)
        val off = land { WayLine.make(it, null, 400f, 0L, on, 590f) }
        assertNull(off.line!!.id)
        assertEquals(on.centerAt(500f), off.centerAt(500f), 0.001f)
        for (z in 660..900) {
            assertEquals(own.centerAt(z.toFloat()), off.centerAt(z.toFloat()), 0.001f)
            assertEquals(own.pathAt(z.toFloat()), off.pathAt(z.toFloat()), 0.001f)
        }
    }

    @Test
    fun `the next song goes on from where the way was`() {
        val was = land { WayLine.make(it, road(), 0f, 0L) }
        val next = land(WorldLand.Before(was, 955f)) { WayLine.make(it, road(m = 286.0), 0f, 0L) }
        for (z in 0..40) assertEquals(was.centerAt(955f + z), next.centerAt(z.toFloat()), 0.01f)
        for (z in 0..700) assertTrue(abs(next.centerAt(z + 1f) - next.centerAt(z.toFloat())) < 1.2f)
    }

    @Test
    fun `a file without heights leaves the hills to the music`() {
        val flat = RouteFollow(RoutePlan.parse("<gpx><rte><rtept lat=\"41.0\" lon=\"2.0\"/><rtept lat=\"41.005\" lon=\"2.0\"/></rte></gpx>", Travel.FOOT)!!)
        val l = land { WayLine.make(it, road(r = flat), 0f, 0L) }
        for (z in 0..900 step 50) assertEquals(0f, l.line!!.rise(z.toFloat()), 0f)
    }
}
