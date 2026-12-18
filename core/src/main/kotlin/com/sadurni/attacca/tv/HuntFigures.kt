package com.sadurni.attacca.tv

import com.sadurni.attacca.diorama.Traveller
import com.sadurni.attacca.diorama.World
import com.sadurni.attacca.world.FloatList
import com.sadurni.attacca.world.GLOW
import com.sadurni.attacca.world.Material
import com.sadurni.attacca.world.Pose
import com.sadurni.attacca.world.Rig
import com.sadurni.attacca.world.RigBuilder
import com.sadurni.attacca.world.blob
import com.sadurni.attacca.world.box
import com.sadurni.attacca.world.made
import com.sadurni.attacca.world.tri
import com.sadurni.attacca.world.tube
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * The figures of the game in Attacca World ([TvHunt]): the creatures of each world, rounded as the
 * World's own figures are (the same blobs and bars, bones and poses), the weapons held before the
 * eyes, and the small things (first-aid kits, crates and barrels, the ways' signs, sparks, shots).
 */
object HuntFigures {

    /** How a creature is made, and so how it moves. */
    enum class Plan { HUMANOID, BEAST, FLYER, CRAWLER, FLOATER, SWIMMER }

    /**
     * One kind of creature: its [plan], its colours ([body], [skin] or second colour, [eyes] glowing),
     * what it wears or has ([extra], see [makeCreature]), how big, and whether it is somewhat see-through.
     */
    class Kind(val name: String, val plan: Plan, val body: Int, val skin: Int, val eyes: Int, val extra: Int = 0, val size: Float = 1f, val alpha: Float = 1f)

    // What a creature has besides its body.
    const val NONE = 0
    const val HAT = 1
    const val HORNS = 2
    const val HELMET = 3
    const val WRAPS = 4
    const val CRACKS = 5
    const val BOXY = 6
    const val FUR = 7
    const val SCALES = 8
    const val CROWN = 9

    /** Each world's creatures: the walker, the runner, the one that leaps out, and the boss. */
    fun kindsOf(world: World): Array<Kind> = when (world) {
        World.CASTLE -> arrayOf(
            Kind("skeleton", Plan.HUMANOID, 0xFFDCD6C4.toInt(), 0xFFEDE7D6.toInt(), 0xFFFF5030.toInt(), HELMET),
            Kind("bat", Plan.FLYER, 0xFF3A2E3A.toInt(), 0xFF5A4656.toInt(), 0xFFFF3A2A.toInt()),
            Kind("ghost", Plan.FLOATER, 0xFFE8EEF6.toInt(), 0xFFCAD6E4.toInt(), 0xFF40C8FF.toInt(), alpha = 0.8f),
            Kind("knight", Plan.HUMANOID, 0xFF6E747E.toInt(), 0xFF9AA2AE.toInt(), 0xFFFF4020.toInt(), HELMET, 2.4f),
        )
        World.CITY -> arrayOf(
            Kind("zombie", Plan.HUMANOID, 0xFF4E5A7A.toInt(), 0xFF8DB07A.toInt(), 0xFFFFE040.toInt()),
            Kind("hound", Plan.BEAST, 0xFF5E5650.toInt(), 0xFF8A7E72.toInt(), 0xFFFF4030.toInt()),
            Kind("leaper", Plan.HUMANOID, 0xFF7A4A3E.toInt(), 0xFF9CB88A.toInt(), 0xFFFFE040.toInt()),
            Kind("brute", Plan.HUMANOID, 0xFF3E4A62.toInt(), 0xFF7FA06C.toInt(), 0xFFFF3020.toInt(), size = 2.5f),
        )
        World.NEON -> arrayOf(
            Kind("robot", Plan.HUMANOID, 0xFF8C96A6.toInt(), 0xFF5C6676.toInt(), 0xFF30F0FF.toInt(), BOXY),
            Kind("drone", Plan.FLYER, 0xFF4C5668.toInt(), 0xFF8C96A6.toInt(), 0xFFFF30C0.toInt(), BOXY),
            Kind("crawler", Plan.CRAWLER, 0xFF3C4656.toInt(), 0xFF7C8696.toInt(), 0xFF30FF90.toInt(), BOXY),
            Kind("mech", Plan.HUMANOID, 0xFF6C7686.toInt(), 0xFF3C4656.toInt(), 0xFFFF2080.toInt(), BOXY, 2.6f),
        )
        World.COAST -> arrayOf(
            Kind("pirate", Plan.HUMANOID, 0xFF3A4A6A.toInt(), 0xFFE6DEC8.toInt(), 0xFF40FF80.toInt(), HAT),
            Kind("crab", Plan.CRAWLER, 0xFFD0503A.toInt(), 0xFFE88060.toInt(), 0xFF101010.toInt()),
            Kind("eel", Plan.SWIMMER, 0xFF4A6A5A.toInt(), 0xFF8AA890.toInt(), 0xFFFFE060.toInt()),
            Kind("giant crab", Plan.CRAWLER, 0xFFB8402E.toInt(), 0xFFE07050.toInt(), 0xFFFFE060.toInt(), size = 2.6f),
        )
        World.MEADOW -> arrayOf(
            Kind("scarecrow", Plan.HUMANOID, 0xFF6A5A3A.toInt(), 0xFFE0C070.toInt(), 0xFFFF8020.toInt(), HAT),
            Kind("wolf", Plan.BEAST, 0xFF6E6A66.toInt(), 0xFFA8A29A.toInt(), 0xFFFFD040.toInt(), FUR),
            Kind("goblin", Plan.HUMANOID, 0xFF5A4A30.toInt(), 0xFF7AB050.toInt(), 0xFFFFE040.toInt(), size = 0.75f),
            Kind("straw giant", Plan.HUMANOID, 0xFF5A4A2A.toInt(), 0xFFD8B060.toInt(), 0xFFFF6010.toInt(), HAT, 2.6f),
        )
        World.ICE -> arrayOf(
            Kind("yeti", Plan.HUMANOID, 0xFFEEF2F6.toInt(), 0xFF9AB0C8.toInt(), 0xFF2080FF.toInt(), FUR, 1.25f),
            Kind("snow wolf", Plan.BEAST, 0xFFE4EAF0.toInt(), 0xFFB8C6D4.toInt(), 0xFF40B0FF.toInt(), FUR),
            Kind("ice bat", Plan.FLYER, 0xFF9CC4E0.toInt(), 0xFFD8ECF8.toInt(), 0xFF2060FF.toInt()),
            Kind("great yeti", Plan.HUMANOID, 0xFFF2F6FA.toInt(), 0xFF8CA4BE.toInt(), 0xFF1060FF.toInt(), FUR, 2.7f),
        )
        World.SPACE -> arrayOf(
            Kind("blob", Plan.FLOATER, 0xFF6CD060.toInt(), 0xFF9CF090.toInt(), 0xFFFF40FF.toInt(), alpha = 0.9f),
            Kind("saucer", Plan.FLYER, 0xFF9CA4B4.toInt(), 0xFF60E0FF.toInt(), 0xFF60FF60.toInt(), BOXY),
            Kind("bug", Plan.CRAWLER, 0xFF7A50B0.toInt(), 0xFFB090E0.toInt(), 0xFF40FF60.toInt()),
            Kind("mother", Plan.FLOATER, 0xFF50B048.toInt(), 0xFF90E880.toInt(), 0xFFFF30E0.toInt(), size = 2.8f, alpha = 0.9f),
        )
        World.DESERT -> arrayOf(
            Kind("mummy", Plan.HUMANOID, 0xFFD8CCA8.toInt(), 0xFFC8B890.toInt(), 0xFF40FF70.toInt(), WRAPS),
            Kind("scorpion", Plan.CRAWLER, 0xFF8A5A2A.toInt(), 0xFFB07A3A.toInt(), 0xFFFF3020.toInt()),
            Kind("vulture", Plan.FLYER, 0xFF3A2E26.toInt(), 0xFFC89070.toInt(), 0xFFFFC020.toInt()),
            Kind("pharaoh", Plan.HUMANOID, 0xFFD8CCA8.toInt(), 0xFFE0B030.toInt(), 0xFF30FF60.toInt(), CROWN, 2.6f),
        )
        World.WALL -> arrayOf(
            Kind("warrior", Plan.HUMANOID, 0xFF9A3A2A.toInt(), 0xFFC89870.toInt(), 0xFFFFC020.toInt(), HELMET),
            Kind("wild dog", Plan.BEAST, 0xFF8A6A4A.toInt(), 0xFFB89A7A.toInt(), 0xFFFF6020.toInt()),
            Kind("kite", Plan.FLYER, 0xFFC03030.toInt(), 0xFFE8C040.toInt(), 0xFFFFE060.toInt()),
            Kind("clay giant", Plan.HUMANOID, 0xFFA8704A.toInt(), 0xFFC08A60.toInt(), 0xFFFF8020.toInt(), HELMET, 2.6f),
        )
        World.JUNGLE -> arrayOf(
            Kind("ape", Plan.HUMANOID, 0xFF4A3A2E.toInt(), 0xFF8A6A50.toInt(), 0xFFFFC030.toInt(), FUR, 1.15f),
            Kind("spider", Plan.CRAWLER, 0xFF2A2A2E.toInt(), 0xFFC05030.toInt(), 0xFFFF3030.toInt()),
            Kind("bat", Plan.FLYER, 0xFF3A3030.toInt(), 0xFF6A5048.toInt(), 0xFFFFA020.toInt()),
            Kind("king ape", Plan.HUMANOID, 0xFF3A2C22.toInt(), 0xFF7A5C44.toInt(), 0xFFFF6010.toInt(), FUR, 2.7f),
        )
        World.AMAZON -> arrayOf(
            Kind("fish-man", Plan.HUMANOID, 0xFF3A6A4A.toInt(), 0xFF6AA070.toInt(), 0xFFFFE040.toInt(), SCALES),
            Kind("piranha", Plan.SWIMMER, 0xFF8A4A3A.toInt(), 0xFFE05A40.toInt(), 0xFFFFE040.toInt()),
            Kind("frog", Plan.CRAWLER, 0xFF4AA040.toInt(), 0xFFE0C040.toInt(), 0xFFFF2020.toInt()),
            Kind("river beast", Plan.SWIMMER, 0xFF3A5A3A.toInt(), 0xFF6A8A5A.toInt(), 0xFFFFE040.toInt(), SCALES, 2.8f),
        )
        World.CANYON -> arrayOf(
            Kind("outlaw", Plan.HUMANOID, 0xFF6A4A2E.toInt(), 0xFFE8E0CC.toInt(), 0xFFFF3020.toInt(), HAT),
            Kind("coyote", Plan.BEAST, 0xFFA8784A.toInt(), 0xFFD0B08A.toInt(), 0xFFFFD040.toInt()),
            Kind("buzzard", Plan.FLYER, 0xFF2E2622.toInt(), 0xFFC86A5A.toInt(), 0xFFFFC020.toInt()),
            Kind("bone giant", Plan.HUMANOID, 0xFF5A3A22.toInt(), 0xFFEAE2CE.toInt(), 0xFFFF2010.toInt(), HAT, 2.6f),
        )
        World.JAPAN -> arrayOf(
            Kind("oni", Plan.HUMANOID, 0xFF3A3A5A.toInt(), 0xFFD04A3A.toInt(), 0xFFFFE040.toInt(), HORNS),
            Kind("fox", Plan.BEAST, 0xFFF0EAE0.toInt(), 0xFFE07A30.toInt(), 0xFFFF4060.toInt()),
            Kind("lantern", Plan.FLOATER, 0xFFE05030.toInt(), 0xFFF0C060.toInt(), 0xFFFFF0A0.toInt(), alpha = 0.92f),
            Kind("great oni", Plan.HUMANOID, 0xFF2A2A4A.toInt(), 0xFF3A60C0.toInt(), 0xFFFFE040.toInt(), HORNS, 2.7f),
        )
        World.REEF -> arrayOf(
            Kind("shark", Plan.SWIMMER, 0xFF6A7A8A.toInt(), 0xFFD8DEE4.toInt(), 0xFF101010.toInt()),
            Kind("barracuda", Plan.SWIMMER, 0xFF8A9AA0.toInt(), 0xFFC8D4D8.toInt(), 0xFFFFE040.toInt(), size = 0.7f),
            Kind("jellyfish", Plan.FLOATER, 0xFFE070D0.toInt(), 0xFFF0A0E8.toInt(), 0xFF60F0FF.toInt(), alpha = 0.75f),
            Kind("octopus", Plan.FLOATER, 0xFFB04A3A.toInt(), 0xFFE07A60.toInt(), 0xFFFFE040.toInt(), size = 2.8f),
        )
        World.VOLCANO -> arrayOf(
            Kind("golem", Plan.HUMANOID, 0xFF3A3230.toInt(), 0xFF5A4C46.toInt(), 0xFFFF7010.toInt(), CRACKS, 1.15f),
            Kind("hellhound", Plan.BEAST, 0xFF2A2220.toInt(), 0xFF6A3020.toInt(), 0xFFFF6010.toInt(), CRACKS),
            Kind("imp", Plan.FLYER, 0xFFB03A20.toInt(), 0xFFE06030.toInt(), 0xFFFFE040.toInt(), HORNS),
            Kind("lava giant", Plan.HUMANOID, 0xFF2E2826.toInt(), 0xFF4A3E3A.toInt(), 0xFFFF5000.toInt(), CRACKS, 2.7f),
        )
    }

    // The bones each plan has (see the pose in [pose]).
    const val BODY = 0
    const val HEAD = 1
    const val ARM_L = 2
    const val ARM_R = 3
    const val LEG_L = 4
    const val LEG_R = 5
    const val LEG_3 = 6
    const val LEG_4 = 7
    const val LEG_5 = 8
    const val LEG_6 = 9

    private val rigs = HashMap<Kind, Rig>()

    /** The rig of [kind] (made once). */
    fun rigOf(kind: Kind): Rig = synchronized(rigs) { rigs.getOrPut(kind) { makeCreature(kind) } }

    private fun glow(c: Int) = (c and 0xFFFFFF) or GLOW
    private fun darker(c: Int, k: Float): Int {
        val r = (((c shr 16) and 0xFF) * k).toInt().coerceIn(0, 255)
        val g = (((c shr 8) and 0xFF) * k).toInt().coerceIn(0, 255)
        val b = ((c and 0xFF) * k).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Two glowing eyes at height [y], [apart], at [z] ahead, of radius [r]. */
    private fun FloatList.eyes(y: Float, apart: Float, z: Float, r: Float, c: Int) {
        blob(-apart - r, y - r, z - r, -apart + r, y + r, z + r, glow(c), 8, 6)
        blob(apart - r, y - r, z - r, apart + r, y + r, z + r, glow(c), 8, 6)
    }

    private fun makeCreature(k: Kind): Rig {
        val s = k.size
        val b = RigBuilder()
        val metal = k.extra == BOXY
        b.material = when (k.extra) { FUR -> Material.FUR; BOXY -> Material.METAL; SCALES -> Material.PAINT; else -> Material.MATTE }
        val a = k.alpha
        when (k.plan) {
            Plan.HUMANOID -> {
                b.bone(-1, 0f, 0.9f * s, 0f, a) {
                    if (metal) box(-0.27f * s, 0.85f * s, -0.17f * s, 0.27f * s, 1.5f * s, 0.17f * s, k.body)
                    else blob(-0.27f * s, 0.84f * s, -0.17f * s, 0.27f * s, 1.52f * s, 0.18f * s, k.body)
                    if (k.extra == WRAPS) for (i in 0 until 4) hoopY(0f, (0.92f + i * 0.15f) * s, 0f, 0.25f * s, 0.025f * s, darker(k.skin, 0.85f))
                    if (k.extra == CRACKS) for (i in 0 until 5) {
                        val y = (0.95f + i * 0.12f) * s
                        val x = (if (i % 2 == 0) -0.1f else 0.08f) * s
                        blob(x - 0.06f * s, y - 0.02f * s, 0.12f * s, x + 0.06f * s, y + 0.02f * s, 0.2f * s, glow(k.eyes), 6, 4)
                    }
                    if (metal) blob(-0.08f * s, 1.25f * s, 0.15f * s, 0.08f * s, 1.38f * s, 0.2f * s, glow(k.eyes), 8, 4)
                }
                b.bone(BODY, 0f, 1.5f * s, 0f, a) {
                    if (metal) box(-0.17f * s, 1.5f * s, -0.16f * s, 0.17f * s, 1.84f * s, 0.16f * s, k.skin)
                    else blob(-0.18f * s, 1.48f * s, -0.17f * s, 0.18f * s, 1.86f * s, 0.18f * s, k.skin)
                    eyes(1.7f * s, 0.075f * s, 0.15f * s, 0.035f * s, k.eyes)
                    when (k.extra) {
                        HAT -> {
                            blob(-0.3f * s, 1.8f * s, -0.3f * s, 0.3f * s, 1.86f * s, 0.3f * s, darker(k.body, 0.6f), 14, 4)
                            blob(-0.16f * s, 1.8f * s, -0.16f * s, 0.16f * s, 2.02f * s, 0.16f * s, darker(k.body, 0.6f))
                        }
                        HORNS -> {
                            tube(-0.1f * s, 1.8f * s, 0f, -0.18f * s, 2.0f * s, 0.02f * s, 0.035f * s, 0xFFF0E8D8.toInt())
                            tube(0.1f * s, 1.8f * s, 0f, 0.18f * s, 2.0f * s, 0.02f * s, 0.035f * s, 0xFFF0E8D8.toInt())
                        }
                        HELMET -> made(Material.METAL) {
                            blob(-0.2f * s, 1.66f * s, -0.2f * s, 0.2f * s, 1.92f * s, 0.2f * s, darker(k.body, 0.75f))
                        }
                        CROWN -> made(Material.METAL) {
                            hoopY(0f, 1.86f * s, 0f, 0.15f * s, 0.03f * s, 0xFFE8B830.toInt())
                            for (i in 0 until 5) {
                                val t = i * 2 * PI.toFloat() / 5
                                val x = kotlin.math.cos(t) * 0.15f * s
                                val z = kotlin.math.sin(t) * 0.15f * s
                                blob(x - 0.025f * s, 1.86f * s, z - 0.025f * s, x + 0.025f * s, 1.98f * s, z + 0.025f * s, 0xFFE8B830.toInt(), 6, 4)
                            }
                        }
                        WRAPS -> for (i in 0 until 2) hoopY(0f, (1.56f + i * 0.17f) * s, 0f, 0.17f * s, 0.02f * s, darker(k.skin, 0.85f))
                    }
                }
                for (side in intArrayOf(-1, 1)) b.bone(BODY, side * 0.3f * s, 1.42f * s, 0f, a) {
                    tube(side * 0.3f * s, 1.42f * s, 0f, side * 0.33f * s, 0.95f * s, 0.04f * s, 0.075f * s, k.skin)
                    blob(side * 0.33f * s - 0.08f * s, 0.84f * s, -0.04f * s, side * 0.33f * s + 0.08f * s, 0.98f * s, 0.1f * s, darker(k.skin, 0.9f), 8, 6)
                }
                for (side in intArrayOf(-1, 1)) b.bone(-1, side * 0.13f * s, 0.9f * s, 0f, a) {
                    tube(side * 0.13f * s, 0.9f * s, 0f, side * 0.13f * s, 0.12f * s, 0f, 0.095f * s, darker(k.body, 0.8f))
                    blob(side * 0.13f * s - 0.1f * s, 0f, -0.08f * s, side * 0.13f * s + 0.1f * s, 0.13f * s, 0.2f * s, darker(k.body, 0.55f), 8, 6)
                }
            }
            Plan.BEAST -> {
                b.bone(-1, 0f, 0.7f * s, 0f, a) {
                    blob(-0.24f * s, 0.5f * s, -0.6f * s, 0.24f * s, 0.95f * s, 0.55f * s, k.body)
                    blob(-0.06f * s, 0.75f * s, -0.95f * s, 0.06f * s, 0.86f * s, -0.5f * s, k.body, 8, 4) // tail
                    if (k.extra == CRACKS) for (i in 0 until 4) blob(-0.05f * s, 0.92f * s, (-0.4f + i * 0.25f) * s, 0.05f * s, 0.98f * s, (-0.3f + i * 0.25f) * s, glow(k.eyes), 6, 4)
                }
                b.bone(BODY, 0f, 0.9f * s, 0.5f * s, a) {
                    blob(-0.19f * s, 0.78f * s, 0.42f * s, 0.19f * s, 1.12f * s, 0.8f * s, k.skin)
                    blob(-0.1f * s, 0.8f * s, 0.7f * s, 0.1f * s, 0.98f * s, 1.02f * s, darker(k.skin, 0.9f), 10, 6)
                    blob(-0.15f * s, 1.05f * s, 0.5f * s, -0.07f * s, 1.25f * s, 0.6f * s, k.skin, 6, 4)
                    blob(0.07f * s, 1.05f * s, 0.5f * s, 0.15f * s, 1.25f * s, 0.6f * s, k.skin, 6, 4)
                    eyes(1.0f * s, 0.085f * s, 0.78f * s, 0.032f * s, k.eyes)
                }
                b.bone(BODY, 0f, 0f, 0f, a) { } // (no arms)
                b.bone(BODY, 0f, 0f, 0f, a) { }
                val legs = arrayOf(floatArrayOf(-0.16f, 0.35f), floatArrayOf(0.16f, 0.35f), floatArrayOf(-0.16f, -0.4f), floatArrayOf(0.16f, -0.4f))
                for (l in legs) b.bone(BODY, l[0] * s, 0.62f * s, l[1] * s, a) {
                    tube(l[0] * s, 0.62f * s, l[1] * s, l[0] * s, 0.06f * s, l[1] * s + 0.03f * s, 0.07f * s, darker(k.body, 0.85f))
                }
            }
            Plan.FLYER -> {
                b.bone(-1, 0f, 0f, 0f, a) {
                    if (metal) {
                        blob(-0.45f * s, -0.08f * s, -0.45f * s, 0.45f * s, 0.12f * s, 0.45f * s, k.body, 16, 6)
                        blob(-0.2f * s, 0.05f * s, -0.2f * s, 0.2f * s, 0.32f * s, 0.2f * s, glow(k.skin), 10, 6)
                    } else blob(-0.16f * s, -0.2f * s, -0.3f * s, 0.16f * s, 0.18f * s, 0.25f * s, k.body)
                }
                b.bone(BODY, 0f, 0.05f * s, 0.25f * s, a) {
                    if (!metal) {
                        blob(-0.12f * s, -0.05f * s, 0.15f * s, 0.12f * s, 0.2f * s, 0.42f * s, k.body)
                        blob(-0.03f * s, -0.02f * s, 0.38f * s, 0.03f * s, 0.06f * s, 0.55f * s, k.skin, 6, 4) // beak or snout
                        if (k.extra == HORNS) {
                            tube(-0.06f * s, 0.17f * s, 0.25f * s, -0.1f * s, 0.3f * s, 0.22f * s, 0.02f * s, 0xFF2A1A10.toInt())
                            tube(0.06f * s, 0.17f * s, 0.25f * s, 0.1f * s, 0.3f * s, 0.22f * s, 0.02f * s, 0xFF2A1A10.toInt())
                        }
                    }
                    eyes(if (metal) 0.0f else 0.1f * s, 0.06f * s, if (metal) 0.44f * s else 0.4f * s, 0.03f * s, k.eyes)
                }
                for (side in intArrayOf(-1, 1)) b.bone(BODY, side * 0.12f * s, 0.05f * s, 0f, a) {
                    if (metal) {
                        tube(side * 0.4f * s, 0f, 0f, side * 0.7f * s, 0f, 0f, 0.03f * s, k.skin)
                        hoopY(side * 0.75f * s, 0.02f * s, 0f, 0.16f * s, 0.02f * s, glow(k.eyes))
                    } else blob(if (side < 0) -0.85f * s else 0.1f * s, -0.02f * s, -0.22f * s, if (side < 0) -0.1f * s else 0.85f * s, 0.04f * s, 0.18f * s, k.skin, 12, 4)
                }
            }
            Plan.CRAWLER -> {
                b.bone(-1, 0f, 0.35f * s, 0f, a) {
                    if (metal) box(-0.3f * s, 0.25f * s, -0.4f * s, 0.3f * s, 0.5f * s, 0.35f * s, k.body)
                    else blob(-0.34f * s, 0.2f * s, -0.42f * s, 0.34f * s, 0.55f * s, 0.38f * s, k.body)
                    if (k.name == "scorpion") {
                        tube(0f, 0.45f * s, -0.4f * s, 0f, 0.9f * s, -0.55f * s, 0.06f * s, k.body)
                        tube(0f, 0.9f * s, -0.55f * s, 0f, 1.05f * s, -0.25f * s, 0.05f * s, k.skin)
                        blob(-0.05f * s, 0.98f * s, -0.3f * s, 0.05f * s, 1.08f * s, -0.15f * s, glow(k.eyes), 6, 4)
                    }
                }
                b.bone(BODY, 0f, 0.4f * s, 0.35f * s, a) {
                    blob(-0.2f * s, 0.28f * s, 0.25f * s, 0.2f * s, 0.52f * s, 0.55f * s, k.skin)
                    eyes(0.5f * s, 0.09f * s, 0.5f * s, 0.035f * s, k.eyes)
                }
                // Two claws (the arms) and six legs.
                for (side in intArrayOf(-1, 1)) b.bone(BODY, side * 0.25f * s, 0.35f * s, 0.35f * s, a) {
                    tube(side * 0.25f * s, 0.35f * s, 0.35f * s, side * 0.42f * s, 0.4f * s, 0.75f * s, 0.06f * s, k.skin)
                    blob(side * 0.42f * s - 0.1f * s, 0.33f * s, 0.7f * s, side * 0.42f * s + 0.1f * s, 0.5f * s, 0.95f * s, k.body, 8, 6)
                }
                for (i in 0 until 6) {
                    val side = if (i % 2 == 0) -1 else 1
                    val z = (0.22f - (i / 2) * 0.25f) * s
                    b.bone(BODY, side * 0.3f * s, 0.35f * s, z, a) {
                        tube(side * 0.3f * s, 0.35f * s, z, side * 0.62f * s, 0.42f * s, z, 0.035f * s, darker(k.body, 0.8f))
                        tube(side * 0.62f * s, 0.42f * s, z, side * 0.75f * s, 0.02f * s, z, 0.03f * s, darker(k.body, 0.8f))
                    }
                }
            }
            Plan.FLOATER -> {
                b.bone(-1, 0f, 0f, 0f, a) {
                    if (k.name == "lantern") {
                        blob(-0.32f * s, -0.35f * s, -0.32f * s, 0.32f * s, 0.4f * s, 0.32f * s, glow(k.body), 14, 10)
                        hoopY(0f, 0.38f * s, 0f, 0.14f * s, 0.03f * s, 0xFF2A2020.toInt())
                        hoopY(0f, -0.33f * s, 0f, 0.14f * s, 0.03f * s, 0xFF2A2020.toInt())
                        blob(-0.2f * s, -0.12f * s, 0.24f * s, 0.2f * s, 0.0f * s, 0.34f * s, 0xFF2A1010.toInt(), 10, 4) // a mouth
                    } else blob(-0.35f * s, -0.2f * s, -0.35f * s, 0.35f * s, 0.45f * s, 0.35f * s, k.body)
                    eyes(0.18f * s, 0.11f * s, 0.3f * s, 0.05f * s, k.eyes)
                }
                b.bone(BODY, 0f, 0f, 0f, a) { }
                // Tentacles (or a ghost's ragged hem): six, swaying.
                for (i in 0 until 2) b.bone(BODY, 0f, 0f, 0f, a) { }
                for (i in 0 until 6) {
                    val t = i * 2 * PI.toFloat() / 6
                    val x = kotlin.math.cos(t) * 0.22f * s
                    val z = kotlin.math.sin(t) * 0.22f * s
                    b.bone(BODY, x, -0.15f * s, z, a * 0.95f) {
                        if (k.name == "lantern") tube(x * 0.3f, -0.35f * s, z * 0.3f, x * 0.3f, -0.42f * s, z * 0.3f, 0.02f * s, 0xFF2A2020.toInt())
                        else {
                            tube(x, -0.15f * s, z, x * 1.1f, -0.55f * s, z * 1.1f, 0.07f * s, k.skin)
                            tube(x * 1.1f, -0.55f * s, z * 1.1f, x * 0.9f, -0.85f * s, z * 0.9f, 0.05f * s, k.skin)
                        }
                    }
                }
            }
            Plan.SWIMMER -> {
                b.bone(-1, 0f, 0f, 0f, a) {
                    blob(-0.22f * s, -0.22f * s, -0.7f * s, 0.22f * s, 0.25f * s, 0.6f * s, k.body)
                    blob(-0.18f * s, -0.24f * s, -0.4f * s, 0.18f * s, -0.02f * s, 0.55f * s, k.skin, 12, 6) // belly
                    tri3(0f, 0.2f * s, -0.15f * s, 0f, 0.6f * s, -0.3f * s, 0f, 0.2f * s, 0.2f * s, darker(k.body, 0.85f)) // fin
                    if (k.extra == SCALES) for (i in 0 until 4) hoopZ(0f, 0f, (-0.4f + i * 0.25f) * s, 0.22f * s, 0.02f * s, darker(k.body, 0.75f))
                }
                b.bone(BODY, 0f, 0f, 0.5f * s, a) {
                    blob(-0.18f * s, -0.18f * s, 0.4f * s, 0.18f * s, 0.18f * s, 0.85f * s, k.body)
                    blob(-0.12f * s, -0.16f * s, 0.6f * s, 0.12f * s, -0.06f * s, 0.88f * s, 0xFF3A1A1A.toInt(), 10, 4) // jaws
                    eyes(0.08f * s, 0.14f * s, 0.7f * s, 0.035f * s, k.eyes)
                }
                b.bone(BODY, 0f, 0f, 0f, a) { }
                b.bone(BODY, 0f, 0f, 0f, a) { }
                b.bone(BODY, 0f, 0f, -0.65f * s, a) { // the tail
                    tri3(0f, 0f, -0.65f * s, 0f, 0.38f * s, -1.05f * s, 0f, -0.3f * s, -1.0f * s, darker(k.body, 0.85f))
                }
            }
        }
        return b.rig()
    }

    /** A ring of little blobs round the upright through (cx, cz), at height cy. */
    private fun FloatList.hoopY(cx: Float, cy: Float, cz: Float, radius: Float, r: Float, c: Int) {
        for (k in 0 until 18) {
            val a = 2 * PI * k / 18
            val x = cx + (kotlin.math.cos(a) * radius).toFloat()
            val z = cz + (kotlin.math.sin(a) * radius).toFloat()
            blob(x - r, cy - r * 0.8f, z - r, x + r, cy + r * 0.8f, z + r, c, 8, 5)
        }
    }

    /** The same round the forward line through (cx, cy), at cz. */
    private fun FloatList.hoopZ(cx: Float, cy: Float, cz: Float, radius: Float, r: Float, c: Int) {
        for (k in 0 until 18) {
            val a = 2 * PI * k / 18
            val x = cx + (kotlin.math.cos(a) * radius).toFloat()
            val y = cy + (kotlin.math.sin(a) * radius).toFloat()
            blob(x - r, y - r, cz - r * 0.8f, x + r, y + r, cz + r * 0.8f, c, 8, 5)
        }
    }

    /** A flat triangle seen from both sides. */
    private fun FloatList.tri3(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float, c: Int) {
        tri(ax, ay, az, bx, by, bz, cx, cy, cz, c)
        tri(ax, ay, az, cx, cy, cz, bx, by, bz, c)
    }

    /**
     * How a creature of [plan] stands at [t] seconds into its moving: walking ([moving] 0 … 1), its
     * [attack] (0 … 1, the blow), and how far gone it is ([dying] 0 … 1), into [p].
     */
    fun pose(plan: Plan, t: Float, moving: Float, attack: Float, dying: Float, p: Pose) {
        p.reset()
        val step = sin(t * 7f) * moving
        when (plan) {
            Plan.HUMANOID -> {
                p.pitch[LEG_L] = step * 0.6f
                p.pitch[LEG_R] = -step * 0.6f
                // Arms out before it, reaching; down hard in a blow.
                val reach = -1.35f + 0.12f * sin(t * 3.1f) + attack * 1.1f
                p.pitch[ARM_L] = reach + step * 0.15f
                p.pitch[ARM_R] = reach - step * 0.15f
                p.roll[ARM_L] = -0.1f
                p.roll[ARM_R] = 0.1f
                p.pitch[HEAD] = 0.15f * sin(t * 1.3f) - 0.25f * attack
                p.yaw[HEAD] = 0.25f * sin(t * 0.9f)
                p.roll[BODY] = 0.06f * sin(t * 3.5f) * moving
                p.pitch[BODY] = -0.2f * attack + dying * 1.4f
            }
            Plan.BEAST -> {
                p.pitch[LEG_L] = step * 0.7f
                p.pitch[LEG_R] = -step * 0.7f
                p.pitch[LEG_3] = -step * 0.7f
                p.pitch[LEG_4] = step * 0.7f
                p.pitch[HEAD] = 0.1f * sin(t * 2f) - 0.4f * attack
                p.roll[BODY] = dying * 1.5f
            }
            Plan.FLYER -> {
                val flap = sin(t * 14f)
                p.roll[ARM_L] = 0.6f * flap
                p.roll[ARM_R] = -0.6f * flap
                p.pitch[BODY] = 0.2f * attack + dying * 1.2f
                p.pitch[HEAD] = -0.3f * attack
            }
            Plan.CRAWLER -> {
                for (i in 0 until 6) {
                    val bone = LEG_L + i
                    if (bone < 10) p.yaw[bone] = sin(t * 12f + i * 1.7f) * 0.35f * moving
                }
                p.pitch[ARM_L] = -0.3f - 0.5f * attack + 0.1f * sin(t * 4f)
                p.pitch[ARM_R] = -0.3f - 0.5f * attack + 0.1f * sin(t * 4f + 1f)
                p.roll[BODY] = dying * 2.5f
            }
            Plan.FLOATER -> {
                for (i in 0 until 6) {
                    val bone = LEG_L + i
                    if (bone < 10) {
                        p.pitch[bone] = 0.35f * sin(t * 2.5f + i * 1.1f)
                        p.roll[bone] = 0.25f * sin(t * 2f + i * 0.7f)
                    }
                }
                p.pitch[BODY] = -0.25f * attack + dying * 0.8f
            }
            Plan.SWIMMER -> {
                p.yaw[LEG_L] = 0.6f * sin(t * 8f)
                p.yaw[BODY] = 0.12f * sin(t * 8f - 0.8f)
                p.pitch[HEAD] = -0.35f * attack
                p.roll[BODY] = dying * 3f
            }
        }
    }

    /** Where a creature of [kind] is best hit (height of its middle over its feet) and how big it is there. */
    fun middleOf(kind: Kind): Float = kind.size * when (kind.plan) {
        Plan.HUMANOID -> 1.2f
        Plan.BEAST -> 0.8f
        Plan.FLYER -> 0.05f
        Plan.CRAWLER -> 0.4f
        Plan.FLOATER -> 0.1f
        Plan.SWIMMER -> 0f
    }

    fun reachOf(kind: Kind): Float = kind.size * when (kind.plan) {
        Plan.HUMANOID -> 0.62f
        Plan.BEAST -> 0.6f
        Plan.FLYER -> 0.55f
        Plan.CRAWLER -> 0.6f
        Plan.FLOATER -> 0.5f
        Plan.SWIMMER -> 0.65f
    }

    // ---------- The weapons ----------

    /** What the player shoots with, by what carries them through the world. */
    enum class Weapon(val rounds: Int, val reloadMs: Long) {
        LASER(12, 900), TORPEDO(4, 1300), REVOLVER(6, 1000), RIFLE(5, 1200), HARPOON(3, 1200), PISTOL(8, 900), CROSSBOW(4, 1100), SNOWBALL(6, 800)
    }

    fun weaponOf(traveller: Traveller): Weapon = when (traveller) {
        Traveller.SHIP -> Weapon.LASER
        Traveller.SUBMARINE -> Weapon.TORPEDO
        Traveller.RIDER, Traveller.CYCLIST -> Weapon.REVOLVER
        Traveller.CAMEL, Traveller.ELEPHANT -> Weapon.RIFLE
        Traveller.CANOE -> Weapon.HARPOON
        Traveller.CAR -> Weapon.PISTOL
        Traveller.WALKER, Traveller.RUNNER -> Weapon.CROSSBOW
        Traveller.ICEBERG -> Weapon.SNOWBALL
    }

    private val weaponRigs = HashMap<Weapon, Rig>()

    /** The weapon, pointing along +z, its muzzle at [muzzleOf], made once. Bone 0 the whole, bone 1 what moves (hammer, string). */
    fun weaponRig(w: Weapon): Rig = synchronized(weaponRigs) { weaponRigs.getOrPut(w) { makeWeapon(w) } }

    /** How far ahead (+z) of the weapon's own place its muzzle is. */
    fun muzzleOf(w: Weapon): Float = when (w) {
        Weapon.LASER -> 0.42f
        Weapon.TORPEDO -> 0.5f
        Weapon.REVOLVER -> 0.3f
        Weapon.RIFLE -> 0.62f
        Weapon.HARPOON -> 0.66f
        Weapon.PISTOL -> 0.24f
        Weapon.CROSSBOW -> 0.4f
        Weapon.SNOWBALL -> 0.1f
    }

    private fun makeWeapon(w: Weapon): Rig {
        val b = RigBuilder()
        val steel = 0xFF4A4E56.toInt()
        val dark = 0xFF26282E.toInt()
        val wood = 0xFF7A4A28.toInt()
        val brass = 0xFFC8A040.toInt()
        val hand = 0xFFD8A888.toInt()
        val glove = 0xFF3A3A40.toInt()
        when (w) {
            Weapon.LASER -> {
                b.bone(-1, 0f, 0f, 0f) {
                    made(Material.PAINT) { blob(-0.06f, -0.06f, -0.2f, 0.06f, 0.06f, 0.35f, 0xFFE8ECF2.toInt(), 14, 8) }
                    made(Material.METAL) { tube(0f, 0f, 0.2f, 0f, 0f, 0.4f, 0.025f, steel) }
                    hoopZ(0f, 0f, 0.4f, 0.03f, 0.012f, glow(0xFF40E8FF.toInt()))
                    blob(-0.015f, 0.05f, -0.05f, 0.015f, 0.08f, 0.2f, glow(0xFF40E8FF.toInt()), 8, 4)
                    blob(-0.04f, -0.2f, -0.12f, 0.04f, -0.03f, -0.02f, glove, 8, 6)
                }
                b.bone(0, 0f, 0f, 0f) { }
            }
            Weapon.TORPEDO -> {
                b.bone(-1, 0f, 0f, 0f) {
                    made(Material.METAL) { tube(0f, 0f, -0.25f, 0f, 0f, 0.42f, 0.09f, 0xFF5A6A60.toInt()) }
                    hoopZ(0f, 0f, 0.44f, 0.095f, 0.02f, brass)
                    hoopZ(0f, 0f, 0.1f, 0.095f, 0.015f, brass)
                    blob(-0.05f, 0.08f, -0.05f, 0.05f, 0.14f, 0.08f, glow(0xFFFFB040.toInt()), 8, 4) // its lamp
                    blob(-0.05f, -0.24f, -0.15f, 0.05f, -0.06f, -0.03f, glove, 8, 6)
                }
                b.bone(0, 0f, 0f, 0.3f) { // the torpedo in it
                    blob(-0.06f, -0.06f, 0.2f, 0.06f, 0.06f, 0.46f, 0xFF8A9088.toInt(), 10, 6)
                }
            }
            Weapon.REVOLVER, Weapon.PISTOL -> {
                b.bone(-1, 0f, 0f, 0f) {
                    made(Material.METAL) {
                        if (w == Weapon.REVOLVER) {
                            tube(0f, 0f, 0f, 0f, 0f, 0.3f, 0.022f, steel)
                            blob(-0.04f, -0.04f, -0.04f, 0.04f, 0.04f, 0.08f, dark, 10, 6) // the cylinder
                        } else box(-0.025f, -0.03f, -0.05f, 0.025f, 0.03f, 0.24f, 0xFF8A9098.toInt())
                    }
                    made(Material.PAINT) {
                        if (w == Weapon.REVOLVER) blob(-0.03f, -0.16f, -0.12f, 0.03f, -0.01f, -0.02f, wood, 8, 6)
                        else box(-0.022f, -0.15f, -0.06f, 0.022f, -0.02f, 0.02f, steel)
                    }
                    blob(-0.05f, -0.2f, -0.13f, 0.05f, -0.04f, 0.0f, hand, 10, 6)
                    tube(0f, -0.15f, -0.07f, 0.02f, -0.3f, -0.25f, 0.05f, if (w == Weapon.REVOLVER) 0xFF6A4A30.toInt() else 0xFF4A5E8A.toInt())
                }
                b.bone(0, 0f, 0.03f, -0.05f) { // the hammer
                    made(Material.METAL) { box(-0.008f, 0.02f, -0.08f, 0.008f, 0.06f, -0.04f, steel) }
                }
            }
            Weapon.RIFLE -> {
                b.bone(-1, 0f, 0f, 0f) {
                    made(Material.METAL) { tube(0f, 0f, -0.1f, 0f, 0f, 0.62f, 0.018f, steel) }
                    made(Material.PAINT) {
                        blob(-0.035f, -0.06f, -0.45f, 0.035f, 0.02f, 0.1f, wood, 10, 6)
                        blob(-0.03f, -0.05f, 0.1f, 0.03f, 0.0f, 0.45f, wood, 8, 4)
                    }
                    hoopZ(0f, 0f, 0.3f, 0.025f, 0.008f, brass)
                    blob(-0.05f, -0.12f, -0.15f, 0.05f, -0.02f, -0.04f, hand, 10, 6)
                    blob(-0.045f, -0.08f, 0.22f, 0.045f, 0.0f, 0.34f, hand, 10, 6)
                }
                b.bone(0, 0f, 0.03f, -0.1f) { made(Material.METAL) { tube(0.03f, 0.02f, -0.12f, 0.06f, 0.02f, -0.1f, 0.012f, steel) } }
            }
            Weapon.HARPOON -> {
                b.bone(-1, 0f, 0f, 0f) {
                    made(Material.PAINT) { tube(0f, 0f, -0.3f, 0f, 0f, 0.3f, 0.035f, wood) }
                    blob(-0.05f, -0.1f, -0.2f, 0.05f, 0.0f, -0.08f, hand, 10, 6)
                    blob(-0.05f, -0.1f, 0.1f, 0.05f, 0.0f, 0.22f, hand, 10, 6)
                }
                b.bone(0, 0f, 0f, 0.2f) { // the harpoon, gone when shot
                    made(Material.METAL) {
                        tube(0f, 0.04f, 0.0f, 0f, 0.04f, 0.6f, 0.012f, steel)
                        tube(0f, 0.04f, 0.6f, 0f, 0.04f, 0.68f, 0.03f, steel)
                    }
                }
            }
            Weapon.CROSSBOW -> {
                b.bone(-1, 0f, 0f, 0f) {
                    made(Material.PAINT) { box(-0.025f, -0.03f, -0.25f, 0.025f, 0.02f, 0.35f, wood) }
                    made(Material.METAL) { tube(-0.3f, 0.0f, 0.3f, 0.3f, 0.0f, 0.3f, 0.015f, steel) }
                    blob(-0.05f, -0.12f, -0.15f, 0.05f, -0.02f, -0.04f, hand, 10, 6)
                }
                b.bone(0, 0f, 0.02f, 0.0f) { // the bolt and the string
                    tube(-0.29f, 0.02f, 0.3f, 0f, 0.02f, 0.02f, 0.004f, 0xFFE0E0D0.toInt())
                    tube(0.29f, 0.02f, 0.3f, 0f, 0.02f, 0.02f, 0.004f, 0xFFE0E0D0.toInt())
                    made(Material.METAL) { tube(0f, 0.035f, 0.02f, 0f, 0.035f, 0.4f, 0.01f, steel) }
                }
            }
            Weapon.SNOWBALL -> {
                b.bone(-1, 0f, 0f, 0f) {
                    made(Material.FUR) { blob(-0.07f, -0.2f, -0.12f, 0.07f, -0.02f, 0.06f, 0xFFB03A3A.toInt(), 10, 6) } // a mitten
                }
                b.bone(0, 0f, 0f, 0f) {
                    blob(-0.065f, -0.06f, 0.0f, 0.065f, 0.07f, 0.13f, 0xFFF4F8FC.toInt(), 12, 8)
                }
            }
        }
        return b.rig()
    }

    // ---------- Small things ----------

    /** A first-aid kit hanging in the air: a white box with a red cross, glowing a little. */
    val kit: Rig by lazy {
        RigBuilder().apply {
            bone(-1, 0f, 0f, 0f) {
                made(Material.PAINT) { box(-0.32f, -0.24f, -0.14f, 0.32f, 0.24f, 0.14f, 0xFFF4F4F0.toInt()) }
                for (zf in floatArrayOf(-0.15f, 0.15f)) {
                    box(-0.2f, -0.06f, zf - 0.005f, 0.2f, 0.06f, zf + 0.005f, glow(0xFFFF2A2A.toInt()))
                    box(-0.06f, -0.2f, zf - 0.005f, 0.06f, 0.2f, zf + 0.005f, glow(0xFFFF2A2A.toInt()))
                }
                hoopY(0f, 0.3f, 0f, 0.08f, 0.02f, 0xFF8A8A8A.toInt())
            }
        }.rig()
    }

    /** What stands by the way and breaks: a crate, a barrel, a red barrel (it goes up). */
    val crate: Rig by lazy {
        RigBuilder().apply {
            bone(-1, 0f, 0f, 0f) {
                made(Material.PAINT) { box(-0.45f, 0f, -0.45f, 0.45f, 0.9f, 0.45f, 0xFFA87848.toInt()) }
                for (y in floatArrayOf(0.12f, 0.78f)) box(-0.46f, y - 0.04f, -0.46f, 0.46f, y + 0.04f, 0.46f, 0xFF7A5230.toInt())
            }
        }.rig()
    }
    val barrel: Rig by lazy { barrelRig(0xFF6A5A3A.toInt(), 0) }
    val redBarrel: Rig by lazy { barrelRig(0xFFC02A20.toInt(), glow(0xFFFFE040.toInt())) }

    private fun barrelRig(c: Int, mark: Int): Rig = RigBuilder().apply {
        bone(-1, 0f, 0f, 0f) {
            made(Material.PAINT) { blob(-0.38f, 0f, -0.38f, 0.38f, 1.05f, 0.38f, c, 14, 8) }
            made(Material.METAL) { for (y in floatArrayOf(0.15f, 0.9f)) hoopY(0f, y, 0f, 0.37f, 0.025f, 0xFF4A4A4E.toInt()) }
            if (mark != 0) blob(-0.12f, 0.42f, 0.3f, 0.12f, 0.64f, 0.4f, mark, 8, 4)
        }
    }.rig()

    /** A sign of a way on (the game by bases): a post, a board and an arrow glowing in its colour. */
    fun signRig(kind: Int): Rig = synchronized(signs) {
        signs.getOrPut(kind) {
            val c = when (kind) { TvGame.CALMER -> 0xFF40A0FF.toInt(); TvGame.FIERCER -> 0xFFFF4030.toInt(); else -> 0xFFF0F0F0.toInt() }
            RigBuilder().apply {
                bone(-1, 0f, 0f, 0f) {
                    made(Material.PAINT) {
                        tube(0f, 0f, 0f, 0f, 2.2f, 0f, 0.07f, 0xFF7A5A3A.toInt())
                        box(-0.9f, 1.7f, -0.06f, 0.9f, 2.5f, 0.06f, 0xFF3A3A40.toInt())
                    }
                    // The arrow, pointing up: on along the way.
                    tri3(0f, 2.42f, 0.08f, -0.35f, 2.05f, 0.08f, 0.35f, 2.05f, 0.08f, glow(c))
                    box(-0.12f, 1.78f, 0.065f, 0.12f, 2.08f, 0.09f, glow(c))
                }
            }.rig()
        }
    }
    private val signs = HashMap<Int, Rig>()

    /** A spark or a bit: a small round glowing (or not) blob, made once for each colour. */
    fun bitRig(c: Int, glowing: Boolean): Rig = synchronized(bits) {
        bits.getOrPut(c * 2 + if (glowing) 1 else 0) {
            RigBuilder().apply { bone(-1, 0f, 0f, 0f) { blob(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f, if (glowing) glow(c) else c, 8, 6) } }.rig()
        }
    }
    private val bits = HashMap<Int, Rig>()

    /** A shot's light along its way: a glowing bar one long (+z), stretched to its length. */
    fun beamRig(c: Int): Rig = synchronized(beams) {
        beams.getOrPut(c) { RigBuilder().apply { bone(-1, 0f, 0f, 0f) { tube(0f, 0f, 0f, 0f, 0f, 1f, 0.5f, glow(c)) } }.rig() }
    }
    private val beams = HashMap<Int, Rig>()

    /** What a weapon's shot looks like: its colour, how fast it goes (0: at once, a beam). */
    fun shotColour(w: Weapon): Int = when (w) {
        Weapon.LASER -> 0xFF40F0FF.toInt()
        Weapon.TORPEDO -> 0xFFE0F0FF.toInt()
        Weapon.SNOWBALL -> 0xFFF4F8FC.toInt()
        Weapon.HARPOON, Weapon.CROSSBOW -> 0xFFD0C8B0.toInt()
        else -> 0xFFFFD070.toInt()
    }

    fun shotSpeed(w: Weapon): Float = when (w) {
        Weapon.LASER -> 0f
        Weapon.TORPEDO -> 28f
        Weapon.HARPOON -> 45f
        Weapon.CROSSBOW -> 55f
        Weapon.SNOWBALL -> 30f
        else -> 0f
    }

    internal fun wrapAngle(a: Float): Float {
        var d = a
        while (d > PI) d -= (2 * PI).toFloat()
        while (d < -PI) d += (2 * PI).toFloat()
        return d
    }

    internal fun near(a: Float, b: Float, d: Float) = abs(a - b) < d
}
