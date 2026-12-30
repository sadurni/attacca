package com.sadurni.attaccaplg.bench

import com.sadurni.attacca.road.RoadSense
import com.sadurni.attacca.road.RoutePlan
import com.sadurni.attacca.road.SameRoute
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.stream.IntStream

/**
 * Development: how many routes are left of a folder of GPX files with several margins, and why the
 * rest stay apart. Run by the user on their own files: all of it stays in the report's folder.
 * Args: folder of GPX files, folder for the report.
 */
private class Kept(val file: String, val plan: RoutePlan) {
    val km = plan.distanceKm
    val label get() = "$file  (${"%.1f".format(km)} km, ${plan.name ?: "sin nombre"})"
}

fun main(args: Array<String>) {
    val folder = File(args[0])
    val out = File(args[1]).apply { mkdirs() }
    val files = folder.walkTopDown().filter { it.isFile && it.extension.equals("gpx", ignoreCase = true) }.sortedBy { it.path }.toList()
    if (files.isEmpty()) {
        println("No hay archivos GPX en esa carpeta.")
        return
    }
    println("Leyendo ${files.size} archivos...")
    val read = arrayOfNulls<Kept>(files.size)
    IntStream.range(0, files.size).parallel().forEach { i ->
        runCatching { RoutePlan.parse(files[i].readText())?.light()?.let { read[i] = Kept(files[i].relativeTo(folder).path, it) } }
    }
    // The recorded ones first, the latest before the older: the first of each group is the one that stays.
    val routes = read.filterNotNull().sortedWith(compareByDescending<Kept> { it.plan.timed }.thenByDescending { it.plan.fixes.first().timeMs })
    val ways = listOf(
        "1. Sin que falte nada" to SameRoute.WHOLE,
        "2. Puede faltar un 10 % al principio o al final" to SameRoute.Margins(ends = 0.10),
        "3. Puede faltar un 20 % al principio o al final" to SameRoute.Margins(ends = 0.20),
        "4. Como la 2, y desvíos de hasta 250 m (a pie)" to SameRoute.Margins(ends = 0.10, off = 0.08, aside = 1.7),
        "5. Como la 3, desvíos de hasta 300 m y GPS menos preciso (50 m)" to SameRoute.Margins(ends = 0.20, off = 0.10, aside = 2.0, apart = 1.45),
        "6. Como la 5, con desvíos de hasta 500 m" to SameRoute.Margins(ends = 0.20, off = 0.15, aside = 3.4, apart = 1.45),
    )
    val report = StringBuilder("Archivos: ${files.size}. Leídos: ${routes.size}. No legibles: ${files.size - routes.size}.\n\nCuántas rutas quedarían:\n")
    var usual: List<Kept> = emptyList()
    for ((n, way) in ways.withIndex()) {
        println("Comparando, opción ${n + 1} de ${ways.size}...")
        val groups = ArrayList<ArrayList<Kept>>()
        for (r in routes) {
            val g = groups.parallelStream().filter { SameRoute.same(it[0].plan, r.plan, way.second) }.findFirst().orElse(null)
            if (g != null) g.add(r) else groups.add(arrayListOf(r))
        }
        if (n == 0) usual = groups.map { it[0] }
        val once = groups.count { it.size == 1 }
        report.append("  ${way.first}: ${groups.size}  (hechas una sola vez: $once; la más repetida: ${groups.maxOf { it.size }} veces)\n")
        File(out, "opcion-${n + 1}.txt").writeText(way.first + "\n\n" + groups.sortedByDescending { it.size }.joinToString("\n\n") { g ->
            "${g.size} ${if (g.size == 1) "vez" else "veces"}. Se queda: ${g[0].label}" + g.drop(1).joinToString("") { "\n      igual: ${it.label}" }
        } + "\n")
    }
    println("Mirando por qué quedan separadas...")
    val done = AtomicInteger()
    val whys = usual.parallelStream().map { why(it, usual).also { if (done.incrementAndGet() % 50 == 0) println("  ${done.get()} / ${usual.size}") } }.toList()
    report.append("\nPor qué queda separada cada una de las ${usual.size} de la opción 1 (respecto a la que más se le parece):\n")
    for ((what, n) in whys.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }) report.append("  $n: $what\n")
    File(out, "informe.txt").writeText(report.toString())
    println("\nHecho. El informe está en: ${File(out, "informe.txt").absolutePath}")
}

/** The least that would have to be let pass for [r] to be the same as another of [all]. */
private fun why(r: Kept, all: List<Kept>): String {
    val near = all.filter { it !== r && it.km in r.km * 0.4f..r.km * 2.5f }
    fun any(m: SameRoute.Margins) = near.any { SameRoute.same(r.plan, it.plan, m) }
    if (any(SameRoute.Margins(ends = 0.10))) return "falta hasta un 10 % al principio o al final"
    if (any(SameRoute.Margins(ends = 0.25))) return "falta entre un 10 y un 25 % al principio o al final"
    if (any(SameRoute.Margins(apart = 1.45))) return "el GPS se aparta entre 35 y 50 m"
    val end = r.plan.fixes.last().timeMs
    val back = RoutePlan.parse(SameRoute.gpx("", r.plan.fixes.asReversed().map { it.copy(timeMs = end - it.timeMs + 1_000_000_000L) }), r.plan.travel) ?: r.plan
    if (near.any { SameRoute.same(back, it.plan, SameRoute.Margins(ends = 0.10)) }) return "es la misma en sentido contrario"
    if (any(SameRoute.Margins(ends = 0.10, off = 0.10, aside = 2.0))) return "un desvío de 150 a 300 m"
    if (any(SameRoute.Margins(ends = 0.20, off = 0.20, aside = 4.0, apart = 1.45))) return "varios desvíos, o uno de 300 a 600 m"
    val from = near.any { RoadSense.metres(r.plan.fixes.first(), it.plan.fixes.first()) < 300 }
    return if (from) "sale del mismo sitio, pero es otro camino" else "sale de otro sitio y es otro camino"
}
