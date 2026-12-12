using System.Buffers.Binary;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json.Nodes;
using System.Threading.Channels;
using SoundTether.Server.Audio;
using SoundTether.Server.Protocol;

namespace SoundTether.Server.Net;

/// <summary>Одно подключённое устройство: управляющее TCP-соединение и его поток звука.</summary>
public sealed class ClientSession
{
    readonly AudioServer _server;
    readonly TcpClient _tcp;
    readonly NetworkStream _ns;
    readonly CancellationTokenSource _cts = new();
    readonly Channel<byte[]> _out = Channel.CreateBounded<byte[]>(new BoundedChannelOptions(256)
    {
        FullMode = BoundedChannelFullMode.DropOldest, SingleReader = true,
    });
    int _closed;
    Task? _writeTask;
    long _lastRx = Environment.TickCount64;

    public uint Id { get; }
    public IPEndPoint Remote { get; }
    public string DeviceName { get; private set; } = "?";
    public string ClientId { get; private set; } = "";
    public bool Ready { get; private set; }
    public DateTime ConnectedAt { get; } = DateTime.Now;

    // Поток звука (управляется AudioServer под его блокировкой)
    public StreamParams? Params { get; internal set; }
    public AudioSender? Sender { get; internal set; }
    public AudioReceiver? Receiver { get; internal set; }
    public MicSink? Sink { get; internal set; }
    public volatile IPEndPoint? UdpEndpoint;

    public double RttMs { get; private set; } = -1;
    public int RemoteBufferMs { get; private set; } = -1;
    public long RemoteLost { get; private set; }
    public float RemoteLevelDb { get; private set; } = -100f;

    // Скорость передачи для статуса
    long _bytesIn;
    public long BytesIn => Interlocked.Read(ref _bytesIn);
    public void CountIn(int n) => Interlocked.Add(ref _bytesIn, n);

    public ClientSession(AudioServer server, TcpClient tcp, uint id)
    {
        _server = server;
        _tcp = tcp;
        _tcp.NoDelay = true;
        _ns = tcp.GetStream();
        Id = id;
        Remote = (IPEndPoint)tcp.Client.RemoteEndPoint!;
    }

    public void Run()
    {
        _ = Task.Run(ReadLoop);
        _writeTask = Task.Run(WriteLoop);
        _ = Task.Run(KeepAliveLoop);
    }

    async Task ReadLoop()
    {
        var hdr = new byte[3];
        var buf = new byte[65536];
        try
        {
            var ct = _cts.Token;
            while (!ct.IsCancellationRequested)
            {
                await _ns.ReadExactlyAsync(hdr, ct);
                int len = BinaryPrimitives.ReadUInt16BigEndian(hdr.AsSpan(1));
                await _ns.ReadExactlyAsync(buf.AsMemory(0, len), ct);
                _lastRx = Environment.TickCount64;
                if (hdr[0] == Proto.FrameJson) HandleJson(Encoding.UTF8.GetString(buf, 0, len));
                else if (hdr[0] == Proto.FrameAudio)
                    _server.HandleAudio(this, buf.AsSpan(0, len), null);
            }
        }
        catch (Exception ex) when (ex is not OutOfMemoryException) { }
        Close("disconnected");
    }

    async Task WriteLoop()
    {
        try
        {
            var ct = _cts.Token;
            while (await _out.Reader.WaitToReadAsync(ct))
                while (_out.Reader.TryRead(out var f))
                    await _ns.WriteAsync(f, ct);
        }
        catch { }
        Close("closed");
    }

    async Task KeepAliveLoop()
    {
        try
        {
            var ct = _cts.Token;
            while (!ct.IsCancellationRequested)
            {
                await Task.Delay(1000, ct);
                if (Environment.TickCount64 - _lastRx > 5000) { Close("timeout"); return; }
                SendJson(new JsonObject { ["t"] = "ping", ["ts"] = Environment.TickCount64 });
            }
        }
        catch { }
    }

    void HandleJson(string text)
    {
        JsonObject? o;
        try { o = JsonNode.Parse(text) as JsonObject; } catch { return; }
        if (o == null) return;
        string? t = (string?)o["t"];

        if (!Ready && t != "hello") return;
        switch (t)
        {
            case "hello":
                int proto = (int?)o["proto"] ?? 0;
                if (proto != Proto.Version)
                {
                    SendJson(new JsonObject { ["t"] = "error", ["code"] = "proto", ["msg"] = $"Unsupported protocol version {proto}, server speaks {Proto.Version}" });
                    _ = Task.Delay(300).ContinueWith(_ => Close("protocol mismatch"));
                    return;
                }
                DeviceName = Trim((string?)o["device"], 64) ?? Remote.Address.ToString();
                ClientId = Trim((string?)o["id"], 64) ?? "";
                Ready = true;
                SendJson(new JsonObject
                {
                    ["t"] = "welcome", ["proto"] = Proto.Version, ["name"] = _server.Settings.EffectiveName,
                    ["session"] = Id, ["udpPort"] = _server.Settings.Port,
                });
                _server.NotifyChanged();
                _server.LogMsg($"Подключено: {DeviceName} ({Remote.Address})");
                break;

            case "start":
                var p = StreamParams.FromJson(o);
                string? err = _server.StartStream(this, p);
                if (err == null) SendJson(p.ToJson("started"));
                else SendJson(new JsonObject { ["t"] = "error", ["code"] = "start", ["msg"] = err });
                break;

            case "stop":
                _server.StopStream(this);
                SendJson(new JsonObject { ["t"] = "stopped", ["reason"] = "user" });
                break;

            case "ping":
                SendJson(new JsonObject { ["t"] = "pong", ["ts"] = o["ts"]?.DeepClone() });
                break;

            case "pong":
                try { RttMs = Environment.TickCount64 - (long)o["ts"]!; } catch { }
                break;

            case "stats":
                RemoteBufferMs = (int?)o["bufferMs"] ?? -1;
                RemoteLost = (long?)o["lost"] ?? 0;
                break;

            case "level":
                RemoteLevelDb = (float?)o["db"] ?? -100f;
                break;

            case "bye":
                Close("bye");
                break;
        }
    }

    static string? Trim(string? s, int max) => string.IsNullOrWhiteSpace(s) ? null : (s.Length > max ? s[..max] : s);

    public void SendJson(JsonObject o)
    {
        if (_closed == 0) _out.Writer.TryWrite(Proto.MakeJsonFrame(o));
    }

    /// <summary>Отправка аудиопакета по выбранному транспорту.</summary>
    public void SendAudio(ReadOnlySpan<byte> packet)
    {
        if (_closed != 0) return;
        if (Params?.IsTcp == true) _out.Writer.TryWrite(Proto.MakeFrame(Proto.FrameAudio, packet));
        else
        {
            var ep = UdpEndpoint;
            if (ep != null) _server.SendUdp(packet, ep);
        }
    }

    public void Close(string reason)
    {
        if (Interlocked.Exchange(ref _closed, 1) != 0) return;
        try { _cts.Cancel(); } catch { }
        _out.Writer.TryComplete();
        try { _tcp.Close(); } catch { }
        _server.RemoveSession(this, reason);
    }

    /// <summary>Вежливое закрытие со стороны сервера (Стоп сервера / выход).</summary>
    public void Shutdown()
    {
        SendJson(new JsonObject { ["t"] = "bye" });
        _out.Writer.TryComplete();
        try { _writeTask?.Wait(300); } catch { }
        Close("server stopped");
    }
}
