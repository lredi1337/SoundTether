using System.Buffers.Binary;
using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json.Nodes;
using SoundTether.Server;
using SoundTether.Server.Audio;
using SoundTether.Server.Net;
using SoundTether.Server.Protocol;

// Самопроверка сервера без UI: dotnet run --project SoundTether.SelfTest
// Поднимает AudioServer на тестовых портах и проверяет обнаружение, рукопожатие,
// режим «динамик» (UDP и TCP, Opus и PCM) и режим «микрофон», плюс джиттер-буфер.

// Режим «serve <port> <seconds>»: настоящий сервер без UI, печатает статистику сессий раз в секунду.
if (args.Length >= 1 && args[0] == "serve")
{
    int sp = args.Length > 1 ? int.Parse(args[1]) : 59110;
    int secs = args.Length > 2 ? int.Parse(args[2]) : 60;
    using var srv = new AudioServer(new AppSettings { Port = sp, DiscoveryPort = sp + 1, ServerName = Environment.MachineName, NoSave = true });
    srv.Log += s => Console.WriteLine(s);
    // 4-й аргумент: как отвечать на запрос разрешения — allow (по умолчанию, с запоминанием), once, deny, none (не отвечать)
    string approve = args.Length > 3 ? args[3] : "allow";
    srv.ApprovalRequested += r =>
    {
        Console.WriteLine($"APPROVAL? {r.DeviceName} {r.Address} id={r.ClientId}");
        if (approve != "none") _ = Task.Delay(300).ContinueWith(_ => r.Resolve(approve != "deny", approve == "allow"));
    };
    srv.Start();
    var last = new Dictionary<uint, long>();
    for (int t = 0; t < secs; t++)
    {
        await Task.Delay(1000);
        foreach (var s in srv.Sessions)
        {
            var p = s.Params;
            long bytes = p == null ? 0 : p.IsSpeaker ? (s.Sender?.BytesSent ?? 0) : s.BytesIn;
            long kb = (bytes - last.GetValueOrDefault(s.Id)) * 8 / 1000;
            last[s.Id] = bytes;
            string extra = p == null ? "idle" : p.IsSpeaker
                ? $"speaker {Proto.CodecName(p.Codec)} {p.Transport} {kb} kbit/s, phone buffer {s.RemoteBufferMs} ms, lost {s.RemoteLost}, loop {srv.LoopbackLevelDb:0} dB"
                : $"mic {Proto.CodecName(p.Codec)} {p.Transport} {kb} kbit/s, buffer {s.Receiver?.BufferedMs:0} ms, lost {s.Receiver?.Jitter.Lost}, level {s.Receiver?.LevelDb:0} dB (phone {s.RemoteLevelDb:0}), ratio {s.Receiver?.Ratio:0.0000}, out {s.Sink?.DeviceName}";
            Console.WriteLine($"t={t + 1,3}s {s.DeviceName} {s.Remote.Address} rtt {s.RttMs:0} ms | {extra}");
        }
    }
    srv.Stop();
    return 0;
}

// Режим «ui»: создать главное окно в консоли (видны исключения и аварийные трассы), снять его в PNG.
if (args.Length >= 1 && args[0] == "ui")
{
    int code = 0;
    var th = new Thread(() =>
    {
        try
        {
            var app = new System.Windows.Application { ShutdownMode = System.Windows.ShutdownMode.OnExplicitShutdown };
            app.Resources.MergedDictionaries.Add(new System.Windows.ResourceDictionary
            {
                Source = new Uri("pack://application:,,,/SoundTether;component/UI/Theme.xaml"),
            });
            Console.WriteLine("theme ok");
            var w = new SoundTether.Server.UI.MainWindow(new AppSettings { Port = 59190, DiscoveryPort = 59191, NoSave = true, AutoStartServer = false, FirewallPrompted = true }, false);
            Console.WriteLine("window ok");
            if (args.Length >= 2)
            {
                w.WindowStartupLocation = System.Windows.WindowStartupLocation.Manual;
                w.Left = -4000; w.Top = 0; w.ShowActivated = false;
                w.Show();
                void Shot(string nav, string file)
                {
                    ((System.Windows.Controls.RadioButton)w.FindName(nav)).IsChecked = true;
                    w.UpdateLayout();
                    w.Dispatcher.Invoke(() => { }, System.Windows.Threading.DispatcherPriority.ApplicationIdle);
                    var root = (System.Windows.FrameworkElement)w.Content;
                    var dpi = System.Windows.Media.VisualTreeHelper.GetDpi(root);
                    var bmp = new System.Windows.Media.Imaging.RenderTargetBitmap((int)(root.ActualWidth * dpi.DpiScaleX), (int)(root.ActualHeight * dpi.DpiScaleY), dpi.PixelsPerInchX, dpi.PixelsPerInchY, System.Windows.Media.PixelFormats.Pbgra32);
                    // фон окна: без него у снимка вне экрана прозрачная (белая) область содержимого
                    var bg = new System.Windows.Media.DrawingVisual();
                    using (var dc = bg.RenderOpen())
                        dc.DrawRectangle(w.Background ?? System.Windows.Media.Brushes.Black, null, new System.Windows.Rect(0, 0, root.ActualWidth, root.ActualHeight));
                    bmp.Render(bg);
                    bmp.Render(root);
                    var enc = new System.Windows.Media.Imaging.PngBitmapEncoder();
                    enc.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(bmp));
                    using var fs = System.IO.File.Create(System.IO.Path.Combine(args[1], file));
                    enc.Save(fs);
                }
                Shot("NavSettings", "ui-settings.png");
                Shot("NavLog", "ui-log.png");
                Shot("NavHome", "ui-home.png");
                w.Close();
                // окно запроса разрешения
                var req = new SoundTether.Server.Net.ApprovalRequest(null!, "test-id", "samsung SM-S911B", System.Net.IPAddress.Parse("192.168.1.42"));
                var aw = new SoundTether.Server.UI.ApprovalWindow(req) { WindowStartupLocation = System.Windows.WindowStartupLocation.Manual, Left = -4000, Top = 0, ShowActivated = false, Topmost = false };
                aw.Show();
                aw.UpdateLayout();
                {
                    var root = (System.Windows.FrameworkElement)System.Windows.Media.VisualTreeHelper.GetChild(aw, 0);
                    var dpi = System.Windows.Media.VisualTreeHelper.GetDpi(root);
                    var bmp = new System.Windows.Media.Imaging.RenderTargetBitmap((int)(root.ActualWidth * dpi.DpiScaleX), (int)(root.ActualHeight * dpi.DpiScaleY), dpi.PixelsPerInchX, dpi.PixelsPerInchY, System.Windows.Media.PixelFormats.Pbgra32);
                    var bg = new System.Windows.Media.DrawingVisual();
                    using (var dc = bg.RenderOpen())
                        dc.DrawRectangle(aw.Background, null, new System.Windows.Rect(0, 0, root.ActualWidth, root.ActualHeight));
                    bmp.Render(bg);
                    bmp.Render(root);
                    var enc = new System.Windows.Media.Imaging.PngBitmapEncoder();
                    enc.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(bmp));
                    using var fs = System.IO.File.Create(System.IO.Path.Combine(args[1], "ui-approval.png"));
                    enc.Save(fs);
                }
                Console.WriteLine("shots ok");
            }
        }
        catch (Exception ex) { Console.WriteLine(ex); code = 1; }
    });
    th.SetApartmentState(ApartmentState.STA);
    th.Start();
    th.Join();
    return code;
}

// Режим «loopmute»: доходит ли звук до WASAPI Loopback, когда устройство вывода выключено (Mute).
if (args.Length >= 1 && args[0] == "loopmute")
{
    using var w = new DeviceWatcher();
    using var en = new NAudio.CoreAudioApi.MMDeviceEnumerator();
    using var dev = en.GetDefaultAudioEndpoint(NAudio.CoreAudioApi.DataFlow.Render, NAudio.CoreAudioApi.Role.Multimedia);
    var vol = dev.AudioEndpointVolume;
    Console.WriteLine($"device: {dev.FriendlyName}, volume {vol.MasterVolumeLevelScalar:0.00}, hw support {vol.HardwareSupport}");
    bool wasMuted = vol.Mute;
    using var src = new LoopbackSource(null, w);
    float peak = 0;
    src.Audio += (buf, n) => { for (int i = 0; i < n * 2; i++) peak = Math.Max(peak, Math.Abs(buf[i])); };
    src.Start();
    await Task.Delay(1500);
    foreach (var mute in new[] { false, true, false })
    {
        vol.Mute = mute;
        await Task.Delay(300);
        peak = 0;
        await Task.Delay(1500);
        Console.WriteLine($"mute={mute}: peak {peak:0.0000} ({(peak > 0 ? 20 * Math.Log10(peak) : -999):0} dB)");
    }
    vol.Mute = wasMuted;
    return 0;
}

// Режим «defaultmic <часть имени>»: сделать устройство записи микрофоном Windows по умолчанию (все роли).
if (args.Length >= 2 && args[0] == "defaultmic")
{
    using var en = new NAudio.CoreAudioApi.MMDeviceEnumerator();
    var dev = en.EnumerateAudioEndPoints(NAudio.CoreAudioApi.DataFlow.Capture, NAudio.CoreAudioApi.DeviceState.Active)
        .FirstOrDefault(d => d.FriendlyName.Contains(args[1], StringComparison.OrdinalIgnoreCase));
    if (dev == null) { Console.WriteLine("нет устройства записи: " + args[1]); return 1; }
    bool ok = SoundTether.Server.Sys.DefaultDevice.SetDefaultAllRoles(dev.ID);
    foreach (var role in new[] { NAudio.CoreAudioApi.Role.Console, NAudio.CoreAudioApi.Role.Multimedia, NAudio.CoreAudioApi.Role.Communications })
        Console.WriteLine($"{role}: {en.GetDefaultAudioEndpoint(NAudio.CoreAudioApi.DataFlow.Capture, role).FriendlyName}");
    return ok ? 0 : 1;
}

// Режим «cable»: «телефон» шлёт тон 440 Гц в режиме микрофона → сервер выводит его (Авто = VB-Cable)
// → проверяем, что тон слышен на записывающем устройстве CABLE Output.
if (args.Length >= 1 && args[0] == "cable")
{
    const int cport = 59186;
    using var en = new NAudio.CoreAudioApi.MMDeviceEnumerator();
    var cableOut = en.EnumerateAudioEndPoints(NAudio.CoreAudioApi.DataFlow.Capture, NAudio.CoreAudioApi.DeviceState.Active)
        .FirstOrDefault(d => d.FriendlyName.Contains("CABLE Output", StringComparison.OrdinalIgnoreCase));
    if (cableOut == null) { Console.WriteLine("FAIL: нет устройства записи CABLE Output"); return 1; }
    Console.WriteLine($"запись с: {cableOut.FriendlyName}");

    // анализ захваченного звука: пиковый уровень и частота по переходам через ноль
    object gate = new();
    double sumSq = 0; long count = 0, crossings = 0; float prev = 0;
    using var cap = new NAudio.CoreAudioApi.WasapiCapture(cableOut, true, 20);
    var fmt = cap.WaveFormat;
    cap.DataAvailable += (_, e) =>
    {
        int bps = fmt.BitsPerSample / 8, frame = bps * fmt.Channels;
        lock (gate)
            for (int i = 0; i + frame <= e.BytesRecorded; i += frame)
            {
                float v = fmt.Encoding == NAudio.Wave.WaveFormatEncoding.IeeeFloat || fmt.BitsPerSample == 32 && fmt.Encoding == NAudio.Wave.WaveFormatEncoding.Extensible
                    ? BitConverter.ToSingle(e.Buffer, i)
                    : BitConverter.ToInt16(e.Buffer, i) / 32768f;
                sumSq += v * v; count++;
                if (prev < 0 && v >= 0) crossings++;
                prev = v;
            }
    };
    (double db, double hz) Measure() { lock (gate) { var r = (count > 0 ? 10 * Math.Log10(sumSq / count + 1e-12) : -120, count > 0 ? crossings * (double)fmt.SampleRate / count : 0); sumSq = 0; count = 0; crossings = 0; return r; } }
    cap.StartRecording();

    var cs = new AppSettings { Port = cport, DiscoveryPort = cport + 1, ServerName = "CableTest", NoSave = true };
    using var srv = new AudioServer(cs);
    srv.Start();
    await Task.Delay(700);
    var quiet = Measure();
    Console.WriteLine($"до теста (тишина): {quiet.db:0} dBFS");

    using var c = await Client.Connect(cport);
    var started = await c.Start("mic", "opus", "udp", channels: 1);
    if (started == null) { Console.WriteLine("FAIL: сервер не начал режим микрофона"); return 1; }
    var enc = CodecFactory.CreateEncoder(Proto.CodecOpus, 1, 64000, false);
    var pcm = new float[480];
    var pkt = new byte[1500];
    double ph = 0;
    using var udp = new UdpClient(new IPEndPoint(IPAddress.Loopback, 0));
    var sw = System.Diagnostics.Stopwatch.StartNew();
    for (uint i = 0; i < 300; i++) // 3 с
    {
        for (int k = 0; k < 480; k++) { pcm[k] = 0.3f * MathF.Sin((float)ph); ph += 2 * Math.PI * 440 / 48000; }
        int len = enc.Encode(pcm, 480, pkt.AsSpan(Proto.HeaderSize));
        Proto.WriteHeader(pkt, Proto.TypeAudio, Proto.CodecOpus, 1, c.Session, i, i * 480);
        udp.Send(pkt, Proto.HeaderSize + len, new IPEndPoint(IPAddress.Loopback, cport));
        if (i == 100) Measure(); // первую секунду пропускаем: буфер наполняется
        while (sw.ElapsedMilliseconds < (i + 1) * 10) await Task.Delay(1);
    }
    var tone = Measure();
    var sess = srv.Sessions.FirstOrDefault(x => x.Id == c.Session);
    Console.WriteLine($"сервер выводит на: {sess?.Sink?.DeviceName}");
    Console.WriteLine($"с тоном: {tone.db:0} dBFS, частота ≈ {tone.hz:0} Гц");
    cap.StopRecording();
    bool ok = tone.db > -30 && Math.Abs(tone.hz - 440) < 25 && (sess?.Sink?.DeviceName ?? "").Contains("CABLE", StringComparison.OrdinalIgnoreCase);
    Console.WriteLine(ok ? "OK: звук «телефона» доходит до CABLE Output" : "FAIL: звук не дошёл до CABLE Output");
    return ok ? 0 : 1;
}

int failed = 0;
void Check(bool ok, string what) { Console.WriteLine((ok ? "  OK   " : "  FAIL ") + what); if (!ok) failed++; }

const int Port = 59180;
var settings = new AppSettings { Port = Port, DiscoveryPort = Port + 1, ServerName = "SelfTest", NoSave = true };
// микрофон выводим на устройство по умолчанию, но шлём тишину — ничего не будет слышно
using var server = new AudioServer(settings);
server.Log += s => Console.WriteLine("    srv " + s);
server.Start();

// ── 1. Джиттер-буфер и ресемплер (оффлайн) ──
Console.WriteLine("[jitter/drift]");
{
    var enc = CodecFactory.CreateEncoder(Proto.CodecOpus, 2, 128000, true);
    var rx = new AudioReceiver(Proto.CodecOpus, 2, 480, 40);
    var pcm = new float[480 * 2];
    var pkt = new byte[1500];
    var outBuf = new float[441 * 2];
    double phase = 0;
    uint seq = 0;
    // отправитель чуть быстрее (48 000 * 1.002), приёмник 44.1 кГц: буфер должен держаться у цели
    double sent = 0, played = 0;
    var fills = new List<double>();
    for (int step = 0; step < 6000; step++) // 60 с по 10 мс
    {
        played += 0.010;
        while (sent < played * 1.002)
        {
            for (int i = 0; i < 480; i++) { float v = 0.3f * MathF.Sin((float)phase); phase += 2 * Math.PI * 440 / 48000; pcm[2 * i] = pcm[2 * i + 1] = v; }
            int len = enc.Encode(pcm, 480, pkt);
            if (seq % 50 != 7) rx.Put(seq, pkt.AsSpan(0, len)); // 2% потерь
            seq++;
            sent += 0.010;
        }
        rx.Read(outBuf, 441, 44100, 2);
        if (step > 2000) fills.Add(rx.BufferedMs);
    }
    double avg = fills.Average();
    Console.WriteLine($"    средний буфер {avg:0.0} мс (цель 40), ratio {rx.Ratio:0.0000}, потерь {rx.Jitter.Lost}, опустошений {rx.Underruns}");
    Check(Math.Abs(avg - 40) < 12, "буфер держится у цели при дрейфе 0.2%");
    Check(rx.Jitter.Lost > 0 && rx.Underruns <= 1, "потери маскируются без опустошения буфера");
    Check(rx.LevelDb > -15 && rx.LevelDb < -5, $"уровень после декодирования ≈ -10 дБ ({rx.LevelDb:0.0})");
}

// ── 2. Обнаружение ──
Console.WriteLine("[discovery]");
using (var u = new UdpClient())
{
    u.EnableBroadcast = true;
    var req = Encoding.ASCII.GetBytes(Proto.DiscoverRequest);
    u.Send(req, req.Length, new IPEndPoint(IPAddress.Loopback, Port + 1));
    u.Client.ReceiveTimeout = 2000;
    IPEndPoint? from = null;
    try
    {
        var resp = JsonNode.Parse(Encoding.UTF8.GetString(u.Receive(ref from)))!.AsObject();
        Check((string?)resp["name"] == "SelfTest" && (int?)resp["port"] == Port, "ответ на SOUNDTETHER_DISCOVER: " + resp.ToJsonString());
    }
    catch (Exception ex) { Check(false, "ответ на обнаружение: " + ex.Message); }
}

// ── 3. Динамик: разные кодеки/транспорты ──
foreach (var (codec, transport) in new[] { ("opus", "udp"), ("pcm", "udp"), ("opus", "tcp") })
    await SpeakerTest(codec, transport);

// ── 4. Микрофон ──
await MicTest();

// ── 5. Многократные старт/стоп: нет утечки потоков ──
Console.WriteLine("[start/stop x20]");
{
    int threads0 = Process.GetCurrentProcess().Threads.Count;
    for (int i = 0; i < 20; i++)
    {
        using var c = await Client.Connect(Port);
        await c.Start("speaker", "opus", "udp");
        await Task.Delay(50);
        c.Send(new JsonObject { ["t"] = "stop" });
        await Task.Delay(20);
    }
    await Task.Delay(1500);
    int threads1 = Process.GetCurrentProcess().Threads.Count;
    Console.WriteLine($"    потоков: было {threads0}, стало {threads1}, сессий на сервере {server.Sessions.Length}");
    Check(server.Sessions.Length == 0, "все сессии закрыты");
    Check(threads1 - threads0 < 10, "число потоков не растёт");
}

// ── 5б. Автопереключение устройства вывода Windows ──
await SwitchDefaultTest();

// ── 6. Неверная версия протокола ──
Console.WriteLine("[protocol version]");
{
    using var c = new Client();
    await c.Tcp.ConnectAsync(IPAddress.Loopback, Port);
    c.Begin();
    c.Send(new JsonObject { ["t"] = "hello", ["proto"] = 99 });
    var m = await c.WaitJson("error", 2000);
    Check(m != null && (string?)m["code"] == "proto", "сервер отвечает error/proto");
}

server.Stop();
Console.WriteLine(failed == 0 ? "\nВСЕ ПРОВЕРКИ ПРОЙДЕНЫ" : $"\nПРОВАЛЕНО: {failed}");
return failed == 0 ? 0 : 1;

async Task SpeakerTest(string codec, string transport)
{
    Console.WriteLine($"[speaker {codec}/{transport}]");
    using var c = await Client.Connect(Port);
    Check(c.Session != 0, $"welcome, session={c.Session}");
    var started = await c.Start("speaker", codec, transport);
    Check(started != null && (string?)started["codec"] == codec, "started: " + started?.ToJsonString());

    using var udp = new UdpClient(new IPEndPoint(IPAddress.Loopback, 0));
    var hello = new byte[Proto.HeaderSize];
    Proto.WriteHeader(hello, Proto.TypeUdpHello, 1, 2, c.Session, 0, 0);
    if (transport == "udp") udp.Send(hello, hello.Length, new IPEndPoint(IPAddress.Loopback, Port));

    var dec = CodecFactory.CreateDecoder(Proto.CodecId(codec), 2);
    var pcm = new float[5760 * 2];
    int packets = 0, samples = 0, bytes = 0;
    uint lastSeq = 0; bool seqOk = true;
    var sw = Stopwatch.StartNew();
    while (sw.ElapsedMilliseconds < 1500)
    {
        byte[]? data = null;
        if (transport == "udp")
        {
            var t = udp.ReceiveAsync();
            if (await Task.WhenAny(t, Task.Delay(500)) == t) data = t.Result.Buffer;
        }
        else data = await c.NextAudio(500);
        if (data == null) continue;
        if (!Proto.TryParseHeader(data, out var h) || h.Type != Proto.TypeAudio) continue;
        if (packets > 0 && h.Seq != lastSeq + 1) seqOk = false;
        lastSeq = h.Seq;
        packets++;
        bytes += data.Length;
        samples += dec.Decode(data.AsSpan(Proto.HeaderSize), pcm);
    }
    double sec = sw.Elapsed.TotalSeconds;
    Console.WriteLine($"    пакетов {packets}, {samples / sec:0} сэмпл/с, {bytes * 8 / sec / 1000:0} кбит/с");
    Check(packets > 100, "пакеты идут");
    Check(seqOk, "seq идут подряд");
    Check(Math.Abs(samples / sec - 48000) < 6000, "≈48 000 сэмплов/с");
    c.Send(new JsonObject { ["t"] = "stop" });
    var stopped = await c.WaitJson("stopped", 2000);
    Check(stopped != null, "stopped");
}

async Task SwitchDefaultTest()
{
    Console.WriteLine("[switch default output]");
    string? orig = SoundTether.Server.Sys.DefaultDevice.GetDefaultRenderId();
    var target = Devices.RenderDevices().FirstOrDefault(d => d.Id != orig);
    if (orig == null || target == null) { Console.WriteLine("    пропущено: нужно минимум два активных устройства вывода"); return; }
    Console.WriteLine($"    сейчас: {Devices.RenderDevices().First(d => d.Id == orig).Name}; цель: {target.Name}");
    var st = new AppSettings { Port = Port + 10, DiscoveryPort = Port + 11, NoSave = true, LoopbackDeviceId = target.Id, SwitchDefaultWhileStreaming = true };
    using (var srv = new AudioServer(st))
    {
        srv.Start();
        using (var c = await Client.Connect(Port + 10))
        {
            await c.Start("speaker", "opus", "udp");
            await Task.Delay(500);
            Check(SoundTether.Server.Sys.DefaultDevice.GetDefaultRenderId() == target.Id, "во время трансляции устройство по умолчанию = выбранное");
            Check(st.RestoreDefaultDeviceId == orig, "запомнено, что вернуть");
            c.Send(new JsonObject { ["t"] = "stop" });
            await c.WaitJson("stopped", 2000);
            await Task.Delay(300);
        }
        Check(SoundTether.Server.Sys.DefaultDevice.GetDefaultRenderId() == orig, "после остановки прежнее устройство вернулось");
        srv.Stop();
    }
    // восстановление после сбоя: в настройках осталась пометка, устройство не вернули
    SoundTether.Server.Sys.DefaultDevice.SetDefaultRender(target.Id);
    var st2 = new AppSettings { Port = Port + 10, DiscoveryPort = Port + 11, NoSave = true, RestoreDefaultDeviceId = orig };
    using (new AudioServer(st2)) { }
    Check(SoundTether.Server.Sys.DefaultDevice.GetDefaultRenderId() == orig, "после сбоя прежнее устройство возвращается при следующем запуске");
    if (SoundTether.Server.Sys.DefaultDevice.GetDefaultRenderId() != orig) SoundTether.Server.Sys.DefaultDevice.SetDefaultRender(orig);
}

async Task MicTest()
{
    Console.WriteLine("[mic opus/udp]");
    using var c = await Client.Connect(Port);
    var started = await c.Start("mic", "opus", "udp", channels: 1);
    Check(started != null, "started mic: " + started?.ToJsonString());
    if (started == null) return;
    var enc = CodecFactory.CreateEncoder(Proto.CodecOpus, 1, 64000, false);
    var silence = new float[480];
    var buf = new byte[1500];
    using var udp = new UdpClient(new IPEndPoint(IPAddress.Loopback, 0));
    for (uint i = 0; i < 150; i++)
    {
        int len = enc.Encode(silence, 480, buf.AsSpan(Proto.HeaderSize));
        Proto.WriteHeader(buf, Proto.TypeAudio, Proto.CodecOpus, 1, c.Session, i, i * 480);
        udp.Send(buf, Proto.HeaderSize + len, new IPEndPoint(IPAddress.Loopback, Port));
        await Task.Delay(10);
    }
    var s = server.Sessions.FirstOrDefault(x => x.Id == c.Session);
    long rx = s?.Receiver?.Jitter.Received ?? 0;
    Console.WriteLine($"    сервер принял {rx} пакетов, буфер {s?.Receiver?.BufferedMs:0} мс, вывод: {s?.Sink?.DeviceName}");
    Check(rx >= 140, "сервер принимает звук микрофона");
    Check(s?.Sink != null, "устройство вывода открыто");
}

sealed class Client : IDisposable
{
    public TcpClient Tcp { get; } = new() { NoDelay = true };
    public uint Session;
    readonly System.Threading.Channels.Channel<JsonObject> _json = System.Threading.Channels.Channel.CreateUnbounded<JsonObject>();
    readonly System.Threading.Channels.Channel<byte[]> _audio = System.Threading.Channels.Channel.CreateUnbounded<byte[]>();

    public static async Task<Client> Connect(int port)
    {
        var c = new Client();
        await c.Tcp.ConnectAsync(IPAddress.Loopback, port);
        c.Begin();
        c.Send(new JsonObject { ["t"] = "hello", ["proto"] = Proto.Version, ["device"] = "SelfTest", ["id"] = "test" });
        var w = await c.WaitJson("welcome", 2000) ?? throw new Exception("no welcome");
        c.Session = (uint)w["session"]!;
        return c;
    }

    public void Begin() => _ = Task.Run(async () =>
    {
        var s = Tcp.GetStream();
        var hdr = new byte[3];
        try
        {
            while (true)
            {
                await s.ReadExactlyAsync(hdr);
                int len = BinaryPrimitives.ReadUInt16BigEndian(hdr.AsSpan(1));
                var data = new byte[len];
                await s.ReadExactlyAsync(data);
                if (hdr[0] == Proto.FrameJson)
                {
                    var o = JsonNode.Parse(data)!.AsObject();
                    if ((string?)o["t"] == "ping") Send(new JsonObject { ["t"] = "pong", ["ts"] = o["ts"]?.DeepClone() });
                    else _json.Writer.TryWrite(o);
                }
                else _audio.Writer.TryWrite(data);
            }
        }
        catch { }
    });

    public void Send(JsonObject o)
    {
        try { Tcp.GetStream().Write(Proto.MakeJsonFrame(o)); } catch { }
    }

    public async Task<JsonObject?> WaitJson(string type, int ms)
    {
        using var cts = new CancellationTokenSource(ms);
        try
        {
            while (true)
            {
                var o = await _json.Reader.ReadAsync(cts.Token);
                if ((string?)o["t"] == type) return o;
            }
        }
        catch { return null; }
    }

    public async Task<byte[]?> NextAudio(int ms)
    {
        using var cts = new CancellationTokenSource(ms);
        try { return await _audio.Reader.ReadAsync(cts.Token); } catch { return null; }
    }

    public Task<JsonObject?> Start(string mode, string codec, string transport, int channels = 2)
    {
        Send(new JsonObject { ["t"] = "start", ["mode"] = mode, ["codec"] = codec, ["bitrate"] = 128000, ["frameMs"] = 10, ["channels"] = channels, ["transport"] = transport });
        return WaitJson("started", 3000);
    }

    public void Dispose()
    {
        Send(new JsonObject { ["t"] = "bye" });
        Tcp.Dispose();
    }
}
