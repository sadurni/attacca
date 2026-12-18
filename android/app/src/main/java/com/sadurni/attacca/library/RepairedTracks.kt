package com.sadurni.attacca.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * The tracks repaired (written again without their broken or repeated pieces): they play without
 * noise but may jump where sound was left out, so they are marked and can stay out of the lists
 * Attacca makes. Tracks repaired before this was kept are found once by the copy of the original
 * left beside them (".bk").
 */
object RepairedTracks {
    /** [cutMs]: the damaged sound left out (-1 when not known); [atMs]: when it was repaired. */
    data class Repair(val cutMs: Long, val atMs: Long)

    private val _all = MutableStateFlow<Map<String, Repair>>(emptyMap())
    val all: StateFlow<Map<String, Repair>> = _all

    private val lock = Any()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + com.sadurni.attacca.Background.dispatcher)

    @Volatile private var loaded = false

    /** [load], unless done already (lists need it before they are made). */
    fun ensureLoaded(musicFolder: String?) {
        if (!loaded) load(musicFolder)
    }

    /**
     * Reads the tracks repaired, leaving out files gone. The first time, also the ones repaired
     * before with a ".bk" copy kept under [musicFolder]. Off the main thread.
     */
    fun load(musicFolder: String?) {
        loaded = true
        val db = TrackSort.db ?: return
        val kept = HashMap<String, Repair>()
        for ((path, r) in runCatching { db.repaired() }.getOrDefault(emptyMap())) {
            if (File(path).isFile) kept[path] = Repair(r[0], r[1]) else runCatching { db.forgetRepaired(path) }
        }
        if (musicFolder != null && runCatching { db.fixOnce(BK_FIX) }.getOrDefault(false)) {
            for (path in withCopies(File(musicFolder))) {
                if (path in kept) continue
                val at = File(path).lastModified()
                kept[path] = Repair(-1, at)
                runCatching { db.putRepaired(path, -1, at) }
            }
        }
        synchronized(lock) { _all.value = kept }
    }

    /** The music files under [folder] with a ".bk" copy beside them. */
    internal fun withCopies(folder: File): List<String> {
        val found = ArrayList<String>()
        folder.walkTopDown().onEnter { !it.name.startsWith(".") }.forEach { f ->
            if (f.isFile && f.name.endsWith(".bk")) {
                val track = File(f.path.removeSuffix(".bk"))
                if (track.isFile) found += track.absolutePath
            }
        }
        return found
    }

    /** [path] was just repaired, leaving out [cutMs] of damaged sound. */
    fun note(path: String, cutMs: Long) {
        val repair = Repair(cutMs, System.currentTimeMillis())
        synchronized(lock) { _all.value = _all.value + (path to repair) }
        scope.launch { runCatching { TrackSort.db?.putRepaired(path, cutMs, repair.atMs) } }
    }

    /** [path] is no longer taken as repaired (a new copy, or by hand). */
    fun forget(path: String) {
        if (path !in _all.value) return
        synchronized(lock) { _all.value = _all.value - path }
        scope.launch { runCatching { TrackSort.db?.forgetRepaired(path) } }
    }

    fun isRepaired(path: String): Boolean = path in _all.value

    /** The repaired tracks under [folder], newest first. */
    fun under(folder: String?): List<Pair<String, Repair>> {
        val prefix = folder?.trimEnd('/')?.plus("/")
        return _all.value.entries.filter { prefix == null || it.key.startsWith(prefix) }
            .map { it.key to it.value }.sortedByDescending { it.second.atMs }
    }

    private const val BK_FIX = "repaired_from_bk"
}
