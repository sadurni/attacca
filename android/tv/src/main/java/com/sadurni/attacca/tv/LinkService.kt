package com.sadurni.attacca.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.sadurni.attacca.tv.TvProtocol.isHome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors

/**
 * The link: reads what Attacca plays from its media session (on the phone, no network) and sends
 * it to Attacca TV on the home network ([TvProtocol]), a few times a second; the TV's remote comes
 * back as play / pause, next, previous, volume and favourite. Only private addresses are sent to or
 * heard from ([TvProtocol.isHome]). Runs in the foreground while it is on.
 *
 * While the TV shows Attacca O'rama it asks for it: the ask is passed on to Attacca, which draws
 * it (with the sound it plays) and hands each frame back here, to be sent on to that TV alone.
 * While it shows Attacca World it connects ([TvProtocol.WORLD_PORT]): Attacca is told, works the
 * world out and hands what the TV needs back here, to be passed on over that connection.
 */
class LinkService : Service() {

    /** What the screen shows of the link. */
    data class Status(
        val running: Boolean = false,
        val attacca: Boolean = false,
        val tv: String? = null,
        val title: String? = null,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var extras: Bundle = Bundle.EMPTY
    private var socket: DatagramSocket? = null
    private val heard = TvProtocol.Heard()
    private var multicast: WifiManager.MulticastLock? = null
    private var lastConnectTry = 0L

    @Volatile private var tv: InetAddress? = null

    /** The TV showing the World (its connection), its size, the connection's number, what waits to go to it. */
    @Volatile private var worldClient: java.net.Socket? = null
    @Volatile private var worldSize = 640 to 480
    @Volatile private var worldVersion = 1
    /** The TV's latest line: what shows over the connection (the World, Art-tacca's picture) and their sizes. */
    @Volatile private var worldLine = ""
    @Volatile private var worldConnection = 0
    private var worldServer: java.net.ServerSocket? = null
    private val worldQueue = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
    private val worldQueued = java.util.concurrent.atomic.AtomicLong()
    private var lastWorldAsk = 0L

    /** The TV that asked for O'rama lately, and until when its frames are sent to it. */
    @Volatile private var wantFrom: InetAddress? = null
    @Volatile private var wantUntil = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startInForeground()
        multicast = (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
            ?.createMulticastLock("Attacca TV")?.apply { setReferenceCounted(false); acquire() }
        openSocket()
        openWorld()
        connect()
        handler.post(tick)
        _status.value = _status.value.copy(running = true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        controllerFuture?.let(MediaController::releaseFuture)
        controller = null
        socket?.close()
        socket = null
        runCatching { worldServer?.close() }
        worldServer = null
        runCatching { worldClient?.close() }
        worldClient = null
        multicast?.release()
        io.shutdown()
        _status.value = Status()
        super.onDestroy()
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, LinkService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop), stop)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    /** Attacca's media session, read on the phone itself. */
    private fun connect() {
        if (controllerFuture != null) return
        lastConnectTry = System.currentTimeMillis()
        val token = SessionToken(this, ComponentName(ATTACCA, "$ATTACCA.playback.PlaybackService"))
        val future = MediaController.Builder(this, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    this@LinkService.extras = extras
                }

                // A frame of O'rama drawn by Attacca: on to the TV that asked for it; the World's, over its connection.
                override fun onCustomCommand(controller: MediaController, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                    if (command.customAction == ACTION_TV_WORLD_DATA && worldClient != null) {
                        for (i in 0 until args.getInt(TV_PARTS, 0)) {
                            val m = args.getByteArray("$TV_PART$i") ?: continue
                            // Behind (a slow network): frames are let go, never the land or the figures.
                            if (worldQueued.get() > WORLD_BACKLOG && m.size > 4 && (m[4].toInt() == WORLD_FRAME || m[4].toInt() == WORLD_FRAME2)) continue
                            worldQueued.addAndGet(m.size.toLong())
                            worldQueue.offer(m)
                        }
                    }
                    if (command.customAction == ACTION_TV_FRAME) {
                        val to = wantFrom
                        if (to != null && System.currentTimeMillis() < wantUntil && isHome(to)) {
                            val parts = (0 until args.getInt(TV_PARTS, 0)).mapNotNull { args.getByteArray("$TV_PART$it") }
                            io.execute {
                                val s = socket ?: return@execute
                                for (p in parts) runCatching { s.send(DatagramPacket(p, p.size, to, TvProtocol.STATE_PORT)) }
                            }
                        }
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                override fun onDisconnected(controller: MediaController) {
                    this@LinkService.controller = null
                    controllerFuture = null
                    _status.value = _status.value.copy(attacca = false)
                }
            })
            .buildAsync()
        controllerFuture = future
        future.addListener({
            val c = runCatching { future.get() }.getOrNull()
            if (c == null) {
                controllerFuture = null
                _status.value = _status.value.copy(attacca = false)
                return@addListener
            }
            controller = c
            extras = c.sessionExtras
            _status.value = _status.value.copy(attacca = true)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun openSocket() {
        val s = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(TvProtocol.COMMAND_PORT))
            }
        }.getOrNull() ?: return
        socket = s
        Thread({
            val buf = ByteArray(512)
            while (socket === s) {
                val packet = DatagramPacket(buf, buf.size)
                runCatching { s.receive(packet) }.getOrElse { break }
                if (!isHome(packet.address)) continue
                val what = TvProtocol.request(packet.data, packet.length) ?: continue
                if (what == "want") {
                    val size = TvProtocol.wanted(packet.data, packet.length) ?: continue
                    val from = packet.address
                    wantFrom = from
                    wantUntil = System.currentTimeMillis() + WANT_MS
                    handler.post {
                        if (tv != from) {
                            tv = from
                            _status.value = _status.value.copy(tv = from.hostAddress)
                        }
                        controller?.sendCustomCommand(
                            SessionCommand(ACTION_TV_ORAMA, Bundle.EMPTY),
                            Bundle().apply { putInt(TV_WIDTH, size.first); putInt(TV_HEIGHT, size.second) },
                        )
                    }
                    continue
                }
                if (!heard.first(packet.address, packet.data, packet.length)) continue
                val from = packet.address
                handler.post {
                    if (tv != from) {
                        tv = from
                        _status.value = _status.value.copy(tv = from.hostAddress)
                    }
                    if (what != "hello") command(what)
                }
            }
        }, "Attacca TV commands").apply { isDaemon = true }.start()
    }

    /** The TV showing the World connects here; one at a time (a new one takes its place). */
    private fun openWorld() {
        val server = runCatching { java.net.ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(TvProtocol.WORLD_PORT)) } }.getOrNull() ?: return
        worldServer = server
        Thread({
            while (worldServer === server) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                if (!isHome(client.inetAddress)) { runCatching { client.close() }; continue }
                val line = StringBuilder()
                runCatching {
                    client.soTimeout = 5000
                    val input = client.getInputStream()
                    while (line.length < 64) {
                        val c = input.read()
                        if (c < 0 || c == 10) break
                        line.append(c.toChar())
                    }
                }
                val size = TvProtocol.worldSize(line.toString())
                if (size == null) { runCatching { client.close() }; continue }
                runCatching { worldClient?.close() }
                worldQueue.clear()
                worldQueued.set(0)
                worldSize = size
                worldVersion = TvProtocol.worldVersion(line.toString())
                worldLine = line.toString()
                worldConnection++
                worldClient = client
                lastWorldAsk = 0L
                Thread({ writeWorld(client) }, "Attacca TV World").apply { isDaemon = true }.start()
                if (worldVersion >= 2) Thread({ readWorld(client) }, "Attacca TV World lines").apply { isDaemon = true }.start()
            }
        }, "Attacca TV World link").apply { isDaemon = true }.start()
    }

    /** The TV says its line again when what shows changes: Attacca is told at once. */
    private fun readWorld(client: java.net.Socket) {
        val input = runCatching { client.getInputStream() }.getOrNull() ?: return
        val line = StringBuilder()
        while (worldClient === client) {
            val c = try { input.read() } catch (_: java.net.SocketTimeoutException) { continue } catch (_: Exception) { -1 }
            if (c < 0) break
            if (c != 10) { if (line.length < 96) line.append(c.toChar()); continue }
            val said = line.toString()
            line.setLength(0)
            // Attacca'em'up in the World: its shots, to Attacca at once.
            TvProtocol.huntLine(said)?.let { hunt ->
                handler.post {
                    controller?.sendCustomCommand(SessionCommand(ACTION_TV_HUNT, Bundle.EMPTY), Bundle().apply { putString(TV_HUNT_LINE, hunt) })
                }
                continue
            }
            if (!said.startsWith("ATVW ")) continue
            TvProtocol.worldSize(said)?.let { worldSize = it }
            worldLine = said
            lastWorldAsk = 0L
        }
    }

    private fun writeWorld(client: java.net.Socket) {
        try {
            client.tcpNoDelay = true
            val out = java.io.BufferedOutputStream(client.getOutputStream(), 64 * 1024)
            while (worldClient === client) {
                val m = worldQueue.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                worldQueued.addAndGet(-m.size.toLong())
                out.write(m)
                if (worldQueue.isEmpty()) out.flush()
            }
        } catch (_: Exception) {
            // The TV went away (or shows something else now).
        } finally {
            runCatching { client.close() }
            if (worldClient === client) worldClient = null
        }
    }

    /** A few times a second: what plays, to the TV. */
    private val tick = object : Runnable {
        override fun run() {
            val c = controller
            if (c == null && controllerFuture == null && System.currentTimeMillis() - lastConnectTry > RECONNECT_MS) connect()
            // A TV shows the World: Attacca is told so now and then (it stops a moment after this stops).
            if (c != null && worldClient != null && System.currentTimeMillis() - lastWorldAsk > 1000) {
                lastWorldAsk = System.currentTimeMillis()
                val (w, h) = worldSize
                val line = worldLine
                val (world, art) = TvProtocol.worldShows(line)
                val artSize = TvProtocol.artSize(line)
                c.sendCustomCommand(
                    SessionCommand(ACTION_TV_WORLD, Bundle.EMPTY),
                    Bundle().apply {
                        putInt(TV_WIDTH, w); putInt(TV_HEIGHT, h); putInt(TV_CONNECTION, worldConnection); putInt(TV_VERSION, worldVersion)
                        val game = TvProtocol.gameShown(line) && getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_GAME, true)
                        val hunt = TvProtocol.huntShown(line) && getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_GAME, true)
                        putString(TV_WHAT, (if (world) "W" else "") + (if (art && artSize != null) "A" else "") + (if (game) "G" else "") + (if (hunt) "H" else "") + (if (TvProtocol.swellShown(line)) "S" else ""))
                        if (artSize != null) { putInt(TV_ART_WIDTH, artSize.first); putInt(TV_ART_HEIGHT, artSize.second) }
                    },
                )
            }
            val state = c?.let(::stateOf)
            if (state?.title != _status.value.title) _status.value = _status.value.copy(title = state?.title)
            val bytes = TvProtocol.packet(state)
            val manual = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_ADDRESS, null)
            val known = tv
            io.execute { send(bytes, known, manual) }
            handler.postDelayed(this, TvProtocol.SEND_MS)
        }
    }

    private fun stateOf(c: MediaController): TvProtocol.State? {
        val item = c.currentMediaItem ?: return null
        val m = c.mediaMetadata
        val mine = extras.getString(TV_ID) == item.mediaId
        val audio = getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return TvProtocol.State(
            title = (m.title ?: m.displayTitle ?: "").toString(),
            artist = (m.artist ?: "").toString(),
            album = (m.albumTitle ?: "").toString(),
            positionMs = c.currentPosition,
            durationMs = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L,
            playing = c.isPlaying,
            energy = if (mine) extras.getFloat(TV_ENERGY, -1f) else -1f,
            positivity = if (mine) extras.getFloat(TV_POSITIVITY, -1f) else -1f,
            bpm = if (mine) extras.getFloat(TV_BPM, 0f) else 0f,
            mood = if (mine) extras.getString(TV_MOOD).orEmpty() else "",
            favourite = mine && extras.getBoolean(TV_FAVORITE, false),
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max,
            place = c.currentMediaItemIndex + 1,
            count = c.mediaItemCount,
        )
    }

    /** To everyone on the home network, to the TV once known, and to an address given by hand. Never elsewhere. */
    private fun send(bytes: ByteArray, known: InetAddress?, manual: String?) {
        val s = socket ?: return
        val targets = LinkedHashSet<InetAddress>()
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        // Each home network's own broadcast (some routers pass only that one).
        runCatching {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (a in nif.interfaceAddresses) a.broadcast?.let(targets::add)
            }
        }
        known?.let(targets::add)
        manual?.trim()?.takeIf { it.isNotEmpty() }?.let { a -> runCatching { InetAddress.getByName(a) }.getOrNull()?.let(targets::add) }
        for (t in targets) if (isHome(t)) runCatching { s.send(DatagramPacket(bytes, bytes.size, t, TvProtocol.STATE_PORT)) }
    }

    private fun command(what: String) {
        val c = controller ?: return
        val audio = getSystemService(AudioManager::class.java)
        val game = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_GAME, true)
        when (what.substringBefore(' ')) {
            "toggle" -> if (c.isPlaying) c.pause() else c.play()
            "next" -> c.seekToNext()
            "prev" -> c.seekToPrevious()
            "volup" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            "voldown" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            "fav" -> c.sendCustomCommand(SessionCommand(ACTION_FAVORITE, Bundle.EMPTY), Bundle.EMPTY)
            // Attacca'em'up: both players fell, the level (the song) again.
            "restart" -> if (game) {
                c.seekTo(0)
                c.play()
            }
            // By bases: a way on chosen, or the song held (Attacca does both, blending).
            "go", "hold" -> if (game) TvProtocol.number(what)?.let { n ->
                c.sendCustomCommand(SessionCommand(ACTION_TV_GAME, Bundle.EMPTY), Bundle().apply {
                    putString("do", what.substringBefore(' '))
                    putLong("number", n)
                })
            }
        }
    }

    companion object {
        private const val ATTACCA = "com.sadurni.attacca"
        private const val ACTION_FAVORITE = "com.sadurni.attacca.FAVORITE"
        private const val ACTION_TV_GAME = "com.sadurni.attacca.TV_GAME"
        private const val TV_ID = "attacca.tv.id"
        private const val TV_ENERGY = "attacca.tv.energy"
        private const val TV_POSITIVITY = "attacca.tv.positivity"
        private const val TV_BPM = "attacca.tv.bpm"
        private const val TV_MOOD = "attacca.tv.mood"
        private const val TV_FAVORITE = "attacca.tv.favorite"
        private const val ACTION_TV_ORAMA = "com.sadurni.attacca.TV_ORAMA"
        private const val ACTION_TV_FRAME = "com.sadurni.attacca.TV_FRAME"
        private const val TV_WIDTH = "width"
        private const val TV_HEIGHT = "height"
        private const val TV_PARTS = "parts"
        private const val TV_PART = "part"
        private const val WANT_MS = 2_000L
        private const val ACTION_TV_WORLD = "com.sadurni.attacca.TV_WORLD"
        private const val ACTION_TV_WORLD_DATA = "com.sadurni.attacca.TV_WORLD_DATA"
        private const val ACTION_TV_HUNT = "com.sadurni.attacca.TV_HUNT"
        private const val TV_HUNT_LINE = "line"
        private const val TV_CONNECTION = "connection"
        private const val TV_VERSION = "version"
        private const val TV_WHAT = "what"
        private const val TV_ART_WIDTH = "art_width"
        private const val TV_ART_HEIGHT = "art_height"
        private const val WORLD_FRAME = 4
        private const val WORLD_FRAME2 = 7

        /** Waiting to go to the TV beyond this, frames are let go (the land, figures and their slices never). */
        private const val WORLD_BACKLOG = 256L * 1024
        private const val CHANNEL = "link"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.sadurni.attacca.tv.STOP"
        private const val RECONNECT_MS = 5_000L
        const val PREFS = "tv"
        const val KEY_ADDRESS = "address"
        const val KEY_GAME = "game"

        private val _status = MutableStateFlow(Status())
        val status: StateFlow<Status> = _status.asStateFlow()

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, LinkService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LinkService::class.java))
        }
    }
}
