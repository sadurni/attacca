package com.sadurni.attaccaplg.ui.art

import com.sadurni.attacca.art.ArtSong
import com.sadurni.attacca.art.ArtStyle
import com.sadurni.attacca.art.ArtSubject
import com.sadurni.attacca.diorama.LiveLevels
import com.sadurni.attacca.tv.TvArt
import com.sadurni.attaccaplg.ui.AppState
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Art-tacca for a TV that shows it (through [com.sadurni.attaccaplg.ui.TvLink]): a painter of its own
 * (the window's own goes on as it is), painting what plays in the style chosen in Art-tacca, at the
 * size the TV asks; with each step the squares that changed ([TvArt]). Only from the TV's thread.
 */
class TvArtFeed internal constructor(private val state: AppState) : com.sadurni.attaccaplg.ui.TvArtSource {
    private val canvas = ArtDeskCanvas()
    private val art = TvArt()
    private val live = LiveLevels()
    private val raw = FloatArray(3)
    private val loader = Executors.newSingleThreadExecutor { r -> Thread(r, "Attacca TV Art-tacca song").apply { isDaemon = true } }
    private var song: ArtSong? = null
    private var loading: Future<ArtSong?>? = null
    private var loadingFor: String? = null
    private var lastStepMs = 0L
    private var lastPictureMs = 0L

    /** A new connection: the whole picture again. */
    fun reset() = art.reset()

    /**
     * The painter's next step (at most every [STEP_MS]) and, every [TvArt.EVERY_MS], the messages with
     * the squares of a [w] × [h] picture that changed (none in between).
     */
    override fun step(w: Int, h: Int, nowMs: Long): List<ByteArray> {
        if (nowMs - lastStepMs < STEP_MS) return emptyList()
        lastStepMs = nowMs
        val p = state.player
        val item = p.queue.getOrNull(p.index)
        // What the painter needs of the song: made aside (covers are read), the painting going on meanwhile.
        if (item != null && song?.id != item.path && loadingFor != item.path) {
            loadingFor = item.path
            val cutStart = p.cutStartMs
            val cutEnd = p.cutEndMs.takeIf { it > cutStart } ?: p.durationMs
            loading = loader.submit<ArtSong?> { runCatching { artSongOf(state, item, cutStart, cutEnd) }.getOrNull() }
        }
        loading?.takeIf { it.isDone }?.let { f ->
            song = runCatching { f.get() }.getOrNull()
            loading = null
            loadingFor = null
        }
        live.update(if (p.heardLevels(raw)) raw else null, nowMs)
        val sg = song
        val songMs = if (sg != null && sg.id == item?.path) (p.positionMs - p.cutStartMs).toDouble() else -1.0
        val prefs = state.prefs
        val shown = canvas.frame(
            sg, songMs, p.playing, live.level, live.low, live.high, live.onsetAtMs, null, nowMs,
            ArtStyle.of(prefs["art_style"] ?: "WATERCOLOUR"), prefs["art_paint_over"] == "true", w, h,
            ArtSubject.of(prefs["art_subject"]), prefs["art_likeness"]?.toFloatOrNull() ?: 1f,
        ) { image, _ -> image.close() } ?: return emptyList()
        if (nowMs - lastPictureMs < TvArt.EVERY_MS) { shown.close(); return emptyList() }
        lastPictureMs = nowMs
        val pixels = pixelsOf(shown, w, h)
        shown.close()
        return art.changes(pixels, w, h, nowMs)
    }

    /** [image] filling [w] × [h] (a little cut off where the shapes differ), as ARGB. */
    private fun pixelsOf(image: org.jetbrains.skia.Image, w: Int, h: Int): IntArray {
        val s = Surface.makeRasterN32Premul(w, h)
        val k = maxOf(w / image.width.toFloat(), h / image.height.toFloat())
        val dw = image.width * k
        val dh = image.height * k
        s.canvas.drawImageRect(
            image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
            Rect.makeXYWH((w - dw) / 2, (h - dh) / 2, dw, dh), SamplingMode.LINEAR, null, true,
        )
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        s.readPixels(bitmap, 0, 0)
        s.close()
        val bytes = bitmap.readPixels() ?: ByteArray(w * h * 4)
        bitmap.close()
        return IntArray(w * h) { i ->
            val o = i * 4
            (0xFF shl 24) or ((bytes[o + 2].toInt() and 0xFF) shl 16) or ((bytes[o + 1].toInt() and 0xFF) shl 8) or (bytes[o].toInt() and 0xFF)
        }
    }

    override fun close() {
        loader.shutdownNow()
        canvas.close()
    }

    companion object {
        /** The painter's steps for the TV, ms apart. */
        const val STEP_MS = 100L
    }
}
