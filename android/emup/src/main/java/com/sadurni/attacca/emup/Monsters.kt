package com.sadurni.attacca.emup

import android.opengl.Matrix
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** One monster (or the boss) on the way. */
class Monster {
    var alive = false
    var kind = Plan.WALKER
    var x = 0f; var y = 0f; var z = 0f; var scale = 1f
    var targetX = 0f; var speed = 0f; var fierce = 0f
    var hp = 0; var maxHp = 0
    var state = Monsters.APPROACH
    var stateT = 0f; var walk = 0f; var cooldown = 0f
    var leapFromZ = 0f
    var flashUntil = 0L
    var groaned = false
    var spin = 0f
    /** Its own looks: build, colours, what it wears and lacks. */
    var seed = 0
}

/**
 * The monsters, of jointed boxes, lit by the lamps or torches (and the shots): a shambling ghoul, a
 * thin runner leaning forward, a crawler on four legs which leaps, and the boss, a brute with horns,
 * chains and a glowing heart that beats with the song. No two alike. They flash white when hit, and
 * fall apart in pieces.
 */
object Monsters {
    const val APPROACH = 0; const val WINDUP = 1; const val LEAP = 2; const val STAGGER = 3

    private var skin = 0; private var rags = 0; private var crawler = 0; private var bossSkin = 0; private var eyes = 0; private var glow = 0
    private var hats = false

    fun colours(p: Plan?) {
        val near = p?.col?.get(4) ?: rgba(0.3f, 0.35f, 0.3f)
        val mid = p?.col?.get(3) ?: rgba(0.3f, 0.3f, 0.4f)
        val accent = p?.col?.get(5) ?: rgba(0.9f, 0.3f, 0.2f)
        skin = mixc(rgba(0.52f, 0.58f, 0.46f), near, 0.2f)
        rags = shade(mixc(mid, rgba(0.25f, 0.22f, 0.2f), 0.5f), 0.7f)
        crawler = mixc(rgba(0.42f, 0.2f, 0.17f), near, 0.15f)
        bossSkin = mixc(rgba(0.38f, 0.33f, 0.4f), mid, 0.3f)
        eyes = rgba(1f, 0.85f, 0.2f)
        glow = mixc(accent, rgba(1f, 0.3f, 0.1f), 0.4f)
        hats = p != null && (p.festive == Plan.FEST_CHRISTMAS || p.festive == Plan.FEST_ORTHODOX)
    }

    fun reach(m: Monster) = if (m.kind == Plan.BOSS) 5.6f else if (m.kind == Plan.LEAPER) 2f else 2.3f

    // ---------- Each its own ----------

    private class Looks {
        var tall = 1f; var wide = 1f; var hunch = 0f; var tilt = 0f; var jaw = 1f
        var skin = 0; var cloth = 0; var eye = 0
        var hair = false; var oneArm = false; var ribs = false; var strips = 1
    }

    private var lr = 0
    private fun lrnd(): Float { lr = lr * 1103515245 + 12345; return ((lr ushr 8) and 0xFFFF) / 65535f }
    private val looks = Looks()

    private fun looksOf(m: Monster, sk: Int, cl: Int): Looks {
        val k = looks
        lr = m.seed * -1640531535 + 17
        lrnd()
        k.tall = 0.9f + 0.22f * lrnd()
        k.wide = 0.88f + 0.28f * lrnd()
        k.hunch = 0.2f * lrnd()
        k.tilt = (lrnd() - 0.5f) * 0.5f
        k.jaw = 0.6f + 0.6f * lrnd()
        val tint = lrnd()
        k.skin = if (tint < 0.33f) mixc(sk, rgba(0.62f, 0.62f, 0.55f), 0.35f) else if (tint < 0.66f) mixc(sk, rgba(0.35f, 0.5f, 0.3f), 0.3f) else shade(sk, 0.85f + 0.3f * lrnd())
        val rag = lrnd()
        k.cloth = if (rag < 0.3f) shade(cl, 0.7f + 0.5f * lrnd()) else if (rag < 0.6f) mixc(cl, rgba(0.3f, 0.26f, 0.2f), 0.5f) else mixc(cl, rgba(0.2f, 0.24f, 0.32f), 0.45f)
        val e = lrnd()
        k.eye = if (e < 0.6f) eyes else if (e < 0.85f) rgba(1f, 0.25f, 0.15f) else rgba(0.6f, 0.9f, 1f)
        k.hair = lrnd() < 0.4f
        k.oneArm = lrnd() < 0.08f
        k.ribs = lrnd() < 0.3f
        k.strips = 1 + (lrnd() * 3).toInt()
        return k
    }

    // ---------- Drawing ----------

    private val pool = Array(160) { FloatArray(16) }
    private var pi = 0
    private fun mat(): FloatArray { val m = pool[pi]; pi = (pi + 1) % pool.size; return m }
    private val base = FloatArray(16)
    private val boxM = FloatArray(16)
    private var white = false

    private const val HALOS = 64
    private val halo = Array(HALOS) { FloatArray(3) }
    private val haloC = IntArray(HALOS)
    private val haloS = FloatArray(HALOS)
    private var halos = 0

    private const val DEG = (180.0 / Math.PI).toFloat()

    /** [parent] moved by (x, y, z) and turned (x first, then z, then y). */
    private fun joint(parent: FloatArray, x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float): FloatArray {
        val out = mat()
        System.arraycopy(parent, 0, out, 0, 16)
        Matrix.translateM(out, 0, x, y, z)
        if (rx != 0f) Matrix.rotateM(out, 0, rx * DEG, 1f, 0f, 0f)
        if (rz != 0f) Matrix.rotateM(out, 0, rz * DEG, 0f, 0f, 1f)
        if (ry != 0f) Matrix.rotateM(out, 0, ry * DEG, 0f, 1f, 0f)
        return out
    }

    private fun boxAt(parent: FloatArray, x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, c0: Int, tex: Int, lit0: Boolean) {
        var c = c0; var lit = lit0
        System.arraycopy(parent, 0, boxM, 0, 16)
        Matrix.translateM(boxM, 0, x, y, z)
        Matrix.scaleM(boxM, 0, sx, sy, sz)
        if (white) { c = WHITE; lit = false }
        if (lit) G.litBox(boxM, c, tex) else G.glowBox(boxM, c)
    }

    private val pIn = FloatArray(4); private val pOut = FloatArray(4)

    private fun addHalo(parent: FloatArray, x: Float, y: Float, z: Float, c: Int, size: Float) {
        if (halos >= HALOS || white) return
        pIn[0] = x; pIn[1] = y; pIn[2] = z; pIn[3] = 1f
        Matrix.multiplyMV(pOut, 0, parent, 0, pIn, 0)
        halo[halos][0] = pOut[0]; halo[halos][1] = pOut[1]; halo[halos][2] = pOut[2]
        haloC[halos] = c; haloS[halos++] = size
    }

    private fun eyeGlow(parent: FloatArray, x: Float, y: Float, z: Float, size: Float, c: Int) {
        boxAt(parent, x, y, z, size, size * 0.7f, 0.03f, c, Tex.PLAIN, false)
        addHalo(parent, x, y, z + 0.02f, c, size * 4)
    }

    private fun hat(head: FloatArray, top: Float) {
        val red = rgba(0.8f, 0.08f, 0.08f); val fur = rgba(0.95f, 0.95f, 0.92f)
        boxAt(head, 0f, top + 0.02f, 0f, 0.36f, 0.07f, 0.36f, fur, Tex.CLOTH, true)
        boxAt(head, 0f, top + 0.1f, 0f, 0.3f, 0.12f, 0.3f, red, Tex.CLOTH, true)
        val tip = joint(head, 0f, top + 0.16f, -0.02f, -0.5f, 0f, 0.15f)
        boxAt(tip, 0f, 0.08f, 0f, 0.2f, 0.16f, 0.2f, red, Tex.CLOTH, true)
        boxAt(tip, 0f, 0.2f, 0f, 0.12f, 0.12f, 0.12f, red, Tex.CLOTH, true)
        boxAt(tip, 0f, 0.3f, 0f, 0.1f, 0.1f, 0.1f, fur, Tex.CLOTH, true)
    }

    private val PI = Math.PI.toFloat()

    private fun humanoid(m: Monster, t: Float, pulse: Float, sk: Int, cl: Int, boss: Boolean, runner: Boolean) {
        val k = looksOf(m, sk, cl)
        if (boss) { k.tall = 1f; k.wide = 1.35f; k.oneArm = false; k.hair = false; k.ribs = false }
        if (runner) k.wide *= 0.8f
        val w = m.walk; val swing = sin(w) * (if (runner) 0.8f else 0.45f)
        var lean = (if (runner) 0.55f else 0.22f) + k.hunch
        val wide = k.wide; val tall = k.tall
        var armX = if (runner) -0.5f + swing else 1.35f + sin(w * 0.5f) * 0.15f
        var elbow = if (runner) 0.9f else 0.25f + 0.15f * sin(w * 0.7f)
        if (m.state == WINDUP) {
            val q = m.stateT
            armX = if (q < 0.8f) 1.35f + q / 0.8f * 1.5f else 2.85f - (q - 0.8f) / 0.2f * 2f
            elbow = if (q < 0.8f) 0.6f else 0.1f
        }
        if (m.state == STAGGER) { armX = 0.4f; lean = -0.35f; elbow = 0.5f }
        var jaw = (0.12f + 0.25f * max(0f, sin(t * (2.5f + k.jaw) + m.seed))) * k.jaw
        if (m.state == WINDUP) jaw = 0.5f
        val thigh = 0.44f * tall; val shin = 0.44f * tall; val hip = thigh + shin + 0.06f
        for (s in intArrayOf(-1, 1)) {
            val sw = if (s < 0) swing else -swing
            val bend = max(0f, sin(w + (if (s < 0) 0f else PI) + 1.2f)) * (if (runner) 1.1f else 0.6f) + 0.1f
            val hipJ = joint(base, s * 0.13f * wide, hip, 0f, -sw, 0f, s * 0.04f)
            boxAt(hipJ, 0f, -thigh / 2, 0f, 0.17f * wide, thigh, 0.19f, k.cloth, Tex.CLOTH, true)
            val knee = joint(hipJ, 0f, -thigh, 0f, bend, 0f, 0f)
            boxAt(knee, 0f, -shin / 2, 0f, 0.14f * wide, shin, 0.15f, if (runner) k.skin else shade(k.cloth, 0.9f), if (runner) Tex.SKIN else Tex.CLOTH, true)
            val ankle = joint(knee, 0f, -shin, 0f, -bend * 0.6f, 0f, 0f)
            boxAt(ankle, 0f, -0.03f, 0.05f, 0.13f, 0.07f, 0.26f, shade(k.skin, 0.7f), Tex.SKIN, true)
        }
        boxAt(base, 0f, hip, 0f, 0.36f * wide, 0.18f, 0.22f * wide, shade(k.cloth, 0.85f), Tex.CLOTH, true)
        val torso = joint(base, 0f, hip + 0.04f, 0f, lean, 0f, sin(w) * 0.06f)
        val chest = 0.62f * tall
        boxAt(torso, 0f, chest / 2, 0f, 0.52f * wide, chest, 0.28f * wide, k.cloth, Tex.CLOTH, true)
        if (k.ribs) {
            boxAt(torso, 0.06f, chest * 0.55f, 0.14f * wide, 0.22f * wide, chest * 0.4f, 0.02f, k.skin, Tex.SKIN, true)
            for (r in 0..2) boxAt(torso, 0.06f, chest * (0.42f + r * 0.11f), 0.155f * wide, 0.2f * wide, 0.025f, 0.02f, rgba(0.75f, 0.72f, 0.62f), Tex.PLAIN, true)
        }
        for (i in 0 until k.strips) {
            val x = (-0.18f + 0.36f * (i + 0.5f) / k.strips) * wide
            val strip = joint(torso, x, 0.02f, 0.13f * wide, sin(t * 3 + i * 2 + m.seed) * 0.2f - swing * 0.3f - lean * 0.6f, 0f, 0f)
            val len = 0.2f + 0.12f * ((m.seed ushr (i * 3)) and 3) / 3f
            boxAt(strip, 0f, -len / 2, 0f, 0.08f, len, 0.02f, shade(k.cloth, 0.8f), Tex.CLOTH, true)
        }
        if (boss) {
            boxAt(torso, 0f, chest * 0.25f, 0.15f * wide, 0.4f * wide, 0.14f, 0.04f, rgba(0.35f, 0.35f, 0.38f), Tex.METAL, true)
            boxAt(torso, -0.5f, chest, 0f, 0.12f, 0.3f, 0.12f, glow, Tex.PLAIN, false)
            boxAt(torso, 0.5f, chest, 0f, 0.12f, 0.3f, 0.12f, glow, Tex.PLAIN, false)
            val h = 0.16f + 0.06f * pulse
            boxAt(torso, 0f, chest * 0.52f, 0.15f * wide + 0.02f, h, h, 0.05f, mixc(glow, rgba(1f, 1f, 0.8f), pulse * 0.6f), Tex.PLAIN, false)
            addHalo(torso, 0f, chest * 0.52f, 0.2f * wide, glow, 0.5f + 0.4f * pulse)
        }
        val upper = 0.36f * tall; val fore = 0.34f * tall
        for (s in intArrayOf(-1, 1)) {
            if (k.oneArm && s > 0) {
                boxAt(torso, s * 0.33f * wide, chest - 0.1f, 0f, 0.14f, 0.12f, 0.15f, shade(k.skin, 0.6f), Tex.SKIN, true)
                continue
            }
            val sh = joint(torso, s * 0.34f * wide, chest - 0.06f, 0f, -(armX + s * swing * 0.3f) + lean * 0.5f, 0f, s * 0.12f)
            boxAt(sh, 0f, -upper / 2, 0f, 0.15f * wide, upper, 0.15f * wide, if (runner) k.cloth else k.skin, if (runner) Tex.CLOTH else Tex.SKIN, true)
            val el = joint(sh, 0f, -upper, 0f, -elbow, 0f, 0f)
            boxAt(el, 0f, -fore / 2, 0f, 0.12f * wide, fore, 0.12f * wide, k.skin, Tex.SKIN, true)
            val hand = joint(el, 0f, -fore, 0f, -0.3f, 0f, 0f)
            boxAt(hand, 0f, -0.06f, 0f, 0.13f * wide, 0.12f, 0.08f * wide, shade(k.skin, 0.9f), Tex.SKIN, true)
            for (f in -1..1) boxAt(hand, f * 0.04f * wide, if (boss) -0.18f else -0.14f, 0.02f, 0.025f, if (boss) 0.14f else 0.07f, 0.025f, if (boss) rgba(0.8f, 0.78f, 0.68f) else shade(k.skin, 0.75f), Tex.PLAIN, true)
            if (boss) {
                boxAt(el, 0f, -fore * 0.7f, 0f, 0.16f * wide, 0.06f, 0.16f * wide, rgba(0.3f, 0.3f, 0.32f), Tex.METAL, true)
                val chain = joint(el, 0.08f * s, -fore * 0.7f, 0f, armX * 0.8f + sin(t * 4 + s) * 0.3f, 0f, 0f)
                for (c in 0..3) boxAt(chain, 0f, -0.06f - c * 0.1f, 0f, if (c % 2 == 1) 0.02f else 0.07f, 0.1f, if (c % 2 == 1) 0.07f else 0.02f, rgba(0.32f, 0.3f, 0.3f), Tex.METAL, true)
            }
        }
        boxAt(torso, 0f, chest + 0.05f, 0.02f, 0.13f, 0.12f, 0.13f, shade(k.skin, 0.85f), Tex.SKIN, true)
        val head = joint(torso, 0f, chest + 0.1f, 0.03f, -lean * 0.4f, 0f, sin(t * 1.7f + m.x) * 0.18f + k.tilt)
        boxAt(head, 0f, 0.17f, 0f, 0.3f, 0.3f, 0.31f, k.skin, Tex.SKIN, true)
        boxAt(head, -0.075f, 0.2f, 0.152f, 0.1f, 0.075f, 0.02f, rgba(0.04f, 0.03f, 0.03f), Tex.PLAIN, false)
        boxAt(head, 0.075f, 0.2f, 0.152f, 0.1f, 0.075f, 0.02f, rgba(0.04f, 0.03f, 0.03f), Tex.PLAIN, false)
        val eye = k.eye; val hair = k.hair; val skinK = k.skin
        eyeGlow(head, -0.075f, 0.2f, 0.165f, 0.05f, eye)
        eyeGlow(head, 0.075f, 0.2f, 0.165f, 0.05f, eye)
        boxAt(head, 0f, 0.1f, 0.156f, 0.18f, 0.025f, 0.015f, rgba(0.8f, 0.78f, 0.62f), Tex.PLAIN, true)
        val jawJ = joint(head, 0f, 0.07f, 0f, jaw, 0f, 0f)
        boxAt(jawJ, 0f, -0.04f, 0.07f, 0.25f, 0.07f, 0.17f, shade(skinK, 0.9f), Tex.SKIN, true)
        boxAt(jawJ, 0f, 0f, 0.145f, 0.17f, 0.025f, 0.015f, rgba(0.8f, 0.78f, 0.62f), Tex.PLAIN, true)
        if (hair) boxAt(head, 0f, 0.3f, -0.03f, 0.32f, 0.07f, 0.3f, rgba(0.1f, 0.08f, 0.06f), Tex.CLOTH, true)
        if (boss) for (s in intArrayOf(-1, 1)) {
            val horn = joint(head, s * 0.13f, 0.32f, 0f, -0.3f, 0f, -s * 0.45f)
            boxAt(horn, 0f, 0.1f, 0f, 0.08f, 0.2f, 0.08f, rgba(0.85f, 0.82f, 0.7f), Tex.PLAIN, true)
            boxAt(horn, 0f, 0.24f, -0.02f, 0.05f, 0.12f, 0.05f, rgba(0.9f, 0.88f, 0.78f), Tex.PLAIN, true)
        }
        if (hats) hat(head, 0.32f + if (hair) 0.04f else 0f)
    }

    private fun crawlerShape(m: Monster, t: Float) {
        val k = looksOf(m, crawler, crawler)
        val w = m.walk
        val c = mixc(crawler, k.skin, 0.25f)
        val eye = k.eye
        val up = if (m.state == LEAP) -0.5f else 0f
        val body = joint(base, 0f, 0.42f, 0f, up, 0f, sin(w) * 0.05f)
        for (i in 0..2) {
            val z = 0.38f - i * 0.36f; val s = 1 - i * 0.12f
            boxAt(body, 0f, -0.02f * i, z, 0.5f * s, 0.32f * s, 0.36f, shade(c, 1 - i * 0.08f), Tex.SKIN, true)
            boxAt(body, 0f, 0.17f * s, z, 0.05f, 0.12f, 0.05f, rgba(0.75f, 0.7f, 0.6f), Tex.PLAIN, true)
        }
        val head = joint(body, 0f, 0.06f, 0.62f, -up * 0.5f, sin(t * 2 + m.seed) * 0.2f, 0f)
        boxAt(head, 0f, 0.02f, 0.1f, 0.3f, 0.2f, 0.28f, shade(c, 1.15f), Tex.SKIN, true)
        eyeGlow(head, -0.07f, 0.08f, 0.245f, 0.05f, eye)
        eyeGlow(head, 0.07f, 0.08f, 0.245f, 0.05f, eye)
        if (hats) hat(head, 0.1f)
        val jawJ = joint(head, 0f, -0.06f, 0f, 0.15f + 0.35f * max(0f, sin(t * 7 + m.seed)), 0f, 0f)
        boxAt(jawJ, 0f, -0.03f, 0.13f, 0.26f, 0.06f, 0.26f, shade(c, 0.9f), Tex.SKIN, true)
        boxAt(jawJ, 0f, 0.005f, 0.24f, 0.2f, 0.03f, 0.02f, rgba(0.85f, 0.82f, 0.7f), Tex.PLAIN, true)
        boxAt(head, 0f, -0.08f, 0.235f, 0.2f, 0.03f, 0.02f, rgba(0.85f, 0.82f, 0.7f), Tex.PLAIN, true)
        for (i in 0..3) {
            val sx = if (i % 2 == 1) 1f else -1f; val sz = if (i < 2) 0.34f else -0.3f
            val sw = sin(w + (if (i == 0 || i == 3) 0f else PI)) * 0.7f
            val hipJ = joint(body, sx * 0.24f, 0f, sz, sw, 0f, -sx)
            boxAt(hipJ, 0f, -0.17f, 0f, 0.11f, 0.34f, 0.11f, shade(c, 0.85f), Tex.SKIN, true)
            val knee = joint(hipJ, 0f, -0.34f, 0f, 0f, 0f, sx * 1.35f)
            boxAt(knee, 0f, -0.17f, 0f, 0.08f, 0.34f, 0.08f, shade(c, 0.75f), Tex.SKIN, true)
            boxAt(knee, 0f, -0.35f, 0.04f, 0.1f, 0.04f, 0.14f, rgba(0.7f, 0.66f, 0.56f), Tex.PLAIN, true)
        }
        var tail = joint(body, 0f, 0f, -0.55f, 0.25f, 0f, 0f)
        for (i in 0..4) {
            val next = joint(tail, 0f, 0f, -0.14f, 0.12f, sin(t * 4 - i * 0.8f + m.seed) * 0.35f, 0f)
            val s = 0.14f - i * 0.02f
            boxAt(next, 0f, 0f, -0.07f, s, s, 0.16f, shade(c, 0.9f - i * 0.05f), Tex.SKIN, true)
            tail = next
        }
    }

    fun draw(m: Monster, camX: Float, camZ: Float, t: Float, pulse: Float) {
        val face = atan2(camX - m.x, camZ - m.z)
        Matrix.setIdentityM(base, 0)
        Matrix.translateM(base, 0, m.x, m.y, m.z)
        Matrix.rotateM(base, 0, face * DEG, 0f, 1f, 0f)
        Matrix.scaleM(base, 0, m.scale, m.scale, m.scale)
        white = System.currentTimeMillis() < m.flashUntil
        when (m.kind) {
            Plan.RUNNER -> humanoid(m, t, pulse, shade(skin, 1.1f), shade(rags, 0.8f), false, true)
            Plan.LEAPER -> crawlerShape(m, t)
            Plan.BOSS -> humanoid(m, t, pulse, bossSkin, shade(bossSkin, 0.6f), true, false)
            else -> humanoid(m, t, pulse, skin, rags, false, false)
        }
        white = false
    }

    private val at3 = FloatArray(3)

    fun shadow(m: Monster) {
        at3[0] = m.x; at3[1] = 0.03f; at3[2] = m.z
        val s = (if (m.kind == Plan.BOSS) 2.6f else if (m.kind == Plan.LEAPER) 1.5f else 1.1f) * m.scale * (1 - min(0.5f, m.y * 0.3f))
        G.decal(at3, 1, s, 0f, rgba(0f, 0f, 0f, 0.5f), Tex.GLOW)
    }

    fun drawHalos() {
        G.boxesDone()
        if (halos == 0) return
        G.depthWrite(false)
        G.blendAdd(true)
        G.puffsBegin(Tex.GLOW)
        for (i in 0 until halos) G.puff(halo[i][0], halo[i][1], halo[i][2], haloS[i], alpha(haloC[i], 0.55f))
        G.puffsEnd()
        G.blendAdd(false)
        G.depthWrite(true)
        halos = 0
    }

    /** Where it can be hit: centre (x, y, z) and radius, in [out]. */
    fun head(m: Monster, out: FloatArray) {
        val s = m.scale
        out[0] = m.x
        if (m.kind == Plan.LEAPER) { out[1] = m.y + 0.5f * s; out[2] = m.z + 0.68f * s; out[3] = 0.22f * s; return }
        val k = looksOf(m, skin, rags)
        val tall = if (m.kind == Plan.BOSS) 1f else k.tall
        val lean = (if (m.kind == Plan.RUNNER) 0.55f else 0.22f) + k.hunch
        out[1] = m.y + (0.94f * tall + 0.04f + (0.62f * tall + 0.1f) * cos(lean) + 0.17f) * s
        out[2] = m.z + ((0.62f * tall + 0.1f) * sin(lean) + 0.03f) * s
        out[3] = 0.24f * s
    }

    fun body(m: Monster, out: FloatArray) {
        val s = m.scale
        out[0] = m.x
        if (m.kind == Plan.LEAPER) { out[1] = m.y + 0.4f * s; out[2] = m.z; out[3] = 0.5f * s; return }
        out[1] = m.y + 1.1f * s
        out[2] = m.z + 0.12f * s
        out[3] = (if (m.kind == Plan.BOSS) 0.62f else 0.46f) * s
    }

    // ---------- Pieces ----------

    private class Gib { var x = 0f; var y = 0f; var z = 0f; var vx = 0f; var vy = 0f; var vz = 0f; var size = 0f; var spin = 0f; var life = 0f; var c = 0; var tex = 0 }
    private val gibs = Array(220) { Gib() }
    private var gibAt = 0
    private val rand = java.util.Random()
    private fun frand() = rand.nextFloat()
    private val bodyAt = FloatArray(4)

    fun gibsBurst(m: Monster) {
        body(m, bodyAt)
        val bx = bodyAt[0]; val by = bodyAt[1]; val bz = bodyAt[2]; val br = bodyAt[3]
        val n = if (m.kind == Plan.BOSS) 40 else 16
        val a = if (m.kind == Plan.LEAPER) crawler else if (m.kind == Plan.BOSS) bossSkin else skin
        val b = if (m.kind == Plan.BOSS) glow else rags
        for (i in 0 until n) {
            val g = gibs[gibAt]
            gibAt = (gibAt + 1) % gibs.size
            g.x = bx + (frand() - 0.5f) * br; g.y = by + (frand() - 0.5f) * br; g.z = bz + (frand() - 0.5f) * br
            g.vx = (frand() - 0.5f) * 5 * m.scale; g.vy = 1.5f + frand() * 4; g.vz = (frand() - 0.55f) * 3
            g.size = (0.06f + frand() * 0.16f) * (if (m.kind == Plan.BOSS) 1.8f else 1f)
            g.spin = frand() * 6
            g.life = 1f + frand() * 0.6f
            val which = i % 4
            g.c = when (which) { 0 -> rgba(0.55f, 0.04f, 0.04f); 1 -> a; 2 -> b; else -> rgba(0.75f, 0.72f, 0.62f) }
            g.tex = when (which) { 1 -> Tex.SKIN; 2 -> Tex.CLOTH; else -> Tex.PLAIN }
        }
    }

    /** Pieces of anything (a crate, glass, a barrel going up): [n] of them, of [size], flung with [force]. */
    fun gibsBurstAt(x: Float, y: Float, z: Float, c: Int, c2: Int, tex: Int, n: Int, size: Float, force: Float) {
        for (i in 0 until n) {
            val g = gibs[gibAt]
            gibAt = (gibAt + 1) % gibs.size
            g.x = x + (frand() - 0.5f) * size * 2; g.y = y + (frand() - 0.5f) * size * 2; g.z = z + (frand() - 0.5f) * size * 2
            g.vx = (frand() - 0.5f) * 4 * force; g.vy = (0.5f + frand() * 3) * force; g.vz = (frand() - 0.6f) * 3 * force
            g.size = size * (0.5f + frand())
            g.spin = frand() * 6
            g.life = 0.9f + frand() * 0.7f
            g.c = if (i % 2 == 1) c else c2
            g.tex = tex
        }
    }

    fun gibsStep(dt: Float, camZ: Float) {
        for (g in gibs) {
            if (g.life <= 0) continue
            g.life -= dt
            g.vy -= 12 * dt
            g.x += g.vx * dt; g.y += g.vy * dt; g.z += g.vz * dt
            if (g.y < g.size / 2) { g.y = g.size / 2; g.vy *= -0.3f; g.vx *= 0.6f; g.vz *= 0.6f }
            // (Not into the eye: a piece that close would fill the screen.)
            if (g.z > camZ - 1.2f) { g.z = camZ - 1.2f; g.vz *= -0.3f }
            g.spin += dt * 8
        }
    }

    private val gm = FloatArray(16)

    fun gibsDraw() {
        for (g in gibs) {
            if (g.life <= 0) continue
            Matrix.setIdentityM(gm, 0)
            Matrix.translateM(gm, 0, g.x, g.y, g.z)
            Matrix.rotateM(gm, 0, g.spin * DEG, 0f, 1f, 0f)
            Matrix.rotateM(gm, 0, g.spin * 0.7f * DEG, 1f, 0f, 0f)
            val k = g.size * (if (g.life < 0.3f) g.life / 0.3f else 1f)
            Matrix.scaleM(gm, 0, k, k, k)
            G.litBox(gm, g.c, g.tex)
        }
        G.boxesDone()
    }

    fun gibsClear() { for (g in gibs) g.life = 0f }
}

/** Marks left on the scenery: bullet holes where stray shots struck, and blood where monsters were hit or fell. */
object Fx {
    private class Mark { val p = FloatArray(3); var axis = 0; var on = false; var size = 0f; var turn = 0f; var c = 0 }
    private val holes = Array(48) { Mark() }
    private val splats = Array(40) { Mark() }
    private var holeAt = 0; private var splatAt = 0
    private val rand = java.util.Random()

    fun hole(at: FloatArray, axis: Int) {
        val m = holes[holeAt]; holeAt = (holeAt + 1) % holes.size
        System.arraycopy(at, 0, m.p, 0, 3)
        m.axis = axis; m.on = true
        m.size = 0.14f + rand.nextFloat() * 0.08f
        m.turn = rand.nextFloat() * 6.28f
        m.c = rgba(0.04f, 0.035f, 0.03f, 0.92f)
    }

    fun splat(x: Float, z: Float, size: Float) {
        val m = splats[splatAt]; splatAt = (splatAt + 1) % splats.size
        m.p[0] = x; m.p[1] = 0.025f + rand.nextFloat() * 0.01f; m.p[2] = z
        m.axis = 1; m.on = true
        m.size = size * (0.8f + rand.nextFloat() * 0.4f)
        m.turn = rand.nextFloat() * 6.28f
        m.c = rgba(0.3f + rand.nextFloat() * 0.12f, 0.02f, 0.02f, 0.85f)
    }

    fun draw(camZ: Float) {
        G.depthWrite(false)
        for (m in splats) {
            if (!m.on) continue
            if (m.p[2] > camZ + 3) { m.on = false; continue }
            G.decal(m.p, 1, m.size, m.turn, m.c, Tex.SPLAT)
        }
        for (m in holes) {
            if (!m.on) continue
            if (m.p[2] > camZ + 3) { m.on = false; continue }
            G.decal(m.p, m.axis, m.size, m.turn, m.c, Tex.HOLE)
        }
        G.depthWrite(true)
    }

    fun clear() { for (m in holes) m.on = false; for (m in splats) m.on = false }
}
