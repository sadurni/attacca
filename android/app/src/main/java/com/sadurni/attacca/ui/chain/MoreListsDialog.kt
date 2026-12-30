package com.sadurni.attacca.ui.chain

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sadurni.attacca.R
import com.sadurni.attacca.app
import com.sadurni.attacca.chain.ChainLists.Kind
import com.sadurni.attacca.ui.PlayerViewModel
import com.sadurni.attacca.ui.theme.AttaccaType
import com.sadurni.attacca.ui.theme.LocalAttaccaColors

/**
 * Other kinds of list, made and played at once: energy curves (also one drawn by hand), a list for
 * two tastes, what is heard at this hour, look-alikes of the favorites not heard lately, a sampler
 * of the sound families; from the playing track, its opposite, a list for a set time and whole
 * albums like its album; a variant of the playing list; lists to fall asleep and to wake up to.
 */
@Composable
fun MoreListsDialog(viewModel: PlayerViewModel, onDismiss: () -> Unit) {
    var minutes by rememberSaveable { mutableStateOf("60") }
    var days by rememberSaveable { mutableStateOf("90") }
    val app = androidx.compose.ui.platform.LocalContext.current.app
    var onlyIncluded by rememberSaveable { mutableStateOf(app.chainLists.onlyIncludedByDefault()) }
    var choices by rememberSaveable { mutableStateOf(app.chainLists.choicesByDefault()) }
    var count by rememberSaveable { mutableStateOf(app.chainLists.listCount.toString()) }
    // The list's length (empty: any), apart from the minutes of a list for a set time.
    var length by rememberSaveable { mutableStateOf(minutesText(app.chainLists.listMinutes)) }
    var sleepMinutes by rememberSaveable { mutableStateOf("45") }
    var drawing by rememberSaveable { mutableStateOf(false) }
    var forTwo by rememberSaveable { mutableStateOf(false) }
    var waking by rememberSaveable { mutableStateOf(false) }
    var picturing by rememberSaveable { mutableStateOf(false) }
    var roading by rememberSaveable { mutableStateOf(false) }
    var texting by rememberSaveable { mutableStateOf(false) }
    var routing by rememberSaveable { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    if (managing) RoutesDialog(onDismiss = { managing = false })
    fun make(kind: Kind, value: Int = 0, extra: com.sadurni.attacca.chain.ChainLists.MakeExtra = com.sadurni.attacca.chain.ChainLists.MakeExtra()) {
        onDismiss()
        val m = listMinutesOf(length)
        viewModel.makeList(kind, value, onlyIncluded = onlyIncluded, count = listCountOf(count, app.chainLists.listCount, m), choices = choices, extra = extra, minutes = m)
    }
    if (drawing) DrawCurveDialog(onDismiss = { drawing = false }) { curve -> make(Kind.DRAWN, extra = com.sadurni.attacca.chain.ChainLists.MakeExtra(curve = curve)) }
    if (forTwo) ForTwoDialog(onDismiss = { forTwo = false }) { a, b -> make(Kind.FOR_TWO, extra = com.sadurni.attacca.chain.ChainLists.MakeExtra(first = a, second = b)) }
    if (waking) WakeDialog(onDismiss = { waking = false })
    if (picturing) PictureListDialog(listCountOf(count, app.chainLists.listCount), onDismiss = { picturing = false }) { prepared, fidelity ->
        picturing = false
        make(
            Kind.PICTURE,
            extra = com.sadurni.attacca.chain.ChainLists.MakeExtra(
                energies = prepared.energies, positivities = prepared.positivities, fidelity = fidelity,
                name = prepared.name, pictureJob = prepared.jobId,
            ),
        )
    }
    if (roading) RoadDialog(viewModel, choices, onDismiss = { roading = false; onDismiss() })
    if (texting) TextListDialog(listCountOf(count, app.chainLists.listCount), onDismiss = { texting = false }) { prepared, fidelity ->
        texting = false
        make(
            Kind.PICTURE,
            extra = com.sadurni.attacca.chain.ChainLists.MakeExtra(
                energies = prepared.energies, positivities = prepared.positivities, fidelity = fidelity,
                name = prepared.name, pictureJob = prepared.jobId,
            ),
        )
    }
    if (routing) RouteListDialog(
        listCountOf(count, app.chainLists.listCount),
        onDismiss = { routing = false },
        onFollow = { routes, weather ->
            routing = false
            onDismiss()
            startRoad(viewModel, weather, choices, routes)
        },
    ) { plan ->
        routing = false
        make(
            Kind.ROUTE,
            extra = com.sadurni.attacca.chain.ChainLists.MakeExtra(energies = plan.energies, positivities = plan.positivities, fidelity = 0.7f, name = plan.name, routeFile = plan.routeFile),
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.more_lists_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OnlyIncludedSwitch(onlyIncluded) { onlyIncluded = it }
                ListChoicesPicker(choices) { choices = it }
                MusicToInclude(choices) { choices = it }
                AlbumsFrom(choices) { choices = it }
                TrackCountField(count, { count = it }, minutes = length, onMinutes = { length = it })
                Section(stringResource(R.string.more_lists_any))
                Choice(R.string.list_kind_rise_fall, R.string.more_lists_rise_fall_hint) { make(Kind.RISE_AND_FALL) }
                Choice(R.string.list_kind_warm_up, R.string.more_lists_warm_up_hint) { make(Kind.WARM_UP) }
                Choice(R.string.list_kind_wind_down, R.string.more_lists_wind_down_hint) { make(Kind.WIND_DOWN) }
                Choice(R.string.list_kind_drawn, R.string.more_lists_drawn_hint) { drawing = true }
                Choice(R.string.more_lists_picture, R.string.more_lists_picture_hint) { picturing = true }
                Choice(R.string.more_lists_text, R.string.more_lists_text_hint) { texting = true }
                Choice(R.string.road_title, R.string.more_lists_road_hint) { roading = true }
                Choice(R.string.more_lists_route, R.string.more_lists_route_hint) { routing = true }
                Choice(R.string.routes_title, R.string.routes_hint) { managing = true }
                Choice(R.string.more_lists_for_two, R.string.more_lists_for_two_hint) { forTwo = true }
                Choice(R.string.more_lists_this_hour, R.string.more_lists_this_hour_hint) { make(Kind.THIS_HOUR) }
                Choice(R.string.list_kind_sampler, R.string.more_lists_sampler_hint) { make(Kind.SAMPLER) }
                Choice(R.string.list_kind_rediscover, R.string.more_lists_rediscover_hint) { make(Kind.REDISCOVER, days.toIntOrNull() ?: 0) }
                NumberField(stringResource(R.string.more_lists_days), days) { days = it }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Section(stringResource(R.string.more_lists_from_track))
                Choice(R.string.more_lists_contrast, R.string.more_lists_contrast_hint) { make(Kind.CONTRAST) }
                Choice(R.string.more_lists_albums, R.string.more_lists_albums_hint) { make(Kind.ALBUMS_LIKE) }
                Choice(R.string.more_lists_time, R.string.more_lists_time_hint) { make(Kind.FOR_TIME, minutes.toIntOrNull()?.coerceIn(1, 1440) ?: 60) }
                NumberField(stringResource(R.string.more_lists_minutes), minutes) { minutes = it }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Section(stringResource(R.string.more_lists_from_list))
                Choice(R.string.more_lists_variant, R.string.more_lists_variant_hint) { make(Kind.VARIANT) }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Section(stringResource(R.string.more_lists_sleep_wake))
                Choice(R.string.more_lists_sleep, R.string.more_lists_sleep_hint) { make(Kind.SLEEP, sleepMinutes.toIntOrNull()?.coerceIn(5, 480) ?: 45) }
                NumberField(stringResource(R.string.more_lists_minutes), sleepMinutes) { sleepMinutes = it }
                Column(Modifier.fillMaxWidth().clickable { waking = true }.padding(vertical = 8.dp)) {
                    Text(stringResource(R.string.more_lists_wake), fontSize = AttaccaType.body)
                    Text(wakeSummary() ?: stringResource(R.string.more_lists_wake_hint), fontSize = AttaccaType.secondary, color = LocalAttaccaColors.current.textGrayed)
                }
                Text(
                    stringResource(R.string.more_lists_bridge_hint),
                    fontSize = AttaccaType.secondary,
                    color = LocalAttaccaColors.current.textGrayed,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Section(text: String) {
    Text(text, fontSize = AttaccaType.secondary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun Choice(title: Int, hint: Int, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(stringResource(title), fontSize = AttaccaType.body)
        Text(stringResource(hint), fontSize = AttaccaType.secondary, color = LocalAttaccaColors.current.textGrayed)
    }
}

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
        Text(label, fontSize = AttaccaType.secondary, modifier = Modifier.padding(end = 8.dp))
        OutlinedTextField(
            value = value,
            onValueChange = { text -> onChange(text.filter(Char::isDigit).take(4)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.width(96.dp),
        )
    }
}

/**
 * A choice that opens below it: framed like a button, its title, what is chosen, and an arrow that
 * turns when open.
 */
@Composable
private fun FoldButton(title: String, summary: String, open: Boolean, onClick: () -> Unit) {
    val colors = LocalAttaccaColors.current
    androidx.compose.material3.OutlinedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = AttaccaType.body)
                Text(summary, fontSize = AttaccaType.secondary, color = colors.textGrayed)
            }
            androidx.compose.material3.Icon(
                if (open) androidx.compose.material.icons.Icons.Rounded.KeyboardArrowUp else androidx.compose.material.icons.Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = com.sadurni.attacca.ui.theme.LocalAccent.current,
            )
        }
    }
}

/**
 * The moods and sound families every list below keeps to (none chosen: any), On the road and the
 * lists from a picture, a text or a route too; folded until opened.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun MusicToInclude(
    choices: com.sadurni.attacca.settings.ListChoices,
    folded: Boolean = true,
    onChange: (com.sadurni.attacca.settings.ListChoices) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var open by rememberSaveable { mutableStateOf(!folded) }
    val moods = choices.moods.orEmpty()
    val families = choices.families.orEmpty()
    val (_, collection) = rememberCollection(null)
    val names = collection?.generator?.classification?.familyNames.orEmpty()
    val chosen = (moods.map { moodLabel(it) } + families.mapNotNull { names.getOrNull(it)?.let { n -> familyLabel(context, n) } })
    if (folded) FoldButton(stringResource(R.string.more_lists_narrow), if (chosen.isEmpty()) stringResource(R.string.more_lists_narrow_hint) else chosen.joinToString(" · "), open) { open = !open }
    if (!open) return
    Text(stringResource(R.string.filter_moods), fontSize = AttaccaType.secondary)
    androidx.compose.foundation.layout.FlowRow {
        for (m in com.sadurni.attacca.chain.Mood.entries) {
            androidx.compose.material3.FilterChip(
                selected = m in moods,
                onClick = { onChange(choices.copy(moods = (if (m in moods) moods - m else moods + m).toHashSet().ifEmpty { null })) },
                label = { Text(moodLabel(m)) },
                modifier = Modifier.padding(end = 4.dp),
            )
        }
    }
    // Only songs whose main mood was chosen (off: one with it as its second mood too).
    if (moods.isNotEmpty()) {
        com.sadurni.attacca.ui.settings.SwitchRow(stringResource(R.string.more_lists_strict_moods), choices.strictMoods, { onChange(choices.copy(strictMoods = it)) })
        com.sadurni.attacca.ui.settings.Hint(stringResource(R.string.more_lists_strict_moods_hint))
    }
    if (names.isNotEmpty()) {
        Text(stringResource(R.string.filter_families), fontSize = AttaccaType.secondary)
        androidx.compose.foundation.layout.FlowRow {
            for (i in names.indices) {
                androidx.compose.material3.FilterChip(
                    selected = i in families,
                    onClick = { onChange(choices.copy(families = (if (i in families) families - i else families + i).toHashSet().ifEmpty { null })) },
                    label = { Text(familyLabel(context, names[i]), fontSize = AttaccaType.caption) },
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
        }
    }
}

/**
 * Whole albums from one of the listener's lists instead of single songs, for the lists below that
 * follow a tone; folded until opened: songs, or each list to take albums from.
 */
@Composable
private fun AlbumsFrom(choices: com.sadurni.attacca.settings.ListChoices, onChange: (com.sadurni.attacca.settings.ListChoices) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    val lists = androidx.compose.runtime.remember {
        (listOf(com.sadurni.attacca.library.UserLists.favorites).filter { it.exists() } +
            com.sadurni.attacca.library.UserLists.all().filter { it != com.sadurni.attacca.library.UserLists.favorites })
    }
    fun nameOf(f: java.io.File) = if (f == com.sadurni.attacca.library.UserLists.favorites) context.getString(R.string.favorites) else f.nameWithoutExtension
    val chosen = choices.albumsFrom?.let { java.io.File(it) }
    FoldButton(stringResource(R.string.albums_from), chosen?.let(::nameOf) ?: stringResource(R.string.albums_from_off), open) { open = !open }
    if (!open) return
    Text(stringResource(R.string.albums_from_hint), fontSize = AttaccaType.secondary, color = LocalAttaccaColors.current.textGrayed, modifier = Modifier.padding(bottom = 4.dp))
    com.sadurni.attacca.ui.settings.RadioRow(stringResource(R.string.albums_from_off), chosen == null) { onChange(choices.copy(albumsFrom = null)) }
    for (f in lists) {
        com.sadurni.attacca.ui.settings.RadioRow(nameOf(f), chosen?.path == f.path) { onChange(choices.copy(albumsFrom = f.path)) }
    }
}
