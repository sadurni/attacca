package com.sadurni.attacca.emup

import android.opengl.GLES20
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.max
import kotlin.math.min

/**
 * Attacca World drawn on the phone, as Attacca TV draws it on a Wii: Attacca works the world out
 * (TvWorld in Attacca's core) and sends what the graphics need through its media session: each
 * piece of land and each figure's part once, then for each frame the camera, the light, the sky and
 * where each part is. They are kept here and drawn in 3D: the land in its own (already lit) colours,
 * the figures lit by the sun and the sky, all in the haze, the sky behind; a moment behind the
 * newest frame, between the two around it, so that it moves smoothly.
 *
 * The messages come on the main thread ([receive]); the graphics' side ([draw]) on the GL thread.
 */
class WorldView {

    private class MeshData(val id: Int, val land: Boolean, val verts: ByteBuffer, val count: Int, val index: ByteBuffer?, val indices: Int)
    private class GLMesh(val vbo: Int, val ibo: Int, val count: Int, val indices: Int, val land: Boolean)

    /** A frame: when it was made (the sender's ms), when it came, the camera and light (36), the land's pieces, the parts. */
    private class Frame(val t: Double, val came: Long, val f: FloatArray, val pieces: IntArray, val ids: IntArray, val alpha: FloatArray, val place: FloatArray)

    private val uploads = ConcurrentLinkedQueue<MeshData>()
    private val drops = ConcurrentLinkedQueue<Int>()
    @Volatile private var forget = false
    private val meshes = HashMap<Int, GLMesh>()
    private val frames = ArrayList<Frame>()
    private var clockGap = 0.0
    private var clockKnown = false

    @Volatile var rain = 0f; private set
    @Volatile var snow = 0f; private set
    @Volatile private var skyCame = 0L

    /** The sender's moment shown last (ms), for the game's shots. */
    @Volatile var shownAt = -1.0; private set

    /** A frame came lately. */
    val live: Boolean get() = synchronized(frames) { frames.isNotEmpty() && now() - frames.last().came < 2000 }

    private fun now() = System.currentTimeMillis()

    /** Everything forgotten (a new connection). */
    fun reset() {
        forget = true
        synchronized(frames) { frames.clear(); clockKnown = false }
    }

    // ---------- What comes ----------

    /** A message of the World: its [type] and the rest in [b] (big-endian, after the type). */
    fun receive(type: Int, b: ByteBuffer) {
        runCatching {
            when (type) {
                LAND -> land(b)?.let(uploads::add)
                FIGURE -> figure(b)?.let(uploads::add)
                DROP -> drops += b.int
                FRAME2 -> frame(b)?.let(::keep)
                SKY -> { rain = b.float; snow = b.float; skyCame = now() }
            }
        }
    }

    private fun direct(n: Int): ByteBuffer = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())

    private fun land(b: ByteBuffer): MeshData? {
        val id = b.int
        val z0 = b.float
        val n = b.short.toInt() and 0xFFFF
        if (b.remaining() < n * 10 + 2) return null
        val v = direct(n * 16)
        for (i in 0 until n) {
            v.putFloat(b.short / 100f); v.putFloat(b.short / 100f); v.putFloat(b.short / 100f + z0)
            v.put(b.get()); v.put(b.get()); v.put(b.get()); b.get(); v.put(255.toByte())
        }
        v.position(0)
        var t = b.short.toInt() and 0xFFFF
        t = min(t, b.remaining() / 6)
        val ix = direct(t * 6)
        for (i in 0 until t * 3) { val k = b.short.toInt() and 0xFFFF; ix.putShort(if (k < n) k.toShort() else 0) }
        ix.position(0)
        return MeshData(id, true, v, n, ix, t * 3)
    }

    private fun figure(b: ByteBuffer): MeshData? {
        val id = b.int
        val reach = b.float / 32767f
        var n = b.int
        if (n < 0 || n > 65535 * 3 || b.remaining() < n * 14) return null
        n -= n % 3
        val v = direct(n * 20)
        for (i in 0 until n) {
            v.putFloat(b.short * reach); v.putFloat(b.short * reach); v.putFloat(b.short * reach)
            val r = b.get(); val g = b.get(); val bl = b.get(); val glow = b.get().toInt() != 0
            v.put(b.get()); v.put(b.get()); v.put(b.get()); b.get()
            v.put(if (glow) 127.toByte() else 0)
            v.put(r); v.put(g); v.put(bl); v.put(255.toByte())
        }
        v.position(0)
        return MeshData(id, false, v, n, null, 0)
    }

    private fun frame(b: ByteBuffer): Frame? {
        val t = (b.int.toLong() and 0xFFFFFFFFL).toDouble()
        val f = FloatArray(36) { b.float }
        val pieces = b.short.toInt() and 0xFFFF
        if (b.remaining() < pieces * 8 + 6) return null
        val ids = IntArray(pieces) { val id = b.int; b.float; id }
        var parts = b.short.toInt() and 0xFFFF
        val most = b.float / 32767f
        parts = min(parts, b.remaining() / 29)
        val pid = IntArray(parts)
        val alpha = FloatArray(parts)
        val place = FloatArray(parts * 12)
        for (i in 0 until parts) {
            pid[i] = b.int
            alpha[i] = (b.get().toInt() and 0xFF) / 255f
            for (r in 0..2) for (c in 0..2) place[i * 12 + r * 4 + c] = b.short * most
            for (r in 0..2) place[i * 12 + r * 4 + 3] = f[r] + b.short / 100f
        }
        return Frame(t, now(), f, ids, pid, alpha, place)
    }

    private fun keep(f: Frame) = synchronized(frames) {
        if (frames.isNotEmpty() && f.t < frames.last().t) { frames.clear(); clockKnown = false }
        if (frames.size == KEPT) frames.removeAt(0)
        frames += f
        val gap = f.came - f.t
        if (!clockKnown || gap < clockGap) { clockGap = gap; clockKnown = true } else clockGap += (gap - clockGap) * 0.01
    }

    // ---------- Drawing ----------

    private var prog = 0
    private var aPos = 0; private var aCol = 0; private var aNrm = 0
    private var uMvp = 0; private var uMv = 0; private var uRot = 0; private var uFig = 0
    private var uSun = 0; private var uSunC = 0; private var uAmb = 0; private var uFog = 0; private var uBright = 0; private var uAlpha = 0; private var uFogC = 0

    private val VS = """
        uniform mat4 uMvp; uniform mat4 uMv; uniform mat3 uRot; uniform int uFig;
        uniform vec3 uSun; uniform vec3 uSunC; uniform vec3 uAmb; uniform vec2 uFog; uniform float uBright; uniform float uAlpha;
        attribute vec3 aPos; attribute vec4 aCol; attribute vec4 aNrm;
        varying vec4 vCol; varying float vFog;
        void main() {
            gl_Position = uMvp * vec4(aPos, 1.0);
            float d = -(uMv * vec4(aPos, 1.0)).z;
            vFog = clamp((uFog.y - d) / max(uFog.y - uFog.x, 0.01), 0.0, 1.0);
            vec3 c = aCol.rgb;
            if (uFig == 1 && aNrm.w < 0.5) {
                vec3 n = normalize(uRot * aNrm.xyz);
                c = c * min(uAmb + uSunC * max(dot(n, uSun), 0.0), vec3(1.0));
            }
            vCol = vec4(c * uBright, uAlpha);
        }
    """

    private val FS = """
        precision mediump float;
        uniform vec3 uFogC;
        varying vec4 vCol; varying float vFog;
        void main() { gl_FragColor = vec4(mix(uFogC, vCol.rgb, vFog), vCol.a); }
    """

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("world shader: " + GLES20.glGetShaderInfoLog(s))
        return s
    }

    /** The graphics are new (the surface made again): everything to the graphics again. */
    fun glReady() {
        prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, VS))
        GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, FS))
        GLES20.glLinkProgram(prog)
        aPos = GLES20.glGetAttribLocation(prog, "aPos"); aCol = GLES20.glGetAttribLocation(prog, "aCol"); aNrm = GLES20.glGetAttribLocation(prog, "aNrm")
        fun u(n: String) = GLES20.glGetUniformLocation(prog, n)
        uMvp = u("uMvp"); uMv = u("uMv"); uRot = u("uRot"); uFig = u("uFig")
        uSun = u("uSun"); uSunC = u("uSunC"); uAmb = u("uAmb"); uFog = u("uFog"); uBright = u("uBright"); uAlpha = u("uAlpha"); uFogC = u("uFogC")
        // (The old graphics' buffers went with the old surface: the World is asked again from the start.)
        meshes.clear()
        uploads.clear()
        reset()
        needAgain = true
    }

    /** Whether the World must be sent afresh (the graphics lost what they had). */
    @Volatile var needAgain = false

    private fun upload(d: MeshData) {
        val ids = IntArray(2)
        GLES20.glGenBuffers(if (d.index != null) 2 else 1, ids, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, d.verts.capacity(), d.verts, GLES20.GL_STATIC_DRAW)
        if (d.index != null) {
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[1])
            GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, d.index.capacity(), d.index, GLES20.GL_STATIC_DRAW)
        }
        meshes.put(d.id, GLMesh(ids[0], if (d.index != null) ids[1] else 0, d.count, d.indices, d.land))?.let(::free)
    }

    private fun free(m: GLMesh) {
        GLES20.glDeleteBuffers(if (m.ibo != 0) 2 else 1, intArrayOf(m.vbo, m.ibo), 0)
    }

    private val g = FloatArray(36)
    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private val mv = FloatArray(16)
    private val mvp = FloatArray(16)
    private val rot = FloatArray(9)
    private val place = FloatArray(12)

    /** The index of the part in [from] matching part [j] of [to] (the same mesh, the same turn among them), or -1. */
    private fun partner(from: Frame, to: Frame, j: Int): Int {
        val id = to.ids[j]
        if (j < from.ids.size && from.ids[j] == id) {
            var same = true
            for (i in 0 until j) if ((to.ids[i] == id) != (from.ids[i] == id)) { same = false; break }
            if (same) return j
        }
        var k = 0
        for (i in 0 until j) if (to.ids[i] == id) k++
        for (i in from.ids.indices) if (from.ids[i] == id && k-- == 0) return i
        return -1
    }

    /**
     * Draws the World over the whole surface ([pw] × [ph] pixels) as it is a moment behind the newest
     * frame: the sky (with [G]'s flat drawing), then the land and the figures; false when no frame
     * came lately (nothing drawn). [G]'s own drawing goes on after it.
     */
    fun draw(pw: Int, ph: Int): Boolean {
        if (forget) {
            forget = false
            for (m in meshes.values) free(m)
            meshes.clear()
        }
        while (true) { val id = drops.poll() ?: break; meshes.remove(id)?.let(::free) }
        // (A few new meshes each picture: none waits long, the picture not held up.)
        var n = 0
        while (n < 24) { val d = uploads.poll() ?: break; upload(d); n++ }
        val now = now()
        val a: Frame
        var b: Frame? = null
        var k = 0f
        synchronized(frames) {
            if (frames.isEmpty() || now - frames.last().came > 2000) return false
            val at = now - clockGap - BEHIND_MS
            var aa = frames[0]
            if (at >= frames.last().t) aa = frames.last()
            else for (i in frames.size - 2 downTo 0) {
                if (frames[i].t <= at) {
                    aa = frames[i]; b = frames[i + 1]
                    k = ((at - aa.t) / max(frames[i + 1].t - aa.t, 1.0)).toFloat()
                    break
                }
            }
            a = aa
            shownAt = at
        }
        val bb = b
        for (i in 0 until 36) g[i] = if (bb != null) a.f[i] + (bb.f[i] - a.f[i]) * k else a.f[i]
        if (bb != null && (a.f[30] < 0 || bb.f[30] < 0)) { val s = if (k < 0.5f) a else bb; g[30] = s.f[30]; g[31] = s.f[31] }
        val shown = bb ?: a
        // g: eye 0-2, at 3-5, fov 6, near 7, far 8, sun dir 9-11, sun light 12-14, sky light 15-17, brightness 18,
        // haze 19-21, haze from 22, to 23, sky top 24-26, bottom 27-29, sun x, y 30-31, sun colour 32-34, night 35.
        val top = rgba(g[24] * g[18] * 1.1f, g[25] * g[18] * 1.1f, g[26] * g[18] * 1.1f)
        val bottom = rgba(g[27], g[28], g[29])

        // The sky, flat behind everything, its sun glowing.
        G.begin2D()
        val horizon = G.H * 0.55f
        G.rect(0f, 0f, G.W, horizon, top, bottom)
        G.rect(0f, horizon, G.W, G.H, bottom, bottom)
        if (g[30] >= 0f && g[35] < 0.7f) {
            val sc = rgba(g[32], g[33], g[34], 0.9f * (1 - g[35]))
            G.disc(g[30] * G.W, g[31] * G.H, 60f, alpha(sc, 0.35f * (1 - g[35])), alpha(sc, 0f))
            G.disc(g[30] * G.W, g[31] * G.H, 16f, sc, alpha(sc, 0.6f))
        }

        // The world in 3D.
        GLES20.glUseProgram(prog)
        GLES20.glViewport(0, 0, pw, ph)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDepthMask(true)
        Matrix.perspectiveM(proj, 0, g[6], pw.toFloat() / ph.coerceAtLeast(1), g[7], g[8])
        Matrix.setLookAtM(view, 0, g[0], g[1], g[2], g[3], g[4], g[5], 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        val bright = min(g[18], 1f)
        GLES20.glUniform3f(uSun, g[9], g[10], g[11])
        GLES20.glUniform3f(uSunC, g[12], g[13], g[14])
        GLES20.glUniform3f(uAmb, g[15] * 0.47f, g[16] * 0.47f, g[17] * 0.47f)
        GLES20.glUniform2f(uFog, g[22], g[23])
        GLES20.glUniform3f(uFogC, g[19], g[20], g[21])
        GLES20.glUniform1f(uBright, bright)

        // The land: its own colours.
        GLES20.glUniform1i(uFig, 0)
        GLES20.glUniform1f(uAlpha, 1f)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, vp, 0)
        GLES20.glUniformMatrix4fv(uMv, 1, false, view, 0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aCol)
        GLES20.glDisableVertexAttribArray(aNrm)
        GLES20.glVertexAttrib4f(aNrm, 0f, 1f, 0f, 0f)
        for (id in shown.pieces) {
            val m = meshes[id] ?: continue
            if (!m.land || m.indices < 3) continue
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.vbo)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 16, 0)
            GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_UNSIGNED_BYTE, true, 16, 12)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, m.ibo)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, m.indices, GLES20.GL_UNSIGNED_SHORT, 0)
        }

        // The figures: lit (but what glows), then the see-through ones.
        GLES20.glUniform1i(uFig, 1)
        GLES20.glEnableVertexAttribArray(aNrm)
        for (pass in 0..1) {
            GLES20.glDepthMask(pass == 0)
            for (i in shown.ids.indices) {
                val was = if (bb != null) partner(a, bb, i) else -1
                val al = if (was >= 0) a.alpha[was] + (shown.alpha[i] - a.alpha[was]) * k else shown.alpha[i]
                if ((pass == 1) != (al < 0.99f)) continue
                val m = meshes[shown.ids[i]] ?: continue
                if (m.land || m.count < 3) continue
                for (c in 0 until 12) place[c] = if (was >= 0) a.place[was * 12 + c] + (shown.place[i * 12 + c] - a.place[was * 12 + c]) * k else shown.place[i * 12 + c]
                // (Rows of 3 × 4 to a column-major matrix.)
                for (r in 0..2) for (c in 0..3) model[c * 4 + r] = place[r * 4 + c]
                model[3] = 0f; model[7] = 0f; model[11] = 0f; model[15] = 1f
                for (r in 0..2) for (c in 0..2) rot[c * 3 + r] = place[r * 4 + c]
                Matrix.multiplyMM(mv, 0, view, 0, model, 0)
                Matrix.multiplyMM(mvp, 0, proj, 0, mv, 0)
                GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
                GLES20.glUniformMatrix4fv(uMv, 1, false, mv, 0)
                GLES20.glUniformMatrix3fv(uRot, 1, false, rot, 0)
                GLES20.glUniform1f(uAlpha, al.coerceIn(0f, 1f))
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.vbo)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 20, 0)
                GLES20.glVertexAttribPointer(aNrm, 4, GLES20.GL_BYTE, true, 20, 12)
                GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_UNSIGNED_BYTE, true, 20, 16)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, m.count)
            }
        }
        GLES20.glDepthMask(true)
        GLES20.glDisableVertexAttribArray(aNrm)
        GLES20.glDisableVertexAttribArray(aCol)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        G.resume()

        // Snow and rain over it, falling as the eye goes.
        if (now - skyCame < 2000) weather(now)
        return true
    }

    private fun hashF(x0: Int): Float {
        var x = x0
        x = x xor (x ushr 16); x *= 0x7feb352d; x = x xor (x ushr 15); x *= -0x7b3a5975; x = x xor (x ushr 16)
        return (x and 0xFFFFFF) / 16777216f
    }

    private fun weather(now: Long) {
        val t = (now % 3_600_000L) / 1000f
        val flakes = (snow * 220).toInt()
        val drops = (rain * 160).toInt()
        G.begin2D()
        for (i in 0 until flakes) {
            val near = hashF(i * 5 + 1); val speed = 0.05f + 0.12f * near
            val y = (hashF(i * 5 + 2) + t * speed) % 1f
            val x = (hashF(i * 5 + 3) + 0.02f * kotlin.math.sin(t * (0.6f + near) + i) + 1f) % 1f
            val r = 0.7f + 1.8f * near
            G.rect(x * G.W - r, y * G.H - r, x * G.W + r, y * G.H + r, rgba(1f, 1f, 1f, 0.55f + 0.4f * near))
        }
        for (i in 0 until drops) {
            val near = hashF(i * 3 + 11); val speed = 0.9f + 0.8f * near; val len = G.H * (0.025f + 0.04f * near)
            val y = ((hashF(i * 3 + 12) + t * speed) % 1f) * G.H; val x = hashF(i * 3 + 13) * G.W
            G.rect(x, y - len, x + 0.8f, y, rgba(0.75f, 0.8f, 0.9f, 0f), rgba(0.75f, 0.8f, 0.9f, 0.3f + 0.3f * near))
        }
    }

    companion object {
        const val LAND = 1; const val FIGURE = 2; const val DROP = 3; const val FRAME2 = 7; const val SKY = 10
        private const val KEPT = 8
        private const val BEHIND_MS = 150
    }
}
