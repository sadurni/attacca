package com.sadurni.attacca.road

import android.content.Context
import android.content.Intent
import com.sadurni.attacca.AttaccaApp
import com.sadurni.attacca.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * A drive with the music following it ("On the road"): the way read from the positions (all on
 * the device, see [RoadSense]), the part of the day from the sun, the weather the listener says,
 * and the character chosen make the tone each next track aims at ([nextTone]); the player adds
 * one track at a time as the last one nears its end. When the drive ends ([stop]) the tracks
 * heard are kept as a list, and the route, when asked, is drawn into Art-tacca's drawer.
 */
class RoadSession(private val app: AttaccaApp) {

    /** A drive under way: when it started, its choices, the way as it stands and the last tone aimed at. */
    data class Live(
        val startMs: Long,
        val weather: Weather,
        val character: RoadCharacter,
        val keepRoute: Boolean,
        val state: RoadState,
        val day: DayPart,
        /** Whether positions are coming (the location allowed and a fix lately). */
        val located: Boolean,
        val tone: Tone?,
    )

    private val _live = MutableStateFlow<Live?>(null)

    /** The drive under way, or null. */
    val live: StateFlow<Live?> = _live.asStateFlow()

    val active: Boolean get() = _live.value != null

    private val lock = Any()
    private var sense = RoadSense()
    private var lastFix: RoadFix? = null
    private var lastTone: Tone? = null
    private var pressure = Float.NaN

    /** The tracks heard on the way, in order, and each one's tone. */
    private val heard = ArrayList<String>()
    private val heardTones = ArrayList<Tone?>()

    /** The route (when kept): points some metres apart, each with the track playing there (an index of [heard]). */
    private val route = ArrayList<RoutePoint>()

    /** The way made, to keep it as a route when asked at the end ([keepWay]). */
    private val way = ArrayList<RoadFix>()

    /** A trip that ended by itself (a long stop): its way until then, the route it was kept as, and when. */
    private class Unfinished(val way: List<RoadFix>, val file: String?, val travel: Travel, val endMs: Long)
    @Volatile private var unfinished: Unfinished? = null

    /** The first part's route, when this drive goes on with a trip that had stopped for long. */
    private var goesOn: String? = null

    class RoutePoint(val lat: Double, val lon: Double, val track: Int)

    private val prefs get() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The weather last chosen (asked again at each start, this one first). */
    var lastWeather: Weather
        get() = runCatching { Weather.valueOf(prefs.getString("weather", null) ?: "") }.getOrDefault(Weather.ANY)
        private set(v) = prefs.edit().putString("weather", v.name).apply()

    var character: RoadCharacter
        get() = runCatching { RoadCharacter.valueOf(prefs.getString("character", null) ?: "") }.getOrDefault(RoadCharacter.ACCOMPANY)
        set(v) {
            prefs.edit().putString("character", v.name).apply()
            _live.value?.let { _live.value = it.copy(character = v) }
            keepChoices()
        }

    var keepRoute: Boolean
        get() = prefs.getBoolean("keep_route", false)
        set(v) {
            prefs.edit().putBoolean("keep_route", v).apply()
            _live.value?.let { _live.value = it.copy(keepRoute = v) }
            // (A road list keeps it: changed on the way, it holds for the rest of the drive and the next.)
            keepChoices()
        }

    /** Whether the way made is kept in My routes when the drive ends (off until asked for: it is where one goes). */
    var keepWay: Boolean
        get() = prefs.getBoolean("keep_way", false)
        set(v) = prefs.edit().putBoolean("keep_way", v).apply()

    /** The moods and sound families the drive's tracks keep to (null: any), as chosen in Other lists. */
    @Volatile var moods: Set<com.sadurni.attacca.chain.Mood>? = null
        private set
    /** With [moods]: only songs whose main mood is one of them. */
    @Volatile var strictMoods: Boolean = false
        private set
    @Volatile var families: Set<Int>? = null
        private set

    /**
     * The track the drive started from (its path): the next ones are like it, as close as there are
     * songs left to choose from, always measured against it. Null: any music. Changed on the way, it
     * holds from the next song chosen; a road list keeps it.
     */
    @Volatile var seed: String? = null
        set(v) {
            field = v
            keepChoices()
        }

    /** The track playing on the way (its path). */
    fun playingTrack(): String? = synchronized(lock) { heard.lastOrNull() }

    /**
     * GPX routes followed live (each next song for the stretch ahead of those that may be being
     * taken): the ones chosen for the drive, and the kept ones recognised as they are taken; null:
     * the road as it comes.
     */
    @Volatile var follow: RoutesFollow? = null
        private set

    /** The routes chosen for the drive (their files, see [SavedRoutes]). */
    @Volatile private var routes: List<String> = emptyList()

    /** Whether the kept routes are recognised as they are taken. */
    var knowRoutes: Boolean
        get() = prefs.getBoolean("know_routes", true)
        set(v) = prefs.edit().putBoolean("know_routes", v).apply()

    /** How the drive goes: as its chosen routes, else as chosen (on foot, by bike, by car). */
    val travel: Travel get() = follow?.chosen?.firstOrNull()?.plan?.travel ?: chosenTravel

    /** How it goes On the road, as last chosen. */
    var chosenTravel: Travel
        get() = runCatching { Travel.valueOf(prefs.getString("travel", null) ?: "") }.getOrDefault(Travel.CAR)
        set(v) = prefs.edit().putString("travel", v.name).apply()

    /**
     * The list of the user's this drive adds to (made at its start, or played again to go on with
     * it); null: none yet (the tracks heard are kept as a list when it ends).
     */
    @Volatile var listFile: java.io.File? = null

    /** A road list whose drive was ended by hand: not started again until it is chosen again. */
    @Volatile private var endedFor: String? = null
    @Volatile private var endedAt = 0L

    /** Whole albums from this list (a playlist's path) instead of single songs; null: songs. */
    @Volatile var albumsFrom: String? = null
        private set

    /** Starts a drive (the location service with it), [along] the routes chosen if any; a drive under way goes on with these choices. */
    fun start(
        weather: Weather,
        moods: Set<com.sadurni.attacca.chain.Mood>? = null,
        families: Set<Int>? = null,
        along: List<RoutesFollow.Way> = emptyList(),
        albums: String? = null,
        strictMoods: Boolean = false,
        seed: String? = null,
    ) {
        lastWeather = weather
        if (_live.value == null) albumsFrom = albums
        if (_live.value == null) {
            follow = along.takeIf { it.isNotEmpty() }?.let { RoutesFollow(it) }
            routes = along.map { it.id }
        }
        this.moods = moods?.takeIf { it.isNotEmpty() }
        this.strictMoods = strictMoods
        this.families = families?.takeIf { it.isNotEmpty() }
        this.seed = seed
        if (_live.value != null) {
            setWeather(weather)
            return
        }
        synchronized(lock) {
            sense = RoadSense(stillMps = when (travel) {
                Travel.FOOT -> 0.4
                Travel.BIKE -> 1.0
                Travel.CAR -> RoadSense.STILL_MPS
            }, travel = travel)
            lastFix = null
            lastTone = null
            heard.clear()
            heardTones.clear()
            route.clear()
            way.clear()
            goesOn = null
        }
        val now = System.currentTimeMillis()
        _live.value = Live(now, weather, character, keepRoute, sense.state(now), dayNow(now), located = false, tone = null)
        startService()
        // The other routes kept, in a moment (their files are read): recognised if their way is
        // taken, on a trip only once it leaves the routes chosen.
        if (along.isNotEmpty() || knowRoutes) readRoutes(emptyList(), now)
    }

    /** Reads the kept routes for the drive begun at [startMs]: with [chosen] ones not read yet (a list gone on with), and the rest to be recognised. */
    private fun readRoutes(chosen: List<String>, startMs: Long) {
        val had = follow?.ways.orEmpty()
        val how = travel
        app.appScope.launch {
            val ids = had.map { it.id }.toSet()
            val read = withContext(Dispatchers.IO) {
                SavedRoutes.ways(app, chosen + ids, others = knowRoutes || had.isNotEmpty() || chosen.isNotEmpty(), how).filter { it.id !in ids }
            }
            if (read.isEmpty() || _live.value?.startMs != startMs) return@launch
            synchronized(lock) { follow = RoutesFollow(had + read) }
            android.util.Log.d("Road", "routes: ${had.size + read.count { it.chosen }} chosen, ${read.count { !it.chosen }} to recognise")
        }
    }

    /** The moods and sound families the drive keeps to, changed on the way (from the next song on). */
    fun setMusic(moods: Set<com.sadurni.attacca.chain.Mood>?, strictMoods: Boolean, families: Set<Int>?) {
        this.moods = moods?.takeIf { it.isNotEmpty() }
        this.strictMoods = strictMoods
        this.families = families?.takeIf { it.isNotEmpty() }
        keepChoices()
    }

    /** The weather changed (at any time on the way). */
    fun setWeather(weather: Weather) {
        lastWeather = weather
        _live.value?.let { _live.value = it.copy(weather = weather) }
        keepChoices()
    }

    /** (Re)starts the location service; false when the system refused it (no location then: time, sun and weather only). */
    fun startService(): Boolean = runCatching {
        androidx.core.content.ContextCompat.startForegroundService(app, Intent(app, RoadService::class.java))
        true
    }.getOrElse {
        android.util.Log.w("Road", "location service refused: $it")
        false
    }

    /** A position from the service. */
    fun onFix(fix: RoadFix) {
        val live = _live.value ?: return
        val withPressure = if (pressure.isNaN()) fix else fix.copy(pressureHpa = pressure)
        val state: RoadState
        synchronized(lock) {
            sense.add(withPressure)
            lastFix = withPressure
            state = sense.state(fix.timeMs)
            follow?.locate(fix.lat, fix.lon)
            if (way.isEmpty()) unfinished?.let { u ->
                // The same trip after a long stop: its way goes on from there.
                unfinished = null
                if (u.travel == travel && fix.timeMs - u.endMs < GOES_ON_MS && RoadSense.metres(u.way.last(), fix) < GOES_ON_M) {
                    way.addAll(u.way)
                    goesOn = u.file
                }
            }
            if (way.lastOrNull()?.let { l -> fix.timeMs > l.timeMs && RoadSense.metres(l, fix) >= WAY_STEP_M } != false) way.add(withPressure)
            if (live.keepRoute) {
                val last = route.lastOrNull()
                if (last == null || RoadSense.metres(last.lat, last.lon, fix.lat, fix.lon) >= ROUTE_STEP_M) {
                    route.add(RoutePoint(fix.lat, fix.lon, heard.size - 1))
                }
            }
        }
        _live.value = live.copy(state = state, day = dayNow(fix.timeMs), located = true)
    }

    /** The air pressure (a barometer), hPa. */
    fun onPressure(hpa: Float) {
        pressure = hpa
    }

    /** The daylight sensor, lux. */
    fun onLight(lux: Float) {
        val now = System.currentTimeMillis()
        synchronized(lock) { sense.light(now, lux, dayNow(now) == DayPart.DAY) }
    }

    /** No position for a while (indoors, no permission): the reading says so. */
    fun onLost() {
        _live.value?.let { _live.value = it.copy(located = false) }
    }

    /** The part of the day now: from the sun where we are, else from the clock. */
    private fun dayNow(nowMs: Long): DayPart {
        val f = lastFix
        if (f != null) return Sun.dayPart(f.lat, f.lon, nowMs)
        return Sun.dayPartOfHour(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
    }

    /**
     * The tone the next track aims at: the way as it stands (a town at first, before positions
     * come), one step at most from the last.
     */
    fun nextTone(startsInMs: Long = 0L): Tone {
        val live = _live.value
        val now = System.currentTimeMillis()
        val state = synchronized(lock) { sense.state(now) }.let { s ->
            if (live?.located != true && s.kind == RoadKind.STOPPED) s.copy(kind = when (travel) {
                Travel.CAR -> RoadKind.TOWN
                Travel.FOOT -> RoadKind.WALK
                Travel.BIKE -> RoadKind.RIDE
            }) else s
        }
        val weather = live?.weather ?: Weather.ANY
        val ch = live?.character ?: character
        val route = follow
        val stretch = synchronized(lock) { route?.ahead(AHEAD_MS, paceKmh(state), startsInMs) }
        val target = if (stretch != null) {
            // Routes followed: the stretch a song ahead, at the real pace (the usual one before it is known).
            val bendy = stretch.bendsDegPerKm > RoadSense.WINDING_DEG_PER_KM
            val kind = when {
                travel != Travel.CAR -> state.kind
                bendy && abs(stretch.climbMPerKm) > RoadSense.MOUNTAIN_M_PER_KM -> RoadKind.MOUNTAIN
                bendy -> RoadKind.WINDING
                else -> state.kind
            }
            val ahead = state.copy(kind = kind, bendsDegPerKm = stretch.bendsDegPerKm, climbMPerKm = stretch.climbMPerKm, speedKmh = paceKmh(state))
            val t = if (travel == Travel.CAR) RoadMood.target(ahead, dayNow(now), weather, ch) else RoadMood.onTheWay(ahead, dayNow(now), weather, ch, travel)
            // (The arrival, a little brighter.)
            if (stretch.toTheEnd) t.copy(positivity = (t.positivity + 0.1f).coerceAtMost(0.95f)) else t
        } else if (travel == Travel.CAR) RoadMood.target(state, dayNow(now), weather, ch)
        else RoadMood.onTheWay(state.copy(speedKmh = paceKmh(state)), dayNow(now), weather, ch, travel)
        val tone = RoadMood.toward(lastTone, target)
        lastTone = tone
        live?.let { _live.value = it.copy(tone = tone) }
        return tone
    }

    /** The pace now, km/h: as measured while moving, else the usual one for how it goes. */
    private fun paceKmh(state: RoadState): Float = state.speedKmh.takeIf { it > 1f } ?: when (travel) {
        Travel.FOOT -> 4.8f
        Travel.BIKE -> 18f
        Travel.CAR -> 60f
    }

    /** The route last given to Attacca World: kept while it is still possible, so its way does not go from one to another. */
    private var shownRoute: String? = null

    /** How far along it the traveller was lately (nanoTime, metres): its real progress, stops and all. */
    private val progress = ArrayDeque<Pair<Long, Double>>()

    /** Where the traveller is on the route being taken (the likeliest), for Attacca World's way; null: on none. */
    fun ahead(): com.sadurni.attacca.world.RoadAhead? = synchronized(lock) {
        val route = follow
        if (_live.value == null || route == null || !route.located) return null
        val now = route.possible
        val way = now.firstOrNull { it.id == shownRoute } ?: now.firstOrNull()
        if (way?.id != shownRoute) progress.clear()
        shownRoute = way?.id
        way?.let {
            val at = System.nanoTime()
            val along = it.follow.alongM
            if (progress.lastOrNull()?.let { l -> along < l.second - 60 } == true) progress.clear()
            progress.addLast(at to along)
            while (at - progress.first().first > PROGRESS_NS) progress.removeFirst()
            // The pace of the last minute when it is known (a stop counts, though it is not for ever), else as it moves.
            val moving = paceKmh(sense.state(System.currentTimeMillis())) / 3.6
            val (since, from) = progress.first()
            val mps = if (at - since < PROGRESS_NS / 3) moving else ((along - from) / ((at - since) / 1e9)).coerceIn(moving * 0.3, moving * 1.3)
            com.sadurni.attacca.world.RoadAhead(it.id, it.follow, along, mps, at)
        }
    }

    /** The way made and those that may come, to be drawn small (see [RoadMap]); null without a drive. */
    fun map(): RoadMap? {
        if (_live.value == null) return null
        val made: List<RoadFix>
        val ahead: List<List<RoadFix>>
        synchronized(lock) {
            made = way.toList() + listOfNotNull(lastFix.takeIf { way.isNotEmpty() })
            ahead = follow?.possible.orEmpty().take(MAP_ROUTES).map { it.follow.rest() }
        }
        return RoadMap.of(made, ahead, travel)
    }

    /** Whether a followed route's end has been reached (no more songs are added). */
    val arrived: Boolean get() = follow?.arrived == true

    /**
     * A followed route about to end: how long the next song should be to end with it (the time left
     * after the playing one's [playingLeftMs]); 0 when it is not the last one.
     */
    fun arrivalWantMs(playingLeftMs: Long): Long {
        val route = follow ?: return 0L
        val leftM = route.leftToArrivalM ?: return 0L
        val state = synchronized(lock) { sense.state(System.currentTimeMillis()) }
        val leftMs = (leftM / (paceKmh(state) / 3.6) * 1000).toLong() - playingLeftMs
        // (Whole albums: the last one is chosen with more time left.)
        val last = if (albumsFrom != null) LAST_ALBUM_MS else LAST_SONG_MS
        return if (leftMs in 1..last) leftMs.coerceAtLeast(60_000L) else 0L
    }

    /** Whether a followed route ends with the playing song (what is left of it within [playingLeftMs] and a little): no song after it. */
    fun endsWith(playingLeftMs: Long): Boolean {
        val route = follow ?: return false
        if (route.arrived) return true
        val leftM = route.leftToArrivalM ?: return false
        val state = synchronized(lock) { sense.state(System.currentTimeMillis()) }
        val leftMs = (leftM / (paceKmh(state) / 3.6) * 1000).toLong()
        return leftMs - playingLeftMs <= END_SLACK_MS
    }

    /** A track began on the way (kept for the list made of the drive). */
    fun trackStarted(id: String) {
        if (_live.value == null || id.contains("://")) return
        synchronized(lock) {
            if (heard.lastOrNull() == id) return
            heard.add(id)
            heardTones.add(lastTone)
        }
    }

    /**
     * Ends the drive: the location service stops, and (when [keep]) the tracks heard become a list
     * named after the drive, and the route (when kept) a drawing in Art-tacca's drawer. Ended
     * [byHand], its list does not start a drive again until chosen again (or a while later); ended
     * by itself (the music stopped a long while: a long stop on the way), playing it on goes on.
     */
    fun stop(keep: Boolean = true, byHand: Boolean = true) {
        val live = _live.value ?: return
        _live.value = null
        app.stopService(Intent(app, RoadService::class.java))
        val list = listFile
        listFile = null
        endedFor = list?.absolutePath?.takeIf { byHand }
        endedAt = System.currentTimeMillis()
        val pending = pendingWay(live, list, byHand)
        // On disk before anything else: when the app is being closed there is no time for the rest.
        runCatching { synchronized(pendingDir.path.intern()) { pending.write(pendingDir) } }.onFailure { android.util.Log.w("Road", "way made not written", it) }
        whileFinishing { finish(pending) }
        follow?.let { f ->
            // Arrived: its list is a list like any other, played again it follows no road.
            if (f.arrived && list != null) RoadLists.delete(list)
        }
        if (!keep) return
        val tracks: List<String>
        val tones: List<Tone?>
        val points: List<RoutePoint>
        val km: Float
        synchronized(lock) {
            tracks = heard.toList()
            tones = heardTones.toList()
            points = route.toList()
            km = (sense.distanceMeters / 1000.0).toFloat()
        }
        val minutes = ((System.currentTimeMillis() - live.startMs) / 60_000L).toInt()
        // A drive with its own list: that list is it (already kept as it went); else the tracks heard.
        if (list == null && tracks.size < 2) return
        if (list != null && (!live.keepRoute || points.size < 2)) return
        val name = if (list != null) list.nameWithoutExtension + " · " + nameOf(live.startMs, minutes, km).substringAfter(" · ") else nameOf(live.startMs, minutes, km)
        whileFinishing {
            withContext(Dispatchers.IO) {
                if (list == null) runCatching {
                    val items = com.sadurni.attacca.library.MediaItems.fromFiles(tracks.map { java.io.File(it) })
                    com.sadurni.attacca.library.UserLists.save(com.sadurni.attacca.library.UserLists.freeFileFor(name), items)
                }
                if (live.keepRoute && points.size >= 2) {
                    runCatching {
                        RouteDrawing.draw(points, tones, name)?.let { bmp ->
                            com.sadurni.attacca.ui.art.ArtStore.keep(app, bmp, name, null, null)
                            bmp.recycle()
                        }
                    }
                }
            }
            android.widget.Toast.makeText(app, app.getString(R.string.road_kept, name), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private val pendingDir get() = java.io.File(app.filesDir, "routes/pending")

    private val finishingNow = java.util.concurrent.atomic.AtomicInteger()

    /** What a drive that ended leaves is still being kept: the process should not end yet. */
    val finishing: Boolean get() = finishingNow.get() > 0

    private fun whileFinishing(work: suspend () -> Unit) {
        finishingNow.incrementAndGet()
        app.appScope.launch { try { work() } finally { finishingNow.decrementAndGet() } }
    }

    private fun pendingWay(live: Live, list: java.io.File?, byHand: Boolean) = PendingWay(
        startMs = live.startMs,
        travel = travel,
        keep = keepWay,
        // The route made (most of it, up to here) is a usual one a little more.
        counted = follow?.possible?.maxByOrNull { it.withM }?.takeIf { it.withM >= it.follow.lengthM * 0.5 }?.id,
        goesOn = goesOn,
        list = list?.absolutePath,
        byHand = byHand,
        way = synchronized(lock) { way.toList() },
    )

    private var writtenAt = 0L

    /** Now and then on the way: the way made so far goes to disk, should the app end without a word. */
    fun keepSafe() {
        val live = _live.value ?: return
        val now = System.currentTimeMillis()
        if (!keepWay || now - writtenAt < SAFE_MS) return
        writtenAt = now
        val pending = pendingWay(live, listFile, byHand = false)
        app.appScope.launch(Dispatchers.IO) {
            synchronized(pendingDir.path.intern()) {
                // (Ended meanwhile: what the end wrote is the good one.)
                if (_live.value?.startMs == live.startMs) runCatching { pending.write(pendingDir) }
            }
        }
    }

    private suspend fun finish(p: PendingWay) {
        val list = p.list?.let { java.io.File(it) }
        val kept = withContext(Dispatchers.IO) {
            if (p.way.isNotEmpty()) {
                if (p.counted != null) SavedRoutes.travelled(app, p.counted, list, p.way.first().timeMs)
                if (p.keep) SavedRoutes.keepMade(app, p.way, p.travel, wayName(p.travel, p.startMs), list, p.goesOn) else null
            } else null
        }
        synchronized(pendingDir.path.intern()) { p.file(pendingDir).delete() }
        val part = kept?.takeIf { !it.replaced }?.route?.file ?: p.goesOn
        if (!p.byHand && p.way.isNotEmpty()) synchronized(lock) {
            if (_live.value == null) unfinished = Unfinished(p.way, part, p.travel, p.way.last().timeMs)
            // (The trip went on already, while its first part was being kept.)
            else if (way.firstOrNull()?.timeMs == p.way.first().timeMs) goesOn = part
        }
        android.util.Log.d("Road", "way made: ${p.way.size} points, ${if (kept == null) "not a route of its own" else if (kept.replaced) "took a kept route's place" else "a new route"}")
        if (kept != null) android.widget.Toast.makeText(app, app.getString(if (kept.replaced) R.string.routes_made_again else R.string.routes_made, kept.route.name), android.widget.Toast.LENGTH_LONG).show()
    }

    /** The ways made that the last time was no time to keep. Called once, as the app starts. */
    fun finishPending() {
        whileFinishing {
            val left = withContext(Dispatchers.IO) {
                PendingWay.all(pendingDir).mapNotNull { f -> PendingWay.read(f) ?: null.also { f.delete() } }
            }
            for (p in left) {
                if (_live.value?.startMs == p.startMs) continue
                // A trip cut short may go on right away.
                if (!p.byHand && p.way.isNotEmpty()) synchronized(lock) { if (way.isEmpty()) unfinished = Unfinished(p.way, p.goesOn, p.travel, p.way.last().timeMs) }
                finish(p)
            }
        }
    }

    /** A new drive's list name: "On the road · On foot · 29 Nov" (a followed route: its name). */
    fun listName(nowMs: Long = System.currentTimeMillis()): String {
        chosenName()?.let { return it }
        val date = android.text.format.DateFormat.format(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "d MMM"), nowMs).toString()
        // How it goes, to tell walks, rides and drives apart among the lists.
        val how = app.getString(when (travel) {
            Travel.FOOT -> R.string.route_travel_foot
            Travel.BIKE -> R.string.route_travel_bike
            Travel.CAR -> R.string.route_travel_car
        })
        return app.getString(R.string.road_title) + " · " + how + " · " + date
    }

    /** The name of the route chosen for the drive, or the first two of them; null when none is. */
    private fun chosenName(): String? = follow?.chosen?.mapNotNull { it.plan.name }?.takeIf { it.isNotEmpty() }?.let { n ->
        n.take(2).joinToString(" – ") + if (n.size > 2) "…" else ""
    }

    /** The choices a road list keeps, as they are now. */
    fun choicesNow(): RoadLists.Choices = RoadLists.Choices(
        weather = _live.value?.weather ?: lastWeather,
        character = _live.value?.character ?: character,
        keepRoute = _live.value?.keepRoute ?: keepRoute,
        travel = travel,
        moods = moods,
        strictMoods = strictMoods,
        families = families,
        albumsFrom = albumsFrom,
        seed = seed,
        routes = routes,
        knowRoutes = knowRoutes,
    )

    /** The drive's list was made ([file]): kept with its choices (its routes until they end). */
    fun madeList(file: java.io.File) {
        listFile = file
        endedFor = null
        RoadLists.write(file, choicesNow())
        val chosen = routes
        if (chosen.isNotEmpty()) app.appScope.launch(Dispatchers.IO) { SavedRoutes.chosenFor(app, chosen, file) }
    }

    /**
     * The playing list changed to [source] (or plays again): a road list goes on with its drive and
     * its choices; another list ends the drive under way (its list is kept as it is).
     */
    fun onListChanged(source: com.sadurni.attacca.library.ListSource?, chosen: Boolean) {
        val file = (source as? com.sadurni.attacca.library.ListSource.Playlist)?.let { java.io.File(it.path) }
        val list = listFile
        if (active) {
            if (list != null && file?.absolutePath != list.absolutePath) stop()
            return
        }
        // (Ended by hand a while ago, another day's outing: it goes on again too.)
        if (chosen || System.currentTimeMillis() - endedAt > ENDED_FOR_MS) endedFor = null
        if (file == null || !RoadLists.isRoadList(file) || endedFor == file.absolutePath) return
        // Only while it plays (a list restored when the app opens does not start a drive).
        if (app.extras.value?.isPlayingNow() != true) return
        val c = RoadLists.read(file) ?: return
        character = c.character
        keepRoute = c.keepRoute
        chosenTravel = c.travel
        knowRoutes = c.knowRoutes
        start(c.weather, c.moods, c.families, albums = c.albumsFrom, strictMoods = c.strictMoods, seed = c.seed)
        listFile = file
        endedFor = null
        // A trip along chosen routes goes on along them.
        routes = c.routes
        if (c.routes.isNotEmpty()) _live.value?.let { readRoutes(c.routes, it.startMs) }
    }

    /** The weather or the character changed on the way: a road list keeps them. */
    private fun keepChoices() {
        val f = listFile ?: return
        if (RoadLists.isRoadList(f)) RoadLists.write(f, choicesNow())
    }

    /** "On the road · 29 Nov · 2 h 10 min · 186 km". */
    fun nameOf(startMs: Long, minutes: Int, km: Float): String {
        val date = android.text.format.DateFormat.format(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "d MMM"), startMs).toString()
        val time = if (minutes >= 60) app.getString(R.string.road_hours_minutes, minutes / 60, minutes % 60) else app.getString(R.string.road_minutes, minutes)
        val parts = listOfNotNull(chosenName() ?: app.getString(R.string.road_title), date, time, if (km >= 1f) app.getString(R.string.road_km, km.toInt()) else null)
        return parts.joinToString(" · ")
    }

    /** The name a way made is kept with: "On foot · 29 Dec". */
    private fun wayName(how: Travel, startMs: Long): String {
        val date = android.text.format.DateFormat.format(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "d MMM"), startMs)
        val by = app.getString(when (how) {
            Travel.FOOT -> R.string.route_travel_foot
            Travel.BIKE -> R.string.route_travel_bike
            Travel.CAR -> R.string.route_travel_car
        })
        return "$by · $date"
    }

    /** What the way is now, for the list box and the notification: "Motorway · dusk · 1 h 20 min · 86 km". */
    fun summary(live: Live, nowMs: Long = System.currentTimeMillis()): String {
        val minutes = ((nowMs - live.startMs) / 60_000L).toInt()
        val route = follow
        // The route taken, or how many it may be.
        val which = route?.possible?.takeIf { it.isNotEmpty() }?.let { it.singleOrNull()?.plan?.name ?: app.getString(R.string.road_possible, it.size) }
        if (route != null && route.chosen.isNotEmpty() && (route.possible.isEmpty() || route.possible.any { it.chosen })) {
            // Routes chosen: what is left of them (of the shortest and the longest that may be).
            val left = route.leftM
            val where = when {
                route.arrived -> app.getString(R.string.road_arrived)
                left == null -> app.getString(R.string.road_off_route)
                else -> {
                    fun km(m: Double) = String.format(java.util.Locale.getDefault(), "%.1f", m / 1000.0)
                    fun time(m: Double): String {
                        val min = (m / (paceKmh(live.state) / 3.6) / 60.0).toInt()
                        return if (min >= 60) app.getString(R.string.road_hours_minutes, min / 60, min % 60) else app.getString(R.string.road_minutes, min)
                    }
                    val near = left.start
                    val far = left.endInclusive
                    if (km(near) == km(far) || route.leftToArrivalM != null) app.getString(R.string.road_left, km(far), time(far))
                    else app.getString(R.string.road_left, km(near) + "–" + km(far), time(near) + " – " + time(far))
                }
            }
            return listOfNotNull(which ?: chosenName(), where).joinToString(" · ")
        }
        val kind = if (!live.located) app.getString(R.string.road_no_location) else app.getString(kindName(live.state.kind))
        val time = if (minutes >= 60) app.getString(R.string.road_hours_minutes, minutes / 60, minutes % 60) else app.getString(R.string.road_minutes, minutes)
        return listOfNotNull(
            kind,
            app.getString(dayName(live.day)),
            time,
            live.state.distanceKm.takeIf { it >= 1f }?.let { app.getString(R.string.road_km, it.toInt()) },
            which,
        ).joinToString(" · ")
    }

    companion object {
        /** How long the progress along a route is looked at for its pace, nanoseconds. */
        private const val PROGRESS_NS = 60_000_000_000L

        /** The way made is kept a point every so many metres; a trip goes on after a stop this long and this near where it stopped. */
        private const val WAY_STEP_M = 8.0

        /** The way made goes to disk this often. */
        private const val SAFE_MS = 60_000L

        /** The likeliest routes drawn at once in the views. */
        private const val MAP_ROUTES = 24
        private const val GOES_ON_MS = 6 * 3_600_000L
        private const val GOES_ON_M = 500.0
        const val PREFS = "road"
        private const val ROUTE_STEP_M = 40.0
        private const val ENDED_FOR_MS = 30 * 60_000L

        /** A followed route: the stretch ahead read for this long (a song), and the last song when this much is left. */
        private const val AHEAD_MS = 240_000L
        private const val LAST_SONG_MS = 360_000L
        private const val LAST_ALBUM_MS = 4_000_000L
        private const val END_SLACK_MS = 30_000L

        fun kindName(kind: RoadKind): Int = when (kind) {
            RoadKind.STOPPED -> R.string.road_kind_stopped
            RoadKind.JAM -> R.string.road_kind_jam
            RoadKind.TOWN -> R.string.road_kind_town
            RoadKind.ROAD -> R.string.road_kind_road
            RoadKind.MOTORWAY -> R.string.road_kind_motorway
            RoadKind.WINDING -> R.string.road_kind_winding
            RoadKind.MOUNTAIN -> R.string.road_kind_mountain
            RoadKind.STROLL -> R.string.road_kind_stroll
            RoadKind.WALK -> R.string.road_kind_walk
            RoadKind.BRISK -> R.string.road_kind_brisk
            RoadKind.EASY -> R.string.road_kind_easy
            RoadKind.RIDE -> R.string.road_kind_ride
            RoadKind.FAST -> R.string.road_kind_fast
            RoadKind.CLIMB -> R.string.road_kind_climb
            RoadKind.DESCENT -> R.string.road_kind_descent
        }

        fun dayName(day: DayPart): Int = when (day) {
            DayPart.NIGHT -> R.string.road_day_night
            DayPart.DAWN -> R.string.road_day_dawn
            DayPart.DAY -> R.string.road_day_day
            DayPart.DUSK -> R.string.road_day_dusk
        }

        fun weatherName(w: Weather): Int = when (w) {
            Weather.ANY -> R.string.road_weather_any
            Weather.SUNNY -> R.string.road_weather_sunny
            Weather.CLOUDY -> R.string.road_weather_cloudy
            Weather.RAIN -> R.string.road_weather_rain
            Weather.STORM -> R.string.road_weather_storm
            Weather.FOG -> R.string.road_weather_fog
            Weather.SNOW -> R.string.road_weather_snow
        }
    }
}
