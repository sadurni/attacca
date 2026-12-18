package com.sadurni.attacca.emup

/* Colours as packed ints (ARGB), so that drawing makes no garbage. */

fun rgba(r: Float, g: Float, b: Float, a: Float = 1f): Int {
    fun c(v: Float) = (v.coerceIn(0f, 1f) * 255f).toInt()
    return (c(a) shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
}

fun rgb8(r: Int, g: Int, b: Int, a: Int = 255): Int = (a shl 24) or (r shl 16) or (g shl 8) or b

fun ra(c: Int) = (c ushr 24) and 0xFF
fun rr(c: Int) = (c shr 16) and 0xFF
fun rg(c: Int) = (c shr 8) and 0xFF
fun rb(c: Int) = c and 0xFF

fun mixc(a: Int, b: Int, t0: Float): Int {
    val t = t0.coerceIn(0f, 1f)
    fun m(x: Int, y: Int) = (x + (y - x) * t).toInt()
    return (m(ra(a), ra(b)) shl 24) or (m(rr(a), rr(b)) shl 16) or (m(rg(a), rg(b)) shl 8) or m(rb(a), rb(b))
}

/** Lighter (k > 1) or darker (k < 1), keeping its alpha. */
fun shade(c: Int, k: Float): Int {
    fun s(x: Int) = (x * k).toInt().coerceIn(0, 255)
    return (ra(c) shl 24) or (s(rr(c)) shl 16) or (s(rg(c)) shl 8) or s(rb(c))
}

fun alpha(c: Int, a: Float): Int = ((a.coerceIn(0f, 1f) * 255f).toInt() shl 24) or (c and 0xFFFFFF)

val WHITE = rgba(1f, 1f, 1f)
