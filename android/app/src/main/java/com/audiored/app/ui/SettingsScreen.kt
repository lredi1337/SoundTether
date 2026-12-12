package com.audiored.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.audiored.app.R
import com.audiored.app.Settings
import kotlin.math.roundToInt

private val bitrates = listOf(64, 96, 128, 160, 192, 256, 320)

@Composable
fun SettingsScreen(s: Settings, onBack: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                Text(stringResource(R.string.settings), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Text(stringResource(R.string.settings_apply_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section(stringResource(R.string.sec_quality)) {
                var codec by remember { mutableStateOf(s.codec) }
                Chips(stringResource(R.string.codec), listOf("opus" to "Opus", "pcm" to stringResource(R.string.codec_pcm)), codec) { codec = it; s.codec = it }
                if (codec == "opus") {
                    var br by remember { mutableIntStateOf(bitrates.indexOfFirst { it >= s.bitrateKbps }.coerceAtLeast(0)) }
                    Text(stringResource(R.string.bitrate) + ": ${bitrates[br]} " + stringResource(R.string.kbps))
                    Slider(value = br.toFloat(), onValueChange = { br = it.roundToInt(); s.bitrateKbps = bitrates[br] },
                        valueRange = 0f..(bitrates.size - 1).toFloat(), steps = bitrates.size - 2)
                }
                var frame by remember { mutableIntStateOf(s.frameMs) }
                Chips(stringResource(R.string.frame_size), listOf(5, 10, 20).map { it.toString() to "$it ms" }, frame.toString()) {
                    frame = it.toInt(); s.frameMs = frame
                }
                var transport by remember { mutableStateOf(s.transport) }
                Chips(stringResource(R.string.transport), listOf("auto" to stringResource(R.string.auto), "udp" to "UDP", "tcp" to "TCP"), transport) {
                    transport = it; s.transport = it
                }
                Hint(stringResource(R.string.transport_hint))
            }

            Section(stringResource(R.string.sec_speaker)) {
                var buf by remember { mutableFloatStateOf(s.bufferMs.toFloat()) }
                Text(stringResource(R.string.buffer) + ": ${buf.roundToInt()} ms")
                Slider(value = buf, onValueChange = { buf = it; s.bufferMs = (it / 10).roundToInt() * 10 }, valueRange = 20f..300f)
                Row {
                    Text(stringResource(R.string.buffer_min), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.buffer_stable), style = MaterialTheme.typography.bodySmall)
                }
                var stereo by remember { mutableStateOf(s.speakerStereo) }
                SwitchRow(stringResource(R.string.stereo), stereo) { stereo = it; s.speakerStereo = it }
                var vol by remember { mutableFloatStateOf(s.volume) }
                Text(stringResource(R.string.volume) + ": ${(vol * 100).roundToInt()}%")
                Slider(value = vol, onValueChange = { vol = it; s.volume = it })
                var noisy by remember { mutableStateOf(s.muteOnHeadphonesUnplug) }
                SwitchRow(stringResource(R.string.mute_on_unplug), noisy) { noisy = it; s.muteOnHeadphonesUnplug = it }
            }

            Section(stringResource(R.string.sec_mic)) {
                var src by remember { mutableStateOf(s.micSource) }
                Chips(stringResource(R.string.mic_source), listOf("mic" to "MIC", "voice" to "VOICE_COMM", "unprocessed" to "UNPROCESSED"), src) {
                    src = it; s.micSource = it
                }
                Hint(stringResource(R.string.mic_source_hint))
                var ns by remember { mutableStateOf(s.noiseSuppressor) }
                SwitchRow(stringResource(R.string.ns), ns) { ns = it; s.noiseSuppressor = it }
                var aec by remember { mutableStateOf(s.echoCanceler) }
                SwitchRow(stringResource(R.string.aec), aec) { aec = it; s.echoCanceler = it }
                var agc by remember { mutableStateOf(s.autoGain) }
                SwitchRow(stringResource(R.string.agc), agc) { agc = it; s.autoGain = it }
                var stereo by remember { mutableStateOf(s.micStereo) }
                SwitchRow(stringResource(R.string.stereo), stereo) { stereo = it; s.micStereo = it }
                var gain by remember { mutableFloatStateOf(s.micGainDb) }
                Text(stringResource(R.string.gain) + ": ${if (gain > 0) "+" else ""}${gain.roundToInt()} dB")
                Slider(value = gain, onValueChange = { gain = it.roundToInt().toFloat(); s.micGainDb = gain }, valueRange = -20f..30f)
            }

            Section(stringResource(R.string.sec_connection)) {
                var port by remember { mutableStateOf(s.port.toString()) }
                OutlinedTextField(
                    value = port, onValueChange = { v -> port = v.filter(Char::isDigit).take(5); port.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { s.port = it } },
                    label = { Text(stringResource(R.string.port)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                var dport by remember { mutableStateOf(s.discoveryPort.toString()) }
                OutlinedTextField(
                    value = dport, onValueChange = { v -> dport = v.filter(Char::isDigit).take(5); dport.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { s.discoveryPort = it } },
                    label = { Text(stringResource(R.string.discovery_port)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                var rec by remember { mutableStateOf(s.autoReconnect) }
                SwitchRow(stringResource(R.string.auto_reconnect), rec) { rec = it; s.autoReconnect = it }
            }
            Spacer(Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun Chips(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Text(label)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, text) ->
            FilterChip(selected = key == selected, onClick = { onSelect(key) }, label = { Text(text, fontSize = 13.sp) })
        }
    }
}

@Composable
private fun SwitchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Text(text, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
