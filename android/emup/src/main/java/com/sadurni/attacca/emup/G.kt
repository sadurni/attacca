package com.sadurni.attacca.emup

import android.opengl.GLES20
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Attacca'em'up's drawing, with OpenGL ES 2: flat shapes and words in 2D (the layout is H = 480 high,
 * W as wide as the screen's shape makes it), and the scenery and monsters in 3D, textured, lit by a
 * sun and up to seven points (the lamps, the shot), in the haze. Only from the GL thread.
 */
object G {
    var W = 854f
    const val H = 480f

    /** The kinds of colour: the texture times the colour (doubled, the textures' greys being about a half), the colour with the texture as how much it covers, or the colour alone. */
    const val SOLID = 0; const val SOFT = 1; const val FLAT = 2

    private const val STRIDE = 12
    private val data = FloatArray(STRIDE * 6 * 6000)
    private var verts = 0
    private lateinit var fb: FloatBuffer
    private var vbo = 0
    private var prog = 0
    private var aPos = 0; private var aNrm = 0; private var aCol = 0; private var aUv = 0
    private var uProj = 0; private var uMv = 0; private var uNrm = 0; private var uLit = 0; private var uUseMat = 0; private var uMat = 0
    private var uAmb = 0; private var uLP = 0; private var uLC = 0; private var uLK = 0; private var uFogR = 0
    private var uTex = 0; private var uMode = 0; private var uFogC = 0; private var uFog = 0

    private val proj2D = FloatArray(16)
    private val proj3D = FloatArray(16)
    val view = FloatArray(16)
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var focal = 400f
    private val eye = FloatArray(3)

    // ---------- The way's bends ----------

    /** Where the middle of the way is at z (its own length along -z) in the world, and its heading
     *  (radians, + to the left), into [cx, cz, heading]; null: straight. Everything of the way's is
     *  placed through it. */
    var bendFn: ((Float, FloatArray) -> Unit)? = null
    private val bendTmp = FloatArray(3)
    private val camWay = FloatArray(3)
    private var camHeading = 0f

    /** A point of the way in the world (in place). */
    fun bendPoint(p: FloatArray, at: Int = 0) {
        val f = bendFn ?: return
        f(p[at + 2], bendTmp)
        val lx = p[at]
        p[at] = bendTmp[0] + cos(bendTmp[2]) * lx
        p[at + 2] = bendTmp[1] - sin(bendTmp[2]) * lx
    }

    private val bendM = FloatArray(16)
    private val bendR = FloatArray(16)

    /** [m] (a thing on the way, column-major) into [out], turned with the way where it stands. */
    private fun bendMtx(m: FloatArray, out: FloatArray) {
        val f = bendFn
        if (f == null) { System.arraycopy(m, 0, out, 0, 16); return }
        val pz = m[14]
        f(pz, bendTmp)
        Matrix.setIdentityM(bendM, 0)
        Matrix.translateM(bendM, 0, bendTmp[0], 0f, bendTmp[1])
        Matrix.rotateM(bendM, 0, Math.toDegrees(bendTmp[2].toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.translateM(bendM, 0, 0f, 0f, -pz)
        Matrix.multiplyMM(out, 0, bendM, 0, m, 0)
    }

    fun cameraOnWay(x: Float, y: Float, z: Float, heading: Float) { camWay[0] = x; camWay[1] = y; camWay[2] = z; camHeading = heading }
    private var in3D = false
    private var fogOn = false
    private val fogC = FloatArray(3)
    private var fogFrom = 8f
    private var fogTo = 40f

    private val lp = FloatArray(32)
    private val lc = FloatArray(24)
    private val lk = FloatArray(24)
    private val amb = FloatArray(3)
    private var clear = rgba(0.05f, 0.05f, 0.07f)
    private var pixelW = 1; private var pixelH = 1

    private const val VS = """
        uniform mat4 uProj; uniform mat4 uMv; uniform mat3 uNrm;
        uniform int uLit; uniform int uUseMat; uniform vec4 uMat;
        uniform vec3 uAmb; uniform vec4 uLP[8]; uniform vec3 uLC[8]; uniform vec3 uLK[8];
        uniform vec2 uFogR;
        attribute vec3 aPos; attribute vec3 aNrm; attribute vec4 aCol; attribute vec2 aUv;
        varying vec4 vCol; varying vec2 vUv; varying float vFog;
        void main() {
            vec4 p = uMv * vec4(aPos, 1.0);
            gl_Position = uProj * p;
            vec4 base = uUseMat == 1 ? uMat : aCol;
            vec4 c = base;
            if (uLit > 0) {
                vec3 n = normalize(uNrm * aNrm);
                vec3 sum = uAmb;
                for (int i = 0; i < 8; i++) {
                    if (uLP[i].w < 0.5) {
                        if (i == 0 && uLit == 2) sum += uLC[0] * max(dot(n, normalize(uLP[0].xyz)), 0.0);
                    } else {
                        vec3 L = uLP[i].xyz - p.xyz;
                        float d = max(length(L), 0.001);
                        float att = 1.0 / (uLK[i].x + uLK[i].y * d + uLK[i].z * d * d);
                        sum += uLC[i] * max(dot(n, L / d), 0.0) * att;
                    }
                }
                c = vec4(base.rgb * min(sum, vec3(1.0)), base.a);
            }
            vCol = c;
            vUv = aUv;
            vFog = clamp((uFogR.y + p.z) / max(uFogR.y - uFogR.x, 0.01), 0.0, 1.0);
        }
    """

    private const val FS = """
        precision highp float;
        uniform sampler2D uTex; uniform int uMode; uniform vec3 uFogC; uniform int uFog;
        varying vec4 vCol; varying vec2 vUv; varying float vFog;
        void main() {
            vec4 c;
            if (uMode == 0) { float t = texture2D(uTex, vUv).r; c = vec4(min(vCol.rgb * t * 2.0, vec3(1.0)), vCol.a); }
            else if (uMode == 1) { c = vec4(vCol.rgb, vCol.a * texture2D(uTex, vUv).a); }
            else c = vCol;
            if (uFog == 1) c.rgb = mix(uFogC, c.rgb, vFog);
            gl_FragColor = c;
        }
    """

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("shader: " + GLES20.glGetShaderInfoLog(s))
        return s
    }

    fun init() {
        prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, VS))
        GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, FS))
        GLES20.glLinkProgram(prog)
        GLES20.glUseProgram(prog)
        aPos = GLES20.glGetAttribLocation(prog, "aPos"); aNrm = GLES20.glGetAttribLocation(prog, "aNrm")
        aCol = GLES20.glGetAttribLocation(prog, "aCol"); aUv = GLES20.glGetAttribLocation(prog, "aUv")
        fun u(n: String) = GLES20.glGetUniformLocation(prog, n)
        uProj = u("uProj"); uMv = u("uMv"); uNrm = u("uNrm"); uLit = u("uLit"); uUseMat = u("uUseMat"); uMat = u("uMat")
        uAmb = u("uAmb"); uLP = u("uLP"); uLC = u("uLC"); uLK = u("uLK"); uFogR = u("uFogR")
        uTex = u("uTex"); uMode = u("uMode"); uFogC = u("uFogC"); uFog = u("uFog")
        fb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val b = IntArray(1)
        GLES20.glGenBuffers(1, b, 0)
        vbo = b[0]
        GLES20.glUniform1i(uTex, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        Tex.init()
        for (i in 0 until 8) { lp[i * 4 + 1] = 10000f; lp[i * 4 + 3] = 1f; lk[i * 3] = 1f }
        cube = 0
    }

    fun size(w: Int, h: Int) {
        pixelW = w; pixelH = h
        W = H * w / h.coerceAtLeast(1)
        Matrix.orthoM(proj2D, 0, 0f, W, H, 0f, -10f, 10f)
    }

    fun clearColour(c: Int) { clear = c }

    /** Back to this drawing after another (the World's): its program, blending, the whole surface. */
    fun resume() {
        GLES20.glUseProgram(prog)
        GLES20.glViewport(0, 0, pixelW, pixelH)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        begin2D()
    }

    fun frameStart() {
        GLES20.glViewport(0, 0, pixelW, pixelH)
        GLES20.glClearColor(rr(clear) / 255f, rg(clear) / 255f, rb(clear) / 255f, 1f)
        GLES20.glDepthMask(true)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
    }

    // ---------- The batch ----------

    private fun put(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, c: Int, u: Float, v: Float) {
        if ((verts + 1) * STRIDE > data.size) return
        val o = verts * STRIDE
        data[o] = x; data[o + 1] = y; data[o + 2] = z
        data[o + 3] = nx; data[o + 4] = ny; data[o + 5] = nz
        data[o + 6] = rr(c) / 255f; data[o + 7] = rg(c) / 255f; data[o + 8] = rb(c) / 255f; data[o + 9] = ra(c) / 255f
        data[o + 10] = u; data[o + 11] = v
        verts++
    }

    private fun attribs() {
        GLES20.glEnableVertexAttribArray(aPos); GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, STRIDE * 4, 0)
        GLES20.glEnableVertexAttribArray(aNrm); GLES20.glVertexAttribPointer(aNrm, 3, GLES20.GL_FLOAT, false, STRIDE * 4, 12)
        GLES20.glEnableVertexAttribArray(aCol); GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, STRIDE * 4, 24)
        GLES20.glEnableVertexAttribArray(aUv); GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, STRIDE * 4, 40)
    }

    private val nrm3 = FloatArray(9)
    private val tmp16 = FloatArray(16)
    private val tmp16b = FloatArray(16)

    private fun setMv(mv: FloatArray, lit: Boolean) {
        GLES20.glUniformMatrix4fv(uMv, 1, false, mv, 0)
        if (lit) {
            Matrix.invertM(tmp16, 0, mv, 0)
            Matrix.transposeM(tmp16b, 0, tmp16, 0)
            for (c in 0..2) for (r in 0..2) nrm3[c * 3 + r] = tmp16b[c * 4 + r]
            GLES20.glUniformMatrix3fv(uNrm, 1, false, nrm3, 0)
        }
    }

    private var stateMode = -1; private var stateTex = -1

    private fun use(mode: Int, tex: Int, lit: Int, useMat: Boolean) {
        GLES20.glUniform1i(uMode, mode)
        if (mode != FLAT) { GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (tex < 0) -tex else Tex.ids[tex]) }
        GLES20.glUniform1i(uLit, lit)
        GLES20.glUniform1i(uUseMat, if (useMat) 1 else 0)
        GLES20.glUniform1i(uFog, if (in3D && fogOn) 1 else 0)
    }

    /** Draws what was put since the last flush, as triangles. */
    private fun flush(mode: Int, tex: Int, mv: FloatArray = if (in3D) view else identity) {
        if (verts == 0) return
        GLES20.glUniformMatrix4fv(uProj, 1, false, if (in3D) proj3D else proj2D, 0)
        setMv(mv, false)
        use(mode, tex, 0, false)
        fb.position(0)
        fb.put(data, 0, verts * STRIDE)
        fb.position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts * STRIDE * 4, fb, GLES20.GL_STREAM_DRAW)
        attribs()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, verts)
        verts = 0
    }

    // ---------- 2D ----------

    fun begin2D() {
        in3D = false
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
    }

    private fun v2(x: Float, y: Float, c: Int, u: Float = 0f, v: Float = 0f) = put(x, y, 0f, 0f, 0f, 1f, c, u, v)

    private fun quad2(x0: Float, y0: Float, x1: Float, y1: Float, top: Int, bottom: Int, u0: Float = 0f, v0: Float = 0f, u1: Float = 1f, v1: Float = 1f) {
        v2(x0, y0, top, u0, v0); v2(x1, y0, top, u1, v0); v2(x1, y1, bottom, u1, v1)
        v2(x0, y0, top, u0, v0); v2(x1, y1, bottom, u1, v1); v2(x0, y1, bottom, u0, v1)
    }

    fun rect(x0: Float, y0: Float, x1: Float, y1: Float, top: Int, bottom: Int = top) { quad2(x0, y0, x1, y1, top, bottom); flush(FLAT, 0) }

    fun disc(cx: Float, cy: Float, r: Float, inC: Int, outC: Int) {
        val n = 28
        for (i in 0 until n) {
            val a = i * 2 * Math.PI.toFloat() / n; val b = (i + 1) * 2 * Math.PI.toFloat() / n
            v2(cx, cy, inC); v2(cx + cos(a) * r, cy + sin(a) * r, outC); v2(cx + cos(b) * r, cy + sin(b) * r, outC)
        }
        flush(FLAT, 0)
    }

    fun ring(cx: Float, cy: Float, r: Float, width: Float, c: Int) {
        val n = 28
        for (i in 0 until n) {
            val a = i * 2 * Math.PI.toFloat() / n; val b = (i + 1) * 2 * Math.PI.toFloat() / n
            val r0 = r - width / 2; val r1 = r + width / 2
            v2(cx + cos(a) * r0, cy + sin(a) * r0, c); v2(cx + cos(a) * r1, cy + sin(a) * r1, c); v2(cx + cos(b) * r1, cy + sin(b) * r1, c)
            v2(cx + cos(a) * r0, cy + sin(a) * r0, c); v2(cx + cos(b) * r1, cy + sin(b) * r1, c); v2(cx + cos(b) * r0, cy + sin(b) * r0, c)
        }
        flush(FLAT, 0)
    }

    fun box(x0: Float, y0: Float, x1: Float, y1: Float, r: Float, c: Int) {
        quad2(x0 + r, y0, x1 - r, y1, c, c)
        quad2(x0, y0 + r, x0 + r, y1 - r, c, c)
        quad2(x1 - r, y0 + r, x1, y1 - r, c, c)
        val cx = floatArrayOf(x0 + r, x1 - r, x1 - r, x0 + r); val cy = floatArrayOf(y0 + r, y0 + r, y1 - r, y1 - r)
        for (k in 0..3) for (i in 0 until 8) {
            val a = ((k * 90 + 180 + i * 90f / 8) * Math.PI / 180).toFloat(); val b = ((k * 90 + 180 + (i + 1) * 90f / 8) * Math.PI / 180).toFloat()
            v2(cx[k], cy[k], c); v2(cx[k] + cos(a) * r, cy[k] + sin(a) * r, c); v2(cx[k] + cos(b) * r, cy[k] + sin(b) * r, c)
        }
        flush(FLAT, 0)
    }

    /** Small squares in one go (stars, sparks): their centres and half sizes. */
    fun dots(n: Int, at: (Int, FloatArray) -> Int) {
        val p = FloatArray(3)
        for (i in 0 until n) { val c = at(i, p); quad2(p[0] - p[2], p[1] - p[2], p[0] + p[2], p[1] + p[2], c, c) }
        flush(FLAT, 0)
    }

    fun tri(x0: Float, y0: Float, c0: Int, x1: Float, y1: Float, c1: Int, x2: Float, y2: Float, c2: Int) {
        v2(x0, y0, c0); v2(x1, y1, c1); v2(x2, y2, c2); flush(FLAT, 0)
    }

    fun softRect(x0: Float, y0: Float, x1: Float, y1: Float, c: Int, tex: Int) { quad2(x0, y0, x1, y1, c, c); flush(SOFT, tex) }

    /** How wide words are, in the layout (about 8 × [scale] a letter of the Latin alphabet). */
    fun textWidth(s: String, scale: Float) = Tex.measure(s) * scale / 2

    /** Words at (x, y) (their top), [scale] 1 about 16 high; cut short with "..." past [maxW]. */
    fun text(x: Float, y: Float, scale: Float, c: Int, s0: String, maxW: Float = 0f) {
        var s = s0
        if (s.isEmpty()) return
        if (maxW > 0 && textWidth(s, scale) > maxW) {
            var n = s.length
            while (n > 1 && textWidth(s.take(n) + "...", scale) > maxW) n--
            s = s.take(n) + "..."
        }
        val word = Tex.word(s)
        val k = scale / 2
        quad2(x - 2 * k, y - 4 * k, x - 2 * k + word.w * k, y - 4 * k + word.h * k, c, c, 0f, 0f, 1f, 1f)
        flush(SOFT, -word.id)
    }

    fun textCentred(cx: Float, y: Float, scale: Float, c: Int, s: String, maxW: Float = 0f) {
        var w = textWidth(s, scale)
        if (maxW > 0 && w > maxW) w = maxW
        text(cx - w / 2, y, scale, c, s, maxW)
    }

    fun textShadow(x: Float, y: Float, scale: Float, c: Int, s: String) {
        val o = if (scale > 1.5f) 2f else 1f
        text(x + o, y + o, scale, rgb8(0, 0, 0, (ra(c) * 0.8f).toInt()), s)
        text(x, y, scale, c, s)
    }

    fun textShadowCentred(cx: Float, y: Float, scale: Float, c: Int, s: String) = textShadow(cx - textWidth(s, scale) / 2, y, scale, c, s)

    fun blendAdd(on: Boolean) = GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, if (on) GLES20.GL_ONE else GLES20.GL_ONE_MINUS_SRC_ALPHA)

    fun depthWrite(on: Boolean) = GLES20.glDepthMask(on)

    // ---------- 3D ----------

    fun begin3D(x: Float, y: Float, z: Float, yaw: Float, roll: Float, fov: Float, from: Float, to: Float, fog: Int) {
        in3D = true
        Matrix.perspectiveM(proj3D, 0, fov, W / H, 0.3f, 220f)
        focal = (H / 2) / tan(fov * Math.PI.toFloat() / 360f)
        Matrix.setLookAtM(view, 0, x, y, z, x - sin(yaw), y, z - cos(yaw), sin(roll), cos(roll), 0f)
        eye[0] = x; eye[1] = y; eye[2] = z
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDepthMask(true)
        fogOn = true
        fogFrom = from; fogTo = to
        fogC[0] = rr(fog) / 255f; fogC[1] = rg(fog) / 255f; fogC[2] = rb(fog) / 255f
        GLES20.glUniform2f(uFogR, from, to)
        GLES20.glUniform3fv(uFogC, 1, fogC, 0)
    }

    private val pv = FloatArray(4)
    private val pw = FloatArray(4)

    /** Where a point of the world is on the screen (layout units) and how far, or null behind the eye. */
    fun project(x: Float, y: Float, z: Float, out: FloatArray): Boolean {
        pw[0] = x; pw[1] = y; pw[2] = z; pw[3] = 1f
        bendPoint(pw)
        Matrix.multiplyMV(pv, 0, view, 0, pw, 0)
        if (pv[2] > -0.05f) return false
        val d = -pv[2]
        out[0] = W / 2 + pv[0] / d * focal
        out[1] = H / 2 - pv[1] / d * focal
        out[2] = d
        return true
    }

    fun pixelsAt(depth: Float) = if (depth > 0.05f) focal / depth else focal / 0.05f

    /** The line from the eye through a point of the screen: where it starts, its direction. */
    fun unproject(sx: Float, sy: Float, o: FloatArray, d: FloatArray) {
        Matrix.invertM(tmp16, 0, view, 0)
        val px = (sx - W / 2) / focal; val py = -(sy - H / 2) / focal; val pz = -1f
        val rx = tmp16[0] * px + tmp16[4] * py + tmp16[8] * pz
        val ry = tmp16[1] * px + tmp16[5] * py + tmp16[9] * pz
        val rz = tmp16[2] * px + tmp16[6] * py + tmp16[10] * pz
        val l = sqrt(rx * rx + ry * ry + rz * rz)
        // On the way: from where the camera is on it, turned back by its heading.
        o[0] = camWay[0]; o[1] = camWay[1]; o[2] = camWay[2]
        val c = cos(camHeading); val sn = sin(camHeading)
        d[0] = (c * rx - sn * rz) / l; d[1] = ry / l; d[2] = (sn * rx + c * rz) / l
    }

    // ---------- Lights ----------

    fun lightAmbient(c: Int) { amb[0] = rr(c) / 255f; amb[1] = rg(c) / 255f; amb[2] = rb(c) / 255f }

    fun lightPoint(slot: Int, x: Float, y: Float, z: Float, c: Int, reach: Float) {
        if (slot !in 1..7) return
        pw[0] = x; pw[1] = y; pw[2] = z; pw[3] = 1f
        bendPoint(pw)
        Matrix.multiplyMV(pv, 0, view, 0, pw, 0)
        lp[slot * 4] = pv[0]; lp[slot * 4 + 1] = pv[1]; lp[slot * 4 + 2] = pv[2]; lp[slot * 4 + 3] = 1f
        lc[slot * 3] = rr(c) / 255f; lc[slot * 3 + 1] = rg(c) / 255f; lc[slot * 3 + 2] = rb(c) / 255f
        // As the Wii's "medium" fall: a third of the light at [reach].
        val br = 0.3f
        lk[slot * 3] = 1f; lk[slot * 3 + 1] = 0.5f * (1 - br) / (br * reach); lk[slot * 3 + 2] = 0.5f * (1 - br) / (br * reach * reach)
    }

    fun lightOff(slot: Int) {
        if (slot !in 1..7) return
        lc[slot * 3] = 0f; lc[slot * 3 + 1] = 0f; lc[slot * 3 + 2] = 0f
        lp[slot * 4 + 1] = 10000f; lp[slot * 4 + 3] = 1f
    }

    /** The sun for the monsters (light 0, a direction) and the sky's light. */
    fun litSetup(sun: Int, sky: Int, dx: Float, dy: Float, dz: Float) {
        pw[0] = dx; pw[1] = dy; pw[2] = dz; pw[3] = 0f
        Matrix.multiplyMV(pv, 0, view, 0, pw, 0)
        lp[0] = pv[0]; lp[1] = pv[1]; lp[2] = pv[2]; lp[3] = 0f
        lc[0] = rr(sun) / 255f; lc[1] = rg(sun) / 255f; lc[2] = rb(sun) / 255f
        lightAmbient(sky)
    }

    private fun loadLights() {
        GLES20.glUniform4fv(uLP, 8, lp, 0)
        GLES20.glUniform3fv(uLC, 8, lc, 0)
        GLES20.glUniform3fv(uLK, 8, lk, 0)
        GLES20.glUniform3fv(uAmb, 1, amb, 0)
    }

    // ---------- The scenery: textured quads made once into buffers ----------

    class Part(val vbo: Int, val count: Int, val tex: Int, val kind: Int)
    class DList(val parts: List<Part>)

    private class MQuad(val p: FloatArray, val c: Int, val tex: Int, val glow: Boolean, val fit: Boolean, val du: Float, val dv: Float)

    class Mesh {
        private val quads = ArrayList<MQuad>()
        private var texNow = Tex.PLAIN
        private var glowNow = false
        private var rs = 7
        /** Bent along the way: radians a metre (+ to the left) from z = 0 (as the way's bends). */
        var bend = 0f

        private fun rnd(): Float { rs = rs * 1103515245 + 12345; return ((rs ushr 8) and 0xFFFF) / 65535f }

        private fun bent(b: FloatArray) {
            val k = bend
            if (k == 0f) return
            val a = k * -b[2]; val c = cos(a); val sn = sin(a)
            val x = b[0]
            b[0] = (c - 1) / k + c * x
            b[2] = -sn / k - sn * x
            val nx = b[3]; val nz = b[5]
            b[3] = c * nx + sn * nz
            b[5] = -sn * nx + c * nz
        }

        fun tex(t: Int) { texNow = t }
        fun glow(on: Boolean) { glowNow = on }

        private fun add(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, col: Int, fit: Boolean) {
            val p = FloatArray(12)
            System.arraycopy(a, 0, p, 0, 3); System.arraycopy(b, 0, p, 3, 3); System.arraycopy(c, 0, p, 6, 3); System.arraycopy(d, 0, p, 9, 3)
            quads += MQuad(p, col, texNow, glowNow, fit, if (fit) 0f else rnd(), if (fit) 0f else rnd())
        }

        fun quad(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, col: Int) = add(a, b, c, d, col, false)
        fun quadFit(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, col: Int) = add(a, b, c, d, col, true)

        fun box(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, col: Int) {
            val a = floatArrayOf(x0, y0, z1); val b = floatArrayOf(x1, y0, z1); val c = floatArrayOf(x1, y1, z1); val d = floatArrayOf(x0, y1, z1)
            val e = floatArrayOf(x0, y0, z0); val f = floatArrayOf(x1, y0, z0); val g = floatArrayOf(x1, y1, z0); val h = floatArrayOf(x0, y1, z0)
            quad(d, c, b, a, shade(col, 0.86f))
            quad(h, g, c, d, col)
            quad(e, f, g, h, shade(col, 0.55f))
            if (y0 > 0.01f) quad(a, b, f, e, shade(col, 0.4f))
            quad(h, d, a, e, shade(col, 0.72f))
            quad(c, g, f, b, shade(col, 0.66f))
        }

        private fun normalOf(q: MQuad, n: FloatArray) {
            val p = q.p
            val ux = p[3] - p[0]; val uy = p[4] - p[1]; val uz = p[5] - p[2]
            val vx = p[9] - p[0]; val vy = p[10] - p[1]; val vz = p[11] - p[2]
            n[0] = uy * vz - uz * vy; n[1] = uz * vx - ux * vz; n[2] = ux * vy - uy * vx
            val l = sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2])
            if (l < 1e-6f) { n[0] = 0f; n[1] = 1f; n[2] = 0f; return }
            n[0] /= l; n[1] /= l; n[2] /= l
            val cx = (p[0] + p[6]) / 2; val cy = (p[1] + p[7]) / 2
            val ax = abs(n[0]); val ay = abs(n[1]); val az = abs(n[2])
            val want = if (ay >= ax && ay >= az) (1.6f - cy) * n[1] else if (ax >= az) -cx * n[0] else n[2]
            if (want < 0) { n[0] = -n[0]; n[1] = -n[1]; n[2] = -n[2] }
        }

        private fun dist(p: FloatArray, a: Int, b: Int): Float {
            val x = p[a] - p[b]; val y = p[a + 1] - p[b + 1]; val z = p[a + 2] - p[b + 2]
            return sqrt(x * x + y * y + z * z)
        }

        fun end(): DList {
            val parts = ArrayList<Part>()
            val n = FloatArray(3)
            for (pass in 0..2) for (tex in 0 until Tex.FONT) {
                val soft = tex >= Tex.GLOW
                val mine = quads.filter { it.tex == tex && (if (soft) 2 else if (it.glow) 1 else 0) == pass }
                if (mine.isEmpty()) continue
                val out = ArrayList<Float>()
                val buf = FloatArray(STRIDE)
                fun emit(q: MQuad, u: Float, v: Float) {
                    val p = q.p
                    // Bilinear: a (0, 0), b (1, 0), c (1, 1), d (0, 1).
                    for (i in 0..2) {
                        val ab = p[i] + (p[3 + i] - p[i]) * u
                        val dc = p[9 + i] + (p[6 + i] - p[9 + i]) * u
                        buf[i] = ab + (dc - ab) * v
                    }
                    buf[3] = n[0]; buf[4] = n[1]; buf[5] = n[2]
                    buf[6] = rr(q.c) / 255f; buf[7] = rg(q.c) / 255f; buf[8] = rb(q.c) / 255f; buf[9] = ra(q.c) / 255f
                    if (q.fit) { buf[10] = u; buf[11] = 1 - v } else {
                        val m = Tex.metres[q.tex]
                        val ax = abs(n[0]); val ay = abs(n[1]); val az = abs(n[2])
                        if (ay >= ax && ay >= az) { buf[10] = buf[0] / m; buf[11] = buf[2] / m }
                        else if (ax >= az) { buf[10] = buf[2] / m; buf[11] = -buf[1] / m }
                        else { buf[10] = buf[0] / m; buf[11] = -buf[1] / m }
                        buf[10] += q.du; buf[11] += q.dv
                    }
                    bent(buf)
                    for (f in buf) out += f
                }
                for (q in mine) {
                    normalOf(q, n)
                    var nu = 1; var nv = 1
                    if (!q.fit && !q.glow && !soft) {
                        nu = ceil(maxOf(dist(q.p, 0, 3), dist(q.p, 9, 6)) / 1.9f).toInt().coerceIn(1, 8)
                        nv = ceil(maxOf(dist(q.p, 0, 9), dist(q.p, 3, 6)) / 1.9f).toInt().coerceIn(1, 8)
                    }
                    for (j in 0 until nv) for (k in 0 until nu) {
                        val u0 = k.toFloat() / nu; val u1 = (k + 1f) / nu; val v0 = j.toFloat() / nv; val v1 = (j + 1f) / nv
                        emit(q, u0, v0); emit(q, u1, v0); emit(q, u1, v1)
                        emit(q, u0, v0); emit(q, u1, v1); emit(q, u0, v1)
                    }
                }
                val arr = out.toFloatArray()
                val bb = ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(arr)
                bb.position(0)
                val ids = IntArray(1)
                GLES20.glGenBuffers(1, ids, 0)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, arr.size * 4, bb, GLES20.GL_STATIC_DRAW)
                parts += Part(ids[0], arr.size / STRIDE, tex, pass)
            }
            return DList(parts)
        }
    }

    fun freeList(d: DList?) {
        d ?: return
        val ids = d.parts.map { it.vbo }.toIntArray()
        if (ids.isNotEmpty()) GLES20.glDeleteBuffers(ids.size, ids, 0)
    }

    private val mvTmp = FloatArray(16)

    private val modelTmp = FloatArray(16)

    fun drawList(d: DList, x: Float, y: Float, z: Float) {
        Matrix.setIdentityM(modelTmp, 0)
        Matrix.translateM(modelTmp, 0, x, y, z)
        bendMtx(modelTmp, bendR)
        Matrix.multiplyMM(mvTmp, 0, view, 0, bendR, 0)
        GLES20.glUniformMatrix4fv(uProj, 1, false, proj3D, 0)
        setMv(mvTmp, true)
        loadLights()
        for (p in d.parts) {
            use(if (p.kind == 2) SOFT else SOLID, p.tex, if (p.kind == 0) 1 else 0, false)
            if (p.kind == 2) GLES20.glDepthMask(false)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, p.vbo)
            attribs()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, p.count)
            if (p.kind == 2) GLES20.glDepthMask(true)
        }
    }

    // ---------- Lit boxes (the monsters) ----------

    private var cube = 0

    private fun makeCube() {
        val n = arrayOf(floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f), floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f))
        val v = arrayOf(
            arrayOf(floatArrayOf(-.5f, -.5f, .5f), floatArrayOf(.5f, -.5f, .5f), floatArrayOf(.5f, .5f, .5f), floatArrayOf(-.5f, .5f, .5f)),
            arrayOf(floatArrayOf(.5f, -.5f, -.5f), floatArrayOf(-.5f, -.5f, -.5f), floatArrayOf(-.5f, .5f, -.5f), floatArrayOf(.5f, .5f, -.5f)),
            arrayOf(floatArrayOf(-.5f, .5f, .5f), floatArrayOf(.5f, .5f, .5f), floatArrayOf(.5f, .5f, -.5f), floatArrayOf(-.5f, .5f, -.5f)),
            arrayOf(floatArrayOf(-.5f, -.5f, -.5f), floatArrayOf(.5f, -.5f, -.5f), floatArrayOf(.5f, -.5f, .5f), floatArrayOf(-.5f, -.5f, .5f)),
            arrayOf(floatArrayOf(.5f, -.5f, .5f), floatArrayOf(.5f, -.5f, -.5f), floatArrayOf(.5f, .5f, -.5f), floatArrayOf(.5f, .5f, .5f)),
            arrayOf(floatArrayOf(-.5f, -.5f, -.5f), floatArrayOf(-.5f, -.5f, .5f), floatArrayOf(-.5f, .5f, .5f), floatArrayOf(-.5f, .5f, -.5f)),
        )
        val uv = arrayOf(floatArrayOf(0f, 1f), floatArrayOf(1f, 1f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f))
        val out = FloatArray(36 * STRIDE)
        var o = 0
        for (f in 0..5) for (k in intArrayOf(0, 1, 2, 0, 2, 3)) {
            out[o] = v[f][k][0]; out[o + 1] = v[f][k][1]; out[o + 2] = v[f][k][2]
            out[o + 3] = n[f][0]; out[o + 4] = n[f][1]; out[o + 5] = n[f][2]
            out[o + 6] = 1f; out[o + 7] = 1f; out[o + 8] = 1f; out[o + 9] = 1f
            out[o + 10] = uv[k][0] * 0.5f + f * 0.17f; out[o + 11] = uv[k][1] * 0.5f + f * 0.29f
            o += STRIDE
        }
        val bb = ByteBuffer.allocateDirect(out.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(out)
        bb.position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        cube = ids[0]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, cube)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, out.size * 4, bb, GLES20.GL_STATIC_DRAW)
    }

    private var boxRun = false
    private val matC = FloatArray(4)

    private fun boxBegin() {
        if (cube == 0) makeCube()
        if (boxRun) return
        GLES20.glUniformMatrix4fv(uProj, 1, false, proj3D, 0)
        loadLights()
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, cube)
        attribs()
        boxRun = true
    }

    fun boxesDone() { boxRun = false }

    private fun boxDraw(m: FloatArray, col: Int, tex: Int, lit: Boolean) {
        boxBegin()
        bendMtx(m, bendR)
        Matrix.multiplyMM(mvTmp, 0, view, 0, bendR, 0)
        setMv(mvTmp, lit)
        matC[0] = rr(col) / 255f; matC[1] = rg(col) / 255f; matC[2] = rb(col) / 255f; matC[3] = ra(col) / 255f
        GLES20.glUniform4fv(uMat, 1, matC, 0)
        use(SOLID, if (lit) tex else Tex.PLAIN, if (lit) 2 else 0, true)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 36)
    }

    fun litBox(m: FloatArray, col: Int, tex: Int = Tex.PLAIN) = boxDraw(m, col, tex, true)
    fun glowBox(m: FloatArray, col: Int) = boxDraw(m, col, Tex.PLAIN, false)

    // ---------- Soft quads ----------

    private fun eyeOf(x: Float, y: Float, z: Float) {
        pw[0] = x; pw[1] = y; pw[2] = z; pw[3] = 1f
        bendPoint(pw)
        Matrix.multiplyMV(pv, 0, view, 0, pw, 0)
    }

    private fun sq(cx: Float, cy: Float, cz: Float, s: Float, c: Int) {
        put(cx - s, cy - s, cz, 0f, 0f, 1f, c, 0f, 1f); put(cx + s, cy - s, cz, 0f, 0f, 1f, c, 1f, 1f); put(cx + s, cy + s, cz, 0f, 0f, 1f, c, 1f, 0f)
        put(cx - s, cy - s, cz, 0f, 0f, 1f, c, 0f, 1f); put(cx + s, cy + s, cz, 0f, 0f, 1f, c, 1f, 0f); put(cx - s, cy + s, cz, 0f, 0f, 1f, c, 0f, 0f)
    }

    /** A flat quad facing the camera, at a point of the world. */
    fun billboard(x: Float, y: Float, z: Float, size: Float, c: Int, tex: Int = Tex.GLOW) {
        boxRun = false
        eyeOf(x, y, z)
        sq(pv[0], pv[1], pv[2], size / 2, c)
        flush(if (tex >= Tex.GLOW) SOFT else SOLID, tex, identity)
    }

    private var puffTex = Tex.GLOW

    fun puffsBegin(tex: Int) { boxRun = false; puffTex = tex; verts = 0 }
    fun puff(x: Float, y: Float, z: Float, size: Float, c: Int) { eyeOf(x, y, z); sq(pv[0], pv[1], pv[2], size / 2, c) }
    fun puffsEnd() = flush(SOFT, puffTex, identity)

    /** A square lying on a wall (axis 0), the ground (1) or across the way (2). */
    fun decal(at: FloatArray, axis: Int, size: Float, turn: Float, c: Int, tex: Int) {
        boxRun = false
        val s = size / 2; val cs = cos(turn) * s; val sn = sin(turn) * s
        val k = arrayOf(floatArrayOf(-1f, -1f), floatArrayOf(1f, -1f), floatArrayOf(1f, 1f), floatArrayOf(-1f, 1f))
        val uv = arrayOf(floatArrayOf(0f, 1f), floatArrayOf(1f, 1f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f))
        val q = Array(4) { FloatArray(3) }
        for (i in 0..3) {
            val a = k[i][0] * cs + k[i][1] * -sn; val b = k[i][0] * sn + k[i][1] * cs
            q[i][0] = at[0]; q[i][1] = at[1]; q[i][2] = at[2]
            when (axis) { 0 -> { q[i][2] += a; q[i][1] += b }; 1 -> { q[i][0] += a; q[i][2] += b }; else -> { q[i][0] += a; q[i][1] += b } }
            bendPoint(q[i])
        }
        for (i in intArrayOf(0, 1, 2, 0, 2, 3)) put(q[i][0], q[i][1], q[i][2], 0f, 1f, 0f, c, uv[i][0], uv[i][1])
        flush(if (tex >= Tex.GLOW) SOFT else SOLID, tex)
    }

    fun quad3D(a0: FloatArray, b0: FloatArray, c0: FloatArray, d0: FloatArray, col: Int, tex: Int) {
        boxRun = false
        val a = a0.copyOf(); val b = b0.copyOf(); val c = c0.copyOf(); val d = d0.copyOf()
        bendPoint(a); bendPoint(b); bendPoint(c); bendPoint(d)
        put(a[0], a[1], a[2], 0f, 1f, 0f, col, 0f, 1f); put(b[0], b[1], b[2], 0f, 1f, 0f, col, 1f, 1f); put(c[0], c[1], c[2], 0f, 1f, 0f, col, 1f, 0f)
        put(a[0], a[1], a[2], 0f, 1f, 0f, col, 0f, 1f); put(c[0], c[1], c[2], 0f, 1f, 0f, col, 1f, 0f); put(d[0], d[1], d[2], 0f, 1f, 0f, col, 0f, 0f)
        flush(if (tex >= Tex.GLOW) SOFT else SOLID, tex)
    }

    /** Lines in the world (rain): pairs of points, as thin quads facing the camera. */
    fun streaks(n: Int, at: (Int, FloatArray) -> Unit, c: Int) {
        boxRun = false
        val p = FloatArray(6)
        val c0 = alpha(c, 0f)
        for (i in 0 until n) {
            at(i, p)
            eyeOf(p[0], p[1], p[2]); val x0 = pv[0]; val y0 = pv[1]; val z0 = pv[2]
            eyeOf(p[3], p[4], p[5]); val x1 = pv[0]; val y1 = pv[1]; val z1 = pv[2]
            val w = 0.012f
            put(x0 - w, y0, z0, 0f, 0f, 1f, c, 0f, 0f); put(x0 + w, y0, z0, 0f, 0f, 1f, c, 0f, 0f); put(x1 + w, y1, z1, 0f, 0f, 1f, c0, 0f, 0f)
            put(x0 - w, y0, z0, 0f, 0f, 1f, c, 0f, 0f); put(x1 + w, y1, z1, 0f, 0f, 1f, c0, 0f, 0f); put(x1 - w, y1, z1, 0f, 0f, 1f, c0, 0f, 0f)
        }
        flush(FLAT, 0, identity)
    }
}
