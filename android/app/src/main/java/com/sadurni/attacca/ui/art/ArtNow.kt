package com.sadurni.attacca.ui.art

/**
 * What plays now, as the playback service last told it (the song, where it was and when, whether
 * it plays): for Art-tacca painting where no screen of the app is open (the wallpaper).
 */
object ArtNow {
    @Volatile
    var mediaId: String? = null
        private set

    /** The place in the song (as the player gives it: from the clip's start) at [atNs]. */
    @Volatile
    var positionMs = 0L
        private set

    @Volatile
    var atNs = 0L
        private set

    @Volatile
    var playing = false
        private set

    @Volatile
    var clipStartMs = 0L
        private set

    @Volatile
    var clipEndMs: Long? = null
        private set

    /** Its title (for the painting's signature). */
    @Volatile
    var title: String? = null
        private set

    /** The playback service is running (false once it is gone: the app closed). */
    @Volatile
    var alive = false

    /** A song as the wallpaper needs it to paint it again: its id, title and clip. */
    class Song(val id: String, val title: String?, val clipStartMs: Long, val clipEndMs: Long)

    private fun prefs(context: android.content.Context) = context.getSharedPreferences("art_wall", android.content.Context.MODE_PRIVATE)

    private fun put(context: android.content.Context, key: String, s: Song) {
        prefs(context).edit()
            .putString("${key}_id", s.id).putString("${key}_title", s.title)
            .putLong("${key}_start", s.clipStartMs).putLong("${key}_end", s.clipEndMs)
            .apply()
    }

    private fun get(context: android.content.Context, key: String): Song? {
        val p = prefs(context)
        val id = p.getString("${key}_id", null) ?: return null
        return Song(id, p.getString("${key}_title", null), p.getLong("${key}_start", 0L), p.getLong("${key}_end", 0L))
    }

    /** [s] played to its end (kept: the wallpaper shows its painting once the app is closed). */
    fun finished(context: android.content.Context, s: Song) = put(context, "finished", s)

    /** [s] is playing now (kept: what the wallpaper paints when no song has played to its end yet). */
    fun playingNow(context: android.content.Context, s: Song) = put(context, "playing", s)

    /** The song whose painting the wallpaper shows with the app closed: the last played to its end, else the last played. */
    fun toShow(context: android.content.Context): Song? = get(context, "finished") ?: get(context, "playing")

    fun publish(id: String?, position: Long, isPlaying: Boolean, clipStart: Long, clipEnd: Long?, title: String? = null) {
        mediaId = id
        this.title = title
        positionMs = position
        atNs = System.nanoTime()
        playing = isPlaying
        clipStartMs = clipStart
        clipEndMs = clipEnd
    }
}
