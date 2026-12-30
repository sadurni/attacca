package com.sadurni.attacca.road

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The routes of the lists made for a route without following it by GPS: kept beside My routes (on
 * the phone only) so the way can be drawn as the list plays. A list is known by its tracks, so it
 * may be saved, renamed or changed a little; the last [MOST] are kept.
 */
object ListRoutes {
    private const val MOST = 40
    private val lock = Any()

    private fun folder(context: Context) = File(context.filesDir, "routes/lists").apply { mkdirs() }
    private fun index(context: Context) = File(folder(context), "lists.json")

    private fun read(context: Context): List<Pair<String, List<String>>> = runCatching {
        val a = JSONArray(index(context).takeIf { it.isFile }?.readText() ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }.map { o -> o.getString("file") to o.getJSONArray("ids").let { l -> List(l.length()) { l.getString(it) } } }
    }.getOrDefault(emptyList())

    /** Keeps [plan] for a list about to be made; its name for [bind]. Null when it could not be written. */
    fun prepare(context: Context, plan: RoutePlan): String? = synchronized(lock) {
        runCatching {
            // (Those prepared for a list that was never made.)
            val bound = read(context).map { it.first }.toSet()
            folder(context).listFiles { f -> f.name.endsWith(".way") && f.name !in bound }?.forEach { it.delete() }
            val name = "list-${System.currentTimeMillis()}.way"
            java.io.DataOutputStream(File(folder(context), name).outputStream().buffered()).use { plan.light().write(it) }
            name
        }.getOrNull()
    }

    /** The list of [ids] was made for the route [prepare]d as [name]. */
    fun bind(context: Context, name: String, ids: List<String>) = synchronized(lock) {
        runCatching {
            val all = listOf(name to ids) + read(context).filter { it.first != name }
            all.drop(MOST).forEach { File(folder(context), it.first).delete() }
            val a = JSONArray()
            for ((file, of) in all.take(MOST)) a.put(JSONObject().put("file", file).put("ids", JSONArray(of)))
            index(context).writeText(a.toString())
        }
        Unit
    }

    /** The route the playing list ([ids]) was made for, or null. */
    fun of(context: Context, ids: List<String>): RoutePlan? = synchronized(lock) {
        if (ids.size < 2) return null
        val playing = ids.toSet()
        val file = read(context).firstOrNull { (_, of) ->
            val same = of.toSet().count { it in playing }
            same >= 2 && same >= of.toSet().size * 0.8 && same >= playing.size * 0.7
        }?.first ?: return null
        runCatching { java.io.DataInputStream(File(folder(context), file).inputStream().buffered()).use { RoutePlan.read(it) } }.getOrNull()
    }
}
