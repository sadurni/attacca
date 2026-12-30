package com.sadurni.attacca.ui.chain

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.sadurni.attacca.R
import com.sadurni.attacca.app
import com.sadurni.attacca.chain.ChainLists
import com.sadurni.attacca.road.RoadCharacter
import com.sadurni.attacca.road.RoadSession
import com.sadurni.attacca.road.Weather
import com.sadurni.attacca.ui.PlayerViewModel
import com.sadurni.attacca.ui.settings.RadioRow
import com.sadurni.attacca.ui.settings.SwitchRow
import com.sadurni.attacca.ui.theme.AttaccaType
import com.sadurni.attacca.ui.theme.LocalAttaccaColors

/**
 * "On the road": the weather now (asked at each start, changed at any time on the way), how the
 * music meets the road, whether the route is drawn at the end; then the location is asked for
 * (refused, the music still follows the time, the sun and the weather) and the drive starts with
 * a list of its first tracks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoadDialog(viewModel: PlayerViewModel, choices: com.sadurni.attacca.settings.ListChoices = com.sadurni.attacca.settings.ListChoices(), from: String? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // The track to start from: the one given, or the playing one if so chosen (whole albums have none).
    val track by rememberSaveable { mutableStateOf<String?>(from ?: viewModel.nowPlaying.value.mediaId?.takeIf { !it.contains("://") }) }
    val seed = track?.takeIf { choices.albumsFrom == null }
    var fromSeed by rememberSaveable { mutableStateOf(from != null) }
    val road = context.app.road
    var weather by rememberSaveable { mutableStateOf(road.lastWeather) }
    var character by rememberSaveable { mutableStateOf(road.character) }
    var keepRoute by rememberSaveable { mutableStateOf(road.keepRoute) }
    var travel by rememberSaveable { mutableStateOf(road.chosenTravel) }
    var knowRoutes by rememberSaveable { mutableStateOf(road.knowRoutes) }
    var keepWay by rememberSaveable { mutableStateOf(road.keepWay) }
    var managing by rememberSaveable { mutableStateOf(false) }
    if (managing) RoutesDialog(onDismiss = { managing = false })
    fun go() {
        road.knowRoutes = knowRoutes
        road.keepWay = keepWay
        road.character = character
        road.keepRoute = keepRoute
        road.chosenTravel = travel
        onDismiss()
        startRoad(viewModel, weather, choices, seed = seed.takeIf { fromSeed })
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { go() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.road_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint(stringResource(R.string.road_intro))
                if (seed != null) {
                    SwitchRow(stringResource(R.string.road_seed_from, trackTitle(seed)), fromSeed, { fromSeed = it })
                    Hint(stringResource(R.string.road_seed_hint))
                }
                Text(stringResource(R.string.road_travel), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((t, label) in listOf(
                        com.sadurni.attacca.road.Travel.FOOT to R.string.route_travel_foot,
                        com.sadurni.attacca.road.Travel.BIKE to R.string.route_travel_bike,
                        com.sadurni.attacca.road.Travel.CAR to R.string.route_travel_car,
                    )) FilterChip(selected = travel == t, onClick = { travel = t }, label = { Text(stringResource(label)) })
                }
                Text(stringResource(R.string.road_weather), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                WeatherChips(weather) { weather = it }
                Hint(stringResource(R.string.road_weather_hint))
                Text(stringResource(R.string.road_character), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                RadioRow(stringResource(R.string.road_character_accompany), character == RoadCharacter.ACCOMPANY) { character = RoadCharacter.ACCOMPANY }
                Hint(stringResource(R.string.road_character_accompany_hint))
                RadioRow(stringResource(R.string.road_character_balance), character == RoadCharacter.BALANCE) { character = RoadCharacter.BALANCE }
                Hint(stringResource(R.string.road_character_balance_hint))
                SwitchRow(stringResource(R.string.road_know_routes), knowRoutes, { knowRoutes = it })
                Hint(stringResource(R.string.road_know_routes_hint))
                SwitchRow(stringResource(R.string.road_keep_way), keepWay, { keepWay = it })
                Hint(stringResource(R.string.road_keep_way_hint))
                TextButton(onClick = { managing = true }, modifier = Modifier.padding(start = 4.dp)) { Text(stringResource(R.string.routes_title) + "…") }
                SwitchRow(stringResource(R.string.road_keep_route), keepRoute, { keepRoute = it })
                Hint(stringResource(R.string.road_keep_route_hint))
                Hint(stringResource(R.string.road_list_hint))
                Hint(stringResource(R.string.road_privacy))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (granted) go() else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) { Text(stringResource(R.string.road_start)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Starts a drive with [weather] and plays its first tracks (for the road's tone before positions come). */
fun startRoad(
    viewModel: PlayerViewModel,
    weather: Weather,
    choices: com.sadurni.attacca.settings.ListChoices = com.sadurni.attacca.settings.ListChoices(),
    routes: List<com.sadurni.attacca.road.RoutesFollow.Way> = emptyList(),
    seed: String? = null,
) {
    val road = viewModel.getApplication<android.app.Application>().app.road
    // A new drive: the one under way (another road list) ends first.
    if (road.active) road.stop()
    road.start(weather, choices.moods, choices.families, along = routes, albums = choices.albumsFrom, strictMoods = choices.strictMoods, seed = seed)
    val tone = road.nextTone()
    viewModel.makeList(
        ChainLists.Kind.ROAD,
        seeds = listOfNotNull(seed),
        choices = viewModel.getApplication<android.app.Application>().app.chainLists.choicesByDefault().copy(moods = choices.moods, strictMoods = choices.strictMoods, families = choices.families, albumsFrom = choices.albumsFrom),
        extra = ChainLists.MakeExtra(energies = List(FIRST_TRACKS) { tone.energy }, positivities = List(FIRST_TRACKS) { tone.positivity }, fidelity = 0.7f),
    )
}

/** A track's title (its file name when it has none). */
internal fun trackTitle(path: String): String =
    com.sadurni.attacca.library.TrackSort.cachedTags(path)?.title?.ifBlank { null } ?: java.io.File(path).nameWithoutExtension

/** The weather to choose from, as chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeatherChips(selected: Weather, onSelect: (Weather) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (w in Weather.entries) {
            FilterChip(selected = selected == w, onClick = { onSelect(w) }, label = { Text(stringResource(RoadSession.weatherName(w))) })
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = AttaccaType.secondary, color = LocalAttaccaColors.current.textGrayed, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 4.dp))
}

/** A drive starts with this many tracks; the rest come one at a time for the road. */
private const val FIRST_TRACKS = 2
