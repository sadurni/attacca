package com.sadurni.attacca.emup

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.nio.ByteBuffer
import java.util.zip.Inflater

/** A song's level, as Attacca worked it out (TvGame in Attacca's core). */
class Plan(
    val title: String,
    /** The position at the song's start. */
    val zero: Int,
    val length: Long,
    val place: Int,
    val world: Int,
    /** Sky top, sky bottom, far, middle, near, accent, light. */
    val col: IntArray,
    val night: Float, val storm: Float, val rain: Float, val bpm: Float, val energy: Float,
    val peak: Int, val bossAt: Int,
    /** How loud, every 250 ms. */
    val loud: ByteArray,
    val ev: Array<Ev>,
    val festive: Int, val kings: Boolean, val show: Boolean,
    /** The ways on from a base (the game by bases): songs coming in Attacca's list. */
    val ways: Array<Way> = emptyArray(),
) {
    fun titled(t: String) = Plan(t, zero, length, place, world, col, night, storm, rain, bpm, energy, peak, bossAt, loud, ev, festive, kings, show, ways)

    /** One way on: the song [offset] ahead in the list, which way ([ONWARD], [CALMER], [FIERCER]), how lively (0 … 1), its title. */
    class Way(val offset: Int, val kind: Int, val energy: Float, val title: String)

    /** One monster (or first-aid kit): when (ms from the song's start), what, where, how fierce, how many. */
    class Ev(val at: Long, val kind: Int, val lane: Int, val strength: Int, val count: Int)

    companion object {
        const val WALKER = 1; const val RUNNER = 2; const val LEAPER = 3; const val BOSS = 4; const val HEALTH = 5
        const val STREET = 0; const val CRYPT = 1
        const val ONWARD = 0; const val CALMER = 1; const val FIERCER = 2
        const val FEST_CHRISTMAS = 1; const val FEST_ORTHODOX = 2; const val FEST_DIWALI = 3; const val FEST_EID = 4; const val FEST_LUNAR = 5; const val FEST_SHOGATSU = 6

        fun read(b: ByteBuffer): Plan? = runCatching {
            if (b.get().toInt() != 1) return null
            val zero = b.int
            val length = b.int.toLong() and 0xFFFFFFFFL
            val title = ByteArray(b.get().toInt() and 0xFF).also { b.get(it) }
            val place = b.get().toInt() and 0xFF
            val world = b.get().toInt() and 0xFF
            val col = IntArray(7) { rgb8(b.get().toInt() and 0xFF, b.get().toInt() and 0xFF, b.get().toInt() and 0xFF) }
            val night = b.float; val storm = b.float; val rain = b.float; val bpm = b.float; val energy = b.float
            val peak = b.int; val bossAt = b.int
            val loud = ByteArray(b.short.toInt() and 0xFFFF).also { b.get(it) }
            val n = minOf(b.short.toInt() and 0xFFFF, b.remaining() / 8)
            val ev = Array(n) { Ev(b.int.toLong() and 0xFFFFFFFFL, b.get().toInt() and 0xFF, b.get().toInt() and 0xFF, b.get().toInt() and 0xFF, b.get().toInt() and 0xFF) }
            var festive = 0; var kings = false; var show = false
            if (b.remaining() >= 3) { festive = b.get().toInt(); kings = b.get().toInt() != 0; show = b.get().toInt() != 0 }
            val ways = ArrayList<Way>()
            if (b.remaining() >= 1) {
                repeat(b.get().toInt() and 0xFF) {
                    if (b.remaining() < 4) return@repeat
                    val offset = b.get().toInt() and 0xFF; val kind = b.get().toInt() and 0xFF; val e = (b.get().toInt() and 0xFF) / 255f
                    val t = ByteArray(minOf(b.get().toInt() and 0xFF, b.remaining())).also { b.get(it) }
                    ways += Way(offset, kind, e, String(t, Charsets.ISO_8859_1))
                }
            }
            Plan(String(title, Charsets.ISO_8859_1), zero, length, place, world, col, night, storm, rain, bpm, energy, peak, bossAt, loud, ev, festive, kings, show, ways.toTypedArray())
        }.getOrNull()
    }
}

/**
 * Attacca'em'up and Attacca, on the phone itself: it connects to Attacca's media session, reads what
 * plays from it and asks, every second, for each song's level (as Attacca TV's app does for a TV);
 * the levels come back as the World's messages (a GAME message, deflated). Or, playing in Attacca
 * World, the World itself and the game in it ([inWorld]: the shots go back as lines). No network at all.
 */
class Link(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var connecting = false
    private var connection = (System.currentTimeMillis() % 100000).toInt() + 1

    /**
     * Playing in Attacca World (Attacca sends the World and the game in it, [world] draws it) or in
     * the street (each song's level only).
     */
    @Volatile var inWorld = false

    /** Where the World's messages go. */
    var world: WorldView? = null

    /** The game's state after each frame (the HUNT message, after its type), on the main thread. */
    var onHunt: ((java.nio.ByteBuffer) -> Unit)? = null

    /** The World again from the start (the graphics lost what they had): Attacca sends it all afresh. */
    fun worldAgain() = main.post { connection++; lastAsk = 0; world?.reset() }

    /** A line of the game in the World to Attacca ("shot 0 0.5 0.5 1234"…). */
    fun hunt(line: String) = main.post {
        controller?.sendCustomCommand(SessionCommand(ACTION_TV_HUNT, Bundle.EMPTY), Bundle().apply { putString("line", line) })
    }
    private var lastTry = 0L
    private var lastAsk = 0L

    @Volatile var title = ""; private set
    @Volatile var positionMs = 0L; private set
    @Volatile var atMs = 0L; private set
    @Volatile var playing = false; private set
    /** Whether Attacca's session is reachable. */
    @Volatile var connected = false; private set
    /** Whether anything plays there. */
    @Volatile var known = false; private set
    @Volatile private var fresh: Plan? = null

    fun start() { main.post(tick) }

    fun stop() {
        main.removeCallbacks(tick)
        controller?.release()
        controller = null
        connected = false
    }

    /** A level newly come, or null. */
    fun takePlan(): Plan? { val p = fresh; fresh = null; return p }

    /** The song again from its start (the player fell). */
    fun restart() = main.post { controller?.let { it.seekTo(0); it.play() } }

    /** By bases: the song [offset] ahead in Attacca's list next, now (a way on chosen). */
    fun go(offset: Int) = game("go", offset.toLong())

    /** Attacca's music paused or played on (and the game with it). */
    fun toggle() = main.post { controller?.let { if (it.isPlaying) it.pause() else it.play() } }

    /** By bases: back to [ms] of the song (its base not cleared yet and the song nearly over). */
    fun hold(ms: Long) = game("hold", ms)

    private fun game(what: String, n: Long) = main.post {
        controller?.sendCustomCommand(SessionCommand(ACTION_TV_GAME, Bundle.EMPTY), Bundle().apply { putString("do", what); putLong("number", n) })
    }

    private val tick = object : Runnable {
        override fun run() {
            main.postDelayed(this, 100)
            val c = controller
            val now = System.currentTimeMillis()
            if (c == null) {
                if (!connecting && now - lastTry > 2000) connect()
                known = false
                return
            }
            val item = c.currentMediaItem
            known = item != null
            title = item?.mediaMetadata?.let { (it.title ?: it.displayTitle)?.toString() } ?: ""
            positionMs = c.currentPosition
            playing = c.isPlaying
            atMs = now
            if (now - lastAsk > 1000) {
                lastAsk = now
                c.sendCustomCommand(SessionCommand(ACTION_TV_WORLD, Bundle.EMPTY), Bundle().apply {
                    putInt("width", G.W.toInt().coerceIn(320, 1400)); putInt("height", 480); putInt("connection", connection); putInt("version", 2)
                    putString("what", if (inWorld) "WH" else "G")
                })
            }
        }
    }

    private fun connect() {
        connecting = true
        lastTry = System.currentTimeMillis()
        val token = SessionToken(context, ComponentName(ATTACCA, "$ATTACCA.playback.PlaybackService"))
        val future = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onCustomCommand(controller: MediaController, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                    if (command.customAction == ACTION_TV_WORLD_DATA) {
                        for (i in 0 until args.getInt("parts", 0)) {
                            val m = args.getByteArray("part$i") ?: continue
                            if (m.size > 5) runCatching { handle(m, 4, m.size - 4) }
                        }
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                override fun onDisconnected(controller: MediaController) {
                    this@Link.controller = null
                    connected = false
                }
            })
            .buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            connected = true
            lastAsk = 0
        }, { main.post(it) })
    }

    private var joined: ByteArray? = null

    private fun handle(m: ByteArray, from: Int, length: Int) {
        val b = ByteBuffer.wrap(m, from, length)
        when (b.get().toInt()) {
            PACKED -> {
                val whole = b.int
                if (whole <= 0 || whole > 4 shl 20) return
                val out = ByteArray(whole)
                val inf = Inflater(true)
                inf.setInput(m, b.position(), from + length - b.position())
                var got = 0
                while (got < whole && !inf.finished()) {
                    val n = inf.inflate(out, got, whole - got)
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                    got += n
                }
                inf.end()
                if (got == whole) handle(out, 0, whole)
            }
            SLICE -> {
                val whole = b.int; val at = b.int; val n = from + length - b.position()
                if (whole <= 0 || whole > 4 shl 20 || at < 0 || at + n > whole) return
                if (at == 0) joined = ByteArray(whole)
                val j = joined ?: return
                if (j.size != whole) return
                System.arraycopy(m, b.position(), j, at, n)
                if (at + n == whole) { joined = null; handle(j, 0, whole) }
            }
            GAME -> Plan.read(b)?.let { fresh = it }
            HUNT -> onHunt?.invoke(b)
            else -> world?.receive(m[from].toInt(), b)
        }
    }

    companion object {
        const val ATTACCA = "com.sadurni.attacca"
        private const val ACTION_TV_WORLD = "com.sadurni.attacca.TV_WORLD"
        private const val ACTION_TV_WORLD_DATA = "com.sadurni.attacca.TV_WORLD_DATA"
        private const val ACTION_TV_GAME = "com.sadurni.attacca.TV_GAME"
        private const val ACTION_TV_HUNT = "com.sadurni.attacca.TV_HUNT"
        private const val PACKED = 5; private const val SLICE = 6; private const val GAME = 9; private const val HUNT = 11
    }
}
