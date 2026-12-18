package com.sadurni.attacca.emup

import android.content.Context
import android.opengl.Matrix
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Attacca'em'up's play: each song a level, played in time with it. The camera goes along the way at
 * the song's pace (slowing almost to a stop while monsters are near); the monsters of the song's plan
 * come when their moment comes, walk, run or leap and strike on the beat; the boss comes at the song's
 * loudest. One player: a tap shoots where it falls; with the gun empty a tap reloads, and two fingers
 * or a shake of the phone reload at any time. Crates and barrels along the way break when shot, some
 * with something inside (a life, points; a red barrel goes up, taking the monsters near it); lit
 * windows and lamps break too. Five lives; when they are gone Attacca is asked for the song again and
 * the level starts over. The pause button pauses Attacca's music, and the game with it. Only from the
 * GL thread.
 *
 * Or by bases (the button at the top right): the player stays at a base until its monsters are down,
 * however long it takes; they come on the beat, sooner and more at once where the song is loud. While
 * a base holds out and its song nears its end, Attacca is asked to go back to a like moment of it, on
 * the beat. Once it is cleared, arrows show the ways on, each a song coming in Attacca's list (the
 * next, a calmer one, a livelier one): the one shot plays next, blending in, and the player walks on
 * to the next base, that song's. Falling there starts the base again, the music going on.
 */
class Game(context: Context, private val link: Link) {
    private val res = context.resources
    private val prefs = context.getSharedPreferences("emup", Context.MODE_PRIVATE)
    private fun s(id: Int) = res.getString(id)

    private val LIVES = 5
    private val ROUNDS = 6
    private val MONSTERS = 22

    private class Kit { var alive = false; var x = 0f; var y = 0f; var z = 0f }
    private class Spark { var x = 0f; var y = 0f; var z = 0f; var life = 0f; var c = 0 }
    private class Prop { var alive = false; var kind = 0; var inside = 0; var x = 0f; var y = 0f; var z = 0f; var size = 0f; var turn = 0f }
    private val CRATE = 0; private val BARREL = 1; private val RED_BARREL = 2
    private val EMPTY_INSIDE = 0; private val LIFE_INSIDE = 1; private val POINTS_INSIDE = 2; private val BOOM_INSIDE = 3
    private val props = Array(14) { Prop() }
    private var propsUpTo = 0
    private val target = Scene.Target()

    private var hp = LIVES; private var ammo = ROUNDS; private var score = 0; private var levelStart = 0; private var combo = 0
    private var shots = 0; private var hits = 0; private var kills = 0
    private var ax = 0f; private var ay = 0f; private var kick = 0f; private var aimAt = 0L
    private var hurtAt = 0L; private var reloadUntil = 0L

    private val mon = Array(MONSTERS) { Monster() }
    private val kits = Array(4) { Kit() }
    private val sparks = Array(24) { Spark() }
    private var plan: Plan? = null
    private var waitingPlan: Plan? = null
    private var waitingSince = 0L
    private var evAt = 0
    private var songT = -1f
    private var camX = 0f; private var camZ = 0f; private var walk = 0f; private var flash = 0f; private var muzzle = 0f
    private var failed = false; private var restartTries = 0; private var failedAt = 0L; private var failedSongT = 0f
    private var lastBeat = -1
    private var pulse = 0f
    private var bossAlive = -1
    private val rand = java.util.Random()
    private fun frand() = rand.nextFloat()

    private var banner = ""; private var bannerSmall = ""; private var bannerUntil = 0L; private var bannerColour = WHITE
    private val summary = arrayOf("", "", "")
    private var summaryUntil = 0L
    private var levels = 0
    private val P_COLOUR = rgb8(235, 60, 60)

    // ---------- By bases ----------
    private val FIGHT = 0; private val CLEAR = 1; private val MOVING = 2; private val ARRIVED = 3
    private var bases = prefs.getBoolean("bases", false)
    private var phase = FIGHT
    private val pool = ArrayList<Plan.Ev>()
    private var poolAt = 0
    private var lastSpawnBeat = -1000
    private var baseNo = 0
    private var baseZ = 0f; private var moveT = 0f; private var moveDir = 0f
    private var arrivedAt = 0L
    /** A new song's level came since the walk began. */
    private var freshPlan = false
    private var heldAt = 0L
    private var clearedAt = 0L
    private var dark = 0f
    private class Arrow(val way: Plan.Way, val x: Float)
    private val arrows = ArrayList<Arrow>()

    /** Taps from the screen (layout units), and two-finger taps: taken on the GL thread. */
    private val taps = java.util.concurrent.ConcurrentLinkedQueue<FloatArray>()
    fun tap(x: Float, y: Float, fingers: Int) { taps.offer(floatArrayOf(x, y, fingers.toFloat())) }
    /** The phone shaken: reloading (taken on the GL thread). */
    fun shaken() { taps.offer(floatArrayOf(-1f, -1f, 3f)) }

    private fun now() = System.currentTimeMillis()

    /** A test on a debug build: the game taps by itself (monsters' heads, then an arrow). */
    var autoplay = false
    private var botNext = 0L
    private val botAt = FloatArray(3)

    private fun bot() {
        val now = now()
        if (!autoplay || now < botNext || plan == null) return
        botNext = now + 350 + rand.nextInt(300)
        if (ammo == 0) { tap(G.W / 2, G.H / 2, 2); return }
        if (bases && phase == CLEAR && arrows.isNotEmpty()) {
            // (A moment to see the arrows.)
            if (now - clearedAt < 4000) return
            val a = arrows[baseNo % arrows.size]
            tap(arrowX(a), arrowY, 1)
            return
        }
        var best = 1e9f; var bx = -1f; var by = -1f
        for (m in mon) {
            if (!m.alive) continue
            Monsters.head(m, part)
            if (!G.project(part[0], part[1], part[2], botAt)) continue
            if (botAt[2] < best) { best = botAt[2]; bx = botAt[0]; by = botAt[1] }
        }
        if (bx >= 0) tap(bx + (frand() - 0.5f) * 20, by + (frand() - 0.5f) * 20, 1)
    }

    private fun say2(big: String, small: String?, c: Int, ms: Int) {
        banner = big; bannerSmall = small ?: ""; bannerColour = c; bannerUntil = now() + ms
    }

    private fun loudNow(): Float {
        val p = plan ?: return 0.4f
        if (p.loud.isEmpty() || songT < 0) return 0.4f
        val i = (songT / 250).toInt().coerceIn(0, p.loud.size - 1)
        return (p.loud[i].toInt() and 0xFF) / 255f
    }

    private fun beatMs(): Float { val b = plan?.bpm ?: 0f; return if (b > 40 && b < 240) 60000f / b else 600f }

    // ---------- The level ----------

    private fun clearMonsters() {
        for (m in mon) m.alive = false
        for (k in kits) k.alive = false
        Monsters.gibsClear()
        Fx.clear()
        bossAlive = -1
        for (pr in props) pr.alive = false
        propsUpTo = 0
    }

    private fun seekTo(t: Float) {
        clearMonsters()
        evAt = 0
        val p = plan ?: return
        while (evAt < p.ev.size && p.ev[evAt].at < t) evAt++
    }

    private fun startLevel(fresh: Boolean) {
        clearMonsters()
        camZ = 0f; camX = 0f
        failed = false; restartTries = 0
        if (fresh) levelStart = score else score = levelStart
        hp = LIVES; ammo = ROUNDS; combo = 0
        if (fresh) { shots = 0; hits = 0; kills = 0 }
        evAt = 0
        if (plan != null) seekTo(if (songT > 0) songT else 0f)
    }

    private fun adopt(p0: Plan) {
        // (A level that came without its title: the one the session says.)
        val p = if (p0.title.isEmpty()) p0.titled(link.title) else p0
        val was = plan
        if (was != null && levels > 0 && !(bases && was.title == p.title)) {
            summary[0] = res.getString(R.string.level_done, was.title)
            summary[1] = res.getString(R.string.level_figures, kills, if (shots > 0) hits * 100 / shots else 0)
            summary[2] = res.getString(R.string.level_score, score)
            summaryUntil = now() + 5500
        }
        plan = p
        levels++
        Scene.build(p)
        Monsters.colours(p)
        if (bases) {
            freshPlan = true
            // (The place changes under the player: hidden in a moment's dark.)
            dark = 1f
            if (baseNo == 0) startBase(p)
            // (The same song's level again, its sound now known: the base goes on.)
            else if (was != null && was.title == p.title && (phase == FIGHT || phase == CLEAR)) { freshPlan = false; dark = 0f }
            else if (phase == FIGHT || phase == CLEAR) beginMove(0f)
            else if (phase == ARRIVED) startBase(p)
        } else {
            startLevel(true)
        }
        val where = s(if (p.place == Plan.CRYPT) R.string.place_crypt else R.string.place_street)
        if (p.show) say2(s(R.string.new_year), p.title, rgba(1f, 0.85f, 0.35f), 4500)
        else say2(p.title, where, WHITE, 3500)
    }

    private fun spawn(e: Plan.Ev) {
        val W = Scene.WAY
        if (e.kind == Plan.HEALTH) {
            kits.firstOrNull { !it.alive }?.let { it.alive = true; it.x = -W + 0.6f + e.lane / 255f * (2 * W - 1.2f); it.y = 1.1f; it.z = camZ - 14 }
            return
        }
        val n = if (e.kind == Plan.BOSS) 1 else e.count.coerceIn(1, 3)
        for (j in 0 until n) {
            val slot = mon.indexOfFirst { !it.alive }
            if (slot < 0) return
            val m = mon[slot]
            m.alive = true; m.kind = e.kind; m.fierce = e.strength / 255f
            m.y = 0f; m.state = Monsters.APPROACH; m.stateT = 0f; m.groaned = false; m.flashUntil = 0; m.leapFromZ = 0f; m.spin = 0f
            val lane = -W + 0.5f + (e.lane / 255f) * (2 * W - 1f) + (j - (n - 1) / 2f) * 1.1f
            m.x = lane.coerceIn(-W + 0.4f, W - 0.4f)
            m.targetX = m.x * 0.45f
            m.walk = frand() * 6
            m.scale = 1f
            m.seed = rand.nextInt()
            when (e.kind) {
                Plan.RUNNER -> { m.hp = 2; m.speed = 3.6f + 2f * m.fierce; m.z = camZ - 30 - j * 1.5f; m.scale = 0.95f }
                Plan.LEAPER -> { m.hp = 2; m.speed = 2.6f; m.z = camZ - 13 - j; m.x = (if (e.lane < 128) -1 else 1) * (W - 0.5f); m.targetX = m.x * 0.3f; m.scale = 0.9f }
                Plan.BOSS -> {
                    m.hp = if (e.count < 10) 30 else e.count
                    m.speed = 0.8f; m.z = camZ - 28; m.x = 0f; m.targetX = 0f; m.scale = 2.3f
                    bossAlive = slot
                    Sound.play(Sound.ROAR, 0.5f, 1f)
                    say2(s(R.string.boss), null, rgba(1f, 0.3f, 0.2f), 2200)
                }
                else -> { m.hp = 3; m.speed = 1f + 0.9f * m.fierce; m.z = camZ - 24 - j * 1.2f }
            }
            m.maxHp = m.hp
            m.cooldown = 0.5f
        }
    }

    /**
     * A base of [p]'s song: its monsters, from the song's plan (as many as it is lively, of its kinds,
     * from its sides), a first-aid kit half way after the first base, the boss at every third.
     */
    private fun startBase(p: Plan) {
        clearMonsters()
        failed = false
        pool.clear(); poolAt = 0
        val fighters = p.ev.filter { it.kind == Plan.WALKER || it.kind == Plan.RUNNER || it.kind == Plan.LEAPER }
        val n = (10 + 14 * p.energy).toInt().coerceIn(8, 24)
        if (fighters.isEmpty()) repeat(n) { pool += Plan.Ev(0, Plan.WALKER, rand.nextInt(256), 110, 1) }
        else for (i in 0 until n) pool += fighters[i * fighters.size / n]
        if (baseNo > 0) pool.add(pool.size / 2, Plan.Ev(0, Plan.HEALTH, 40 + rand.nextInt(176), 0, 1))
        baseNo++
        if (baseNo % 3 == 0) p.ev.firstOrNull { it.kind == Plan.BOSS }?.let { pool += it }
        phase = FIGHT
        arrows.clear()
        baseZ = camZ
        lastSpawnBeat = -1000
        heldAt = 0
        levelStart = score
        hp = LIVES; ammo = ROUNDS; combo = 0
    }

    /** Walks on to the next base ([dir]: which way, -1 left … 1 right); its song's level comes meanwhile. */
    private fun beginMove(dir: Float) {
        phase = MOVING
        moveT = 0f; moveDir = dir
        baseZ = camZ
        arrows.clear()
        clearMonsters()
        freshPlan = false
        bannerUntil = 0
    }

    /** Monsters on the beat: sooner and more at once where the song is loud; the boss alone, last. */
    private fun stepBase(beat: Boolean, beatNo: Int, dt: Float) {
        val p = plan ?: return
        when (phase) {
            FIGHT -> {
                camZ += (baseZ - camZ) * min(1f, dt * 3)
                // (The song went back, held: its beats count again from there.)
                if (beatNo < lastSpawnBeat) lastSpawnBeat = beatNo - 8
                if (beat && poolAt < pool.size) {
                    val loud = loudNow()
                    val every = if (loud > 0.6f) 2 else if (loud > 0.3f) 4 else 8
                    val alive = mon.count { it.alive }
                    val next = pool[poolAt]
                    val ok = if (next.kind == Plan.BOSS) alive == 0 else alive < 2 + (loud * 4).toInt()
                    if (ok && beatNo - lastSpawnBeat >= every) {
                        spawn(next); poolAt++; lastSpawnBeat = beatNo
                    }
                }
                if (poolAt >= pool.size && mon.none { it.alive }) {
                    phase = CLEAR
                    clearedAt = now()
                    makeArrows(p)
                    Sound.play(Sound.BELL, 0.5f, 0.8f)
                    say2(s(R.string.base_cleared), s(R.string.pick_way), rgba(0.5f, 1f, 0.6f), 3000)
                }
                // The base holds out and the song nears its end: back to a like moment of it, on the beat.
                val now = now()
                if (phase == FIGHT && p.length > 40_000 && songT > p.length - 9000 && now - heldAt > 8000) {
                    heldAt = now
                    link.hold(holdTarget(p))
                }
            }
            MOVING -> {
                moveT += dt / 2.6f
                val k = min(1f, moveT)
                val e = k * k * (3 - 2 * k)
                camZ = baseZ - 16f * e
                camX = moveDir * 1.1f * sin(k * Math.PI.toFloat())
                walk += dt * 4.4f
                if (k >= 1) {
                    camX = 0f
                    if (freshPlan) startBase(p) else { phase = ARRIVED; arrivedAt = now() }
                }
            }
            // At the next base before its song: a moment's wait; none coming (the list's end), another base of this one.
            ARRIVED -> if (now() - arrivedAt > 4000) startBase(p)
        }
    }

    /** Where to go back to: as loud as now, whole sixteen beats back (so the beat goes on), well before the end. */
    private fun holdTarget(p: Plan): Long {
        val bar = beatMs() * 16
        val here = loudNow()
        var best = p.length / 3f; var bestScore = 9f
        var t = songT - bar
        while (t > 12_000f) {
            if (t < p.length - 30_000f) {
                val i = (t / 250).toInt().coerceIn(0, max(0, p.loud.size - 1))
                val v = if (p.loud.isEmpty()) here else (p.loud[i].toInt() and 0xFF) / 255f
                val score = abs(v - here) + (if (t > p.length * 0.8f) 0.3f else 0f)
                if (score < bestScore) { bestScore = score; best = t }
            }
            t -= bar
        }
        return best.toLong().coerceAtLeast(0L)
    }

    /** The ways on: the calmer to the left, the next ahead, the livelier to the right (the next alone when there are no others). */
    private fun makeArrows(p: Plan) {
        arrows.clear()
        val ways = if (p.ways.isEmpty()) arrayOf(Plan.Way(1, Plan.ONWARD, -1f, "")) else p.ways
        for (w in ways) arrows += Arrow(w, when (w.kind) { Plan.CALMER -> -2.1f; Plan.FIERCER -> 2.1f; else -> 0f })
    }

    /** Where an arrow is on the screen: below the words, the calmer to the left, the livelier to the right. */
    private fun arrowX(a: Arrow) = G.W / 2 + a.x / 2.1f * G.W * 0.27f
    private val arrowY get() = G.H * 0.66f
    private val ARROW_R = 42f

    private fun arrowShot(): Boolean {
        if (!bases || phase != CLEAR) return false
        for (a in arrows) {
            val sx = arrowX(a); val sy = arrowY; val r = ARROW_R * 1.5f + 12
            if ((sx - ax) * (sx - ax) + (sy - ay) * (sy - ay) < r * r) {
                Sound.play(Sound.KIT, ax / G.W, 0.9f)
                link.go(a.way.offset)
                beginMove(a.x / 2.1f)
                return true
            }
        }
        return false
    }

    /** By song or by bases, as the button says. */
    private fun switchMode() {
        bases = !bases
        prefs.edit().putBoolean("bases", bases).apply()
        Sound.play(Sound.RELOAD, 0.9f, 0.7f)
        say2(s(if (bases) R.string.mode_bases else R.string.mode_song), null, if (bases) rgba(0.5f, 1f, 0.6f) else rgba(1f, 0.85f, 0.4f), 3500)
        tipUntil = if (bases) now() + 5000 else 0L
        val p = plan ?: return
        if (bases) { baseNo = 0; startBase(p) } else { arrows.clear(); phase = FIGHT; startLevel(true) }
    }

    private fun modeButton(): FloatArray = floatArrayOf(G.W - 196f, 8f, G.W - 10f, 42f)
    private fun pauseButton(): FloatArray = floatArrayOf(G.W - 244f, 8f, G.W - 206f, 42f)
    private fun worldButton(): FloatArray = floatArrayOf(G.W - 384f, 8f, G.W - 254f, 42f)

    /** Asked to play in Attacca World instead (taken on the GL thread). */
    var onWorld: (() -> Unit)? = null

    /** Left of the pause button: to Attacca World. */
    private fun drawWorldButton() {
        val b = worldButton()
        G.begin2D()
        G.box(b[0], b[1], b[2], b[3], 10f, rgba(0f, 0f, 0f, 0.55f))
        G.textCentred((b[0] + b[2]) / 2, b[1] + 8, 1f, rgba(0.5f, 0.85f, 1f), s(R.string.to_world), b[2] - b[0] - 12)
    }

    /** Beside the mode's button: pausing Attacca's music (and the game), or playing on. */
    private fun drawPauseButton() {
        if (!link.known) return
        val b = pauseButton()
        G.begin2D()
        G.box(b[0], b[1], b[2], b[3], 10f, rgba(0f, 0f, 0f, 0.55f))
        val cx = (b[0] + b[2]) / 2; val cy = (b[1] + b[3]) / 2; val c = rgba(1f, 1f, 1f, 0.9f)
        if (link.playing) { G.rect(cx - 8, cy - 9, cx - 3, cy + 9, c); G.rect(cx + 3, cy - 9, cx + 8, cy + 9, c) }
        else G.tri(cx - 6, cy - 10, c, cx + 9, cy, c, cx - 6, cy + 10, c)
    }

    private var onHurt: (() -> Unit)? = null
    fun onHurt(f: () -> Unit) { onHurt = f }

    private fun strike() {
        if (failed || hp <= 0) return
        hp--
        hurtAt = now()
        combo = 0
        Sound.play(Sound.HURT, 0.5f, 1f)
        onHurt?.invoke()
    }

    private fun stepMonsters(dt: Float, beat: Boolean) {
        val W = Scene.WAY
        for (m in mon) {
            if (!m.alive) continue
            val reach = Monsters.reach(m)
            val rel = m.z - camZ
            m.cooldown -= dt
            if (!m.groaned && rel > -18 && m.kind != Plan.BOSS) {
                m.groaned = true
                if (frand() < 0.6f) Sound.play(Sound.GROAN1 + rand.nextInt(3), 0.5f + m.x / (2 * W), 0.5f)
            }
            when (m.state) {
                Monsters.APPROACH -> {
                    m.x += (m.targetX - m.x) * min(1f, dt * 0.6f)
                    if (m.kind == Plan.LEAPER && rel > -7.5f) {
                        m.state = Monsters.LEAP; m.stateT = 0f; m.leapFromZ = rel
                        Sound.play(Sound.GROAN2, 0.5f + m.x / (2 * W), 0.8f)
                    } else if (rel < -reach) {
                        m.z += m.speed * dt
                        m.walk += dt * m.speed * (if (m.kind == Plan.RUNNER) 4.5f else 3f)
                        if (m.z - camZ > -reach) m.z = camZ - reach
                    } else {
                        m.z = camZ - reach
                        m.walk += dt * 1.5f
                        if (beat && m.cooldown <= 0) { m.state = Monsters.WINDUP; m.stateT = 0f }
                    }
                }
                Monsters.LEAP -> {
                    m.stateT += dt / 0.7f
                    val k = min(1f, m.stateT)
                    m.z = camZ + m.leapFromZ + (-reach - m.leapFromZ) * k
                    m.y = sin(k * Math.PI.toFloat()) * 1.6f
                    m.x += (0 - m.x) * dt * 1.5f
                    if (k >= 1) { m.y = 0f; m.state = Monsters.WINDUP; m.stateT = 0.5f }
                }
                Monsters.WINDUP -> {
                    m.z = camZ - reach
                    val windup = if (m.kind == Plan.BOSS) 0.9f else 0.75f - 0.3f * m.fierce
                    m.stateT += dt / windup
                    if (m.stateT >= 1) {
                        strike()
                        m.state = Monsters.APPROACH; m.stateT = 0f
                        m.cooldown = if (m.kind == Plan.BOSS) 2.4f - 0.6f * m.fierce else 1.5f - 0.7f * m.fierce
                    }
                }
                Monsters.STAGGER -> {
                    m.stateT += dt / 0.45f
                    m.z -= dt * 1.6f
                    if (m.stateT >= 1) { m.state = Monsters.APPROACH; m.cooldown = 0.4f }
                }
            }
            if (m.z > camZ + 2) m.alive = false
        }
    }

    // ---------- Crates and barrels ----------

    /** Those of the pieces coming into sight, now and then one; gone once left behind. */
    private fun stepProps() {
        val ahead = Math.floor((-camZ / Scene.SEG).toDouble()).toInt() + 9
        val seed = (plan?.length ?: 1L).toInt()
        val W = Scene.WAY
        var i = propsUpTo + 1
        while (i <= ahead) {
            propsUpTo = i
            if (i < 3 || Scene.hashF(seed + i * 977) > 0.42f) { i++; continue }
            val pr = props.firstOrNull { !it.alive } ?: break
            val side = if (Scene.hashF(seed + i * 31) < 0.5f) -1f else 1f; val r = Scene.hashF(seed + i * 53)
            pr.alive = true
            pr.kind = if (r < 0.5f) CRATE else if (r < 0.85f) BARREL else RED_BARREL
            val inn = Scene.hashF(seed + i * 71)
            pr.inside = if (pr.kind == RED_BARREL) BOOM_INSIDE else if (inn < 0.22f) LIFE_INSIDE else if (inn < 0.55f) POINTS_INSIDE else EMPTY_INSIDE
            val onPavement = Scene.hashF(seed + i * 89) < 0.7f
            pr.x = if (onPavement) side * (W + 0.6f + Scene.hashF(seed + i * 97) * 0.9f) else side * (W - 0.5f)
            pr.y = if (onPavement && Scene.place == Plan.STREET) 0.15f else 0f
            pr.z = -i * Scene.SEG - Scene.hashF(seed + i * 101) * Scene.SEG
            pr.size = if (pr.kind == CRATE) 0.5f + 0.25f * Scene.hashF(seed + i * 7) else 0.55f
            pr.turn = Scene.hashF(seed + i * 13) * 0.8f - 0.4f
            i++
        }
        for (pr in props) if (pr.alive && pr.z > camZ + 2) pr.alive = false
    }

    private val pm = FloatArray(16); private val pb = FloatArray(16)

    private fun propBox(sx: Float, sy: Float, sz: Float, ty: Float, turn45: Boolean, c: Int, tex: Int, glow: Boolean = false) {
        Matrix.translateM(pb, 0, pm, 0, 0f, ty, 0f)
        if (turn45) Matrix.rotateM(pb, 0, 45f, 0f, 1f, 0f)
        Matrix.scaleM(pb, 0, sx, sy, sz)
        if (glow) G.glowBox(pb, c) else G.litBox(pb, c, tex)
    }

    private fun drawProps(t: Float) {
        for (pr in props) {
            if (!pr.alive) continue
            val h = if (pr.kind == CRATE) pr.size else 0.9f; val w = pr.size
            Matrix.setIdentityM(pm, 0)
            Matrix.translateM(pm, 0, pr.x, pr.y + h / 2, pr.z)
            Matrix.rotateM(pm, 0, pr.turn * 57.29578f, 0f, 1f, 0f)
            if (pr.kind == CRATE) {
                propBox(w, h, w, 0f, false, rgba(0.5f, 0.36f, 0.2f), Tex.WOOD)
                for (j in intArrayOf(-1, 1)) propBox(w * 1.04f, h * 0.1f, w * 1.04f, j * h * 0.36f, false, rgba(0.36f, 0.25f, 0.14f), Tex.WOOD)
            } else {
                val c = if (pr.kind == RED_BARREL) rgba(0.75f, 0.12f, 0.08f) else rgba(0.22f, 0.32f, 0.4f)
                propBox(w * 0.8f, h, w * 0.8f, 0f, false, c, Tex.METAL)
                propBox(w * 0.8f, h, w * 0.8f, 0f, true, c, Tex.METAL)
                for (j in -1..1) propBox(w * 0.86f, 0.05f, w * 0.86f, j * h * 0.33f, false, shade(c, 0.6f), Tex.METAL)
                if (pr.kind == RED_BARREL) {
                    Matrix.translateM(pb, 0, pm, 0, 0f, 0f, w * 0.41f)
                    Matrix.scaleM(pb, 0, w * 0.35f, h * 0.25f, 0.02f)
                    G.glowBox(pb, rgba(1f, 0.85f, 0.1f))
                }
            }
        }
        G.boxesDone()
    }

    /** Now and then a glint on one that holds something (with the glows). */
    private fun propGlints(t: Float) {
        for ((k, pr) in props.withIndex()) {
            if (!pr.alive || (pr.inside != LIFE_INSIDE && pr.inside != POINTS_INSIDE)) continue
            val g = (t * 0.5f + k * 0.37f) % 3f
            if (g < 0.25f) G.billboard(pr.x + 0.2f, pr.y + (if (pr.kind == CRATE) pr.size else 0.9f), pr.z, 0.5f * sin(g / 0.25f * Math.PI.toFloat()), rgba(1f, 0.95f, 0.7f, 0.9f))
        }
    }

    /** A crate or barrel shot: in pieces, and what it held. */
    private fun breakProp(pr: Prop) {
        val h = if (pr.kind == CRATE) pr.size else 0.9f; val cy = pr.y + h / 2
        pr.alive = false
        score += 50
        if (pr.kind == CRATE) Monsters.gibsBurstAt(pr.x, cy, pr.z, rgba(0.5f, 0.36f, 0.2f), rgba(0.36f, 0.25f, 0.14f), Tex.WOOD, 14, 0.1f, 1f)
        else Monsters.gibsBurstAt(pr.x, cy, pr.z, if (pr.kind == RED_BARREL) rgba(0.75f, 0.12f, 0.08f) else rgba(0.22f, 0.32f, 0.4f), rgba(0.15f, 0.15f, 0.15f), Tex.METAL, 12, 0.11f, 1.2f)
        Sound.play(Sound.SMASH, 0.5f + pr.x / (2 * Scene.WAY), 0.9f)
        when (pr.inside) {
            LIFE_INSIDE -> {
                hp = min(LIVES, hp + 1)
                Sound.play(Sound.KIT, 0.5f, 1f)
                say2(s(R.string.life_plus), null, P_COLOUR, 1200)
                repeat(6) { sparkAt(pr.x + (frand() - 0.5f) * 0.6f, cy + frand() * 0.6f, pr.z, rgba(1f, 0.3f, 0.3f)) }
            }
            POINTS_INSIDE -> {
                score += 500
                Sound.play(Sound.COIN, 0.5f, 1f)
                say2("+500", null, rgba(1f, 0.85f, 0.3f), 1000)
                repeat(8) { sparkAt(pr.x + (frand() - 0.5f) * 0.7f, cy + frand() * 0.7f, pr.z + (frand() - 0.5f) * 0.4f, rgba(1f, 0.85f, 0.3f)) }
            }
            BOOM_INSIDE -> {
                // It goes up: a flash, fire, and the monsters near it struck down.
                flash = max(flash, 0.6f)
                muzzle = 1f
                Sound.play(Sound.KILL, 0.5f + pr.x / (2 * Scene.WAY), 1f)
                Sound.play(Sound.SHOT, 0.5f, 1f)
                Monsters.gibsBurstAt(pr.x, cy, pr.z, rgba(1f, 0.6f, 0.1f), rgba(0.2f, 0.2f, 0.2f), Tex.PLAIN, 18, 0.12f, 2f)
                repeat(10) { sparkAt(pr.x + (frand() - 0.5f) * 1.6f, cy + frand() * 1.4f, pr.z + (frand() - 0.5f) * 1.2f, rgba(1f, 0.55f + frand() * 0.4f, 0.1f)) }
                for (m in mon) {
                    if (!m.alive) continue
                    val dx = m.x - pr.x; val dz = m.z - pr.z
                    if (dx * dx + dz * dz > 3.2f * 3.2f) continue
                    m.hp -= if (m.kind == Plan.BOSS) 6 else 99
                    m.flashUntil = now() + 120
                    if (m.hp > 0) { m.state = Monsters.STAGGER; m.stateT = 0f; continue }
                    score += if (m.kind == Plan.BOSS) 3000 else 150
                    kills++
                    Monsters.gibsBurst(m)
                    Fx.splat(m.x, m.z, 1.2f * m.scale)
                    if (m.kind == Plan.BOSS) bossAlive = -1
                    m.alive = false
                }
            }
        }
    }

    // ---------- Shooting ----------

    private fun sparkAt(x: Float, y: Float, z: Float, c: Int) {
        sparks.firstOrNull { it.life <= 0 }?.let { it.x = x; it.y = y; it.z = z; it.life = 0.18f; it.c = c }
    }

    private fun reload() {
        if (ammo >= ROUNDS) return
        ammo = ROUNDS
        reloadUntil = now() + 350
        Sound.play(Sound.RELOAD, ax / G.W, 0.8f)
    }

    private val scr = FloatArray(3)
    private val part = FloatArray(4)
    private val ro = FloatArray(3); private val rd = FloatArray(3); private val hitAt = FloatArray(3)

    /** Needs the 3D view of the last picture (G.view): called before this one's is set. */
    private fun shoot() {
        val pan = ax / G.W
        if (now() < reloadUntil) return
        if (ammo <= 0) { reload(); return }
        ammo--; shots++
        kick = 1f
        muzzle = 1f
        Sound.play(Sound.SHOT, pan, 0.9f)
        if (arrowShot()) return
        var best = 1e9f
        var hitMon = -1; var head = false; var hitKit = -1
        var hx = 0f; var hy = 0f; var hz = 0f
        for ((k, kit) in kits.withIndex()) {
            if (!kit.alive || !G.project(kit.x, kit.y, kit.z, scr)) continue
            val r = 0.5f * G.pixelsAt(scr[2])
            if ((scr[0] - ax) * (scr[0] - ax) + (scr[1] - ay) * (scr[1] - ay) < r * r && scr[2] < best) { best = scr[2]; hitKit = k; hitMon = -1 }
        }
        for ((i, m) in mon.withIndex()) {
            if (!m.alive) continue
            for (p in 0..1) {
                if (p == 0) Monsters.head(m, part) else Monsters.body(m, part)
                if (!G.project(part[0], part[1], part[2], scr)) continue
                // (A finger is broader than a sight: a little more room.)
                val pr = part[3] * G.pixelsAt(scr[2]) * 1.15f + 6
                if ((scr[0] - ax) * (scr[0] - ax) + (scr[1] - ay) * (scr[1] - ay) < pr * pr && scr[2] < best - (if (p == 0) 0.3f else 0f)) {
                    best = scr[2]; hitMon = i; hitKit = -1; head = p == 0
                    hx = part[0]; hy = part[1]; hz = part[2]
                }
            }
        }
        // A crate or barrel nearer.
        var hitProp: Prop? = null
        for (pr in props) {
            if (!pr.alive) continue
            val h = if (pr.kind == CRATE) pr.size else 0.9f
            if (!G.project(pr.x, pr.y + h / 2, pr.z, scr)) continue
            val r = (if (pr.kind == CRATE) pr.size * 0.7f else 0.5f) * G.pixelsAt(scr[2]) + 6
            if ((scr[0] - ax) * (scr[0] - ax) + (scr[1] - ay) * (scr[1] - ay) < r * r && scr[2] < best) { best = scr[2]; hitProp = pr; hitMon = -1; hitKit = -1 }
        }
        // A lamp, a torch or a lit window, nearer still.
        if (Scene.target(camZ, ax, ay, min(best, 60f), target)) {
            Scene.breakIt(target.what, target.piece, target.idx, hitAt)
            score += 25
            combo = 0
            Sound.play(Sound.GLASS, pan, 0.9f)
            if (target.what == 1) Monsters.gibsBurstAt(hitAt[0], hitAt[1], hitAt[2], rgba(0.7f, 0.8f, 0.9f), rgba(1f, 0.9f, 0.6f), Tex.PLAIN, 14, 0.05f, 0.8f)
            else Monsters.gibsBurstAt(hitAt[0], hitAt[1], hitAt[2], rgba(0.85f, 0.9f, 1f), rgba(0.3f, 0.3f, 0.3f), Tex.PLAIN, 10, 0.04f, 0.6f)
            sparkAt(hitAt[0], hitAt[1], hitAt[2], rgba(1f, 0.95f, 0.8f))
            return
        }
        hitProp?.let { breakProp(it); return }
        if (hitKit >= 0) {
            kits[hitKit].alive = false
            hp = min(LIVES, hp + 2)
            score += 50; hits++
            Sound.play(Sound.KIT, pan, 1f)
            say2(s(R.string.lives_plus), null, P_COLOUR, 1200)
            return
        }
        if (hitMon < 0) {
            combo = 0
            G.unproject(ax, ay, ro, rd)
            val axis = Scene.hit(ro, rd, hitAt)
            if (axis >= 0) { Fx.hole(hitAt, axis); sparkAt(hitAt[0], hitAt[1], hitAt[2], rgba(0.7f, 0.65f, 0.55f)) }
            return
        }
        val m = mon[hitMon]
        hits++; combo++
        m.hp -= if (m.kind == Plan.BOSS) (if (head) 2 else 1) else if (head) 3 else 1
        m.flashUntil = now() + 90
        sparkAt(hx, hy, hz, if (head) rgba(1f, 0.9f, 0.4f) else rgba(0.8f, 0.1f, 0.05f))
        Fx.splat(m.x + (frand() - 0.5f) * 0.8f, m.z + 0.2f + frand() * 0.6f, 0.5f + 0.3f * m.scale)
        Sound.play(Sound.HIT, 0.5f + m.x / (2 * Scene.WAY), 0.7f)
        if (m.hp > 0) {
            if (m.kind != Plan.BOSS && (m.state == Monsters.WINDUP || head)) { m.state = Monsters.STAGGER; m.stateT = 0f }
            return
        }
        var worth = if (m.kind == Plan.BOSS) 3000 else if (m.kind == Plan.LEAPER) 200 else if (m.kind == Plan.RUNNER) 150 else 100
        if (head) worth *= 2
        score += worth * (1 + min(combo, 20) / 5)
        kills++
        Monsters.gibsBurst(m)
        Fx.splat(m.x, m.z, 1.2f * m.scale)
        Sound.play(Sound.KILL, 0.5f + m.x / (2 * Scene.WAY), 0.9f)
        if (m.kind == Plan.BOSS) {
            bossAlive = -1
            Sound.play(Sound.BELL, 0.5f, 1f)
            say2(s(R.string.boss_down), null, rgba(1f, 0.85f, 0.3f), 2500)
        }
        m.alive = false
    }

    private fun readTaps() {
        while (true) {
            val t = taps.poll() ?: break
            if (t[2] >= 3) { if (plan != null && !failed) reload(); continue }
            val b = modeButton()
            if (t[2] < 2 && t[0] in b[0]..b[2] && t[1] in b[1]..b[3]) { switchMode(); continue }
            val wb = worldButton()
            if (t[2] < 2 && t[0] in wb[0]..wb[2] && t[1] in wb[1]..wb[3]) { onWorld?.invoke(); continue }
            val pz = pauseButton()
            if (t[2] < 2 && link.known && t[0] in pz[0] - 8..pz[2] + 8 && t[1] in pz[1] - 8..pz[3] + 8) { link.toggle(); continue }
            // (Paused: a tap plays on.)
            if (link.known && !link.playing && !failed) { link.toggle(); continue }
            ax = t[0]; ay = t[1]; aimAt = now()
            if (plan == null || failed) continue
            if (t[2] >= 2) reload() else shoot()
        }
    }

    // ---------- Drawing ----------

    private val km = FloatArray(16); private val ks = FloatArray(16)

    private fun drawWorld(t: Float) {
        val speed = min(1f, loudNow() * 1.5f + 0.3f)
        val bob = sin(walk) * 0.05f * speed
        G.begin2D()
        Scene.sky(t, flash)
        Scene.camera(camX, 1.62f + bob, camZ, sin(t * 0.37f) * 0.04f, sin(walk * 0.5f) * 0.012f * speed, flash)
        Scene.lights(camX, camZ, t, muzzle)
        Scene.draw(camZ, t)
        Fx.draw(camZ)
        for (m in mon) if (m.alive) Monsters.shadow(m)
        val light = mixc(Scene.lightColour, rgba(1f, 0.95f, 0.8f), muzzle * 0.5f)
        val amb = mixc(Scene.ambientColour, rgba(0.5f, 0.45f, 0.4f), muzzle * 0.4f + flash * 0.5f)
        G.litSetup(shade(light, 0.7f), amb, -0.3f, 0.8f, 0.6f)
        for (i in MONSTERS - 1 downTo 0) if (mon[i].alive) Monsters.draw(mon[i], camX, camZ, t, pulse)
        Monsters.gibsDraw()
        drawProps(t)
        for ((k, kt) in kits.withIndex()) {
            if (!kt.alive) continue
            Matrix.setIdentityM(km, 0)
            Matrix.translateM(km, 0, kt.x, kt.y + sin(t * 3 + k) * 0.08f, kt.z)
            Matrix.rotateM(km, 0, t * 1.5f * 57.29578f, 0f, 1f, 0f)
            Matrix.scaleM(ks, 0, km, 0, 0.45f, 0.32f, 0.3f); G.litBox(ks, rgba(0.95f, 0.95f, 0.92f), Tex.METAL)
            Matrix.scaleM(ks, 0, km, 0, 0.12f, 0.24f, 0.32f); G.glowBox(ks, rgba(0.9f, 0.1f, 0.1f))
            Matrix.scaleM(ks, 0, km, 0, 0.3f, 0.09f, 0.32f); G.glowBox(ks, rgba(0.9f, 0.1f, 0.1f))
        }
        G.boxesDone()
        Scene.glows(camZ, t)
        Monsters.drawHalos()
        G.depthWrite(false)
        G.blendAdd(true)
        for (kt in kits) if (kt.alive) G.billboard(kt.x, kt.y, kt.z, 1.2f, rgba(1f, 0.3f, 0.3f, 0.35f + 0.15f * sin(t * 5)))
        propGlints(t)
        for (sp in sparks) if (sp.life > 0) G.billboard(sp.x, sp.y, sp.z, 0.6f * sp.life / 0.18f + 0.15f, alpha(sp.c, 0.95f))
        G.blendAdd(false)
        G.depthWrite(true)
        Scene.air(camX, camZ, t)
    }

    private fun sight(c: Int) {
        val since = now() - aimAt
        if (aimAt == 0L || since > 600) return
        val fade = 1 - since / 600f
        val k = 1 + kick * 0.6f; val r = 15 * k
        val cc = alpha(c, fade)
        G.ring(ax, ay, r, 3f, alpha(shade(c, 0.4f), 0.7f * fade))
        G.ring(ax, ay, r, 2f, cc)
        G.rect(ax - r - 8, ay - 1, ax - r + 5, ay + 1, cc)
        G.rect(ax + r - 5, ay - 1, ax + r + 8, ay + 1, cc)
        G.rect(ax - 1, ay - r - 8, ax + 1, ay - r + 5, cc)
        G.rect(ax - 1, ay + r - 5, ax + 1, ay + r + 8, cc)
    }

    private fun panel() {
        val x = 16f
        G.textShadow(x, 12f, 1.25f, P_COLOUR, String.format(java.util.Locale.ROOT, "%07d", score))
        for (h in 0 until LIVES) {
            val hc = if (h < hp) rgba(0.9f, 0.12f, 0.15f) else rgba(0.25f, 0.25f, 0.28f, 0.8f)
            G.disc(x + 9 + h * 20, 46f, 7f, hc, shade(hc, 0.7f))
        }
        for (a in 0 until ROUNDS) {
            val ac = if (a < ammo) rgba(0.95f, 0.8f, 0.35f) else rgba(0.3f, 0.3f, 0.3f, 0.7f)
            G.rect(x + 116 + a * 11, 38f, x + 122 + a * 11, 54f, ac, shade(ac, 0.7f))
        }
        if (combo >= 5) G.textShadow(x, 60f, 1.25f, rgba(1f, 0.85f, 0.3f), "x" + (1 + min(combo, 20) / 5))
        if (ammo == 0 && (now() / 250) % 2 == 0L) G.textShadowCentred(G.W / 2, G.H - 70, 1.5f, P_COLOUR, s(R.string.reload))
    }

    private fun hud() {
        val W = G.W; val H = G.H
        G.begin2D()
        // The edges a little darker: the eye drawn to the middle.
        G.rect(0f, H * 0.82f, W, H, rgba(0f, 0f, 0f, 0f), rgba(0f, 0f, 0f, 0.35f))
        G.rect(0f, 0f, W, H * 0.12f, rgba(0f, 0f, 0f, 0.3f), rgba(0f, 0f, 0f, 0f))
        val since = now() - hurtAt
        if (hurtAt != 0L && since < 400) {
            val a = 0.45f * (1 - since / 400f)
            G.rect(0f, 0f, W, 70f, rgba(0.8f, 0f, 0f, a), rgba(0.8f, 0f, 0f, 0f))
            G.rect(0f, H - 70, W, H, rgba(0.8f, 0f, 0f, 0f), rgba(0.8f, 0f, 0f, a))
        }
        if (muzzle > 0.6f) G.rect(0f, 0f, W, H, rgba(1f, 0.95f, 0.8f, 0.06f))
        panel()
        val p = plan ?: return
        G.textShadowCentred(W / 2, 10f, 1f, rgba(1f, 1f, 1f, 0.85f), p.title.let { if (G.textWidth(it, 1f) > W * 0.42f) it.take(40) else it })
        if (bases) {
            val left = (pool.size - poolAt) + mon.count { it.alive }
            G.textShadowCentred(W / 2, 30f, 1f, rgba(1f, 0.85f, 0.3f, 0.95f), s(R.string.base_line).format(baseNo, left))
            drawArrows()
        } else {
            val f = if (p.length > 0) (songT / p.length).coerceIn(0f, 1f) else 0f
            G.rect(W / 2 - 120, 30f, W / 2 + 120, 34f, rgba(1f, 1f, 1f, 0.25f))
            G.rect(W / 2 - 120, 30f, W / 2 - 120 + 240 * f, 34f, rgba(1f, 0.85f, 0.3f, 0.9f))
        }
        val b = mon.getOrNull(bossAlive)
        if (b != null && b.alive) {
            val k = b.hp.toFloat() / b.maxHp
            G.box(W / 2 - 160, H - 40, W / 2 + 160, H - 24, 6f, rgba(0f, 0f, 0f, 0.6f))
            G.rect(W / 2 - 156, H - 36, W / 2 - 156 + 312 * k, H - 28, rgba(1f, 0.3f, 0.2f), rgba(0.7f, 0.1f, 0.1f))
        }
        sight(P_COLOUR)
        val t = now()
        if (t < bannerUntil) {
            G.textShadowCentred(W / 2, H * 0.36f, 3f, bannerColour, banner.let { if (G.textWidth(it, 3f) > W - 40) it.take(28) else it })
            if (bannerSmall.isNotEmpty()) G.textShadowCentred(W / 2, H * 0.36f + 56, 1.5f, rgba(1f, 1f, 1f, 0.9f), bannerSmall)
        }
        if (t < tipUntil) basesHow(W / 2, H * 0.36f + 60)
        if (t < summaryUntil) {
            G.box(W / 2 - 230, H * 0.62f, W / 2 + 230, H * 0.62f + 92, 12f, rgba(0f, 0f, 0f, 0.55f))
            for (i in 0..2) G.textCentred(W / 2, H * 0.62f + 10 + i * 26, 1.25f, rgba(1f, 1f, 1f, 0.95f), summary[i], 440f)
        }
        if (dark > 0.01f) G.rect(0f, 0f, W, H, rgba(0f, 0f, 0f, dark))
        if (failed) {
            G.box(W / 2 - 250, H / 2 - 50, W / 2 + 250, H / 2 + 50, 14f, rgba(0.3f, 0f, 0f, 0.75f))
            G.textCentred(W / 2, H / 2 - 34, 2f, WHITE, s(R.string.fell), 480f)
            G.textCentred(W / 2, H / 2 + 8, 1.25f, rgba(1f, 1f, 1f, 0.9f), s(R.string.again_soon), 480f)
        } else if (link.known && !link.playing) {
            G.box(W / 2 - 220, H / 2 - 40, W / 2 + 220, H / 2 + 44, 14f, rgba(0f, 0f, 0f, 0.6f))
            G.textCentred(W / 2, H / 2 - 24, 1.5f, WHITE, s(R.string.paused), 400f)
            G.textCentred(W / 2, H / 2 + 12, 1f, rgba(0.85f, 0.85f, 0.85f), s(R.string.play_on), 400f)
        }
    }

    private var tipUntil = 0L

    /** How playing by bases goes, in two lines (split where a sentence or the words part, near the middle). */
    private fun basesHow(cx: Float, y: Float) {
        val t = s(R.string.bases_how)
        val mid = t.length / 2
        val cut = t.indices.filter { t[it] in ";；。:：" }.minByOrNull { abs(it - mid) }?.takeIf { abs(it - mid) < t.length / 3 }?.plus(1)
            ?: t.indices.filter { t[it] == ' ' }.minByOrNull { abs(it - mid) } ?: mid
        val c = rgba(0.5f, 1f, 0.6f, 0.9f)
        G.textShadowCentred(cx, y, 1f, c, t.substring(0, cut).trim())
        G.textShadowCentred(cx, y + 22, 1f, c, t.substring(cut).trim())
    }

    /** The mode's button, top right: tapped, the other way to play. */
    private fun drawModeButton() {
        val b = modeButton()
        G.begin2D()
        G.box(b[0], b[1], b[2], b[3], 10f, rgba(0f, 0f, 0f, 0.55f))
        G.textCentred((b[0] + b[2]) / 2, b[1] + 8, 1f, if (bases) rgba(0.5f, 1f, 0.6f) else rgba(1f, 0.85f, 0.4f), s(if (bases) R.string.mode_bases else R.string.mode_song), b[2] - b[0] - 12)
    }

    /** The ways on, pulsing over the way ahead: an arrow each, which way and the song it plays. */
    private fun drawArrows() {
        if (phase != CLEAR) return
        val pulse = 0.75f + 0.25f * sin(now() / 180f)
        for (a in arrows) {
            val r = ARROW_R * pulse
            val x = arrowX(a); val y = arrowY
            G.disc(x, y, r * 1.35f, rgba(0f, 0f, 0f, 0.45f), rgba(0f, 0f, 0f, 0f))
            val c = when (a.way.kind) { Plan.CALMER -> rgba(0.45f, 0.75f, 1f); Plan.FIERCER -> rgba(1f, 0.4f, 0.25f); else -> rgba(0.5f, 1f, 0.6f) }
            val edge = shade(c, 0.5f)
            // Pointing up (on), leaning the way it goes.
            val lean = a.x / 2.1f * r * 0.5f
            G.tri(x + lean, y - r, c, x - r * 0.8f, y + r * 0.1f, edge, x + r * 0.8f, y + r * 0.1f, edge)
            G.rect(x - r * 0.32f, y + r * 0.1f, x + r * 0.32f, y + r * 0.9f, edge, shade(c, 0.3f))
            val word = s(when (a.way.kind) { Plan.CALMER -> R.string.way_calmer; Plan.FIERCER -> R.string.way_fiercer; else -> R.string.way_onward })
            G.textShadowCentred(x, y + r + 6, 1f, c, word)
            if (a.way.title.isNotEmpty()) G.textCentred(x, y + r + 28, 0.85f, rgba(1f, 1f, 1f, 0.9f), a.way.title, 230f)
        }
    }

    private fun waitScreen() {
        val W = G.W
        G.begin2D()
        G.box(W / 2 - 300, 110f, W / 2 + 300, if (bases) 390f else 374f, 22f, rgba(0f, 0f, 0f, 0.62f))
        G.textCentred(W / 2, 128f, 3f, rgba(0.95f, 0.25f, 0.2f), "Attacca'em'up")
        val soft = rgba(1f, 1f, 1f, 0.85f)
        when {
            !link.connected -> {
                G.textCentred(W / 2, 200f, 1.25f, soft, s(R.string.wait_attacca), 560f)
                G.textCentred(W / 2, 228f, 1f, soft, s(R.string.wait_attacca_more), 560f)
            }
            !link.known -> {
                G.textCentred(W / 2, 192f, 1.25f, soft, s(R.string.wait_play), 560f)
                G.textCentred(W / 2, 222f, 1f, soft, s(R.string.wait_play_more), 560f)
                G.textCentred(W / 2, 290f, 1f, rgba(1f, 1f, 1f, 0.6f), s(R.string.how_to), 570f)
                G.textCentred(W / 2, 314f, 1f, rgba(1f, 1f, 1f, 0.6f), s(R.string.how_more), 570f)
                if (bases) basesHow(W / 2, 338f)
            }
            else -> {
                G.textCentred(W / 2, 192f, 1.25f, soft, s(R.string.plays), 560f)
                G.textCentred(W / 2, 218f, 1.25f, rgba(1f, 0.85f, 0.4f), link.title, 560f)
                G.textCentred(W / 2, 256f, 1f, soft, s(R.string.level_waits), 560f)
                G.textCentred(W / 2, 290f, 1f, rgba(1f, 1f, 1f, 0.6f), s(R.string.how_to), 570f)
                G.textCentred(W / 2, 314f, 1f, rgba(1f, 1f, 1f, 0.6f), s(R.string.how_more), 570f)
                if (bases) basesHow(W / 2, 338f)
            }
        }
    }

    // ---------- Each picture ----------

    private var lastFrame = 0L

    /** After the GL context was made (again): the level's scenery anew. */
    fun glReady() {
        Scene.build(plan)
        Monsters.colours(plan)
    }

    fun frame() {
        val now = now()
        var frameDt = if (lastFrame != 0L) (now - lastFrame) / 1000f else 1 / 60f
        if (frameDt > 0.1f) frameDt = 0.1f
        lastFrame = now
        val t = ((now % 10_000_000L) / 1000.0).toFloat()

        val known = link.known
        link.takePlan()?.let { waitingPlan = it; waitingSince = now }
        val wp = waitingPlan
        if (wp != null && known && (wp.title == link.title || wp.title.isEmpty() || now - waitingSince > 3000 || plan == null)) {
            waitingPlan = null
            songT = (link.positionMs - wp.zero + (if (link.playing) now - link.atMs else 0)).toFloat()
            adopt(wp)
        }

        var dt = 0f
        val p = plan
        // (Attacca already on another song, its level not come yet: none of this one's monsters meanwhile.)
        val otherSong = known && p != null && link.title.isNotEmpty() && p.title.isNotEmpty() && link.title != p.title
        if (known && p != null) {
            val reported = (link.positionMs - p.zero + (if (link.playing) now - link.atMs else 0)).toFloat()
            if (songT < 0 || abs(reported - songT) > 1500) {
                val before = songT
                songT = reported
                if (failed && reported < failedSongT - 1000) { startLevel(false); say2(s(R.string.again), null, WHITE, 1800) }
                else if (before >= 0 && !bases && !otherSong) {
                    // A little on (a part skipped, a hiccup): the monsters stay.
                    if (reported > before && reported - before < 8000) { while (evAt < p.ev.size && p.ev[evAt].at < songT) evAt++ }
                    else seekTo(songT)
                }
            } else if (link.playing) {
                dt = frameDt
                songT += frameDt * 1000
                songT += (reported - songT) * 0.05f
            }
        }

        bot()
        readTaps()

        if (p != null && dt > 0 && !failed) {
            val loud = loudNow()
            val beatNo = (songT / beatMs()).toInt()
            val beat = beatNo != lastBeat
            lastBeat = beatNo
            stepProps()
            if (bases) {
                stepBase(beat, beatNo, dt)
            } else {
                while (!otherSong && evAt < p.ev.size && p.ev[evAt].at <= songT) spawn(p.ev[evAt++])
                val near = mon.any { it.alive && it.z - camZ > -11 }
                val speed = (0.7f + 2.4f * loud) * (if (near) 0.12f else 1f)
                camZ -= speed * dt
                walk += speed * dt * 2.2f
                camX += (0 - camX) * dt
            }
            pulse = exp(-(songT % beatMs()) / beatMs() * 5)
            stepMonsters(dt, beat)
            for (k in kits) if (k.alive && k.z > camZ - 1) k.alive = false
            if (p.storm > 0.3f && loud > 0.8f && frand() < 0.004f) flash = 1f
            if (hp <= 0 && bases) {
                // By bases: the base again, the music going on.
                score = levelStart
                baseNo--
                startBase(p)
                say2(s(R.string.again), null, WHITE, 1800)
            } else if (hp <= 0) {
                failed = true; failedAt = now; failedSongT = songT; restartTries = 1
                link.restart()
            }
        }
        if (failed && now - failedAt > 5000L * restartTries) {
            if (restartTries < 3) { restartTries++; link.restart() } else { failed = false; hp = LIVES }
        }
        Monsters.gibsStep(max(dt, 0f), camZ)
        for (sp in sparks) sp.life -= frameDt
        kick *= 0.82f
        flash *= 0.88f
        muzzle *= 0.75f
        dark = max(0f, dark - frameDt * 1.6f)
        if (plan == null) { camZ -= frameDt * 0.8f; walk += frameDt * 1.6f }

        G.frameStart()
        drawWorld(t)
        if (plan != null) hud() else waitScreen()
        drawModeButton()
        drawPauseButton()
        drawWorldButton()
    }
}
