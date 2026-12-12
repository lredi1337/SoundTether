using System.Text.Json;

namespace SoundTether.Server;

/// <summary>Настройки сервера. Хранятся в %APPDATA%\SoundTether\settings.json.</summary>
public sealed class AppSettings
{
    public int Port { get; set; } = 59110;
    public int DiscoveryPort { get; set; } = 59111;
    public string? ServerName { get; set; }
    public string ServerId { get; set; } = Guid.NewGuid().ToString("N");

    /// <summary>ID устройства вывода для захвата (loopback). null — устройство по умолчанию.</summary>
    public string? LoopbackDeviceId { get; set; }
    /// <summary>Устройство вывода для микрофона телефона. null — автоматически (CABLE Input или устройство по умолчанию).</summary>
    public string? MicOutputDeviceId { get; set; }
    public bool MutePcWhileStreaming { get; set; }
    /// <summary>На время трансляции делать выбранный источник (LoopbackDeviceId) устройством вывода Windows по умолчанию.</summary>
    public bool SwitchDefaultWhileStreaming { get; set; }
    /// <summary>Какое устройство вернуть после трансляции (переживает сбой программы).</summary>
    public string? RestoreDefaultDeviceId { get; set; }

    /// <summary>Целевой размер буфера на приёме микрофона, мс.</summary>
    public int MicBufferMs { get; set; } = 40;
    /// <summary>Усиление микрофона на ПК, дБ.</summary>
    public float MicGainDb { get; set; }

    public bool StartWithWindows { get; set; }
    public bool MinimizeToTray { get; set; } = true;
    public bool AutoStartServer { get; set; } = true;
    public bool AutoAdbReverse { get; set; }
    public string Language { get; set; } = "ru";
    public bool FirewallPrompted { get; set; }

    /// <summary>Не записывать на диск (тесты).</summary>
    [System.Text.Json.Serialization.JsonIgnore] public bool NoSave { get; set; }

    public string EffectiveName => string.IsNullOrWhiteSpace(ServerName) ? Environment.MachineName : ServerName!;

    static readonly JsonSerializerOptions JsonOpts = new() { WriteIndented = true };

    public static string Dir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "SoundTether");
    public static string FilePath => Path.Combine(Dir, "settings.json");

    /// <summary>Папка прежней версии (программа называлась AudioRed).</summary>
    static string LegacyDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "AudioRed");

    public static AppSettings Load()
    {
        MigrateLegacy();
        try
        {
            if (File.Exists(FilePath))
            {
                var s = JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(FilePath), JsonOpts);
                if (s != null) { s.Sanitize(); return s; }
            }
        }
        catch { /* битый файл — берём значения по умолчанию */ }
        var d = new AppSettings();
        d.Save();
        return d;
    }

    /// <summary>Перенос настроек из %APPDATA%\AudioRed. Старая папка не удаляется.</summary>
    static void MigrateLegacy()
    {
        try
        {
            var old = Path.Combine(LegacyDir, "settings.json");
            if (File.Exists(FilePath) || !File.Exists(old)) return;
            var s = JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(old), JsonOpts);
            if (s == null) return;
            s.FirewallPrompted = false; // правило брандмауэра привязано к пути exe, а файл переименован
            s.Sanitize();
            s.Save();
        }
        catch { }
    }

    public void Save()
    {
        if (NoSave) return;
        try
        {
            Directory.CreateDirectory(Dir);
            var tmp = FilePath + ".tmp";
            File.WriteAllText(tmp, JsonSerializer.Serialize(this, JsonOpts));
            File.Move(tmp, FilePath, true);
        }
        catch { }
    }

    void Sanitize()
    {
        if (Port is < 1024 or > 65535) Port = 59110;
        if (DiscoveryPort is < 1024 or > 65535 || DiscoveryPort == Port) DiscoveryPort = Port + 1;
        MicBufferMs = Math.Clamp(MicBufferMs, 10, 500);
        MicGainDb = Math.Clamp(MicGainDb, -20f, 30f);
        if (string.IsNullOrEmpty(ServerId)) ServerId = Guid.NewGuid().ToString("N");
        if (Language != "ru" && Language != "en") Language = "ru";
    }
}
