package com.sadurni.attacca.road

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.random.Random

/** Routes told to be the same way or not: points in metres east and north. */
class SameRouteTest {
    private fun lat(n: Double) = 41.0 + n / 111_195.0
    private fun lon(e: Double) = 2.0 + e / (111_195.0 * cos(Math.toRadians(41.0)))

    /** As planned: its corners only. */
    private fun planned(vararg p: Pair<Int, Int>) = RoutePlan.parse(
        "<gpx><rte>" + p.joinToString("") { (e, n) -> "<rtept lat=\"${lat(n.toDouble())}\" lon=\"${lon(e.toDouble())}\"/>" } + "</rte></gpx>")!!

    /** As recorded going along [p] at [mps], a position every few seconds, some metres off. */
    private fun fixes(vararg p: Pair<Int, Int>, seed: Int = 1, mps: Double = 1.3, error: Double = 8.0): List<RoadFix> {
        val r = Random(seed)
        val out = ArrayList<RoadFix>()
        var t = 1_766_000_000_000L
        var de = 0.0
        var dn = 0.0
        for ((a, b) in p.toList().zipWithNext()) {
            val len = hypot((b.first - a.first).toDouble(), (b.second - a.second).toDouble())
            var d = 0.0
            while (d < len) {
                de = de * 0.9 + (r.nextDouble() - 0.5) * error * 0.6
                dn = dn * 0.9 + (r.nextDouble() - 0.5) * error * 0.6
                out.add(RoadFix(t, lat(a.second + (b.second - a.second) * d / len + dn), lon(a.first + (b.first - a.first) * d / len + de), altitudeM = 100.0 + d / 20))
                d += mps * 5
                t += 5000
            }
        }
        return out
    }

    private fun made(vararg p: Pair<Int, Int>, seed: Int = 1, mps: Double = 1.3) = RoutePlan.parse(SameRoute.gpx("w", fixes(*p, seed = seed, mps = mps)))!!

    private val loop = arrayOf(0 to 0, 0 to 1000, 800 to 1000, 800 to 0, 0 to 0)

    @Test
    fun `the same walk recorded on two days, or planned, is the same`() {
        for (s in 2..6) assertTrue(SameRoute.same(made(*loop), made(*loop, seed = s)))
        assertTrue(SameRoute.same(planned(*loop), made(*loop)))
        assertTrue(SameRoute.same(planned(*loop), planned(*loop)))
    }

    @Test
    fun `a recorded one stays before a planned one, and the later recorded before the older`() {
        val old = made(*loop)
        val new = RoutePlan.parse(SameRoute.gpx("w", fixes(*loop).map { it.copy(timeMs = it.timeMs + 86_400_000) }))!!
        assertTrue(SameRoute.isLater(new, old))
        assertFalse(SameRoute.isLater(old, new))
        assertFalse(SameRoute.isLater(planned(*loop), old))
        assertTrue(SameRoute.isLater(old, planned(*loop)))
        assertTrue(SameRoute.isLater(planned(*loop), planned(*loop)))
    }

    @Test
    fun `the other way round is another`() {
        assertFalse(SameRoute.same(made(*loop), made(*loop.reversedArray())))
        assertFalse(SameRoute.same(made(0 to 0, 0 to 2000), made(0 to 2000, 0 to 0)))
        assertFalse(SameRoute.isPart(made(800 to 0, 800 to 1000), made(*loop)))
    }

    @Test
    fun `a variant is another, a small way round is not`() {
        // Another street for 400 m of nearly 4 km, 100 m aside.
        assertFalse(SameRoute.same(made(*loop), made(0 to 0, 0 to 300, -100 to 300, -100 to 700, 0 to 700, 0 to 1000, 800 to 1000, 800 to 0, 0 to 0)))
        // Round some works, 50 m aside for 40 m.
        assertTrue(SameRoute.same(made(*loop), made(0 to 0, 0 to 480, -45 to 480, -45 to 520, 0 to 520, 0 to 1000, 800 to 1000, 800 to 0, 0 to 0)))
        // One that goes on much farther; a little farther, only when all of it must be there.
        assertFalse(SameRoute.same(made(0 to 0, 0 to 1500), made(0 to 0, 0 to 2200)))
        assertFalse(SameRoute.same(made(0 to 0, 0 to 1500), made(0 to 0, 0 to 1750), SameRoute.WHOLE))
    }

    @Test
    fun `with margins, one begun late or ended early is the same, a variant still is not`() {
        val ends = SameRoute.USUAL
        val walk = arrayOf(0 to 0, 0 to 1000, 800 to 1000, 800 to 0)
        val late = made(0 to 300, 0 to 1000, 800 to 1000, 800 to 0, seed = 3)
        val early = made(0 to 0, 0 to 1000, 800 to 1000, 800 to 400, seed = 4)
        for (part in listOf(late, early)) {
            assertFalse(SameRoute.same(made(*walk), part, SameRoute.WHOLE))
            assertTrue(SameRoute.same(made(*walk), part, ends))
            assertTrue(SameRoute.same(part, made(*walk), ends))
        }
        assertFalse(SameRoute.same(made(*walk), made(0 to 0, 0 to 1000, 300 to 1000), ends))
        // Out of home and back by the same street.
        val home = arrayOf(0 to 0, 0 to 600, 700 to 600, 700 to 1300, 0 to 1300, 0 to 0)
        val lateHome = made(0 to 450, 0 to 600, 700 to 600, 700 to 1300, 0 to 1300, 0 to 0, seed = 8)
        assertTrue(SameRoute.same(made(*home), lateHome, ends))
        assertTrue(SameRoute.same(lateHome, made(*home), ends))
        // Another street in the middle, and the other way round.
        assertFalse(SameRoute.same(made(*walk), made(0 to 0, 0 to 300, -100 to 300, -100 to 700, 0 to 700, 0 to 1000, 800 to 1000, 800 to 0), ends))
        assertFalse(SameRoute.same(made(*walk), made(*walk.reversedArray()), ends))
    }

    @Test
    fun `another way at the end is a variant, however short`() {
        // (The last sixth of each goes elsewhere: nothing is missing from either.)
        val one = made(0 to 0, 0 to 2500, 500 to 2500)
        val other = made(0 to 0, 0 to 2500, -500 to 2500, seed = 5)
        assertFalse(SameRoute.same(one, other))
        assertFalse(SameRoute.same(other, one))
    }

    @Test
    fun `the fuller one stays, whichever came later`() {
        val whole = made(0 to 0, 0 to 1500, 1500 to 1500)
        val short = made(0 to 400, 0 to 1500, 1500 to 1500, seed = 6)
        assertTrue(SameRoute.same(whole, short))
        assertFalse(SameRoute.takesPlace(short, whole))
        assertTrue(SameRoute.takesPlace(whole, short))
    }

    @Test
    fun `there and back is itself, and not only there`() {
        val back = arrayOf(0 to 0, 0 to 1200, 0 to 0)
        assertTrue(SameRoute.same(made(*back), made(*back, seed = 9)))
        assertFalse(SameRoute.same(made(*back), made(0 to 0, 0 to 1200)))
    }

    @Test
    fun `stopped half way it is a part of it`() {
        assertTrue(SameRoute.isPart(made(0 to 0, 0 to 1000, 300 to 1000, seed = 4), made(*loop)))
        assertFalse(SameRoute.isPart(made(0 to 0, 0 to 1000, -400 to 1000), made(*loop)))
        assertFalse(SameRoute.same(made(0 to 0, 0 to 1000, 300 to 1000), made(*loop)))
    }

    @Test
    fun `on foot and by car are not the same trip`() {
        val road = arrayOf(0 to 0, 0 to 6000, 5000 to 6000)
        assertTrue(SameRoute.same(made(*road, mps = 20.0), made(*road, seed = 3, mps = 17.0)))
        assertFalse(SameRoute.same(made(*road, mps = 20.0), made(*road)))
    }

    @Test
    fun `short ones and those full of holes are not worth keeping`() {
        assertFalse(SameRoute.worthKeeping(fixes(0 to 0, 0 to 400), Travel.FOOT))
        assertTrue(SameRoute.worthKeeping(fixes(*loop), Travel.FOOT))
        assertTrue(SameRoute.worthKeeping(fixes(*loop), Travel.CAR))
        val f = fixes(*loop)
        assertFalse(SameRoute.worthKeeping(f.filterIndexed { i, _ -> i < f.size / 4 || i > f.size * 2 / 3 }, Travel.FOOT))
        assertFalse(SameRoute.worthKeeping(emptyList(), Travel.FOOT))
    }

    @Test
    fun `what is written is read back`() {
        val f = fixes(*loop)
        val p = RoutePlan.parse(SameRoute.gpx("A & B", f))!!
        assertTrue(p.timed)
        assertEquals(Travel.FOOT, p.travel)
        assertEquals(f.size, p.fixes.size)
        assertEquals(f[50].timeMs, p.fixes[50].timeMs)
        assertEquals(f[50].altitudeM, p.fixes[50].altitudeM, 0.06)
        assertTrue(RoadSense.metres(f[50], p.fixes[50]) < 0.2)
    }

    @Test
    fun `a light copy is the same route, small, and read back as it was`() {
        val full = RoutePlan.parse(SameRoute.gpx("Luz", fixes(*loop, mps = 0.3)))!!
        val light = full.light()
        assertTrue(light.fixes.size < full.fixes.size / 2)
        assertEquals(full.durationMs, light.durationMs)
        // (A point's wander at every step lengthens the full one: light ones are compared.)
        assertTrue(SameRoute.same(RoutePlan.parse(SameRoute.gpx("b", fixes(*loop, seed = 7, mps = 0.3)))!!.light(), light))
        for (p in listOf(light, planned(*loop).light())) {
            val bytes = java.io.ByteArrayOutputStream().also { p.write(java.io.DataOutputStream(it)) }.toByteArray()
            val back = RoutePlan.read(java.io.DataInputStream(bytes.inputStream()))
            assertEquals(p.name, back.name)
            assertEquals(p.travel, back.travel)
            assertEquals(p.timed, back.timed)
            assertEquals(p.fixes.size, back.fixes.size)
            assertEquals(p.durationMs, back.durationMs)
            // A planned one is timed for the way it is gone.
            if (!p.timed) assertTrue(RoutePlan.read(java.io.DataInputStream(bytes.inputStream()), Travel.FOOT).durationMs > p.durationMs * 3)
        }
    }

    @Test
    fun `any usual way of writing a GPX is read`() {
        val p = RoutePlan.parse("""<gpx><metadata><time>2020-01-01T00:00:00Z</time></metadata><trk><name><![CDATA[Sol & luna]]></name>
            <trkptx lat="9" lon="9"/><trkpt lon = '2.5' lat='41.5'><ele> 12.5 </ele><time>2026-02-28T23:59:59.25Z</time></trkpt>
            <trkpt
              lat="41.6" lon="-2.5"><time>2026-03-01T01:00:00+01:00</time></trkpt><trkpt lat="41.7" lon="2.7"><extensions><v>1</v></extensions><time>2026-03-01T00:10:00Z</time></trkpt></trk></gpx>""")!!
        assertEquals("Sol & luna", p.name)
        assertTrue(p.timed)
        assertEquals(listOf(41.5, 41.6, 41.7), p.fixes.map { it.lat })
        assertEquals(listOf(2.5, -2.5, 2.7), p.fixes.map { it.lon })
        assertEquals(12.5, p.fixes[0].altitudeM, 0.0)
        assertEquals(listOf("2026-02-28T23:59:59.250Z", "2026-03-01T00:00:00Z", "2026-03-01T00:10:00Z"), p.fixes.map { java.time.Instant.ofEpochMilli(it.timeMs).toString() })
        assertEquals(java.time.Instant.parse("2024-02-29T10:11:12.123456Z").toEpochMilli(), RoutePlan.isoMillis("2024-02-29T10:11:12.123456Z"))
        assertEquals(0L, RoutePlan.isoMillis("2026-02-30T10:11:12Z"))
        assertEquals("A & B", RoutePlan.parse(SameRoute.gpx("A & B", fixes(*loop)))!!.name)
        assertEquals(2, planned(0 to 0, 0 to 40).fixes.size)
    }

    @Test
    fun `heights from the air, about the satellites' height`() {
        val f = List(100) { RoadFix(it * 1000L, 41.0, 2.0, altitudeM = 500.0 + if (it % 2 == 0) 9 else -9, pressureHpa = 950f - it * 0.05f) }
        val s = SameRoute.steadyHeights(f)
        assertTrue(s.zipWithNext().all { (a, b) -> b.altitudeM > a.altitudeM })
        assertTrue(abs(s.map { it.altitudeM }.average() - 500) < 1)
    }
}
