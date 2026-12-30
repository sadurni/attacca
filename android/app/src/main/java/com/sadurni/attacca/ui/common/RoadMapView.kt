package com.sadurni.attacca.ui.common

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.sadurni.attacca.R
import com.sadurni.attacca.app
import com.sadurni.attacca.road.ListRoutes
import com.sadurni.attacca.road.RoadFix
import com.sadurni.attacca.road.RoadMap
import com.sadurni.attacca.ui.PlayerViewModel
import com.sadurni.attacca.ui.theme.LocalAccent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.cos

/** The way there is to draw now (null: none), for the views' buttons too. */
private val mapNow = mutableStateOf<RoadMap?>(null)

/** Whether the playing list was made for a route and goes along it by the time played (no drive under way). */
val alongByTime = mutableStateOf(false)

/** How long the playing list has gone on: the songs before the playing one, and what has sounded of it. */
fun listElapsedMs(viewModel: PlayerViewModel): Long =
    viewModel.queue.value.take(viewModel.nowPlaying.value.index.coerceAtLeast(0)).sumOf { it.durationMs.coerceAtLeast(0L) } + viewModel.positionMs.value

/** The way a little at a time: it moves slowly, and the views are drawn all along. */
private const val EVERY_MS = 3000L

/** The ways ahead, opaque: where several go together they are one line. */
private val AHEAD = Color(0xFFC4C4C8)

/**
 * The small drawing of the way over a view: what is made in the accent colour, what may come in
 * grey (every route still possible). On the road, by the GPS; a list made for a route without it,
 * by the time played. A tap shows it close about where one is, or whole again. Dragged anywhere, it
 * stays there for all the views.
 */
@Composable
fun RoadMapView(viewModel: PlayerViewModel) {
    val context = LocalContext.current
    val app = context.app
    val ui by app.settings.ui.collectAsStateWithLifecycle()
    val live by app.road.live.collectAsStateWithLifecycle()
    val driving = live != null
    val prefs = remember { context.getSharedPreferences("orama", Context.MODE_PRIVATE) }
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(driving, queue) {
        val plan = if (driving) null else withContext(Dispatchers.IO) { ListRoutes.of(context, queue.map { it.mediaId }) }
        alongByTime.value = plan != null
        if (!driving && plan == null) {
            mapNow.value = null
            return@LaunchedEffect
        }
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val elapsed = listElapsedMs(viewModel)
                mapNow.value = withContext(Dispatchers.Default) {
                    if (plan == null) app.road.map()
                    else RoadMap.at(plan, elapsed)
                }?.takeIf { it.drawable }
                delay(if (prefs.getBoolean("map_close", false)) EVERY_MS / 2 else EVERY_MS)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { mapNow.value = null; alongByTime.value = false } }
    val map = mapNow.value ?: return
    if (!ui.routeMap) return

    // Where it is, as a share of the room there is (upright or on its side, about the same place).
    var x by remember { mutableFloatStateOf(prefs.getFloat("map_x", 0f)) }
    var y by remember { mutableFloatStateOf(prefs.getFloat("map_y", 0.22f)) }
    val accent = LocalAccent.current
    var close by remember { mutableStateOf(prefs.getBoolean("map_close", false)) }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)) {
        val side = 124.dp
        val density = LocalDensity.current
        val roomX = with(density) { (maxWidth - side).toPx() }.coerceAtLeast(1f)
        val roomY = with(density) { (maxHeight - side).toPx() }.coerceAtLeast(1f)
        Box(
            Modifier
                .offset { IntOffset((x * roomX).toInt(), (y * roomY).toInt()) }
                .size(side)
                .pointerInput(roomX, roomY) {
                    detectDragGestures(onDragEnd = { prefs.edit().putFloat("map_x", x).putFloat("map_y", y).apply() }) { change, by ->
                        change.consume()
                        x = (x + by.x / roomX).coerceIn(0f, 1f)
                        y = (y + by.y / roomY).coerceIn(0f, 1f)
                    }
                }
                .pointerInput(Unit) { detectTapGestures {
                        close = !close
                        prefs.edit().putBoolean("map_close", close).apply()
                    } }
                .graphicsLayer()
                .clip(RoundedCornerShape(16.dp))
                .background(com.sadurni.attacca.ui.orama.PANEL.copy(alpha = 0.72f), RoundedCornerShape(16.dp))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(16.dp))
                .drawWithCache {
                    // Close: a square about where one is, in the middle. Whole: all of it, as large as it fits
                    // (just set off with no route known, a few metres do not fill it: some 300 m at least).
                    val near = map.close.takeIf { close }
                    val all = if (near != null) listOf(near.here) else map.made + map.ahead.flatten()
                    val narrow = cos(Math.toRadians(all.first().lat))
                    val west = all.minOf { it.lon }
                    val north = all.maxOf { it.lat }
                    val wide = (all.maxOf { it.lon } - west) * narrow
                    val tall = north - all.minOf { it.lat }
                    val k = if (near != null) size.width / (near.acrossM / 111_320.0) else (size.width - 28.dp.toPx()) / maxOf(wide, tall, 0.0027)
                    val left = (size.width - wide * k) / 2
                    val top = (size.height - tall * k) / 2
                    fun at(p: RoadFix) = Offset((left + (p.lon - west) * narrow * k).toFloat(), (top + (north - p.lat) * k).toFloat())
                    fun line(points: List<RoadFix>) = Path().apply { points.forEachIndexed { i, p -> at(p).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
                    val ahead = (near?.ahead ?: map.ahead.filter { it.size >= 2 }).map(::line)
                    val made = (near?.made ?: listOf(map.made)).map(::line)
                    val here = (near?.here ?: map.made.lastOrNull())?.let(::at)
                    val more = if (near != null) 1.5f else 1f
                    val thin = Stroke(2.dp.toPx() * more, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val thick = Stroke(3.dp.toPx() * more, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    onDrawBehind {
                        for (p in ahead) drawPath(p, AHEAD, style = thin)
                        for (p in made) drawPath(p, accent, style = thick)
                        here?.let {
                            drawCircle(Color.White, 5.dp.toPx(), it)
                            drawCircle(accent, 3.5.dp.toPx(), it)
                        }
                    }
                },
        )
    }
}

/** The views' button that shows or hides the drawing of the way; only while there is one. */
@Composable
fun RoadMapButton(modifier: Modifier = Modifier, onUsed: () -> Unit) {
    if (mapNow.value == null) return
    val settings = LocalContext.current.app.settings
    val ui by settings.ui.collectAsStateWithLifecycle()
    IconButton(modifier = modifier, onClick = { onUsed(); settings.updateUi { it.copy(routeMap = !it.routeMap) } }) {
        Icon(Icons.Rounded.Map, stringResource(R.string.road_map), tint = if (ui.routeMap) LocalAccent.current else Color.White)
    }
}
