using System.Net;
using System.Net.Sockets;
using SoundTether.Server.Audio;
using SoundTether.Server.Protocol;
using SoundTether.Server.Sys;

namespace SoundTether.Server.Net;

/// <summary>Сервер SoundTether: TCP-управление, UDP-звук, обнаружение, захват и вывод звука.</summary>
public sealed class AudioServer : IDisposable
{
    public AppSettings Settings { get; }
    readonly object _lock = new();
    readonly List<ClientSession> _sessions = new();
    ClientSession[] _speakers = Array.Empty<ClientSession>();
    readonly DeviceWatcher _watcher;
    readonly EndpointMuter _muter = new();

    TcpListener? _listener;
    Socket? _udp;
    Thread? _udpThread;
    Discovery? _discovery;
    LoopbackSource? _loop;
    CancellationTokenSource? _cts;
    uint _nextId = (uint)Random.Shared.Next(1, int.MaxValue);

    public bool Running { get; private set; }
    public event Action? Changed;
    public event Action<string>? Log;

    public AudioServer(AppSettings settings)
    {
        Settings = settings;
        _watcher = new DeviceWatcher();
        _watcher.DeviceGone += OnDeviceGone;
        // прошлый запуск завершился во время трансляции (сбой, выключение) — вернуть устройство вывода
        if (Settings.RestoreDefaultDeviceId != null) lock (_lock) RestoreDefaultLocked();
    }

    public DeviceWatcher Watcher => _watcher;
    public float LoopbackLevelDb => _loop?.LevelDb ?? -100f;
    public string? LoopbackDeviceName => _loop?.DeviceName;

    public ClientSession[] Sessions { get { lock (_lock) return _sessions.ToArray(); } }

    public void LogMsg(string s) => Log?.Invoke($"[{DateTime.Now:HH:mm:ss}] {s}");
    public void NotifyChanged() => Changed?.Invoke();

    // ───────────── Запуск / остановка ─────────────

    public void Start()
    {
        if (Running) return;
        _cts = new CancellationTokenSource();
        int port = Settings.Port;
        try
        {
            _listener = new TcpListener(IPAddress.Any, port);
            _listener.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ExclusiveAddressUse, true);
            _listener.Start();

            _udp = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp);
            _udp.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ExclusiveAddressUse, true);
            _udp.Bind(new IPEndPoint(IPAddress.Any, port));
            _udp.ReceiveBufferSize = 1 << 20;
            _udp.SendBufferSize = 1 << 20;
            // не получать ICMP «порт недоступен» как исключение при чтении
            const int SIO_UDP_CONNRESET = -1744830452;
            try { _udp.IOControl(SIO_UDP_CONNRESET, new byte[] { 0 }, null); } catch { }
        }
        catch (Exception ex)
        {
            LogMsg($"Не удалось открыть порт {port}: {ex.Message}");
            StopSockets();
            throw;
        }

        try
        {
            _discovery = new Discovery(Settings);
            _discovery.Start();
        }
        catch (Exception ex) { LogMsg($"Обнаружение недоступно (порт {Settings.DiscoveryPort}): {ex.Message}"); _discovery = null; }

        _udpThread = new Thread(UdpLoop) { IsBackground = true, Name = "SoundTether UDP" };
        _udpThread.Start();
        _ = AcceptLoop(_listener, _cts.Token);

        Running = true;
        LogMsg($"Сервер запущен: порт {port} (TCP/UDP), обнаружение {Settings.DiscoveryPort}/UDP");
        NotifyChanged();
    }

    public void Stop()
    {
        if (!Running) return;
        Running = false;
        _cts?.Cancel();
        foreach (var s in Sessions) s.Shutdown();
        lock (_lock) { _sessions.Clear(); _speakers = Array.Empty<ClientSession>(); UpdateLoopbackLocked(); }
        StopSockets();
        _discovery?.Dispose(); _discovery = null;
        _cts?.Dispose(); _cts = null;
        LogMsg("Сервер остановлен");
        NotifyChanged();
    }

    void StopSockets()
    {
        try { _listener?.Stop(); } catch { }
        _listener = null;
        try { _udp?.Close(); } catch { }
        _udp = null;
        _udpThread?.Join(500);
        _udpThread = null;
    }

    async Task AcceptLoop(TcpListener listener, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            TcpClient c;
            try { c = await listener.AcceptTcpClientAsync(ct); }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch (Exception)
            {
                // Клиент оборвал соединение (RST) раньше, чем мы его приняли, и т.п.
                // Это проблема одного подключения: продолжаем слушать, иначе сервер «глохнет».
                if (ct.IsCancellationRequested) break;
                continue;
            }
            try
            {
                ClientSession s;
                lock (_lock)
                {
                    if (_sessions.Count >= 16) { c.Close(); continue; }
                    uint id = unchecked(_nextId++);
                    if (id == 0) id = unchecked(_nextId++);
                    s = new ClientSession(this, c, id);
                    _sessions.Add(s);
                }
                s.Run();
                NotifyChanged();
            }
            catch (Exception) { try { c.Close(); } catch { } }
        }
    }

    void UdpLoop()
    {
        var sock = _udp;
        if (sock == null) return;
        var buf = new byte[65536];
        EndPoint from = new IPEndPoint(IPAddress.Any, 0);
        while (Running || sock == _udp)
        {
            int n;
            try { n = sock.ReceiveFrom(buf, ref from); }
            catch (SocketException) { if (_udp != sock) break; continue; }
            catch { break; }
            HandleAudio(null, buf.AsSpan(0, n), (IPEndPoint)from);
        }
    }

    public void SendUdp(ReadOnlySpan<byte> packet, IPEndPoint ep)
    {
        try { _udp?.SendTo(packet, SocketFlags.None, ep); } catch { }
    }

    // ───────────── Звук ─────────────

    /// <summary>Аудиопакет из UDP (from != null) или из TCP-кадра (session != null).</summary>
    public void HandleAudio(ClientSession? session, ReadOnlySpan<byte> data, IPEndPoint? from)
    {
        if (!Proto.TryParseHeader(data, out var h)) return;
        if (session == null)
        {
            lock (_lock) session = _sessions.Find(s => s.Id == h.Session);
            if (session == null) return;
            // пакет должен прийти с того же IP, что и TCP-соединение
            if (from != null && !from.Address.Equals(session.Remote.Address) && !IPAddress.IsLoopback(session.Remote.Address)) return;
        }
        if (h.Session != session.Id) return;

        if (h.Type == Proto.TypeUdpHello && from != null)
        {
            var old = session.UdpEndpoint;
            if (old == null || !old.Equals(from)) session.UdpEndpoint = new IPEndPoint(from.Address, from.Port);
        }
        else if (h.Type == Proto.TypeAudio)
        {
            session.CountIn(data.Length);
            session.Receiver?.Put(h.Seq, data[Proto.HeaderSize..]);
        }
    }

    /// <summary>Запуск потока для сессии. Возвращает текст ошибки или null.</summary>
    public string? StartStream(ClientSession s, StreamParams p)
    {
        lock (_lock)
        {
            StopStreamLocked(s);
            s.Params = p;
            if (p.IsSpeaker)
            {
                s.Sender = new AudioSender(p, s.Id, s.SendAudio);
                _speakers = _sessions.Where(x => x.Sender != null).ToArray();
                UpdateLoopbackLocked();
                LogMsg($"{s.DeviceName}: динамик, {Describe(p)}");
            }
            else
            {
                var rx = new AudioReceiver(p.Codec, p.Channels, p.FrameSamples, Settings.MicBufferMs) { GainDb = Settings.MicGainDb };
                try
                {
                    var sink = new MicSink(MicDeviceId(), rx);
                    sink.Failed += msg => { LogMsg("Вывод микрофона: " + msg); RestartMic(s); };
                    s.Receiver = rx;
                    s.Sink = sink;
                    LogMsg($"{s.DeviceName}: микрофон → {sink.DeviceName}, {Describe(p)}");
                }
                catch (Exception ex)
                {
                    s.Params = null;
                    LogMsg("Не удалось открыть устройство вывода микрофона: " + ex.Message);
                    return "Output device error: " + ex.Message;
                }
            }
        }
        NotifyChanged();
        return null;
    }

    static string Describe(StreamParams p) =>
        $"{(p.Codec == Proto.CodecOpus ? $"Opus {p.Bitrate / 1000} кбит/с" : "PCM")}, {p.FrameMs} мс, {(p.Channels == 2 ? "стерео" : "моно")}, {p.Transport.ToUpperInvariant()}";

    public void StopStream(ClientSession s)
    {
        lock (_lock) StopStreamLocked(s);
        NotifyChanged();
    }

    void StopStreamLocked(ClientSession s)
    {
        if (s.Sender != null)
        {
            s.Sender.Close();
            s.Sender = null;
            _speakers = _sessions.Where(x => x.Sender != null).ToArray();
            UpdateLoopbackLocked();
        }
        if (s.Sink != null) { s.Sink.Dispose(); s.Sink = null; }
        s.Receiver = null;
        s.Params = null;
        s.UdpEndpoint = null;
    }

    void RestartMic(ClientSession s)
    {
        Task.Run(async () =>
        {
            await Task.Delay(500);
            var p = s.Params;
            if (p != null && !p.IsSpeaker && Sessions.Contains(s)) StartStream(s, p);
        });
    }

    public void RemoveSession(ClientSession s, string reason)
    {
        bool removed;
        lock (_lock)
        {
            StopStreamLocked(s);
            removed = _sessions.Remove(s);
        }
        if (removed)
        {
            if (s.Ready) LogMsg($"Отключено: {s.DeviceName} ({reason})");
            NotifyChanged();
        }
    }

    string? MicDeviceId() => Settings.MicOutputDeviceId ?? Devices.FindVbCable()?.Id;

    void UpdateLoopbackLocked()
    {
        bool need = _speakers.Length > 0;
        if (need && _loop == null) StartLoopLocked();
        else if (!need && _loop != null) StopLoopLocked();
    }

    void StartLoopLocked()
    {
        SwitchDefaultLocked();
        _loop = new LoopbackSource(Settings.LoopbackDeviceId, _watcher);
        _loop.Log += LogMsg;
        _loop.Audio += OnLoopbackAudio;
        _loop.Start();
        if (Settings.MutePcWhileStreaming && _switchedTo == null) _muter.Mute(_loop.ActiveDeviceId);
    }

    void StopLoopLocked()
    {
        var l = _loop;
        _loop = null;
        if (l != null)
        {
            l.Audio -= OnLoopbackAudio;
            l.Dispose();
        }
        _muter.Restore();
        RestoreDefaultLocked();
    }

    // ── Автопереключение устройства вывода Windows на время трансляции ──
    string? _switchedTo;

    void SwitchDefaultLocked()
    {
        string? target = Settings.LoopbackDeviceId;
        if (!Settings.SwitchDefaultWhileStreaming || target == null || !DefaultDevice.IsActive(target)) return;
        string? prev = DefaultDevice.GetDefaultRenderId();
        if (prev == null || prev == target) return;
        if (target == MicDeviceId())
            LogMsg("Внимание: устройство динамика совпадает с выводом микрофона — звук микрофона вернётся на телефон");
        if (!DefaultDevice.SetDefaultRender(target)) { LogMsg("Не удалось сменить устройство вывода Windows"); return; }
        _switchedTo = target;
        Settings.RestoreDefaultDeviceId = prev;
        Settings.Save();
        LogMsg($"Устройство вывода Windows на время трансляции: {DeviceName(target)} (было {DeviceName(prev)})");
    }

    void RestoreDefaultLocked()
    {
        string? prev = Settings.RestoreDefaultDeviceId;
        string? switched = _switchedTo;
        _switchedTo = null;
        if (prev == null) return;
        Settings.RestoreDefaultDeviceId = null;
        Settings.Save();
        // если пользователь за это время сам выбрал другое устройство — не трогаем
        string? cur = DefaultDevice.GetDefaultRenderId();
        if (switched != null && cur != switched) return;
        if (DefaultDevice.IsActive(prev) && DefaultDevice.SetDefaultRender(prev))
            LogMsg($"Устройство вывода Windows возвращено: {DeviceName(prev)}");
    }

    static string DeviceName(string id) => Devices.RenderDevices().FirstOrDefault(d => d.Id == id)?.Name ?? id;

    void OnLoopbackAudio(float[] stereo, int frames)
    {
        foreach (var s in _speakers) s.Sender?.Push(stereo, frames);
    }

    void OnDeviceGone(string id)
    {
        // устройство вывода микрофона пропало — пересоздаём вывод (уйдёт на устройство по умолчанию)
        foreach (var s in Sessions)
            if (s.Params is { IsSpeaker: false }) RestartMic(s);
    }

    /// <summary>Применить изменённые настройки к работающим потокам.</summary>
    public void ApplyAudioSettings(bool loopbackChanged, bool micDeviceChanged)
    {
        lock (_lock)
        {
            if (loopbackChanged && _loop != null)
            {
                StopLoopLocked();
                UpdateLoopbackLocked();
            }
            else if (_loop != null)
            {
                if (Settings.MutePcWhileStreaming && _switchedTo == null) _muter.Mute(_loop.ActiveDeviceId);
                else _muter.Restore();
            }
            foreach (var s in _sessions)
            {
                if (s.Receiver != null) { s.Receiver.TargetMs = Settings.MicBufferMs; s.Receiver.GainDb = Settings.MicGainDb; }
            }
        }
        if (micDeviceChanged)
            foreach (var s in Sessions)
                if (s.Params is { IsSpeaker: false } p) StartStream(s, p);
    }

    public void Dispose()
    {
        Stop();
        lock (_lock) { _speakers = Array.Empty<ClientSession>(); UpdateLoopbackLocked(); }
        _muter.Restore();
        _watcher.Dispose();
    }
}
