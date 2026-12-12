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

class MainActivity : ComponentActivity() {

    private lateinit var settings: Settings
    /** Сервер, пришедший по QR-ссылке soundtether://host:port. */
    private val deepLinkServer = mutableStateOf<ServerInfo?>(null)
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
        enableEdgeToEdge()
        settings = Settings(this)
        // Ссылку обрабатываем только при первом открытии: при повороте экрана (savedInstanceState != null)
        // и при запуске из «недавних» Android отдаёт тот же intent, и режим запускался бы заново.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) handleIntent(intent)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            SoundTetherTheme {
                var screen by remember { mutableStateOf("main") }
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
        val host = uri.host ?: return
        val port = if (uri.port > 0) uri.port else Proto.DEFAULT_PORT
        val s = ServerInfo(host, host, port, source = ServerInfo.Source.Manual)
        settings.addManual(s)
        settings.lastServerKey = s.key
        deepLinkServer.value = s
        // soundtether://host:port?start=speaker|mic — сразу запустить режим (QR «в один шаг», проверка через adb)
        when (uri.getQueryParameter("start")) {
            "speaker" -> startMode(s, "speaker")
            "mic" -> startMode(s, "mic")
            else -> Toast.makeText(this, getString(R.string.qr_added, s.key), Toast.LENGTH_SHORT).show()
        }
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
