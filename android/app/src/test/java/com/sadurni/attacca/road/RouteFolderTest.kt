package com.sadurni.attacca.road

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RouteFolderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun route(file: String, name: String, times: Int = 1) = SavedRoutes.Route(file, name, 3f, 40, Travel.FOOT, true, times, listOf("/a.m3u8"), dateMs = 5L, trips = listOf(5L))

    private fun folder(name: String, vararg routes: Pair<SavedRoutes.Route, String>): File = temp.newFolder(name).also { dir ->
        for ((r, text) in routes) File(dir, r.file).writeText(text)
        RouteFolder.write(dir, routes.map { it.first })
    }

    @Test
    fun `routes go to the folder named as they are, and are still found by their old names`() {
        val code = "0123456789abcdef01234567.gpx"
        val from = folder("in", route(code, "To work: by the river") to "one", route("made-12.gpx", "On foot", 4) to "two")
        val to = File(temp.root, "Attacca/Routes")
        assertTrue(RouteFolder.move(from, to))
        val now = RouteFolder.read(to)
        assertEquals(listOf("On foot.gpx", "To work_ by the river.gpx"), now.map { it.file })
        assertTrue(now[1].isOneOf(listOf(code)))
        assertEquals(4, now[0].times)
        assertEquals("one", File(to, now[1].file).readText())
        assertTrue(from.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `other files in the folder are left alone and routes already there count once`() {
        val from = folder("in", route("A.gpx", "A", 3) to "same", route("B.gpx", "B") to "mine")
        val to = folder("out", route("A.gpx", "A", 5) to "same")
        File(to, "B.gpx").writeText("someone else's")
        assertTrue(RouteFolder.move(from, to))
        val now = RouteFolder.read(to)
        assertEquals(listOf("A.gpx", "B (2).gpx"), now.map { it.file })
        assertEquals(5, now[0].times)
        assertEquals("someone else's", File(to, "B.gpx").readText())
        assertEquals("mine", File(to, "B (2).gpx").readText())
    }

    @Test
    fun `nothing is lost when the routes cannot be taken`() {
        val from = folder("in", route("A.gpx", "A") to "one")
        val to = temp.newFolder("out")
        RouteFolder.index(to).writeText("not an index")
        assertFalse(RouteFolder.move(from, to))
        assertEquals(1, RouteFolder.read(from).size)
        assertEquals("one", File(from, "A.gpx").readText())
        assertEquals("not an index", RouteFolder.index(to).readText())
    }

    @Test
    fun `an index cannot reach out of its folder`() {
        val dir = temp.newFolder("in", "deep").parentFile!!
        File(temp.root, "x.gpx").writeText("out")
        RouteFolder.write(dir, listOf(route("../x.gpx", "X")))
        assertTrue(RouteFolder.read(dir).isEmpty())
    }
}
