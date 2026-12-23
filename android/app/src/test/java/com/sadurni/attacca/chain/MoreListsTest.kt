package com.sadurni.attacca.chain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The other kinds of list: bridge, energy curves, sampler, contrast, for a set time, closest albums. */
class MoreListsTest {

    private val random = Random(5)

    /** Tracks along one line of energy (0 calm … 1 lively), each a few minutes long. */
    private fun features(level: Float): TrackFeatures {
        fun j(scale: Float) = (random.nextFloat() - 0.5f) * scale
        return TrackFeatures(
            -24f + 14f * level + j(1f), 9f - 5f * level + j(0.5f), 9.5f + 2f * level, -6f - 6f * level, 0.1f + 0.3f * level,
            0.8f + 2.2f * level + j(0.2f), 75f + 65f * level + j(4f), 0.3f + 0.3f * level, -0.3f + 0.6f * level, 0.65f, 0.1f + 0.2f * level,
        )
    }

    private fun edges() = TrackEdges(
        EdgeDescriptor(FloatArray(12) { if (it == 0) 1f else 0f }, FloatArray(16) { 1f }, -12f, 1f),
        EdgeDescriptor(FloatArray(12) { if (it == 0) 1f else 0f }, FloatArray(16) { 1f }, -12f, 1f),
    )

    private val collection = List(200) { i ->
        Candidate("t$i", "artist${i % 9}", "", 1990, features(i / 199f), edges(), durationMs = 180_000L + (i % 5) * 30_000L)
    }
    private val g = ListGenerator(collection)

    @Test
    fun bridgeGoesFromOneEndToTheOther() {
        val list = g.bridge(0, 199, ChainFilters(), 20, 2)!!
        assertEquals(20, list.size)
        assertEquals("t0", list.first())
        assertEquals("t199", list.last())
        assertEquals(list.size, list.toSet().size)
        // Each step further from the first end.
        val energy = list.map { g.classification.energy[g.indexOf(it)] }
        assertTrue(energy.first() < energy[10] && energy[10] < energy.last())
    }

    @Test
    fun energyCurvesFollowTheirShape() {
        val up = g.energyCurve(ListGenerator.EnergyShape.WARM_UP, null, ChainFilters(), 30, 2, Random(1))!!
        val e = up.map { g.classification.energy[g.indexOf(it)] }
        assertEquals(30, up.size)
        assertEquals(up.size, up.toSet().size)
        assertTrue(e.take(5).average() < 0.35 && e.takeLast(5).average() > 0.65)
        val peak = g.energyCurve(ListGenerator.EnergyShape.RISE_AND_FALL, null, ChainFilters(), 30, 2, Random(2))!!
        val p = peak.map { g.classification.energy[g.indexOf(it)] }
        assertTrue(p.subList(17, 22).average() > p.take(4).average() && p.subList(17, 22).average() > p.takeLast(4).average())
        // No artist twice within the spacing.
        val artists = peak.map { collection[g.indexOf(it)].artist }
        for (i in 2 until artists.size) assertTrue(artists[i] != artists[i - 1] && artists[i] != artists[i - 2])
    }

    @Test
    fun samplerTakesEveryFamily() {
        val list = g.sampler(ChainFilters(), 40, 2)!!
        val families = list.map { g.familyOf(g.indexOf(it)) }.toSet()
        assertEquals(g.classification.families.toSet(), families)
    }

    @Test
    fun contrastTakesTheFarthest() {
        val list = g.contrast(0, ChainFilters(), 20, 2)!!
        assertEquals(20, list.size)
        assertTrue(list.map { g.classification.energy[g.indexOf(it)] }.average() > 0.7)
    }

    @Test
    fun forTimeLastsAboutTheTimeAsked() {
        val list = g.forTime(100, ChainFilters(), 60, 2)!!
        val total = list.sumOf { collection[g.indexOf(it)].durationMs }
        assertTrue("total $total", total in 59 * 60_000L..61 * 60_000L)
        assertEquals("t100", list.first())
    }

    @Test
    fun aListOfTracksAndALengthKeepsBoth() {
        // 15 tracks of about 4 minutes would last an hour: asked longer and shorter.
        for (minutes in listOf(70, 66, 52)) {
            val pool = g.fromSeed(100, ChainFilters(), false, false, g.poolFor(15), 2)!!
            val list = g.fitLength(pool, 15, minutes)
            val total = list.sumOf { collection[g.indexOf(it)].durationMs }
            assertEquals(15, list.size)
            assertTrue("$minutes min: total $total", total in minutes * 60_000L - 90_000L..minutes * 60_000L + 90_000L)
            assertEquals("t100", list.first())
            // In the order of the longer list.
            assertEquals(list, pool.filter { it in list })
        }
        // Impossible (15 tracks of at most 5 minutes in 2 hours): as close as they can.
        val pool = g.fromSeed(100, ChainFilters(), false, false, g.poolFor(15), 2)!!
        val longest = g.fitLength(pool, 15, 120).sumOf { collection[g.indexOf(it)].durationMs }
        assertTrue("longest $longest", longest >= 70 * 60_000L)
    }

    @Test
    fun drawnCurveIsFollowed() {
        // Down, then up: a valley in the middle.
        val valley: (Float) -> Float = { p -> if (p < 0.5f) 0.9f - 1.6f * p else 0.1f + 1.6f * (p - 0.5f) }
        val list = g.energyCurve(valley, null, ChainFilters(), 30, 2, Random(3))!!
        val e = list.map { g.classification.energy[g.indexOf(it)] }
        assertEquals(30, list.size)
        assertTrue(e.subList(13, 17).average() < e.take(4).average() && e.subList(13, 17).average() < e.takeLast(4).average())
    }

    @Test
    fun tripStopsAtEveryStopInOrder() {
        val stops = listOf(0, 120, 40, 199)
        val list = g.trip(stops, ChainFilters(), 30, 2)!!
        assertEquals(list.size, list.toSet().size)
        assertEquals("t0", list.first())
        assertEquals("t199", list.last())
        val at = stops.map { list.indexOf("t$it") }
        assertTrue("stops at $at", at.all { it >= 0 } && at == at.sorted())
        assertTrue("size ${list.size}", list.size in 26..30)
    }

    @Test
    fun forTwoTakesEachSideInTurn() {
        // One likes the calm half, the other the lively half; ten in the middle both take.
        val a: (Int) -> Boolean = { it < 105 }
        val b: (Int) -> Boolean = { it >= 95 }
        val list = g.forTwo(a, b, ChainFilters(), 30, 2, Random(4))!!
        val idx = list.map(g::indexOf)
        assertEquals(30, list.size)
        assertEquals(list.size, list.toSet().size)
        val onlyA = idx.count { a(it) && !b(it) }
        val onlyB = idx.count { b(it) && !a(it) }
        assertTrue("a $onlyA b $onlyB", onlyA >= 8 && onlyB >= 8)
    }

    @Test
    fun variantKeepsTheWayWithOtherTracks() {
        val original = g.energyCurve(ListGenerator.EnergyShape.WARM_UP, null, ChainFilters(), 20, 2, Random(6))!!
        val variant = g.variant(original, ChainFilters(), 2)!!
        assertEquals(original.size, variant.size)
        assertTrue(variant.none { it in original })
        val eo = original.map { g.classification.energy[g.indexOf(it)] }
        val ev = variant.map { g.classification.energy[g.indexOf(it)] }
        assertTrue(ev.take(5).average() < 0.4 && ev.takeLast(5).average() > 0.6)
        for (i in eo.indices) assertTrue("$i ${eo[i]} ${ev[i]}", kotlin.math.abs(eo[i] - ev[i]) < 0.25f)
    }

    @Test
    fun sleepListFillsItsMinutes() {
        val down: (Float) -> Float = { p -> 0.6f - 0.5f * p }
        val list = g.energyCurve(down, null, ChainFilters(), g.tracksFor(45), 2, Random(7))?.let { g.takeFor(it, 45) }!!
        val total = list.sumOf { collection[g.indexOf(it)].durationMs }
        assertTrue("total $total", total in 44 * 60_000L..50 * 60_000L)
    }

    @Test
    fun closestGroupsComeFirst() {
        val groups = listOf((150 until 160).toList(), (10 until 20).toList(), (90 until 100).toList())
        assertEquals(listOf(1, 2, 0), g.closestGroups(listOf(5, 6), groups))
    }

    @Test
    fun roadPicksTheTone() {
        // Calm, then lively (tones as two tracks of the collection have them): the next track follows the tone asked.
        val k = g.classification
        val calm = g.nextTone(null, emptyList(), k.energy[10], k.positivity[10], 0.7f, ChainFilters(), 2)!!
        val lively = g.nextTone(calm, listOf(calm), k.energy[190], k.positivity[190], 0.7f, ChainFilters(), 2)!!
        assertTrue(k.energy[g.indexOf(calm)] < 0.3f)
        assertTrue(k.energy[g.indexOf(lively)] > 0.7f)
        assertTrue(lively != calm)
    }

    @Test
    fun roadFromATrackKeepsToItsLike() {
        val k = g.classification
        val seed = 40
        fun drive(energy: Float, positivity: Float, songs: Int): List<Int> {
            val list = arrayListOf("t$seed")
            repeat(songs) {
                val next = g.nextTone(list.last(), list, energy, positivity, 0.7f, ChainFilters(excluded = list.toSet()), 2, seed = seed)!!
                list.add(next)
            }
            assertEquals(list.size, list.toSet().size)
            return list.drop(1).map(g::indexOf)
        }
        // A motorway asks for lively music: the drive stays by its calm track, a little livelier.
        val lively = drive(0.9f, 0.9f, 6)
        val calm = drive(0.1f, 0.1f, 6)
        val e = { l: List<Int> -> l.map { k.energy[it] }.average() }
        assertTrue("${e(lively)} ${e(calm)}", e(lively) < 0.5 && e(calm) < e(lively))
        for (i in lively + calm) assertEquals(k.moods[seed], k.moods[i])
        // It never runs dry while songs are left: it opens up as those like it are used.
        val long = drive(0.5f, 0.5f, 199)
        assertEquals(199, long.size)
        fun away(l: List<Int>) = l.map { kotlin.math.abs(it - seed) }.average()
        assertTrue(away(long.take(20)) < away(long.takeLast(20)))
    }

    @Test
    fun routeFillsItsTimeFollowingTheTones() {
        // An hour: calm for the first half, lively for the second.
        val list = g.followTimeline({ ms -> (if (ms < 1_800_000L) g.classification.energy[20] to g.classification.positivity[20] else g.classification.energy[180] to g.classification.positivity[180]) }, 3_600_000L, 0.7f, ChainFilters(), 2)!!
        val total = list.sumOf { collection[g.indexOf(it)].durationMs }
        assertTrue("total $total", total in 3_600_000L..3_900_000L)
        val e = list.map { g.classification.energy[g.indexOf(it)] }
        assertTrue(e.take(4).average() < 0.4 && e.takeLast(4).average() > 0.6)
        assertEquals(list.size, list.toSet().size)
    }

    /** Albums of 8 tracks in the collection's order (calm albums first), each by one of 9 artists in turn. */
    private val albums = g.albumsOf((0 until 200 step 8).map { s -> (s until minOf(200, s + 8)).toList() }) { t -> "band${(t.first() / 8) % 9}" }

    @Test
    fun albumsFollowTheirTones() {
        val k = g.classification
        val calm = albums.minBy { it.energy }
        val lively = albums.maxBy { it.energy }
        val made = g.albumsByTones(albums, listOf(calm.energy, lively.energy), listOf(calm.positivity, lively.positivity), 0.7f, 2)
        assertEquals(2, made.size)
        // Whole albums, in their order.
        assertEquals(calm.tracks.map { collection[it].id }, made[0])
        assertTrue(made[1].map { k.energy[g.indexOf(it)] }.average() > 0.7)
    }

    @Test
    fun albumsKeepArtistsApartAndFillATime() {
        val timeline = g.albumsTimeline(albums, { ms -> (if (ms < 3 * 3_600_000L) 0.2f else 0.8f) to 0.5f }, 6 * 3_600_000L, 0.7f, 3, positivityWeight = 0f)
        val total = timeline.flatten().sumOf { collection[g.indexOf(it)].durationMs }
        assertTrue("total $total", total in 5 * 3_600_000L..7 * 3_600_000L)
        val artists = timeline.map { a -> "band${(g.indexOf(a.first()) / 8) % 9}" }
        for (i in artists.indices) for (j in maxOf(0, i - 3) until i) assertTrue("$artists", artists[i] != artists[j])
        assertEquals(timeline.size, timeline.toSet().size)
    }
}
