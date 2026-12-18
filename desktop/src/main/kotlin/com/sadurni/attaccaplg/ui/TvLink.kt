package com.sadurni.attaccaplg.ui

import com.sadurni.attacca.tv.TvProtocol
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import javax.swing.SwingUtilities

/**
 * Attacca on the TV: what plays is sent over the home network to Attacca TV (a Wii running it
 * from the Homebrew Channel, see wii/README.md), which shows it in a scene of its own; the Wii
 * Remote's buttons come back as commands. Only to and from home network addresses
 * ([TvProtocol.isHome]): broadcast on it, and to the TV once known. The words: [TvProtocol].
 * While the TV shows Attacca O'rama it asks for it, and its frames go to it alone ([TvOrama]).
 * Attacca World and Art-tacca's picture go over a connection the TV opens ([serveWorld]); so do the
 * songs' plans for Attacca'em'up, the game ([com.sadurni.attacca.tv.TvGame]).
 */
/** Art-tacca's picture for one TV: the messages of its changed squares at a size, step by step ([com.sadurni.attacca.tv.TvArt]). */
interface TvArtSource {
    fun step(w: Int, h: Int, nowMs: Long): List<ByteArray>
    fun close()
}

object TvLink {
    @Volatile private var socket: DatagramSocket? = null
    private val heard = TvProtocol.Heard()

    /** The TV's address, once it said hello or sent a command. */
    @Volatile var tv: InetAddress? = null
        private set

    val running: Boolean get() = socket != null

    /** The TV that asked for O'rama lately, until when (ms), and at what size. */
    @Volatile private var wantFrom: InetAddress? = null
    @Volatile private var wantUntil = 0L
    @Volatile private var wantSize = 640 to 480

    /** Frames of O'rama a second, at most. */
    private const val ORAMA_FPS = 25

    /** How long after its last ask a TV is still sent O'rama. */
    private const val WANT_MS = 2000L

    /**
     * Starts sending [state] (null when nothing plays) and listening for commands, handed to
     * [command] on the window's thread. [extra]: an address given by hand (when broadcasts do not
     * reach the TV). False when the port is taken.
     */
    fun start(
        state: () -> TvProtocol.State?,
        extra: () -> String?,
        command: (String) -> Unit,
        orama: ((Float, Float) -> List<ByteArray>?)? = null,
        world: (() -> ((com.sadurni.attacca.tv.TvWorld) -> Unit))? = null,
        art: (() -> TvArtSource)? = null,
        game: ((com.sadurni.attacca.tv.TvGame.Feed, com.sadurni.attacca.tv.TvWorld.Input) -> ByteArray?)? = null,
    ): Boolean {
        if (socket != null) return true
        val s = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(TvProtocol.COMMAND_PORT))
            }
        }.getOrElse { return false }
        socket = s
        Thread({
            val buf = ByteArray(512)
            while (socket === s) {
                val packet = DatagramPacket(buf, buf.size)
                runCatching { s.receive(packet) }.getOrElse { break }
                if (!TvProtocol.isHome(packet.address)) continue
                val what = TvProtocol.request(packet.data, packet.length) ?: continue
                if (what == "want") {
                    TvProtocol.wanted(packet.data, packet.length)?.let { wantSize = it }
                    wantFrom = packet.address
                    wantUntil = System.currentTimeMillis() + WANT_MS
                    tv = packet.address
                    continue
                }
                if (!heard.first(packet.address, packet.data, packet.length)) continue
                tv = packet.address
                if (what != "hello") SwingUtilities.invokeLater { command(what) }
            }
        }, "Attacca TV commands").apply { isDaemon = true }.start()
        Thread({
            val everyone = InetAddress.getByName("255.255.255.255")
            val here = InetAddress.getLoopbackAddress()
            while (socket === s) {
                val bytes = TvProtocol.packet(runCatching { state() }.getOrNull())
                val targets = LinkedHashSet<InetAddress>()
                targets.add(everyone)
                // (A TV emulated on this computer.)
                targets.add(here)
                tv?.let(targets::add)
                extra()?.trim()?.takeIf { it.isNotEmpty() }?.let { a -> runCatching { InetAddress.getByName(a) }.getOrNull()?.let(targets::add) }
                for (t in targets) if (TvProtocol.isHome(t)) runCatching { s.send(DatagramPacket(bytes, bytes.size, t, TvProtocol.STATE_PORT)) }
                Thread.sleep(TvProtocol.SEND_MS)
            }
        }, "Attacca TV state").apply { isDaemon = true }.start()
        if (world != null) startWorld(s, world, art, game)
        if (orama != null) {
            Thread({
                val frameMs = 1000L / ORAMA_FPS
                while (socket === s) {
                    val to = wantFrom
                    if (to == null || System.currentTimeMillis() > wantUntil || !TvProtocol.isHome(to)) {
                        Thread.sleep(100)
                        continue
                    }
                    val began = System.nanoTime()
                    val (w, h) = wantSize
                    val packets = runCatching { orama(w.toFloat(), h.toFloat()) }.getOrNull()
                    if (packets != null) for (b in packets) runCatching { s.send(DatagramPacket(b, b.size, to, TvProtocol.STATE_PORT)) }
                    val spent = (System.nanoTime() - began) / 1_000_000L
                    Thread.sleep((frameMs - spent).coerceAtLeast(5))
                }
            }, "Attacca TV O'rama").apply { isDaemon = true }.start()
        }
        return true
    }

    @Volatile private var worldServer: java.net.ServerSocket? = null

    /**
     * Attacca World for TVs that draw it: each TV showing it connects ([TvProtocol.WORLD_PORT]) and gets
     * its own world, fed by what [feeder] makes for it, about 25 frames a second while connected (as
     * fast as its network takes them).
     */
    private fun startWorld(
        s: DatagramSocket,
        feeder: () -> ((com.sadurni.attacca.tv.TvWorld) -> Unit),
        art: (() -> TvArtSource)?,
        game: ((com.sadurni.attacca.tv.TvGame.Feed, com.sadurni.attacca.tv.TvWorld.Input) -> ByteArray?)?,
    ) {
        val server = runCatching { java.net.ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(TvProtocol.WORLD_PORT)) } }.getOrNull() ?: return
        worldServer = server
        Thread({
            while (socket === s) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                if (!TvProtocol.isHome(client.inetAddress)) { runCatching { client.close() }; continue }
                Thread({ serveWorld(s, client, feeder(), art, game) }, "Attacca TV World").apply { isDaemon = true }.start()
            }
        }, "Attacca TV World link").apply { isDaemon = true }.start()
    }

    /**
     * One TV's connection: its line says its size, what it reads, and (version 2) what shows: the
     * World, Art-tacca's picture, or both, at what sizes; said again when that changes (read aside).
     */
    private fun serveWorld(
        s: DatagramSocket,
        client: java.net.Socket,
        feed: (com.sadurni.attacca.tv.TvWorld) -> Unit,
        artFeeder: (() -> TvArtSource)?,
        game: ((com.sadurni.attacca.tv.TvGame.Feed, com.sadurni.attacca.tv.TvWorld.Input) -> ByteArray?)?,
    ) {
        var world = com.sadurni.attacca.tv.TvWorld()
        var art: TvArtSource? = null
        val plans = com.sadurni.attacca.tv.TvGame.Feed()
        try {
            client.tcpNoDelay = true
            client.soTimeout = 5000
            val input = client.getInputStream()
            fun readLine(): String? {
                val line = StringBuilder()
                while (line.length < 96) {
                    val c = input.read()
                    if (c < 0) return null
                    if (c == 10) break
                    line.append(c.toChar())
                }
                return line.toString()
            }
            val first = readLine() ?: return
            var size = TvProtocol.worldSize(first) ?: return
            world.close()
            world = com.sadurni.attacca.tv.TvWorld(TvProtocol.worldVersion(first))
            tv = client.inetAddress
            val said = java.util.concurrent.atomic.AtomicReference(first)
            val forGame = world
            if (world.version >= 2) Thread({
                while (socket === s && !client.isClosed) {
                    val line = try { readLine() } catch (_: java.net.SocketTimeoutException) { continue } catch (_: Exception) { null } ?: break
                    if (line.startsWith("ATVW ")) said.set(line)
                    // Attacca'em'up in the World: its shots.
                    TvProtocol.huntLine(line)?.let(forGame::command)
                }
            }, "Attacca TV World lines").apply { isDaemon = true }.start()
            val out = java.io.BufferedOutputStream(client.getOutputStream(), 64 * 1024)
            val frameMs = world.frameMs
            while (socket === s && !client.isClosed) {
                val began = System.nanoTime()
                val line = said.get()
                TvProtocol.worldSize(line)?.let { size = it }
                val (showWorld, showArt) = TvProtocol.worldShows(line)
                world.hunting = game != null && TvProtocol.huntShown(line)
                world.swelling = TvProtocol.swellShown(line)
                // Attacca'em'up: each song's plan, once (what plays told as for the World).
                if (game != null && world.version >= 2 && TvProtocol.gameShown(line)) {
                    if (!showWorld) feed(world)
                    game(plans, world.input)?.let(world::enqueue)
                }
                val messages = if (showWorld) {
                    feed(world)
                    world.frame(size.first, size.second)
                } else {
                    world.pump()
                }
                // Art-tacca's picture: its changed squares, with what waits (not piling up when the network is slow).
                val artSize = TvProtocol.artSize(line)
                if (showArt && artSize != null && artFeeder != null && world.version >= 2) {
                    val a = art ?: artFeeder().also { art = it }
                    if (world.waiting < ART_BACKLOG) for (m in a.step(artSize.first, artSize.second, System.nanoTime() / 1_000_000L)) world.enqueue(m)
                }
                val sending = System.nanoTime()
                for (m in messages) out.write(m)
                out.flush()
                // What the network takes: less with each frame while sending holds us up, more while it does not.
                val held = (System.nanoTime() - sending) / 1_000_000L
                world.bulkBytes = if (held > frameMs / 3) (world.bulkBytes * 2 / 3).coerceAtLeast(2 * 1024)
                else (world.bulkBytes + 512).coerceAtMost(64 * 1024)
                val spent = (System.nanoTime() - began) / 1_000_000L
                Thread.sleep((frameMs - spent).coerceAtLeast(2))
            }
        } catch (_: Exception) {
            // The TV went away (or another view): its world goes with it.
        } finally {
            world.close()
            art?.close()
            runCatching { client.close() }
        }
    }

    /** Art-tacca's squares wait while more than this is still to go. */
    private const val ART_BACKLOG = 192 * 1024

    fun stop() {
        val s = socket ?: return
        socket = null
        tv = null
        wantFrom = null
        runCatching { worldServer?.close() }
        worldServer = null
        s.close()
    }
}
