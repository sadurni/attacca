package com.sadurni.attacca.emup

import android.opengl.Matrix

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The scenery of a level, made once into buffers (eight pieces of each place, each its own, drawn one
 * after the other along the way): a street at night (road with its cracks and puddles, kerbs and
 * paving, houses of brick or plaster each its own height, floors and windows, lit, dark, boarded or
 * shuttered, doors; lamps, wrecks, bins, barrels, crates) or a crypt (worn flagstones, walls with
 * niches of skulls, vaults, pillars, chains and webs, coffins and candles, bones). Textured, in the
 * song's colours darkened, no two pieces quite alike; lit by the nearest lamps or torches; in the
 * air, rain, snow, dust, papers and low fog. On the festive days, their touches.
 */
object Scene {
    const val WAY = 3.4f
    const val SEG = 6f
    private const val KINDS = 11
    private const val PLAIN_KINDS = 8
    private const val CURVE_L = 8
    private const val CURVE_R = 9
    private const val CROSSING = 10
    /** A bent piece turns by this much (four make a quarter turn). */
    private const val CURVE = (Math.PI / 8).toFloat()
    private const val PATHN = 1500
    private const val BROKEN = 64
    private const val SIDE = 18f
    private const val AHEAD = 12
    private const val STARS = 90

    private class Spot(val x: Float, val y: Float, val z: Float, val dead: Boolean, val flicker: Boolean)
    private class Glow(val x: Float, val y: Float, val z: Float, val size: Float, val c: Int, val how: Int)
    private class Wall(val z0: Float, val z1: Float, val x: Float, val h: Float)
    private class Pane(val x: Float, val z0: Float, val z1: Float, val y0: Float, val y1: Float, val side: Int)

    private val pieces = arrayOfNulls<G.DList>(KINDS)
    private val lamps = Array(KINDS) { ArrayList<Spot>() }
    private val glows = Array(KINDS) { ArrayList<Glow>() }
    private val walls = Array(KINDS) { arrayOf(ArrayList<Wall>(), ArrayList<Wall>()) }
    var place = Plan.STREET; private set
    private var festive = 0; private var kings = false; private var show = false
    private var skyTop = 0; private var skyLow = 0; private var fogColour = 0; private var lampColour = 0
    var lightColour = 0; private set
    var ambientColour = 0; private set
    private var fogFrom = 8f; private var fogTo = 42f; private var rain = 0f; private var night = 1f
    private var rs = 1
    private val starX = FloatArray(STARS); private val starY = FloatArray(STARS); private val starB = FloatArray(STARS)
    private lateinit var m: G.Mesh
    private val panes = Array(KINDS) { ArrayList<Pane>() }
    private val steamOn = BooleanArray(KINDS); private val steamX = FloatArray(KINDS); private val steamZ = FloatArray(KINDS)
    private val brokePiece = IntArray(BROKEN); private val brokeWhat = IntArray(BROKEN); private val brokeIdx = IntArray(BROKEN)
    private var brokeAt = 0
    // The way: each piece's kind, where it starts in the world and which way it heads there.
    private val pathKind = IntArray(PATHN)
    private val pathX = FloatArray(PATHN + 1); private val pathZ = FloatArray(PATHN + 1); private val pathH = FloatArray(PATHN + 1)
    /** Which way the way heads where the camera is (radians, + to the left). */
    var heading = 0f; private set
    private var buildKind = 0
    private fun bendOf(kind: Int) = if (kind == CURVE_L) CURVE / SEG else if (kind == CURVE_R) -CURVE / SEG else 0f

    private fun rnd(): Float { rs = rs * 1103515245 + 12345; return ((rs ushr 8) and 0xFFFF) / 65535f }
    private fun between(a: Float, b: Float) = a + (b - a) * rnd()
    private fun grey(v: Float) = rgba(v, v, v)
    private fun nightly(c: Int, k: Float) = shade(mixc(c, rgba(0.2f, 0.24f, 0.32f), 0.4f), k)
    private fun vary(c: Int, amount: Float): Int {
        val o = shade(c, 1 + (rnd() - 0.5f) * amount)
        val r = min(255f, rr(o) * (1 + (rnd() - 0.5f) * amount * 0.4f)).toInt()
        val b = min(255f, rb(o) * (1 + (rnd() - 0.5f) * amount * 0.4f)).toInt()
        return rgb8(r, rg(o), b, ra(o))
    }
    private fun christmas() = festive == Plan.FEST_CHRISTMAS || festive == Plan.FEST_ORTHODOX

    private fun addGlow(kind: Int, x: Float, y: Float, z: Float, size: Float, c: Int, how: Int) {
        if (glows[kind].size < 48) glows[kind] += Glow(x, y, z, size, c, how)
    }

    private fun box(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, c: Int) = m.box(min(x0, x1), y0, min(z0, z1), max(x0, x1), y1, max(z0, z1), c)
    private fun quadXY(x0: Float, y0: Float, x1: Float, y1: Float, z: Float, c: Int) = m.quad(floatArrayOf(x0, y0, z), floatArrayOf(x1, y0, z), floatArrayOf(x1, y1, z), floatArrayOf(x0, y1, z), c)
    private fun wallQuad(fx: Float, z0: Float, z1: Float, y0: Float, y1: Float, c: Int, fit: Boolean) {
        val a = floatArrayOf(fx, y0, z0); val b = floatArrayOf(fx, y0, z1); val cc = floatArrayOf(fx, y1, z1); val d = floatArrayOf(fx, y1, z0)
        if (fit) m.quadFit(a, b, cc, d, c) else m.quad(a, b, cc, d, c)
    }
    private fun groundQuad(x0: Float, z0: Float, x1: Float, z1: Float, y: Float, c: Int) = m.quad(floatArrayOf(x0, y, z0), floatArrayOf(x1, y, z0), floatArrayOf(x1, y, z1), floatArrayOf(x0, y, z1), c)

    private val XMAS = intArrayOf(rgb8(255, 60, 50), rgb8(70, 230, 90), rgb8(255, 200, 60), rgb8(80, 140, 255))

    // ---------- Festive touches ----------

    private fun diya(kind: Int, x: Float, y: Float, z: Float) {
        m.tex(Tex.PLAIN)
        box(x - 0.07f, y, z - 0.07f, x + 0.07f, y + 0.05f, z + 0.07f, rgba(0.55f, 0.28f, 0.12f))
        addGlow(kind, x, y + 0.11f, z, 0.32f, rgba(1f, 0.65f, 0.2f), 2)
    }

    private fun lantern(kind: Int, x: Float, y: Float, z: Float, c: Int) {
        m.tex(Tex.PLAIN)
        m.glow(true)
        box(x - 0.18f, y - 0.22f, z - 0.18f, x + 0.18f, y + 0.22f, z + 0.18f, c)
        m.glow(false)
        box(x - 0.12f, y + 0.22f, z - 0.12f, x + 0.12f, y + 0.28f, z + 0.12f, rgba(0.85f, 0.65f, 0.2f))
        box(x - 0.12f, y - 0.28f, z - 0.12f, x + 0.12f, y - 0.22f, z + 0.12f, rgba(0.85f, 0.65f, 0.2f))
        box(x - 0.015f, y + 0.28f, z - 0.015f, x + 0.015f, y + 0.6f, z + 0.015f, grey(0.1f))
        addGlow(kind, x, y, z, 1.1f, c, 0)
    }

    private fun kadomatsu(x: Float, z: Float) {
        m.tex(Tex.PLAIN)
        val bamboo = rgba(0.3f, 0.55f, 0.25f); val straw = rgba(0.6f, 0.5f, 0.3f)
        box(x - 0.22f, 0f, z - 0.22f, x + 0.22f, 0.45f, z + 0.22f, straw)
        box(x - 0.06f, 0.4f, z - 0.05f, x + 0.04f, 1.35f, z + 0.05f, bamboo)
        box(x - 0.16f, 0.4f, z - 0.12f, x - 0.06f, 1.1f, z - 0.02f, shade(bamboo, 0.9f))
        box(x + 0.04f, 0.4f, z + 0.02f, x + 0.14f, 0.95f, z + 0.12f, shade(bamboo, 1.1f))
        box(x - 0.25f, 0.45f, z - 0.25f, x + 0.25f, 0.7f, z + 0.25f, rgba(0.12f, 0.3f, 0.15f))
    }

    // ---------- The street ----------

    private fun window(kind: Int, fx: Float, side: Int, z: Float, y: Float, w: Float, h: Float, wall: Int, col: IntArray, style: Int) {
        val r = rnd()
        val lit = mixc(col[6], rgba(1f, 0.8f, 0.45f), 0.5f)
        val out = -side * 0.02f
        m.tex(Tex.STONE)
        val x0 = fx; val x1 = fx - side * 0.14f
        box(x0, y - 0.1f, z - w - 0.05f, x1, y, z + 0.05f, shade(wall, 1.25f))
        if (christmas()) { m.tex(Tex.PLAIN); box(x0, y, z - w - 0.04f, x1, y + 0.03f, z + 0.04f, rgba(0.92f, 0.94f, 1f)) }
        if (festive == Plan.FEST_DIWALI && rnd() < 0.5f) diya(kind, fx - side * 0.08f, y, z - w / 2)
        if (r < 0.16f + 0.06f * style) {
            m.tex(Tex.WINDOW); m.glow(true)
            val c = if (rnd() < 0.3f) mixc(lit, col[5], 0.35f) else vary(lit, 0.25f)
            wallQuad(fx + out, z, z - w, y, y + h, c, true)
            m.glow(false)
            if (panes[kind].size < 24) panes[kind] += Pane(fx + out, z, z - w, y, y + h, side)
        } else if (r < 0.3f) {
            m.tex(Tex.BOARDS); wallQuad(fx + out, z, z - w, y, y + h, vary(rgba(0.35f, 0.25f, 0.16f), 0.3f), true)
        } else if (r < 0.42f) {
            m.tex(Tex.SHUTTER); wallQuad(fx + out, z, z - w, y, y + h, nightly(vary(col[5], 0.4f), 0.6f), true)
        } else if (r < 0.48f) {
            m.tex(Tex.PLAIN); wallQuad(fx + out, z, z - w, y, y + h, grey(0.03f), true)
        } else {
            m.tex(Tex.WINDOW); wallQuad(fx + out, z, z - w, y, y + h, vary(shade(nightly(col[0], 0.7f), 0.6f), 0.3f), true)
        }
    }

    private fun house(kind: Int, side: Int, at: Float, len: Float, col: IntArray) {
        val h = between(4.5f, 12.5f)
        val back = if (rnd() < 0.3f) between(0.1f, 0.45f) else 0f
        val brick = rnd() < 0.55f
        var wall = vary(nightly(mixc(col[2], col[3], rnd()), between(0.42f, 0.62f)), 0.25f)
        if (brick) wall = mixc(wall, rgba(0.42f, 0.22f, 0.16f), 0.35f)
        val xin = side * (WAY + 1.8f + back); val xout = side * (WAY + 7f)
        m.tex(if (brick) Tex.BRICK else Tex.PLASTER)
        box(xin, 0f, at - len, xout, h, at, wall)
        val ws = walls[kind][if (side > 0) 1 else 0]
        if (ws.size < 6) ws += Wall(at, at - len, xin, h)
        val fx = xin - side * 0.01f
        m.tex(Tex.STONE)
        box(xin - side * 0.06f, 0.15f, at - len, xin, 0.75f, at, shade(wall, 0.7f))
        val cx = xin - side * 0.28f
        box(cx, h - 0.35f, at - len, xin, h, at, shade(wall, 1.2f))
        if (christmas()) { m.tex(Tex.PLAIN); box(cx, h, at - len, xin, h + 0.08f, at, rgba(0.9f, 0.92f, 1f)) }
        val floorH = between(2.6f, 3.1f)
        val bands = rnd() < 0.4f
        val style = (rnd() * 3).toInt()
        val ww = between(0.6f, 0.95f); val wh = between(0.9f, 1.4f); val gap = between(1.3f, 1.9f)
        var y = floorH * 0.45f + 0.5f
        while (y + wh < h - 0.6f) {
            if (bands && y > 1.5f) { m.tex(Tex.STONE); box(xin - side * 0.08f, y - 0.5f, at - len, xin, y - 0.38f, at, shade(wall, 1.1f)) }
            var z = at - between(0.4f, 0.8f)
            while (z - ww > at - len + 0.3f) { window(kind, fx, side, z, y, ww, wh, wall, col, style); z -= gap }
            y += floorH
        }
        if (rnd() < 0.65f) {
            val z = at - between(0.6f, len - 1.4f)
            m.tex(Tex.DOOR)
            wallQuad(fx - side * 0.01f, z, z - 1f, 0.15f, 2.3f, vary(nightly(col[5], 0.5f), 0.4f), true)
            m.tex(Tex.STONE)
            box(xin - side * 0.35f, 0.15f, z - 1.15f, xin, 0.3f, z + 0.15f, shade(wall, 0.9f))
            if (rnd() < 0.4f) {
                m.tex(Tex.PLAIN); m.glow(true)
                val lx = xin - side * 0.12f
                box(lx, 2.5f, z - 0.62f, xin, 2.72f, z - 0.38f, lampColour)
                m.glow(false)
                addGlow(kind, lx, 2.6f, z - 0.5f, 0.9f, lampColour, 0)
            }
            if (festive == Plan.FEST_SHOGATSU) {
                kadomatsu(xin - side * 0.35f, z + 0.35f)
                kadomatsu(xin - side * 0.35f, z - 1.35f)
                m.tex(Tex.PLAIN)
                box(xin - side * 0.1f, 2.35f, z - 1.1f, xin, 2.45f, z + 0.1f, rgba(0.75f, 0.65f, 0.4f))
                for (k in 0..2) wallQuad(fx - side * 0.12f, z - 0.2f - k * 0.3f, z - 0.32f - k * 0.3f, 2.05f, 2.35f, rgba(0.95f, 0.95f, 0.92f), false)
            }
            if (festive == Plan.FEST_EID) lantern(kind, xin - side * 0.5f, 2.4f, z + 0.3f, rgba(1f, 0.8f, 0.35f))
            if (rnd() < 0.3f) {
                // A sign over it, buzzing in its colour.
                val nc = NEON[(rnd() * 4).toInt() % 4]
                val sz = z - 0.5f; val sw = between(0.5f, 0.9f); val sy = between(2.9f, 3.4f); val sx = xin - side * 0.08f
                m.tex(Tex.METAL)
                box(sx, sy - 0.05f, sz - sw - 0.05f, xin, sy + 0.45f, sz + sw + 0.05f, grey(0.08f))
                m.tex(Tex.PLAIN); m.glow(true)
                val gx = sx - side * 0.012f
                wallQuad(gx, sz + sw - 0.08f, sz - sw + 0.08f, sy + 0.08f, sy + 0.14f, nc, false)
                wallQuad(gx, sz + sw - 0.08f, sz - sw + 0.08f, sy + 0.27f, sy + 0.33f, nc, false)
                wallQuad(gx, sz + sw - 0.08f, sz + sw - 0.14f, sy + 0.08f, sy + 0.33f, nc, false)
                m.glow(false)
                addGlow(kind, gx - side * 0.1f, sy + 0.2f, sz, 1.6f, alpha(nc, 0.6f), 3)
            }
        }
        if (rnd() < 0.5f) {
            m.tex(Tex.METAL)
            val pz = at - 0.08f
            box(xin - side * 0.12f, 0f, pz - 0.1f, xin - side * 0.02f, h - 0.3f, pz, grey(0.2f))
        }
        if (rnd() < 0.35f) {
            m.tex(Tex.PLAIN)
            val paint = nightly(vary(col[5], 0.6f), 0.9f)
            val z = at - between(0.3f, len - 1.5f)
            for (k in 0..2) {
                val y0 = between(0.9f, 1.6f); val zz = z - k * 0.35f
                wallQuad(fx - side * 0.012f, zz, zz - between(0.2f, 0.6f), y0, y0 + between(0.08f, 0.25f), paint, false)
            }
        }
        if (christmas() || festive == Plan.FEST_DIWALI || festive == Plan.FEST_EID) {
            var n = 0
            var z = at - 0.25f
            while (z > at - len) {
                val c = if (festive == Plan.FEST_DIWALI) rgba(1f, 0.6f, 0.15f) else if (festive == Plan.FEST_EID) rgba(1f, 0.92f, 0.65f) else XMAS[n % 4]
                addGlow(kind, xin - side * 0.32f, h - 0.45f - 0.08f * sin(n * 1.3f), z, 0.45f, c, 1)
                z -= 0.5f; n++
            }
        }
    }

    private fun lampPost(kind: Int, s: Float, z: Float) {
        val x = s * (WAY + 0.45f)
        val metal = vary(grey(0.2f), 0.3f)
        val hgt = between(4f, 4.5f); val arm = between(0.9f, 1.3f)
        m.tex(Tex.METAL)
        box(x - 0.12f, 0.15f, z - 0.12f, x + 0.12f, 0.6f, z + 0.12f, metal)
        box(x - 0.06f, 0.15f, z - 0.06f, x + 0.06f, hgt, z + 0.06f, metal)
        box(x, hgt - 0.1f, z - 0.05f, x - s * arm, hgt, z + 0.05f, metal)
        box(x - s * arm - 0.22f, hgt - 0.28f, z - 0.16f, x - s * arm + 0.22f, hgt - 0.08f, z + 0.16f, shade(metal, 1.3f))
        val dead = rnd() < 0.15f
        m.tex(Tex.PLAIN); m.glow(!dead)
        box(x - s * arm - 0.16f, hgt - 0.34f, z - 0.11f, x - s * arm + 0.16f, hgt - 0.28f, z + 0.11f, if (dead) grey(0.15f) else lampColour)
        m.glow(false)
        if (lamps[kind].size < 4) lamps[kind] += Spot(x - s * arm, hgt - 0.4f, z, dead, rnd() < 0.25f)
        if (festive == Plan.FEST_LUNAR) lantern(kind, x - s * arm * 0.5f, hgt - 0.75f, z, rgba(1f, 0.15f, 0.1f))
    }

    private fun wreck(x: Float, z: Float, col: IntArray) {
        val body = vary(nightly(col[5], 0.5f), 0.4f)
        val len = between(3.6f, 4.4f); val w = 0.85f
        m.tex(Tex.METAL)
        box(x - w, 0.3f, z - len, x + w, 0.95f, z, body)
        box(x - w + 0.1f, 0.95f, z - len * 0.72f, x + w - 0.1f, 1.5f, z - len * 0.22f, shade(body, 0.85f))
        m.tex(Tex.PLAIN)
        val glass = grey(0.06f)
        wallQuad(x + w - 0.09f, z - len * 0.25f, z - len * 0.7f, 1f, 1.45f, glass, false)
        wallQuad(x - w + 0.09f, z - len * 0.25f, z - len * 0.7f, 1f, 1.45f, glass, false)
        quadXY(x - w + 0.15f, 1f, x + w - 0.15f, 1.45f, z - len * 0.22f + 0.01f, glass)
        val tyre = grey(0.05f)
        for (k in 0..3) {
            val wx = if (k % 2 == 1) x + w - 0.15f else x - w - 0.05f; val wz = if (k < 2) z - 0.6f else z - len + 0.9f
            if (k == 3 && rnd() < 0.5f) continue
            box(wx, 0f, wz - 0.32f, wx + 0.2f, 0.62f, wz + 0.32f, tyre)
        }
        box(x - w + 0.1f, 0.6f, z - 0.02f, x - w + 0.4f, 0.75f, z + 0.01f, grey(0.5f))
        box(x + w - 0.4f, 0.6f, z - 0.02f, x + w - 0.1f, 0.75f, z + 0.01f, grey(0.5f))
    }

    private fun street(kind: Int, col: IntArray) {
        var asphalt = vary(mixc(grey(0.2f), nightly(col[4], 0.5f), 0.3f), 0.15f)
        var pave = vary(mixc(grey(0.34f), nightly(col[4], 0.8f), 0.3f), 0.15f)
        if (christmas()) { asphalt = mixc(asphalt, rgba(0.75f, 0.78f, 0.85f), 0.25f); pave = mixc(pave, rgba(0.9f, 0.92f, 1f), 0.55f) }
        m = G.Mesh()
        m.bend = bendOf(kind)
        val z0 = 0f; val z1 = -SEG
        m.tex(Tex.ASPHALT)
        groundQuad(-WAY - 0.1f, z0, WAY + 0.1f, z1, 0f, asphalt)
        val patches = (rnd() * 3).toInt()
        for (k in 0 until patches) {
            val x = between(-WAY + 0.5f, WAY - 1.5f); val z = between(-0.5f, -4.5f)
            groundQuad(x, z, x + between(0.6f, 1.6f), z - between(0.5f, 1.4f), 0.004f, shade(asphalt, between(0.7f, 1.2f)))
        }
        if (rnd() < 0.3f) {
            m.tex(Tex.METAL)
            val x = between(-1.5f, 1.5f); val z = between(-1f, -4f)
            groundQuad(x - 0.4f, z + 0.4f, x + 0.4f, z - 0.4f, 0.006f, grey(0.22f))
            if (rnd() < 0.6f) { steamOn[kind] = true; steamX[kind] = x; steamZ[kind] = z }
        }
        if (rain > 0.2f || rnd() < 0.35f) {
            m.tex(Tex.PLAIN)
            val n = 1 + (rnd() * 2).toInt()
            for (k in 0 until n) {
                val x = between(-WAY + 0.3f, WAY - 1.6f); val z = between(-0.4f, -4.6f); val w = between(0.5f, 1.4f); val l = between(0.4f, 1f)
                groundQuad(x, z, x + w, z - l, 0.008f, mixc(skyLow, grey(0.05f), 0.5f))
            }
        }
        m.tex(Tex.PLAIN)
        for (k in 0..1) {
            if (rnd() < 0.2f) continue
            val a = -k * 3f - 0.3f; val b = a - 1.4f
            groundQuad(-0.07f, a, 0.07f, b, 0.01f, vary(grey(0.48f), 0.3f))
        }
        for (s in intArrayOf(-1, 1)) {
            m.tex(Tex.STONE)
            box(s * WAY, 0f, z1, s * (WAY + 0.2f), 0.17f, z0, vary(grey(0.4f), 0.15f))
            m.tex(Tex.PAVE)
            box(s * (WAY + 0.2f), 0f, z1, s * (WAY + 1.9f), 0.15f, z0, pave)
            if (festive == Plan.FEST_DIWALI) { var z = -0.5f; while (z > z1) { diya(kind, s * (WAY + 0.32f), 0.17f, z); z -= 1f } }
        }
        walls[kind][0].clear(); walls[kind][1].clear()
        for (side in intArrayOf(-1, 1)) {
            var at = z0
            while (at > z1 + 0.5f) {
                var len = if (rnd() < 0.5f) SEG else if (rnd() < 0.5f) SEG / 2 else SEG / 3
                if (at - len < z1) len = at - z1
                if (rnd() < 0.12f && len < SEG && buildKind < PLAIN_KINDS) {
                    m.tex(Tex.BRICK)
                    box(side * (WAY + 9), 0f, at - len, side * (WAY + 10), 9f, at, nightly(col[2], 0.25f))
                    m.tex(Tex.ASPHALT)
                    groundQuad(side * (WAY + 1.9f), at, side * (WAY + 9), at - len, 0.02f, shade(asphalt, 0.6f))
                    at -= len
                    continue
                }
                house(kind, side, at, len, col)
                at -= len
            }
        }
        lamps[kind].clear()
        if (kind % 2 == 0 || kind == CURVE_R) lampPost(kind, if ((kind / 2) % 2 == 1) 1f else -1f, -SEG / 2 + between(-0.8f, 0.8f))
        if (festive == Plan.FEST_LUNAR && kind % 2 == 1) {
            val z = -SEG / 2
            m.tex(Tex.PLAIN)
            box(-WAY - 1.8f, 5.6f, z - 0.01f, WAY + 1.8f, 5.62f, z + 0.01f, grey(0.08f))
            for (k in 0..3) lantern(kind, -WAY + 0.6f + k * (2 * WAY - 1.2f) / 3, 5.1f - 0.15f * sin(k * 1.1f), z, rgba(1f, 0.15f, 0.1f))
        }
        if (rnd() < 0.3f) wreck((if (rnd() < 0.5f) -1 else 1) * (WAY - 1f), -0.8f - rnd() * 1.2f, col)
        val things = 1 + (rnd() * 4).toInt()
        for (i in 0 until things) {
            val s = if (rnd() < 0.5f) -1f else 1f; val x = s * (WAY + 0.4f + rnd() * 1.1f); val z = -rnd() * SEG
            val what = rnd()
            if (what < 0.25f) {
                m.tex(Tex.METAL)
                val c = if (rnd() < 0.5f) vary(nightly(col[5], 0.55f), 0.3f) else rgba(0.3f, 0.2f, 0.12f)
                box(x - 0.28f, 0.15f, z - 0.28f, x + 0.28f, 1.05f, z + 0.28f, c)
                box(x - 0.3f, 0.45f, z - 0.3f, x + 0.3f, 0.5f, z + 0.3f, shade(c, 0.7f))
                box(x - 0.3f, 0.75f, z - 0.3f, x + 0.3f, 0.8f, z + 0.3f, shade(c, 0.7f))
            } else if (what < 0.45f) {
                m.tex(Tex.WOOD)
                val sz = between(0.35f, 0.55f)
                val c = vary(rgba(0.36f, 0.26f, 0.15f), 0.3f)
                box(x - sz, 0.15f, z - sz, x + sz, 0.15f + sz * 1.6f, z + sz, c)
                if (rnd() < 0.5f) box(x - sz * 0.7f, 0.15f + sz * 1.6f, z - sz * 0.7f, x + sz * 0.6f, 0.15f + sz * 2.6f, z + sz * 0.6f, shade(c, 1.1f))
            } else if (what < 0.65f) {
                m.tex(Tex.METAL)
                val c = vary(rgba(0.2f, 0.28f, 0.22f), 0.3f)
                box(x - 0.35f, 0.15f, z - 0.3f, x + 0.35f, 1.05f, z + 0.3f, c)
                box(x - 0.38f, 1.05f, z - 0.33f, x + 0.38f, 1.12f, z + 0.33f, shade(c, 1.2f))
            } else if (what < 0.82f) {
                m.tex(Tex.CLOTH)
                for (k in 0..2) {
                    val bx = x + between(-0.4f, 0.4f); val bz = z + between(-0.4f, 0.4f); val bs = between(0.18f, 0.3f)
                    box(bx - bs, 0.15f, bz - bs, bx + bs, 0.15f + bs * 1.3f, bz + bs, vary(grey(0.08f), 0.5f))
                }
            } else {
                m.tex(Tex.PLAIN)
                for (k in 0..1) box(x - 0.32f, 0.15f + k * 0.2f, z - 0.32f, x + 0.32f, 0.33f + k * 0.2f, z + 0.32f, grey(0.05f))
            }
        }
        pieces[kind] = m.end()
    }

    // ---------- A crossing: a side street both ways ----------

    private val NEON = intArrayOf(rgb8(255, 60, 120), rgb8(60, 220, 255), rgb8(255, 120, 40), rgb8(140, 255, 90))

    private fun sideWindows(x0: Float, x1: Float, z: Float, facing: Int, h: Float, col: IntArray) {
        val lit = mixc(col[6], rgba(1f, 0.8f, 0.45f), 0.5f)
        var y = 1.6f
        while (y + 1.2f < h - 0.5f) {
            var x = x0 + 1f
            while (x + 0.8f < x1 - 0.6f) {
                val r = rnd(); val zz = z + facing * 0.02f
                if (r < 0.22f) { m.tex(Tex.WINDOW); m.glow(true); quadXY(x, y, x + 0.8f, y + 1.2f, zz, vary(lit, 0.25f)); m.glow(false) }
                else if (r < 0.6f) { m.tex(Tex.WINDOW); quadXY(x, y, x + 0.8f, y + 1.2f, zz, grey(0.12f)) }
                x += 1.7f
            }
            y += 2.8f
        }
    }

    private fun crossing(kind: Int, col: IntArray) {
        var asphalt = vary(mixc(grey(0.2f), nightly(col[4], 0.5f), 0.3f), 0.15f)
        var pave = vary(mixc(grey(0.34f), nightly(col[4], 0.8f), 0.3f), 0.15f)
        if (christmas()) { asphalt = mixc(asphalt, rgba(0.75f, 0.78f, 0.85f), 0.25f); pave = mixc(pave, rgba(0.9f, 0.92f, 1f), 0.55f) }
        m = G.Mesh()
        val z0 = 0f; val z1 = -SEG; val a = -0.6f; val b = -SEG + 0.6f
        walls[kind][0].clear(); walls[kind][1].clear()
        lamps[kind].clear()
        m.tex(Tex.ASPHALT)
        groundQuad(-WAY - 0.1f, z0, WAY + 0.1f, z1, 0f, asphalt)
        for (s in intArrayOf(-1, 1)) {
            m.tex(Tex.ASPHALT)
            groundQuad(min(s * WAY, s * (WAY + SIDE)), a, max(s * WAY, s * (WAY + SIDE)), b, 0.002f, shade(asphalt, 0.9f))
            m.tex(Tex.STONE)
            box(s * WAY, 0f, a, s * (WAY + 0.2f), 0.17f, z0, vary(grey(0.4f), 0.15f))
            box(s * WAY, 0f, z1, s * (WAY + 0.2f), 0.17f, b, vary(grey(0.4f), 0.15f))
            m.tex(Tex.PAVE)
            box(s * (WAY + 0.2f), 0f, a, s * (WAY + SIDE), 0.15f, a + 1.7f, pave)
            box(s * (WAY + 0.2f), 0f, b - 1.7f, s * (WAY + SIDE), 0.15f, b, pave)
            for (c in 0..1) {
                val h = between(6f, 13f)
                var wall = vary(nightly(mixc(col[2], col[3], rnd()), between(0.42f, 0.62f)), 0.25f)
                val brick = rnd() < 0.5f
                if (brick) wall = mixc(wall, rgba(0.42f, 0.22f, 0.16f), 0.35f)
                val x0 = min(s * (WAY + 1.9f), s * (WAY + SIDE)); val x1 = max(s * (WAY + 1.9f), s * (WAY + SIDE))
                val zf = if (c == 0) a + 1.7f else b - 1.7f; val zb = if (c == 0) zf + 6 else zf - 6
                m.tex(if (brick) Tex.BRICK else Tex.PLASTER)
                box(x0, 0f, zf, x1, h, zb, wall)
                sideWindows(x0, x1, zf, if (c == 0) -1 else 1, h, col)
                m.tex(Tex.STONE)
                box(x0, h - 0.3f, zf, x1, h, zb, shade(wall, 1.2f))
            }
            m.tex(Tex.BRICK)
            val ex = s * (WAY + SIDE)
            box(ex, 0f, b - 2, ex + s, 11f, a + 2, nightly(col[2], 0.3f))
        }
        lampPost(kind, if (rnd() < 0.5f) 1f else -1f, -0.3f)
        run {
            val nc = NEON[(rnd() * 3).toInt() % 3]
            val s = if (rnd() < 0.5f) 1f else -1f; val cx = s * (WAY + 4.5f); val y = 3.4f; val zz = b - 1.7f + 0.03f
            m.tex(Tex.METAL)
            box(cx - 1.3f, y - 0.1f, zz - 0.06f, cx + 1.3f, y + 0.75f, zz, grey(0.07f))
            m.tex(Tex.PLAIN); m.glow(true)
            quadXY(cx - 1.15f, y + 0.05f, cx + 1.15f, y + 0.13f, zz + 0.01f, nc)
            quadXY(cx - 1.15f, y + 0.52f, cx + 1.15f, y + 0.6f, zz + 0.01f, nc)
            for (k in 0..4) quadXY(cx - 1f + k * 0.48f, y + 0.13f, cx - 0.93f + k * 0.48f, y + 0.52f, zz + 0.01f, nc)
            m.glow(false)
            addGlow(kind, cx, y + 0.33f, zz + 0.3f, 3.2f, alpha(nc, 0.55f), 3)
        }
        pieces[kind] = m.end()
    }

    // ---------- The crypt ----------

    private fun skull(x: Float, y: Float, z: Float, s: Float, bone: Int, side: Int) {
        m.tex(Tex.STONE)
        box(x - s, y, z - s, x + s, y + s * 1.6f, z + s, bone)
        box(x - s * 0.7f, y - s * 0.5f, z - s * 0.7f, x + s * 0.7f, y, z + s * 0.7f, shade(bone, 0.85f))
        m.tex(Tex.PLAIN)
        val fx = x - side * (s + 0.005f)
        wallQuad(fx, z + s * 0.6f, z + s * 0.1f, y + s * 0.5f, y + s, grey(0.02f), false)
        wallQuad(fx, z - s * 0.1f, z - s * 0.6f, y + s * 0.5f, y + s, grey(0.02f), false)
    }

    private fun crypt(kind: Int, col: IntArray) {
        val stone = vary(mixc(grey(0.46f), nightly(col[3], 0.85f), 0.3f), 0.2f)
        val bone = rgba(0.66f, 0.62f, 0.52f)
        m = G.Mesh()
        m.bend = bendOf(kind)
        val z0 = 0f; val z1 = -SEG
        m.tex(Tex.FLAGS)
        for (i in 0..3) for (j in 0..2) {
            val x0 = -WAY - 0.1f + j * (2 * WAY + 0.2f) / 3; val x1 = x0 + (2 * WAY + 0.2f) / 3; val a = z0 - i * 1.5f; val b = a - 1.5f
            groundQuad(x0, a, x1, b, rnd() * 0.025f, vary(shade(stone, 0.62f), 0.25f))
        }
        if (rnd() < 0.6f) {
            m.tex(Tex.STONE)
            val s = if (rnd() < 0.5f) -1f else 1f; val x = s * (WAY - 0.5f); val z = between(-1f, -5f)
            for (k in 0..4) {
                val bx = x + between(-0.5f, 0.5f); val bz = z + between(-0.5f, 0.5f); val bs = between(0.06f, 0.18f)
                box(bx - bs, 0f, bz - bs, bx + bs, bs * 1.4f, bz + bs, vary(stone, 0.3f))
            }
        }
        val top = between(4.4f, 4.9f)
        walls[kind][0].clear(); walls[kind][1].clear()
        for (s in intArrayOf(-1, 1)) {
            m.tex(Tex.STONE)
            val w0 = s * (WAY + 0.1f); val w1 = s * (WAY + 0.9f)
            box(w0, 0f, z1, w1, top, z0, shade(stone, 0.8f))
            walls[kind][if (s > 0) 1 else 0] += Wall(z0, z1, w0, top)
            box(w0, 0f, z1, s * (WAY - 0.05f), 0.35f, z0, shade(stone, 0.65f))
            val niches = (rnd() * 3).toInt()
            for (k in 0 until niches) {
                val z = -1.2f - k * 1.8f - rnd() * 0.4f; val y = between(1f, 1.5f)
                m.tex(Tex.PLAIN)
                wallQuad(w0 - s * 0.005f, z, z - 1.1f, y, y + 0.8f, grey(0.03f), false)
                m.tex(Tex.STONE)
                box(w0, y - 0.12f, z - 1.2f, w0 - s * 0.12f, y, z + 0.1f, shade(stone, 1.1f))
                box(w0, y + 0.8f, z - 1.2f, w0 - s * 0.08f, y + 0.92f, z + 0.1f, shade(stone, 1.05f))
                val sk = 1 + (rnd() * 3).toInt()
                for (q in 0 until sk) skull(w0 + s * 0.12f, y, z - 0.25f - q * 0.32f, 0.11f, vary(bone, 0.2f), s)
                if (festive == Plan.FEST_DIWALI) diya(kind, w0 - s * 0.06f, y, z - 0.95f)
            }
        }
        m.tex(Tex.STONE)
        m.quad(floatArrayOf(-WAY - 0.9f, top, z0), floatArrayOf(WAY + 0.9f, top, z0), floatArrayOf(WAY + 0.9f, top, z1), floatArrayOf(-WAY - 0.9f, top, z1), shade(stone, 0.3f))
        box(-WAY - 0.1f, top - 0.2f, -3.15f, WAY + 0.1f, top, -2.85f, shade(stone, 0.5f))
        val broken = if (rnd() < 0.15f) (if (rnd() < 0.5f) -1 else 1) else 0
        for (s in intArrayOf(-1, 1)) {
            val a = s * (WAY + 0.1f); val b = s * (WAY - 0.5f)
            val ph = if (s == broken) between(1.5f, 2.6f) else top
            m.tex(Tex.STONE)
            box(min(a, b) - 0.08f, 0f, -0.58f, max(a, b) + 0.08f, 0.4f, 0.08f, shade(stone, 0.9f))
            box(a, 0f, -0.5f, b, ph, 0f, vary(stone, 0.15f))
            if (s != broken) box(min(a, b) - 0.06f, top - 0.95f, -0.56f, max(a, b) + 0.06f, top - 0.8f, 0.06f, shade(stone, 1.15f))
            else for (k in 0..3) { val bx = b - s * between(0.2f, 1.2f); val bz = between(-1.5f, 0.3f); val bs = between(0.15f, 0.3f); box(bx - bs, 0f, bz - bs, bx + bs, bs * 1.5f, bz + bs, vary(stone, 0.2f)) }
        }
        m.tex(Tex.STONE)
        box(-WAY - 0.1f, top - 0.55f, -0.45f, WAY + 0.1f, top, -0.05f, shade(stone, 0.85f))
        box(-WAY + 0.5f, top - 0.9f, -0.4f, -WAY + 1f, top - 0.55f, -0.1f, shade(stone, 0.8f))
        box(WAY - 1f, top - 0.9f, -0.4f, WAY - 0.5f, top - 0.55f, -0.1f, shade(stone, 0.8f))
        box(-0.25f, top - 0.75f, -0.42f, 0.25f, top - 0.5f, -0.08f, shade(stone, 1.1f))
        if (christmas()) for (k in 0..12) {
            val x = -WAY + 0.3f + k * (2 * WAY - 0.6f) / 12
            addGlow(kind, x, top - 0.65f - 0.25f * sin(k * Math.PI.toFloat() / 12), -0.5f, 0.4f, XMAS[k % 4], 1)
        }
        if (festive == Plan.FEST_LUNAR || festive == Plan.FEST_EID) lantern(kind, between(-1.2f, 1.2f), top - 1.6f, -0.25f, if (festive == Plan.FEST_LUNAR) rgba(1f, 0.15f, 0.1f) else rgba(1f, 0.8f, 0.35f))
        if (festive == Plan.FEST_SHOGATSU && kind % 2 == 0) { kadomatsu(-WAY + 0.9f, -0.9f); kadomatsu(WAY - 0.9f, -0.9f) }
        lamps[kind].clear()
        for (s in intArrayOf(-1, 1)) {
            if (s == broken) continue
            val x = s * (WAY - 0.6f)
            m.tex(Tex.METAL)
            box(x - 0.04f, 1.75f, -0.62f, x + 0.04f, 1.95f, -0.5f, grey(0.15f))
            m.tex(Tex.WOOD)
            box(x - 0.06f, 1.9f, -0.64f, x + 0.06f, 2.42f, -0.52f, rgba(0.25f, 0.15f, 0.08f))
            lamps[kind] += Spot(x, 2.6f, -0.6f, false, true)
        }
        if (rnd() < 0.55f) {
            m.tex(Tex.METAL)
            val x = between(-WAY + 0.6f, WAY - 0.6f); val z = between(-1.2f, -4.8f); val len = between(0.8f, 2.2f)
            var y = top
            while (y > top - len) {
                val turn = ((top - y) / 0.16f).toInt() % 2
                if (turn == 1) box(x - 0.015f, y - 0.16f, z - 0.05f, x + 0.015f, y, z + 0.05f, grey(0.22f))
                else box(x - 0.05f, y - 0.16f, z - 0.015f, x + 0.05f, y, z + 0.015f, grey(0.22f))
                y -= 0.16f
            }
            if (rnd() < 0.4f) box(x - 0.09f, top - len - 0.12f, z - 0.03f, x + 0.09f, top - len, z + 0.03f, grey(0.18f))
        }
        for (s in intArrayOf(-1, 1)) {
            if (rnd() < 0.5f) continue
            m.tex(Tex.WEB)
            val wx = s * (WAY + 0.08f); val z = between(-0.7f, -5f); val sz = between(0.7f, 1.3f)
            m.quad(floatArrayOf(wx, top - sz, z), floatArrayOf(wx - s * sz, top, z), floatArrayOf(wx - s * sz * 0.2f, top, z - sz), floatArrayOf(wx, top - sz * 0.3f, z - sz), rgba(0.85f, 0.85f, 0.8f, 0.55f))
        }
        if (rnd() < 0.65f) {
            val s = if (rnd() < 0.5f) -1f else 1f; val x = s * (WAY - 0.6f); val z = -1.8f - rnd() * 2
            if (rnd() < 0.6f) {
                val wood = vary(rgba(0.24f, 0.14f, 0.08f), 0.3f)
                m.tex(Tex.WOOD)
                box(x - 0.42f, 0f, z - 1.9f, x + 0.42f, 0.55f, z, wood)
                val off = if (rnd() < 0.4f) between(0.1f, 0.35f) else 0f
                box(x - 0.45f - s * off, 0.55f, z - 1.95f + off, x + 0.45f - s * off, 0.66f, z + 0.05f + off * 0.3f, shade(wood, 1.3f))
                if (off > 0) { m.tex(Tex.PLAIN); groundQuad(x - 0.38f, z - 0.05f, x + 0.38f, z - 0.4f, 0.552f, grey(0.02f)) }
            } else {
                m.tex(Tex.STONE)
                box(x - 0.5f, 0f, z - 2.1f, x + 0.5f, 0.8f, z, shade(stone, 1.1f))
                box(x - 0.55f, 0.8f, z - 2.15f, x + 0.55f, 0.92f, z + 0.05f, shade(stone, 1.25f))
            }
            if (rnd() < 0.5f) {
                val c = 1 + (rnd() * 3).toInt()
                for (k in 0 until c) {
                    val cx = x + between(-0.25f, 0.25f); val cz = z - between(0.2f, 1.7f); val ch = between(0.08f, 0.22f); val base = 0.66f
                    m.tex(Tex.PLAIN)
                    box(cx - 0.025f, base, cz - 0.025f, cx + 0.025f, base + ch, cz + 0.025f, rgba(0.85f, 0.82f, 0.7f))
                    addGlow(kind, cx, base + ch + 0.05f, cz, 0.28f, rgba(1f, 0.75f, 0.35f), 2)
                }
            }
        }
        if (rnd() < 0.55f) {
            val s = if (rnd() < 0.5f) -1 else 1; val x = s * (WAY - 0.45f); val z = -rnd() * SEG
            m.tex(Tex.STONE)
            for (i in 0..7) {
                val bx = x + (rnd() - 0.5f) * 0.7f; val bz = z + (rnd() - 0.5f) * 0.7f; val by = (i / 4) * 0.08f
                if (rnd() < 0.5f) box(bx - 0.18f, by, bz - 0.03f, bx + 0.18f, by + 0.05f, bz + 0.03f, vary(bone, 0.3f))
                else box(bx - 0.03f, by, bz - 0.18f, bx + 0.03f, by + 0.05f, bz + 0.18f, vary(bone, 0.3f))
            }
            if (rnd() < 0.6f) skull(x, 0.02f, z, 0.1f, bone, s)
        }
        if (rnd() < 0.3f) {
            m.tex(Tex.STONE)
            val s = if (rnd() < 0.5f) -1f else 1f; val x = s * (WAY - 0.35f); val z = between(-1f, -5f)
            box(x - 0.16f, 0f, z - 0.16f, x + 0.16f, 0.1f, z + 0.16f, shade(stone, 1.2f))
            box(x - 0.22f, 0.1f, z - 0.22f, x + 0.22f, 0.5f, z + 0.22f, vary(rgba(0.4f, 0.32f, 0.22f), 0.2f))
            box(x - 0.14f, 0.5f, z - 0.14f, x + 0.14f, 0.62f, z + 0.14f, vary(rgba(0.4f, 0.32f, 0.22f), 0.2f))
        }
        pieces[kind] = m.end()
    }

    private val DEF = intArrayOf(rgb8(30, 40, 70), rgb8(70, 70, 100), rgb8(70, 80, 110), rgb8(90, 90, 110), rgb8(80, 85, 90), rgb8(200, 60, 50), rgb8(255, 220, 160))

    // ---------- The way: straight, bent, crossing ----------

    private fun wayAt(z: Float, out: FloatArray) {
        val s = -z
        val i = floor(s / SEG).toInt().coerceIn(0, PATHN - 1)
        val u = s - i * SEG
        val k = if (u in 0f..SEG) bendOf(pathKind[i]) else 0f
        var a = 0f; val lx: Float; val lz: Float
        if (k != 0f) { a = k * u; lx = (cos(a) - 1) / k; lz = -sin(a) / k } else { lx = 0f; lz = -u }
        val c = cos(pathH[i]); val sn = sin(pathH[i])
        out[0] = pathX[i] + c * lx + sn * lz
        out[1] = pathZ[i] - sn * lx + c * lz
        out[2] = pathH[i] + a
    }

    /** The way of a level: straight a while, then a quarter turn (left or right, never turning back)
     *  or a crossing; the same each time for the same song. */
    private fun makeWay(p: Plan?) {
        val seed = if (p != null) (p.length * 13 + p.world * 7 + 3).toInt() else 5
        var q = 0; var straight = 0; var turning = 0; var dir = 0
        for (i in 0 until PATHN) {
            val k: Int
            if (turning > 0) {
                k = if (dir > 0) CURVE_L else CURVE_R
                if (--turning == 0) { q += dir; straight = 0 }
            } else if (i >= 6 && straight >= 5 && hashF(seed + i * 31) < 0.15f) {
                if (place != Plan.CRYPT && hashF(seed + i * 17 + 5) < 0.4f) { k = CROSSING; straight = 0 }
                else {
                    dir = if (q != 0) -q else if (hashF(seed + i * 7 + 9) < 0.5f) 1 else -1
                    turning = 3
                    k = if (dir > 0) CURVE_L else CURVE_R
                }
            } else {
                k = Integer.remainderUnsigned((i * -1640531535) ushr 13, PLAIN_KINDS)
                straight++
            }
            pathKind[i] = k
        }
        pathX[0] = 0f; pathZ[0] = 0f; pathH[0] = 0f
        for (i in 0 until PATHN) {
            val k = bendOf(pathKind[i])
            var a = 0f; val lx: Float; val lz: Float
            if (k != 0f) { a = k * SEG; lx = (cos(a) - 1) / k; lz = -sin(a) / k } else { lx = 0f; lz = -SEG }
            val c = cos(pathH[i]); val sn = sin(pathH[i])
            pathX[i + 1] = pathX[i] + c * lx + sn * lz
            pathZ[i + 1] = pathZ[i] - sn * lx + c * lz
            pathH[i + 1] = pathH[i] + a
        }
        G.bendFn = ::wayAt
    }

    private fun isBroken(piece: Int, what: Int, idx: Int): Boolean {
        for (b in 0 until BROKEN) if (brokePiece[b] == piece && piece > 0 && brokeWhat[b] == what && brokeIdx[b] == idx) return true
        return false
    }

    /** Made for a level (null: a dark street of no song in particular). From the GL thread. */
    fun build(p: Plan?) {
        for (k in 0 until KINDS) { G.freeList(pieces[k]); pieces[k] = null; glows[k].clear(); lamps[k].clear() }
        val col = p?.col ?: DEF
        place = p?.place ?: Plan.STREET
        rain = p?.rain ?: 0f
        night = p?.night ?: 1f
        festive = p?.festive ?: 0
        kings = p?.kings ?: false
        show = p?.show ?: false
        rs = if (p != null) (p.length * 7 + p.world * 131 + 1).toInt() else 1
        if (place == Plan.CRYPT) {
            skyTop = rgba(0.02f, 0.02f, 0.03f); skyLow = skyTop
            fogColour = shade(mixc(col[5], rgba(0.12f, 0.06f, 0.03f), 0.8f), 0.22f)
            fogFrom = 3f; fogTo = 28f
            lampColour = rgba(1f, 0.62f, 0.25f)
            lightColour = rgba(0.95f, 0.7f, 0.45f)
            ambientColour = rgba(0.22f, 0.18f, 0.18f)
        } else {
            skyTop = nightly(col[0], 0.22f + 0.2f * (1 - night))
            skyLow = nightly(col[1], 0.32f + 0.25f * (1 - night))
            fogColour = mixc(skyLow, rgba(0.08f, 0.09f, 0.12f), 0.4f)
            fogFrom = 6f; fogTo = 40f
            lampColour = mixc(col[6], rgba(1f, 0.85f, 0.55f), 0.6f)
            lightColour = rgba(0.8f, 0.78f, 0.75f)
            ambientColour = rgba(0.24f, 0.25f, 0.32f)
        }
        for (k in 0 until KINDS) {
            buildKind = k
            panes[k].clear()
            steamOn[k] = false
            // (Bent ones are made straight and bent as they go into lists.)
            if (k == CROSSING && place != Plan.CRYPT) crossing(k, col)
            else if (place == Plan.CRYPT) crypt(k, col) else street(k, col)
        }
        makeWay(p)
        brokeAt = 0
        brokePiece.fill(0)
        for (i in 0 until STARS) { starX[i] = rnd(); starY[i] = rnd() * rnd() * 0.55f; starB[i] = 0.3f + rnd() * 0.7f }
        G.clearColour(fogColour)
    }

    // ---------- The sky ----------

    private fun hashU(x0: Int): Int {
        var x = x0
        x = x xor (x ushr 16); x *= 0x7feb352d; x = x xor (x ushr 15); x *= -0x7b935975; x = x xor (x ushr 16)
        return x
    }
    fun hashF(x: Int) = (hashU(x) and 0xFFFFFF) / 16777216f

    private val HUE = arrayOf(floatArrayOf(1f, 0.35f, 0.3f), floatArrayOf(1f, 0.85f, 0.3f), floatArrayOf(0.4f, 0.8f, 1f), floatArrayOf(0.6f, 1f, 0.5f), floatArrayOf(1f, 0.5f, 0.95f), floatArrayOf(1f, 1f, 1f))

    private fun fireworks(t: Float) {
        val every = 0.5f; val life = 1.8f
        val last = (t / every).toInt()
        val W = G.W; val H = G.H
        G.blendAdd(true)
        for (n in last - 3..last) {
            val age = t - n * every
            if (n < 0 || age < 0 || age > life) continue
            val bx = W * (0.36f + 0.28f * hashF(n * 7 + 1)); val by = H * (0.05f + 0.17f * hashF(n * 7 + 2))
            val c = HUE[Integer.remainderUnsigned(hashU(n * 7 + 3), 6)]
            if (age < 0.4f) {
                val k = age / 0.4f; val y = H * 0.5f + (by - H * 0.5f) * (1 - (1 - k) * (1 - k))
                G.disc(bx, y, 2f, rgba(1f, 0.9f, 0.7f), rgba(1f, 0.9f, 0.7f, 0f))
                continue
            }
            val k = (age - 0.4f) / (life - 0.4f); val fade = 1 - k
            if (k < 0.15f) G.disc(bx, by, H * 0.12f * (1 - k / 0.15f), rgba(c[0], c[1], c[2], 0.45f), rgba(c[0], c[1], c[2], 0f))
            val reach = H * (0.07f + 0.04f * hashF(n * 7 + 4))
            G.dots(36) { i, p ->
                val a = i * 2 * Math.PI.toFloat() / 36 + hashF(n * 97 + i) * 0.2f; val sp = 0.75f + 0.25f * hashF(n * 31 + i)
                val d = reach * sp * (1 - (1 - k) * (1 - k) * (1 - k))
                p[0] = bx + cos(a) * d; p[1] = by + sin(a) * d + H * 0.08f * k * k; p[2] = 2f
                val tw = 0.6f + 0.4f * hashF(n * 13 + i + (t * 20).toInt())
                rgba(c[0], c[1], c[2], fade * tw)
            }
        }
        G.blendAdd(false)
    }

    fun sky(t: Float, flash: Float) {
        val W = G.W; val H = G.H
        val top = mixc(skyTop, rgba(0.8f, 0.85f, 1f), flash * 0.7f); val low = mixc(skyLow, rgba(0.8f, 0.85f, 1f), flash * 0.7f)
        G.rect(0f, 0f, W, H * 0.6f, top, low)
        G.rect(0f, H * 0.6f, W, H, low, fogColour)
        if (place != Plan.STREET) return
        if (night > 0.3f) G.dots(STARS) { i, p ->
            p[0] = ((starX[i] * W + heading * 400 + 4000 * W) % W); p[1] = starY[i] * H; p[2] = if (starB[i] > 0.85f) 1.5f else 1f
            rgba(0.9f, 0.92f, 1f, starB[i] * (0.7f + 0.3f * sin(t * (1.3f + i % 5) + i)) * night)
        }
        val mx = W * 0.8f + heading * 400; val my = H * 0.16f
        if (night > 0.3f) {
            G.disc(mx, my, 48f, rgba(0.9f, 0.9f, 0.8f, 0.16f), rgba(0.9f, 0.9f, 0.8f, 0f))
            G.disc(mx, my, 20f, rgba(0.95f, 0.95f, 0.88f, 0.95f), rgba(0.85f, 0.85f, 0.78f, 0.95f))
            if (festive == Plan.FEST_EID) {
                val sky = mixc(top, low, my / (H * 0.6f))
                G.disc(mx + 8, my - 4, 18f, sky, sky)
                G.disc(mx + 34, my - 14, 3f, rgba(1f, 0.97f, 0.85f), rgba(1f, 0.97f, 0.85f, 0.4f))
            } else {
                G.disc(mx - 6, my - 4, 4f, rgba(0.75f, 0.75f, 0.7f, 0.5f), rgba(0.75f, 0.75f, 0.7f, 0f))
                G.disc(mx + 7, my + 5, 3f, rgba(0.75f, 0.75f, 0.7f, 0.5f), rgba(0.75f, 0.75f, 0.7f, 0f))
            }
        }
        for (i in 0..5) {
            val w = W * (0.25f + 0.2f * hashF(i * 3 + 1)); val h = H * (0.07f + 0.05f * hashF(i * 3 + 2))
            val x = ((hashF(i * 3 + 3) * (W + w) + t * (4 + 3 * hashF(i * 3 + 4)) + heading * 400 + 40 * (W + w)) % (W + w)) - w
            val y = H * (0.04f + 0.4f * hashF(i * 3 + 5))
            G.softRect(x, y, x + w, y + h, mixc(low, rgba(0.05f, 0.05f, 0.08f), 0.5f + 0.2f * hashF(i)), Tex.FOG)
        }
        if (kings) {
            val sx = W * 0.56f; val sy = H * 0.09f; val tw = 0.85f + 0.15f * sin(t * 3)
            G.blendAdd(true)
            G.disc(sx, sy, 34f, rgba(1f, 0.95f, 0.75f, 0.35f), rgba(1f, 0.95f, 0.75f, 0f))
            for (k in 0..7) {
                val a = k * Math.PI.toFloat() / 4; val len = (if (k and 1 == 1) 14 else 34) * tw; val w = 1.4f; val dx = cos(a); val dy = sin(a)
                val c = rgba(1f, 1f, 0.92f); val tip = rgba(1f, 1f, 0.92f, 0f)
                G.tri(sx - dy * w, sy + dx * w, c, sx + dx * len, sy + dy * len, tip, sx + dy * w, sy - dx * w, c)
            }
            G.disc(sx, sy, 4f, WHITE, rgba(1f, 1f, 0.9f, 0.5f))
            G.blendAdd(false)
        }
        if (show) fireworks(t)
    }

    private val camW = FloatArray(4)

    fun camera(x: Float, y: Float, z: Float, yaw: Float, roll: Float, flash: Float) {
        wayAt(z, camW)
        val h = camW[2]
        camW[0] = x; camW[1] = y; camW[2] = z
        G.bendPoint(camW)
        G.cameraOnWay(x, y, z, h)
        heading = h
        G.begin3D(camW[0], camW[1], camW[2], yaw + h, roll, 62f, fogFrom, fogTo + flash * 20, mixc(fogColour, rgba(0.6f, 0.65f, 0.8f), flash * 0.5f))
    }

    private fun kindOf(i: Int) = if (i in 0 until PATHN) pathKind[i] else Integer.remainderUnsigned((i * -1640531535) ushr 13, PLAIN_KINDS)

    private fun flickerOf(s: Spot, i: Int, l: Int, t: Float): Float {
        if (s.dead || isBroken(i, 0, l)) return 0f
        if (place == Plan.CRYPT) return 0.78f + 0.22f * sin(t * 13 + i * 3.1f + l) * sin(t * 7.3f + l)
        if (s.flicker) return if ((i * 7 + (t * 9).toInt()) % 11 < 2) 0.25f else 0.9f + 0.1f * sin(t * 40 + i)
        return 1f
    }

    // ---------- Lights ----------

    private val bestD = FloatArray(6); private val bestI = IntArray(6); private val bestL = IntArray(6)

    fun lights(camX: Float, camZ: Float, t: Float, muzzle: Float) {
        val first = floor(-camZ / SEG).toInt() - 1
        var n = 0
        for (i in first..first + AHEAD) {
            if (i < 0) continue
            val k = kindOf(i)
            for ((l, s) in lamps[k].withIndex()) {
                if (s.dead) continue
                val z = s.z - i * SEG
                val d = abs(z - (camZ - 5))
                if (z > camZ + 4) continue
                var at = if (n < 6) n++ else -1
                if (at < 0) {
                    var worst = 0
                    for (j in 1 until 6) if (bestD[j] > bestD[worst]) worst = j
                    if (d >= bestD[worst]) continue
                    at = worst
                }
                bestD[at] = d; bestI[at] = i; bestL[at] = l
            }
        }
        for (j in 0 until 6) {
            if (j >= n) { G.lightOff(j + 1); continue }
            val s = lamps[kindOf(bestI[j])][bestL[j]]
            val fl = flickerOf(s, bestI[j], bestL[j], t)
            G.lightPoint(j + 1, s.x, s.y, s.z - bestI[j] * SEG, shade(lampColour, fl * 1.5f), if (place == Plan.CRYPT) 6.5f else 9f)
        }
        if (muzzle > 0.05f) G.lightPoint(7, camX, 1.5f, camZ - 1.2f, rgba(muzzle, muzzle * 0.85f, muzzle * 0.6f), 6f) else G.lightOff(7)
        G.lightAmbient(if (place == Plan.CRYPT) rgba(0.3f, 0.27f, 0.26f) else rgba(0.36f + 0.2f * (1 - night), 0.38f + 0.2f * (1 - night), 0.46f + 0.15f * (1 - night)))
    }

    // ---------- Drawing ----------

    private val at3 = FloatArray(3)

    fun draw(camZ: Float, t: Float) {
        val first = floor(-camZ / SEG).toInt() - 1
        for (i in first + AHEAD downTo first) {
            if (i < 0) continue
            pieces[kindOf(i)]?.let { G.drawList(it, 0f, 0f, -i * SEG) }
        }
        G.depthWrite(false)
        G.blendAdd(true)
        for (i in first + AHEAD downTo first) {
            if (i < 0) continue
            val k = kindOf(i)
            for ((l, s) in lamps[k].withIndex()) {
                val fl = flickerOf(s, i, l, t)
                if (fl <= 0) continue
                at3[0] = if (place == Plan.CRYPT) s.x * 0.6f else s.x; at3[1] = 0.03f; at3[2] = s.z - i * SEG
                G.decal(at3, 1, if (place == Plan.CRYPT) 3.2f else 5f, 0f, alpha(lampColour, 0.22f * fl), Tex.GLOW)
                // The wet road giving the lamp back, in a streak toward the eye.
                if (place == Plan.STREET) {
                    val wet = if (rain > 0.2f) 1f else 0.55f
                    for (j in 1..4) {
                        at3[0] = s.x * (1 - 0.1f * j); at3[1] = 0.035f; at3[2] = s.z - i * SEG + 0.9f * j
                        G.decal(at3, 1, 1.1f - 0.15f * j, 0f, alpha(lampColour, (0.2f - 0.04f * j) * fl * wet), Tex.GLOW)
                    }
                }
            }
        }
        G.blendAdd(false)
        G.depthWrite(true)
        // What was shot out: windows dark, lamps dead.
        for (b in 0 until BROKEN) {
            val piece = brokePiece[b]
            if (piece <= 0 || piece < first || piece > first + AHEAD) continue
            val k = kindOf(piece); val dz = -piece * SEG
            if (brokeWhat[b] == 1 && brokeIdx[b] < panes[k].size) {
                val pn = panes[k][brokeIdx[b]]
                val x = pn.x - pn.side * 0.012f
                pa[0] = x; pa[1] = pn.y0; pa[2] = pn.z0 + dz
                pb[0] = x; pb[1] = pn.y0; pb[2] = pn.z1 + dz
                pc[0] = x; pc[1] = pn.y1; pc[2] = pn.z1 + dz
                pd[0] = x; pd[1] = pn.y1; pd[2] = pn.z0 + dz
                G.quad3D(pa, pb, pc, pd, rgba(0.03f, 0.03f, 0.04f), Tex.PLAIN)
                val h = pn.y1 - pn.y0; val x2 = x - pn.side * 0.004f
                pa[0] = x2; pa[1] = pn.y0; pa[2] = pn.z0 + dz
                pb[0] = x2; pb[1] = pn.y0; pb[2] = pn.z1 + dz
                pc[0] = x2; pc[1] = pn.y0 + h * 0.22f; pc[2] = pn.z1 + dz + 0.1f
                pd[0] = x2; pd[1] = pn.y0 + h * 0.12f; pd[2] = pn.z0 + dz
                G.quad3D(pa, pb, pc, pd, rgba(0.55f, 0.6f, 0.65f, 0.55f), Tex.PLAIN)
            } else if (brokeWhat[b] == 0 && brokeIdx[b] < lamps[k].size && place == Plan.STREET) {
                val sp = lamps[k][brokeIdx[b]]
                Matrix.setIdentityM(mt, 0)
                Matrix.translateM(mt, 0, sp.x, sp.y + 0.09f, sp.z + dz)
                Matrix.scaleM(mt, 0, 0.36f, 0.1f, 0.26f)
                G.glowBox(mt, rgba(0.1f, 0.1f, 0.11f))
                G.boxesDone()
            }
        }
    }

    private val mt = FloatArray(16)

    fun glows(camZ: Float, t: Float) {
        val first = floor(-camZ / SEG).toInt() - 1
        G.depthWrite(false)
        G.blendAdd(true)
        for (i in first + AHEAD downTo first) {
            if (i < 0) continue
            val k = kindOf(i)
            val dz = -i * SEG
            for ((l, s) in lamps[k].withIndex()) {
                val fl = flickerOf(s, i, l, t)
                if (fl <= 0) continue
                G.billboard(s.x, s.y, s.z + dz, if (place == Plan.CRYPT) 2.4f else 2.6f, alpha(lampColour, 0.45f * fl))
                G.billboard(s.x, s.y, s.z + dz, if (place == Plan.CRYPT) 0.7f else 0.75f, alpha(mixc(lampColour, WHITE, 0.5f), 0.95f * fl))
                if (place == Plan.STREET) {
                    // Its cone of light down to the road (seen in the damp air), and dust drifting in it.
                    val x = s.x; val z = s.z + dz; val top = s.y - 0.05f; val r0 = 0.2f; val r1 = 1.7f
                    val cc = alpha(lampColour, 0.11f * fl * (0.8f + 0.6f * rain))
                    pa[0] = x - r1; pa[1] = 0.05f; pa[2] = z; pb[0] = x + r1; pb[1] = 0.05f; pb[2] = z
                    pc[0] = x + r0; pc[1] = top; pc[2] = z; pd[0] = x - r0; pd[1] = top; pd[2] = z
                    G.quad3D(pa, pb, pc, pd, cc, Tex.GLOW)
                    pa[0] = x; pa[2] = z + r1; pb[0] = x; pb[2] = z - r1
                    pc[0] = x; pc[2] = z - r0; pd[0] = x; pd[2] = z + r0
                    G.quad3D(pa, pb, pc, pd, cc, Tex.GLOW)
                    G.puffsBegin(Tex.GLOW)
                    for (mm in 0 until 10) {
                        val u = hashF(i * 131 + l * 17 + mm); val v = hashF(i * 71 + l * 5 + mm * 3)
                        val yy = 0.4f + ((v * 3.5f + t * 0.08f * (u - 0.3f) + 7) % 3.5f)
                        val spread = 0.3f + (top - yy) / top * 1.2f
                        G.puff(x + (u - 0.5f) * spread + sin(t * 0.4f + mm) * 0.1f, yy, z + (v - 0.5f) * spread, 0.035f, alpha(lampColour, 0.5f * fl * (0.6f + 0.4f * sin(t * 2 + mm))))
                    }
                    G.puffsEnd()
                }
                if (place == Plan.CRYPT) {
                    val h = 0.18f + 0.06f * sin(t * 17 + i + l)
                    G.billboard(s.x, s.y - 0.05f + h * 0.4f, s.z + dz, 0.22f + h, rgba(1f, 0.8f, 0.4f, 0.9f * fl), Tex.FOG)
                }
            }
            if (glows[k].isEmpty()) continue
            G.puffsBegin(Tex.GLOW)
            for ((g, w) in glows[k].withIndex()) {
                var b = 1f
                if (w.how == 1) b = 0.55f + 0.45f * sin(t * 2.3f + g * 1.7f + i)
                if (w.how == 2) b = 0.75f + 0.25f * sin(t * 15 + g * 2.1f) * sin(t * 6.7f + g)
                if (w.how == 3) b = if (((t * 11 + g * 7 + i * 3).toInt()) % 23 == 0) 0.15f else 0.85f + 0.15f * sin(t * 47 + g)
                G.puff(w.x, w.y, w.z + dz, w.size * (0.85f + 0.15f * b), alpha(w.c, 0.8f * b))
            }
            G.puffsEnd()
        }
        G.blendAdd(false)
        G.depthWrite(true)
    }

    private val pa = FloatArray(3); private val pb = FloatArray(3); private val pc = FloatArray(3); private val pd = FloatArray(3)

    fun air(camX: Float, camZ: Float, t: Float) {
        G.depthWrite(false)
        run {
            val c0 = floor(-camZ / 3f).toInt()
            val fc = mixc(fogColour, if (place == Plan.CRYPT) rgba(0.5f, 0.4f, 0.35f) else rgba(0.55f, 0.6f, 0.7f), 0.5f)
            for (c in c0 + 9 downTo c0 - 1) {
                if (hashF(c * 5 + 1) < 0.45f) continue
                val z = -c * 3f - hashF(c * 5 + 2) * 3
                val x = (hashF(c * 5 + 3) - 0.5f) * 2 * WAY + sin(t * 0.15f + c) * 0.8f
                at3[0] = x; at3[1] = 0.25f + hashF(c * 5 + 4) * 0.35f; at3[2] = z
                G.decal(at3, 1, 3.5f + hashF(c * 5 + 6) * 3, t * 0.05f + c, alpha(fc, 0.13f + 0.08f * hashF(c)), Tex.FOG)
            }
        }
        if (place == Plan.STREET) {
            // Steam rising from the manholes.
            val f0 = floor(-camZ / SEG).toInt() - 1
            for (i in f0 + AHEAD downTo f0) {
                if (i < 0) continue
                val k = kindOf(i)
                if (!steamOn[k]) continue
                G.puffsBegin(Tex.FOG)
                for (j in 0 until 7) {
                    val age = (t * 0.35f + j / 7f + hashF(i)) % 1f
                    val x = steamX[k] + sin(t * 0.7f + j * 1.3f) * 0.25f * age; val z = steamZ[k] - i * SEG + age * 0.4f
                    G.puff(x, 0.15f + age * 2.6f, z, 0.5f + age * 1.6f, alpha(mixc(fogColour, rgba(0.75f, 0.75f, 0.8f), 0.6f), 0.22f * (1 - age) * min(1f, age * 5)))
                }
                G.puffsEnd()
            }
            val c0 = floor(-camZ / 4f).toInt()
            for (c in c0 + 6 downTo c0) {
                if (hashF(c * 7 + 1) < 0.35f) continue
                val z = -c * 4f - hashF(c * 7 + 2) * 4
                val wind = t * (0.3f + 0.5f * hashF(c * 7 + 3)) + hashF(c * 7 + 4) * 20
                val x = (wind % (2 * WAY + 3f)) - WAY - 1.5f
                val lift = max(0f, sin(wind * 1.7f)) * 0.5f; val spin = wind * 2.5f; val tilt = sin(wind * 3) * 0.06f
                val s = 0.16f; val cs = cos(spin) * s; val sn = sin(spin) * s
                val y = 0.03f + lift
                pa[0] = x - cs; pa[1] = y - tilt; pa[2] = z - sn
                pb[0] = x + sn; pb[1] = y; pb[2] = z - cs
                pc[0] = x + cs; pc[1] = y + tilt; pc[2] = z + sn
                pd[0] = x - sn; pd[1] = y; pd[2] = z + cs
                G.quad3D(pa, pb, pc, pd, rgba(0.62f, 0.6f, 0.55f, 0.9f), Tex.PLAIN)
            }
            if (rain >= 0.2f) {
                val n = (40 + 140 * rain).toInt()
                G.streaks(n, { i, p ->
                    val h = i * -1640531535
                    val x = camX + ((h and 1023) / 1023f - 0.5f) * 12
                    val z = camZ - 1 - ((h ushr 10) and 1023) / 1023f * 16
                    val y = 6 - ((t * 9 + ((h ushr 20) and 255) / 255f * 6) % 6f)
                    p[0] = x; p[1] = y; p[2] = z; p[3] = x - 0.03f; p[4] = y - 0.5f; p[5] = z
                }, rgba(0.7f, 0.75f, 0.85f, 0.35f))
            }
            if (christmas()) {
                G.puffsBegin(Tex.GLOW)
                for (i in 0 until 170) {
                    val near = hashF(i * 5 + 1)
                    val x = camX + (hashF(i * 5 + 2) - 0.5f) * 14 + sin(t * (0.5f + near) + i) * 0.3f
                    val z = camZ - 0.8f - hashF(i * 5 + 3) * 18
                    val y = 7 - ((t * (0.6f + 0.6f * near) + hashF(i * 5 + 4) * 7) % 7f)
                    G.puff(x, y, z, 0.07f + 0.06f * near, rgba(1f, 1f, 1f, 0.85f))
                }
                G.puffsEnd()
            }
        } else {
            G.blendAdd(true)
            G.puffsBegin(Tex.GLOW)
            for (i in 0 until 70) {
                val x = camX + (hashF(i * 3 + 1) - 0.5f) * 6 + sin(t * 0.3f + i) * 0.3f
                val z = camZ - 0.8f - hashF(i * 3 + 2) * 9
                val y = 0.3f + ((hashF(i * 3 + 3) * 3.8f + t * 0.05f * (hashF(i) - 0.4f) + 3.8f) % 3.8f)
                G.puff(x, y, z, 0.03f + 0.03f * hashF(i * 3 + 4), rgba(1f, 0.8f, 0.55f, 0.4f + 0.3f * sin(t + i)))
            }
            G.puffsEnd()
            G.blendAdd(false)
        }
        G.depthWrite(true)
    }

    // ---------- What breaks when shot ----------

    class Target { var depth = 0f; var what = 0; var piece = 0; var idx = 0 }
    private val pr3 = FloatArray(3); private val pr4 = FloatArray(3)

    /** What can be broken under the sight at (sx, sy), nearer than [within]: a lamp or torch (what 0)
     *  or a lit window (1). */
    fun target(camZ: Float, sx: Float, sy: Float, within: Float, out: Target): Boolean {
        val first = floor(-camZ / SEG).toInt() - 1
        var best = within; var found = false
        for (i in first..first + AHEAD) {
            if (i < 1) continue
            val k = kindOf(i); val dz = -i * SEG
            for ((l, sp) in lamps[k].withIndex()) {
                if (sp.dead || isBroken(i, 0, l)) continue
                if (!G.project(sp.x, sp.y + 0.08f, sp.z + dz, pr3)) continue
                val r = 0.32f * G.pixelsAt(pr3[2]) + 5
                if ((pr3[0] - sx) * (pr3[0] - sx) + (pr3[1] - sy) * (pr3[1] - sy) < r * r && pr3[2] < best) { best = pr3[2]; out.what = 0; out.piece = i; out.idx = l; found = true }
            }
            for ((w, pn) in panes[k].withIndex()) {
                if (isBroken(i, 1, w)) continue
                if (!G.project(pn.x, pn.y0, pn.z0 + dz, pr3) || !G.project(pn.x, pn.y1, pn.z1 + dz, pr4)) continue
                val d = (pr3[2] + pr4[2]) / 2
                if (sx >= min(pr3[0], pr4[0]) - 2 && sx <= max(pr3[0], pr4[0]) + 2 && sy >= min(pr3[1], pr4[1]) - 2 && sy <= max(pr3[1], pr4[1]) + 2 && d < best) {
                    best = d; out.what = 1; out.piece = i; out.idx = w; found = true
                }
            }
        }
        if (found) out.depth = best
        return found
    }

    /** Breaks it; [at]: where it was. */
    fun breakIt(what: Int, piece: Int, idx: Int, at: FloatArray) {
        brokePiece[brokeAt] = piece; brokeWhat[brokeAt] = what; brokeIdx[brokeAt] = idx
        brokeAt = (brokeAt + 1) % BROKEN
        val k = kindOf(piece); val dz = -piece * SEG
        if (what == 0) { val sp = lamps[k][idx]; at[0] = sp.x; at[1] = sp.y + 0.08f; at[2] = sp.z + dz }
        else { val pn = panes[k][idx]; at[0] = pn.x; at[1] = (pn.y0 + pn.y1) / 2; at[2] = (pn.z0 + pn.z1) / 2 + dz }
    }

    // ---------- Where a stray shot strikes ----------

    /** Where a shot that hit nothing strikes: [at] filled, and the axis (0 a wall, 1 the ground or vault), or -1. */
    fun hit(o: FloatArray, d: FloatArray, at: FloatArray): Int {
        var best = 60f
        var axis = -1
        val ceilY = if (place == Plan.CRYPT) 4.4f else 1e9f
        if (d[1] < -1e-4f) {
            var tg = -o[1] / d[1]
            val x = o[0] + d[0] * tg
            if (place == Plan.STREET && abs(x) > WAY + 0.2f) tg = (0.15f - o[1]) / d[1]
            if (tg > 0 && tg < best) { best = tg; axis = 1 }
        } else if (d[1] > 1e-4f && ceilY < 100) {
            val tc = (ceilY - 0.02f - o[1]) / d[1]
            if (tc > 0 && tc < best) { best = tc; axis = 1 }
        }
        if (abs(d[0]) > 1e-4f) {
            val side = if (d[0] > 0) 1 else 0
            val x0 = (if (side == 1) 1 else -1) * (if (place == Plan.CRYPT) WAY + 0.1f else WAY + 1.8f)
            val tw = (x0 - o[0]) / d[0]
            if (tw > 0 && tw < best) {
                val z = o[2] + d[2] * tw
                val i = floor(-z / SEG).toInt()
                if (i >= 0) {
                    val k = kindOf(i)
                    val lz = z + i * SEG
                    for (wl in walls[k][side]) {
                        if (lz <= wl.z0 && lz >= wl.z1) {
                            val t2 = (wl.x - o[0]) / d[0]
                            val y2 = o[1] + d[1] * t2
                            if (t2 > 0 && t2 < best && y2 < wl.h && y2 > 0) { best = t2; axis = 0 }
                            break
                        }
                    }
                }
            }
        }
        if (axis < 0) return -1
        for (i in 0..2) at[i] = o[i] + d[i] * (best - 0.02f)
        return axis
    }
}
