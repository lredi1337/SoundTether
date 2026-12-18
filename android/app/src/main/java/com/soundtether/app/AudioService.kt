package com.soundtether.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.soundtether.app.audio.Engine
import com.soundtether.app.audio.MicEngine
import com.soundtether.app.audio.SpeakerEngine
import com.soundtether.app.net.AuthProof
import com.soundtether.app.net.Connection
import com.soundtether.app.net.Proto
import com.soundtether.app.net.ServerInfo
import com.soundtether.app.net.StreamParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress

enum class Status { IDLE, CONNECTING, STREAMING, RECONNECTING, ERROR }

data class UiState(
    val status: Status = Status.IDLE,
    val mode: String? = null,
    val server: ServerInfo? = null,
    val serverName: String? = null,
    val message: String? = null,
    val rttMs: Int = -1,
    val bufferMs: Int = -1,
    val lost: Long = 0,
    val levelDb: Float = -100f,
    val muted: Boolean = false,
    val ducked: Boolean = false,
    val codecDesc: String = "",
)

/** Общее состояние для интерфейса. */
object AppState {
    internal val mutable = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = mutable
}

private class FatalError(msg: String) : Exception(msg)

/**
 * Foreground Service: держит соединение и звук, пока экран выключен.
 * Переподключается при обрыве связи.
 */
class AudioService : Service() {

    companion object {
        const val ACTION_START = "com.soundtether.START"
        const val ACTION_STOP = "com.soundtether.STOP"
        const val ACTION_VOL_UP = "com.soundtether.VOL_UP"
        const val ACTION_VOL_DOWN = "com.soundtether.VOL_DOWN"
        const val ACTION_TOGGLE_MUTE = "com.soundtether.MUTE"
        private const val CHANNEL = "soundtether"
        private const val NOTIF_ID = 1
        private const val RECONNECT_GIVE_UP_MS = 5 * 60_000L

        fun start(ctx: Context, server: ServerInfo, mode: String) {
            val i = Intent(ctx, AudioService::class.java).setAction(ACTION_START)
                .putExtra("host", server.host).putExtra("port", server.port)
                .putExtra("name", server.name).putExtra("mode", mode)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun send(ctx: Context, action: String) {
            if (AppState.state.value.status == Status.IDLE && action != ACTION_STOP) return
            ctx.startService(Intent(ctx, AudioService::class.java).setAction(action))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null
    /** Идущая остановка: новый запуск ждёт её, чтобы она не освободила его блокировки и не остановила сервис. */
    @Volatile private var stopJob: Job? = null
    @Volatile private var engine: Engine? = null
    @Volatile private var conn: Connection? = null
    private lateinit var settings: Settings
    private lateinit var am: AudioManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var focusRequest: AudioFocusRequest? = null
    private var noisyRegistered = false
    @Volatile private var focusDucked = false
    @Volatile private var streamedOk = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        am = getSystemService(AUDIO_SERVICE) as AudioManager
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val host = intent.getStringExtra("host") ?: return START_NOT_STICKY
                val port = intent.getIntExtra("port", Proto.DEFAULT_PORT)
                val name = intent.getStringExtra("name") ?: host
                val mode = if (intent.getStringExtra("mode") == "mic") "mic" else "speaker"
                val server = ServerInfo(name, host, port)
                // Тот же режим к тому же ПК уже идёт — не рвём соединение повторным запуском.
                val cur = AppState.state.value
                val running = job?.isActive == true && cur.status != Status.IDLE && cur.status != Status.ERROR
                if (running && cur.mode == mode && cur.server?.host == host && cur.server?.port == port) return START_NOT_STICKY
                if (!goForeground(mode)) { stopSelf(); return START_NOT_STICKY }
                startSession(server, mode)
            }
            ACTION_STOP -> stopAll()
            ACTION_VOL_UP -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            ACTION_VOL_DOWN -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            ACTION_TOGGLE_MUTE -> {
                val m = !AppState.state.value.muted
                // включаем звук снова — снова забираем аудиофокус (его могли отдать другому приложению)
                if (!m && AppState.state.value.mode == "speaker" && AppState.state.value.status == Status.STREAMING) requestFocus()
                engine?.muted = m
                AppState.mutable.update { it.copy(muted = m) }
                updateNotification()
            }
            null -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun goForeground(mode: String): Boolean {
        if (mode == "mic" && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            AppState.mutable.value = UiState(status = Status.ERROR, message = getString(R.string.err_mic_permission))
            return false
        }
        val type = if (Build.VERSION.SDK_INT >= 29) {
            if (mode == "mic") ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else 0
        return try {
            AppState.mutable.update { it.copy(mode = mode) }
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
            true
        } catch (e: Exception) {
            AppState.mutable.value = UiState(status = Status.ERROR, message = e.message)
            false
        }
    }

    // ───────────── Сессия ─────────────

    private fun startSession(server: ServerInfo, mode: String) {
        val old = job
        val pendingStop = stopJob
        job = scope.launch {
            old?.let { it.cancel(); it.join() }
            pendingStop?.join()
            acquireLocks(mode)
            AppState.mutable.value = UiState(status = Status.CONNECTING, mode = mode, server = server, serverName = server.name)
            updateNotification()
            var attempt = 0
            var failingSince = SystemClock.elapsedRealtime()
            while (isActive) {
                streamedOk = false
                try {
                    runSession(server, mode)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: FatalError) {
                    setState(Status.ERROR, e.message)
                    break
                } catch (e: Exception) {
                    AppState.mutable.update { it.copy(message = e.message ?: e.toString()) }
                }
                if (!settings.autoReconnect) { setState(Status.ERROR, AppState.state.value.message ?: getString(R.string.st_disconnected)); break }
                // после успешной трансляции начинаем отсчёт заново: быстрый первый повтор
                if (streamedOk) { attempt = 0; failingSince = SystemClock.elapsedRealtime() }
                // ПК выключен или ушёл из сети — не пытаться вечно (батарея), сообщить пользователю
                if (SystemClock.elapsedRealtime() - failingSince > RECONNECT_GIVE_UP_MS) {
                    setState(Status.ERROR, getString(R.string.err_gave_up, AppState.state.value.message ?: getString(R.string.st_disconnected)))
                    break
                }
                attempt++
                setState(Status.RECONNECTING, AppState.state.value.message)
                delay(minOf(500L * attempt, 3000L))
            }
            if (AppState.state.value.status == Status.ERROR) {
                val me = coroutineContext[Job]
                withContext(Dispatchers.Main + NonCancellable) {
                    // за это время могли запустить новую сессию — тогда её не трогаем
                    if (job === me) { job = null; releaseLocks(); stopForegroundCompat(); stopSelf() }
                }
            }
        }
    }

    private fun setState(s: Status, msg: String? = null) {
        AppState.mutable.update { it.copy(status = s, message = msg, levelDb = -100f) }
        updateNotification()
    }

    private suspend fun runSession(server: ServerInfo, mode: String) {
        val welcome = CompletableDeferred<JSONObject>()
        val started = CompletableDeferred<JSONObject>()
        val closed = CompletableDeferred<String>()
        val pending = CompletableDeferred<Unit>()
        var fatal: String? = null
        var serverId = ""

        val c = Connection(server.host, server.port, object : Connection.Listener {
            override fun onJson(msg: JSONObject) {
                when (msg.optString("t")) {
                    "auth" -> {
                        // ПК сообщил свой id и nonce. Если этот ПК раньше выдал нам ключ, доказываем, что знаем его,
                        // не отправляя сам ключ: доказательство годится только для этой сессии и этого адреса ПК.
                        serverId = msg.optString("server")
                        val nonce = msg.optString("nonce")
                        val token = tokenFor(serverId)
                        val serverIp = (conn?.remoteAddress as? Inet4Address)?.hostAddress
                        val proof = if (token != null && nonce.isNotEmpty() && serverIp != null)
                            AuthProof.compute(token, serverId, nonce, installId(), serverIp) else ""
                        conn?.sendJson(JSONObject().put("t", "auth").put("proof", proof))
                    }
                    "pending" -> {
                        pending.complete(Unit)
                        AppState.mutable.update { it.copy(message = getString(R.string.st_wait_approval)) }
                        updateNotification()
                    }
                    "welcome" -> {
                        msg.optString("token").takeIf { it.isNotEmpty() }?.let { saveToken(msg.optString("server", serverId), it) }
                        welcome.complete(msg)
                    }
                    "started" -> started.complete(msg)
                    "error" -> {
                        val text = msg.optString("msg", "error")
                        when (msg.optString("code")) {
                            "proto" -> fatal = getString(R.string.err_protocol) + "\n" + text
                            "denied" -> fatal = getString(R.string.err_denied)
                            "approval" -> fatal = getString(R.string.err_no_approval)
                            "busy" -> fatal = getString(R.string.err_approval_busy)
                        }
                        if (!started.isCompleted) started.completeExceptionally(Exception(text))
                        if (!welcome.isCompleted) welcome.completeExceptionally(Exception(text))
                        closed.complete(text)
                    }
                    "stopped" -> closed.complete(getString(R.string.st_server_stopped))
                    "bye" -> closed.complete(getString(R.string.st_server_stopped))
                    "ping" -> conn?.sendJson(JSONObject().put("t", "pong").put("ts", msg.opt("ts")))
                    "pong" -> {
                        val rtt = (SystemClock.elapsedRealtime() - msg.optLong("ts")).toInt()
                        AppState.mutable.update { it.copy(rttMs = rtt) }
                    }
                }
            }
            override fun onAudioFrame(data: ByteArray, len: Int) { engine?.onTcpAudio(data, len) }
            override fun onClosed(reason: String) {
                closed.complete(reason)
                welcome.completeExceptionally(Exception(reason))
                started.completeExceptionally(Exception(reason))
            }
        })
        conn = c
        try {
            try { c.connect() } catch (e: Exception) { throw Exception(getString(R.string.err_connect, server.host, server.port) + " (" + (e.message ?: "") + ")") }
            c.sendJson(JSONObject().put("t", "hello").put("proto", Proto.VERSION).put("app", "SoundTether-Android")
                .put("ver", appVersion()).put("device", deviceName()).put("id", installId()).put("auth", 1))
            // withTimeoutOrNull, а не withTimeout: таймаут withTimeout — это CancellationException,
            // и цикл переподключения принимал его за «Стоп» и навсегда замолкал.
            // Незнакомому телефону ПК отвечает «pending» и ждёт решения пользователя (до минуты).
            val w = try {
                withTimeoutOrNull(4000) { welcome.await() }
                    ?: if (pending.isCompleted) withTimeoutOrNull(65_000) { welcome.await() } else null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { fatal?.let { throw FatalError(it) }; throw e }
                ?: throw Exception(getString(R.string.st_timeout))
            if (pending.isCompleted) AppState.mutable.update { it.copy(message = null) }
            val session = w.optLong("session").toInt()
            val udpPort = w.optInt("udpPort", server.port)
            val serverName = w.optString("name", server.name)

            val transport = settings.resolveTransport(server.host)
            val req = StreamParams(
                mode = mode,
                codec = if (settings.codec == "pcm") Proto.CODEC_PCM else Proto.CODEC_OPUS,
                bitrate = settings.bitrateKbps * 1000,
                frameMs = settings.frameMs,
                channels = if (mode == "mic") (if (settings.micStereo) 2 else 1) else (if (settings.speakerStereo) 2 else 1),
                transport = transport,
            )
            c.sendJson(JSONObject().put("t", "start").put("mode", req.mode).put("codec", Proto.codecName(req.codec))
                .put("bitrate", req.bitrate).put("frameMs", req.frameMs).put("channels", req.channels).put("transport", req.transport))
            val st = withTimeoutOrNull(4000) { started.await() } ?: throw Exception(getString(R.string.st_timeout))
            val p = StreamParams(
                mode = st.optString("mode", req.mode),
                codec = if (st.optString("codec") == "pcm") Proto.CODEC_PCM else Proto.CODEC_OPUS,
                bitrate = st.optInt("bitrate", req.bitrate),
                frameMs = st.optInt("frameMs", req.frameMs),
                channels = st.optInt("channels", req.channels),
                transport = st.optString("transport", req.transport),
            )

            val addr: InetAddress = c.remoteAddress ?: InetAddress.getByName(server.host)
            val e: Engine = if (p.isSpeaker) SpeakerEngine(this, p, session, addr, udpPort, settings)
            else MicEngine(this, p, session, addr, udpPort, c, settings)
            e.muted = AppState.state.value.muted
            engine = e
            e.start()
            if (p.isSpeaker) requestFocus() else abandonFocus()

            val desc = (if (p.codec == Proto.CODEC_OPUS) "Opus ${p.bitrate / 1000} ${getString(R.string.kbps)}" else "PCM") +
                " · ${p.frameMs} ${getString(R.string.unit_ms)} · ${getString(if (p.channels == 2) R.string.ch_stereo else R.string.ch_mono)} · ${p.transport.uppercase()}"
            settings.lastServerKey = server.key
            streamedOk = true
            AppState.mutable.update { it.copy(status = Status.STREAMING, serverName = serverName, codecDesc = desc, message = null) }
            updateNotification()

            var tick = 0
            while (!closed.isCompleted) {
                delay(250)
                tick++
                if (SystemClock.elapsedRealtime() - c.lastRxMs > 5000) { c.close(getString(R.string.st_timeout)); break }
                if (tick % 4 == 0) c.sendJson(JSONObject().put("t", "ping").put("ts", SystemClock.elapsedRealtime()))
                if (e is SpeakerEngine) {
                    e.error?.let { throw Exception(it) }
                    val inCall = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
                    e.ducked = inCall || focusDucked
                    e.volume = settings.volume
                    if (tick % 2 == 0) c.sendJson(JSONObject().put("t", "stats").put("bufferMs", e.bufferMs).put("lost", e.lost))
                } else if (e is MicEngine) {
                    e.gainDb = settings.micGainDb
                    e.error?.let { throw Exception(it) }
                    if (tick % 2 == 0) c.sendJson(JSONObject().put("t", "level").put("db", e.levelDb.toDouble()))
                }
                AppState.mutable.update {
                    it.copy(levelDb = e.levelDb, bufferMs = e.bufferMs, lost = e.lost, ducked = (e as? SpeakerEngine)?.ducked ?: false)
                }
            }
            val reason = closed.await()
            fatal?.let { throw FatalError(it) }
            throw Exception(reason)
        } finally {
            withContext(NonCancellable) {
                engine?.stop()
                engine = null
                if (!c.isClosed) {
                    c.sendJson(JSONObject().put("t", "stop"))
                    c.bye()
                }
                conn = null
            }
        }
    }

    private fun appVersion(): String = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" } catch (_: Exception) { "1.0" }

    private fun deviceName(): String {
        val m = Build.MODEL ?: "Android"
        val b = Build.MANUFACTURER ?: ""
        return if (m.startsWith(b, ignoreCase = true)) m else "$b $m".trim()
    }

    /** Ключи доступа, выданные компьютерами (по id компьютера). */
    private fun tokenFor(serverId: String): String? =
        if (serverId.isEmpty()) null else getSharedPreferences("soundtether", MODE_PRIVATE).getString("token_$serverId", null)

    private fun saveToken(serverId: String, token: String) {
        if (serverId.isEmpty()) return
        getSharedPreferences("soundtether", MODE_PRIVATE).edit().putString("token_$serverId", token).apply()
    }

    private fun installId(): String {
        val sp = getSharedPreferences("soundtether", MODE_PRIVATE)
        return sp.getString("installId", null) ?: java.util.UUID.randomUUID().toString().also { sp.edit().putString("installId", it).apply() }
    }

    // ───────────── Звук: фокус, наушники ─────────────

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> focusDucked = true
            AudioManager.AUDIOFOCUS_LOSS -> {
                // на телефоне включили другую музыку или видео — выключаем звук ПК, а не играем поверх
                focusDucked = false
                focusRequest = null
                engine?.muted = true
                AppState.mutable.update { it.copy(muted = true) }
                updateNotification()
            }
            else -> focusDucked = false
        }
    }

    private fun requestFocus() {
        if (focusRequest != null) return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(focusListener)
            .setWillPauseWhenDucked(true)
            .build()
        am.requestAudioFocus(req)
        focusRequest = req
    }

    private fun abandonFocus() {
        focusRequest?.let { am.abandonAudioFocusRequest(it) }
        focusRequest = null
        focusDucked = false
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && AppState.state.value.mode == "speaker" && settings.muteOnHeadphonesUnplug) {
                engine?.muted = true
                AppState.mutable.update { it.copy(muted = true) }
                updateNotification()
            }
        }
    }

    private fun acquireLocks(mode: String) {
        if (wakeLock == null) {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SoundTether:stream").apply { setReferenceCounted(false); acquire() }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val lockMode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(lockMode, "SoundTether:wifi").apply { setReferenceCounted(false); acquire() }
        }
        if (!noisyRegistered) {
            ContextCompat.registerReceiver(this, noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            noisyRegistered = true
        }
    }

    private fun releaseLocks() {
        try { wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        try { wifiLock?.release() } catch (_: Exception) {}
        wifiLock = null
        if (noisyRegistered) { try { unregisterReceiver(noisyReceiver) } catch (_: Exception) {}; noisyRegistered = false }
        abandonFocus()
    }

    // ───────────── Остановка ─────────────

    private fun stopAll() {
        val j = job
        job = null
        stopJob = scope.launch {
            j?.cancel()
            j?.join()
            withContext(Dispatchers.Main + NonCancellable) {
                // «Стоп» и сразу «Старт»: новая сессия уже идёт — не освобождаем её блокировки и не гасим сервис
                if (job != null) return@withContext
                releaseLocks()
                AppState.mutable.value = UiState(status = Status.IDLE)
                stopForegroundCompat(); stopSelf()
            }
        }
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        job?.cancel()
        engine?.stop()
        conn?.close()
        releaseLocks()
        scope.cancel()
        if (AppState.state.value.status != Status.ERROR) AppState.mutable.value = UiState(status = Status.IDLE)
        super.onDestroy()
    }

    // ───────────── Уведомление ─────────────

    private fun pending(action: String, code: Int): PendingIntent =
        PendingIntent.getService(this, code, Intent(this, AudioService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun buildNotification(): android.app.Notification {
        val s = AppState.state.value
        val isMic = s.mode == "mic"
        val title = getString(if (isMic) R.string.mode_mic else R.string.mode_speaker) + " — " + (s.serverName ?: s.server?.host ?: "")
        val text = when (s.status) {
            Status.CONNECTING -> getString(R.string.st_connecting)
            Status.RECONNECTING -> getString(R.string.st_reconnecting)
            Status.STREAMING -> if (s.muted) getString(R.string.st_muted) else getString(R.string.st_streaming)
            Status.ERROR -> s.message ?: getString(R.string.st_error)
            Status.IDLE -> ""
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.btn_stop), pending(ACTION_STOP, 1))
        if (isMic) {
            b.addAction(0, getString(if (s.muted) R.string.btn_unmute else R.string.btn_mute), pending(ACTION_TOGGLE_MUTE, 2))
        } else {
            b.addAction(0, getString(R.string.btn_vol_down), pending(ACTION_VOL_DOWN, 3))
            b.addAction(0, getString(R.string.btn_vol_up), pending(ACTION_VOL_UP, 4))
        }
        return b.build()
    }

    private fun updateNotification() {
        if (AppState.state.value.status == Status.IDLE) return
        try {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, buildNotification())
        } catch (_: Exception) {}
    }
}
