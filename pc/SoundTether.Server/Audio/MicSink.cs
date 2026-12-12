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
    public event Action<string>? Failed;
    volatile bool _disposed;

    public MicSink(string? deviceId, AudioReceiver rx)
    {
        _rx = rx;
        _dev = Devices.Open(_en, deviceId) ?? throw new InvalidOperationException("нет устройства вывода");
        DeviceName = _dev.FriendlyName;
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
    string? _id;
    bool _wasMuted;

    public bool Active => _id != null;

    public void Mute(string? deviceId)
    {
        if (_id != null) return;
        try
        {
            using var en = new MMDeviceEnumerator();
            using var dev = Devices.Open(en, deviceId);
            if (dev == null) return;
            _wasMuted = dev.AudioEndpointVolume.Mute;
            dev.AudioEndpointVolume.Mute = true;
            _id = dev.ID;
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
    }
}
