package com.sadurni.attacca.tv

import java.net.Inet4Address
import java.net.InetAddress
import java.text.Normalizer

/**
 * Attacca TV's words on the home network, shared by Attacca Desktop and the phone's Attacca TV
 * app: what plays goes to [STATE_PORT] a few times a second as "ATV1" then one "key=value" a line
 * (t title, a artist, l album, p position ms, d duration ms, s playing 1/0, e energy and
 * v positivity 0 … 1 or -1, b tempo BPM or 0, m mood, f favourite 1/0, o volume 0 … 100,
 * n place "3/12"); the TV answers to [COMMAND_PORT] with "ATV1 HELLO" or "ATV1 CMD x", x one of
 * [COMMANDS]. Words are plain ASCII: the TV's font has no more.
 */
object TvProtocol {
    const val STATE_PORT = 4790
    const val COMMAND_PORT = 4791

    /** Attacca World for a TV that draws it ([TvWorld]): a TCP connection the TV opens, saying "ATVW <width> <height>". */
    const val WORLD_PORT = 4792

    /** The size in a TV's "ATVW <width> <height>" line, or null. */
    fun worldSize(line: String?): Pair<Int, Int>? {
        val parts = line?.trim()?.split(' ') ?: return null
        if (parts.size < 3 || parts[0] != "ATVW") return null
        val w = parts[1].toIntOrNull() ?: return null
        val h = parts[2].toIntOrNull() ?: return null
        return if (w in 160..1920 && h in 120..1080) w to h else null
    }

    /** What a TV's "ATVW <width> <height> [version]" line says it reads (see [TvWorld]): 1 when it says nothing. */
    fun worldVersion(line: String?): Int = line?.trim()?.split(' ')?.getOrNull(3)?.toIntOrNull()?.coerceIn(1, 99) ?: 1

    /**
     * What a TV's line ("ATVW <width> <height> 2 <what> <picture width> <height>") says it shows over
     * the connection: the World, Art-tacca's picture ([TvArt]), or both ("W", "A", "WA"); the World
     * alone when it says nothing. The TV says the line again whenever this, or a size, changes.
     */
    fun worldShows(line: String?): Pair<Boolean, Boolean> {
        val what = line?.trim()?.split(' ')?.getOrNull(4) ?: return true to false
        return ('W' in what) to ('A' in what)
    }

    /** Whether the TV's line says it plays Attacca'em'up ("G" in what shows): the songs' plans go to it ([TvGame]). */
    fun gameShown(line: String?): Boolean = line?.trim()?.split(' ')?.getOrNull(4)?.contains('G') == true

    /**
     * Whether the TV's line says it plays Attacca'em'up in the World ("H" in what shows, with "W"):
     * the World through the traveller's eyes with the game in it ([TvHunt]); its lines ("ATVH shot …")
     * come on the same connection.
     */
    fun huntShown(line: String?): Boolean = line?.trim()?.split(' ')?.getOrNull(4)?.let { 'H' in it && 'W' in it } == true

    /** Whether the TV's line says it lifts its land with the beat ("S" in what shows): [TvWorld.SWELL] goes to it. */
    fun swellShown(line: String?): Boolean = line?.trim()?.split(' ')?.getOrNull(4)?.contains('S') == true

    /** A line of the game from the TV ("ATVH shot 0 0.5 0.5 1234"): what follows, or null. */
    fun huntLine(line: String): String? = if (line.startsWith("ATVH ")) line.substring(5).trim().take(80) else null

    /** The size Art-tacca's picture is wanted at, from the same line (multiples of [TvArt.PIECE]), or null. */
    fun artSize(line: String?): Pair<Int, Int>? {
        val parts = line?.trim()?.split(' ') ?: return null
        val w = parts.getOrNull(5)?.toIntOrNull() ?: return null
        val h = parts.getOrNull(6)?.toIntOrNull() ?: return null
        val ok = w in TvArt.PIECE..1024 && h in TvArt.PIECE..1024 && w % TvArt.PIECE == 0 && h % TvArt.PIECE == 0
        return if (ok) w to h else null
    }

    const val SEND_MS = 250L
    /**
     * The TV's buttons; "restart": the song again from its start (Attacca'em'up, when both players
     * fell); for the game by bases, with a number after the command's own ("ATV1 CMD go <n> 3"):
     * "go" the song that many ahead in the list next, now (a way on chosen), "hold" back to that
     * moment of the song (ms from its start; the base is not cleared yet and the song nears its end).
     */
    val COMMANDS = setOf("toggle", "next", "prev", "volup", "voldown", "fav", "restart", "go", "hold")

    /** Of the [COMMANDS], those that carry a number. */
    val WITH_NUMBER = setOf("go", "hold")

    /** A command with its number ("go 3"), as [request] gives it: the number, or null. */
    fun number(what: String): Long? = what.split(' ').getOrNull(1)?.toLongOrNull()

    /** One moment of what plays, as sent. */
    data class State(
        val title: String,
        val artist: String,
        val album: String,
        val positionMs: Long,
        val durationMs: Long,
        val playing: Boolean,
        val energy: Float = -1f,
        val positivity: Float = -1f,
        val bpm: Float = 0f,
        val mood: String = "",
        val favourite: Boolean = false,
        val volume: Int = 100,
        val place: Int = 0,
        val count: Int = 0,
    )

    /** The datagram for [state] (null: nothing plays). */
    fun packet(state: State?): ByteArray {
        val s = state ?: return "ATV1\ns=0\n".toByteArray(Charsets.US_ASCII)
        return buildString {
            append("ATV1\n")
            append("t=").append(plain(s.title)).append('\n')
            append("a=").append(plain(s.artist)).append('\n')
            append("l=").append(plain(s.album)).append('\n')
            append("p=").append(s.positionMs).append('\n')
            append("d=").append(s.durationMs).append('\n')
            append("s=").append(if (s.playing) 1 else 0).append('\n')
            append("e=").append(s.energy).append('\n')
            append("v=").append(s.positivity).append('\n')
            append("b=").append(s.bpm).append('\n')
            append("m=").append(plain(s.mood, 24)).append('\n')
            append("f=").append(if (s.favourite) 1 else 0).append('\n')
            append("o=").append(s.volume).append('\n')
            if (s.count > 0) append("n=").append(s.place).append('/').append(s.count).append('\n')
        }.toByteArray(Charsets.US_ASCII)
    }

    /**
     * The commands heard from TVs: the Wii sends each one more than once (straight, and to the
     * whole home network), with a number; [first] is true only the first time a number comes.
     */
    class Heard {
        private val seen = ArrayDeque<String>()

        @Synchronized
        @Suppress("UNUSED_PARAMETER")
        fun first(from: InetAddress, bytes: ByteArray, length: Int): Boolean {
            val text = String(bytes, 0, length, Charsets.US_ASCII).trim()
            text.split(' ').getOrNull(3) ?: return true
            // (The whole command, number and all, whichever address it came from: a copy sent to the
            // whole network can come from another address than the one sent straight.)
            val key = text
            if (key in seen) return false
            seen.addLast(key)
            if (seen.size > 64) seen.removeFirst()
            return true
        }
    }

    /**
     * What a datagram from the TV asks: "hello", a command of [COMMANDS], "want" (Attacca O'rama
     * drawn for it, see [wanted] and [TvDraw]), or null.
     */
    fun request(bytes: ByteArray, length: Int): String? {
        val text = String(bytes, 0, length, Charsets.US_ASCII).trim()
        if (!text.startsWith("ATV1")) return null
        val parts = text.split(' ')
        return when {
            parts.getOrNull(1) == "HELLO" -> "hello"
            parts.getOrNull(1) == "CMD" && parts.getOrNull(2) in WITH_NUMBER ->
                parts.getOrNull(4)?.toLongOrNull()?.takeIf { it >= 0 }?.let { parts[2] + " " + it }
            parts.getOrNull(1) == "CMD" && parts.getOrNull(2) in COMMANDS -> parts[2]
            parts.getOrNull(1) == "WANT" && wanted(bytes, length) != null -> "want"
            else -> null
        }
    }

    /**
     * The size a TV asks O'rama to be drawn at ("ATV1 WANT orama <width> <height>"; it asks again
     * every half second while it shows it), or null.
     */
    fun wanted(bytes: ByteArray, length: Int): Pair<Int, Int>? {
        val parts = String(bytes, 0, length, Charsets.US_ASCII).trim().split(' ')
        if (parts.size < 5 || parts[0] != "ATV1" || parts[1] != "WANT" || parts[2] != "orama") return null
        val w = parts[3].toIntOrNull() ?: return null
        val h = parts[4].toIntOrNull() ?: return null
        return if (w in 160..1920 && h in 120..1080) w to h else null
    }

    /**
     * Whether [address] is on a home network (and so may be sent to or heard from): private and
     * link-local IPv4 ranges, this device, and broadcast. Never an address out on the internet.
     */
    fun isHome(address: InetAddress): Boolean {
        if (address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress) return true
        if (address !is Inet4Address) return false
        val b = address.address.map { it.toInt() and 0xFF }
        // 255.255.255.255, and the broadcast of a private network (its last byte 255).
        if (b.all { it == 255 }) return true
        return b[3] == 255 && (b[0] == 10 || (b[0] == 172 && b[1] in 16..31) || (b[0] == 192 && b[1] == 168))
    }

    /** [text] as plain ASCII of at most [max] characters, on one line. */
    fun plain(text: String, max: Int = 64): String {
        val folded = Normalizer.normalize(
            text.replace("ß", "ss").replace("æ", "ae").replace("Æ", "AE").replace("ø", "o").replace("Ø", "O")
                .replace("œ", "oe").replace("Œ", "OE").replace("ł", "l").replace("Ł", "L")
                .replace('‘', '\'').replace('’', '\'').replace('“', '"').replace('”', '"').replace('–', '-').replace('—', '-').replace("…", "..."),
            Normalizer.Form.NFD,
        ).replace(Regex("\\p{M}+"), "")
        val sb = StringBuilder()
        for (c in folded) {
            sb.append(if (c.code in 32..126) c else if (c == '\n' || c == '\r' || c == '\t') ' ' else '?')
            if (sb.length >= max) break
        }
        return sb.toString()
    }
}
