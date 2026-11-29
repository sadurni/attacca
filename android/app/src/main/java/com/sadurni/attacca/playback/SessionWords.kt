package com.sadurni.attacca.playback

/**
 * Words as the media session hands them to car displays and other devices: typographic quotes,
 * dashes and the ellipsis made plain (many car stereos show them as a dot), the rest as it is.
 */
object SessionWords {
    private val PLAIN = mapOf(
        '\u2018' to "'", '\u2019' to "'", '\u201A' to "'", '\u201B' to "'", '\u2032' to "'", '\u00B4' to "'", '\u0060' to "'",
        '\u201C' to "\"", '\u201D' to "\"", '\u201E' to "\"", '\u201F' to "\"", '\u2033' to "\"", '\u00AB' to "\"", '\u00BB' to "\"",
        '\u2010' to "-", '\u2011' to "-", '\u2012' to "-", '\u2013' to "-", '\u2014' to "-", '\u2015' to "-", '\u2212' to "-",
        '\u2026' to "...", '\u00A0' to " ", '\u2009' to " ", '\u202F' to " ", '\u200B' to "",
    )

    fun plain(text: CharSequence): String {
        if (text.none { it in PLAIN }) return text.toString()
        val out = StringBuilder(text.length + 4)
        for (c in text) out.append(PLAIN[c] ?: c.toString())
        return out.toString()
    }
}
