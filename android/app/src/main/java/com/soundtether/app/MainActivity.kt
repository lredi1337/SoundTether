package com.soundtether.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.soundtether.app.net.Proto
import com.soundtether.app.net.ServerInfo
import com.soundtether.app.ui.SoundTetherTheme
import com.soundtether.app.ui.MainScreen
import com.soundtether.app.ui.SettingsScreen
import com.soundtether.app.ui.LinkStartDialog

class MainActivity : ComponentActivity() {

    private lateinit var settings: Settings
    /** Сервер, пришедший по QR-ссылке soundtether://host:port. */
    private val deepLinkServer = mutableStateOf<ServerInfo?>(null)
    /** Запуск режима по ссылке, ждущий подтверждения пользователя: (сервер, режим). */
    private val pendingLinkStart = mutableStateOf<Pair<ServerInfo, String>?>(null)
    private var pendingMicServer: ServerInfo? = null

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val s = pendingMicServer
        pendingMicServer = null
        if (granted && s != null) AudioService.start(this, s, "mic")
        else if (!granted) Toast.makeText(this, R.string.err_mic_permission, Toast.LENGTH_LONG).show()
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Интерфейс всегда тёмный: светлые значки строки состояния, даже если в системе светлая тема
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        settings = Settings(this)
        // Ссылку обрабатываем только при первом открытии: при повороте экрана (savedInstanceState != null)
        // и при запуске из «недавних» Android отдаёт тот же intent, и режим запускался бы заново.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) handleIntent(intent)

        // только при первом открытии, не при каждом повороте экрана
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            SoundTetherTheme {
                var screen by remember { mutableStateOf("main") }
                pendingLinkStart.value?.let { (s, mode) ->
                    LinkStartDialog(s, mode,
                        onConfirm = {
                            pendingLinkStart.value = null
                            settings.addManual(s); settings.lastServerKey = s.key; deepLinkServer.value = s
                            startMode(s, mode)
                        },
                        onDismiss = { pendingLinkStart.value = null })
                }
                BackHandler(enabled = screen != "main") { screen = "main" }
                when (screen) {
                    "settings" -> SettingsScreen(settings, onBack = { screen = "main" })
                    else -> MainScreen(
                        settings = settings,
                        deepLinkServer = deepLinkServer.value,
                        onStart = ::startMode,
                        onStop = { AudioService.send(this, AudioService.ACTION_STOP) },
                        onToggleMute = { AudioService.send(this, AudioService.ACTION_TOGGLE_MUTE) },
                        onOpenSettings = { screen = "settings" },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val uri: Uri = intent?.data ?: return
        if (uri.scheme != "soundtether") return
        val host = uri.host?.trim().orEmpty()
        val port = if (uri.port == -1) Proto.DEFAULT_PORT else uri.port
        if (host.isEmpty() || port !in 1..65535) {
            Toast.makeText(this, R.string.link_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        val s = ServerInfo(host, host, port, source = ServerInfo.Source.Manual)
        val mode = when (uri.getQueryParameter("start")) { "speaker" -> "speaker"; "mic" -> "mic"; else -> null }
        // Ссылку может открыть любой сайт или приложение. Без вопроса запускаем только динамик
        // к ПК в локальной сети (QR «в один шаг», проверка через adb); микрофон и внешние адреса — после подтверждения.
        if (mode != null && (mode == "mic" || !isLocalAddress(host))) {
            pendingLinkStart.value = s to mode
            return
        }
        settings.addManual(s)
        settings.lastServerKey = s.key
        deepLinkServer.value = s
        if (mode != null) startMode(s, mode)
        else Toast.makeText(this, getString(R.string.qr_added, s.key), Toast.LENGTH_SHORT).show()
    }

    /** IPv4 из локальных диапазонов: 10/8, 172.16/12, 192.168/16, 127/8, 169.254/16. Имена и IPv6 — не локальные. */
    private fun isLocalAddress(host: String): Boolean {
        val p = host.split('.').map { it.toIntOrNull() ?: return false }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || p[0] == 127 || (p[0] == 172 && p[1] in 16..31) ||
            (p[0] == 192 && p[1] == 168) || (p[0] == 169 && p[1] == 254)
    }

    private fun startMode(server: ServerInfo, mode: String) {
        if (mode == "mic" && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingMicServer = server
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        AudioService.start(this, server, mode)
    }
}
