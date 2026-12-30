package com.sadurni.attacca.road

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A folder with the kept routes ([SavedRoutes]): their GPX files, named as the routes, and an index
 * with the rest (names, times made, lists). Taken whole to another phone, the routes are all there.
 * Only files of the index are ever changed or removed: anything else in the folder is someone else's.
 */
internal object RouteFolder {
    fun index(dir: File) = File(dir, "routes.json")

    /** The routes of [dir] whose files are there. Throws when its index cannot be read. */
    fun read(dir: File): List<SavedRoutes.Route> {
        val a = JSONArray(index(dir).takeIf { it.isFile }?.readText() ?: return emptyList())
        fun strings(l: JSONArray?) = l?.let { (0 until it.length()).map { i -> it.getString(i) } }.orEmpty()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            SavedRoutes.Route(
                file = o.getString("file"),
                name = o.getString("name"),
                km = o.optDouble("km", 0.0).toFloat(),
                minutes = o.optInt("minutes"),
                travel = runCatching { Travel.valueOf(o.optString("travel")) }.getOrDefault(Travel.CAR),
                timed = o.optBoolean("timed"),
                times = o.optInt("times"),
                lists = strings(o.optJSONArray("lists")),
                also = strings(o.optJSONArray("also")),
                dateMs = o.optLong("date"),
                trips = o.optJSONArray("trips")?.let { l -> (0 until l.length()).map { l.getLong(it) } }.orEmpty(),
            )
        // (A name with a folder in it is not one of ours: the index can be changed by anyone.)
        }.filter { File(it.file).name == it.file && File(dir, it.file).isFile }.sortedBy { it.name.lowercase() }
    }

    fun write(dir: File, routes: List<SavedRoutes.Route>) {
        val a = JSONArray()
        for (r in routes) a.put(
            JSONObject().put("file", r.file).put("name", r.name).put("km", r.km.toDouble()).put("minutes", r.minutes)
                .put("travel", r.travel.name).put("timed", r.timed).put("times", r.times).put("lists", JSONArray(r.lists)).put("also", JSONArray(r.also)).put("date", r.dateMs).put("trips", JSONArray(r.trips)),
        )
        put(index(dir), a.toString().toByteArray())
    }

    /** Puts [bytes] in [target]'s place (written apart first: a cut half way keeps the one before). */
    fun put(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val fresh = File(target.path + ".new")
        fresh.writeBytes(bytes)
        if (!fresh.renameTo(target)) {
            target.writeBytes(bytes)
            fresh.delete()
        }
    }

    /** A file name for the route [name] that nothing in [dir] has. */
    fun freeName(dir: File, name: String): String {
        val plain = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(80).trim(' ', '.').ifEmpty { "Route" }
        return generateSequence(1) { it + 1 }.map { if (it == 1) "$plain.gpx" else "$plain ($it).gpx" }.first { !File(dir, it).exists() }
    }

    /** Names from before the files were named as their routes. */
    private val CODED = Regex("[0-9a-f]{24}\\.gpx|made-\\d+\\.gpx")

    /**
     * Takes the routes of [from] to [to], beside those [to] may have (the same file counts once).
     * Nothing is removed from [from] until all are in [to]; false when they could not be taken, and
     * then they stay as they were.
     */
    fun move(from: File, to: File): Boolean {
        if (from.canonicalPath == to.canonicalPath) return true
        val copied = ArrayList<File>()
        val mine = runCatching {
            if (!index(from).isFile) return true
            val mine = read(from)
            to.mkdirs()
            val all = read(to).toMutableList()
            for (r in mine) {
                val file = File(from, r.file)
                val twin = all.indexOfFirst { t -> (t.isOneOf(r.also + r.file) || r.isOneOf(listOf(t.file))) && File(to, t.file).let { it.length() == file.length() && it.readBytes().contentEquals(file.readBytes()) } }
                if (twin >= 0) {
                    val t = all[twin]
                    all[twin] = t.copy(
                        times = maxOf(t.times, r.times),
                        trips = (t.trips + r.trips).distinct(),
                        lists = (t.lists + r.lists).distinct(),
                        also = (t.also + r.also + r.file).distinct() - t.file,
                    )
                    continue
                }
                val name = freeName(to, if (CODED.matches(r.file)) r.name else r.file.removeSuffix(".gpx"))
                val target = File(to, name)
                copied.add(target)
                file.copyTo(target)
                check(target.length() == file.length())
                target.setLastModified(file.lastModified())
                all.add(r.copy(file = name, also = if (name == r.file) r.also else (r.also + r.file).distinct()))
            }
            write(to, all)
            mine
        }.getOrElse {
            copied.forEach { it.delete() }
            return false
        }
        index(from).delete()
        mine.forEach { File(from, it.file).delete() }
        return true
    }
}
