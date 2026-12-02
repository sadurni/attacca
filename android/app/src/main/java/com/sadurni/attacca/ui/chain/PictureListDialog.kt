package com.sadurni.attacca.ui.chain

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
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
import com.sadurni.attacca.ui.art.PictureJobs
import com.sadurni.attacca.ui.settings.RadioRow
import com.sadurni.attacca.ui.theme.AttaccaType
import com.sadurni.attacca.ui.theme.LocalAttaccaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A list from a picture: the picture read as a score (a list), in tiles each painted by its track
 * (a mosaic), or photos each painted over its tracks; how many tracks, how closely they follow the
 * picture, and the mosaic's way through its tiles. Then the picture (or photos) is chosen.
 */
@Composable
fun PictureListDialog(count: Int, onDismiss: () -> Unit, initial: List<Uri> = emptyList(), onReady: (PictureJobs.Prepared, Float) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A picture opened from elsewhere: a mosaic of it; several: photos.
    var mode by rememberSaveable { mutableStateOf(if (initial.size > 1) PictureJobs.Mode.PHOTOS else PictureJobs.Mode.MOSAIC) }
    var tracks by rememberSaveable { mutableStateOf(count.coerceAtLeast(2).toString()) }
    var fidelity by rememberSaveable { mutableStateOf(0.6f) }
    var reading by rememberSaveable { mutableStateOf(false) }
    // The mosaic's pieces: GRID, PIECES (following the picture) or WINDOW (a stained-glass window, a colour each).
    var pieces by rememberSaveable { mutableStateOf("GRID") }
    // One style for the whole painting: Art-tacca's own (watercolour when it goes by the song).
    var style by rememberSaveable {
        mutableStateOf(context.app.settings.ui.value.artStyle.takeIf { it != com.sadurni.attacca.art.ArtStyle.AUTO.name && com.sadurni.attacca.art.ArtStyle.entries.any { s -> s.name == it } } ?: com.sadurni.attacca.art.ArtStyle.WATERCOLOUR.name)
    }
    var busy by rememberSaveable { mutableStateOf(false) }
    fun use(uris: List<Uri>) {
        if (uris.isEmpty()) return
        busy = true
        val n = tracks.toIntOrNull()?.coerceIn(2, PictureJobs.MAX_TILES) ?: count
        scope.launch {
            val prepared = withContext(Dispatchers.IO) { PictureJobs.prepare(context, mode, uris, n, reading, pieces == "PIECES", if (style == com.sadurni.attacca.art.ArtStyle.AUTO.name) "" else style, window = pieces == "WINDOW") }
            busy = false
            if (prepared == null) {
                android.widget.Toast.makeText(context, R.string.picture_unreadable, android.widget.Toast.LENGTH_SHORT).show()
            } else {
                onReady(prepared, fidelity)
            }
        }
    }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { use(listOf(it)) } }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { uris -> use(uris) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.picture_list_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                RadioRow(stringResource(R.string.picture_mode_mosaic), mode == PictureJobs.Mode.MOSAIC) { mode = PictureJobs.Mode.MOSAIC }
                Hint(R.string.picture_mode_mosaic_hint)
                RadioRow(stringResource(R.string.picture_mode_photos), mode == PictureJobs.Mode.PHOTOS) { mode = PictureJobs.Mode.PHOTOS }
                Hint(R.string.picture_mode_photos_hint)
                RadioRow(stringResource(R.string.picture_mode_whole), mode == PictureJobs.Mode.WHOLE) { mode = PictureJobs.Mode.WHOLE }
                Hint(R.string.picture_mode_whole_hint)
                TrackCountField(tracks, { tracks = it })
                Text(stringResource(R.string.picture_fidelity), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                Slider(fidelity, { fidelity = it }, steps = 9)
                Hint(R.string.picture_fidelity_hint)
                if (mode == PictureJobs.Mode.MOSAIC) {
                    Text(stringResource(R.string.picture_pieces), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                    RadioRow(stringResource(R.string.picture_pieces_grid), pieces == "GRID") { pieces = "GRID" }
                    RadioRow(stringResource(R.string.picture_pieces_glass), pieces == "PIECES") { pieces = "PIECES" }
                    RadioRow(stringResource(R.string.picture_pieces_window), pieces == "WINDOW") { pieces = "WINDOW" }
                    Hint(if (pieces == "WINDOW") R.string.picture_pieces_window_hint else R.string.picture_pieces_hint)
                    if (pieces == "GRID") {
                        RadioRow(stringResource(R.string.picture_order_neighbours), !reading) { reading = false }
                        RadioRow(stringResource(R.string.picture_order_reading), reading) { reading = true }
                    }
                }
                if (mode != PictureJobs.Mode.WHOLE) {
                    Text(stringResource(R.string.picture_style), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                    for ((s, label) in listOf(
                        com.sadurni.attacca.art.ArtStyle.WATERCOLOUR to R.string.art_style_watercolour,
                        com.sadurni.attacca.art.ArtStyle.OIL to R.string.art_style_oil,
                        com.sadurni.attacca.art.ArtStyle.INK to R.string.art_style_ink,
                        com.sadurni.attacca.art.ArtStyle.PEN to R.string.art_style_pen,
                        com.sadurni.attacca.art.ArtStyle.AUTO to R.string.art_style_auto,
                    )) RadioRow(stringResource(label), style == s.name) { style = s.name }
                    Hint(R.string.picture_style_hint)
                }
                if (busy) Text(stringResource(R.string.picture_reading), fontSize = AttaccaType.secondary, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (initial.isNotEmpty()) {
                        use(if (mode == PictureJobs.Mode.PHOTOS) initial else initial.take(1))
                    } else {
                        val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        if (mode == PictureJobs.Mode.PHOTOS) many.launch(images) else one.launch(images)
                    }
                },
            ) {
                Text(
                    stringResource(
                        when {
                            initial.isNotEmpty() -> R.string.text_make
                            mode == PictureJobs.Mode.PHOTOS -> R.string.picture_choose_photos
                            else -> R.string.picture_choose
                        },
                    ),
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Hint(text: Int) {
    Text(stringResource(text), fontSize = AttaccaType.secondary, color = LocalAttaccaColors.current.textGrayed, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 4.dp))
}

/** At most this many photos for one list. */
private const val MAX_PHOTOS = 60
