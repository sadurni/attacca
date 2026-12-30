package com.sadurni.attacca.road

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The lists made On the road: each one a list of the user's (renamed, continued on a device, among
 * the recent lists like any other) with its choices beside it ("name.m3u8.road"); played again,
 * the drive goes on with them, adding to the same list.
 */
object RoadLists {

    /** A road list's choices. */
    data class Choices(
        val weather: Weather = Weather.ANY,
        val character: RoadCharacter = RoadCharacter.ACCOMPANY,
        val keepRoute: Boolean = false,
        val travel: Travel = Travel.CAR,
        val moods: Set<com.sadurni.attacca.chain.Mood>? = null,
        val strictMoods: Boolean = false,
        val families: Set<Int>? = null,
        val albumsFrom: String? = null,
        /** The track the drive started from, whose like it keeps to; null: any music. */
        val seed: String? = null,
        /** The kept routes chosen for it (their files, see [SavedRoutes]): ways to get there. */
        val routes: List<String> = emptyList(),
        /** Whether the kept routes are recognised as they are taken. */
        val knowRoutes: Boolean = true,
    )

    fun fileOf(list: File): File = File(list.parentFile, list.name + ".road")

    fun isRoadList(list: File): Boolean = fileOf(list).isFile

    fun read(list: File): Choices? = runCatching {
        val o = JSONObject(fileOf(list).readText())
        Choices(
            weather = runCatching { Weather.valueOf(o.optString("weather")) }.getOrDefault(Weather.ANY),
            character = runCatching { RoadCharacter.valueOf(o.optString("character")) }.getOrDefault(RoadCharacter.ACCOMPANY),
            keepRoute = o.optBoolean("keepRoute", false),
            travel = runCatching { Travel.valueOf(o.optString("travel")) }.getOrDefault(Travel.CAR),
            moods = o.optJSONArray("moods")?.let { a -> (0 until a.length()).mapNotNull { runCatching { com.sadurni.attacca.chain.Mood.valueOf(a.getString(it)) }.getOrNull() }.toHashSet() }?.ifEmpty { null },
            strictMoods = o.optBoolean("strictMoods", false),
            families = o.optJSONArray("families")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toHashSet() }?.ifEmpty { null },
            albumsFrom = o.optString("albumsFrom").ifBlank { null },
            seed = o.optString("seed").ifBlank { null },
            routes = o.optJSONArray("routes")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            knowRoutes = o.optBoolean("knowRoutes", true),
        )
    }.getOrNull()

    fun write(list: File, choices: Choices) {
        runCatching {
            val o = JSONObject()
                .put("weather", choices.weather.name)
                .put("character", choices.character.name)
                .put("keepRoute", choices.keepRoute)
                .put("travel", choices.travel.name)
            choices.moods?.let { o.put("moods", JSONArray(it.map { m -> m.name })) }
            if (choices.strictMoods) o.put("strictMoods", true)
            choices.families?.let { o.put("families", JSONArray(it.toList())) }
            choices.albumsFrom?.let { o.put("albumsFrom", it) }
            choices.seed?.let { o.put("seed", it) }
            if (choices.routes.isNotEmpty()) o.put("routes", JSONArray(choices.routes))
            if (!choices.knowRoutes) o.put("knowRoutes", false)
            fileOf(list).writeText(o.toString())
        }
    }

    /** The choices follow a renamed list. */
    fun rename(old: File, renamed: File) {
        fileOf(old).takeIf { it.isFile }?.renameTo(fileOf(renamed))
    }

    fun delete(list: File) {
        fileOf(list).takeIf { it.isFile }?.delete()
    }
}
