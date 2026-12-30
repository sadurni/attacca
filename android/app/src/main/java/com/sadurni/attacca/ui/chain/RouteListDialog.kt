package com.sadurni.attacca.ui.chain

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sadurni.attacca.R
import com.sadurni.attacca.app
import com.sadurni.attacca.road.RoadCharacter
import com.sadurni.attacca.road.RoutePlan
import com.sadurni.attacca.road.RoutesFollow
import com.sadurni.attacca.road.SavedRoutes
import com.sadurni.attacca.ui.settings.RadioRow
import com.sadurni.attacca.ui.theme.AttaccaType
import com.sadurni.attacca.ui.theme.LocalAttaccaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A route read ahead: the road's tone every [RoutePlan.STEP_MS] of the drive, and the list's name. */
class RouteTones(val name: String, val energies: List<Float>, val positivities: List<Float>, val routeFile: String? = null)

/**
 * A list for a route (a GPX file: one planned in any route planner, or a trip recorded): the
 * weather expected and how the music meets the road, then the file; the list fills the drive's
 * time, each track for the road where it will play.
 */
@Composable
fun RouteListDialog(
    @Suppress("UNUSED_PARAMETER") count: Int,
    onDismiss: () -> Unit,
    initial: Uri? = null,
    /** Follow the routes chosen live (On the road along the one taken), with the weather chosen. */
    onFollow: (List<RoutesFollow.Way>, com.sadurni.attacca.road.Weather) -> Unit = { _, _ -> },
    onReady: (RouteTones) -> Unit,
) {
    val context = LocalContext.current
    val road = context.app.road
    val scope = rememberCoroutineScope()
    var weather by rememberSaveable { mutableStateOf(road.lastWeather) }
    var character by rememberSaveable { mutableStateOf(road.character) }
    // How it is travelled; null: as the file shows (a planned route without times: by car).
    var travel by rememberSaveable { mutableStateOf<com.sadurni.attacca.road.Travel?>(null) }
    var busy by rememberSaveable { mutableStateOf(false) }
    // Live along it (a list made as it is travelled), else the whole list made now.
    var follow by rememberSaveable { mutableStateOf(false) }
    var pending by androidx.compose.runtime.remember { mutableStateOf<List<RoutesFollow.Way>>(emptyList()) }
    // The routes kept that are followed: one, or several ways to get there.
    var chosen by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    if (initial != null && follow) androidx.compose.runtime.LaunchedEffect(initial) {
        // The file opened: kept with the rest, and chosen.
        val route = withContext(Dispatchers.IO) { SavedRoutes.addAll(context, listOf(initial)) }.files.firstOrNull()
        if (route == null) android.widget.Toast.makeText(context, R.string.route_unreadable, android.widget.Toast.LENGTH_SHORT).show()
        else if (route !in chosen) chosen = chosen + route
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (pending.isNotEmpty()) onFollow(pending, weather) }
    fun go() {
        busy = true
        scope.launch {
            val ways = withContext(Dispatchers.IO) { SavedRoutes.ways(context, chosen, others = false, travel) }
            busy = false
            if (ways.isEmpty()) {
                android.widget.Toast.makeText(context, R.string.route_unreadable, android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            road.character = character
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted) onFollow(ways, weather) else {
                pending = ways
                ask.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
    }
    fun use(uri: Uri) {
        busy = true
        scope.launch {
            val tones = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return@runCatching null
                    val plan = RoutePlan.parse(text, travel) ?: return@runCatching null
                    // A recorded trip at its own time; a planned route from now.
                    val depart = if (plan.timed) plan.fixes.first().timeMs else System.currentTimeMillis()
                    val steps = plan.tones(depart, weather, character)
                    if (steps.isEmpty()) return@runCatching null
                    val file = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
                    val minutes = (plan.durationMs / 60_000L).toInt()
                    val time = if (minutes >= 60) context.getString(R.string.road_hours_minutes, minutes / 60, minutes % 60) else context.getString(R.string.road_minutes, minutes)
                    val name = listOfNotNull(plan.name ?: file ?: context.getString(R.string.more_lists_route), time, context.getString(R.string.road_km, plan.distanceKm.toInt())).joinToString(" · ")
                    RouteTones(name, steps.map { it.first.energy }, steps.map { it.first.positivity }, com.sadurni.attacca.road.ListRoutes.prepare(context, plan))
                }.getOrNull()
            }
            busy = false
            if (tones == null) {
                android.widget.Toast.makeText(context, R.string.route_unreadable, android.widget.Toast.LENGTH_SHORT).show()
            } else {
                road.character = character
                onReady(tones)
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::use) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.more_lists_route)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint(stringResource(R.string.route_intro))
                Text(stringResource(R.string.route_travel), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                TravelChips(travel) { travel = it }
                Hint(stringResource(R.string.route_travel_hint))
                Text(stringResource(R.string.road_weather), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                WeatherChips(weather) { weather = it }
                Text(stringResource(R.string.road_character), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                RadioRow(stringResource(R.string.road_character_accompany), character == RoadCharacter.ACCOMPANY) { character = RoadCharacter.ACCOMPANY }
                RadioRow(stringResource(R.string.road_character_balance), character == RoadCharacter.BALANCE) { character = RoadCharacter.BALANCE }
                com.sadurni.attacca.ui.settings.SwitchRow(stringResource(R.string.route_follow), follow, { follow = it })
                Hint(stringResource(R.string.route_follow_hint))
                if (follow) {
                    Text(stringResource(R.string.routes_title), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                    Hint(stringResource(R.string.routes_choose_hint))
                    RouteRows(chosen.toSet()) { chosen = it.toList() }
                }
                if (busy) Text(stringResource(R.string.picture_reading), fontSize = AttaccaType.secondary, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (!follow || chosen.isNotEmpty()), onClick = { if (follow) go() else if (initial != null) use(initial) else pick.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream", "*/*")) }) {
                Text(stringResource(if (follow) R.string.route_start else if (initial == null) R.string.route_choose else R.string.text_make))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** How the route is travelled, as chips (null: as the file shows). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TravelChips(selected: com.sadurni.attacca.road.Travel?, onSelect: (com.sadurni.attacca.road.Travel?) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        for ((t, label) in listOf(
            null to R.string.route_travel_auto,
            com.sadurni.attacca.road.Travel.FOOT to R.string.route_travel_foot,
            com.sadurni.attacca.road.Travel.BIKE to R.string.route_travel_bike,
            com.sadurni.attacca.road.Travel.CAR to R.string.route_travel_car,
        )) {
            androidx.compose.material3.FilterChip(selected = selected == t, onClick = { onSelect(t) }, label = { Text(stringResource(label)) })
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = AttaccaType.secondary, color = LocalAttaccaColors.current.textGrayed, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 4.dp))
}
