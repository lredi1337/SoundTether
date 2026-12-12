package com.soundtether.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soundtether.app.AppState
import com.soundtether.app.R
import com.soundtether.app.Settings
import com.soundtether.app.Status
import com.soundtether.app.UiState
import com.soundtether.app.net.Discovery
import com.soundtether.app.net.ServerInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
    var tethering by remember { mutableStateOf(false) }
    var scanTrigger by remember { mutableStateOf(0) }
    var manualScan by remember { mutableStateOf(false) } // поиск запущен кнопкой «Обновить»
    var showAdd by remember { mutableStateOf(false) }

    LaunchedEffect(deepLinkServer) {
        if (deepLinkServer != null) { manual = settings.manualServers; selectedKey = deepLinkServer.key }
    }

    val active = state.status != Status.IDLE && state.status != Status.ERROR
    // ПК, с которым сейчас идёт трансляция (экран могли открыть, когда она уже шла)
    val live = state.server.takeIf { active }
    LaunchedEffect(live?.key) { live?.let { selectedKey = it.key } }

    // Автообнаружение каждые ~3 с, пока экран открыт (Wi-Fi и USB-модем).
    // Во время трансляции поиск на паузе, как только список заполнен. «Обновить» запускает один поиск в любой момент.
    LaunchedEffect(scanTrigger, active) {
        while (true) {
            if (active && !manualScan && discovered.isNotEmpty()) break
            scanning = true
            tethering = withContext(Dispatchers.IO) { Discovery.isTethering() }
            val found = Discovery.scan(context, settings.discoveryPort)
            scanning = false
            discovered.clear()
            discovered.addAll(found.sortedBy { if (it.source == ServerInfo.Source.Tether) 0 else 1 })
            val sel = found.firstOrNull { it.key == selectedKey }
            val known = sel != null || manual.any { it.key == selectedKey } || selectedKey == "127.0.0.1:${settings.port}"
            val tetherPc = found.firstOrNull { it.source == ServerInfo.Source.Tether }
            // Кабель надёжнее Wi-Fi: если тот же ПК виден и по USB-модему, переключаемся на модем.
            val sameViaCable = sel?.source == ServerInfo.Source.Discovered && tetherPc != null && tetherPc.id.isNotEmpty() && tetherPc.id == sel.id
            if (!active && (!known || sameViaCable)) (tetherPc ?: found.firstOrNull())?.let { selectedKey = it.key }
            manualScan = false
            if (active && discovered.isNotEmpty()) break
            delay(2500)
        }
    }

    val usb = ServerInfo(stringResource(R.string.usb_server), "127.0.0.1", settings.port, source = ServerInfo.Source.Usb)
    val liveExtra = live?.takeIf { l -> l.host != usb.host && discovered.none { it.key == l.key } && manual.none { it.key == l.key } }
    val all = (discovered + listOfNotNull(liveExtra) + manual.filter { m -> discovered.none { it.key == m.key } } + usb)
    val selected = all.firstOrNull { it.key == (live?.key ?: selectedKey) }
    val showSearching = discovered.isEmpty() && liveExtra == null
    val tetherFound = discovered.any { it.source == ServerInfo.Source.Tether }

    Surface(Modifier.fillMaxSize(), color = Ar.Bg) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(onOpenSettings)

            StatusHero(state, selected, settings, onStop, onToggleMute)

            SectionLabel(stringResource(R.string.sec_mode), Modifier.padding(top = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModeTile(
                    title = stringResource(R.string.mode_speaker), subtitle = stringResource(R.string.mode_speaker_sub),
                    icon = R.drawable.ic_speaker, accent = Ar.Red,
                    active = active && state.mode == "speaker", enabled = selected != null, modifier = Modifier.weight(1f),
                ) { if (active && state.mode == "speaker") onStop() else selected?.let { onStart(it, "speaker") } }
                ModeTile(
                    title = stringResource(R.string.mode_mic), subtitle = stringResource(R.string.mode_mic_sub),
                    icon = R.drawable.ic_mic, accent = Ar.Green,
                    active = active && state.mode == "mic", enabled = selected != null, modifier = Modifier.weight(1f),
                ) { if (active && state.mode == "mic") onStop() else selected?.let { onStart(it, "mic") } }
            }

            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(stringResource(R.string.servers), Modifier.weight(1f))
                // индикатор только для поиска по кнопке; фоновый поиск идёт незаметно
                if (scanning && manualScan) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Ar.Dim)
                IconButton(onClick = { manualScan = true; scanTrigger++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh), tint = Ar.Dim) }
                IconButton(onClick = { showAdd = true }) { Icon(Icons.Default.Add, stringResource(R.string.add_manual), tint = Ar.Dim) }
            }
            ArCard(padding = 6.dp) {
                if (showSearching) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ar.Red)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.searching_hint), style = MaterialTheme.typography.bodySmall)
                    }
                }
                all.forEachIndexed { i, s ->
                    if (i > 0 || showSearching) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(Ar.Line))
                    ServerRow(
                        s, selected = s.key == selectedKey,
                        onClick = { selectedKey = s.key; settings.lastServerKey = s.key },
                        onDelete = if (s.source == ServerInfo.Source.Manual && discovered.none { it.key == s.key }) {
                            { settings.removeManual(s.key); manual = settings.manualServers }
                        } else null,
                    )
                }
            }

            if (!tetherFound) TetherCard(tethering) { openTetherSettings(context) }

            Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.qr_hint), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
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

/** Открыть экран «USB-модем» (у разных производителей он называется по-разному). */
private fun openTetherSettings(ctx: Context) {
    val candidates = listOf(
        Intent("android.settings.TETHER_SETTINGS"),
        Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings")),
        Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$TetherSettingsActivity")),
        Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS),
        Intent(android.provider.Settings.ACTION_SETTINGS),
    )
    for (i in candidates) {
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
    }
}

@Composable
private fun Header(onOpenSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(start = 2.dp)) {
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    append("Sound")
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = Ar.RedHi)); append("Tether"); pop()
                },
                fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp,
            )
            Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodySmall)
        }
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Ar.Card).border(1.dp, Ar.Line, RoundedCornerShape(13.dp))
                .clickable(onClick = onOpenSettings),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Settings, stringResource(R.string.settings), tint = Ar.Text, modifier = Modifier.size(21.dp)) }
    }
}

@Composable
private fun StatusHero(state: UiState, selected: ServerInfo?, settings: Settings, onStop: () -> Unit, onToggleMute: () -> Unit) {
    val (text, color) = when (state.status) {
        Status.IDLE -> stringResource(R.string.st_idle) to Ar.Dim
        Status.CONNECTING -> stringResource(R.string.st_connecting) to Ar.Yellow
        Status.RECONNECTING -> stringResource(R.string.st_reconnecting) to Ar.Yellow
        Status.STREAMING -> (if (state.mode == "mic") stringResource(R.string.st_streaming_mic) else stringResource(R.string.st_streaming_speaker)) to Ar.Green
        Status.ERROR -> stringResource(R.string.st_error) to Ar.RedHi
    }
    val live = state.status != Status.IDLE && state.status != Status.ERROR
    val accent = if (state.mode == "mic") Ar.Green else Ar.Red
    val bg = if (live) Brush.verticalGradient(listOf(accent.copy(alpha = 0.22f), Ar.Card)) else Brush.verticalGradient(listOf(Ar.Card, Ar.Card))

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(bg)
            .border(1.dp, if (live) accent.copy(alpha = 0.35f) else Ar.Line, RoundedCornerShape(26.dp))
            .padding(20.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // ореол и точка целиком внутри своей области, иначе края обрезаются
            Canvas(Modifier.size(18.dp)) {
                drawCircle(color.copy(alpha = 0.22f), radius = size.minDimension / 2)
                drawCircle(color, radius = size.minDimension * 0.26f)
            }
            Spacer(Modifier.width(8.dp))
            Text(text, fontWeight = FontWeight.SemiBold, color = color, fontSize = 14.sp)
        }

        if (!live) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    selected?.name ?: stringResource(R.string.hero_no_pc),
                    fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (state.status == Status.ERROR && state.message != null) state.message
                    else if (selected != null) stringResource(R.string.hero_pick_mode) else stringResource(R.string.hero_find_pc),
                    style = MaterialTheme.typography.bodySmall, fontSize = 13.sp,
                )
            }
            return@Column
        }

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(state.serverName ?: "", fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (state.status == Status.RECONNECTING && state.message != null) Text(state.message, style = MaterialTheme.typography.bodySmall)
            else if (state.codecDesc.isNotEmpty()) Text(state.codecDesc, style = MaterialTheme.typography.bodySmall)
        }

        if (state.status == Status.STREAMING) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric(stringResource(R.string.ping), if (state.rttMs >= 0) "${state.rttMs}" else "—", "ms", Modifier.weight(1f))
                Metric(stringResource(R.string.buffer), if (state.mode == "speaker" && state.bufferMs >= 0) "${state.bufferMs}" else "—", "ms", Modifier.weight(1f))
                Metric(stringResource(R.string.lost), "${state.lost}", "", Modifier.weight(1f))
            }
            LevelMeter(if (state.muted) -100f else state.levelDb)
            if (state.ducked) Text(stringResource(R.string.st_ducked), style = MaterialTheme.typography.bodySmall, color = Ar.Yellow)
        }

        if (state.mode == "speaker") {
            var vol by remember { mutableFloatStateOf(settings.volume) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_speaker), null, tint = Ar.Dim, modifier = Modifier.size(18.dp))
                Slider(
                    value = vol, onValueChange = { vol = it; settings.volume = it }, colors = arSliderColors(),
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                )
                Text("${Math.round(vol * 100)}%", fontSize = 13.sp, color = Ar.Dim, modifier = Modifier.width(40.dp))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = onToggleMute, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Ar.Line),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Ar.Text, containerColor = if (state.muted) Ar.Card2 else Color.Transparent),
            ) { Text(stringResource(if (state.muted) R.string.btn_unmute else R.string.btn_mute), fontWeight = FontWeight.SemiBold) }
            Button(
                onClick = onStop, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Ar.Bg),
            ) { Text(stringResource(R.string.btn_stop), fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun Metric(label: String, value: String, unit: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.25f)).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label.uppercase(), fontSize = 10.sp, letterSpacing = 0.8.sp, color = Ar.Dim, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (unit.isNotEmpty() && value != "—") Text(" $unit", fontSize = 12.sp, color = Ar.Dim, modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

@Composable
private fun ModeTile(
    title: String, subtitle: String, icon: Int, accent: Color, active: Boolean, enabled: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    val bg = if (active) Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.55f))) else Brush.linearGradient(listOf(Ar.Card, Ar.Card))
    Column(
        modifier.height(164.dp).alpha(if (enabled || active) 1f else 0.45f).clip(shape).background(bg)
            .border(1.dp, if (active) Color.Transparent else Ar.Line, shape)
            .clickable(enabled = enabled || active, onClick = onClick).padding(18.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (active) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(15.dp)).background(Color.White.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(26.dp))
                }
            } else IconBadge(icon, accent, size = 48.dp, iconSize = 26.dp)
            Spacer(Modifier.weight(1f))
            if (active) PulseDot()
        }
        Column {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(2.dp))
            Text(
                if (active) stringResource(R.string.tap_to_stop) else subtitle, fontSize = 12.sp, lineHeight = 15.sp,
                color = if (active) Color.White.copy(alpha = 0.85f) else Ar.Dim,
            )
        }
    }
}

@Composable
private fun PulseDot() {
    val t = rememberInfiniteTransition(label = "pulse")
    val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
    Box(Modifier.size(10.dp).alpha(a).clip(RoundedCornerShape(50)).background(Color.White))
}

@Composable
private fun ServerRow(s: ServerInfo, selected: Boolean, onClick: () -> Unit, onDelete: (() -> Unit)?) {
    val (icon, tint, src) = when (s.source) {
        ServerInfo.Source.Discovered -> Triple(R.drawable.ic_wifi, Ar.Blue, stringResource(R.string.src_wifi))
        ServerInfo.Source.Tether -> Triple(R.drawable.ic_cable, Ar.Green, stringResource(R.string.src_tether))
        ServerInfo.Source.Manual -> Triple(R.drawable.ic_pc, Ar.Dim, stringResource(R.string.src_manual))
        ServerInfo.Source.Usb -> Triple(R.drawable.ic_terminal, Ar.Dim, stringResource(R.string.src_usb))
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (selected) Ar.Red.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, tint, size = 40.dp, iconSize = 20.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.source == ServerInfo.Source.Tether) { Chip(src, Ar.Green); Spacer(Modifier.width(6.dp)) }
                Text(
                    if (s.source == ServerInfo.Source.Tether) "${s.host}:${s.port}" else "${s.host}:${s.port} · $src",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onDelete != null) IconButton(onClick = onDelete) { Icon(Icons.Default.Close, stringResource(R.string.delete), tint = Ar.Dim) }
        Box(
            Modifier.size(24.dp).clip(RoundedCornerShape(50))
                .background(if (selected) Ar.Red else Color.Transparent)
                .border(1.5.dp, if (selected) Ar.Red else Ar.Line, RoundedCornerShape(50)),
            contentAlignment = Alignment.Center,
        ) { if (selected) Icon(painterResource(R.drawable.ic_check), null, tint = Color.White, modifier = Modifier.size(15.dp)) }
    }
}

@Composable
private fun TetherCard(tethering: Boolean, onOpen: () -> Unit) {
    ArCard {
        Row(verticalAlignment = Alignment.Top) {
            IconBadge(R.drawable.ic_cable, Ar.Green)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.tether_title), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(
                    stringResource(if (tethering) R.string.tether_on_hint else R.string.tether_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (!tethering) {
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onOpen, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Ar.Card2, contentColor = Ar.Text),
            ) { Text(stringResource(R.string.tether_btn), fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun AddServerDialog(defaultPort: Int, onDismiss: () -> Unit, onAdd: (ServerInfo) -> Unit) {
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(defaultPort.toString()) }
    val valid = host.isNotBlank() && port.toIntOrNull() in 1..65535
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Ar.Card,
        shape = RoundedCornerShape(24.dp),
        title = { Text(stringResource(R.string.add_manual), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = host, onValueChange = { v ->
                        // позволяем вставить сразу «IP:порт»
                        val parts = v.trim().split(":")
                        if (parts.size == 2 && parts[1].toIntOrNull() != null) { host = parts[0]; port = parts[1] } else host = v.trim()
                    },
                    label = { Text(stringResource(R.string.ip_address)) }, singleLine = true, shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = port, onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text(stringResource(R.string.port)) }, singleLine = true, shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onAdd(ServerInfo(host, host, port.toInt(), source = ServerInfo.Source.Manual)) }) {
                Text(stringResource(R.string.add), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = Ar.Dim) } },
    )
}
