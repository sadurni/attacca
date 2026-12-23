package com.sadurni.attacca.world

import com.sadurni.attacca.diorama.World
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.floor

/** A picture on a board in the land: the song's cover ([COVER]) or the sign with the next song ([NEXT]); corners as [Places.corners] gives them. */
class Billboard(val corners: FloatArray, val kind: Int) {
    companion object {
        const val COVER = 0
        const val NEXT = 1
    }
}

/**
 * How the next song's sign is painted, as fits what it stands on: [board] behind, [grain] lines
 * (0: none), the [edge] round it, the [text] and its [shadow], in a [serif] letter or not.
 */
enum class SignFace(val board: Int, val grain: Int, val edge: Int, val text: Int, val shadow: Int, val serif: Boolean) {
    /** Painted wood (on a post, on a raft). */
    WOOD(0xFF8A5A34.toInt(), 0xFF7A4E2C.toInt(), 0xFF5A3A22.toInt(), 0xFFFFF4DC.toInt(), 0xFF3A2414.toInt(), true),
    /** A street sign: blue with a white edge. */
    STREET(0xFF24507E.toInt(), 0, 0xFFF2F2F2.toInt(), 0xFFFFFFFF.toInt(), 0xFF10243A.toInt(), false),
    /** On a buoy: white with a red edge, dark letters. */
    BUOY(0xFFF0ECE2.toInt(), 0, 0xFFD83A2E.toInt(), 0xFF22262C.toInt(), 0xFFB8B4AA.toInt(), false),
    /** In space: dark, a glowing edge and light letters. */
    SPACE(0xFF1E1C34.toInt(), 0, 0xFF8AE6FF.toInt(), 0xFFDDF8FF.toInt(), 0xFF0A0A18.toInt(), false),
}

/**
 * Everything about the way besides the land and the travellers, the same for every screen that
 * draws Attacca World: the places' moving parts, what lives about, the boards with the cover and
 * the next song's sign, the desert's peak pyramid; and what the camera and the light want to know.
 */
class Extras(private val land: WorldLand, seed: Int) {

    private val life = Life(land, seed)
    private val festivities = Festivities(land)

    /** The festive days' look (null: none), with the Three Kings; [vikram]: the Hindu new year's show going on. */
    var festivity: com.sadurni.attacca.festive.Festivity? = null
    var kings = false
    var vikram = false
    private val smoke = ArrayList<Float>()

    /** The boards in sight this frame (the screen draws their pictures). */
    val billboards = ArrayList<Billboard>()

    private var pyramidRise = 0f
    private val pyramidPose = Props.peakPyramid.pose()
    private val sparkPose = Props.peakSpark.pose()

    /** Rows between boards with the cover. */
    private val coverEvery = 240f

    private val frameRig: Rig by lazy {
        val wood = if (land.look.world == World.CITY || land.look.world == World.NEON || land.look.world == World.SPACE) 0xFF3A3A44.toInt() else 0xFF6B4A2E.toInt()
        RigBuilder().apply {
            bone(-1, 0f, 0f, 0f) {
                for (x in floatArrayOf(-1.2f, 1.2f)) tube(x, -0.4f, -0.05f, x, 1.6f, -0.05f, 0.09f, wood)
                box(-1.7f, 1.45f, -0.12f, 1.7f, 4.75f, 0.05f, wood)
            }
        }.rig()
    }

    /** The next song's sign as it fits where it stands (see [signKind]); its board is always in the same place. */
    private val signRig: Rig by lazy {
        val world = land.look.world
        fun c(v: Long) = v.toInt()
        RigBuilder().apply {
            bone(-1, 0f, 0f, 0f) {
                when (signKind) {
                    SIGN_STREET -> {
                        // A street sign: two metal posts, a framed panel and a lamp over it.
                        val metal = c(0xFF8C9098)
                        val dark = c(0xFF2C3038)
                        for (x in floatArrayOf(-1.35f, 1.35f)) {
                            tube(x, -0.4f, -0.1f, x, 3.05f, -0.1f, 0.07f, metal)
                            box(x - 0.2f, -0.4f, -0.3f, x + 0.2f, 0.05f, 0.1f, c(0xFF6A6E76))
                        }
                        box(-1.8f, 1.38f, -0.15f, 1.8f, 3.02f, 0.03f, dark)
                        box(-1.5f, 3.05f, -0.12f, 1.5f, 3.13f, 0.3f, dark)
                        box(-1.4f, 3.0f, 0.18f, 1.4f, 3.05f, 0.27f, Props.glow(if (world == World.NEON) c(0xFFFF5AD8) else c(0xFFFFF4D8)))
                    }
                    SIGN_BUOY -> {
                        // A buoy: a red float, half in the water, with a white band, a small cage
                        // holding the board and a light on top; under the sea, a chain to the floor.
                        val dark = c(0xFF34383E)
                        blob(-1.3f, -0.8f, -1.3f, 1.3f, 0.6f, 1.3f, c(0xFFD83A2E))
                        blob(-1.36f, 0.02f, -1.36f, 1.36f, 0.3f, 1.36f, c(0xFFF2F0EA))
                        for (x in floatArrayOf(-0.6f, 0.6f)) for (z in floatArrayOf(-0.5f, 0.4f)) tube(x, 0.45f, z, x * 0.5f, 1.5f, z * 0.3f - 0.04f, 0.06f, dark)
                        box(-1.75f, 1.45f, -0.12f, 1.75f, 2.95f, 0.04f, c(0xFFE8E4DA))
                        tube(0f, 2.95f, -0.04f, 0f, 3.25f, -0.04f, 0.05f, dark)
                        blob(-0.17f, 3.22f, -0.2f, 0.17f, 3.56f, 0.12f, Props.glow(c(0xFFFFD86A)))
                        if (world == World.REEF) tube(0f, -0.7f, 0f, 0f, -3.6f, 0f, 0.05f, dark)
                    }
                    SIGN_RAFT, SIGN_STONE -> {
                        // A small raft of logs (of black stone on the lava) with the sign on a post.
                        val log = if (signKind == SIGN_STONE) c(0xFF2E2A28) else c(0xFF7A5232)
                        val plank = if (signKind == SIGN_STONE) c(0xFF1E1A18) else c(0xFF5E3E24)
                        for (i in 0 until 5) {
                            val z = -1.0f + i * 0.5f
                            tube(-1.6f, 0.05f, z, 1.6f, 0.05f, z, 0.22f, log)
                        }
                        box(-1.3f, 0.24f, -1.2f, -1.0f, 0.33f, 1.2f, plank)
                        box(1.0f, 0.24f, -1.2f, 1.3f, 0.33f, 1.2f, plank)
                        tube(0f, 0.3f, -0.08f, 0f, 3.1f, -0.08f, 0.09f, plank)
                        tube(-0.9f, 0.3f, -0.7f, 0f, 1.5f, -0.1f, 0.05f, plank)
                        tube(0.9f, 0.3f, -0.7f, 0f, 1.5f, -0.1f, 0.05f, plank)
                        box(-1.75f, 1.45f, -0.12f, 1.75f, 2.95f, 0.04f, if (signKind == SIGN_STONE) c(0xFF5A4038) else c(0xFF8A5A34))
                    }
                    SIGN_BEACON -> {
                        // In space: a panel floating over the ground, its edges and a light under it glowing.
                        val edge = Props.glow(c(0xFF8AE6FF))
                        box(-1.8f, 1.4f, -0.14f, 1.8f, 3.0f, 0.03f, c(0xFF2A2740))
                        tube(-1.85f, 1.37f, -0.05f, 1.85f, 1.37f, -0.05f, 0.05f, edge)
                        tube(-1.85f, 3.03f, -0.05f, 1.85f, 3.03f, -0.05f, 0.05f, edge)
                        tube(-1.85f, 1.37f, -0.05f, -1.85f, 3.03f, -0.05f, 0.05f, edge)
                        tube(1.85f, 1.37f, -0.05f, 1.85f, 3.03f, -0.05f, 0.05f, edge)
                        tube(0f, 0.85f, -0.05f, 0f, 1.37f, -0.05f, 0.04f, edge)
                        blob(-0.28f, 0.3f, -0.33f, 0.28f, 0.86f, 0.23f, Props.glow(c(0xFFCFF6FF)))
                        blob(-0.8f, 0.55f, -0.85f, 0.8f, 0.61f, 0.75f, edge)
                    }
                    else -> {
                        tube(0f, -0.4f, -0.08f, 0f, 3.1f, -0.08f, 0.09f, c(0xFF5A3A22))
                        box(-1.75f, 1.45f, -0.12f, 1.75f, 2.95f, 0.04f, c(0xFF8A5A34))
                    }
                }
            }
        }.rig()
    }

    /** Where each board with the cover stands, as (z, side); none in the places or at the start and end. */
    private val covers: List<Pair<Float, Float>> = run {
        val out = ArrayList<Pair<Float, Float>>()
        // (Without the song's length, none: the land goes on without an end.)
        if (land.endZ == Float.MAX_VALUE) return@run out
        var z = 70f
        var k = 0
        while (z < land.endZ - WorldLand.ARRIVE - 20f) {
            val side = if (k % 2 == 0) 1f else -1f
            val x = Places.xAt(land, z, side * 5.2f)
            if (z > land.contEnd && Places.clearAt(land, land.places, x, z, side * 5.2f) && dry(z, side * 5.2f)) out += z to side
            z += coverEvery
            k++
        }
        out
    }

    /** Whether a board at row [z], [across] from the way's middle, stands on dry ground (under the sea all is water). */
    private fun dry(z: Float, across: Float): Boolean {
        if (land.lookAt(z).world == World.REEF) return true
        for (d in floatArrayOf(-1.6f, 0f, 1.6f)) {
            val x = Places.xAt(land, z + d, across)
            if (land.heightAt(x, z + d) < WorldLand.WATER + 0.3f) return false
        }
        return true
    }

    /**
     * Where the sign with the next song stands (row, side): before the end, on dry ground by the
     * way; where the way goes on the water (the iceberg, the canoe), or no dry ground is near, on
     * the water beside it, floating (see [signKind]).
     */
    private val signAt: Pair<Float, Float> = run {
        val base = land.endZ - WorldLand.ARRIVE / 2 - 8f
        if (land.endZ == Float.MAX_VALUE) return@run base to 1f
        val onWater = land.look.traveller == com.sadurni.attacca.diorama.Traveller.ICEBERG || land.look.traveller == com.sadurni.attacca.diorama.Traveller.CANOE
        if (!onWater) {
            var d = 0f
            while (d <= 60f) {
                for (side in floatArrayOf(1f, -1f)) {
                    val z = base - d
                    if (dry(z, side * 3.1f) && Places.clearAt(land, land.places, Places.xAt(land, z, side * 3.1f), z, side * 3.1f)) return@run z to side
                }
                d += 2f
            }
        }
        for (side in floatArrayOf(1f, -1f)) {
            if (Places.clearAt(land, land.places, Places.xAt(land, base, side * 3.1f), base, side * 3.1f)) return@run base to side
        }
        base to 1f
    }
    private val signZ = signAt.first

    /**
     * What the sign stands on: in space a panel floating and glowing; under the sea a buoy; on
     * dry ground a wooden sign, in the cities a street one; on the water a buoy at sea, a small
     * raft on rivers and lakes, one of stone on the lava.
     */
    private val signKind: Int = run {
        val world = land.look.world
        val x = Places.xAt(land, signZ, signAt.second * 3.1f)
        val wet = land.heightAt(x, signZ) < WorldLand.WATER + 0.3f
        when {
            world == World.SPACE -> SIGN_BEACON
            world == World.REEF -> SIGN_BUOY
            !wet -> if (world == World.CITY || world == World.NEON) SIGN_STREET else SIGN_WOOD
            world == World.ICE || world == World.COAST || world == World.CITY || world == World.NEON -> SIGN_BUOY
            world == World.VOLCANO -> SIGN_STONE
            else -> SIGN_RAFT
        }
    }

    /** How the sign's face is painted (each screen paints it). */
    val signFace: SignFace get() = when (signKind) {
        SIGN_STREET -> SignFace.STREET
        SIGN_BUOY -> SignFace.BUOY
        SIGN_BEACON -> SignFace.SPACE
        else -> SignFace.WOOD
    }

    /** The sign's height now (it floats, it bobs), for the camera to go over it. */
    private var signY = Float.NaN

    /** Where the sign stands now: on the ground, or floating with the water (or over the ground, in space). */
    private fun signBase(nowMs: Long): FloatArray {
        val x = Places.xAt(land, signZ, signAt.second * 3.1f)
        val ground = land.heightAt(x, signZ)
        val yaw = land.headingAt(signZ) + PI.toFloat() + signAt.second * 0.45f
        val t = nowMs / 1000.0
        var pitch = 0f
        val y = when (signKind) {
            SIGN_BEACON -> maxOf(ground, WorldLand.WATER) + 1.1f + 0.2f * sin(t * 1.1).toFloat()
            SIGN_BUOY, SIGN_RAFT, SIGN_STONE -> {
                pitch = 0.05f * sin(t * 0.9).toFloat()
                // Under the sea, held a little over the floor by its chain; elsewhere on the water.
                if (land.look.world == World.REEF && ground < WorldLand.WATER - 4.5f) ground + 3.3f + 0.12f * sin(t * 0.7).toFloat()
                else maxOf(ground, WorldLand.WATER - 0.08f) + 0.07f * sin(t * 1.4).toFloat()
            }
            else -> ground
        }
        signY = y
        return Mat4.model(x, y, signZ, yaw, pitch)
    }

    /**
     * The figures and boards of this frame with the traveller at row [tz] (way height [ty]);
     * [peak] how far into the song's peak (0 … 1) and [peakZ] where it is (or null); [nextTitle]
     * whether there is a next song to show on the sign.
     */
    fun frame(tz: Float, ty: Float, nowMs: Long, playing: Boolean, peak: Float, peakZ: Float?, accent: Int, hasNext: Boolean, out: MutableList<Draw>) {
        billboards.clear()
        smoke.clear()
        Places.frame(land, land.places, tz, nowMs, accent, out, smoke)
        life.frame(tz, ty, nowMs, playing, out, smoke)
        festivities.frame(tz, nowMs, festivity, kings, vikram, out)
        // The boards with the cover by the way, turned a little towards it (facing who comes along).
        for ((z, side) in covers) {
            if (z < tz - 30f || z > tz + WorldRendererLimits.FAR) continue
            val x = Places.xAt(land, z, side * 5.2f)
            val base = Mat4.model(x, land.heightAt(x, z), z, land.headingAt(z) + PI.toFloat() + side * 0.35f)
            out += Draw(frameRig, base, frameRig.pose())
            billboards += Billboard(Places.corners(base, -1.5f, 1.6f, 1.5f, 4.6f, 0.08f), Billboard.COVER)
        }
        // The big screen in a neon city shows the cover too.
        for (p in land.places) if (p.kind == PlaceKind.SCREEN && p.mid > tz - 30f && p.mid < tz + WorldRendererLimits.FAR) {
            billboards += Billboard(Places.screenFace(land, p), Billboard.COVER)
        }
        // The sign with the next song, before the end.
        if (hasNext && signZ > tz - 20f && signZ < tz + WorldRendererLimits.FAR && land.endZ < Float.MAX_VALUE) {
            val base = signBase(nowMs)
            out += Draw(signRig, base, signPose)
            billboards += Billboard(Places.corners(base, -1.62f, 1.55f, 1.62f, 2.85f, 0.06f), Billboard.NEXT)
        }
        // The desert's peak: a great pyramid rises from the sand beside the way, ahead, and stays
        // where it is (seen as the camera comes round to it, not carried along in the sky).
        if (land.look.world == World.DESERT && peakZ != null) {
            pyramidRise = maxOf(pyramidRise, peak)
            if (pyramidRise > 0.01f) {
                val (px, pz, top) = pyramidSpot(peakZ)
                val rise = pyramidRise * pyramidRise * (3 - 2 * pyramidRise)
                val base = top - 7.1f * 5f - (1 - rise) * 48f
                out += Draw(Props.peakPyramid, Mat4.model(px, base, pz, 0.6f, s = 5f), pyramidPose)
                // A glint on its tip, turned to the camera, twinkling and swelling with the peak.
                if (rise > 0.6f) {
                    val tipY = base + 7.1f * 5f
                    val camX = Places.xAt(land, tz - 8f, 0f)
                    val face = kotlin.math.atan2(camX - px, (tz - 8f) - pz)
                    val twinkle = 0.75f + 0.25f * kotlin.math.sin(nowMs / 380.0).toFloat() + 0.12f * kotlin.math.sin(nowMs / 97.0).toFloat()
                    val size = 9f * ((rise - 0.6f) / 0.4f) * twinkle * (0.8f + 0.4f * peak)
                    out += Draw(Props.peakSpark, Mat4.model(px, tipY, pz, face, s = size), sparkPose)
                }
            }
        }
    }

    private val signPose by lazy { signRig.pose() }

    private var pyramidAt: Pair<Float, FloatArray>? = null

    /** The nearest board ahead in sight (the next song's sign, a cover), its middle (x, y, z), or null. */
    fun boardSight(tz: Float): FloatArray? {
        var best: FloatArray? = null
        for (b in billboards) {
            val c = b.corners
            val z = (c[2] + c[5] + c[8] + c[11]) / 4f
            if (z < tz + 4f || z > tz + 45f || (best != null && z > best[2])) continue
            best = floatArrayOf((c[0] + c[3] + c[6] + c[9]) / 4f, (c[1] + c[4] + c[7] + c[10]) / 4f, z)
        }
        return best
    }

    /** What the song's peak shows on the land (the desert's pyramid, a little under its tip), or null: the sky's show. */
    fun peakSight(): FloatArray? {
        val at = pyramidAt?.second ?: return null
        if (pyramidRise < 0.01f) return null
        return floatArrayOf(at[0], at[2] - 8f - 22f * (1 - pyramidRise), at[1])
    }

    /**
     * Where the desert's peak pyramid stands for a peak at row [peakZ]: well back from the way, in
     * the background, with nothing of its base on the way however it winds; found once and kept,
     * so it stays where it is. The land is not drawn that far out, so its height is taken from what
     * is seen from the way: its tip a little over the hills before it, never so high that it leaves
     * the picture. Gives its x, z and the height of its tip.
     */
    private fun pyramidSpot(peakZ: Float): FloatArray {
        pyramidAt?.let { if (it.first == peakZ) return it.second }
        val turn = if ((land.centerAt(peakZ + 40f) - land.centerAt(peakZ + 20f)) > 0) -1f else 1f
        // The base is 60 wide (turned): clear of the way within its whole round, with room to spare.
        val reach = 44f
        fun clear(x: Float, z: Float): Boolean {
            for (ring in floatArrayOf(0f, reach * 0.5f, reach)) for (k in 0 until 16) {
                val a = k * 0.3927f
                val qx = x + cos(a) * ring
                val qz = z + sin(a) * ring
                if (abs(land.acrossAt(qx, qz)) < WorldLand.PATH_HALF + 6f) return false
            }
            return true
        }
        // How steeply the hills rise before (x, z), seen from the way about the peak.
        fun hills(x: Float, z: Float): Float {
            var most = 0f
            for (from in floatArrayOf(peakZ - 10f, peakZ, peakZ + 12f)) {
                val eyeX = land.centerAt(from)
                val eyeY = land.pathAt(from) + 3f
                val far = kotlin.math.hypot(x - eyeX, z - from)
                var s = 10f
                while (s < far) {
                    val qx = eyeX + (x - eyeX) * s / far
                    if (abs(qx) > WorldLand.HALF_WIDTH) break
                    most = maxOf(most, (land.heightAt(qx, from + (z - from) * s / far) - eyeY) / s)
                    s += 3f
                }
            }
            return most
        }
        // Where the hills before it are lowest, about there: nearest and on the bend's outside if all are alike.
        var x = 0f
        var pz = peakZ + 40f
        var before = Float.MAX_VALUE
        var least = Float.MAX_VALUE
        for (ahead in floatArrayOf(40f, 58f, 24f, 74f)) for (side in floatArrayOf(turn, -turn)) {
            var d = 100f
            while (d <= 175f && !clear(land.centerAt(peakZ + ahead) + side * d, peakZ + ahead)) d += 10f
            val cx = land.centerAt(peakZ + ahead) + side * d
            val h = hills(cx, peakZ + ahead)
            val cost = maxOf(h, 0.16f) + (if (side == turn) 0f else 0.03f) + abs(ahead - 40f) * 0.001f + (d - 100f) * 0.001f
            if (cost < least) { least = cost; before = h; x = cx; pz = peakZ + ahead }
        }
        val up = (before + 0.07f).coerceIn(0.26f, 0.44f)
        val at = floatArrayOf(x, pz, land.pathAt(peakZ) + 3f + up * kotlin.math.hypot(x - land.centerAt(peakZ), pz - peakZ))
        pyramidAt = peakZ to at
        return at
    }

    /**
     * Whether the camera should follow close behind for a tunnel at the traveller's row [z]: a few
     * rows before its mouth (so it is already close and low as they go in, not hidden by the rock
     * above the mouth) until a few after it comes out (so it leaves the tunnel too before it opens up).
     */
    fun tunnelNear(z: Float): Boolean = land.places.any { it.kind == PlaceKind.TUNNEL && z > it.z0 - 14f && z < it.z1 + 9f }

    /** Whether row [z] is in a tunnel (the traveller lights a torch; the camera comes close). */
    fun tunnelAt(z: Float): Boolean = Places.tunnelAt(land.places, z) != null

    /** How far inside a tunnel row [z] is (0 out … 1 well in): for the dark there. */
    fun tunnelDepth(z: Float): Float {
        val p = Places.tunnelAt(land.places, z) ?: return 0f
        val d = minOf(z - p.z0, p.z1 - z)
        return (d / 5f).coerceIn(0f, 1f)
    }

    /** How high the camera may be at ([x], [z]): under a tunnel's roof, else no limit. */
    fun ceilingAt(x: Float, z: Float): Float {
        var ceiling = Float.POSITIVE_INFINITY
        val across = abs(land.acrossAt(x, z))
        Places.tunnelAt(land.places, z)?.let { if (across <= Places.TUNNEL_R + 0.5f) ceiling = land.pathAt(z) + Places.TUNNEL_R - 0.6f }
        for (p in land.places) {
            val dz = abs(z - p.mid)
            if (dz > 9f) continue
            // Under an arch over the way (or the high bridge over a river), never through it: lower
            // as it comes near, so the eye slips under its curve.
            val under = when (p.kind) {
                PlaceKind.ARCH -> {
                    val r = 8.6f
                    if (across >= r) continue
                    val up = kotlin.math.sqrt(r * r - across * across)
                    land.pathAt(p.mid) + up * 1.05f - (1.35f + 0.9f * (1f - up / r)) - 0.9f
                }
                PlaceKind.OVERPASS -> if (across < 17.5f) WorldLand.WATER + 9.3f else continue
                else -> continue
            }
            ceiling = minOf(ceiling, under + (dz - 2.8f).coerceAtLeast(0f) * 1.6f)
        }
        return ceiling
    }

    /** The top of a place's solid part near ([x], [z]) (for the camera), or minus infinity. */
    fun topNear(x: Float, z: Float): Float {
        var top = Places.topNear(land, land.places, x, z)
        // The boards with the cover and the sign: the camera goes over them, never through.
        for ((bz, side) in covers) {
            if (abs(z - bz) > 3f) continue
            val bx = Places.xAt(land, bz, side * 5.2f)
            if (kotlin.math.hypot(x - bx, z - bz) < 2.6f) top = maxOf(top, land.heightAt(bx, bz) + 5f)
        }
        if (abs(z - signZ) < 3f && land.endZ < Float.MAX_VALUE) {
            val sx = Places.xAt(land, signZ, signAt.second * 3.1f)
            val y = if (signY.isNaN()) land.heightAt(sx, signZ) else signY
            if (kotlin.math.hypot(x - sx, z - signZ) < 2.6f) top = maxOf(top, y + 3.6f)
        }
        return top
    }

    /** Something to turn to as it is passed (a big wheel, a rocket, a train, a pyramid…), or null. */
    fun sight(tz: Float): FloatArray? = Places.sight(land, land.places, tz) ?: life.sight() ?: Props.sight(land, tz)

    /** Whether it is dark at row [z] for a night of [night] (0 … 1): a light comes out. */
    fun darkAt(z: Float, night: Float): Boolean = night > 0.55f || land.lookAt(z).world == World.VOLCANO

    companion object {
        /** Rows from the song's start to row index, for the chunks (kept here for both screens). */
        fun chunkOf(z: Float) = floor(z / LandMesher.CHUNK).toInt()
        private const val SIGN_WOOD = 0
        private const val SIGN_STREET = 1
        private const val SIGN_BUOY = 2
        private const val SIGN_RAFT = 3
        private const val SIGN_STONE = 4
        private const val SIGN_BEACON = 5
    }
}
