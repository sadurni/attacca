package com.sadurni.attacca.ui.chain

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sadurni.attacca.R
import com.sadurni.attacca.app
import com.sadurni.attacca.library.TrackSort
import com.sadurni.attacca.ui.common.Icon
import com.sadurni.attacca.ui.common.IconButton
import com.sadurni.attacca.ui.theme.AttaccaType
import com.sadurni.attacca.ui.theme.LocalAttaccaColors
import java.io.File

/** Most tracks a made list can be asked for. */
const val MAX_LIST_COUNT = 10_000

/** The usual sizes, a tap away wherever the tracks of a list are asked. */
private val COUNT_CHOICES = listOf(50, 100, 150, 300, 500)

/** The tracks asked for in [text], or [fallback] when it is not a number; at least 2. */
fun listCountOf(text: String, fallback: Int): Int = text.toIntOrNull()?.coerceIn(2, MAX_LIST_COUNT) ?: fallback

/** The same, with a length asked too ([minutes]): left empty, 0 (as many tracks as that time usually takes). */
fun listCountOf(text: String, fallback: Int, minutes: Int): Int = if (text.isBlank() && minutes > 0) 0 else listCountOf(text, fallback)

/** Longest length a made list can be asked for, minutes (100 hours). */
const val MAX_LIST_MINUTES = 6000

/** The list's length asked for in [text], minutes; 0 (any) when empty. */
fun listMinutesOf(text: String): Int = text.toIntOrNull()?.coerceIn(0, MAX_LIST_MINUTES) ?: 0

/** How a length in minutes shows in its field: empty for any. */
fun minutesText(minutes: Int): String = if (minutes > 0) minutes.toString() else ""

/** One chip per usual size; the one matching [value] is on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CountChips(value: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (n in COUNT_CHOICES) {
            FilterChip(selected = value == n.toString(), onClick = { onPick(n.toString()) }, label = { Text("$n") })
        }
    }
}

/**
 * "Tracks per list", a number field and the usual sizes as chips; with [minutes], the list's length
 * below (empty: any). In Settings they are the defaults; where a list is made, that list's only.
 */
@Composable
fun TrackCountField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, minutes: String? = null, onMinutes: (String) -> Unit = {}) {
    Column(modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tracks_per_list), fontSize = AttaccaType.body, modifier = Modifier.weight(1f).padding(end = 8.dp))
            OutlinedTextField(
                value = value,
                onValueChange = { text -> onChange(text.filter(Char::isDigit).take(5)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(96.dp),
            )
        }
        CountChips(value, onChange)
        if (minutes != null) ListMinutesField(minutes, onMinutes)
    }
}

/** The list's length in minutes (empty: any), with what asking both does. */
@Composable
fun ListMinutesField(value: String, onChange: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Text(stringResource(R.string.list_minutes), fontSize = AttaccaType.body, modifier = Modifier.weight(1f).padding(end = 8.dp))
        OutlinedTextField(
            value = value,
            onValueChange = { text -> onChange(text.filter(Char::isDigit).take(4)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.width(96.dp),
        )
    }
    Text(stringResource(R.string.list_minutes_hint), fontSize = AttaccaType.caption, color = LocalAttaccaColors.current.textGrayed)
}

/**
 * The options of one list about to be made, starting from the defaults (Settings → Chaining and
 * Inclusion list) and never changing them: its tracks and whether it takes only the included ones.
 * [header] shows what the list is (a bridge's two ends…); [onMake] gets the tracks and the choice.
 */
@Composable
fun ListOptionsDialog(
    title: String,
    onDismiss: () -> Unit,
    onMake: (count: Int, onlyIncluded: Boolean, choices: com.sadurni.attacca.settings.ListChoices, minutes: Int) -> Unit,
    header: @Composable () -> Unit = {},
) {
    val lists = LocalContext.current.app.chainLists
    var count by rememberSaveable { mutableStateOf(lists.listCount.toString()) }
    var minutes by rememberSaveable { mutableStateOf(minutesText(lists.listMinutes)) }
    var onlyIncluded by rememberSaveable { mutableStateOf(lists.onlyIncludedByDefault()) }
    var choices by rememberSaveable { mutableStateOf(lists.choicesByDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                header()
                TrackCountField(count, { count = it }, minutes = minutes, onMinutes = { minutes = it })
                OnlyIncludedSwitch(onlyIncluded) { onlyIncluded = it }
                ListChoicesPicker(choices) { choices = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                val m = listMinutesOf(minutes)
                onMake(listCountOf(count, lists.listCount, m), onlyIncluded, choices, m)
            }) { Text(stringResource(R.string.list_options_make)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The bridge's options: from which track to which (swappable), its tracks and inclusion. */
@Composable
fun BridgeDialog(stops: List<String>, onDismiss: () -> Unit, onMake: (stops: List<String>, count: Int, onlyIncluded: Boolean, choices: com.sadurni.attacca.settings.ListChoices, minutes: Int) -> Unit) {
    var ends by rememberSaveable { mutableStateOf(stops) }
    ListOptionsDialog(
        title = stringResource(if (ends.size > 2) R.string.list_trip_action else R.string.list_bridge_action),
        onDismiss = onDismiss,
        onMake = { count, onlyIncluded, choices, minutes -> onMake(ends, count, onlyIncluded, choices, minutes) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Column(Modifier.weight(1f)) {
                ends.forEachIndexed { i, id ->
                    val label = when (i) {
                        0 -> stringResource(R.string.bridge_from)
                        ends.lastIndex -> stringResource(R.string.bridge_to)
                        else -> stringResource(R.string.trip_stop, i)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { BridgeEnd(label, id) }
                        // A stop earlier on the way (more than two).
                        if (ends.size > 2 && i > 0) {
                            IconButton(onClick = { ends = ends.toMutableList().apply { add(i - 1, removeAt(i)) } }) {
                                Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.trip_earlier))
                            }
                        }
                    }
                }
            }
            IconButton(onClick = { ends = ends.reversed() }) {
                Icon(Icons.Rounded.SwapVert, stringResource(R.string.bridge_swap))
            }
        }
    }
}

/** At most this many tracks chosen for a trip (its two ends and the stops between). */
const val MAX_STOPS = 5

@Composable
private fun BridgeEnd(label: String, id: String) {
    val tags = TrackSort.cachedTags(id)
    val title = tags?.title?.ifBlank { null } ?: File(id).nameWithoutExtension
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, fontSize = AttaccaType.caption, color = LocalAttaccaColors.current.textGrayed)
        Text(title, fontSize = AttaccaType.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        tags?.artist?.ifBlank { null }?.let {
            Text(it, fontSize = AttaccaType.secondary, color = LocalAttaccaColors.current.textGrayed, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
