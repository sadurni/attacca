package com.sadurni.attacca.road

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PendingWayTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun way(n: Int) = List(n) { RoadFix(1_000L * it, 40.0 + it * 1e-4, 1.0, 1.4f, if (it % 2 == 0) Double.NaN else 12.5, Float.NaN) }

    @Test
    fun `a way made comes back whole after the app closed`() {
        val dir = File(temp.root, "routes/pending")
        val p = PendingWay(77L, Travel.FOOT, true, "Usual.gpx", null, "/music/On the road.m3u8", true, way(1500))
        p.write(dir)
        val back = PendingWay.read(PendingWay.all(dir).single())!!
        assertEquals(p.way, back.way)
        assertEquals(listOf("Usual.gpx", null, "/music/On the road.m3u8"), listOf(back.counted, back.goesOn, back.list))
        assertTrue(back.keep && back.byHand)
        assertEquals(Travel.FOOT, back.travel)
    }

    @Test
    fun `the end of a drive takes the place of what was written on the way`() {
        PendingWay(77L, Travel.CAR, true, null, null, null, false, way(10)).write(temp.root)
        PendingWay(77L, Travel.CAR, true, null, null, null, true, way(30)).write(temp.root)
        assertEquals(30, PendingWay.read(PendingWay.all(temp.root).single())!!.way.size)
    }

    @Test
    fun `a file cut short is not a way`() {
        val f = File(temp.root, "5.way").apply { writeBytes(byteArrayOf(0, 0, 0, 1, 9)) }
        assertNull(PendingWay.read(f))
    }
}
