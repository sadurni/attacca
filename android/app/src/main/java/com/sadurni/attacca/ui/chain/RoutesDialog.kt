package com.sadurni.attacca.ui.chain

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sadurni.attacca.R
import com.sadurni.attacca.road.SavedRoutes
import com.sadurni.attacca.road.Travel
import com.sadurni.attacca.ui.common.PickerMemory
import com.sadurni.attacca.ui.settings.NameDialog
import com.sadurni.attacca.ui.theme.AttaccaType
import com.sadurni.attacca.ui.theme.LocalAccent
import com.sadurni.attacca.ui.theme.LocalAttaccaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.cos

/** The GPX routes kept on the device: seen (each with its drawing and the lists it was used in), added, renamed and removed. */
@Composable
fun RoutesDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.routes_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.routes_hint), fontSize = AttaccaType.secondary, color = LocalAttaccaColors.current.textGrayed, modifier = Modifier.padding(bottom = 8.dp))
                RouteRows()
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/**
 * The routes kept, a row each, and a button to add more; with [selected], each with a box to
 * choose it ([onSelect] gets the files chosen; those just added are chosen too).
 */
@Composable
fun RouteRows(selected: Set<String>? = null, onSelect: (Set<String>) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var routes by remember { mutableStateOf<List<SavedRoutes.Route>?>(null) }
    var version by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(0 to 0) }
    var open by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<SavedRoutes.Route?>(null) }
    var removing by remember { mutableStateOf<SavedRoutes.Route?>(null) }
    var repeated by remember { mutableStateOf<List<SavedRoutes.Repeated>?>(null) }
    LaunchedEffect(version, selected) { routes = withContext(Dispatchers.IO) { SavedRoutes.dated(context) } }
    val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            reading = 0 to uris.size
            busy = true
            val added = withContext(Dispatchers.IO) { SavedRoutes.addAll(context, uris) { reading = it to uris.size } }
            reading = 0 to 0
            busy = false
            val said = listOfNotNull(
                context.getString(R.string.routes_added, added.fresh).takeIf { added.fresh > 0 },
                context.getString(R.string.routes_replaced, added.replaced).takeIf { added.replaced > 0 },
                context.getString(R.string.routes_repeated, added.repeated).takeIf { added.repeated > 0 },
                context.getString(R.string.routes_unread, added.unread).takeIf { added.unread > 0 },
            ).joinToString(" · ")
            android.widget.Toast.makeText(context, said, android.widget.Toast.LENGTH_LONG).show()
            if (selected != null) onSelect(selected + added.files)
            version++
        }
    }
    val grayed = LocalAttaccaColors.current.textGrayed
    // By date, the latest first, unless changed; kept for the next time.
    val sorting = remember { context.getSharedPreferences("routes", android.content.Context.MODE_PRIVATE) }
    var by by remember { mutableStateOf(sorting.getString("order", null) ?: if (sorting.getBoolean("by_name", false)) "name" else "date") }
    var upwards by remember { mutableStateOf(sorting.getBoolean("upwards", false)) }
    val list = remember(routes, by, upwards) {
        val names = java.text.Collator.getInstance()
        val order = if (by == "name") Comparator<SavedRoutes.Route> { a, b -> names.compare(a.name, b.name) }.thenByDescending { it.dateMs }
        else if (by == "times") compareBy<SavedRoutes.Route> { it.times }.thenBy { it.dateMs }
        else compareBy<SavedRoutes.Route> { it.dateMs }.thenComparator { a, b -> names.compare(a.name, b.name) }
        routes?.sortedWith(if (upwards) order else order.reversed())
    }
    // (Above the routes: there may be hundreds.)
    if (busy) Text(if (reading.second > 1) "${reading.first + 1} / ${reading.second}" else "…", fontSize = AttaccaType.body)
    TextButton(enabled = !busy, onClick = { add.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream", "*/*")) }) {
        Text(stringResource(R.string.routes_add))
    }
    if (selected == null && list.orEmpty().size > 1) TextButton(enabled = !busy, onClick = {
        scope.launch {
            busy = true
            val found = withContext(Dispatchers.Default) { SavedRoutes.repeated(context) }
            busy = false
            if (found.isEmpty()) android.widget.Toast.makeText(context, R.string.routes_repeated_none, android.widget.Toast.LENGTH_SHORT).show()
            else repeated = found
        }
    }) { Text(stringResource(R.string.routes_find_repeated)) }
    if (selected == null && remember { SavedRoutes.mayStore(context) }) RoutesFolder(enabled = !busy, onBusy = { busy = it }, onMoved = { version++ })
    if (list != null && list.size > 1) {
        // How many there are, and of each kind (a planned one may be travelled any way).
        val kinds = listOf(
            com.sadurni.attacca.road.Travel.FOOT to R.string.route_travel_foot,
            com.sadurni.attacca.road.Travel.BIKE to R.string.route_travel_bike,
            com.sadurni.attacca.road.Travel.CAR to R.string.route_travel_car,
        ).mapNotNull { (t, name) -> list.count { it.timed && it.travel == t }.takeIf { it > 0 }?.let { "${stringResource(name)}: $it" } }
        Text("${stringResource(R.string.routes_title)}: ${list.size}", fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
        if (kinds.isNotEmpty()) Text(kinds.joinToString(" · "), fontSize = AttaccaType.secondary, color = grayed)
        // The one chosen, tapped again, turns the order round.
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
            for ((what, label) in listOf("date" to R.string.routes_date, "times" to R.string.routes_by_times, "name" to R.string.info_name)) androidx.compose.material3.FilterChip(
                selected = by == what,
                onClick = {
                    // (A new one begins as usual: the latest or the most taken first, or from A.)
                    upwards = if (by == what) !upwards else what == "name"
                    by = what
                    sorting.edit().putString("order", by).putBoolean("upwards", upwards).apply()
                },
                label = { Text(stringResource(label) + if (by != what) "" else if (upwards) " ↑" else " ↓") },
            )
        }
    }
    if (list != null && list.isEmpty()) Text(stringResource(R.string.routes_none), fontSize = AttaccaType.body, modifier = Modifier.padding(vertical = 8.dp))
    for (r in list.orEmpty()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { open = if (open == r.file) null else r.file }.padding(vertical = 6.dp),
        ) {
            if (selected != null) Checkbox(checked = r.file in selected, onCheckedChange = { onSelect(if (it) selected + r.file else selected - r.file) })
            Column(Modifier.weight(1f)) {
                Text(r.name, fontSize = AttaccaType.body)
                Text(about(r), fontSize = AttaccaType.secondary, color = grayed)
            }
        }
        if (open == r.file) {
            Shape(r)
            val names = r.lists.map(::File).filter { it.isFile }.map { it.nameWithoutExtension }
            Text(
                if (names.isEmpty()) stringResource(R.string.routes_no_list) else stringResource(R.string.routes_lists, names.joinToString(", ")),
                fontSize = AttaccaType.secondary, color = grayed,
            )
            Row {
                IconButton(onClick = { renaming = r }) { Icon(Icons.Rounded.Edit, stringResource(R.string.list_rename), tint = LocalAccent.current) }
                IconButton(onClick = { removing = r }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete), tint = LocalAccent.current) }
            }
        }
    }
    repeated?.let { found ->
        AlertDialog(
            onDismissRequest = { repeated = null },
            title = { Text(stringResource(R.string.routes_find_repeated)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.routes_repeated_hint), fontSize = AttaccaType.secondary, color = grayed)
                    for (g in found) {
                        Text(stringResource(R.string.routes_repeated_keep, g.keep.name), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 10.dp))
                        Text(stringResource(R.string.routes_repeated_remove, g.older.joinToString(", ") { it.name }), fontSize = AttaccaType.secondary, color = grayed)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    repeated = null
                    scope.launch {
                        withContext(Dispatchers.IO) { SavedRoutes.leaveLatest(context, found) }
                        version++
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { repeated = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    renaming?.let { r ->
        NameDialog(stringResource(R.string.list_rename), r.name, onConfirm = { name ->
            renaming = null
            scope.launch {
                withContext(Dispatchers.IO) { SavedRoutes.rename(context, r, name) }
                version++
            }
        }, onDismiss = { renaming = null })
    }
    removing?.let { r ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(r.name) },
            text = { Text(stringResource(R.string.routes_remove)) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch {
                        withContext(Dispatchers.IO) { SavedRoutes.delete(context, r) }
                        if (selected != null) onSelect(selected - r.file)
                        version++
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The folder the routes are kept in: a tap chooses another, and they go there. */
@Composable
private fun RoutesFolder(enabled: Boolean, onBusy: (Boolean) -> Unit, onMoved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf(SavedRoutes.chosenFolder(context)) }
    fun move(path: String?) {
        scope.launch {
            onBusy(true)
            val moved = withContext(Dispatchers.IO) { SavedRoutes.setFolder(context, path) }
            onBusy(false)
            if (!moved) android.widget.Toast.makeText(context, R.string.routes_folder_failed, android.widget.Toast.LENGTH_LONG).show()
            chosen = SavedRoutes.chosenFolder(context)
            onMoved()
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { PickerMemory.put(context, PickerMemory.ROUTES_FOLDER, it) }
        val path = uri?.let { com.sadurni.attacca.library.UriPaths.treePath(it) }
        if (path != null) move(path)
        else if (uri != null) android.widget.Toast.makeText(context, R.string.music_folder_unsupported, android.widget.Toast.LENGTH_SHORT).show()
    }
    val grayed = LocalAttaccaColors.current.textGrayed
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { pick.launch(PickerMemory.get(context, PickerMemory.ROUTES_FOLDER)) }.padding(vertical = 6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.routes_folder), fontSize = AttaccaType.body)
            Text((chosen ?: SavedRoutes.usualFolder).absolutePath, fontSize = AttaccaType.secondary, color = grayed)
        }
        if (chosen != null) TextButton(enabled = enabled, onClick = { move(null) }) { Text(stringResource(R.string.auto_backup_folder_default)) }
    }
    Text(stringResource(R.string.routes_folder_hint), fontSize = AttaccaType.secondary, color = grayed)
}

/** "12.3 km · On foot · 2 h 5 min · Made: 4". */
@Composable
private fun about(r: SavedRoutes.Route): String {
    val time = if (r.minutes >= 60) stringResource(R.string.road_hours_minutes, r.minutes / 60, r.minutes % 60) else stringResource(R.string.road_minutes, r.minutes)
    // (How it goes and how long are only a recorded trip's: a planned one takes what each way takes.)
    val how = stringResource(when (r.travel) {
        Travel.FOOT -> R.string.route_travel_foot
        Travel.BIKE -> R.string.route_travel_bike
        Travel.CAR -> R.string.route_travel_car
    })
    val km = String.format(java.util.Locale.getDefault(), "%.1f km", r.km)
    val date = if (r.dateMs > 1L) java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(r.dateMs)) else null
    return listOfNotNull(date, km, how.takeIf { r.timed }, time.takeIf { r.timed }, if (r.times > 0) stringResource(R.string.routes_times, r.times) else null).joinToString(" · ")
}

/** The route's drawing, north up: a ring where it starts, a dot where it ends. */
@Composable
private fun Shape(route: SavedRoutes.Route) {
    val context = LocalContext.current
    var points by remember(route.file) { mutableStateOf<List<Pair<Double, Double>>>(emptyList()) }
    LaunchedEffect(route.file) { points = withContext(Dispatchers.IO) { SavedRoutes.shape(context, route) } }
    val accent = LocalAccent.current
    Canvas(Modifier.fillMaxWidth().height(160.dp).padding(vertical = 8.dp)) {
        if (points.size < 2) return@Canvas
        val narrow = cos(Math.toRadians(points[0].first))
        val west = points.minOf { it.second }
        val north = points.maxOf { it.first }
        val wide = ((points.maxOf { it.second } - west) * narrow).coerceAtLeast(1e-6)
        val tall = (north - points.minOf { it.first }).coerceAtLeast(1e-6)
        val edge = 8.dp.toPx()
        val k = minOf((size.width - edge * 2) / wide, (size.height - edge * 2) / tall)
        val left = (size.width - wide * k) / 2
        val top = (size.height - tall * k) / 2
        fun at(p: Pair<Double, Double>) = Offset((left + (p.second - west) * narrow * k).toFloat(), (top + (north - p.first) * k).toFloat())
        val path = Path()
        points.forEachIndexed { i, p -> at(p).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
        drawPath(path, accent, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(accent, 7.dp.toPx(), at(points.first()), style = Stroke(2.dp.toPx()))
        drawCircle(accent, 4.dp.toPx(), at(points.last()))
    }
}
