package com.sadurni.attacca.playback

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/**
 * Wraps the player handed to the media session so pause, resume and skips fade the volume
 * instead of cutting, whoever triggers them (app, notification, headset, car); with [skipCrossfade]
 * a skip to another track blends into it instead (see [SkipCrossfade]). After a long pause
 * it also goes back a few seconds before resuming ([rewind]: after how many seconds of pause, how
 * many seconds back), to pick up the thread: into the track before when the current one came in
 * blended from it and those seconds were still that one's, so the blend is heard again.
 */
@OptIn(UnstableApi::class)
class FadingPlayer(
    private val player: ExoPlayer,
    private val fadeMs: () -> Int,
    private val rewind: () -> Pair<Int, Int> = { 0 to 0 },
    /** Keeps when playback stopped, across restarts of the app. */
    private val pauseStore: SharedPreferences? = null,
    private val skipCrossfade: SkipCrossfade? = null,
) : ForwardingPlayer(player) {

    private val handler = Handler(Looper.getMainLooper())
    private var ramp: Runnable? = null

    /** Where the fades of pause, resume and skips stand (0 … 1). */
    private var fade = 1f

    /**
     * The volume of everything played (0 … 1) under the fades: a list to fall asleep to brings it
     * down little by little, one to wake up to brings it up. 1 = as it is.
     */
    var level: Float = 1f
        private set

    private var levelRamp: Runnable? = null

    private fun setFade(value: Float) {
        fade = value
        player.volume = fade * level
    }

    /** Takes [level] from where it is to [target] over [durationMs] (at once when 0). */
    fun rampLevel(target: Float, durationMs: Long) {
        levelRamp?.let(handler::removeCallbacks)
        levelRamp = null
        val to = target.coerceIn(0f, 1f)
        if (durationMs <= 0) {
            level = to
            player.volume = fade * level
            return
        }
        val from = level
        val start = SystemClock.uptimeMillis()
        val step = object : Runnable {
            override fun run() {
                val t = ((SystemClock.uptimeMillis() - start).toFloat() / durationMs).coerceIn(0f, 1f)
                level = from + (to - from) * t
                player.volume = fade * level
                if (t < 1f) handler.postDelayed(this, LEVEL_STEP_MS) else levelRamp = null
            }
        }
        levelRamp = step
        handler.post(step)
    }

    /** Playback wanted and not held back (by a call, another app's sound…). */
    private fun playing() = player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
    private var wasPlaying = playing()

    /** The current track came in by itself from the one before (blended or gapless), not by a skip. */
    private var cameInOnItsOwn = false

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                val now = playing()
                if (now != wasPlaying) {
                    wasPlaying = now
                    // Resumed without play() (after a call, when the sound comes back): go back now.
                    if (now) rewindAfterLongPause() else markPause()
                }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                // Moved somewhere else while paused: resume there, as chosen.
                if (reason == Player.DISCONTINUITY_REASON_SEEK && !playing()) clearPause()
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                cameInOnItsOwn = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && !playing()) clearPause()
            }
        })
    }

    /**
     * What the session shows of the track (car displays, watches, the notification): its place in
     * what plays as "track n of N" (an album played in its order: its place in the album; shuffled
     * or a list: its place in the order it plays), and its words with plain quotes and dashes, which
     * car displays without the typographic ones (’ “ ” – …) show right. The app shows the tags as
     * they are, from the items themselves.
     */
    override fun getMediaMetadata(): androidx.media3.common.MediaMetadata {
        val m = super.getMediaMetadata()
        val b = m.buildUpon()
        placeInOrder()?.let { (n, total) -> b.setTrackNumber(n).setTotalTrackCount(total) }
        m.title?.let { b.setTitle(SessionWords.plain(it)) }
        m.displayTitle?.let { b.setDisplayTitle(SessionWords.plain(it)) }
        m.artist?.let { b.setArtist(SessionWords.plain(it)) }
        m.albumTitle?.let { b.setAlbumTitle(SessionWords.plain(it)) }
        m.albumArtist?.let { b.setAlbumArtist(SessionWords.plain(it)) }
        return b.build()
    }

    private var placeKey = -1L
    private var place: Pair<Int, Int>? = null

    /** The current track's place (1 …) in the order things play and how many there are, or null. */
    private fun placeInOrder(): Pair<Int, Int>? {
        val timeline = player.currentTimeline
        val count = timeline.windowCount
        val index = player.currentMediaItemIndex
        if (count == 0 || index !in 0 until count) return null
        val shuffle = player.shuffleModeEnabled
        val key = (count.toLong() shl 33) or (index.toLong() shl 1) or (if (shuffle) 1L else 0L)
        if (key == placeKey && place != null) return place
        var n = 1
        if (shuffle) {
            var i = timeline.getFirstWindowIndex(true)
            while (i != index && i != androidx.media3.common.C.INDEX_UNSET && n <= count) {
                i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
                n++
            }
            if (i != index) n = index + 1
        } else {
            n = index + 1
        }
        placeKey = key
        place = n to count
        return place
    }

    private fun markPause() {
        if (player.playbackState == Player.STATE_ENDED) return
        pauseStore?.edit()?.putLong(KEY_PAUSED_AT, System.currentTimeMillis())?.apply()
    }

    private fun clearPause() {
        pauseStore?.edit()?.remove(KEY_PAUSED_AT)?.apply()
    }

    /** Goes back when the pause was long enough (once per pause). */
    private fun rewindAfterLongPause() {
        val since = pauseStore?.getLong(KEY_PAUSED_AT, 0L) ?: 0L
        if (since == 0L) return
        clearPause()
        val (afterS, backS) = rewind()
        if (afterS <= 0 || backS <= 0) return
        if (System.currentTimeMillis() - since < afterS * 1000L) return
        val position = player.currentPosition
        val back = backS * 1000L
        // Paused in (or just after) a blend: those seconds ago were the track before, which then
        // blends again into this one. Without that, going back inside this track loses the blend.
        if (position < back && cameInOnItsOwn) {
            val previous = player.previousMediaItemIndex
            val item = if (previous != androidx.media3.common.C.INDEX_UNSET) player.getMediaItemAt(previous) else null
            val end = item?.takeIf { com.sadurni.attacca.library.MediaItems.crossfadeMsOf(it) > 0 && !com.sadurni.attacca.library.MediaItems.hasExplicitClip(it) }
                ?.let { com.sadurni.attacca.library.MediaItems.clipEndMs(it) }
            if (end != null) {
                player.seekTo(previous, (end - (back - position)).coerceAtLeast(0L))
                return
            }
        }
        if (position > 0) player.seekTo((position - back).coerceAtLeast(0L))
    }

    override fun play() {
        // Before sounding, so nothing of the old position is heard.
        if (!player.isPlaying) rewindAfterLongPause()
        val duration = fadeMs()
        cancelRamp()
        if (duration <= 0 || player.isPlaying) {
            setFade(1f)
            player.play()
            return
        }
        setFade(0f)
        player.play()
        rampTo(1f, duration) {}
    }

    override fun pause() {
        val duration = fadeMs()
        if (duration <= 0 || !player.isPlaying) {
            cancelRamp()
            player.pause()
            setFade(1f)
            return
        }
        rampTo(0f, duration) {
            player.pause()
            setFade(1f)
        }
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) play() else pause()
    }

    /** Next pressed with nothing after the playing track: whether it was taken care of (a road list chooses one). */
    var onNoNext: (() -> Boolean)? = null

    /** Whether next is offered even on the last track (a road list, whose next is chosen then). */
    var nextAlways: () -> Boolean = { false }

    override fun getAvailableCommands(): Player.Commands {
        val commands = super.getAvailableCommands()
        if (commands.contains(Player.COMMAND_SEEK_TO_NEXT) || !nextAlways()) return commands
        return commands.buildUpon().addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).build()
    }

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    override fun seekToNext() {
        if (!player.hasNextMediaItem() && onNoNext?.invoke() == true) return
        fadedSkip(player.hasNextMediaItem()) { super.seekToNext() }
    }

    override fun seekToNextMediaItem() {
        if (!player.hasNextMediaItem() && onNoNext?.invoke() == true) return
        fadedSkip(player.hasNextMediaItem()) { super.seekToNextMediaItem() }
    }

    override fun seekToPrevious() =
        // Past the first seconds, previous goes back to the start of the same track.
        fadedSkip(player.hasPreviousMediaItem() && player.currentPosition <= player.maxSeekToPreviousPosition) { super.seekToPrevious() }

    override fun seekToPreviousMediaItem() = fadedSkip(player.hasPreviousMediaItem()) { super.seekToPreviousMediaItem() }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        // Another track of the list chosen while playing: a skip like the buttons.
        if (mediaItemIndex != player.currentMediaItemIndex && skipCrossfade != null && player.isPlaying) {
            fadedSkip(true, onlyBlend = true) { super.seekTo(mediaItemIndex, positionMs) }
        } else {
            super.seekTo(mediaItemIndex, positionMs)
        }
    }

    /**
     * Moves on to the next track blending into it as [plan] says, a joint planned while this track
     * played (its clip was made before its next was known); at another speed or pitch, as it is.
     */
    fun blendToNext(plan: com.sadurni.attacca.dsp.CrossfadePlan) {
        val crossfade = skipCrossfade
        crossfade?.plannedMs = 0
        if (crossfade == null || plan.lengthMs <= 0 || !player.hasNextMediaItem() ||
            player.playbackParameters.speed != 1f || player.playbackParameters.pitch != 1f
        ) {
            player.seekToNextMediaItem()
            return
        }
        crossfade.nextBlend = plan
        fadedSkip(true, onlyBlend = true) { super.seekToNextMediaItem() }
        crossfade.nextBlend = null
    }

    /** How long before a planned joint [blendToNext] is to be called, ms (its output's start). */
    fun blendEarlyMs(): Long = skipCrossfade?.earlyMs() ?: 0L

    /** A joint planned while the playing track plays is coming (0: none): its blend kept ready. */
    fun blendPlanned(lengthMs: Int) {
        skipCrossfade?.plannedMs = lengthMs
    }

    /** To [positionMs] of the playing track behind a short dip, so the jump is not a cut (Attacca'em'up holding a song). */
    fun fadedSeek(positionMs: Long) {
        if (!player.isPlaying) {
            player.seekTo(positionMs)
            return
        }
        cancelRamp()
        rampTo(0f, HOLD_DIP_MS) {
            player.seekTo(positionMs)
            rampTo(1f, HOLD_DIP_MS * 2) {}
        }
    }

    /** Fades out over [durationMs] and pauses (sleep timer). */
    fun fadeOutAndPause(durationMs: Int) {
        if (!player.isPlaying) return
        rampTo(0f, durationMs) {
            player.pause()
            setFade(1f)
        }
    }

    /** A skip waiting for its blend to be ready, done at once if another one comes first. */
    private var pendingSkip: (() -> Unit)? = null

    /**
     * Skips with a blend when [toAnotherTrack] and a skip crossfade is set, else with a quick fade
     * (or, with [onlyBlend], as it is).
     */
    private fun fadedSkip(toAnotherTrack: Boolean, onlyBlend: Boolean = false, skip: () -> Unit) {
        pendingSkip?.let {
            pendingSkip = null
            it()
        }
        val crossfade = skipCrossfade
        if (crossfade != null && toAnotherTrack && player.isPlaying && crossfade.wantedMs() > 0) {
            cancelRamp()
            setFade(1f)
            var done = false
            // (A blend that takes a moment to start: when the track has gone on to the next by
            // itself meanwhile, that one is not skipped too.)
            val from = player.currentMediaItemIndex
            lateinit var run: () -> Unit
            run = {
                if (!done) {
                    done = true
                    if (pendingSkip === run) pendingSkip = null
                    if (player.currentMediaItemIndex == from) skip()
                    else android.util.Log.d("Crossfade", "skip dropped: the track went on to the next by itself meanwhile")
                }
            }
            pendingSkip = run
            crossfade.prepare(SKIP_DIP_MS, cancelled = { done }) { ready ->
                if (done) return@prepare
                if (!ready) {
                    done = true
                    if (pendingSkip === run) pendingSkip = null
                    if (onlyBlend) skip() else plainFadedSkip(skip)
                    return@prepare
                }
                // The end of this track on an output of its own: once it sounds, the player fades
                // over to it (the same music, lined up), then skips.
                // Gone on by itself meanwhile: nothing more to do (no dip in the next one either).
                val moved = {
                    (player.currentMediaItemIndex != from).also { if (it) run() }
                }
                val dip = {
                    if (!done && !moved()) rampTo(0f, SKIP_DIP_MS) {
                        run()
                        rampTo(1f, SKIP_DIP_MS) {}
                    }
                }
                val own = crossfade.startOwnTail(OWN_CROSS_MS, SKIP_DIP_MS, level) { lead ->
                    if (lead == null) dip()
                    else {
                        val due = SystemClock.uptimeMillis() + lead
                        handler.postDelayed({
                            if (!done && !moved()) {
                                // Late here, both copies of the music are heard together meanwhile.
                                val late = SystemClock.uptimeMillis() - due
                                if (late > LATE_MS) com.sadurni.attacca.dsp.TransitionLog.note("  the player gave way $late ms late")
                                rampTo(0f, OWN_CROSS_MS) {
                                    run()
                                    rampTo(1f, SKIP_DIP_MS) {}
                                }
                            }
                        }, lead)
                    }
                }
                if (own) return@prepare
                // A dip of a few milliseconds hides the seam where the blend takes over.
                rampTo(0f, SKIP_DIP_MS) {
                    run()
                    rampTo(1f, SKIP_DIP_MS) {}
                }
            }
            return
        }
        if (onlyBlend) skip() else plainFadedSkip(skip)
    }

    private fun plainFadedSkip(skip: () -> Unit) {
        val duration = fadeMs() / 2
        if (duration <= 0 || !player.isPlaying) {
            skip()
            return
        }
        rampTo(0f, duration) {
            skip()
            rampTo(1f, duration) {}
        }
    }

    private fun rampTo(target: Float, durationMs: Int, then: () -> Unit) {
        cancelRamp()
        val from = fade
        val start = SystemClock.uptimeMillis()
        val step = object : Runnable {
            override fun run() {
                val t = ((SystemClock.uptimeMillis() - start).toFloat() / durationMs).coerceIn(0f, 1f)
                setFade(from + (target - from) * t)
                if (t < 1f) {
                    handler.postDelayed(this, FRAME_MS)
                } else {
                    ramp = null
                    then()
                }
            }
        }
        ramp = step
        handler.post(step)
    }

    private fun cancelRamp() {
        ramp?.let(handler::removeCallbacks)
        ramp = null
    }

    private companion object {
        const val FRAME_MS = 16L

        /** The slow level ramps move in steps too small to hear. */
        const val LEVEL_STEP_MS = 250L
        const val SKIP_DIP_MS = 30

        /** The dip hiding a jump inside the track (Attacca'em'up holding a song). */
        const val HOLD_DIP_MS = 220

        /** Crossover from the player to the own track of a skip blend. */
        const val OWN_CROSS_MS = 60

        /** The player giving way to it later than this is worth a line in the log. */
        const val LATE_MS = 40L
        const val KEY_PAUSED_AT = "paused_at"
    }
}
