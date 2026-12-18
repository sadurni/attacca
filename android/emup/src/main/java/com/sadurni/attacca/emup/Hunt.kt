package com.sadurni.attacca.emup

import android.content.Context
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.sin

/**
 * Attacca'em'up in Attacca World, on the phone: the game played on the World's own land, seen
 * through the traveller's eyes as it goes on with the song. Attacca works it all out (TvHunt in
 * Attacca's core: the creatures of each world coming out from behind the trees and the houses, up a
 * bridge, out of the water, down from the sky; the weapon the traveller carries) and sends the World
 * with the game's state after each frame; [WorldView] draws the World, this the game over it.
 *
 * A tap shoots where it falls (on the picture shown then); two fingers, or a shake, reload. The
 * buttons at the top: back to the street, by song or by bases, pause.
 */
class Hunt(context: Context, private val link: Link, private val world: WorldView) {
    private val res = context.resources
    private val prefs = context.getSharedPreferences("emup", Context.MODE_PRIVATE)
    private fun s(id: Int) = res.getString(id)

    /** Asked to go back to the street game (taken on the GL thread). */
    var onStreet: (() -> Unit)? = null
    private var onHurt: (() -> Unit)? = null
    fun onHurt(f: () -> Unit) { onHurt = f }

    private class Gamer { var present = false; var hp = 0; var maxHp = 5; var ammo = 0; var rounds = 0; var reloading = false; var score = 0L; var mx = -1f; var my = -1f }
    private class Event(val kind: Int, val player: Int, val x: Float, val y: Float, val value: Int, val came: Long)
    private class Pop(val x: Float, val y: Float, val text: String, val c: Int, val at: Long)

    private val lock = Any()
    private val gamers = arrayOf(Gamer(), Gamer())
    private var flags = 0
    private var weapon = CROSSBOW
    private var bossHp = 0
    private val events = ArrayList<Event>()
    private var shotsSince = 0

    private val taps = ConcurrentLinkedQueue<FloatArray>()
    private val pops = ArrayList<Pop>()
    private var bases = prefs.getBoolean("bases", false)
    private var basesSaidAt = 0L
    private var hurtFlash = 0f
    private var boomFlash = 0f
    private var flashAt = 0L
    private var aimX = -1f
    private var aimY = -1f
    private var aimAt = 0L
    private var bannerUntil = 0L
    private var banner = ""
    private var banner2 = ""
    private var bannerColour = WHITE
    private var tipUntil = 0L

    private fun now() = System.currentTimeMillis()

    init {
        link.onHunt = ::received
    }

    /** The game's state after a frame (the main thread). */
    private fun received(b: ByteBuffer) {
        runCatching {
            synchronized(lock) {
                b.get()
                flags = b.get().toInt() and 0xFF
                weapon = b.get().toInt() and 0xFF
                for (g in gamers) {
                    g.present = b.get().toInt() != 0
                    g.hp = b.get().toInt() and 0xFF; g.maxHp = b.get().toInt() and 0xFF
                    g.ammo = b.get().toInt() and 0xFF; g.rounds = b.get().toInt() and 0xFF
                    g.reloading = b.get().toInt() != 0
                    g.score = b.int.toLong() and 0xFFFFFFFFL
                    g.mx = b.float; g.my = b.float
                }
                shotsSince = 0
                bossHp = b.get().toInt() and 0xFF
                val now = now()
                repeat(b.get().toInt() and 0xFF) {
                    if (b.remaining() < 14 || events.size > 64) return@repeat
                    events += Event(b.get().toInt() and 0xFF, b.get().toInt() and 0xFF, b.float, b.float, b.int, now)
                }
            }
        }
    }

    fun tap(x: Float, y: Float, fingers: Int) { taps.offer(floatArrayOf(x, y, fingers.toFloat())) }
    fun shaken() { taps.offer(floatArrayOf(-1f, -1f, 3f)) }

    /** Into the World (and its tip for a moment). */
    fun started() {
        link.inWorld = true
        tipUntil = now() + 6000
        say2(s(R.string.world_title), s(R.string.world_how), rgba(1f, 0.85f, 0.4f), 3000)
    }

    private fun say2(big: String, small: String?, c: Int, ms: Long) {
        banner = big; banner2 = small ?: ""; bannerColour = c; bannerUntil = now() + ms
    }

    private fun shotSound() = when (weapon) {
        LASER -> Sound.LASER
        TORPEDO -> Sound.TORPEDO
        HARPOON, CROSSBOW -> Sound.TWANG
        SNOWBALL -> Sound.THROW
        else -> Sound.SHOT
    }

    private fun streetButton(): FloatArray = floatArrayOf(G.W - 150f, 8f, G.W - 10f, 42f)
    private fun modeButton(): FloatArray = floatArrayOf(G.W - 340f, 8f, G.W - 160f, 42f)
    private fun pauseButton(): FloatArray = floatArrayOf(G.W - 388f, 8f, G.W - 350f, 42f)

    private fun inside(t: FloatArray, b: FloatArray) = t[0] in b[0] - 6..b[2] + 6 && t[1] in b[1] - 6..b[3] + 6

    private fun readTaps() {
        val now = now()
        while (true) {
            val t = taps.poll() ?: break
            val g = synchronized(lock) { Gamer().also { c -> val o = gamers[0]; c.present = o.present; c.hp = o.hp; c.ammo = o.ammo - shotsSince; c.reloading = o.reloading } }
            if (t[2] >= 3) { link.hunt("reload 0"); continue }
            if (t[2] < 2 && inside(t, streetButton())) { link.inWorld = false; onStreet?.invoke(); continue }
            if (t[2] < 2 && inside(t, modeButton())) {
                bases = !bases
                prefs.edit().putBoolean("bases", bases).apply()
                Sound.play(Sound.RELOAD, 0.9f, 0.7f)
                say2(s(if (bases) R.string.mode_bases else R.string.mode_song), null, if (bases) rgba(0.5f, 1f, 0.6f) else rgba(1f, 0.85f, 0.4f), 2500)
                basesSaidAt = 0L
                continue
            }
            if (t[2] < 2 && link.known && inside(t, pauseButton())) { link.toggle(); continue }
            // (Paused: a tap plays on.)
            if (link.known && !link.playing) { link.toggle(); continue }
            if (t[2] >= 2) { link.hunt("reload 0"); continue }
            // A fallen player: a tap brings the level back (Attacca starts the song again).
            aimX = t[0]; aimY = t[1]; aimAt = now
            if (g.hp > 0 && !g.reloading && g.ammo > 0) {
                Sound.play(shotSound(), t[0] / G.W, 1f)
                flashAt = now
                synchronized(lock) { shotsSince++ }
            } else if (g.hp > 0) Sound.play(Sound.EMPTY, t[0] / G.W, 1f)
            link.hunt("shot 0 %.4f %.4f %d".format(java.util.Locale.ROOT, t[0] / G.W, t[1] / G.H, world.shownAt.toLong()))
        }
        if (now - basesSaidAt > 3000) {
            basesSaidAt = now
            link.hunt(if (bases) "bases 1" else "bases 0")
        }
    }

    private fun pop(x: Float, y: Float, text: String, c: Int) {
        if (pops.size > 16) pops.removeAt(0)
        pops += Pop(x, y, text, c, now())
    }

    /** What happened, as the picture it belongs to shows. */
    private fun showEvents() {
        val now = now()
        val due = synchronized(lock) {
            val d = events.filter { now - it.came >= BEHIND_MS }
            events.removeAll(d.toSet())
            d
        }
        for (e in due) {
            val pan = if (e.x >= 0) e.x else 0.5f
            val sx = e.x * G.W; val sy = e.y * G.H
            when (e.kind) {
                RELOAD -> Sound.play(Sound.RELOAD, pan, 0.8f)
                HIT -> Sound.play(Sound.HIT, pan, 0.7f)
                KILL -> { Sound.play(Sound.KILL, pan, 0.9f); if (e.x >= 0) pop(sx, sy, "+${e.value}", rgba(1f, 0.85f, 0.4f)) }
                HURT -> { Sound.play(Sound.HURT, 0.5f, 1f); hurtFlash = 1f; onHurt?.invoke() }
                KIT -> { Sound.play(Sound.KIT, pan, 1f); if (e.x >= 0) pop(sx, sy, if (e.value > 1) s(R.string.lives_plus) else s(R.string.life_plus), rgba(1f, 0.4f, 0.4f)) }
                BOOM -> { Sound.play(Sound.SMASH, pan, 1f); boomFlash = 1f; onHurt?.invoke() }
                BREAK -> Sound.play(Sound.SMASH, pan, 0.8f)
                BOSS_COME -> { Sound.play(Sound.ROAR, pan, 1f); say2(s(R.string.boss), null, rgba(1f, 0.3f, 0.2f), 2200) }
                BOSS_DOWN -> { Sound.play(Sound.BELL, 0.5f, 1f); say2(s(R.string.boss_down), null, rgba(1f, 0.85f, 0.3f), 2500) }
                LEVEL_DOWN -> { Sound.play(Sound.ROAR, 0.5f, 0.6f); say2(s(R.string.fell), s(R.string.again_soon), rgba(1f, 0.35f, 0.3f), 2600); link.restart() }
                GROAN -> Sound.play(Sound.GROAN1 + (e.value % 3), pan, 0.7f)
                WAY -> { Sound.play(Sound.BELL, 0.5f, 1f); say2(s(R.string.way_on), null, rgba(0.5f, 1f, 0.6f), 2000); link.go(e.value) }
                HOLD -> { say2(s(R.string.hold_on), s(R.string.hold_back), rgba(1f, 0.85f, 0.4f), 2200); link.hold(e.value.toLong()) }
            }
        }
    }

    private fun heart(x: Float, y: Float, r: Float, c: Int) {
        G.disc(x - r * 0.5f, y, r * 0.6f, c, c)
        G.disc(x + r * 0.5f, y, r * 0.6f, c, c)
        G.tri(x - r * 1.05f, y + r * 0.2f, c, x + r * 1.05f, y + r * 0.2f, c, x, y + r * 1.3f, c)
    }

    private fun button(b: FloatArray, text: String, c: Int) {
        G.box(b[0], b[1], b[2], b[3], 10f, rgba(0f, 0f, 0f, 0.55f))
        G.textCentred((b[0] + b[2]) / 2, b[1] + 8, 1f, c, text, b[2] - b[0] - 12)
    }

    private fun hud() {
        val now = now()
        val g: Gamer
        val fl: Int
        val bh: Int
        val ammo: Int
        synchronized(lock) {
            val o = gamers[0]
            g = Gamer().also { it.present = o.present; it.hp = o.hp; it.maxHp = o.maxHp; it.rounds = o.rounds; it.reloading = o.reloading; it.score = o.score; it.mx = o.mx; it.my = o.my }
            ammo = (o.ammo - shotsSince).coerceAtLeast(0)
            fl = flags; bh = bossHp
        }
        G.begin2D()
        if (hurtFlash > 0.01f) {
            val red = rgba(0.9f, 0f, 0f, 0.45f * hurtFlash); val none = rgba(0.9f, 0f, 0f, 0f)
            G.rect(0f, 0f, G.W, 60f, red, none)
            G.rect(0f, G.H - 60f, G.W, G.H, none, red)
            hurtFlash *= 0.9f
        }
        if (boomFlash > 0.01f) { G.rect(0f, 0f, G.W, G.H, rgba(1f, 0.8f, 0.4f, 0.5f * boomFlash), rgba(1f, 0.6f, 0.2f, 0.4f * boomFlash)); boomFlash *= 0.88f }
        // The muzzle's flash, where Attacca says it is.
        val k = 1 - (now - flashAt) / 90f
        if (k > 0 && g.mx >= 0) {
            val c = if (weapon == LASER) rgba(0.3f, 0.95f, 1f, k) else rgba(1f, 0.85f, 0.45f, k)
            G.disc(g.mx * G.W, g.my * G.H, 26 * k + 6, c, alpha(c, 0f))
        }
        // Where the last shot went: a sight a moment.
        val since = now - aimAt
        if (since < 600 && aimX >= 0) {
            val c = rgba(1f, 0.8f, 0.35f, 1 - since / 600f)
            G.ring(aimX, aimY, 16f + (if (since < 150) 8f * (1 - since / 150f) else 0f), 3f, c)
        }
        // The boss's strength.
        if ((fl and 2) != 0 && bh > 0) {
            val w = G.W * 0.5f; val x0 = (G.W - w) / 2
            G.box(x0 - 4, 52f, x0 + w + 4, 70f, 6f, rgba(0f, 0f, 0f, 0.55f))
            G.rect(x0, 56f, x0 + w * bh / 255f, 66f, rgba(1f, 0.35f, 0.25f), rgba(0.7f, 0.1f, 0.1f))
        }
        // Lives, rounds and score, at the bottom left.
        val x0 = 20f; val y0 = G.H - 66f
        G.box(x0 - 8, y0 - 8, x0 + 230, y0 + 56, 10f, rgba(0f, 0f, 0f, 0.45f))
        G.textShadow(x0, y0, 1.25f, P_COLOUR, "${g.score}")
        for (h in 0 until minOf(g.maxHp, 10)) heart(x0 + 10 + h * 22, y0 + 30, 8f, if (h < g.hp) rgba(1f, 0.2f, 0.25f) else rgba(0.3f, 0.3f, 0.3f, 0.8f))
        for (a in 0 until minOf(g.rounds, 14)) {
            val ax = x0 + 130 + a * 6
            G.rect(ax, y0 + 22, ax + 4, y0 + 42, if (a < ammo) rgba(1f, 0.85f, 0.4f) else rgba(0.3f, 0.3f, 0.3f, 0.7f), if (a < ammo) rgba(0.7f, 0.5f, 0.2f) else rgba(0.2f, 0.2f, 0.2f, 0.7f))
        }
        if (g.present && g.hp > 0 && ammo == 0 && !g.reloading && (now / 250) % 2 == 0L) G.textShadowCentred(G.W / 2, G.H - 70, 1.5f, P_COLOUR, s(R.string.reload))
        // Points and lives rising where they were won.
        pops.removeAll { now - it.at > 900 }
        for (p in pops) {
            val t = (now - p.at) / 900f
            G.textShadowCentred(p.x, p.y - 40 * t, 1.3f, alpha(p.c, 1 - t * t), p.text)
        }
        if (now < bannerUntil) {
            val a = minOf(1f, (bannerUntil - now) / 400f)
            G.textShadowCentred(G.W / 2, 150f, 2.4f, alpha(bannerColour, a), banner)
            if (banner2.isNotEmpty()) G.textShadowCentred(G.W / 2, 200f, 1.1f, alpha(WHITE, a), banner2)
        }
        if (link.known && !link.playing) {
            G.textCentred(G.W / 2, G.H / 2 - 24, 1.5f, WHITE, s(R.string.paused), 400f)
            G.textCentred(G.W / 2, G.H / 2 + 12, 1f, rgba(0.85f, 0.85f, 0.85f), s(R.string.play_on), 400f)
        }
        if (now < tipUntil) G.textShadowCentred(G.W / 2, G.H - 110, 1f, rgba(1f, 1f, 1f, minOf(1f, (tipUntil - now) / 600f)), s(R.string.world_how))
        buttons()
    }

    private fun buttons() {
        G.begin2D()
        button(streetButton(), s(R.string.to_street), rgba(1f, 0.85f, 0.4f))
        button(modeButton(), s(if (bases) R.string.mode_bases else R.string.mode_song), if (bases) rgba(0.5f, 1f, 0.6f) else rgba(1f, 0.85f, 0.4f))
        if (link.known) {
            val b = pauseButton()
            G.box(b[0], b[1], b[2], b[3], 10f, rgba(0f, 0f, 0f, 0.55f))
            val cx = (b[0] + b[2]) / 2; val cy = (b[1] + b[3]) / 2; val c = rgba(1f, 1f, 1f, 0.9f)
            if (link.playing) { G.rect(cx - 8, cy - 9, cx - 3, cy + 9, c); G.rect(cx + 3, cy - 9, cx + 8, cy + 9, c) }
            else G.tri(cx - 6, cy - 10, c, cx + 9, cy, c, cx - 6, cy + 10, c)
        }
    }

    private fun waiting() {
        G.begin2D()
        G.rect(0f, 0f, G.W, G.H, rgba(0.05f, 0.06f, 0.12f), rgba(0.12f, 0.06f, 0.08f))
        G.textShadowCentred(G.W / 2, 120f, 2.6f, P_COLOUR, "Attacca'em'up")
        val what = when {
            !link.connected -> s(R.string.wait_attacca)
            !link.known -> s(R.string.wait_play)
            else -> s(R.string.world_coming)
        }
        G.textCentred(G.W / 2, 220f, 1.2f, WHITE, what, G.W - 40)
        if (!link.connected) G.textCentred(G.W / 2, 260f, 1f, rgba(1f, 1f, 1f, 0.7f), s(R.string.wait_attacca_more), G.W - 40)
        buttons()
    }

    /** One picture: the taps taken, the World drawn with the game over it. */
    fun frame(pw: Int, ph: Int) {
        if (world.needAgain) { world.needAgain = false; link.worldAgain() }
        readTaps()
        showEvents()
        G.clearColour(rgba(0f, 0f, 0f))
        G.frameStart()
        if (world.draw(pw, ph)) hud() else waiting()
    }

    companion object {
        private const val BEHIND_MS = 150L
        private val P_COLOUR = rgba(1f, 0.8f, 0.35f)
        const val RELOAD = 3; const val HIT = 4; const val KILL = 5; const val HURT = 6; const val KIT = 7; const val BOOM = 8; const val BREAK = 9
        const val BOSS_COME = 10; const val BOSS_DOWN = 11; const val LEVEL_DOWN = 12; const val GROAN = 13; const val WAY = 14; const val HOLD = 15
        const val LASER = 0; const val TORPEDO = 1; const val HARPOON = 4; const val CROSSBOW = 6; const val SNOWBALL = 7
    }
}
