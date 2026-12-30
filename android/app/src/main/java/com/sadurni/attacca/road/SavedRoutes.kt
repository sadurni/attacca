package com.sadurni.attacca.road

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The GPX routes kept on the device (a copy of each file, in a [folder] of theirs), to recognise
 * the usual ways as they are made and to choose the ways of a trip from ([RoutesFollow]).
 */
object SavedRoutes {

    /** A route kept: its [file] here, its name, its length, how it is travelled ([timed]: a recorded trip, its own speed says), how many times it has been made and the lists it was used in (their paths); [also]: the files of the repeated ones it stands for (lists made with them still find it); [dateMs]: when it was recorded, or kept here when its file does not say (0: not known yet, see [dated]); [trips]: when each recorded trip counted in [times] set off, so none counts twice. */
    data class Route(val file: String, val name: String, val km: Float, val minutes: Int, val travel: Travel, val timed: Boolean, val times: Int = 0, val lists: List<String> = emptyList(), val also: List<String> = emptyList(), val dateMs: Long = 0L, val trips: List<Long> = emptyList()) {
        fun isOneOf(files: Collection<String>) = file in files || also.any { it in files }
    }

    private val lock = Any()

    /** Where they were before they had a folder of their own, and are while Attacca may not use the device's storage. */
    private fun inside(context: Context) = File(context.filesDir, "routes")

    /** The folder they are kept in unless another is chosen. */
    val usualFolder: File get() = File(com.sadurni.attacca.library.UserLists.directory, "Routes")

    private fun prefs(context: Context) = context.getSharedPreferences("routes", Context.MODE_PRIVATE)

    /** The folder chosen to keep them in, or null: the usual one. */
    fun chosenFolder(context: Context): File? = prefs(context).getString("folder", null)?.let(::File)

    /** Whether Attacca may keep them in a folder of the device. */
    fun mayStore(context: Context) =
        if (android.os.Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Folders whose routes could not be taken to the one in use: left for the next start. */
    private var stuck: File? = null

    /**
     * The folder in use. Routes left inside the app, or in the usual folder while the chosen one was
     * away (a card taken out), are taken to it first. Not from the main thread.
     */
    fun folder(context: Context): File = synchronized(lock) {
        if (!mayStore(context)) return inside(context).apply { mkdirs() }
        stuck?.let { return it }
        val usual = usualFolder
        val target = chosenFolder(context)?.takeIf { it.isDirectory && it.canWrite() } ?: usual
        for (from in listOf(inside(context), usual)) if (from != target && !RouteFolder.move(from, target)) {
            android.util.Log.w("Road", "routes not taken to their folder")
            stuck = from
            return from
        }
        target
    }

    /** Keeps the routes in [path] from now on (null: the usual folder), taking them there. False: they could not be taken, and stay. Off the main thread. */
    fun setFolder(context: Context, path: String?): Boolean = synchronized(lock) {
        if (!mayStore(context)) return false
        val target = path?.let(::File) ?: usualFolder
        if (path != null && !(target.isDirectory && target.canWrite())) return false
        if (!RouteFolder.move(folder(context), target)) return false
        stuck = null
        prefs(context).edit().putString("folder", path?.takeIf { target != usualFolder }).commit()
        true
    }

    fun all(context: Context): List<Route> = synchronized(lock) {
        val dir = folder(context)
        runCatching { RouteFolder.read(dir) }.getOrElse {
            // (Kept apart: the next change would write over it.)
            runCatching { RouteFolder.index(dir).copyTo(File(dir, "routes.json.old"), overwrite = true) }
            emptyList()
        }
    }

    /** [all], each with its date (worked out once for those kept before dates were). Off the main thread. */
    fun dated(context: Context): List<Route> = synchronized(lock) {
        val now = all(context)
        if (now.all { it.dateMs > 0 }) return now
        now.map { r -> if (r.dateMs > 0) r else r.copy(dateMs = planOf(context, r)?.let { dateOf(context, r, it) } ?: 1L) }.also { write(context, it) }
    }

    private fun write(context: Context, routes: List<Route>) = RouteFolder.write(folder(context), routes)

    /** What came of adding files: the routes they are now ([files]), how many are new, took an older one's place, or were kept already (the same, or a newer one). */
    data class Added(val files: List<String>, val fresh: Int, val replaced: Int, val repeated: Int, val unread: Int)

    /** A kept route's plan (null: its file cannot be read). */
    private fun planOf(context: Context, r: Route, travel: Travel? = r.travel.takeIf { r.timed }): RoutePlan? = runCatching {
        val gpx = File(folder(context), r.file)
        val quick = quick(context, r.file)
        // (Its file's date and size tell whether it is still the same route.)
        if (quick.isFile) runCatching {
            java.io.DataInputStream(quick.inputStream().buffered()).use { i ->
                if (i.readInt() == QUICK && i.readLong() == gpx.lastModified() && i.readLong() == gpx.length()) return RoutePlan.read(i, travel)
            }
        }
        val plan = RoutePlan.parse(gpx.readText(), travel)?.light() ?: return null
        runCatching {
            quick.parentFile?.mkdirs()
            java.io.DataOutputStream(quick.outputStream().buffered()).use { o ->
                o.writeInt(QUICK)
                o.writeLong(gpx.lastModified())
                o.writeLong(gpx.length())
                plan.write(o)
            }
        }.onFailure { quick.delete() }
        plan
    }.getOrNull()

    /** A route's light copy, quick to read (made again when missing). */
    private fun quick(context: Context, file: String) = File(File(context.cacheDir, "routes"), "$file.way")
    private const val QUICK = 1

    /** Removes the route [file]'s files. */
    private fun remove(context: Context, file: String) {
        File(folder(context), file).delete()
        quick(context, file).delete()
    }

    /** When a route is from: when it was recorded, else when it was kept here. */
    private fun dateOf(context: Context, r: Route, plan: RoutePlan): Long =
        if (plan.timed) plan.fixes.first().timeMs else File(folder(context), r.file).lastModified()

    /**
     * Keeps the GPX files at [uris]; of those that are the same way ([SameRoute]), or the same as
     * one kept before, only the latest or the fullest ([SameRoute.takesPlace]): it takes the
     * other's place, with its name, times and lists. Each recorded trip counts once as a time it
     * was made, also when its file is added again. Off the main thread.
     */
    fun addAll(context: Context, uris: List<Uri>, progress: (Int) -> Unit = {}): Added {
        val files = LinkedHashSet<String>()
        var fresh = 0
        var replaced = 0
        var repeated = 0
        var unread = 0
        // (Each file kept is read once, however many are added.)
        val plans = HashMap<String, RoutePlan?>()
        // Those that came in this very load: a later one gives its name too (it often has the date).
        val justCome = HashSet<String>()
        for ((n, uri) in uris.withIndex()) runCatching {
            progress(n)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            val plan = bytes?.let { RoutePlan.parse(it.toString(Charsets.UTF_8))?.light() }
            if (plan == null) {
                unread++
                return@runCatching
            }
            val code = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).take(12).joinToString("") { "%02x".format(it) } + ".gpx"
            synchronized(lock) {
                val now = all(context)
                val trip = plan.fixes.first().timeMs.takeIf { t -> plan.timed && now.none { it.hasTrip(t) } }
                val had = now.firstOrNull { code in it.also || it.file == code }
                    ?: now.firstOrNull { r -> SameRoute.mayBe(r.km, plan.distanceKm) && plans.getOrPut(r.file) { planOf(context, r) }?.let { SameRoute.same(it, plan) } == true }
                val shown = runCatching {
                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
                // Two routes with the same name in their files (as a recorder names them all) are told apart by the file's.
                val name = plan.name?.takeIf { n -> now.none { it.name == n && it.file != had?.file } } ?: shown?.substringBeforeLast('.')?.ifBlank { null } ?: plan.name ?: code.take(6)
                if (had != null) {
                    files.add(had.file)
                    val old = plans.getOrPut(had.file) { planOf(context, had) }
                    val newer = code !in had.also && had.file != code && (old == null || SameRoute.takesPlace(plan, old))
                    if (newer) {
                        put(context, had.file, bytes)
                        plans[had.file] = plan
                        write(context, now.map { if (it.file == had.file) it.taking(plan).copy(name = if (it.file in justCome) name else it.name).with(trip) else it })
                        replaced++
                    } else {
                        if (trip != null) write(context, now.map { if (it.file == had.file) it.with(trip) else it })
                        repeated++
                    }
                    return@synchronized
                }
                // (Its code says later that this very file was added.)
                val file = RouteFolder.freeName(folder(context), name)
                put(context, file, bytes)
                write(context, now + Route(file, name, plan.distanceKm, (plan.durationMs / 60_000L).toInt(), plan.travel, plan.timed, also = listOf(code), dateMs = dateOf(plan)).with(trip))
                plans[file] = plan
                files.add(file)
                justCome.add(file)
                fresh++
            }
        }.onFailure {
            android.util.Log.w("Road", "route not kept", it)
            unread++
        }
        return Added(files.toList(), fresh, replaced, repeated, unread)
    }

    /** Whether the trip begun at [start] is counted: another recorder of the same trip begins some moments before or after. */
    private fun Route.hasTrip(start: Long) = trips.any { kotlin.math.abs(it - start) < SAME_TRIP_MS }
    private const val SAME_TRIP_MS = 5 * 60_000L

    /** Made once more, by the recorded [trip] (null: none, or counted already). */
    private fun Route.with(trip: Long?) = if (trip == null) this else copy(times = times + 1, trips = trips + trip)

    private fun Route.taking(plan: RoutePlan) = copy(km = plan.distanceKm, minutes = (plan.durationMs / 60_000L).toInt(), travel = plan.travel, timed = plan.timed, dateMs = dateOf(plan))

    private fun dateOf(plan: RoutePlan) = if (plan.timed) plan.fixes.first().timeMs else System.currentTimeMillis()

    private fun put(context: Context, file: String, bytes: ByteArray) = RouteFolder.put(File(folder(context), file), bytes)

    /** A drive kept as a route: its [route], and whether it took the place of one already kept. */
    class Made(val route: Route, val replaced: Boolean)

    /**
     * Keeps the way made ([fixes], gone as [travel]) as a route [name], used in [list]: in the place
     * of the same one when there is. A trip counts once however many times it comes. Null when it is
     * not worth it, or only a stretch of one already kept. [goesOn] is the route kept of this same
     * trip's first part, before a long stop: the whole takes its place. Off the main thread.
     */
    fun keepMade(context: Context, fixes: List<RoadFix>, travel: Travel, name: String, list: File?, goesOn: String? = null): Made? = runCatching {
        if (!SameRoute.worthKeeping(fixes, travel)) return null
        val steady = SameRoute.steadyHeights(fixes)
        val text = SameRoute.gpx(name, steady)
        val plan = RoutePlan.parse(text, travel)?.light() ?: return null
        synchronized(lock) {
            val now = all(context)
            val part = goesOn?.let { g -> now.firstOrNull { it.isOneOf(listOf(g)) } }
            val others = now.filter { it.file != part?.file }
            val near = others.filter { it.km >= plan.distanceKm * 0.8f }.mapNotNull { r -> planOf(context, r)?.let { r to it } }
            val same = (near + others.filter { it.km < plan.distanceKm * 0.8f && SameRoute.mayBe(it.km, plan.distanceKm) }.mapNotNull { r -> planOf(context, r)?.let { r to it } })
                .firstOrNull { (_, p) -> SameRoute.same(p, plan) }?.first
            if (same == null && near.any { (_, p) -> SameRoute.isPart(plan, p) }) return null
            if (same != null) {
                // (One that lacks a stretch the kept one has only counts as a time more.)
                val takes = planOf(context, same)?.let { SameRoute.takesPlace(plan, it) } != false
                if (takes) put(context, same.file, text.toByteArray())
                val kept = (if (takes) same.taking(plan) else same).with(dateOf(plan).takeIf { !same.hasTrip(it) }).usedIn(list)
                val left = others.map { if (it.file == same.file) kept else it }
                write(context, left)
                if (part != null) remove(context, part.file)
                return Made(kept, true)
            }
            val taken = others.map { it.name }.toSet()
            val shown = part?.name ?: generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { it !in taken }
            val file = part?.file ?: RouteFolder.freeName(folder(context), shown)
            put(context, file, text.toByteArray())
            val kept = (part?.taking(plan) ?: Route(file, shown, plan.distanceKm, (plan.durationMs / 60_000L).toInt(), travel, timed = true, times = 1, dateMs = dateOf(plan), trips = listOf(dateOf(plan)))).usedIn(list)
            write(context, others + kept)
            Made(kept, false)
        }
    }.onFailure { android.util.Log.w("Road", "way made not kept", it) }.getOrNull()

    /** Routes that are the same way: the latest (or the fullest), and the others. */
    class Repeated(val keep: Route, val older: List<Route>)

    /** The kept routes that are the same way as another one. Off the main thread. */
    fun repeated(context: Context): List<Repeated> {
        val dated = all(context).mapNotNull { r -> planOf(context, r)?.let { Triple(r, it, dateOf(context, r, it)) } }.sortedWith(compareByDescending<Triple<Route, RoutePlan, Long>> { it.second.timed }.thenByDescending { it.third })
        val groups = ArrayList<Pair<Triple<Route, RoutePlan, Long>, ArrayList<Route>>>()
        for (t in dated) {
            val i = groups.indexOfFirst { (k, _) -> SameRoute.mayBe(k.first.km, t.first.km) && SameRoute.same(k.second, t.second) }
            if (i < 0) {
                groups.add(t to ArrayList())
                continue
            }
            val (kept, others) = groups[i]
            if (SameRoute.takesPlace(t.second, kept.second)) {
                others.add(kept.first)
                groups[i] = t to others
            } else others.add(t.first)
        }
        return groups.filter { it.second.isNotEmpty() }.map { (k, older) -> Repeated(k.first, older) }
    }

    /** Leaves only the latest of each of [found], with all their times and lists. */
    fun leaveLatest(context: Context, found: List<Repeated>) = synchronized(lock) {
        val gone = found.flatMap { g -> g.older.map { it.file } }.toSet()
        val now = all(context)
        write(context, now.filter { it.file !in gone }.map { r ->
            val older = found.firstOrNull { it.keep.file == r.file }?.older?.mapNotNull { o -> now.firstOrNull { it.file == o.file } } ?: return@map r
            r.copy(
                times = r.times + older.sumOf { it.times },
                trips = (r.trips + older.flatMap { it.trips }).distinct(),
                lists = (older.flatMap { it.lists } + r.lists).distinct(),
                also = (r.also + older.flatMap { it.also + it.file }).distinct(),
            )
        })
        gone.forEach { remove(context, it) }
    }

    fun rename(context: Context, route: Route, name: String) = synchronized(lock) {
        if (name.isNotBlank()) write(context, all(context).map { if (it.file == route.file) it.copy(name = name.trim()) else it })
    }

    fun delete(context: Context, route: Route) {
        synchronized(lock) {
            write(context, all(context).filter { it.file != route.file })
            remove(context, route.file)
        }
    }

    /** The route [file] was made once more, on the trip begun at [trip], with the list [list] playing. */
    fun travelled(context: Context, file: String, list: File?, trip: Long) = synchronized(lock) {
        write(context, all(context).map { if (it.isOneOf(listOf(file))) it.with(trip.takeIf { t -> !it.hasTrip(t) }).usedIn(list) else it })
    }

    /** The routes [files] are the ones of [list]. */
    fun chosenFor(context: Context, files: Collection<String>, list: File) = synchronized(lock) {
        write(context, all(context).map { if (it.isOneOf(files)) it.usedIn(list) else it })
    }

    private fun Route.usedIn(list: File?) = if (list == null) this else copy(lists = lists.filter { it != list.path && File(it).isFile } + list.path)

    /** The list [old] has another name. */
    fun listRenamed(context: Context, old: File, renamed: File) = synchronized(lock) {
        val now = all(context)
        if (now.any { old.path in it.lists }) write(context, now.map { r -> r.copy(lists = r.lists.map { if (it == old.path) renamed.path else it }) })
    }

    /** The way of [route], to draw it: its points (latitude, longitude), some hundreds at most. Off the main thread. */
    fun shape(context: Context, route: Route): List<Pair<Double, Double>> = runCatching {
        val fixes = planOf(context, route)?.fixes.orEmpty()
        val step = maxOf(1, fixes.size / 600)
        fixes.filterIndexed { i, _ -> i % step == 0 || i == fixes.size - 1 }.map { it.lat to it.lon }
    }.getOrDefault(emptyList())

    /**
     * The routes to follow: those [chosen] (travelled as [travel], or as each file shows) and, when
     * [others], the rest that go the same way (on foot, by bike, by car). Off the main thread.
     */
    fun ways(context: Context, chosen: Collection<String>, others: Boolean, travel: Travel?): List<RoutesFollow.Way> {
        fun plan(r: Route, t: Travel?) = planOf(context, r, t)
        val routes = all(context)
        val mine = routes.filter { it.isOneOf(chosen) }.mapNotNull { r -> plan(r, travel)?.let { RoutesFollow.Way(r.file, it.named(r.name), chosen = true, times = r.times) } }
        val how = travel ?: mine.firstOrNull()?.plan?.travel ?: return mine
        if (!others) return mine
        // (A planned route has no times: it may be travelled any way.)
        return mine + routes.filter { !it.isOneOf(chosen) && (!it.timed || it.travel == how) }
            .mapNotNull { r -> plan(r, how)?.let { RoutesFollow.Way(r.file, it.named(r.name), chosen = false, times = r.times) } }
    }
}
