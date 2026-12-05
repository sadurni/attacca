package com.sadurni.attacca.festive

import java.time.LocalDateTime

/**
 * The festive days as the app has them now, for what paints on its own threads (Art-tacca, the
 * wallpaper, the TV): the festivity when its look is on (null when off or none), whether the Three
 * Kings are coming, and the language and country that say which new years get their show.
 * The phone and the computer keep it up to date.
 */
object FestiveNow {
    @Volatile var festivity: Festivity? = null
    @Volatile var kings: Boolean = false
    @Volatile var language: String = "en"
    @Volatile var country: String? = null

    /** A show tried before its night (a personal build's preview): going on until this moment (ms), begun at [previewFrom]. */
    @Volatile var previewUntil: Long = 0L
    @Volatile var previewFrom: LocalDateTime = LocalDateTime.MIN

    private var checkedAt = 0L
    private var checked: Festive.Show? = null

    /** The new year's show going on now, or null (looked up at most every few seconds). */
    fun show(): Festive.Show? {
        val now = System.currentTimeMillis()
        if (now < previewUntil) return Festive.Show(NewYear.GREGORIAN, (previewFrom.year + 1).toString(), previewFrom)
        if (now - checkedAt > 4000) {
            checkedAt = now
            checked = Festive.showAt(LocalDateTime.now(), language, country)
        }
        return checked
    }
}
