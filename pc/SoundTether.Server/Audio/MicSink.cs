using NAudio.CoreAudioApi;
using NAudio.Wave;

namespace SoundTether.Server.Audio;

/// <summary>Выводит звук микрофона телефона на устройство вывода (по умолчанию — CABLE Input).</summary>
public sealed class MicSink : ISampleProvider, IDisposable
{
    readonly AudioReceiver _rx;
    readonly MMDeviceEnumerator _en = new();
    readonly MMDevice _dev;
    readonly WasapiOut _out;
    public WaveFormat WaveFormat { get; }
    public string DeviceName { get; }
    public string DeviceId { get; }
    public event Action<string>? Failed;
    volatile bool _disposed;

    public MicSink(string? deviceId, AudioReceiver rx)
    {
        _rx = rx;
        _dev = Devices.Open(_en, deviceId) ?? throw new InvalidOperationException("нет устройства вывода");
        DeviceName = _dev.FriendlyName;
        DeviceId = _dev.ID;
        var mix = _dev.AudioClient.MixFormat;
        WaveFormat = WaveFormat.CreateIeeeFloatWaveFormat(mix.SampleRate, Math.Min(mix.Channels, 2));
        _out = new WasapiOut(_dev, AudioClientShareMode.Shared, true, 30);
        _out.Init(this);
        _out.PlaybackStopped += (_, e) => { if (!_disposed && e.Exception != null) Failed?.Invoke(e.Exception.Message); };
        _out.Play();
    }

    public int Read(float[] buffer, int offset, int count)
    {
        int ch = WaveFormat.Channels;
        int frames = count / ch;
        try { _rx.Read(buffer.AsSpan(offset, frames * ch), frames, WaveFormat.SampleRate, ch); }
        catch { Array.Clear(buffer, offset, count); }
        return count;
    }

    public void Dispose()
    {
        _disposed = true;
        try { _out.Stop(); } catch { }
        try { _out.Dispose(); } catch { }
        _dev.Dispose();
        _en.Dispose();
    }
}

/// <summary>Приглушает устройство вывода ПК на время трансляции и восстанавливает исходное состояние.</summary>
public sealed class EndpointMuter
{
    readonly AppSettings? _s;
    string? _id;
    bool _wasMuted;

    /// <param name="s">Куда записать выключенное устройство, чтобы включить его после сбоя программы.</param>
    public EndpointMuter(AppSettings? s = null) => _s = s;

    public bool Active => _id != null;

    public void Mute(string? deviceId)
    {
        try
        {
            using var en = new MMDeviceEnumerator();
            using var dev = Devices.Open(en, deviceId);
            if (dev == null || dev.ID == _id) return;
            // захват переехал на другое устройство — вернуть звук прежнему
            Restore();
            _wasMuted = dev.AudioEndpointVolume.Mute;
            dev.AudioEndpointVolume.Mute = true;
            _id = dev.ID;
            if (_s != null && !_wasMuted) { _s.RestoreMuteDeviceId = _id; _s.Save(); }
        }
        catch { }
    }

    public void Restore()
    {
        if (_id == null) return;
        try
        {
            using var en = new MMDeviceEnumerator();
            using var dev = en.GetDevice(_id);
            dev.AudioEndpointVolume.Mute = _wasMuted;
        }
        catch { }
        _id = null;
        if (_s?.RestoreMuteDeviceId != null) { _s.RestoreMuteDeviceId = null; _s.Save(); }
    }

    /// <summary>Прошлый запуск завершился, не вернув звук устройству — включить его.</summary>
    public static void RecoverAfterCrash(AppSettings s)
    {
        if (s.RestoreMuteDeviceId == null) return;
        try
        {
            using var en = new MMDeviceEnumerator();
            using var dev = en.GetDevice(s.RestoreMuteDeviceId);
            dev.AudioEndpointVolume.Mute = false;
        }
        catch { }
        s.RestoreMuteDeviceId = null;
        s.Save();
    }
}
