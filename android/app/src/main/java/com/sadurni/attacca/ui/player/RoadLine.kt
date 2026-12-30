package com.sadurni.attacca.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sadurni.attacca.R
import com.sadurni.attacca.app
import com.sadurni.attacca.road.RoadSession
import com.sadurni.attacca.road.Weather
import com.sadurni.attacca.ui.theme.AttaccaType
import com.sadurni.attacca.ui.theme.LocalAccent
import com.sadurni.attacca.ui.theme.LocalAttaccaColors

/**
 * On the road, in the list box: what the way is now ("Motorway · dusk · 1 h 20 min · 86 km"),
 * the weather (a tap changes it) and "End". Nothing when no drive is under way.
 */
@Composable
fun RoadLine() {
    val road = LocalContext.current.app.road
    val live by road.live.collectAsStateWithLifecycle()
    val now = live ?: return
    var choosing by remember { mutableStateOf(false) }
    var music by remember { mutableStateOf(false) }
    val colors = LocalAttaccaColors.current
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            road.summary(now),
            fontSize = AttaccaType.secondary,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box {
            Text(
                stringResource(RoadSession.weatherName(now.weather)),
                fontSize = AttaccaType.secondary,
                color = LocalAccent.current,
                modifier = Modifier.clickable { choosing = true }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                for (w in Weather.entries) {
                    DropdownMenuItem(
                        text = { Text(stringResource(RoadSession.weatherName(w)), fontWeight = if (w == now.weather) FontWeight.SemiBold else null) },
                        onClick = {
                            road.setWeather(w)
                            choosing = false
                        },
                    )
                }
                // Whether Art-tacca draws the route at the end (a road list keeps it for the next times).
                androidx.compose.material3.HorizontalDivider()
                // The moods and families the drive keeps to (from the next song on).
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.more_lists_narrow) + "…") },
                    onClick = { choosing = false; music = true },
                )
                // The track whose like the drive keeps to: the playing one, or none (whole albums have none).
                if (road.albumsFrom == null) {
                    val seed = road.seed
                    val playing = road.playingTrack()
                    if (playing != null && playing != seed) DropdownMenuItem(
                        text = { Text(stringResource(R.string.road_seed_set)) },
                        onClick = { choosing = false; road.seed = playing },
                    )
                    if (seed != null) DropdownMenuItem(
                        text = { Text(stringResource(R.string.road_seed_remove, com.sadurni.attacca.ui.chain.trackTitle(seed))) },
                        onClick = { choosing = false; road.seed = null },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.road_keep_route)) },
                    trailingIcon = { androidx.compose.material3.Checkbox(checked = now.keepRoute, onCheckedChange = null) },
                    onClick = { road.keepRoute = !now.keepRoute },
                )
                var keepWay by remember { mutableStateOf(road.keepWay) }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.road_keep_way)) },
                    trailingIcon = { androidx.compose.material3.Checkbox(checked = keepWay, onCheckedChange = null) },
                    onClick = {
                        keepWay = !keepWay
                        road.keepWay = keepWay
                    },
                )
            }
        }
        if (music) {
            var choices by remember {
                mutableStateOf(com.sadurni.attacca.settings.ListChoices(moods = road.moods, strictMoods = road.strictMoods, families = road.families))
            }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { music = false },
                title = { Text(stringResource(R.string.more_lists_narrow)) },
                text = {
                    androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                        com.sadurni.attacca.ui.chain.MusicToInclude(choices, folded = false) { choices = it }
                        com.sadurni.attacca.ui.settings.Hint(stringResource(R.string.road_music_hint))
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton({
                        road.setMusic(choices.moods, choices.strictMoods, choices.families)
                        music = false
                    }) { Text(stringResource(R.string.ok)) }
                },
            )
        }
        Text(
            stringResource(R.string.road_end),
            fontSize = AttaccaType.secondary,
            color = LocalAccent.current,
            modifier = Modifier.clickable { road.stop() }.padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
        )
    }
}
