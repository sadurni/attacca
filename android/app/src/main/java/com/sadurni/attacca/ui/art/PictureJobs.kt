package com.sadurni.attacca.ui.art

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.sadurni.attacca.R
import com.sadurni.attacca.art.ArtCover
import com.sadurni.attacca.art.PictureReader
import com.sadurni.attacca.art.PictureTone
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lists made from pictures, and the paintings made along them: a picture read as a score (a list
 * only), a picture in tiles (a mosaic: each track paints its tile) or photos (each photo painted
 * over its tracks). The painting in progress is kept here (its picture, grid, tracks and what is
 * painted), so it goes on where it was when the list is played again.
 */
object PictureJobs {
    enum class Mode { WHOLE, MOSAIC, PHOTOS }

    /**
     * A painting made along a list. For each place in the list: the tile it paints ([order], a
     * mosaic) or the photo ([photoOf]) and which of that photo's passes it is ([passOf] of
     * [passes]); [tracks] the list's tracks, [done] the places already painted.
     */
    class Job(
        val id: String,
        val mode: Mode,
        val cols: Int,
        val rows: Int,
        val order: List<Int>,
        val photos: List<String>,
        val photoOf: List<Int>,
        val passOf: List<Int>,
        val passes: List<Int>,
        val tracks: List<String>,
        val done: Set<Int>,
        val createdMs: Long,
        /** A mosaic in pieces that follow the picture: each piece's outline (0 … 1); empty, a grid. */
        val pieces: List<List<Pair<Float, Float>>> = emptyList(),
        /** A text's parts written out (its "photos"), named [title]; empty for photos. */
        val title: String = "",
        /** The style every song paints it in (an ArtStyle's name); empty: as Art-tacca is set. */
        val style: String = "",
        /** A stained-glass window: each piece's outlines in [pieces] (then [pieces] are outlines, not tiles). */
        val pieceRings: List<List<Int>> = emptyList(),
        /** A stained-glass window: each piece's colour. */
        val colours: List<Int> = emptyList(),
        /** A stained-glass window: each tile's (each song's part's) pieces. */
        val parts: List<List<Int>> = emptyList(),
        /** The picture's main lines (0 … 1), drawn faint on the mosaic before it is painted. */
        val sketch: List<List<Pair<Float, Float>>> = emptyList(),
    ) {
        /** Whether it is a stained-glass window (pieces of one colour each, a few for each song). */
        val isWindow: Boolean get() = parts.isNotEmpty()

        /** Tile [t]'s outlines: its piece, or a window's part's pieces. */
        fun ringsOf(t: Int): List<List<Pair<Float, Float>>> =
            if (isWindow) parts[t].flatMap { p -> pieceRings[p].map { pieces[it] } } else listOf(pieces[t])

        /** Whether the "photos" are a text's parts. */
        val isText: Boolean get() = title.isNotEmpty()

        /** How many tiles or pieces the mosaic has. */
        val tiles: Int get() = if (isWindow) parts.size else if (pieces.isNotEmpty()) pieces.size else cols * rows

        val size: Int get() = if (mode == Mode.MOSAIC) order.size else photoOf.size

        /** The place of [trackId] in the list, or −1. */
        fun placeOf(trackId: String): Int = tracks.indexOf(trackId)

        val finished: Boolean get() = size > 0 && done.size >= size

        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("mode", mode.name).put("cols", cols).put("rows", rows)
            .put("order", JSONArray(order)).put("photos", JSONArray(photos))
            .put("photoOf", JSONArray(photoOf)).put("passOf", JSONArray(passOf)).put("passes", JSONArray(passes))
            .put("tracks", JSONArray(tracks)).put("done", JSONArray(done.sorted())).put("created", createdMs)
            .put("pieces", JSONArray(pieces.map { p -> JSONArray(p.flatMap { listOf(it.first.toDouble(), it.second.toDouble()) }) }))
            .put("title", title)
            .put("style", style)
            .put("pieceRings", JSONArray(pieceRings.map { JSONArray(it) }))
            .put("colours", JSONArray(colours))
            .put("parts", JSONArray(parts.map { JSONArray(it) }))
            .put("sketch", JSONArray(sketch.map { p -> JSONArray(p.flatMap { listOf(it.first.toDouble(), it.second.toDouble()) }) }))

        fun with(tracks: List<String> = this.tracks, done: Set<Int> = this.done) =
            Job(id, mode, cols, rows, order, photos, photoOf, passOf, passes, tracks, done, createdMs, pieces, title, style, pieceRings, colours, parts, sketch)

        /** The style it is painted in, or null: as Art-tacca is set. */
        val paintStyle: com.sadurni.attacca.art.ArtStyle? get() = com.sadurni.attacca.art.ArtStyle.entries.firstOrNull { it.name == style }

        companion object {
            fun of(o: JSONObject): Job {
                fun ints(name: String) = o.optJSONArray(name)?.let { a -> List(a.length()) { a.getInt(it) } } ?: emptyList()
                fun strings(name: String) = o.optJSONArray(name)?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()
                fun intLists(name: String) = o.optJSONArray(name)?.let { all -> List(all.length()) { i -> all.getJSONArray(i).let { a -> List(a.length()) { a.getInt(it) } } } } ?: emptyList()
                fun lines(name: String) = o.optJSONArray(name)?.let { all ->
                    List(all.length()) { i -> all.getJSONArray(i).let { a -> List(a.length() / 2) { k -> a.getDouble(2 * k).toFloat() to a.getDouble(2 * k + 1).toFloat() } } }
                } ?: emptyList()
                return Job(
                    o.getString("id"), Mode.valueOf(o.getString("mode")), o.optInt("cols"), o.optInt("rows"),
                    ints("order"), strings("photos"), ints("photoOf"), ints("passOf"), ints("passes"),
                    strings("tracks"), ints("done").toSet(), o.optLong("created"),
                    lines("pieces"),
                    o.optString("title", ""),
                    o.optString("style", ""),
                    intLists("pieceRings"),
                    ints("colours"),
                    intLists("parts"),
                    lines("sketch"),
                )
            }
        }
    }

    /** What a picture list is made with: the tones, one for each track, its name, and the painting along it (if any). */
    class Prepared(val energies: List<Float>, val positivities: List<Float>, val name: String, val jobId: String?)

    private fun root(context: Context) = File(context.filesDir, "picture_jobs").apply { mkdirs() }

    fun dirOf(context: Context, id: String) = File(root(context), id)

    @Volatile
    private var cached: Job? = null

    /** The painting being made along a list (the last list made from a mosaic or photos), or null. */
    fun current(context: Context): Job? {
        cached?.let { return it }
        val id = runCatching { File(root(context), "current").readText().trim() }.getOrNull() ?: return null
        return runCatching { Job.of(JSONObject(File(dirOf(context, id), "job.json").readText())) }.getOrNull()?.also { cached = it }
    }

    private fun save(context: Context, job: Job) {
        val dir = dirOf(context, job.id).apply { mkdirs() }
        val tmp = File(dir, "job.tmp")
        tmp.writeText(job.toJson().toString())
        tmp.renameTo(File(dir, "job.json"))
        cached = job
    }

    /**
     * The list made from [jobId] has the tracks [ids]: it becomes the painting in progress (any before
     * is dropped). Made of whole albums ([albums]: each place's album size), each place is painted
     * over its album's tracks, one pass each.
     */
    fun bind(context: Context, jobId: String, ids: List<String>, albums: List<Int>? = null) {
        val read = runCatching { Job.of(JSONObject(File(dirOf(context, jobId), "job.json").readText())) }.getOrNull() ?: return
        val pending = if (albums != null) byAlbums(read, albums) else read
        save(context, pending.with(tracks = ids))
        File(root(context), "current").writeText(jobId)
        // Paintings made along older lists are gone (a finished one is in the drawer already).
        root(context).listFiles()?.filter { it.isDirectory && it.name != jobId }?.forEach { it.deleteRecursively() }
    }

    /**
     * [job] with each of its places spread over its album's tracks ([sizes]): a mosaic's tile, or a
     * photo's pass, painted in as many passes as the album has tracks.
     */
    private fun byAlbums(job: Job, sizes: List<Int>): Job {
        val order = ArrayList<Int>()
        val photoOf = ArrayList<Int>()
        val passOf = ArrayList<Int>()
        val passes = ArrayList<Int>()
        for (place in 0 until minOf(job.size, sizes.size)) {
            val k = sizes[place].coerceAtLeast(1)
            repeat(k) { j ->
                if (job.mode == Mode.MOSAIC) {
                    // (A text's part may span songs of its own already: each of them an album now.)
                    order.add(job.order[place])
                    val was = job.passes.getOrElse(place) { 1 }.coerceAtLeast(1)
                    passOf.add(job.passOf.getOrElse(place) { 0 } * k + j)
                    passes.add(was * k)
                } else {
                    photoOf.add(job.photoOf[place])
                    val was = job.passes.getOrElse(place) { 1 }.coerceAtLeast(1)
                    passOf.add(job.passOf.getOrElse(place) { 0 } * k + j)
                    passes.add(was * k)
                }
            }
        }
        return Job(job.id, job.mode, job.cols, job.rows, if (job.mode == Mode.MOSAIC) order else job.order, job.photos, if (job.mode == Mode.MOSAIC) job.photoOf else photoOf, passOf, passes, job.tracks, job.done, job.createdMs, job.pieces, job.title, job.style, job.pieceRings, job.colours, job.parts, job.sketch)
    }

    /** The place [place] of [job] is painted. */
    fun markDone(context: Context, job: Job, place: Int) {
        if (place in job.done) return
        save(context, job.with(done = job.done + place))
    }

    /** The picture of [job] painted at [place]: the mosaic's whole picture, or that place's photo. */
    fun pictureOf(context: Context, job: Job, place: Int): File? = when (job.mode) {
        Mode.MOSAIC -> File(dirOf(context, job.id), "picture.jpg")
        Mode.PHOTOS -> job.photoOf.getOrNull(place)?.let { job.photos.getOrNull(it) }?.let { File(dirOf(context, job.id), it) }
        Mode.WHOLE -> null
    }?.takeIf { it.isFile }

    /** The painting so far of [job] (a mosaic as painted, or a photo's), or null. */
    fun paintingFile(context: Context, job: Job, name: String = "painting.png") = File(dirOf(context, job.id), name)

    /**
     * Reads the pictures [uris] for a list of [count] tracks in [mode]: their tones, and (mosaic,
     * photos) the painting along it kept ready to bind. Null when no picture can be read. Blocking.
     */
    fun prepare(context: Context, mode: Mode, uris: List<Uri>, count: Int, reading: Boolean, glass: Boolean = false, style: String = "", window: Boolean = false): Prepared? {
        if (uris.isEmpty()) return null
        val id = "p" + System.currentTimeMillis()
        val dir = dirOf(context, id).apply { mkdirs() }
        return when (mode) {
            Mode.WHOLE -> {
                val small = readSmall(context, uris.first(), null) ?: return null
                val tones = PictureReader.score(small, count.coerceAtLeast(2))
                dir.deleteRecursively()
                Prepared(tones.map { it.energy }, tones.map { it.positivity }, context.getString(R.string.list_kind_picture), null)
            }
            Mode.MOSAIC -> {
                val small = readSmall(context, uris.first(), File(dir, "picture.jpg")) ?: return null.also { dir.deleteRecursively() }
                val (cols, rows) = PictureReader.gridFor(count.coerceIn(2, MAX_TILES), small.w, small.h)
                val job: Job
                val tones: List<PictureTone>
                val sketch = com.sadurni.attacca.art.PictureSketch.lines(small)
                if (window) {
                    // A stained-glass window: pieces of one colour cut along the picture, a few for each song.
                    val w = com.sadurni.attacca.art.StainedGlass.of(small, count.coerceIn(2, MAX_TILES))
                    tones = com.sadurni.attacca.art.RegionReader.tones(small, w.regions)
                    val order = com.sadurni.attacca.art.RegionReader.path(w.regions, tones)
                    job = Job(id, mode, 0, 0, order, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptySet(), System.currentTimeMillis(), w.rings, style = style, pieceRings = w.pieceRings, colours = w.colours, parts = w.parts)
                    renderWindow(context, job)
                } else if (glass) {
                    // Pieces that follow the picture, as glass: the way from each to a neighbour of like tone.
                    val regions = com.sadurni.attacca.art.PictureRegions.of(small, count.coerceIn(2, MAX_TILES))
                    tones = com.sadurni.attacca.art.RegionReader.tones(small, regions)
                    val order = com.sadurni.attacca.art.RegionReader.path(regions, tones)
                    job = Job(id, mode, 0, 0, order, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptySet(), System.currentTimeMillis(), regions.polygons, style = style, sketch = sketch)
                } else {
                    tones = PictureReader.tones(small, PictureReader.tiles(small, cols, rows))
                    val order = PictureReader.path(cols, rows, reading)
                    job = Job(id, mode, cols, rows, order, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptySet(), System.currentTimeMillis(), style = style, sketch = sketch)
                }
                val order = job.order
                save(context, job)
                cached = null
                val inOrder = order.map { tones[it] }
                val name = titleOf(context, job)
                Prepared(inOrder.map { it.energy }, inOrder.map { it.positivity }, name, id)
            }
            Mode.PHOTOS -> {
                // In the order they were taken (as chosen, when that is not known).
                val dated = uris.mapIndexed { i, u -> Triple(i, u, takenAt(context, u)) }.sortedWith(compareBy({ it.third ?: Long.MAX_VALUE }, { it.first }))
                val photos = ArrayList<String>()
                val smalls = ArrayList<ArtCover>()
                for ((i, u, _) in dated) {
                    val name = "photo_$i.jpg"
                    val small = readSmall(context, u, File(dir, name)) ?: continue
                    photos.add(name)
                    smalls.add(small)
                }
                if (photos.isEmpty()) return null.also { dir.deleteRecursively() }
                // The tracks shared out among the photos, the first ones taking what is left over.
                val total = count.coerceAtLeast(photos.size)
                val each = List(photos.size) { total / photos.size + if (it < total % photos.size) 1 else 0 }
                val photoOf = ArrayList<Int>()
                val passOf = ArrayList<Int>()
                val passes = ArrayList<Int>()
                val tones = ArrayList<PictureTone>()
                for ((p, k) in each.withIndex()) {
                    val score = PictureReader.score(smalls[p], k)
                    repeat(k) { pass ->
                        photoOf.add(p)
                        passOf.add(pass)
                        passes.add(k)
                        tones.add(score[pass])
                    }
                }
                val job = Job(id, mode, 0, 0, emptyList(), photos, photoOf, passOf, passes, emptyList(), emptySet(), System.currentTimeMillis(), style = style)
                save(context, job)
                cached = null
                Prepared(tones.map { it.energy }, tones.map { it.positivity }, context.getString(R.string.list_kind_photos, photos.size), id)
            }
        }
    }

    /**
     * A list from a text: [reading]'s tones, one for each track, and (when [paint]) its parts written
     * out for Art-tacca to paint, each over its tracks as a photo, kept ready to bind. Blocking.
     */
    fun prepareText(context: Context, reading: com.sadurni.attacca.text.TextReading, name: String, paint: Boolean): Prepared? {
        if (reading.tones.isEmpty()) return null
        val energies = reading.tones.map { it.energy }
        val positivities = reading.tones.map { it.positivity }
        if (!paint) return Prepared(energies, positivities, name, null)
        val id = "t" + System.currentTimeMillis()
        val dir = dirOf(context, id).apply { mkdirs() }
        // The whole text on one page as it reads, each part a piece of it: all of it shows faint
        // from the start, the part of the song playing lit and painted over its songs.
        val laid = TextPage.layOut(reading.parts, reading.parts.indices.map { i -> reading.tones[reading.partOf.indexOf(i).coerceAtLeast(0)] })
        runCatching { File(dir, "picture.jpg").outputStream().use { laid.page.compress(Bitmap.CompressFormat.JPEG, 92, it) } }
        runCatching { File(dir, "words_page.png").outputStream().use { laid.words.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        for ((i, r) in laid.rects.withIndex()) {
            // Each part's words alone, for Art-tacca to write over its painting.
            val box = android.graphics.Rect((r.left * laid.words.width).toInt(), (r.top * laid.words.height).toInt(), (r.right * laid.words.width).toInt(), (r.bottom * laid.words.height).toInt())
            box.intersect(0, 0, laid.words.width, laid.words.height)
            val k = minOf(1f, WORDS_SIDE / maxOf(box.width(), box.height()).toFloat())
            val words = Bitmap.createBitmap(maxOf(1, (box.width() * k).toInt()), maxOf(1, (box.height() * k).toInt()), Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(words).drawBitmap(laid.words, box, android.graphics.Rect(0, 0, words.width, words.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            runCatching { File(dir, "words_$i.png").outputStream().use { words.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            words.recycle()
        }
        laid.page.recycle()
        laid.words.recycle()
        val pieces = laid.rects.map { r -> listOf(r.left to r.top, r.right to r.top, r.right to r.bottom, r.left to r.bottom) }
        val job = Job(id, Mode.MOSAIC, 0, 0, reading.partOf, emptyList(), emptyList(), reading.passOf, reading.passes, emptyList(), emptySet(), System.currentTimeMillis(), pieces, title = name)
        save(context, job)
        cached = null
        return Prepared(energies, positivities, name, id)
    }

    /** A mosaic's name: a stained-glass window, pieces following the picture, or a grid. */
    private fun titleOf(context: Context, job: Job): String = when {
        job.isText -> job.title
        job.isWindow -> context.getString(R.string.list_kind_window, job.pieceRings.size)
        job.pieces.isNotEmpty() -> context.getString(R.string.list_kind_glass, job.pieces.size)
        else -> context.getString(R.string.list_kind_mosaic, job.cols, job.rows)
    }

    /** A window's pieces in their colours, as large as its picture, kept as "glass.png": what its songs paint. */
    private fun renderWindow(context: Context, job: Job) {
        val dir = dirOf(context, job.id)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(File(dir, "picture.jpg").path, bounds)
        val w = bounds.outWidth.coerceAtLeast(1)
        val h = bounds.outHeight.coerceAtLeast(1)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        c.drawColor(LEAD)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        for ((p, rings) in job.pieceRings.withIndex()) {
            paint.color = job.colours[p]
            c.drawPath(pathOf(rings.map { job.pieces[it] }, w, h), paint)
        }
        runCatching { File(dir, "glass.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        b.recycle()
    }

    /** [rings] (0 … 1) as one path on a picture [w] × [h], filled by their winding (a hole in a piece stays clear). */
    private fun pathOf(rings: List<List<Pair<Float, Float>>>, w: Int, h: Int): android.graphics.Path = android.graphics.Path().apply {
        for (ring in rings) {
            ring.forEachIndexed { k, (x, y) -> if (k == 0) moveTo(x * w, y * h) else lineTo(x * w, y * h) }
            close()
        }
    }

    /** [lines] (0 … 1) drawn on [c] ([w] × [h]) as a light pencil would, softly rounded. */
    private fun sketchOn(c: android.graphics.Canvas, lines: List<List<Pair<Float, Float>>>, w: Int, h: Int) {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = SKETCH
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = maxOf(2f, w / 1000f)
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        for (line in lines) {
            if (line.size < 2) continue
            val path = android.graphics.Path()
            path.moveTo(line[0].first * w, line[0].second * h)
            for (k in 1 until line.size - 1) {
                val (x, y) = line[k]
                val (nx, ny) = line[k + 1]
                path.quadTo(x * w, y * h, (x + nx) / 2 * w, (y + ny) / 2 * h)
            }
            path.lineTo(line.last().first * w, line.last().second * h)
            c.drawPath(path, paint)
        }
    }

    /** The picture at [uri] (turned upright), kept at most [KEEP_SIDE] wide in [keepAs] when given; small for reading its tones. */
    private fun readSmall(context: Context, uri: Uri, keepAs: File?): ArtCover? = runCatching {
        val big = decode(context, uri, KEEP_SIDE) ?: return null
        keepAs?.outputStream()?.use { big.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        val k = READ_SIDE / maxOf(big.width, big.height).toFloat()
        val w = maxOf(1, (big.width * k).toInt())
        val h = maxOf(1, (big.height * k).toInt())
        val small = Bitmap.createScaledBitmap(big, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== big) small.recycle()
        big.recycle()
        ArtCover(w, h, px)
    }.getOrNull()

    /** [uri] decoded, upright, no larger than [maxSide] its longer way. */
    fun decode(context: Context, uri: Uri, maxSide: Int): Bitmap? = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val source = android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
            android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val s = info.size
                val k = maxSide / maxOf(s.width, s.height).toFloat()
                if (k < 1f) decoder.setTargetSize(maxOf(1, (s.width * k).toInt()), maxOf(1, (s.height * k).toInt()))
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        }
    }.getOrNull()

    private fun takenAt(context: Context, uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.MediaStore.Images.Media.DATE_TAKEN), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0).takeIf { it > 0 } else null
        }
    }.getOrNull()

    // ---------- Painting along the list ----------

    /** The pictures in use, decoded once: the job's whole picture or photos, and the mosaic as painted. */
    private val pictures = HashMap<String, Bitmap>()
    private var picturesOf: String? = null

    private fun bitmap(context: Context, job: Job, name: String): Bitmap? {
        if (picturesOf != job.id) {
            pictures.values.forEach { it.recycle() }
            pictures.clear()
            picturesOf = job.id
        }
        pictures[name]?.takeIf { !it.isRecycled }?.let { return it }
        val f = File(dirOf(context, job.id), name).takeIf { it.isFile } ?: return null
        return BitmapFactory.decodeFile(f.path)?.also { pictures[name] = it }
    }

    /** The mosaic as painted so far (blank paper before its first tile): drawn into as tiles end. */
    fun mosaic(context: Context, job: Job): Bitmap? {
        if (job.mode != Mode.MOSAIC) return null
        bitmap(context, job, "painting.png")?.takeIf { it.isMutable }?.let { return it }
        val picture = bitmap(context, job, sourceOf(job)) ?: return null
        val k = MOSAIC_SIDE / maxOf(picture.width, picture.height).toFloat()
        val w = maxOf(1, (picture.width * k).toInt())
        val h = maxOf(1, (picture.height * k).toInt())
        val m = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(m)
        canvas.drawColor(PAPER)
        val kept = File(dirOf(context, job.id), "painting.png").takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
        if (kept != null) {
            canvas.drawBitmap(kept, null, android.graphics.Rect(0, 0, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            kept.recycle()
        } else {
            // A new mosaic: its tiles still to paint as set (a faint tint of each one's colour, or none).
            val hint = (context.applicationContext as com.sadurni.attacca.AttaccaApp).settings.ui.value.artTileHint
            if (hint == "SOFT") {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                for (t in 0 until job.tiles) {
                    paint.color = meanOf(picture, tileRect(job, t, picture.width, picture.height))
                    paint.alpha = SOFT_ALPHA
                    if (job.pieces.isNotEmpty()) canvas.drawPath(pieceOutline(job, t, w, h), paint) else canvas.drawRect(tileRect(job, t, w, h), paint)
                }
            }
            // What the whole picture will be, faint: its main lines, or the window's lead drawn lightly.
            if (job.isWindow) cartoon(job, m)
            else if (job.isText && job.mode == Mode.MOSAIC) bitmap(context, job, "words_page.png")?.let { words ->
                // A text: all of it written faint, as it will read.
                canvas.drawBitmap(words, null, android.graphics.Rect(0, 0, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply { alpha = FAINT_TEXT })
            }
            else sketchOn(canvas, job.sketch, w, h)
            lead(context, job, m)
        }
        pictures["painting.png"]?.recycle()
        pictures["painting.png"] = m
        return m
    }

    /** Piece [t]'s outline on a picture [w] × [h] (a mosaic in pieces; a window's part: its pieces). */
    private fun pieceOutline(job: Job, t: Int, w: Int, h: Int): android.graphics.Path = pathOf(job.ringsOf(t), w, h)

    /** The picture a mosaic's songs aim at: a window's coloured glass, or the picture itself. */
    private fun sourceOf(job: Job) = if (job.isWindow) "glass.png" else "picture.jpg"

    /** A window's lead lines drawn lightly on [m], as the design it will be leaded on. */
    private fun cartoon(job: Job, m: Bitmap) {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = CARTOON
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = maxOf(2f, m.width / 900f)
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val c = android.graphics.Canvas(m)
        for (ring in job.pieces) c.drawPath(pathOf(listOf(ring), m.width, m.height), paint)
    }

    /** A window's part [t] leaded on [m]: dark lead round each of its pieces, as the glass is set. */
    private fun leadPart(job: Job, t: Int, m: Bitmap) {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = LEAD
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = maxOf(4f, m.width / 240f)
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val c = android.graphics.Canvas(m)
        for (ring in job.ringsOf(t)) c.drawPath(pathOf(listOf(ring), m.width, m.height), paint)
    }

    /** Tile [t] of [job] on a picture [w] × [h] (a piece's box, for a mosaic in pieces). */
    private fun tileRect(job: Job, t: Int, w: Int, h: Int): android.graphics.Rect {
        if (job.pieces.isNotEmpty()) {
            val p = job.ringsOf(t).flatten()
            return android.graphics.Rect((p.minOf { it.first } * w).toInt(), (p.minOf { it.second } * h).toInt(), kotlin.math.ceil(p.maxOf { it.first } * w).toInt(), kotlin.math.ceil(p.maxOf { it.second } * h).toInt())
        }
        val c = t % job.cols
        val r = t / job.cols
        return android.graphics.Rect(c * w / job.cols, r * h / job.rows, (c + 1) * w / job.cols, (r + 1) * h / job.rows)
    }

    /** The mean colour of [b] in [r], opaque. */
    private fun meanOf(b: Bitmap, r: android.graphics.Rect): Int {
        var sr = 0L
        var sg = 0L
        var sb = 0L
        var n = 0
        val step = maxOf(1, maxOf(r.width(), r.height()) / 16)
        var y = r.top
        while (y < r.bottom) {
            var x = r.left
            while (x < r.right) {
                val p = b.getPixel(x.coerceIn(0, b.width - 1), y.coerceIn(0, b.height - 1))
                sr += (p shr 16) and 0xff
                sg += (p shr 8) and 0xff
                sb += p and 0xff
                n++
                x += step
            }
            y += step
        }
        if (n == 0) return PAPER
        return (0xff shl 24) or ((sr / n).toInt() shl 16) or ((sg / n).toInt() shl 8) or (sb / n).toInt()
    }

    /** Stained-glass lead between the tiles of [m], when set so. */
    private fun lead(context: Context, job: Job, m: Bitmap) {
        val hint = (context.applicationContext as com.sadurni.attacca.AttaccaApp).settings.ui.value.artTileHint
        // (A text's page has no lead between its parts.)
        if (hint != "LEAD" || job.isText) return
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = LEAD
            strokeWidth = maxOf(3f, m.width / 400f)
        }
        val c = android.graphics.Canvas(m)
        if (job.pieces.isNotEmpty()) {
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeJoin = android.graphics.Paint.Join.ROUND
            if (job.isWindow) for (ring in job.pieces) c.drawPath(pathOf(listOf(ring), m.width, m.height), paint)
            else for (t in 0 until job.tiles) c.drawPath(pieceOutline(job, t, m.width, m.height), paint)
            c.drawRect(0f, 0f, m.width.toFloat(), m.height.toFloat(), paint)
            return
        }
        for (i in 0..job.cols) {
            val x = i * m.width / job.cols.toFloat()
            c.drawLine(x, 0f, x, m.height.toFloat(), paint)
        }
        for (j in 0..job.rows) {
            val y = j * m.height / job.rows.toFloat()
            c.drawLine(0f, y, m.width.toFloat(), y, paint)
        }
    }

    /** What the track [songId] at [place] of [job] paints: its tile or its photo, and how. Null when nothing to paint. */
    fun viewFor(context: Context, job: Job, place: Int, songId: String): PictureView? {
        if (place !in 0 until job.size) return null
        return when (job.mode) {
            Mode.MOSAIC -> {
                val picture = bitmap(context, job, sourceOf(job)) ?: return null
                val tile = job.order[place]
                val rect = tileRect(job, tile, picture.width, picture.height)
                rect.intersect(0, 0, picture.width, picture.height)
                val target = small(picture, rect)
                // A tile painted over an album: this song's pass, over the tile as painted so far.
                val pass = job.passOf.getOrElse(place) { 0 }
                val passes = job.passes.getOrElse(place) { 1 }.coerceAtLeast(1)
                val m = if (pass > 0) mosaic(context, job) else null
                val sofar = m?.let { mm ->
                    val r = tileRect(job, tile, mm.width, mm.height).also { it.intersect(0, 0, mm.width, mm.height) }
                    Bitmap.createBitmap(mm, r.left, r.top, r.width().coerceAtLeast(1), r.height().coerceAtLeast(1))
                }
                PictureView(
                    job.id, place, songId, target, rect.width() / rect.height().coerceAtLeast(1).toFloat(),
                    com.sadurni.attacca.art.ArtPainter.Part(
                        fill = 1f, from = pass / passes.toFloat(), span = 1f / passes, signs = false,
                        base = sofar?.let { b -> small(b, android.graphics.Rect(0, 0, b.width, b.height)) },
                        words = if (job.isText) wordsOf(context, job, tile) else null,
                    ),
                    base = sofar,
                    mosaic = mosaic(context, job),
                    tile = android.graphics.RectF(rect.left / picture.width.toFloat(), rect.top / picture.height.toFloat(), rect.right / picture.width.toFloat(), rect.bottom / picture.height.toFloat()),
                    mask = if (job.pieces.isNotEmpty()) maskOf(job, tile, rect, picture.width, picture.height) else null,
                    style = job.paintStyle,
                )
            }
            Mode.PHOTOS -> {
                val photo = job.photos.getOrNull(job.photoOf[place])?.let { bitmap(context, job, it) } ?: return null
                val pass = job.passOf[place]
                val passes = job.passes[place].coerceAtLeast(1)
                val target = small(photo, android.graphics.Rect(0, 0, photo.width, photo.height))
                // Its earlier songs' painting, to go on over.
                val base = if (pass > 0) File(dirOf(context, job.id), "canvas_${job.photoOf[place]}.png").takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) } else null
                PictureView(
                    job.id, place, songId, target, photo.width / photo.height.coerceAtLeast(1).toFloat(),
                    com.sadurni.attacca.art.ArtPainter.Part(
                        fill = 1f, from = pass / passes.toFloat(), span = 1f / passes,
                        base = base?.let { b -> small(b, android.graphics.Rect(0, 0, b.width, b.height)) },
                        signs = pass == passes - 1,
                        words = if (job.isText) wordsOf(context, job, job.photoOf[place]) else null,
                    ),
                    base = base,
                    style = job.paintStyle,
                )
            }
            Mode.WHOLE -> null
        }
    }

    /** Piece [t]'s glass inside its box [r] (on a picture [w] × [h]): white where the piece is, clear elsewhere. */
    private fun maskOf(job: Job, t: Int, r: android.graphics.Rect, w: Int, h: Int): Bitmap {
        val k = MASK_SIDE / maxOf(r.width(), r.height()).toFloat()
        val mw = maxOf(1, (r.width() * k).toInt())
        val mh = maxOf(1, (r.height() * k).toInt())
        val m = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(m)
        c.scale(mw / r.width().toFloat(), mh / r.height().toFloat())
        c.translate(-r.left.toFloat(), -r.top.toFloat())
        c.drawPath(pieceOutline(job, t, w, h), android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
        return m
    }

    /** [b]'s part [r], small (for the painter to aim at). */
    /** A text part's words (see [TextPage.words]), as they are; null when not kept. */
    private fun wordsOf(context: Context, job: Job, part: Int): ArtCover? {
        val f = File(dirOf(context, job.id), "words_$part.png").takeIf { it.isFile } ?: return null
        val b = BitmapFactory.decodeFile(f.path) ?: return null
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return ArtCover(b.width, b.height, px).also { b.recycle() }
    }

    private fun small(b: Bitmap, r: android.graphics.Rect): ArtCover {
        val k = TARGET_SIDE / maxOf(r.width(), r.height()).toFloat()
        val w = maxOf(1, (r.width() * k).toInt())
        val h = maxOf(1, (r.height() * k).toInt())
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).drawBitmap(b, r, android.graphics.Rect(0, 0, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        val px = IntArray(w * h)
        out.getPixels(px, 0, w, 0, 0, w, h)
        out.recycle()
        return ArtCover(w, h, px)
    }

    /**
     * The painting [pic] of a part ended whole: into the mosaic (kept) or kept as its photo's
     * painting so far; the place done; a photo's last song, or the whole job, into the drawer.
     */
    @Synchronized
    fun finish(context: Context, pic: ArtPicture) {
        val part = pic.part ?: return
        // (Half done: it is painted whole later, from the song.)
        if (!pic.whole) return
        val job = current(context)?.takeIf { it.id == part.jobId } ?: return
        if (part.place in job.done) return
        val dir = dirOf(context, job.id)
        when (job.mode) {
            Mode.MOSAIC -> {
                val m = mosaic(context, job) ?: return
                val tile = part.tile ?: return
                val dst = android.graphics.Rect((tile.left * m.width).toInt(), (tile.top * m.height).toInt(), (tile.right * m.width).toInt(), (tile.bottom * m.height).toInt())
                val into = android.graphics.Canvas(m)
                // (A piece: only its glass.)
                if (job.pieces.isNotEmpty()) into.clipPath(pieceOutline(job, job.order[part.place], m.width, m.height))
                val glass = if (job.isWindow) bitmap(context, job, "glass.png") else null
                if (glass != null) {
                    // A window's part set as glass: each piece its own solid colour, the song's brushwork faint over it.
                    into.drawBitmap(glass, null, android.graphics.Rect(0, 0, m.width, m.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    into.drawBitmap(pic.bitmap, null, dst, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply { alpha = BRUSHWORK })
                } else into.drawBitmap(pic.bitmap, null, dst, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                // A window's part leaded as it is set (over both sides of its edges, so on a canvas of its own).
                if (job.isWindow) leadPart(job, job.order[part.place], m)
                lead(context, job, m)
                markDone(context, job, part.place)
                val copy = m.copy(Bitmap.Config.ARGB_8888, false)
                val finished = current(context)?.finished == true
                Thread {
                    runCatching {
                        val tmp = File(dir, "painting.tmp")
                        tmp.outputStream().use { copy.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        tmp.renameTo(File(dir, "painting.png"))
                    }
                    if (finished) {
                        val title = titleOf(context, job)
                        ArtStore.keep(context, copy, title, null, null)
                        // (With the app closed, the wallpaper shows the last song's painting: the whole mosaic.)
                        job.tracks.getOrNull(job.size - 1)?.let { ArtStore.keepLast(context, copy, ArtStore.WALL_LAST, it) }
                    }
                    copy.recycle()
                }.start()
            }
            Mode.PHOTOS -> {
                val photo = job.photoOf[part.place]
                val last = job.passOf[part.place] == job.passes[part.place] - 1
                val painting = pic.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                val canvas = pic.canvas?.copy(Bitmap.Config.ARGB_8888, false)
                markDone(context, job, part.place)
                val all = current(context)?.finished == true
                Thread {
                    runCatching {
                        canvas?.let { c -> File(dir, "canvas_$photo.png").outputStream().use { c.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                        File(dir, "painting_$photo.png").outputStream().use { painting.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                    if (job.isText) {
                        // A text: each part as it ends, then the whole page.
                        if (last) ArtStore.keep(context, painting, context.getString(R.string.text_part_title, job.title, photo + 1, job.photos.size), null, null)
                        if (all) page(context, job)?.let { ArtStore.keep(context, it, job.title, null, null) }
                    } else {
                        if (last) ArtStore.keep(context, painting, context.getString(R.string.picture_photo_title, photo + 1, job.photos.size), null, null)
                        if (all) montage(context, job)?.let { ArtStore.keep(context, it, context.getString(R.string.list_kind_photos, job.photos.size), null, null) }
                    }
                    canvas?.recycle()
                    painting.recycle()
                }.start()
            }
            Mode.WHOLE -> Unit
        }
    }

    /** A text's painted parts as a page: one under the other on paper (two columns when many), its name at the top. */
    private fun page(context: Context, job: Job): Bitmap? {
        val dir = dirOf(context, job.id)
        val paintings = job.photos.indices.mapNotNull { File(dir, "painting_$it.png").takeIf { f -> f.isFile }?.let { f -> BitmapFactory.decodeFile(f.path) } }
        if (paintings.isEmpty()) return null
        val cols = if (paintings.size > 6) 2 else 1
        val rows = (paintings.size + cols - 1) / cols
        val cellW = 900
        val cellH = cellW * 3 / 4
        val gap = 36
        val head = 120
        val out = Bitmap.createBitmap(cols * (cellW + gap) + gap, head + rows * (cellH + gap) + gap, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(0xFFF0EAE0.toInt())
        val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF3C342C.toInt()
            textSize = 52f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.ITALIC)
        }
        c.drawText(job.title, gap.toFloat(), head - 40f, text)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        for ((i, p) in paintings.withIndex()) {
            // In reading order: down the first column, then the second.
            val col = i / rows
            val row = i % rows
            val k = minOf(cellW / p.width.toFloat(), cellH / p.height.toFloat())
            val w = (p.width * k).toInt()
            val h = (p.height * k).toInt()
            val x = gap + col * (cellW + gap) + (cellW - w) / 2
            val y = head + gap + row * (cellH + gap) + (cellH - h) / 2
            c.drawBitmap(p, null, android.graphics.Rect(x, y, x + w, y + h), paint)
            p.recycle()
        }
        return out
    }

    /** All the photos' paintings together, as a sheet of them on a wall. */
    private fun montage(context: Context, job: Job): Bitmap? {
        val dir = dirOf(context, job.id)
        val paintings = job.photos.indices.mapNotNull { File(dir, "painting_$it.png").takeIf { f -> f.isFile }?.let { f -> BitmapFactory.decodeFile(f.path) } }
        if (paintings.isEmpty()) return null
        val cols = kotlin.math.ceil(kotlin.math.sqrt(paintings.size.toDouble())).toInt()
        val rows = (paintings.size + cols - 1) / cols
        val cell = 640
        val gap = 32
        val out = Bitmap.createBitmap(cols * (cell + gap) + gap, rows * (cell + gap) + gap, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(0xFF2A2724.toInt())
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        for ((i, p) in paintings.withIndex()) {
            val k = cell / maxOf(p.width, p.height).toFloat()
            val w = (p.width * k).toInt()
            val h = (p.height * k).toInt()
            val x = gap + (i % cols) * (cell + gap) + (cell - w) / 2
            val y = gap + (i / cols) * (cell + gap) + (cell - h) / 2
            c.drawBitmap(p, null, android.graphics.Rect(x, y, x + w, y + h), paint)
            p.recycle()
        }
        return out
    }

    /**
     * Before [id] paints in [feed]: when it is a place of the painting along the list, the places
     * before it not painted yet are painted whole at once (their songs played with no Art-tacca
     * showing), and then [feed] paints its part; else no part. The caller sets [ArtFeed.song] after.
     */
    suspend fun feedFor(context: Context, feed: ArtFeed, id: String) {
        val job = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { current(context) }
        val place = job?.placeOf(id) ?: -1
        if (job == null || place < 0) {
            // (For a report: why no painting along a list goes on, when one was under way.)
            if (job != null && !job.finished) com.sadurni.attacca.ExitLog.note(context, "Art-tacca: ${java.io.File(id).name} is not in the painting along the list (${job.title}, ${job.tracks.size} tracks, ${job.done.size} done)")
            feed.picture = null
            return
        }
        val app = context.applicationContext as com.sadurni.attacca.AttaccaApp
        for (p in 0 until place) {
            if (p in (current(context)?.done ?: emptySet())) continue
            val track = job.tracks[p]
            val view = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { viewFor(context, job, p, track) } ?: continue
            val a = app.analysisResults.value[track]
            val earlier = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                artSongOf(context, track, a, 0L, a?.durationMs ?: 0L, com.sadurni.attacca.library.TrackSort.cachedTags(track)?.title)
            }
            val painted = kotlinx.coroutines.CompletableDeferred<Unit>()
            feed.picture = view
            feed.positionFor = track
            feed.complete = true
            feed.song = earlier
            // (Only once that place is painted: a frame may still hand the one before.)
            fun arm() {
                feed.snapshot = { pic ->
                    if (pic.part?.place == p && pic.songId == track) {
                        finish(context, pic)
                        painted.complete(Unit)
                    } else arm()
                }
            }
            arm()
            if (kotlinx.coroutines.withTimeoutOrNull(15_000) { painted.await() } == null) {
                com.sadurni.attacca.ExitLog.note(context, "Art-tacca: place ${p + 1} of ${job.title} not painted in 15 s (catching up before ${place + 1})")
            }
        }
        feed.complete = false
        feed.positionFor = id
        feed.picture = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { current(context)?.let { viewFor(context, it, place, id) } }
    }

    /** A mosaic has at most this many tiles. */
    const val MAX_TILES = 400

    /** Pictures are kept this wide at most (for painting), and read this small (for their tones). */
    private const val KEEP_SIDE = 2048
    private const val READ_SIDE = 256

    /** The mosaic is painted this large its longer way; a part's target this small. */
    private const val MOSAIC_SIDE = 3072
    private const val TARGET_SIDE = 128
    private const val MASK_SIDE = 512

    /** The mosaic's paper, a tile still to paint's tint (of 255) and the stained-glass lead. */
    private const val PAPER = 0xFFF2EEE6.toInt()
    private const val SOFT_ALPHA = 64
    private const val LEAD = 0xFF2E2A26.toInt()

    /** The faint sketch's pencil, and a window's lead drawn lightly before it is leaded. */
    private const val SKETCH = 0x463C342C
    private const val CARTOON = 0x5A2E2A26

    /** How much of a song's brushwork shows over a window's glass once set (of 255). */
    private const val BRUSHWORK = 105

    /** A text's words written faint on its page before they are painted (of 255), and how large a part's words are kept. */
    private const val FAINT_TEXT = 70
    private const val WORDS_SIDE = 1100f
}
