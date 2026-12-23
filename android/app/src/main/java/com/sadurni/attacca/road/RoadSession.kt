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

    /** Starts a drive (the location service with it); a drive under way goes on with these choices. */
    /** A GPX route followed live (each next song for the stretch ahead), or null: the road as it comes. */
    @Volatile var follow: RouteFollow? = null
        private set

    /** How the drive goes: a followed route's, else as chosen (on foot, by bike, by car). */
    val travel: Travel get() = follow?.plan?.travel ?: chosenTravel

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

    fun start(
        weather: Weather,
        moods: Set<com.sadurni.attacca.chain.Mood>? = null,
        families: Set<Int>? = null,
        along: RoutePlan? = null,
        albums: String? = null,
        strictMoods: Boolean = false,
        seed: String? = null,
    ) {
        lastWeather = weather
        if (_live.value == null) albumsFrom = albums
        if (_live.value == null) follow = along?.let { RouteFollow(it) }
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
        }
        val now = System.currentTimeMillis()
        _live.value = Live(now, weather, character, keepRoute, sense.state(now), dayNow(now), located = false, tone = null)
        startService()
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
        val target = if (route != null && (route.onRoute || route.at < 0)) {
            // A route followed: the stretch a song ahead, at the real pace (the usual one before it is known).
            val stretch = route.ahead(AHEAD_MS, paceKmh(state), startsInMs)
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

    /** Whether a followed route's end has been reached (no more songs are added). */
    val arrived: Boolean get() = follow?.arrived == true

    /**
     * A followed route about to end: how long the next song should be to end with it (the time left
     * after the playing one's [playingLeftMs]); 0 when it is not the last one.
     */
    fun arrivalWantMs(playingLeftMs: Long): Long {
        val route = follow ?: return 0L
        if (!route.onRoute) return 0L
        val state = synchronized(lock) { sense.state(System.currentTimeMillis()) }
        val leftMs = (route.leftM / (paceKmh(state) / 3.6) * 1000).toLong() - playingLeftMs
        // (Whole albums: the last one is chosen with more time left.)
        val last = if (albumsFrom != null) LAST_ALBUM_MS else LAST_SONG_MS
        return if (leftMs in 1..last) leftMs.coerceAtLeast(60_000L) else 0L
    }

    /** Whether a followed route ends with the playing song (what is left of it within [playingLeftMs] and a little): no song after it. */
    fun endsWith(playingLeftMs: Long): Boolean {
        val route = follow ?: return false
        if (route.arrived) return true
        if (!route.onRoute) return false
        val state = synchronized(lock) { sense.state(System.currentTimeMillis()) }
        val leftMs = (route.leftM / (paceKmh(state) / 3.6) * 1000).toLong()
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
        app.appScope.launch {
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

    /** A new drive's list name: "On the road · On foot · 29 Nov" (a followed route: its name). */
    fun listName(nowMs: Long = System.currentTimeMillis()): String {
        follow?.plan?.name?.let { return it }
        val date = android.text.format.DateFormat.format(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "d MMM"), nowMs).toString()
        // How it goes, to tell walks, rides and drives apart among the lists.
        val how = app.getString(when (travel) {
            Travel.FOOT -> R.string.route_travel_foot
            Travel.BIKE -> R.string.route_travel_bike
            Travel.CAR -> R.string.route_travel_car
        })
        return app.getString(R.string.road_title) + " · " + how + " · " + date
    }

    /** The choices a road list keeps, as they are now. */
    fun choicesNow(): RoadLists.Choices = RoadLists.Choices(
        weather = _live.value?.weather ?: lastWeather,
        character = _live.value?.character ?: character,
        keepRoute = _live.value?.keepRoute ?: keepRoute,
        travel = chosenTravel,
        moods = moods,
        strictMoods = strictMoods,
        families = families,
        albumsFrom = albumsFrom,
        seed = seed,
    )

    /** The drive's list was made ([file]): kept with its choices (not a followed route's: that one ends). */
    fun madeList(file: java.io.File) {
        listFile = file
        endedFor = null
        if (follow == null) RoadLists.write(file, choicesNow())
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
        start(c.weather, c.moods, c.families, albums = c.albumsFrom, strictMoods = c.strictMoods, seed = c.seed)
        listFile = file
        endedFor = null
    }

    /** The weather or the character changed on the way: a road list keeps them. */
    private fun keepChoices() {
        val f = listFile ?: return
        if (follow == null && RoadLists.isRoadList(f)) RoadLists.write(f, choicesNow())
    }

    /** "On the road · 29 Nov · 2 h 10 min · 186 km". */
    fun nameOf(startMs: Long, minutes: Int, km: Float): String {
        val date = android.text.format.DateFormat.format(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "d MMM"), startMs).toString()
        val time = if (minutes >= 60) app.getString(R.string.road_hours_minutes, minutes / 60, minutes % 60) else app.getString(R.string.road_minutes, minutes)
        val parts = listOfNotNull(follow?.plan?.name ?: app.getString(R.string.road_title), date, time, if (km >= 1f) app.getString(R.string.road_km, km.toInt()) else null)
        return parts.joinToString(" · ")
    }

    /** What the way is now, for the list box and the notification: "Motorway · dusk · 1 h 20 min · 86 km". */
    fun summary(live: Live, nowMs: Long = System.currentTimeMillis()): String {
        val minutes = ((nowMs - live.startMs) / 60_000L).toInt()
        follow?.let { route ->
            // A route followed: what is left of it.
            val where = when {
                route.arrived -> app.getString(R.string.road_arrived)
                route.at >= 0 && !route.onRoute -> app.getString(R.string.road_off_route)
                else -> {
                    val leftMin = (route.leftM / (paceKmh(live.state) / 3.6) / 60.0).toInt()
                    val time = if (leftMin >= 60) app.getString(R.string.road_hours_minutes, leftMin / 60, leftMin % 60) else app.getString(R.string.road_minutes, leftMin)
                    app.getString(R.string.road_left, String.format(java.util.Locale.getDefault(), "%.1f", route.leftM / 1000.0), time)
                }
            }
            return listOfNotNull(route.plan.name, where).joinToString(" · ")
        }
        val kind = if (!live.located) app.getString(R.string.road_no_location) else app.getString(kindName(live.state.kind))
        val time = if (minutes >= 60) app.getString(R.string.road_hours_minutes, minutes / 60, minutes % 60) else app.getString(R.string.road_minutes, minutes)
        return listOfNotNull(
            kind,
            app.getString(dayName(live.day)),
            time,
            live.state.distanceKm.takeIf { it >= 1f }?.let { app.getString(R.string.road_km, it.toInt()) },
        ).joinToString(" · ")
    }

    companion object {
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
