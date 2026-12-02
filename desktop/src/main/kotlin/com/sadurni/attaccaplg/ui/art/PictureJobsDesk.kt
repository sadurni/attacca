package com.sadurni.attaccaplg.ui.art

import com.sadurni.attacca.art.ArtCover
import com.sadurni.attacca.art.ArtPainter
import com.sadurni.attacca.art.ArtStyle
import com.sadurni.attacca.art.PictureReader
import com.sadurni.attacca.art.PictureRegions
import com.sadurni.attacca.art.PictureTone
import com.sadurni.attacca.art.RegionReader
import com.sadurni.attaccaplg.library.LibraryDb
import com.sadurni.attaccaplg.ui.tr
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.Path
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.imageio.ImageIO

/**
 * Lists made from pictures on the desktop, and the paintings made along them, as on the phone (the
 * same files): a picture read as a score (a list only), in tiles or stained-glass pieces each
 * painted by its track (a mosaic), or photos each painted over its tracks. Kept in the data
 * folder's picture_jobs, so a painting goes on where it was when its list is played again.
 */
object PictureJobsDesk {
    enum class Mode { WHOLE, MOSAIC, PHOTOS }

    /** A painting made along a list (see the phone's): its places, tracks and what is painted. */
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
        val pieces: List<List<Pair<Float, Float>>> = emptyList(),
        /** A text's parts written out (its "photos"), named [title]; empty for photos. */
        val title: String = "",
        /** The style every song paints it in (an ArtStyle's name); empty: as Art-tacca is set. */
        val style: String = "",
        /** A stained-glass window (see the phone's): each piece's outlines in [pieces], its colour, each part's pieces. */
        val pieceRings: List<List<Int>> = emptyList(),
        val colours: List<Int> = emptyList(),
        val parts: List<List<Int>> = emptyList(),
        /** The picture's main lines (0 … 1), drawn faint on the mosaic before it is painted. */
        val sketch: List<List<Pair<Float, Float>>> = emptyList(),
    ) {
        val isWindow: Boolean get() = parts.isNotEmpty()

        /** Tile [t]'s outlines: its piece, or a window's part's pieces. */
        fun ringsOf(t: Int): List<List<Pair<Float, Float>>> =
            if (isWindow) parts[t].flatMap { p -> pieceRings[p].map { pieces[it] } } else listOf(pieces[t])

        val paintStyle: ArtStyle? get() = ArtStyle.entries.firstOrNull { it.name == style }

        val isText: Boolean get() = title.isNotEmpty()
        val size: Int get() = if (mode == Mode.MOSAIC) order.size else photoOf.size
        val tiles: Int get() = if (isWindow) parts.size else if (pieces.isNotEmpty()) pieces.size else cols * rows
        val finished: Boolean get() = size > 0 && done.size >= size
        fun placeOf(trackId: String): Int = tracks.indexOf(trackId)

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

    /**
     * A part of a larger painting to paint (a mosaic's tile or piece, a photo over one of its songs):
     * see the phone's PictureView. [tile] is its box in the mosaic (0 … 1), [piece] its outline
     * (stained glass), [base] what is painted on it already.
     */
    class Part(
        val jobId: String,
        val place: Int,
        val songId: String,
        val target: ArtCover,
        val aspect: Float,
        val part: ArtPainter.Part,
        val mosaic: Boolean,
        val tile: FloatArray? = null,
        val piece: List<List<Pair<Float, Float>>>? = null,
        val base: Image? = null,
        /** The style the whole painting is made in, or null: as Art-tacca is set. */
        val style: ArtStyle? = null,
    )

    var root: File = File(LibraryDb.HOME, "picture_jobs")

    private fun dirOf(id: String) = File(root.apply { mkdirs() }, id)

    @Volatile
    private var cached: Job? = null

    fun current(): Job? {
        cached?.let { return it }
        val id = runCatching { File(root, "current").readText().trim() }.getOrNull() ?: return null
        return runCatching { Job.of(JSONObject(File(dirOf(id), "job.json").readText())) }.getOrNull()?.also { cached = it }
    }

    private fun save(job: Job) {
        val dir = dirOf(job.id).apply { mkdirs() }
        val tmp = File(dir, "job.tmp")
        tmp.writeText(job.toJson().toString())
        if (!tmp.renameTo(File(dir, "job.json"))) {
            File(dir, "job.json").delete()
            tmp.renameTo(File(dir, "job.json"))
        }
        cached = job
    }

    /** The list made from [jobId] has the tracks [paths] (as the player has them): it becomes the painting in progress. */
    fun bind(jobId: String, paths: List<String>, albums: List<Int>? = null) {
        val read = runCatching { Job.of(JSONObject(File(dirOf(jobId), "job.json").readText())) }.getOrNull() ?: return
        // Made of whole albums: each place painted over its album's tracks, a pass each.
        val pending = if (albums != null) byAlbums(read, albums) else read
        save(pending.with(tracks = paths))
        File(root, "current").writeText(jobId)
        root.listFiles()?.filter { it.isDirectory && it.name != jobId }?.forEach { it.deleteRecursively() }
        dropPictures()
    }

    /** [job] with each place spread over its album's tracks ([sizes]), as on the phone. */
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

    private fun markDone(job: Job, place: Int) {
        if (place !in job.done) save(job.with(done = job.done + place))
    }

    /** Reads [files] for a list of [count] tracks in [mode] ([glass]: a mosaic in stained-glass pieces). Null when none can be read. Blocking. */
    fun prepare(mode: Mode, files: List<File>, count: Int, reading: Boolean, glass: Boolean, style: String = "", window: Boolean = false): Prepared? {
        if (files.isEmpty()) return null
        val id = "p" + System.currentTimeMillis()
        val dir = dirOf(id).apply { mkdirs() }
        return when (mode) {
            Mode.WHOLE -> {
                val small = readSmall(files.first(), null) ?: return null.also { dir.deleteRecursively() }
                dir.deleteRecursively()
                val tones = PictureReader.score(small, count.coerceAtLeast(2))
                Prepared(tones.map { it.energy }, tones.map { it.positivity }, tr("From a picture", "Desde una imagen"), null)
            }
            Mode.MOSAIC -> {
                val small = readSmall(files.first(), File(dir, "picture.jpg")) ?: return null.also { dir.deleteRecursively() }
                val n = count.coerceIn(2, MAX_TILES)
                val (cols, rows) = PictureReader.gridFor(n, small.w, small.h)
                val job: Job
                val tones: List<PictureTone>
                val sketch = com.sadurni.attacca.art.PictureSketch.lines(small)
                if (window) {
                    // A stained-glass window: pieces of one colour cut along the picture, a few for each song.
                    val g = com.sadurni.attacca.art.StainedGlass.of(small, n)
                    tones = RegionReader.tones(small, g.regions)
                    job = Job(id, mode, 0, 0, RegionReader.path(g.regions, tones), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptySet(), System.currentTimeMillis(), g.rings, style = style, pieceRings = g.pieceRings, colours = g.colours, parts = g.parts)
                    renderWindow(job)
                } else if (glass) {
                    val regions = PictureRegions.of(small, n)
                    tones = RegionReader.tones(small, regions)
                    job = Job(id, mode, 0, 0, RegionReader.path(regions, tones), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptySet(), System.currentTimeMillis(), regions.polygons, style = style, sketch = sketch)
                } else {
                    tones = PictureReader.tones(small, PictureReader.tiles(small, cols, rows))
                    job = Job(id, mode, cols, rows, PictureReader.path(cols, rows, reading), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptySet(), System.currentTimeMillis(), style = style, sketch = sketch)
                }
                save(job)
                cached = null
                val inOrder = job.order.map { tones[it] }
                val name = titleOf(job)
                Prepared(inOrder.map { it.energy }, inOrder.map { it.positivity }, name, id)
            }
            Mode.PHOTOS -> {
                // In the order they were taken, as far as the files say (else as chosen).
                val sorted = files.withIndex().sortedWith(compareBy({ it.value.lastModified() }, { it.index }))
                val photos = ArrayList<String>()
                val smalls = ArrayList<ArtCover>()
                for ((i, f) in sorted) {
                    val name = "photo_$i.jpg"
                    val small = readSmall(f, File(dir, name)) ?: continue
                    photos.add(name)
                    smalls.add(small)
                }
                if (photos.isEmpty()) return null.also { dir.deleteRecursively() }
                val total = count.coerceAtLeast(photos.size)
                val each = List(photos.size) { total / photos.size + if (it < total % photos.size) 1 else 0 }
                val photoOf = ArrayList<Int>()
                val passOf = ArrayList<Int>()
                val passes = ArrayList<Int>()
                val tones = ArrayList<PictureTone>()
                for ((ph, k) in each.withIndex()) {
                    val score = PictureReader.score(smalls[ph], k)
                    repeat(k) { pass ->
                        photoOf.add(ph)
                        passOf.add(pass)
                        passes.add(k)
                        tones.add(score[pass])
                    }
                }
                save(Job(id, mode, 0, 0, emptyList(), photos, photoOf, passOf, passes, emptyList(), emptySet(), System.currentTimeMillis(), style = style))
                cached = null
                Prepared(tones.map { it.energy }, tones.map { it.positivity }, tr("${photos.size} photos", "${photos.size} fotos"), id)
            }
        }
    }

    /**
     * A list from a text: [reading]'s tones, one for each track, and (when [paint]) its parts written
     * out for Art-tacca to paint, each over its tracks as a photo, kept ready to bind.
     */
    fun prepareText(reading: com.sadurni.attacca.text.TextReading, name: String, paint: Boolean): Prepared? {
        if (reading.tones.isEmpty()) return null
        val energies = reading.tones.map { it.energy }
        val positivities = reading.tones.map { it.positivity }
        if (!paint) return Prepared(energies, positivities, name, null)
        val id = "t" + System.currentTimeMillis()
        val dir = dirOf(id).apply { mkdirs() }
        // The whole text on one page as it reads, each part a piece of it: all of it shows faint
        // from the start, the part of the song playing lit and painted over its songs (as on the phone).
        val laid = TextPageDesk.layOut(reading.parts, reading.parts.indices.map { i -> reading.tones[reading.partOf.indexOf(i).coerceAtLeast(0)] })
        runCatching { ImageIO.write(laid.page, "jpg", File(dir, "picture.jpg")) }
        runCatching { ImageIO.write(laid.words, "png", File(dir, "words_page.png")) }
        for ((i, r) in laid.rects.withIndex()) {
            // Each part's words alone, for Art-tacca to write over its painting.
            val x0 = (r[0] * laid.words.width).toInt().coerceIn(0, laid.words.width - 1)
            val y0 = (r[1] * laid.words.height).toInt().coerceIn(0, laid.words.height - 1)
            val bw = ((r[2] * laid.words.width).toInt() - x0).coerceIn(1, laid.words.width - x0)
            val bh = ((r[3] * laid.words.height).toInt() - y0).coerceIn(1, laid.words.height - y0)
            val k = minOf(1f, WORDS_SIDE / maxOf(bw, bh).toFloat())
            val out = java.awt.image.BufferedImage(maxOf(1, (bw * k).toInt()), maxOf(1, (bh * k).toInt()), java.awt.image.BufferedImage.TYPE_INT_ARGB)
            val g = out.createGraphics()
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(laid.words.getSubimage(x0, y0, bw, bh), 0, 0, out.width, out.height, null)
            g.dispose()
            runCatching { ImageIO.write(out, "png", File(dir, "words_$i.png")) }
        }
        val pieces = laid.rects.map { r -> listOf(r[0] to r[1], r[2] to r[1], r[2] to r[3], r[0] to r[3]) }
        save(Job(id, Mode.MOSAIC, 0, 0, reading.partOf, emptyList(), emptyList(), reading.passOf, reading.passes, emptyList(), emptySet(), System.currentTimeMillis(), pieces, title = name))
        cached = null
        return Prepared(energies, positivities, name, id)
    }

    /** A mosaic's name: a stained-glass window, pieces following the picture, or a grid. */
    private fun titleOf(job: Job): String = when {
        job.isText -> job.title
        job.isWindow -> tr("Stained-glass window of ${job.pieceRings.size} pieces", "Vidriera de ${job.pieceRings.size} trozos")
        job.pieces.isNotEmpty() -> tr("${job.pieces.size} pieces following the picture", "${job.pieces.size} trozos según la imagen")
        else -> tr("Mosaic of ${job.cols} × ${job.rows}", "Mosaico de ${job.cols} × ${job.rows}")
    }

    /** A window's pieces in their colours, as large as its picture, kept as "glass.png": what its songs paint. */
    private fun renderWindow(job: Job) {
        val dir = dirOf(job.id)
        val pic = runCatching { ImageIO.read(File(dir, "picture.jpg")) }.getOrNull() ?: return
        val s = Surface.makeRasterN32Premul(pic.width, pic.height)
        s.canvas.clear(LEAD)
        for ((p, rings) in job.pieceRings.withIndex()) {
            s.canvas.drawPath(pathOf(rings.map { job.pieces[it] }, pic.width, pic.height), Paint().apply { color = job.colours[p]; isAntiAlias = true })
        }
        val snap = s.makeImageSnapshot()
        runCatching { File(dir, "glass.png").writeBytes(snap.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        snap.close()
        s.close()
    }

    /** [lines] (0 … 1) drawn on [c] ([w] × [h]) as a light pencil would, softly rounded. */
    private fun sketchOn(c: org.jetbrains.skia.Canvas, lines: List<List<Pair<Float, Float>>>, w: Int, h: Int) {
        val paint = Paint().apply {
            color = SKETCH
            isAntiAlias = true
            mode = PaintMode.STROKE
            strokeWidth = maxOf(2f, w / 1000f)
            strokeCap = org.jetbrains.skia.PaintStrokeCap.ROUND
            strokeJoin = org.jetbrains.skia.PaintStrokeJoin.ROUND
        }
        for (line in lines) {
            if (line.size < 2) continue
            val path = Path()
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

    /** Lines round [rings] on [s]: [colour], [width] wide. */
    private fun strokeRings(s: Surface, rings: List<List<Pair<Float, Float>>>, colour: Int, width: Float) {
        val paint = Paint().apply { color = colour; isAntiAlias = true; mode = PaintMode.STROKE; strokeWidth = width; strokeJoin = org.jetbrains.skia.PaintStrokeJoin.ROUND }
        for (ring in rings) s.canvas.drawPath(pathOf(listOf(ring), s.width, s.height), paint)
    }

    /** The picture a mosaic's songs aim at: a window's coloured glass, or the picture itself. */
    private fun sourceOf(job: Job) = if (job.isWindow) "glass.png" else "picture.jpg"

    /** [file] read (kept at most [KEEP_SIDE] wide in [keepAs] when given), small for its tones. */
    private fun readSmall(file: File, keepAs: File?): ArtCover? = runCatching {
        val src = ImageIO.read(file) ?: return null
        val kk = minOf(1f, KEEP_SIDE / maxOf(src.width, src.height).toFloat())
        if (keepAs != null) {
            val kw = maxOf(1, (src.width * kk).toInt())
            val kh = maxOf(1, (src.height * kk).toInt())
            val kept = java.awt.image.BufferedImage(kw, kh, java.awt.image.BufferedImage.TYPE_INT_RGB)
            kept.createGraphics().apply {
                setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                drawImage(src, 0, 0, kw, kh, null)
                dispose()
            }
            ImageIO.write(kept, "jpg", keepAs)
        }
        val k = READ_SIDE / maxOf(src.width, src.height).toFloat()
        val w = maxOf(1, (src.width * k).toInt())
        val h = maxOf(1, (src.height * k).toInt())
        val small = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        small.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(src, 0, 0, w, h, null)
            dispose()
        }
        ArtCover(w, h, small.getRGB(0, 0, w, h, null, 0, w))
    }.getOrNull()

    // ---------- Painting along the list ----------

    private val pictures = HashMap<String, Image>()
    private var picturesOf: String? = null
    private var mosaicSurface: Surface? = null
    private var mosaicOf: String? = null

    private fun dropPictures() {
        pictures.values.forEach { it.close() }
        pictures.clear()
        mosaicSurface?.close()
        mosaicSurface = null
        mosaicOf = null
    }

    private fun image(job: Job, name: String): Image? {
        if (picturesOf != job.id) {
            dropPictures()
            picturesOf = job.id
        }
        pictures[name]?.let { return it }
        val f = File(dirOf(job.id), name).takeIf { it.isFile } ?: return null
        return runCatching { Image.makeFromEncoded(f.readBytes()) }.getOrNull()?.also { pictures[name] = it }
    }

    /** The mosaic as painted so far (blank, tinted or leaded before its first tile, as set): drawn into as tiles end. */
    fun mosaic(job: Job, hint: String): Surface? {
        if (job.mode != Mode.MOSAIC) return null
        mosaicSurface?.takeIf { mosaicOf == job.id }?.let { return it }
        val picture = image(job, sourceOf(job)) ?: return null
        val k = MOSAIC_SIDE / maxOf(picture.width, picture.height).toFloat()
        val w = maxOf(1, (picture.width * k).toInt())
        val h = maxOf(1, (picture.height * k).toInt())
        val s = Surface.makeRasterN32Premul(w, h)
        val c = s.canvas
        c.clear(PAPER)
        val kept = File(dirOf(job.id), "painting.png").takeIf { it.isFile }?.let { runCatching { Image.makeFromEncoded(it.readBytes()) }.getOrNull() }
        if (kept != null) {
            c.drawImageRect(kept, Rect.makeWH(kept.width.toFloat(), kept.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.LINEAR, null, true)
            kept.close()
        } else {
            if (hint == "SOFT") {
                val bmp = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(picture.width, picture.height) }
                picture.readPixels(bmp, 0, 0)
                for (t in 0 until job.tiles) {
                    val paint = Paint().apply { color = (meanOf(bmp, tileBox(job, t), picture.width, picture.height) and 0x00FFFFFF) or (SOFT_ALPHA shl 24); isAntiAlias = true }
                    if (job.pieces.isNotEmpty()) c.drawPath(outline(job, t, w, h), paint) else c.drawRect(scaled(tileBox(job, t), w, h), paint)
                }
                bmp.close()
            }
            // What the whole picture will be, faint: its main lines, or the window's lead drawn lightly.
            if (job.isWindow) strokeRings(s, job.pieces, CARTOON, maxOf(2f, w / 900f))
            else if (job.isText) image(job, "words_page.png")?.let { words ->
                // A text: all of it written faint, as it will read.
                c.drawImageRect(words, Rect.makeWH(words.width.toFloat(), words.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.LINEAR, Paint().apply { alpha = FAINT_TEXT }, true)
            }
            else sketchOn(c, job.sketch, w, h)
            lead(job, s, hint)
        }
        mosaicSurface = s
        mosaicOf = job.id
        return s
    }

    /** Tile or piece [t]'s box in the picture (0 … 1). */
    private fun tileBox(job: Job, t: Int): FloatArray {
        if (job.pieces.isNotEmpty()) {
            val p = job.ringsOf(t).flatten()
            return floatArrayOf(p.minOf { it.first }, p.minOf { it.second }, p.maxOf { it.first }, p.maxOf { it.second })
        }
        val c = t % job.cols
        val r = t / job.cols
        return floatArrayOf(c / job.cols.toFloat(), r / job.rows.toFloat(), (c + 1) / job.cols.toFloat(), (r + 1) / job.rows.toFloat())
    }

    private fun scaled(b: FloatArray, w: Int, h: Int) = Rect.makeLTRB(b[0] * w, b[1] * h, b[2] * w, b[3] * h)

    private fun outline(job: Job, t: Int, w: Int, h: Int): Path = pathOf(job.ringsOf(t), w, h)

    /** [rings] (0 … 1) as one path on [w] × [h], filled by their winding (a hole in a piece stays clear). */
    fun pathOf(rings: List<List<Pair<Float, Float>>>, w: Int, h: Int): Path = Path().apply {
        for (points in rings) {
            points.forEachIndexed { k, (x, y) -> if (k == 0) moveTo(x * w, y * h) else lineTo(x * w, y * h) }
            closePath()
        }
    }

    private fun meanOf(b: org.jetbrains.skia.Bitmap, box: FloatArray, w: Int, h: Int): Int {
        var sr = 0L
        var sg = 0L
        var sb = 0L
        var n = 0
        for (j in 0 until 12) for (i in 0 until 12) {
            val x = ((box[0] + (box[2] - box[0]) * (i + 0.5f) / 12) * w).toInt().coerceIn(0, w - 1)
            val y = ((box[1] + (box[3] - box[1]) * (j + 0.5f) / 12) * h).toInt().coerceIn(0, h - 1)
            val p = b.getColor(x, y)
            sr += Color.getR(p)
            sg += Color.getG(p)
            sb += Color.getB(p)
            n++
        }
        return Color.makeRGB((sr / n).toInt(), (sg / n).toInt(), (sb / n).toInt())
    }

    private fun lead(job: Job, s: Surface, hint: String) {
        // (A text's page has no lead between its parts.)
        if (hint != "LEAD" || job.isText) return
        val w = s.width
        val h = s.height
        val paint = Paint().apply { color = LEAD; isAntiAlias = true; mode = PaintMode.STROKE; strokeWidth = maxOf(3f, w / 400f) }
        val c = s.canvas
        if (job.isWindow) {
            for (ring in job.pieces) c.drawPath(pathOf(listOf(ring), w, h), paint)
        } else if (job.pieces.isNotEmpty()) {
            for (t in 0 until job.tiles) c.drawPath(outline(job, t, w, h), paint)
        } else {
            for (i in 0..job.cols) { val x = i * w / job.cols.toFloat(); c.drawLine(x, 0f, x, h.toFloat(), paint) }
            for (j in 0..job.rows) { val y = j * h / job.rows.toFloat(); c.drawLine(0f, y, w.toFloat(), y, paint) }
        }
        c.drawRect(Rect.makeWH(w.toFloat(), h.toFloat()), paint)
    }

    /** What the track [songId] at [place] of [job] paints, or null. */
    fun partFor(job: Job, place: Int, songId: String): Part? {
        if (place !in 0 until job.size) return null
        return when (job.mode) {
            Mode.MOSAIC -> {
                val picture = image(job, sourceOf(job)) ?: return null
                val t = job.order[place]
                val box = tileBox(job, t).let { b -> floatArrayOf(b[0].coerceIn(0f, 1f), b[1].coerceIn(0f, 1f), b[2].coerceIn(0f, 1f), b[3].coerceIn(0f, 1f)) }
                val target = small(picture, box)
                // A tile painted over an album: this song's pass, over the tile as painted so far.
                val pass = job.passOf.getOrElse(place) { 0 }
                val passes = job.passes.getOrElse(place) { 1 }.coerceAtLeast(1)
                val sofar = if (pass > 0) runCatching {
                    val m = Image.makeFromEncoded(File(dirOf(job.id), "painting.png").readBytes())
                    val r = org.jetbrains.skia.IRect.makeLTRB((box[0] * m.width).toInt(), (box[1] * m.height).toInt(), (box[2] * m.width).toInt().coerceAtLeast((box[0] * m.width).toInt() + 1), (box[3] * m.height).toInt().coerceAtLeast((box[1] * m.height).toInt() + 1))
                    val s = Surface.makeRasterN32Premul(r.width, r.height)
                    s.canvas.drawImageRect(m, Rect.makeLTRB(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()), Rect.makeWH(r.width.toFloat(), r.height.toFloat()), SamplingMode.LINEAR, null, true)
                    m.close()
                    s.makeImageSnapshot().also { s.close() }
                }.getOrNull() else null
                Part(
                    job.id, place, songId, target, (box[2] - box[0]) * picture.width / ((box[3] - box[1]) * picture.height).coerceAtLeast(1f),
                    ArtPainter.Part(fill = 1f, from = pass / passes.toFloat(), span = 1f / passes, signs = false, base = sofar?.let { small(it, floatArrayOf(0f, 0f, 1f, 1f)) }, words = if (job.isText) wordsOf(job, t) else null),
                    mosaic = true, tile = box,
                    piece = if (job.pieces.isNotEmpty()) job.ringsOf(t) else null,
                    base = sofar,
                    style = job.paintStyle,
                )
            }
            Mode.PHOTOS -> {
                val photo = job.photos.getOrNull(job.photoOf[place])?.let { image(job, it) } ?: return null
                val pass = job.passOf[place]
                val passes = job.passes[place].coerceAtLeast(1)
                val base = if (pass > 0) File(dirOf(job.id), "canvas_${job.photoOf[place]}.png").takeIf { it.isFile }?.let { runCatching { Image.makeFromEncoded(it.readBytes()) }.getOrNull() } else null
                Part(
                    job.id, place, songId, small(photo, floatArrayOf(0f, 0f, 1f, 1f)), photo.width / photo.height.coerceAtLeast(1).toFloat(),
                    ArtPainter.Part(fill = 1f, from = pass / passes.toFloat(), span = 1f / passes, base = base?.let { small(it, floatArrayOf(0f, 0f, 1f, 1f)) }, signs = pass == passes - 1, words = if (job.isText) wordsOf(job, job.photoOf[place]) else null),
                    mosaic = false, base = base,
                    style = job.paintStyle,
                )
            }
            Mode.WHOLE -> null
        }
    }

    /** [img]'s part [box] (0 … 1), small, for the painter to aim at. */
    /** A text part's words (see [TextPageDesk.words]), as they are; null when not kept. */
    private fun wordsOf(job: Job, part: Int): ArtCover? = runCatching {
        val img = ImageIO.read(File(dirOf(job.id), "words_$part.png")) ?: return null
        val px = IntArray(img.width * img.height)
        img.getRGB(0, 0, img.width, img.height, px, 0, img.width)
        ArtCover(img.width, img.height, px)
    }.getOrNull()

    private fun small(img: Image, box: FloatArray): ArtCover {
        val bw = (box[2] - box[0]) * img.width
        val bh = (box[3] - box[1]) * img.height
        val k = TARGET_SIDE / maxOf(bw, bh).coerceAtLeast(1f)
        val w = maxOf(1, (bw * k).toInt())
        val h = maxOf(1, (bh * k).toInt())
        val s = Surface.makeRasterN32Premul(w, h)
        s.canvas.drawImageRect(img, Rect.makeLTRB(box[0] * img.width, box[1] * img.height, box[2] * img.width, box[3] * img.height), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.LINEAR, null, true)
        val bmp = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(w, h) }
        s.readPixels(bmp, 0, 0)
        val px = IntArray(w * h) { i -> bmp.getColor(i % w, i / w) }
        bmp.close()
        s.close()
        return ArtCover(w, h, px)
    }

    /**
     * The painting [painting] (and its pigment alone, [pigment]) of [part], painted to its song's end:
     * into the mosaic (kept), or kept as its photo's painting so far; the place done; a photo's last
     * song, or the whole job, into the drawer.
     */
    @Synchronized
    fun finish(part: Part, painting: Image, pigment: Image?, hint: String) {
        val job = current()?.takeIf { it.id == part.jobId } ?: return
        if (part.place in job.done) return
        val dir = dirOf(job.id)
        when (job.mode) {
            Mode.MOSAIC -> {
                val m = mosaic(job, hint) ?: return
                val box = part.tile ?: return
                val c = m.canvas
                c.save()
                part.piece?.let { c.clipPath(pathOf(it, m.width, m.height), true) }
                val glass = if (job.isWindow) image(job, "glass.png") else null
                if (glass != null) {
                    // A window's part set as glass: each piece its own solid colour, the song's brushwork faint over it.
                    c.drawImageRect(glass, Rect.makeWH(glass.width.toFloat(), glass.height.toFloat()), Rect.makeWH(m.width.toFloat(), m.height.toFloat()), SamplingMode.LINEAR, null, true)
                    c.drawImageRect(painting, Rect.makeWH(painting.width.toFloat(), painting.height.toFloat()), scaled(box, m.width, m.height), SamplingMode.LINEAR, Paint().apply { alpha = BRUSHWORK }, true)
                } else c.drawImageRect(painting, Rect.makeWH(painting.width.toFloat(), painting.height.toFloat()), scaled(box, m.width, m.height), SamplingMode.LINEAR, null, true)
                c.restore()
                // A window's part leaded as it is set.
                if (job.isWindow) strokeRings(m, job.ringsOf(job.order[part.place]), LEAD, maxOf(4f, m.width / 240f))
                lead(job, m, hint)
                markDone(job, part.place)
                val snap = m.makeImageSnapshot()
                runCatching { File(dir, "painting.png").writeBytes(snap.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                if (current()?.finished == true) {
                    val title = titleOf(job)
                    ArtStoreDesk.keep(snap, title, null, null)
                }
                snap.close()
            }
            Mode.PHOTOS -> {
                val photo = job.photoOf[part.place]
                val last = job.passOf[part.place] == job.passes[part.place] - 1
                runCatching {
                    pigment?.let { File(dir, "canvas_$photo.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                    File(dir, "painting_$photo.png").writeBytes(painting.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                markDone(job, part.place)
                if (job.isText) {
                    // A text: each part as it ends, then the whole page.
                    if (last) ArtStoreDesk.keep(painting, tr("{0}, part {1} of {2}", "{0}, parte {1} de {2}").format3(job.title, photo + 1, job.photos.size), null, null)
                    if (current()?.finished == true) page(job)?.let { ArtStoreDesk.keep(it, job.title, null, null); it.close() }
                } else {
                    if (last) ArtStoreDesk.keep(painting, tr("Photo ${photo + 1} of ${job.photos.size}", "Foto ${photo + 1} de ${job.photos.size}"), null, null)
                    if (current()?.finished == true) montage(job)?.let { ArtStoreDesk.keep(it, tr("${job.photos.size} photos", "${job.photos.size} fotos"), null, null); it.close() }
                }
            }
            Mode.WHOLE -> Unit
        }
    }

    private fun String.format3(a: Any, b: Any, c: Any) = replace("{0}", a.toString()).replace("{1}", b.toString()).replace("{2}", c.toString())

    /** A text's painted parts as a page: one under the other on paper (two columns when many). */
    private fun page(job: Job): Image? {
        val dir = dirOf(job.id)
        val paintings = job.photos.indices.mapNotNull { File(dir, "painting_$it.png").takeIf { f -> f.isFile }?.let { f -> runCatching { Image.makeFromEncoded(f.readBytes()) }.getOrNull() } }
        if (paintings.isEmpty()) return null
        val cols = if (paintings.size > 6) 2 else 1
        val rows = (paintings.size + cols - 1) / cols
        val cellW = 900
        val cellH = cellW * 3 / 4
        val gap = 36
        val s = Surface.makeRasterN32Premul(cols * (cellW + gap) + gap, rows * (cellH + gap) + gap)
        s.canvas.clear(0xFFF0EAE0.toInt())
        for ((i, p) in paintings.withIndex()) {
            val col = i / rows
            val row = i % rows
            val k = minOf(cellW / p.width.toFloat(), cellH / p.height.toFloat())
            val w = p.width * k
            val h = p.height * k
            val x = gap + col * (cellW + gap) + (cellW - w) / 2
            val y = gap + row * (cellH + gap) + (cellH - h) / 2
            s.canvas.drawImageRect(p, Rect.makeWH(p.width.toFloat(), p.height.toFloat()), Rect.makeXYWH(x, y, w, h), SamplingMode.LINEAR, null, true)
            p.close()
        }
        return s.makeImageSnapshot().also { s.close() }
    }

    /** All the photos' paintings together, as a sheet of them on a wall. */
    private fun montage(job: Job): Image? {
        val dir = dirOf(job.id)
        val paintings = job.photos.indices.mapNotNull { File(dir, "painting_$it.png").takeIf { f -> f.isFile }?.let { f -> runCatching { Image.makeFromEncoded(f.readBytes()) }.getOrNull() } }
        if (paintings.isEmpty()) return null
        val cols = kotlin.math.ceil(kotlin.math.sqrt(paintings.size.toDouble())).toInt()
        val rows = (paintings.size + cols - 1) / cols
        val cell = 640
        val gap = 32
        val s = Surface.makeRasterN32Premul(cols * (cell + gap) + gap, rows * (cell + gap) + gap)
        s.canvas.clear(0xFF2A2724.toInt())
        for ((i, p) in paintings.withIndex()) {
            val k = cell / maxOf(p.width, p.height).toFloat()
            val w = p.width * k
            val h = p.height * k
            val x = gap + (i % cols) * (cell + gap) + (cell - w) / 2
            val y = gap + (i / cols) * (cell + gap) + (cell - h) / 2
            s.canvas.drawImageRect(p, Rect.makeWH(p.width.toFloat(), p.height.toFloat()), Rect.makeXYWH(x, y, w, h), SamplingMode.LINEAR, null, true)
            p.close()
        }
        return s.makeImageSnapshot().also { s.close() }
    }

    const val MAX_TILES = 400
    private const val KEEP_SIDE = 2048
    private const val READ_SIDE = 256
    private const val MOSAIC_SIDE = 3072
    private const val TARGET_SIDE = 128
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
