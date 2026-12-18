package com.sadurni.attacca.tv

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Attacca TV's one screen: on / off, the link as it stands, the Wii's address when needed. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val accent = Color(0xFF34BEED)
            MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = accent) else lightColorScheme(primary = Color(0xFF1279A8))) {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
    }
}

@Composable
private fun Screen() {
    val context = LocalContext.current
    val status by LinkService.status.collectAsStateWithLifecycle()
    val prefs = remember { context.getSharedPreferences(LinkService.PREFS, android.content.Context.MODE_PRIVATE) }
    var address by remember { mutableStateOf(prefs.getString(LinkService.KEY_ADDRESS, "").orEmpty()) }
    var game by remember { mutableStateOf(prefs.getBoolean(LinkService.KEY_GAME, true)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { LinkService.start(context) }
    fun turnOn() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else LinkService.start(context)
    }
    val soft = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.app_name), fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.intro), color = soft)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.show_on_tv), fontSize = 18.sp, modifier = Modifier.weight(1f))
            Switch(status.running, { on -> if (on) turnOn() else LinkService.stop(context) })
        }
        if (status.running) {
            Text(
                if (status.attacca) stringResource(R.string.attacca_connected) else stringResource(R.string.attacca_missing),
                color = soft,
            )
            Text(
                status.tv?.let { stringResource(R.string.tv_found, it) } ?: stringResource(R.string.tv_looking),
                color = soft,
            )
            status.title?.let { Text(stringResource(R.string.now_playing, it), color = soft) }
        }
        OutlinedTextField(
            address,
            { v ->
                address = v.trim()
                prefs.edit().putString(LinkService.KEY_ADDRESS, address).apply()
            },
            label = { Text(stringResource(R.string.address)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.on_the_wii), color = soft)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.game), fontSize = 16.sp, modifier = Modifier.weight(1f))
            Switch(game, { on -> game = on; prefs.edit().putBoolean(LinkService.KEY_GAME, on).apply() })
        }
        if (game) Text(stringResource(R.string.game_hint), color = soft)
        Spacer(Modifier.padding(4.dp))
        Text(stringResource(R.string.privacy), color = soft, fontSize = 13.sp)
    }
}
