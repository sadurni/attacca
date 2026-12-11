package com.sadurni.attacca.ui.common

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.window.DialogWindowProvider

/**
 * The moving views' pace: all of them (Art-tacca, O'rama, World, side by side or alone) draw on
 * the same frames of the screen, so the window is put together once per frame of theirs instead
 * of once for each of them. Main thread.
 */
object FramePace {
    private val lastAt = LongArray(2) { Long.MIN_VALUE / 2 }

    /**
     * A frame of the views is ready to be shown: each change is one. Art-tacca's painting comes
     * from a thread of its own a moment after it is asked for; while it shows, the rest of the
     * window (O'rama, the player's time) follows it, so the window is put together once, with
     * all of it, instead of once for them and again when the painting arrives.
     */
    val beat = mutableLongStateOf(0L)

    /** How many views cover the whole screen now (what is behind them need not move meanwhile). */
    val covering = androidx.compose.runtime.mutableIntStateOf(0)

    /** How many Art-tacca paintings show in the window now (that lead the beat). */
    var artLeads = 0

    private var lastArtNs = Long.MIN_VALUE / 2

    /** A painting of Art-tacca's was drawn (main thread). */
    fun artFrame() {
        lastArtNs = System.nanoTime()
        step()
    }

    /** Where the song is, as the views show it (taken up on their frames, with the beat). */
    private val position = mutableLongStateOf(0L)
    private var positionSource: StateFlow<Long>? = null

    /** A new frame of the views: the song's place is taken up at once, so it shows on this frame too. */
    private fun step() {
        positionSource?.let { position.longValue = it.value }
        beat.longValue++
    }

    /**
     * Whether a view drawn in the window, and not leading, draws on its own on this screen frame:
     * when it is [due] and no painting leads (or the painting has not come for a while).
     */
    fun ownBeat(frameNanos: Long, fps60: Boolean): Boolean {
        if (!due(frameNanos, fps60)) return false
        if (artLeads > 0 && frameNanos - lastArtNs < ART_LATE_NS) return false
        step()
        return true
    }

    /** Where the song is, as the views show it: taken up on their frames only (not between them). */
    @Composable
    fun rememberPosition(flow: StateFlow<Long>): State<Long> {
        // (Taken up with each beat itself, not after it: a frame later would be a frame more.)
        remember(flow) { positionSource = flow }
        // (The player tells where it is only while someone listens: listened to, without redrawing.)
        androidx.compose.runtime.LaunchedEffect(flow) { flow.collect { } }
        // (Paused, a change by hand still shows: the views keep drawing then too.)
        return position
    }

    /** A painting this late leaves the rest to draw on its own meanwhile. */
    private const val ART_LATE_NS = 150_000_000L

    /**
     * Whether the screen frame at [frameNanos] (the frame clock's time, the same for every view in
     * that frame) is one to draw on, at 60 or 30 frames a second.
     */
    fun due(frameNanos: Long, fps60: Boolean): Boolean {
        val i = if (fps60) 1 else 0
        val last = lastAt[i]
        // (Another view already drew on this one.)
        if (frameNanos == last) return true
        if (frameNanos - last < (if (fps60) STEP_60 else STEP_30) - SLACK) return false
        lastAt[i] = frameNanos
        return true
    }

    private const val STEP_60 = 1_000_000_000L / 60
    private const val STEP_30 = 1_000_000_000L / 30

    /** (A screen frame early is still on time: the screen's own frames never fall exactly on ours.) */
    private const val SLACK = 4_000_000L
}

/**
 * While a moving view shows, the screen refreshes 60 times a second instead of faster (120 on
 * many phones): the views draw 30 or 60 frames a second, so nothing is lost, and the screen and
 * the graphics work far less.
 */
@Composable
fun CalmScreenRate(covers: Boolean = true): androidx.compose.ui.Modifier {
    val view = LocalView.current
    // (A strip of the views on Now playing asks the same, but covers nothing.)
    DisposableEffect(covers) {
        if (covers) FramePace.covering.intValue++
        onDispose { if (covers) FramePace.covering.intValue-- }
    }
    val fps60 = remember(com.sadurni.attacca.ui.orama.OramaShared.fpsChanged.intValue) {
        view.context.getSharedPreferences("orama", android.content.Context.MODE_PRIVATE).getBoolean("fps60", false)
    }
    DisposableEffect(view, fps60) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: (view.context as? Activity)?.window
        val display = view.display
        if (window == null || display == null) return@DisposableEffect onDispose { }
        val now = display.mode
        val calm = display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight && it.refreshRate >= CALM_HZ - 1f }
            .minByOrNull { it.refreshRate }
        val attributes = window.attributes
        val was = attributes.preferredDisplayModeId
        val wasRate = attributes.preferredRefreshRate
        val faster = calm != null && display.supportedModes.any { it.refreshRate > calm.refreshRate + 1f }
        if (calm != null && faster) {
            attributes.preferredDisplayModeId = calm.modeId
            attributes.preferredRefreshRate = calm.refreshRate
            window.attributes = attributes
        }
        // (Where the system lets the window say how often it changes, it says so: that decides.)
        val fps = if (fps60) 60f else 30f
        if (android.os.Build.VERSION.SDK_INT >= 35) runCatching {
            view.rootView.requestedFrameRate = fps
        }
        // The window's own top limit, where the system still takes it (60 at most while they show).
        val wasMax = maxRate(window, if (calm != null && faster) calm.refreshRate else null)
        // What the screen offers and does, for a report (with the logs kept).
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val report = Runnable {
            com.sadurni.attacca.ExitLog.note(
                view.context,
                "views: screen rates ${display.supportedModes.joinToString { "%.0f".format(java.util.Locale.ROOT, it.refreshRate) }}, " +
                    "asked ${calm?.let { "%.0f Hz (mode ${it.modeId})".format(java.util.Locale.ROOT, it.refreshRate) } ?: "nothing"}, " +
                    "top ${if (wasMax != null) "set" else "not taken"}, drawing ${fps.toInt()} fps with its votes${if (android.os.Build.VERSION.SDK_INT >= 35) "" else " (not before Android 15)"}; " +
                    "the screen at %.0f Hz after 5 s (Android ${android.os.Build.VERSION.RELEASE})".format(java.util.Locale.ROOT, display.refreshRate),
            )
        }
        if (faster && covers) handler.postDelayed(report, 5_000L)
        onDispose {
            handler.removeCallbacks(report)
            val a = window.attributes
            if (a.preferredDisplayModeId != was || a.preferredRefreshRate != wasRate) {
                a.preferredDisplayModeId = was
                a.preferredRefreshRate = wasRate
                window.attributes = a
            }
            if (wasMax != null) maxRate(window, wasMax)
            if (android.os.Build.VERSION.SDK_INT >= 35) runCatching {
                view.rootView.requestedFrameRate = android.view.View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
            }
        }
    }
    // Compose sets its own window's frame rate on each frame from what its drawings ask: they ask
    // for the views' pace (each frame of theirs is one of the screen's at most).
    val fps = if (fps60) 60f else 30f
    return if (android.os.Build.VERSION.SDK_INT >= 35) androidx.compose.ui.Modifier.preferredFrameRate(fps) else androidx.compose.ui.Modifier
}

/**
 * Sets the window's highest refresh rate (0 = no limit), where the system still lets an app set
 * it; gives back what it was, or null if it could not be set.
 */
private fun maxRate(window: android.view.Window, rate: Float?): Float? = runCatching {
    if (rate == null) return null
    val field = android.view.WindowManager.LayoutParams::class.java.getField("preferredMaxDisplayRefreshRate")
    val attributes = window.attributes
    val was = field.getFloat(attributes)
    field.setFloat(attributes, rate)
    window.attributes = attributes
    was
}.getOrNull()

private const val CALM_HZ = 60f
