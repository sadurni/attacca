package com.sadurni.attacca.ui.art

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import com.sadurni.attacca.AttaccaApp
import com.sadurni.attacca.tv.TvArt
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Art-tacca for a TV that shows it (through the Attacca TV app): a painting of its own, apart from
 * the app's and the wallpaper's, painted off screen (a GL surface of the TV's size, on a thread of
 * its own) from what plays; with each step the squares that changed ([TvArt]) wait in [out] for
 * the World's connection to take them.
 */
internal class TvArtPainter(private val context: Context) {
    private val app get() = context.applicationContext as AttaccaApp
    private val thread = HandlerThread("Attacca TV Art-tacca").apply { start() }
    private val handler = Handler(thread.looper)
    private val feed = ArtFeed()
    private val renderer = ArtRenderer(feed, strip = false, state = ArtCanvasState())
    private val art = TvArt()
    private val levels = FloatArray(3)

    /** The squares to send, in order. */
    val out = ConcurrentLinkedQueue<ByteArray>()

    /** What still waits to go to the TV (set by the sender): no new squares while it is much. */
    @Volatile var backlog = 0

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var config: EGLConfig? = null
    private var w = 0
    private var h = 0
    @Volatile private var wantW = 0
    @Volatile private var wantH = 0
    @Volatile private var running = false
    private var songFor: String? = null
    private var lastPicture = 0L
    private var pixels: ByteBuffer? = null
    private var rgba: IntArray? = null

    /** Painting for a picture of [width] × [height] (multiples of [TvArt.PIECE]); again each time it is said. */
    fun want(width: Int, height: Int) {
        wantW = width
        wantH = height
        if (!running) {
            running = true
            handler.post(step)
        }
    }

    /** No picture wanted now (the painting stays, for when it is again). */
    fun pause() {
        running = false
    }

    /** A new connection: the whole picture again. */
    fun reset() = handler.post { art.reset(); out.clear() }

    fun close() {
        running = false
        handler.post {
            release()
            thread.quitSafely()
        }
    }

    private val step = object : Runnable {
        override fun run() {
            if (!running) return
            handler.postDelayed(this, STEP_MS)
            runCatching { paint() }
        }
    }

    private fun paint() {
        val ww = wantW
        val wh = wantH
        if (ww <= 0 || wh <= 0) return
        if (ww != w || wh != h) {
            if (!makeSurface(ww, wh)) return
        }
        // What plays, as the wallpaper follows it.
        val id = ArtNow.mediaId
        if (id != null && id != songFor) {
            songFor = id
            val analysis = app.analysisResults.value[id]
            val end = ArtNow.clipEndMs ?: analysis?.durationMs ?: 0L
            feed.song = kotlinx.coroutines.runBlocking { artSongOf(context, id, analysis, ArtNow.clipStartMs, end, ArtNow.title) }
        }
        feed.positionFor = id
        feed.positionMs = ArtNow.positionMs
        feed.positionAtNs = ArtNow.atNs
        feed.playing = ArtNow.playing
        val ui = app.settings.ui.value
        feed.paintOver = ui.artPaintOver
        feed.style = com.sadurni.attacca.art.ArtStyle.of(ui.artStyle)
        feed.subject = com.sadurni.attacca.art.ArtSubject.of(ui.artSubject)
        feed.likeness = ui.artLikeness
        val heard = app.dspEngine.heardLevels(levels)
        if (heard) System.arraycopy(levels, 0, feed.levels, 0, 3)
        feed.heard = heard
        renderer.onDrawFrame(null)
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastPicture < TvArt.EVERY_MS || backlog > BACKLOG) return
        lastPicture = now
        val buf = pixels?.takeIf { it.capacity() == w * h * 4 } ?: ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder()).also { pixels = it }
        buf.position(0)
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        val words = rgba?.takeIf { it.size == w * h } ?: IntArray(w * h).also { rgba = it }
        buf.position(0)
        buf.asIntBuffer().get(words)
        val argb = IntArray(w * h)
        // (The surface's rows go from the bottom up; each word is R, G, B, A from its lowest byte up.)
        for (y in 0 until h) {
            val from = (h - 1 - y) * w
            val row = y * w
            for (x in 0 until w) {
                val v = words[from + x]
                argb[row + x] = (0xFF shl 24) or ((v and 0xFF) shl 16) or (v and 0xFF00) or ((v ushr 16) and 0xFF)
            }
        }
        out.addAll(art.changes(argb, w, h, now))
    }

    /** The off-screen surface of [width] × [height], with its GL context (made once). */
    private fun makeSurface(width: Int, height: Int): Boolean {
        if (display == EGL14.EGL_NO_DISPLAY) {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) || count[0] == 0) return false
            config = configs[0]
            eglContext = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            if (eglContext == EGL14.EGL_NO_CONTEXT) return false
        }
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        surface = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height, EGL14.EGL_NONE), 0)
        if (surface == EGL14.EGL_NO_SURFACE) return false
        val first = w == 0
        if (!EGL14.eglMakeCurrent(display, surface, surface, eglContext)) return false
        if (first) renderer.onSurfaceCreated(null, null)
        renderer.onSurfaceChanged(null, width, height)
        w = width
        h = height
        art.reset()
        return true
    }

    private fun release() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, eglContext)
        EGL14.eglTerminate(display)
        display = EGL14.EGL_NO_DISPLAY
        surface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
    }

    companion object {
        /** The painter's steps, ms apart. */
        const val STEP_MS = 100L

        /** No new squares while more than this waits to go. */
        const val BACKLOG = 192 * 1024
        private const val EGL_OPENGL_ES3_BIT = 0x40
    }
}
