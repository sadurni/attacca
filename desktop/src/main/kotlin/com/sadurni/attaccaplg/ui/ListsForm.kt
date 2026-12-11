package com.sadurni.attaccaplg.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sadurni.attacca.chain.ChainFilters
import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.chain.VoiceFilter
import com.sadurni.attacca.library.InclusionMode
import com.sadurni.attaccaplg.DEFAULT_COUNT
import com.sadurni.attaccaplg.DEFAULT_MINUTES_MAX
import com.sadurni.attaccaplg.DEFAULT_MINUTES_MIN
import com.sadurni.attaccaplg.export.PathMapping
import com.sadurni.attaccaplg.export.PlaylistFormat
import com.sadurni.attaccaplg.export.PlaylistWriter
import com.sadurni.attaccaplg.generate.Inclusions
import com.sadurni.attaccaplg.generate.Library
import com.sadurni.attaccaplg.generate.Playlist
import java.io.File
import kotlin.random.Random

enum class ListKind { FILTERS, TEMPLATE, AUTO, SEED, MORE, REORDER }

/** A list made, with what the window shows of it. */
class MadeList(val playlist: Playlist, val links: Double, val durationMs: Long)

/** The Lists page's choices and results (kept while moving between pages). */
class ListsForm(private val prefs: Prefs) {
    var kind by mutableStateOf(ListKind.FILTERS)

    // Filters.
    var moods by mutableStateOf(emptySet<Mood>())
    var families by mutableStateOf(emptySet<Int>())
    var artist by mutableStateOf("")
    var genre by mutableStateOf("")
    var yearFrom by mutableStateOf("")
    var yearTo by mutableStateOf("")
    var bpmMin by mutableStateOf("")
    var bpmMax by mutableStateOf("")
    var minutesMin by mutableStateOf(DEFAULT_MINUTES_MIN.toString())
    var minutesMax by mutableStateOf(DEFAULT_MINUTES_MAX.toString())
    var energy by mutableStateOf(0f..100f)
    var positivity by mutableStateOf(0f..100f)
    var voice by mutableStateOf(VoiceFilter.ANY)
    var onlyIncluded by mutableStateOf(false)
    var live by mutableStateOf(com.sadurni.attaccaplg.generate.LiveChoice.entries.firstOrNull { it.name == prefs["live"] } ?: com.sadurni.attaccaplg.generate.LiveChoice.ANY)

    // Per kind.
    var name by mutableStateOf("")
    var count by mutableStateOf(DEFAULT_COUNT.toString())
    // The list's length in minutes (empty: any); with the tracks, both met as far as the tracks allow.
    var length by mutableStateOf("")
    var start by mutableStateOf<String?>(null)
    var template by mutableStateOf("{mood}_{family}")
    var minTracks by mutableStateOf("8")
    var seed by mutableStateOf<String?>(null)
    var seedCount by mutableStateOf(DEFAULT_COUNT.toString())
    var sameMood by mutableStateOf(true)
    var sameFamily by mutableStateOf(false)
    var playlist by mutableStateOf<File?>(null)
    var moreKind by mutableStateOf(Library.MoreKind.RISE_AND_FALL)
    var second by mutableStateOf<String?>(null)
    var minutes by mutableStateOf("60")
    var likeList by mutableStateOf<File?>(null)

    // From a picture: how (MOSAIC, GLASS, WINDOW, PHOTOS, SCORE), the picture or photos, how closely, the mosaic's way.
    var pictureMode by mutableStateOf("MOSAIC")
    // The whole picture's style (an ArtStyle's name; AUTO: each song its own).
    var pictureStyle by mutableStateOf("WATERCOLOUR")
    var pictureFiles by mutableStateOf<List<File>>(emptyList())
    var fidelity by mutableStateOf(0.6f)
    var reading by mutableStateOf(false)

    // Whole albums from this playlist instead of single songs (the kinds that follow a tone); null: songs.
    var albumsFrom by mutableStateOf<File?>(null)

    // From a text: the text, part by part (else the whole of it), and whether Art-tacca paints each part.
    var textBody by mutableStateOf("")
    var textParts by mutableStateOf(true)
    var textPaint by mutableStateOf(true)

    // For a route: the GPX file, the weather expected and how the music meets the road.
    var routeFile by mutableStateOf<File?>(null)
    var routeWeather by mutableStateOf(com.sadurni.attacca.road.Weather.ANY)
    var routeCharacter by mutableStateOf(com.sadurni.attacca.road.RoadCharacter.ACCOMPANY)
    var routeTravel by mutableStateOf<com.sadurni.attacca.road.Travel?>(null)

    // Output (remembered).
    var format by mutableStateOf(PlaylistFormat.entries.firstOrNull { it.name == prefs["format"] } ?: PlaylistFormat.M3U8)
    var outDir by mutableStateOf(prefs["out_dir"] ?: File(System.getProperty("user.home"), "Music/Playlists").path)
    var pathTo by mutableStateOf(prefs["path_to"].orEmpty())
    var spacing by mutableStateOf(prefs["spacing"]?.toIntOrNull() ?: 4)

    // Results.
    var made by mutableStateOf<List<MadeList>>(emptyList())
    var note by mutableStateOf<String?>(null)
    var saved by mutableStateOf<File?>(null)
    var expanded by mutableStateOf<String?>(null)

    fun remember() {
        prefs["format"] = format.name
        prefs["out_dir"] = outDir
        prefs["path_to"] = pathTo
        prefs["spacing"] = spacing.toString()
        prefs["live"] = live.name
    }

    fun libraryChanged(library: Library?) {
        val families = library?.generator?.classification?.familyNames?.size ?: 0
        this.families = this.families.filter { it < families }.toSet()
        if (library == null) made = emptyList()
    }

    /** A picture's (or text's) list: songs, or whole albums from [albumsFrom] when chosen. */
    private fun pictureOrAlbums(library: Library, name: String, energies: List<Float>, positivities: List<Float>, filters: com.sadurni.attacca.chain.ChainFilters, spacing: Int): Playlist? {
        val f = albumsFrom ?: return library.picture(name, energies, positivities, fidelity, filters, spacing)
        val pool = library.albumPool(f, filters).ifEmpty { error(tr("No whole albums in that list", "No hay álbumes enteros en esa lista")) }
        return library.pictureAlbums(name, pool, energies, positivities, fidelity, spacing)
    }

    fun filtersInUse(): Boolean = moods.isNotEmpty() || families.isNotEmpty() || artist.isNotBlank() || genre.isNotBlank() ||
        yearFrom.isNotBlank() || yearTo.isNotBlank() || bpmMin.isNotBlank() || bpmMax.isNotBlank() ||
        minutesMin != DEFAULT_MINUTES_MIN.toString() || minutesMax != DEFAULT_MINUTES_MAX.toString() ||
        energy != 0f..100f || positivity != 0f..100f || voice != VoiceFilter.ANY || onlyIncluded

    fun clearFilters() {
        moods = emptySet()
        families = emptySet()
        artist = ""
        genre = ""
        yearFrom = ""
        yearTo = ""
        bpmMin = ""
        bpmMax = ""
        minutesMin = DEFAULT_MINUTES_MIN.toString()
        minutesMax = DEFAULT_MINUTES_MAX.toString()
        energy = 0f..100f
        positivity = 0f..100f
        voice = VoiceFilter.ANY
        onlyIncluded = false
    }

    private fun filters(library: Library, inclusionList: String?, inclusionMode: InclusionMode): ChainFilters {
        fun range(r: ClosedFloatingPointRange<Float>, a: Boolean) =
            (if (a) r.start else r.endInclusive).takeIf { r != 0f..100f }?.div(100f)
        return ChainFilters(
            moods = moods.takeIf { it.isNotEmpty() },
            families = families.takeIf { it.isNotEmpty() },
            artist = artist.trim().ifEmpty { null },
            genre = genre.trim().ifEmpty { null },
            yearFrom = yearFrom.trim().toIntOrNull(),
            yearTo = yearTo.trim().toIntOrNull(),
            bpmMin = bpmMin.trim().toIntOrNull(),
            bpmMax = bpmMax.trim().toIntOrNull(),
            durationMinS = minutesMin.trim().toIntOrNull()?.takeIf { it > 0 }?.times(60),
            durationMaxS = minutesMax.trim().toIntOrNull()?.times(60),
            energyMin = range(energy, true),
            energyMax = range(energy, false),
            positivityMin = range(positivity, true),
            positivityMax = range(positivity, false),
            voice = voice,
            inclusion = if (onlyIncluded && inclusionList != null) {
                Inclusions.inclusion(File(inclusionList), inclusionMode, library)
            } else {
                null
            },
            // Live tracks as chosen (the tracks a list starts from or goes to always stay).
            excluded = library.liveLeftOut(live, listOfNotNull(seed, second, start)),
        )
    }

    /** How many tracks the fitted filters left to choose from (shown until the filters change). */
    var fitted by mutableStateOf<Int?>(null)

    /**
     * Sets year, BPM, energy, positivity and voice around the seed's own, as tight as they can be
     * while leaving 10 times the tracks asked for (at least twice); the rest stays as chosen.
     */
    fun fitToSeed(library: Library, inclusionList: String?, inclusionMode: InclusionMode) {
        val index = seed?.let(library::indexOf) ?: return
        val count = seedCount.trim().toIntOrNull() ?: DEFAULT_COUNT
        val fit = library.generator.fitToSeed(index, filters(library, inclusionList, inclusionMode), sameMood, sameFamily, count)
        val f = fit.filters
        yearFrom = f.yearFrom?.toString().orEmpty()
        yearTo = f.yearTo?.toString().orEmpty()
        bpmMin = f.bpmMin?.toString().orEmpty()
        bpmMax = f.bpmMax?.toString().orEmpty()
        energy = Math.round((f.energyMin ?: 0f) * 100).toFloat()..Math.round((f.energyMax ?: 1f) * 100).toFloat()
        positivity = Math.round((f.positivityMin ?: 0f) * 100).toFloat()..Math.round((f.positivityMax ?: 1f) * 100).toFloat()
        voice = f.voice
        fitted = fit.available
    }

    /** Makes the lists the form asks for (not written yet). Blocking. */
    fun make(library: Library, inclusionList: String?, inclusionMode: InclusionMode) {
        val filters = filters(library, inclusionList, inclusionMode)
        val length = length.trim().toIntOrNull()?.coerceIn(0, 6000) ?: 0
        val count = count.trim().toIntOrNull()?.takeIf { it > 0 }
        var note: String? = null
        val lists: List<Playlist> = when (kind) {
            ListKind.FILTERS -> {
                val title = name.trim().ifEmpty {
                    listOfNotNull(
                        filters.moods?.joinToString("-") { it.name.lowercase() },
                        filters.families?.joinToString("-") { library.familyName(it) },
                        filters.genre, filters.artist,
                    ).joinToString("_").ifBlank { "playlist" }
                }
                listOfNotNull(library.filtered(title, filters, spacing, count, start, Random.Default, length))
            }
            ListKind.TEMPLATE -> library.byTemplate(template, filters, spacing, count, Random.Default, length)
            ListKind.AUTO -> library.automatic(filters, spacing, count, minTracks.trim().toIntOrNull() ?: 8, length)
            ListKind.SEED -> {
                val track = seed?.let(library.byPath::get) ?: error(tr("choose a track", "elige una pista"))
                listOfNotNull(library.fromSeed(track, filters, sameMood, sameFamily, seedCount.trim().toIntOrNull() ?: if (length > 0) 0 else DEFAULT_COUNT, spacing, length))
            }
            ListKind.MORE -> {
                val track = seed?.let(library.byPath::get)
                if (moreKind.needsTrack && track == null) error(tr("choose a track", "elige una pista"))
                val other = second?.let(library.byPath::get)
                if (moreKind == Library.MoreKind.BRIDGE && other == null) error(tr("choose where the bridge goes", "elige adónde va el puente"))
                val list = likeList?.let { f -> Inclusions.readPlaylist(f).map { it.first } }
                if (moreKind == Library.MoreKind.LIKE && list == null) error(tr("choose a playlist", "elige una lista"))
                if (moreKind == Library.MoreKind.TEXT) {
                    if (textBody.isBlank()) error(tr("The text has no words to read", "El texto no tiene palabras que leer"))
                    val reading = com.sadurni.attacca.text.TextReader.read(
                        textBody, count ?: DEFAULT_COUNT,
                        if (textParts) com.sadurni.attacca.text.TextReader.Mode.PARTS else com.sadurni.attacca.text.TextReader.Mode.WHOLE,
                        com.sadurni.attaccaplg.ui.Lang.code,
                    ) ?: error(tr("The text has no words to read", "El texto no tiene palabras que leer"))
                    val listName = name.trim().ifEmpty { com.sadurni.attacca.text.TextReader.nameOf(textBody) }
                    val prepared = com.sadurni.attaccaplg.ui.art.PictureJobsDesk.prepareText(reading, listName, textPaint && textParts)
                        ?: error(tr("The text has no words to read", "El texto no tiene palabras que leer"))
                    val made = pictureOrAlbums(library, prepared.name, prepared.energies, prepared.positivities, filters, spacing)
                    // Its parts painted along the list: the painting knows its tracks (as the player has them).
                    if (made != null && prepared.jobId != null) {
                        com.sadurni.attaccaplg.ui.art.PictureJobsDesk.bind(prepared.jobId, made.paths.map { p -> library.root?.let { File(it, p).path } ?: p }, library.madeAlbums)
                    }
                    listOfNotNull(made)
                } else if (moreKind == Library.MoreKind.ROUTE) {
                    val file = routeFile ?: error(tr("choose a route", "elige una ruta"))
                    val plan = runCatching { com.sadurni.attacca.road.RoutePlan.parse(file.readText(), routeTravel) }.getOrNull()
                        ?: error(tr("The route could not be read", "No se ha podido leer la ruta"))
                    // A recorded trip at its own time; a planned route from now.
                    val depart = if (plan.timed) plan.fixes.first().timeMs else System.currentTimeMillis()
                    val minutes = (plan.durationMs / 60_000L).toInt()
                    val time = if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
                    val listName = name.trim().ifEmpty { listOf(plan.name ?: file.nameWithoutExtension, time, "${plan.distanceKm.toInt()} km").joinToString(" · ") }
                    val pool = albumsFrom?.let { library.albumPool(it, filters) }
                    if (pool != null && pool.isEmpty()) error(tr("No whole albums in that list", "No hay álbumes enteros en esa lista"))
                    listOfNotNull(
                        if (pool != null) library.routeAlbums(listName, pool, plan, depart, routeWeather, routeCharacter, fidelity, spacing)
                        else library.route(listName, plan, depart, routeWeather, routeCharacter, fidelity, filters, spacing),
                    )
                } else if (moreKind == Library.MoreKind.PICTURE) {
                    if (pictureFiles.isEmpty()) error(tr("choose a picture", "elige una imagen"))
                    val mode = when (pictureMode) {
                        "PHOTOS" -> com.sadurni.attaccaplg.ui.art.PictureJobsDesk.Mode.PHOTOS
                        "SCORE" -> com.sadurni.attaccaplg.ui.art.PictureJobsDesk.Mode.WHOLE
                        else -> com.sadurni.attaccaplg.ui.art.PictureJobsDesk.Mode.MOSAIC
                    }
                    val prepared = com.sadurni.attaccaplg.ui.art.PictureJobsDesk.prepare(mode, pictureFiles, count ?: DEFAULT_COUNT, reading, pictureMode == "GLASS", pictureStyle.takeIf { it != "AUTO" } ?: "", window = pictureMode == "WINDOW")
                        ?: error(tr("the picture could not be read", "no se ha podido leer la imagen"))
                    val made = pictureOrAlbums(library, prepared.name, prepared.energies, prepared.positivities, filters, spacing)
                    // A mosaic or photos: the painting along the list knows its tracks (as the player has them).
                    if (made != null && prepared.jobId != null) {
                        com.sadurni.attaccaplg.ui.art.PictureJobsDesk.bind(prepared.jobId, made.paths.map { p -> library.root?.let { File(it, p).path } ?: p }, library.madeAlbums)
                    }
                    listOfNotNull(made)
                } else listOfNotNull(
                    // An energy curve of whole albums, when asked for.
                    albumsFrom?.takeIf { moreKind in setOf(Library.MoreKind.RISE_AND_FALL, Library.MoreKind.WARM_UP, Library.MoreKind.WIND_DOWN) }?.let { f ->
                        val pool = library.albumPool(f, filters).ifEmpty { error(tr("No whole albums in that list", "No hay álbumes enteros en esa lista")) }
                        library.curveAlbums(moreKind, pool, count ?: DEFAULT_COUNT, spacing)
                    } ?: library.more(moreKind, track, other, minutes.trim().toIntOrNull() ?: 60, list, filters, count ?: if (length > 0) 0 else DEFAULT_COUNT, spacing, length),
                )
            }
            ListKind.REORDER -> {
                val file = playlist ?: error(tr("choose a playlist", "elige una lista"))
                val result = library.reorder(name.trim().ifEmpty { file.nameWithoutExtension + "_chained" }, Inclusions.readPlaylist(file), start, spacing)
                note = tr(
                    "${result.playlist.paths.size} tracks placed, ${result.unmatched.size} not in the library, ${result.duplicates} repeated.",
                    "${result.playlist.paths.size} pistas colocadas, ${result.unmatched.size} que no están en la biblioteca, ${result.duplicates} repetidas.",
                ) + result.unmatched.take(5).joinToString("") { "\n  " + it }
                listOf(result.playlist)
            }
        }.filter { it.paths.isNotEmpty() }
        if (lists.isEmpty() && note == null) note = tr("No tracks pass those filters.", "Ninguna pista pasa esos filtros.")
        made = lists.map { list ->
            MadeList(list, library.links(list), list.paths.sumOf { p -> library.byPath[p]?.let { it.audioEndMs - it.audioStartMs }?.takeIf { it > 0 } ?: library.byPath[p]?.durationMs ?: 0 })
        }
        this.note = note
        saved = null
        expanded = made.singleOrNull()?.playlist?.name
    }

    /** Writes the lists made to the output folder. Returns how many. Blocking. */
    fun save(library: Library): Int {
        remember()
        val folder = File(outDir)
        val mapping = PathMapping(library.root, pathTo.trim().ifEmpty { null })
        for (m in made) PlaylistWriter.write(m.playlist, library.byPath, format, mapping, folder)
        saved = folder
        return made.size
    }
}
