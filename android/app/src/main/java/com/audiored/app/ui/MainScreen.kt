package com.audiored.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.audiored.app.AppState
import com.audiored.app.R
import com.audiored.app.Settings
import com.audiored.app.Status
import com.audiored.app.UiState
import com.audiored.app.net.Discovery
import com.audiored.app.net.ServerInfo
import kotlinx.coroutines.delay

@Composable
fun MainScreen(
    settings: Settings,
    deepLinkServer: ServerInfo?,
    onStart: (ServerInfo, String) -> Unit,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val state by AppState.state.collectAsState()
    val discovered = remember { mutableStateListOf<ServerInfo>() }
    var manual by remember { mutableStateOf(settings.manualServers) }
    var selectedKey by remember { mutableStateOf(settings.lastServerKey) }
    var scanning by remember { mutableStateOf(false) }
    var scanTrigger by remember { mutableStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }

    LaunchedEffect(deepLinkServer) {
        if (deepLinkServer != null) { manual = settings.manualServers; selectedKey = deepLinkServer.key }
    }

    // автообнаружение каждые ~3 с, пока экран открыт
    LaunchedEffect(scanTrigger) {
        while (true) {
            scanning = true
            val found = Discovery.scan(context, settings.discoveryPort)
            scanning = false
            discovered.clear()
            discovered.addAll(found)
            if (selectedKey == null && found.isNotEmpty()) selectedKey = found.first().key
            delay(2500)
        }
    }

    val usb = ServerInfo(stringResource(R.string.usb_server), "127.0.0.1", settings.port, source = ServerInfo.Source.Usb)
    val all = (discovered + manual.filter { m -> discovered.none { it.key == m.key } } + usb)
    val selected = all.firstOrNull { it.key == selectedKey }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_logo), null, tint = Color.Unspecified, modifier = Modifier.size(34.dp))
                Spacer(Modifier.width(10.dp))
                Text("AudioRed", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, stringResource(R.string.settings)) }
            }

            StatusCard(state, onStop, onToggleMute, settings)

            // две большие кнопки
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val active = state.status != Status.IDLE && state.status != Status.ERROR
                BigModeButton(
                    title = stringResource(R.string.mode_speaker),
                    subtitle = stringResource(R.string.mode_speaker_sub),
                    icon = R.drawable.ic_speaker,
                    active = active && state.mode == "speaker",
                    enabled = selected != null,
                    modifier = Modifier.weight(1f),
                ) {
                    if (active && state.mode == "speaker") onStop() else selected?.let { onStart(it, "speaker") }
                }
                BigModeButton(
                    title = stringResource(R.string.mode_mic),
                    subtitle = stringResource(R.string.mode_mic_sub),
                    icon = R.drawable.ic_mic,
                    active = active && state.mode == "mic",
                    enabled = selected != null,
                    modifier = Modifier.weight(1f),
                ) {
                    if (active && state.mode == "mic") onStop() else selected?.let { onStart(it, "mic") }
                }
            }

            // список серверов
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.servers), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (scanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                IconButton(onClick = { scanTrigger++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
                IconButton(onClick = { showAdd = true }) { Icon(Icons.Default.Add, stringResource(R.string.add_manual)) }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column {
                    if (discovered.isEmpty()) {
                        Text(
                            stringResource(R.string.searching_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                    all.forEach { s ->
                        ServerRow(
                            s, selected = s.key == selectedKey,
                            onClick = { selectedKey = s.key; settings.lastServerKey = s.key },
                            onDelete = if (s.source == ServerInfo.Source.Manual && discovered.none { it.key == s.key }) {
                                { settings.removeManual(s.key); manual = settings.manualServers }
                            } else null,
                        )
                    }
                }
            }
            Text(stringResource(R.string.qr_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (showAdd) AddServerDialog(
        defaultPort = settings.port,
        onDismiss = { showAdd = false },
        onAdd = { s ->
            settings.addManual(s); manual = settings.manualServers
            selectedKey = s.key; settings.lastServerKey = s.key
            showAdd = false
        },
    )
}

@Composable
private fun StatusCard(state: UiState, onStop: () -> Unit, onToggleMute: () -> Unit, settings: Settings) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val (text, color) = when (state.status) {
                Status.IDLE -> stringResource(R.string.st_idle) to MaterialTheme.colorScheme.onSurfaceVariant
                Status.CONNECTING -> stringResource(R.string.st_connecting) to Color(0xFFF1C40F)
                Status.RECONNECTING -> stringResource(R.string.st_reconnecting) to Color(0xFFF1C40F)
                Status.STREAMING -> (if (state.mode == "mic") stringResource(R.string.st_streaming_mic) else stringResource(R.string.st_streaming_speaker)) to Color(0xFF2ECC71)
                Status.ERROR -> stringResource(R.string.st_error) to Color(0xFFE74C3C)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).padding(0.dp)) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) { drawCircle(color) }
                }
                Spacer(Modifier.width(8.dp))
                Text(text, fontWeight = FontWeight.SemiBold, color = color)
                state.serverName?.takeIf { state.status != Status.IDLE }?.let {
                    Text("  ·  $it", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            state.message?.takeIf { state.status == Status.ERROR || state.status == Status.RECONNECTING }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.status == Status.STREAMING) {
                Text(state.codecDesc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val lat = buildString {
                    append(stringResource(R.string.ping)).append(": ").append(if (state.rttMs >= 0) "${state.rttMs} ms" else "—")
                    if (state.mode == "speaker") append("   ").append(stringResource(R.string.buffer)).append(": ${state.bufferMs} ms")
                    if (state.lost > 0) append("   ").append(stringResource(R.string.lost)).append(": ${state.lost}")
                }
                Text(lat, style = MaterialTheme.typography.bodySmall)
                LevelMeter(if (state.muted) -100f else state.levelDb)
                if (state.ducked) Text(stringResource(R.string.st_ducked), style = MaterialTheme.typography.bodySmall, color = Color(0xFFF1C40F))
            }
            if (state.status != Status.IDLE && state.status != Status.ERROR) {
                if (state.mode == "speaker") {
                    var vol by remember { mutableFloatStateOf(settings.volume) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.volume), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(80.dp))
                        Slider(value = vol, onValueChange = { vol = it; settings.volume = it }, modifier = Modifier.weight(1f))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onToggleMute) {
                        Text(stringResource(if (state.muted) R.string.btn_unmute else R.string.btn_mute))
                    }
                    Button(onClick = onStop) { Text(stringResource(R.string.btn_stop)) }
                }
            }
        }
    }
}

@Composable
private fun BigModeButton(
    title: String, subtitle: String, icon: Int, active: Boolean, enabled: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val container = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(150.dp),
        shape = RoundedCornerShape(22.dp),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = Color.White),
        border = if (active) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(icon), null, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(if (active) stringResource(R.string.tap_to_stop) else subtitle, fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f))
        }
    }
}

@Composable
private fun ServerRow(s: ServerInfo, selected: Boolean, onClick: () -> Unit, onDelete: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.weight(1f)) {
            Text(s.name, fontWeight = FontWeight.Medium)
            val src = when (s.source) {
                ServerInfo.Source.Discovered -> stringResource(R.string.src_wifi)
                ServerInfo.Source.Manual -> stringResource(R.string.src_manual)
                ServerInfo.Source.Usb -> stringResource(R.string.src_usb)
            }
            Text("${s.host}:${s.port} · $src", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onDelete != null) IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
    }
}

@Composable
private fun AddServerDialog(defaultPort: Int, onDismiss: () -> Unit, onAdd: (ServerInfo) -> Unit) {
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(defaultPort.toString()) }
    val valid = host.isNotBlank() && port.toIntOrNull() in 1..65535
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_manual)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = host, onValueChange = { v ->
                        // позволяем вставить сразу «IP:порт»
                        val parts = v.trim().split(":")
                        if (parts.size == 2 && parts[1].toIntOrNull() != null) { host = parts[0]; port = parts[1] } else host = v.trim()
                    },
                    label = { Text(stringResource(R.string.ip_address)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = port, onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text(stringResource(R.string.port)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onAdd(ServerInfo(host, host, port.toInt(), source = ServerInfo.Source.Manual)) }) {
                Text(stringResource(R.string.add))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
