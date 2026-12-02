package com.sadurni.attacca.art

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A picture made into a stained-glass window: pieces of one colour each, cut along the picture's
 * own edges (smaller where it has detail, larger where it is plain), so that together, in solid
 * colours, they make the picture. Each song of a list paints a part: a few neighbouring pieces.
 *
 * [rings] are all the outlines (0 … 1 of the picture's width and height; an outer outline goes
 * clockwise on the picture, a hole in a piece the other way), [pieceRings] each piece's outlines
 * (its outer one first), [colours] each piece's colour (ARGB), [parts] each song's pieces, and
 * [regions] the parts as regions (their centres, boxes and which are neighbours) for reading
 * their tones and finding a way through them.
 */
class StainedGlass(
    val rings: List<List<Pair<Float, Float>>>,
    val pieceRings: List<List<Int>>,
    val colours: List<Int>,
    val parts: List<List<Int>>,
    val regions: PictureRegions,
) {
    /** The outlines of part [t]'s pieces. */
    fun partRings(t: Int): List<List<Pair<Float, Float>>> = parts[t].flatMap { p -> pieceRings[p].map { rings[it] } }

    companion object {
        /** How many pieces a window for [songs] songs has: several for each song, so the picture shows. */
        fun piecesFor(songs: Int): Int = max(songs, min(MAX_PIECES, songs * PIECES_PER_SONG))

        /** [picture] as a window of about [pieces] pieces in [songs] parts. */
        fun of(picture: ArtCover, songs: Int, pieces: Int = piecesFor(songs)): StainedGlass {
            val w = picture.w
            val h = picture.h
            // The picture on a grid of cells, GRID its longer way: each cell's colour.
            val k = GRID / max(w, h).toFloat()
            val gw = max(4, (w * k).roundToInt())
            val gh = max(4, (h * k).roundToInt())
            val n = gw * gh
            val raw = Array(3) { FloatArray(n) }
            for (y in 0 until gh) for (x in 0 until gw) {
                val x0 = x * w / gw
                val x1 = max(x0 + 1, (x + 1) * w / gw)
                val y0 = y * h / gh
                val y1 = max(y0 + 1, (y + 1) * h / gh)
                var r = 0f
                var g = 0f
                var b = 0f
                var c = 0
                for (yy in y0 until min(h, y1)) for (xx in x0 until min(w, x1)) {
                    val p = picture.argb[yy * w + xx]
                    r += ((p shr 16) and 0xff) / 255f
                    g += ((p shr 8) and 0xff) / 255f
                    b += (p and 0xff) / 255f
                    c++
                }
                val i = y * gw + x
                raw[0][i] = r / max(1, c)
                raw[1][i] = g / max(1, c)
                raw[2][i] = b / max(1, c)
            }
            val smooth = Array(3) { blur(raw[it], gw, gh, 1) }

            // Detail: how much the colour changes around each cell; pieces are smaller where it does.
            val detail = FloatArray(n)
            for (y in 0 until gh) for (x in 0 until gw) {
                var d = 0f
                for (ch in 0 until 3) {
                    val a = smooth[ch]
                    val gx = a[y * gw + min(gw - 1, x + 1)] - a[y * gw + max(0, x - 1)]
                    val gy = a[min(gh - 1, y + 1) * gw + x] - a[max(0, y - 1) * gw + x]
                    d += gx * gx + gy * gy
                }
                detail[y * gw + x] = sqrt(d)
            }
            val spread = blur(detail, gw, gh, 4)
            val top = spread.sorted()[(n * 0.9f).toInt().coerceIn(0, n - 1)].coerceAtLeast(1e-4f)
            val density = FloatArray(n) { 0.3f + min(1.2f, spread[it] / top) }
            val meanDensity = density.average().toFloat()
            for (i in 0 until n) density[i] /= meanDensity

            // Centres: spread by the density (more where there is detail), then gathered by place and colour.
            val count = pieces.coerceIn(2, n / 4)
            val sx = FloatArray(count)
            val sy = FloatArray(count)
            val sc = Array(count) { FloatArray(3) }
            val maxD = density.max()
            var placed = 0
            var q = 1
            while (placed < count && q < count * 400) {
                val px = halton(q, 2) * gw
                val py = halton(q, 3) * gh
                val d = density[min(gh - 1, py.toInt()) * gw + min(gw - 1, px.toInt())]
                if (halton(q, 5) * maxD <= d) {
                    sx[placed] = px
                    sy[placed] = py
                    placed++
                }
                q++
            }
            for (i in placed until count) {
                sx[i] = halton(i + 7, 2) * gw
                sy[i] = halton(i + 7, 3) * gh
            }
            val base = sqrt(n / count.toFloat())
            val label = IntArray(n)
            val best = FloatArray(n)
            for (round in 0 until ROUNDS) {
                for (i in 0 until count) {
                    val c = min(gh - 1, sy[i].toInt()) * gw + min(gw - 1, sx[i].toInt())
                    for (ch in 0 until 3) sc[i][ch] = if (round == 0) smooth[ch][c] else sc[i][ch]
                }
                best.fill(Float.MAX_VALUE)
                label.fill(-1)
                for (i in 0 until count) {
                    val s = base / sqrt(density[min(gh - 1, sy[i].toInt()) * gw + min(gw - 1, sx[i].toInt())])
                    val reach = (2.2f * s).toInt() + 1
                    val inv = 1f / (s * s)
                    for (y in max(0, sy[i].toInt() - reach)..min(gh - 1, sy[i].toInt() + reach)) {
                        for (x in max(0, sx[i].toInt() - reach)..min(gw - 1, sx[i].toInt() + reach)) {
                            val j = y * gw + x
                            val dx = x + 0.5f - sx[i]
                            val dy = y + 0.5f - sy[i]
                            var dc = 0f
                            for (ch in 0 until 3) {
                                val e = smooth[ch][j] - sc[i][ch]
                                dc += e * e
                            }
                            val d = (dx * dx + dy * dy) * inv + COLOUR * dc
                            if (d < best[j]) {
                                best[j] = d
                                label[j] = i
                            }
                        }
                    }
                }
                // (Cells no centre reached: the nearest one.)
                for (j in 0 until n) if (label[j] < 0) {
                    val x = j % gw + 0.5f
                    val y = j / gw + 0.5f
                    label[j] = (0 until count).minBy { (sx[it] - x) * (sx[it] - x) + (sy[it] - y) * (sy[it] - y) }
                }
                val ax = FloatArray(count)
                val ay = FloatArray(count)
                val ac = Array(count) { FloatArray(3) }
                val m = IntArray(count)
                for (j in 0 until n) {
                    val i = label[j]
                    ax[i] += j % gw + 0.5f
                    ay[i] += j / gw + 0.5f
                    for (ch in 0 until 3) ac[i][ch] += smooth[ch][j]
                    m[i]++
                }
                for (i in 0 until count) if (m[i] > 0) {
                    sx[i] = ax[i] / m[i]
                    sy[i] = ay[i] / m[i]
                    for (ch in 0 until 3) sc[i][ch] = ac[i][ch] / m[i]
                }
            }

            // Smoother edges: a cell whose neighbours mostly belong to another piece joins it.
            smoothLabels(label, gw, gh)
            // Each piece in one piece of glass, none too small: stray bits and crumbs go to a neighbour.
            tidy(label, gw, gh, smooth, max(4, n / count / 5))
            val ids = label.distinct().sorted()
            val idOf = HashMap<Int, Int>().apply { ids.forEachIndexed { k2, v -> put(v, k2) } }
            for (j in 0 until n) label[j] = idOf.getValue(label[j])
            val pieceCount = ids.size

            // Each piece's colour: the mean of its cells, a little richer, as glass.
            val sum = Array(pieceCount) { FloatArray(4) }
            for (j in 0 until n) {
                val s = sum[label[j]]
                for (ch in 0 until 3) s[ch] += raw[ch][j]
                s[3] += 1f
            }
            val colours = sum.map { s -> glassColour(s[0] / s[3], s[1] / s[3], s[2] / s[3]) }

            // Which pieces touch.
            val touching = List(pieceCount) { HashSet<Int>() }
            for (y in 0 until gh) for (x in 0 until gw) {
                val a = label[y * gw + x]
                if (x + 1 < gw) label[y * gw + x + 1].let { if (it != a) { touching[a].add(it); touching[it].add(a) } }
                if (y + 1 < gh) label[(y + 1) * gw + x].let { if (it != a) { touching[a].add(it); touching[it].add(a) } }
            }

            // The outlines, their shared stretches straightened the same way on both sides.
            val traced = outlines(label, gw, gh, pieceCount)
            val rings = ArrayList<List<Pair<Float, Float>>>()
            val pieceRings = List(pieceCount) { ArrayList<Int>() }
            for (p in 0 until pieceCount) {
                val own = traced[p].sortedByDescending { area(it, gw) }
                for (ring in own) {
                    pieceRings[p].add(rings.size)
                    rings.add(ring.map { v -> (v % (gw + 1)) / gw.toFloat() to (v / (gw + 1)) / gh.toFloat() })
                }
            }
            simplifyShared(traced, rings, pieceRings, label, gw, gh)

            // The songs' parts: neighbouring pieces gathered into about [songs] parts of like size.
            val parts = partsOf(label, gw, gh, pieceCount, touching, min(songs, pieceCount))
            val partOf = IntArray(pieceCount)
            parts.forEachIndexed { t, ps -> ps.forEach { partOf[it] = t } }
            val seeds = ArrayList<Pair<Float, Float>>()
            val boxes = ArrayList<List<Pair<Float, Float>>>()
            for (ps in parts) {
                var cx = 0f
                var cy = 0f
                var m = 0
                var l = Float.MAX_VALUE
                var t = Float.MAX_VALUE
                var r = -Float.MAX_VALUE
                var b = -Float.MAX_VALUE
                val inPart = ps.toHashSet()
                for (j in 0 until n) if (label[j] in inPart) {
                    val x = j % gw
                    val y = j / gw
                    cx += x + 0.5f
                    cy += y + 0.5f
                    m++
                    l = min(l, x.toFloat())
                    t = min(t, y.toFloat())
                    r = max(r, x + 1f)
                    b = max(b, y + 1f)
                }
                seeds.add(cx / max(1, m) / gw to cy / max(1, m) / gh)
                boxes.add(listOf(l / gw to t / gh, r / gw to t / gh, r / gw to b / gh, l / gw to b / gh))
            }
            val partNeighbours = parts.mapIndexed { t, ps -> ps.flatMap { touching[it] }.map { partOf[it] }.filter { it != t }.toSet() }
            return StainedGlass(rings, pieceRings, colours, parts, PictureRegions(seeds, boxes, partNeighbours))
        }

        /** A colour (0 … 1) as glass: a little more saturated, never quite black. */
        private fun glassColour(r: Float, g: Float, b: Float): Int {
            val grey = (r + g + b) / 3f
            fun c(v: Float) = ((grey + (v - grey) * SATURATE).coerceIn(0.05f, 1f) * 255f).roundToInt()
            return (0xff shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
        }

        /** Every label in one 4-connected piece and none smaller than [least] cells: the rest join the neighbour of nearest colour. */
        private fun tidy(label: IntArray, gw: Int, gh: Int, colour: Array<FloatArray>, least: Int) {
            val n = gw * gh
            repeat(6) {
                // The pieces of each label, as they are.
                val comp = IntArray(n) { -1 }
                val compLabel = ArrayList<Int>()
                val compSize = ArrayList<Int>()
                val stack = IntArray(n)
                for (s in 0 until n) {
                    if (comp[s] >= 0) continue
                    val id = compLabel.size
                    compLabel.add(label[s])
                    var top = 0
                    var size = 0
                    stack[top++] = s
                    comp[s] = id
                    while (top > 0) {
                        val j = stack[--top]
                        size++
                        val x = j % gw
                        val y = j / gw
                        fun go(k: Int) {
                            if (comp[k] < 0 && label[k] == label[s]) {
                                comp[k] = id
                                stack[top++] = k
                            }
                        }
                        if (x > 0) go(j - 1)
                        if (x + 1 < gw) go(j + 1)
                        if (y > 0) go(j - gw)
                        if (y + 1 < gh) go(j + gw)
                    }
                    compSize.add(size)
                }
                // Each label keeps its largest piece, if large enough.
                val keep = HashMap<Int, Int>()
                for (c in compLabel.indices) {
                    val l = compLabel[c]
                    val was = keep[l]
                    if (was == null || compSize[c] > compSize[was]) keep[l] = c
                }
                val gone = BooleanArray(compLabel.size) { c -> keep[compLabel[c]] != c || compSize[c] < least }
                if (gone.none { it }) return
                // The mean colour of each piece, to join the nearest.
                val mean = Array(compLabel.size) { FloatArray(4) }
                for (j in 0 until n) {
                    val m = mean[comp[j]]
                    for (ch in 0 until 3) m[ch] += colour[ch][j]
                    m[3] += 1f
                }
                val into = IntArray(compLabel.size) { -1 }
                for (j in 0 until n) {
                    val a = comp[j]
                    if (!gone[a]) continue
                    val x = j % gw
                    val y = j / gw
                    for (k in intArrayOf(if (x > 0) j - 1 else -1, if (x + 1 < gw) j + 1 else -1, if (y > 0) j - gw else -1, if (y + 1 < gh) j + gw else -1)) {
                        if (k < 0) continue
                        val b = comp[k]
                        if (b == a) continue
                        val cur = into[a]
                        if (cur < 0 || closer(mean[a], mean[b], mean[cur])) into[a] = b
                    }
                }
                var changed = false
                for (j in 0 until n) {
                    val a = comp[j]
                    if (gone[a] && into[a] >= 0) {
                        label[j] = compLabel[into[a]]
                        changed = true
                    }
                }
                if (!changed) return
            }
        }

        private fun smoothLabels(label: IntArray, gw: Int, gh: Int) {
            repeat(SMOOTH_PASSES) {
                val was = label.copyOf()
                val votes = HashMap<Int, Int>()
                for (y in 0 until gh) for (x in 0 until gw) {
                    votes.clear()
                    for (yy in max(0, y - 1)..min(gh - 1, y + 1)) for (xx in max(0, x - 1)..min(gw - 1, x + 1)) {
                        if (xx == x && yy == y) continue
                        val l = was[yy * gw + xx]
                        votes[l] = (votes[l] ?: 0) + 1
                    }
                    val (top, c) = votes.maxBy { it.value }.toPair()
                    if (top != was[y * gw + x] && c >= 5) label[y * gw + x] = top
                }
            }
        }

        private fun closer(a: FloatArray, b: FloatArray, c: FloatArray): Boolean {
            fun d(x: FloatArray) = (0 until 3).sumOf { ch -> ((a[ch] / a[3] - x[ch] / x[3]) * (a[ch] / a[3] - x[ch] / x[3])).toDouble() }
            return d(b) < d(c)
        }

        /**
         * Each piece's outlines along the cells' edges, as lattice points (y × (gw + 1) + x): the
         * piece kept on the right going round (clockwise on the picture for its outside, the other
         * way round a hole); where two of its cells touch only at a corner, kept apart.
         */
        private fun outlines(label: IntArray, gw: Int, gh: Int, pieces: Int): List<List<IntArray>> {
            val stride = gw + 1
            fun at(x: Int, y: Int) = if (x < 0 || y < 0 || x >= gw || y >= gh) -1 else label[y * gw + x]
            // Each piece's edges: from a lattice point, the next one(s).
            val out = List(pieces) { HashMap<Int, IntArray>() }
            fun add(p: Int, a: Int, b: Int) {
                val m = out[p]
                val was = m[a]
                m[a] = if (was == null) intArrayOf(b) else was + b
            }
            for (y in 0 until gh) for (x in 0 until gw) {
                val l = label[y * gw + x]
                if (at(x, y - 1) != l) add(l, y * stride + x, y * stride + x + 1)
                if (at(x + 1, y) != l) add(l, y * stride + x + 1, (y + 1) * stride + x + 1)
                if (at(x, y + 1) != l) add(l, (y + 1) * stride + x + 1, (y + 1) * stride + x)
                if (at(x - 1, y) != l) add(l, (y + 1) * stride + x, y * stride + x)
            }
            return List(pieces) { p ->
                val m = out[p]
                val rings = ArrayList<IntArray>()
                while (m.isNotEmpty()) {
                    val start = m.keys.min()
                    val ring = ArrayList<Int>()
                    var at = start
                    var dx = 0
                    var dy = 0
                    while (true) {
                        val nexts = m[at] ?: break
                        // Where two ways go on, the right turn (keeping corner-touching cells apart).
                        val pick = if (nexts.size == 1) nexts[0] else nexts.firstOrNull { nx ->
                            val ex = nx % stride - at % stride
                            val ey = nx / stride - at / stride
                            ex == -dy && ey == dx
                        } ?: nexts[0]
                        val rest = nexts.filter { it != pick }
                        if (rest.isEmpty()) m.remove(at) else m[at] = rest.toIntArray()
                        ring.add(at)
                        dx = pick % stride - at % stride
                        dy = pick / stride - at / stride
                        at = pick
                        // Back at the start: this outline is closed (any way still out of it makes another;
                        // filled by their winding, how the loops are paired does not matter).
                        if (at == start) break
                    }
                    if (ring.size >= 4) rings.add(ring.toIntArray())
                }
                rings
            }
        }

        /** The area of a lattice ring (in cells; positive clockwise on the picture). */
        private fun area(ring: IntArray, gw: Int): Float {
            val stride = gw + 1
            var a = 0L
            for (i in ring.indices) {
                val p = ring[i]
                val q = ring[(i + 1) % ring.size]
                a += (p % stride).toLong() * (q / stride) - (q % stride).toLong() * (p / stride)
            }
            return a / 2f
        }

        /**
         * [rings] straightened: each stretch between two places where three pieces meet (or a
         * corner of the picture) made of a few straight lines, the same lines for both pieces
         * along it. A ring that would vanish keeps its steps.
         */
        private fun simplifyShared(traced: List<List<IntArray>>, rings: ArrayList<List<Pair<Float, Float>>>, pieceRings: List<List<Int>>, label: IntArray, gw: Int, gh: Int) {
            val stride = gw + 1
            fun at(x: Int, y: Int) = if (x < 0 || y < 0 || x >= gw || y >= gh) -1 else label[y * gw + x]
            fun junction(v: Int): Boolean {
                val x = v % stride
                val y = v / stride
                if ((x == 0 || x == gw) && (y == 0 || y == gh)) return true
                val a = at(x - 1, y - 1)
                val b = at(x, y - 1)
                val c = at(x - 1, y)
                val d = at(x, y)
                val distinct = hashSetOf(a, b, c, d).size
                if (distinct >= 3) return true
                // Two pieces meeting only at their corners.
                return distinct == 2 && a == d && b == c
            }
            val done = HashMap<Long, List<Int>>()
            fun point(v: Int) = (v % stride).toFloat() to (v / stride).toFloat()
            fun chain(path: List<Int>): List<Int> {
                val a = path.first()
                val b = path.last()
                val flip = a > b || (a == b && path.size > 2 && path[1] > path[path.size - 2])
                val canon = if (flip) path.reversed() else path
                val key = canon.fold(1469598103934665603L) { hsh, v -> (hsh xor v.toLong()) * 1099511628211L }
                val kept = done.getOrPut(key) { douglasPeucker(canon) { point(it) } }
                return if (flip) kept.reversed() else kept
            }
            for ((p, own) in traced.withIndex()) {
                val sorted = own.sortedByDescending { area(it, gw) }
                for ((k, ring) in sorted.withIndex()) {
                    val cuts = ring.indices.filter { junction(ring[it]) }.ifEmpty {
                        // No meeting place: cut where the ring starts and halfway, the same for the piece outside it.
                        val s = ring.indices.minBy { ring[it] }
                        listOf(s, (s + ring.size / 2) % ring.size)
                    }
                    val kept = ArrayList<Int>()
                    for ((c, from) in cuts.withIndex()) {
                        val to = cuts[(c + 1) % cuts.size]
                        val path = ArrayList<Int>()
                        var i = from
                        path.add(ring[i])
                        do {
                            i = (i + 1) % ring.size
                            path.add(ring[i])
                        } while (i != to)
                        val s = chain(path)
                        kept.addAll(s.subList(0, s.size - 1))
                    }
                    val pts = kept.map { v -> (v % stride) / gw.toFloat() to (v / stride) / gh.toFloat() }
                    if (pts.size >= 3 && abs(polygonArea(pts) * gw * gh) >= 0.5f) rings[pieceRings[p][k]] = pts
                }
            }
        }

        private fun polygonArea(p: List<Pair<Float, Float>>): Float {
            var a = 0f
            for (i in p.indices) {
                val (x1, y1) = p[i]
                val (x2, y2) = p[(i + 1) % p.size]
                a += x1 * y2 - x2 * y1
            }
            return a / 2f
        }

        /** [path] with only the points it needs to keep within TOLERANCE cells of where it went. */
        private fun douglasPeucker(path: List<Int>, point: (Int) -> Pair<Float, Float>): List<Int> {
            if (path.size <= 2) return path
            val keep = BooleanArray(path.size)
            keep[0] = true
            keep[path.size - 1] = true
            val stack = ArrayDeque<Pair<Int, Int>>()
            stack.add(0 to path.size - 1)
            while (stack.isNotEmpty()) {
                val (a, b) = stack.removeLast()
                if (b - a < 2) continue
                val (ax, ay) = point(path[a])
                val (bx, by) = point(path[b])
                val dx = bx - ax
                val dy = by - ay
                val len = sqrt(dx * dx + dy * dy)
                var worst = -1f
                var at = -1
                for (i in a + 1 until b) {
                    val (px, py) = point(path[i])
                    val d = if (len < 1e-6f) sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay)) else abs((px - ax) * dy - (py - ay) * dx) / len
                    if (d > worst) {
                        worst = d
                        at = i
                    }
                }
                if (worst > TOLERANCE) {
                    keep[at] = true
                    stack.add(a to at)
                    stack.add(at to b)
                }
            }
            return path.filterIndexed { i, _ -> keep[i] }
        }

        /** [pieces] pieces gathered into [want] parts of neighbouring pieces, each about the same size. */
        private fun partsOf(label: IntArray, gw: Int, gh: Int, pieces: Int, touching: List<Set<Int>>, want: Int): List<List<Int>> {
            if (want >= pieces) return List(pieces) { listOf(it) }
            val n = gw * gh
            // Each piece's centre and size.
            val px = FloatArray(pieces)
            val py = FloatArray(pieces)
            val size = IntArray(pieces)
            for (j in 0 until n) {
                val p = label[j]
                px[p] += j % gw + 0.5f
                py[p] += j / gw + 0.5f
                size[p]++
            }
            for (p in 0 until pieces) {
                px[p] /= size[p]
                py[p] /= size[p]
            }
            // Centres on a grid of the picture's shape, then each part the pieces nearest it (by area).
            val (cols, rows) = PictureReader.gridFor(want, gw, gh)
            val cx = FloatArray(want) { ((it % cols) + 0.5f) / cols * gw }
            val cy = FloatArray(want) { (min(rows - 1, it / cols) + 0.5f) / rows * gh }
            val partOf = IntArray(pieces)
            repeat(12) {
                for (p in 0 until pieces) partOf[p] = (0 until want).minBy { (cx[it] - px[p]) * (cx[it] - px[p]) + (cy[it] - py[p]) * (cy[it] - py[p]) }
                val ax = FloatArray(want)
                val ay = FloatArray(want)
                val m = FloatArray(want)
                for (p in 0 until pieces) {
                    val t = partOf[p]
                    ax[t] += px[p] * size[p]
                    ay[t] += py[p] * size[p]
                    m[t] += size[p].toFloat()
                }
                for (t in 0 until want) if (m[t] > 0f) {
                    cx[t] = ax[t] / m[t]
                    cy[t] = ay[t] / m[t]
                }
            }
            // Each part in one piece: pieces cut off from the rest of their part join a neighbouring part.
            repeat(8) {
                var moved = false
                for (t in 0 until want) {
                    val mine = (0 until pieces).filter { partOf[it] == t }
                    if (mine.size < 2) continue
                    val seen = HashSet<Int>()
                    val groups = ArrayList<List<Int>>()
                    for (s in mine) {
                        if (s in seen) continue
                        val g = ArrayList<Int>()
                        val todo = ArrayDeque(listOf(s))
                        seen.add(s)
                        while (todo.isNotEmpty()) {
                            val p = todo.removeFirst()
                            g.add(p)
                            for (o in touching[p]) if (partOf[o] == t && seen.add(o)) todo.add(o)
                        }
                        groups.add(g)
                    }
                    if (groups.size < 2) continue
                    val main = groups.maxBy { g -> g.sumOf { size[it] } }
                    for (g in groups) if (g !== main) for (p in g) {
                        touching[p].firstOrNull { partOf[it] != t }?.let {
                            partOf[p] = partOf[it]
                            moved = true
                        }
                    }
                }
                if (!moved) return@repeat
            }
            return (0 until want).map { t -> (0 until pieces).filter { partOf[it] == t } }.filter { it.isNotEmpty() }
        }

        /** [a] (a [gw] × [gh] grid) averaged over (2[r] + 1)² cells. */
        private fun blur(a: FloatArray, gw: Int, gh: Int, r: Int): FloatArray {
            val tmp = FloatArray(a.size)
            val out = FloatArray(a.size)
            for (y in 0 until gh) for (x in 0 until gw) {
                var s = 0f
                var c = 0
                for (k in max(0, x - r)..min(gw - 1, x + r)) {
                    s += a[y * gw + k]
                    c++
                }
                tmp[y * gw + x] = s / c
            }
            for (y in 0 until gh) for (x in 0 until gw) {
                var s = 0f
                var c = 0
                for (k in max(0, y - r)..min(gh - 1, y + r)) {
                    s += tmp[k * gw + x]
                    c++
                }
                out[y * gw + x] = s / c
            }
            return out
        }

        /** The [i]th number (0 … 1) of the low-discrepancy sequence in [base]. */
        private fun halton(i: Int, base: Int): Float {
            var f = 1f
            var r = 0f
            var k = i
            while (k > 0) {
                f /= base
                r += f * (k % base)
                k /= base
            }
            return r
        }

        /** The cells the picture is read in, its longer way. */
        private const val GRID = 160

        /** At most this many pieces, and this many for each song when fewer. */
        private const val MAX_PIECES = 240
        private const val PIECES_PER_SONG = 8

        private const val ROUNDS = 8

        /** Passes smoothing the pieces' edges. */
        private const val SMOOTH_PASSES = 3

        /** How much colour counts against place when gathering cells into pieces. */
        private const val COLOUR = 14f

        /** How far (in cells) a straightened edge may stray from the picture's. */
        private const val TOLERANCE = 1.4f

        /** How much richer a piece's colour is than the picture's there. */
        private const val SATURATE = 1.2f
    }
}
