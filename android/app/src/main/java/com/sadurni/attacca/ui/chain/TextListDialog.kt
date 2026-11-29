package com.sadurni.attacca.ui.chain

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import com.sadurni.attacca.text.TextReader
import com.sadurni.attacca.ui.art.PictureJobs
import com.sadurni.attacca.ui.settings.RadioRow
import com.sadurni.attacca.ui.settings.SwitchRow
import com.sadurni.attacca.ui.theme.AttaccaType
import com.sadurni.attacca.ui.theme.LocalAttaccaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A list from a text (a poem, a diary page, a message; typed, pasted, opened from a file or shared
 * from another app): the whole text followed from beginning to end, or each part (verse, sentence)
 * a track in order, which Art-tacca can paint, the words written out in the track's style.
 */
@Composable
fun TextListDialog(count: Int, initial: String = "", onDismiss: () -> Unit, onReady: (PictureJobs.Prepared, Float) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf(initial) }
    var parts by rememberSaveable { mutableStateOf(true) }
    var paint by rememberSaveable { mutableStateOf(true) }
    var tracks by rememberSaveable { mutableStateOf(count.coerceAtLeast(2).toString()) }
    var fidelity by rememberSaveable { mutableStateOf(0.6f) }
    var busy by rememberSaveable { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().take(MAX_BYTES).toByteArray().toString(Charsets.UTF_8) } }.getOrNull()
            }
            if (read != null) text = read
        }
    }
    // How many parts it has, said beside the choice.
    val partCount = remember(text) { TextReader.partsOf(text).size }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.text_list_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(MAX_CHARS) },
                    placeholder = { Text(stringResource(R.string.text_list_hint)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
                )
                TextButton(onClick = { open.launch(arrayOf("text/*")) }) { Text(stringResource(R.string.text_open_file)) }
                RadioRow(stringResource(R.string.text_mode_parts), parts) { parts = true }
                Hint(stringResource(R.string.text_mode_parts_hint, partCount))
                RadioRow(stringResource(R.string.text_mode_whole), !parts) { parts = false }
                Hint(stringResource(R.string.text_mode_whole_hint))
                if (parts) {
                    SwitchRow(stringResource(R.string.text_paint), paint, { paint = it })
                    Hint(stringResource(R.string.text_paint_hint))
                }
                TrackCountField(tracks, { tracks = it })
                Text(stringResource(R.string.text_fidelity), fontSize = AttaccaType.body, modifier = Modifier.padding(top = 8.dp))
                Slider(fidelity, { fidelity = it }, steps = 9)
                Hint(stringResource(R.string.text_fidelity_hint))
                if (busy) Text(stringResource(R.string.text_reading), fontSize = AttaccaType.secondary, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && text.isNotBlank(),
                onClick = {
                    busy = true
                    val n = tracks.toIntOrNull()?.coerceIn(2, PictureJobs.MAX_TILES) ?: count
                    val language = java.util.Locale.getDefault().language
                    scope.launch {
                        val prepared = withContext(Dispatchers.IO) {
                            val reading = TextReader.read(text, n, if (parts) TextReader.Mode.PARTS else TextReader.Mode.WHOLE, language)
                            reading?.let { PictureJobs.prepareText(context, it, TextReader.nameOf(text), paint && parts) }
                        }
                        busy = false
                        if (prepared == null) {
                            android.widget.Toast.makeText(context, R.string.text_unreadable, android.widget.Toast.LENGTH_SHORT).show()
                        } else {
                            onReady(prepared, fidelity)
                        }
                    }
                },
            ) { Text(stringResource(R.string.text_make)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = AttaccaType.secondary, color = LocalAttaccaColors.current.textGrayed, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 4.dp))
}

@Composable
private fun <T> remember(key: Any?, calc: () -> T): T = androidx.compose.runtime.remember(key) { calc() }

/** At most this much text is read. */
private const val MAX_CHARS = 20_000
private const val MAX_BYTES = 80_000
