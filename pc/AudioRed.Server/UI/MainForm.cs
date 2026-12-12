using System.Diagnostics;
using AudioRed.Server.Audio;
using AudioRed.Server.Net;
using AudioRed.Server.Protocol;
using AudioRed.Server.Sys;

namespace AudioRed.Server.UI;

public sealed class MainForm : Form
{
    readonly AppSettings _s;
    readonly AudioServer _server;
    readonly NotifyIcon _tray;
    readonly System.Windows.Forms.Timer _timer = new() { Interval = 250 };
    readonly System.Windows.Forms.Timer _adbTimer = new() { Interval = 3000 };
    readonly Icon _iconOn = AppIcon.CreateIcon(32, true);
    readonly Icon _iconOff = AppIcon.CreateIcon(32, false);
    readonly bool _startHidden;
    bool _exiting, _loadingUi;
    readonly HashSet<string> _adbDone = new();
    readonly Dictionary<uint, (long bytes, long ticks, double kbps)> _rate = new();

    // элементы
    readonly Label _lblStatus = new() { AutoSize = true, Font = new Font("Segoe UI", 11f, FontStyle.Bold), Margin = new Padding(3, 7, 12, 3) };
    readonly Button _btnStart = new() { AutoSize = true };
    readonly Button _btnUsb = new() { AutoSize = true };
    readonly Button _btnQr = new() { AutoSize = true };
    readonly Button _btnFirewall = new() { AutoSize = true };
    readonly Label _lblAddr = new() { AutoSize = true, ForeColor = Color.DimGray };

    readonly ComboBox _cbLoop = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 360 };
    readonly CheckBox _chkMute = new() { AutoSize = true };
    readonly CheckBox _chkSwitch = new() { AutoSize = true };
    readonly LevelMeter _meterOut = new() { Width = 360 };

    readonly ComboBox _cbMic = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 360 };
    readonly LinkLabel _lnkCable = new() { AutoSize = true, MaximumSize = new Size(500, 0) };
    readonly TrackBar _tbBuffer = new() { Minimum = 1, Maximum = 30, TickFrequency = 2, Width = 260, AutoSize = false, Height = 30 };
    readonly Label _lblBuffer = new() { AutoSize = true, Margin = new Padding(3, 8, 3, 3) };
    readonly TrackBar _tbGain = new() { Minimum = -20, Maximum = 30, TickFrequency = 5, Width = 260, AutoSize = false, Height = 30 };
    readonly Label _lblGain = new() { AutoSize = true, Margin = new Padding(3, 8, 3, 3) };
    readonly LevelMeter _meterMic = new() { Width = 360 };

    readonly ListView _lv = new() { View = View.Details, FullRowSelect = true, HeaderStyle = ColumnHeaderStyle.Nonclickable, Height = 120, Dock = DockStyle.Fill };

    readonly CheckBox _chkAutostart = new() { AutoSize = true };
    readonly CheckBox _chkTray = new() { AutoSize = true };
    readonly CheckBox _chkAutoServer = new() { AutoSize = true };
    readonly CheckBox _chkAutoAdb = new() { AutoSize = true };
    readonly NumericUpDown _numPort = new() { Minimum = 1024, Maximum = 65534, Width = 80 };
    readonly Button _btnApplyPort = new() { AutoSize = true };
    readonly ComboBox _cbLang = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 110 };
    readonly TextBox _log = new() { Multiline = true, ReadOnly = true, ScrollBars = ScrollBars.Vertical, Dock = DockStyle.Fill, Height = 90, BackColor = SystemColors.Window };

    readonly ToolStripMenuItem _miStartStop = new();

    public MainForm(AppSettings s, bool startHidden)
    {
        _s = s;
        _startHidden = startHidden;
        _server = new AudioServer(s);
        _server.Log += AppendLog;
        _server.Changed += () => { if (IsHandleCreated) BeginInvoke(RefreshAll); };
        _server.Watcher.DevicesChanged += () => { if (IsHandleCreated) BeginInvoke(FillDevices); };

        Text = "AudioRed";
        Icon = _iconOn;
        Font = new Font("Segoe UI", 9f);
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(720, 780);
        MinimumSize = new Size(660, 720);

        BuildUi();

        _tray = new NotifyIcon { Icon = _iconOff, Text = "AudioRed", Visible = true };
        var menu = new ContextMenuStrip();
        menu.Items.Add(L.T("tray.open"), null, (_, _) => ShowFromTray());
        menu.Items.Add(_miStartStop);
        _miStartStop.Click += (_, _) => ToggleServer();
        menu.Items.Add(L.T("btn.usb"), null, (_, _) => DoUsb(true));
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(L.T("tray.exit"), null, (_, _) => ExitApp());
        _tray.ContextMenuStrip = menu;
        _tray.DoubleClick += (_, _) => ShowFromTray();

        _timer.Tick += (_, _) => Tick();
        _adbTimer.Tick += (_, _) => AutoAdbTick();
    }

    // ───────────── Построение интерфейса ─────────────

    void BuildUi()
    {
        var root = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, Padding = new Padding(10) };
        root.RowStyles.Clear();

        var top = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill, WrapContents = true };
        top.Controls.AddRange(new Control[] { _lblStatus, _btnStart, _btnUsb, _btnQr, _btnFirewall });
        _btnStart.Click += (_, _) => ToggleServer();
        _btnUsb.Text = L.T("btn.usb");
        _btnUsb.Click += (_, _) => DoUsb(true);
        _btnQr.Text = L.T("btn.qr");
        _btnQr.Click += (_, _) => ShowQr();
        _btnFirewall.Text = L.T("btn.firewall");
        _btnFirewall.Click += (_, _) => FirewallDialog(true);
        root.Controls.Add(top);
        root.Controls.Add(_lblAddr);

        // ПК → телефон
        var gSpk = Group(L.T("grp.speaker"));
        var tSpk = Table();
        tSpk.Controls.Add(Lbl(L.T("lbl.source")), 0, 0); tSpk.Controls.Add(_cbLoop, 1, 0);
        _chkMute.Text = L.T("chk.mutepc");
        tSpk.Controls.Add(_chkMute, 1, 1);
        _chkSwitch.Text = L.T("chk.switchdefault");
        tSpk.Controls.Add(_chkSwitch, 1, 2);
        tSpk.Controls.Add(Lbl(L.T("lbl.level")), 0, 3); tSpk.Controls.Add(_meterOut, 1, 3);
        gSpk.Controls.Add(tSpk);
        root.Controls.Add(gSpk);

        // телефон → ПК
        var gMic = Group(L.T("grp.mic"));
        var tMic = Table();
        tMic.Controls.Add(Lbl(L.T("lbl.micout")), 0, 0); tMic.Controls.Add(_cbMic, 1, 0);
        _lnkCable.Text = L.T("vbcable.hint");
        _lnkCable.LinkArea = new LinkArea(0, 0);
        int li = _lnkCable.Text.IndexOf("vb-audio.com", StringComparison.Ordinal);
        if (li >= 0) _lnkCable.LinkArea = new LinkArea(li, "vb-audio.com/Cable".Length);
        _lnkCable.LinkClicked += (_, _) => OpenUrl("https://vb-audio.com/Cable/");
        tMic.Controls.Add(_lnkCable, 1, 1);
        var bufRow = Row(_tbBuffer, _lblBuffer);
        tMic.Controls.Add(Lbl(L.T("lbl.buffer")), 0, 2); tMic.Controls.Add(bufRow, 1, 2);
        var gainRow = Row(_tbGain, _lblGain);
        tMic.Controls.Add(Lbl(L.T("lbl.gain")), 0, 3); tMic.Controls.Add(gainRow, 1, 3);
        tMic.Controls.Add(Lbl(L.T("lbl.level")), 0, 4); tMic.Controls.Add(_meterMic, 1, 4);
        gMic.Controls.Add(tMic);
        root.Controls.Add(gMic);

        // подключённые устройства
        var gDev = Group(L.T("grp.devices"));
        gDev.Height = 150;
        gDev.AutoSize = false;
        _lv.Columns.Add(L.T("col.device"), 125);
        _lv.Columns.Add(L.T("col.addr"), 95);
        _lv.Columns.Add(L.T("col.mode"), 75);
        _lv.Columns.Add(L.T("col.codec"), 165);
        _lv.Columns.Add(L.T("col.rate"), 70);
        _lv.Columns.Add(L.T("col.latency"), 85);
        _lv.Columns.Add(L.T("col.lost"), 55);
        gDev.Controls.Add(_lv);
        gDev.Dock = DockStyle.Fill;
        root.Controls.Add(gDev);

        // настройки
        var gSet = Group(L.T("grp.settings"));
        var fSet = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false };
        _chkAutostart.Text = L.T("chk.autostart");
        _chkTray.Text = L.T("chk.tray");
        _chkAutoServer.Text = L.T("chk.autoserver");
        _chkAutoAdb.Text = L.T("chk.autoadb");
        fSet.Controls.AddRange(new Control[] { _chkAutostart, _chkTray, _chkAutoServer, _chkAutoAdb });
        _btnApplyPort.Text = L.T("btn.apply");
        _cbLang.Items.AddRange(new object[] { "Русский", "English" });
        fSet.Controls.Add(Row(Lbl(L.T("lbl.port")), _numPort, _btnApplyPort, Lbl("   " + L.T("lbl.lang")), _cbLang));
        gSet.Controls.Add(fSet);
        root.Controls.Add(gSet);

        root.Controls.Add(_log);

        root.RowCount = root.Controls.Count;
        for (int i = 0; i < root.RowCount; i++) root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles[root.Controls.GetChildIndex(gDev)] = new RowStyle(SizeType.Percent, 60);
        root.RowStyles[root.Controls.GetChildIndex(_log)] = new RowStyle(SizeType.Percent, 40);
        Controls.Add(root);

        // события настроек
        _cbLoop.SelectedIndexChanged += (_, _) =>
        {
            if (_loadingUi) return;
            _s.LoopbackDeviceId = (_cbLoop.SelectedItem as DevItem)?.Id;
            UpdateSwitchUi();
            _s.Save();
            _server.ApplyAudioSettings(true, false);
        };
        _cbMic.SelectedIndexChanged += (_, _) =>
        {
            if (_loadingUi) return;
            _s.MicOutputDeviceId = (_cbMic.SelectedItem as DevItem)?.Id;
            _s.Save();
            _server.ApplyAudioSettings(false, true);
            UpdateCableHint();
        };
        _chkSwitch.CheckedChanged += (_, _) =>
        {
            UpdateSwitchUi();
            if (_loadingUi) return;
            _s.SwitchDefaultWhileStreaming = _chkSwitch.Checked; _s.Save(); _server.ApplyAudioSettings(true, false);
        };
        _chkMute.CheckedChanged += (_, _) =>
        {
            if (_loadingUi) return;
            _s.MutePcWhileStreaming = _chkMute.Checked; _s.Save(); _server.ApplyAudioSettings(false, false);
        };
        _tbBuffer.ValueChanged += (_, _) =>
        {
            _lblBuffer.Text = $"{_tbBuffer.Value * 10} {L.T("ms")}";
            if (_loadingUi) return;
            _s.MicBufferMs = _tbBuffer.Value * 10; _s.Save(); _server.ApplyAudioSettings(false, false);
        };
        _tbGain.ValueChanged += (_, _) =>
        {
            _lblGain.Text = $"{_tbGain.Value:+0;-0;0} {L.T("db")}";
            if (_loadingUi) return;
            _s.MicGainDb = _tbGain.Value; _s.Save(); _server.ApplyAudioSettings(false, false);
        };
        _chkAutostart.CheckedChanged += (_, _) => { if (_loadingUi) return; _s.StartWithWindows = _chkAutostart.Checked; Autostart.Set(_s.StartWithWindows); _s.Save(); };
        _chkTray.CheckedChanged += (_, _) => { if (_loadingUi) return; _s.MinimizeToTray = _chkTray.Checked; _s.Save(); };
        _chkAutoServer.CheckedChanged += (_, _) => { if (_loadingUi) return; _s.AutoStartServer = _chkAutoServer.Checked; _s.Save(); };
        _chkAutoAdb.CheckedChanged += (_, _) =>
        {
            if (_loadingUi) return;
            _s.AutoAdbReverse = _chkAutoAdb.Checked; _s.Save();
            _adbDone.Clear();
            _adbTimer.Enabled = _s.AutoAdbReverse && _server.Running;
        };
        _btnApplyPort.Click += (_, _) => ApplyPort();
        _cbLang.SelectedIndexChanged += (_, _) =>
        {
            if (_loadingUi) return;
            _s.Language = _cbLang.SelectedIndex == 1 ? "en" : "ru"; _s.Save();
            MessageBox.Show(this, L.For(_s.Language, "lang.restart"), "AudioRed");
        };
    }

    static GroupBox Group(string text) => new() { Text = text, AutoSize = true, Dock = DockStyle.Fill, Padding = new Padding(8, 4, 8, 6) };

    static TableLayoutPanel Table()
    {
        var t = new TableLayoutPanel { AutoSize = true, Dock = DockStyle.Fill, ColumnCount = 2 };
        t.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        t.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        return t;
    }

    static Label Lbl(string text) => new() { Text = text, AutoSize = true, Margin = new Padding(3, 7, 8, 3) };

    static FlowLayoutPanel Row(params Control[] cs)
    {
        var f = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = Padding.Empty };
        f.Controls.AddRange(cs);
        return f;
    }

    sealed record DevItem(string? Id, string Name) { public override string ToString() => Name; }

    void FillDevices()
    {
        _loadingUi = true;
        try
        {
            var devs = Devices.RenderDevices();
            _cbLoop.Items.Clear();
            _cbLoop.Items.Add(new DevItem(null, L.T("dev.default")));
            foreach (var d in devs) _cbLoop.Items.Add(new DevItem(d.Id, d.Name));
            _cbLoop.SelectedItem = _cbLoop.Items.Cast<DevItem>().FirstOrDefault(i => i.Id == _s.LoopbackDeviceId) ?? _cbLoop.Items[0];

            var cable = Devices.FindVbCable();
            _cbMic.Items.Clear();
            _cbMic.Items.Add(new DevItem(null, cable != null ? L.T("dev.auto") + " — " + cable.Name : L.T("dev.auto") + " — " + L.T("dev.default")));
            foreach (var d in devs) _cbMic.Items.Add(new DevItem(d.Id, d.Name));
            _cbMic.SelectedItem = _cbMic.Items.Cast<DevItem>().FirstOrDefault(i => i.Id == _s.MicOutputDeviceId) ?? _cbMic.Items[0];
        }
        finally { _loadingUi = false; }
        UpdateCableHint();
        UpdateSwitchUi();
    }

    /// <summary>Переключать можно только конкретное устройство, не «по умолчанию».</summary>
    void UpdateSwitchUi()
    {
        bool specific = (_cbLoop.SelectedItem as DevItem)?.Id != null;
        _chkSwitch.Enabled = specific;
        _chkMute.Enabled = !(specific && _chkSwitch.Checked);
    }

    void UpdateCableHint() => _lnkCable.Visible = Devices.FindVbCable() == null;

    void LoadSettingsToUi()
    {
        _loadingUi = true;
        try
        {
            _chkMute.Checked = _s.MutePcWhileStreaming;
            _chkSwitch.Checked = _s.SwitchDefaultWhileStreaming;
            _tbBuffer.Value = Math.Clamp(_s.MicBufferMs / 10, _tbBuffer.Minimum, _tbBuffer.Maximum);
            _tbGain.Value = Math.Clamp((int)_s.MicGainDb, _tbGain.Minimum, _tbGain.Maximum);
            _lblBuffer.Text = $"{_tbBuffer.Value * 10} {L.T("ms")}";
            _lblGain.Text = $"{_tbGain.Value:+0;-0;0} {L.T("db")}";
            _chkAutostart.Checked = _s.StartWithWindows;
            _chkTray.Checked = _s.MinimizeToTray;
            _chkAutoServer.Checked = _s.AutoStartServer;
            _chkAutoAdb.Checked = _s.AutoAdbReverse;
            _numPort.Value = _s.Port;
            _cbLang.SelectedIndex = _s.Language == "en" ? 1 : 0;
        }
        finally { _loadingUi = false; }
    }

    // ───────────── Жизненный цикл ─────────────

    bool _inited;

    /// <summary>Инициализация. При запуске с --minimized вызывается без показа окна.</summary>
    public void Init()
    {
        if (_inited) return;
        _inited = true;
        _ = Handle; // нужен для BeginInvoke
        FillDevices();
        LoadSettingsToUi();
        if (_s.StartWithWindows) Autostart.Set(true); // обновить путь к exe, если его перенесли
        if (_s.AutoStartServer) StartServer(quiet: _startHidden);
        RefreshAll();
        _timer.Start();
    }

    protected override void OnLoad(EventArgs e)
    {
        base.OnLoad(e);
        Init();
        if (!_s.FirewallPrompted) BeginInvoke(() => FirewallDialog(false));
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (!_exiting && e.CloseReason == CloseReason.UserClosing && _s.MinimizeToTray)
        {
            e.Cancel = true;
            Hide();
            return;
        }
        _exiting = true;
        Cleanup();
        base.OnFormClosing(e);
        if (!e.Cancel) Application.Exit();
    }

    bool _cleaned;
    void Cleanup()
    {
        if (_cleaned) return;
        _cleaned = true;
        _timer.Stop();
        _adbTimer.Stop();
        _server.Dispose();
        _tray.Visible = false;
        _tray.Dispose();
    }

    protected override void OnResize(EventArgs e)
    {
        base.OnResize(e);
        if (WindowState == FormWindowState.Minimized && _s.MinimizeToTray) Hide();
    }

    void ShowFromTray()
    {
        Show();
        WindowState = FormWindowState.Normal;
        Activate();
    }

    void ExitApp()
    {
        _exiting = true;
        Cleanup();
        Application.Exit();
    }

    // ───────────── Действия ─────────────

    void ToggleServer()
    {
        if (_server.Running) { _server.Stop(); _adbTimer.Stop(); }
        else StartServer(false);
        RefreshAll();
    }

    void StartServer(bool quiet)
    {
        try
        {
            _server.Start();
            _adbTimer.Enabled = _s.AutoAdbReverse;
        }
        catch (Exception ex)
        {
            var msg = L.T("err.port").Replace("{port}", _s.Port.ToString()) + "\n\n" + ex.Message;
            if (quiet) _tray.ShowBalloonTip(5000, "AudioRed", msg, ToolTipIcon.Error);
            else MessageBox.Show(this, msg, "AudioRed", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    void ApplyPort()
    {
        int p = (int)_numPort.Value;
        if (p == _s.Port) return;
        _s.Port = p;
        _s.DiscoveryPort = p + 1;
        _s.Save();
        if (_server.Running) { _server.Stop(); StartServer(false); }
        _adbDone.Clear();
        RefreshAll();
    }

    void DoUsb(bool interactive)
    {
        var adb = Adb.Find();
        if (adb == null)
        {
            if (interactive) MessageBox.Show(this, L.T("adb.notfound"), "AudioRed", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return;
        }
        Cursor = Cursors.WaitCursor;
        int port = _s.Port;
        Task.Run(() => Adb.ReverseAll(adb, port)).ContinueWith(t =>
        {
            Cursor = Cursors.Default;
            var (ok, report) = t.Result;
            AppendLog($"[{DateTime.Now:HH:mm:ss}] adb reverse tcp:{port}: {report.Replace(Environment.NewLine, "; ")}");
            if (interactive)
                MessageBox.Show(this, (ok > 0 ? L.T("adb.ok").Replace("{port}", port.ToString()) + "\n\n" : "") + report, "AudioRed",
                    MessageBoxButtons.OK, ok > 0 ? MessageBoxIcon.Information : MessageBoxIcon.Warning);
        }, TaskScheduler.FromCurrentSynchronizationContext());
    }

    bool _adbBusy;
    void AutoAdbTick()
    {
        if (_adbBusy || !_s.AutoAdbReverse || !_server.Running) return;
        var adb = Adb.Find();
        if (adb == null) return;
        _adbBusy = true;
        int port = _s.Port;
        Task.Run(() =>
        {
            var devs = Adb.Devices(adb);
            var fresh = devs.Where(d => !_adbDone.Contains(d)).ToList();
            string? report = null;
            if (fresh.Count > 0)
            {
                var (_, r) = Adb.ReverseAll(adb, port, fresh);
                report = r;
            }
            return (devs, fresh, report);
        }).ContinueWith(t =>
        {
            _adbBusy = false;
            if (t.IsFaulted) return;
            var (devs, fresh, report) = t.Result;
            _adbDone.IntersectWith(devs);
            foreach (var d in fresh) _adbDone.Add(d);
            if (report != null) AppendLog($"[{DateTime.Now:HH:mm:ss}] USB: adb reverse tcp:{port} → {report.Replace(Environment.NewLine, "; ")}");
        }, TaskScheduler.FromCurrentSynchronizationContext());
    }

    void ShowQr()
    {
        var uris = NetUtil.LocalAddresses().Select(a => $"audiored://{a}:{_s.Port}").ToList();
        if (uris.Count == 0) { MessageBox.Show(this, L.T("qr.noip"), "AudioRed"); return; }
        using var f = new QrForm(uris);
        f.ShowDialog(this);
    }

    void FirewallDialog(bool manual)
    {
        _s.FirewallPrompted = true;
        _s.Save();
        if (!manual && Firewall.RuleExists()) return;
        var r = MessageBox.Show(this, L.T("fw.ask"), "AudioRed", MessageBoxButtons.YesNo, MessageBoxIcon.Question);
        if (r != DialogResult.Yes)
        {
            if (manual) MessageBox.Show(this, Firewall.ManualInstructions(_s.Port, _s.DiscoveryPort), "AudioRed");
            return;
        }
        bool ok = Firewall.AddRule() || Firewall.RuleExists();
        MessageBox.Show(this, ok ? L.T("fw.ok") : L.T("fw.fail") + "\n\n" + Firewall.ManualInstructions(_s.Port, _s.DiscoveryPort), "AudioRed",
            MessageBoxButtons.OK, ok ? MessageBoxIcon.Information : MessageBoxIcon.Warning);
    }

    static void OpenUrl(string url)
    {
        try { Process.Start(new ProcessStartInfo(url) { UseShellExecute = true }); } catch { }
    }

    void AppendLog(string line)
    {
        if (!IsHandleCreated) return;
        BeginInvoke(() =>
        {
            if (_log.TextLength > 20000) _log.Text = _log.Text[^10000..];
            _log.AppendText(line + Environment.NewLine);
        });
    }

    // ───────────── Обновление статуса ─────────────

    void RefreshAll()
    {
        bool run = _server.Running;
        _lblStatus.Text = run ? L.T("st.running") : L.T("st.stopped");
        _lblStatus.ForeColor = run ? Color.FromArgb(30, 140, 60) : Color.FromArgb(180, 40, 40);
        _btnStart.Text = run ? L.T("btn.stop") : L.T("btn.start");
        _miStartStop.Text = run ? L.T("btn.stop") : L.T("btn.start");
        var ips = NetUtil.LocalAddresses();
        _lblAddr.Text = run
            ? L.T("lbl.addr") + " " + (ips.Count > 0 ? string.Join(", ", ips.Take(4)) : "—") + $"   {L.T("lbl.port")} {_s.Port}"
            : "";
        UpdateList();
    }

    void Tick()
    {
        _meterOut.Db = _server.LoopbackLevelDb;
        float mic = -100f;
        foreach (var s in _server.Sessions) if (s.Receiver != null) mic = Math.Max(mic, s.Receiver.LevelDb);
        _meterMic.Db = mic;
        UpdateList();

        var sessions = _server.Sessions;
        bool active = sessions.Any(s => s.Params != null);
        var icon = _server.Running && active ? _iconOn : _iconOff;
        if (_tray.Icon != icon) _tray.Icon = icon;
        string tip = $"AudioRed — {(_server.Running ? L.T("st.running") : L.T("st.stopped"))}, {L.T("tray.devices")}: {sessions.Length}";
        _tray.Text = tip.Length > 63 ? tip[..63] : tip;
    }

    void UpdateList()
    {
        var sessions = _server.Sessions;
        long now = Environment.TickCount64;
        _lv.BeginUpdate();
        try
        {
            while (_lv.Items.Count > sessions.Length) _lv.Items.RemoveAt(_lv.Items.Count - 1);
            for (int i = 0; i < sessions.Length; i++)
            {
                var s = sessions[i];
                var p = s.Params;
                string mode = p == null ? L.T("mode.idle") : p.IsSpeaker ? L.T("mode.speaker") : L.T("mode.mic");
                string codec = p == null ? "—" : (p.Codec == Proto.CodecOpus ? $"Opus {p.Bitrate / 1000}k" : "PCM") + $" {p.FrameMs}{L.T("ms")} {(p.Channels == 2 ? "st" : "mono")} {p.Transport.ToUpperInvariant()}";

                long bytes = p == null ? 0 : p.IsSpeaker ? (s.Sender?.BytesSent ?? 0) : s.BytesIn;
                double kbps = 0;
                if (_rate.TryGetValue(s.Id, out var prev))
                {
                    double dt = (now - prev.ticks) / 1000.0;
                    kbps = prev.kbps;
                    if (dt >= 1.0) { kbps = Math.Max(0, bytes - prev.bytes) * 8 / 1000.0 / dt; _rate[s.Id] = (bytes, now, kbps); }
                }
                else _rate[s.Id] = (bytes, now, 0);

                string rtt = s.RttMs >= 0 ? $"{s.RttMs:0}" : "?";
                int buf = p == null ? -1 : p.IsSpeaker ? s.RemoteBufferMs : (int)(s.Receiver?.BufferedMs ?? -1);
                string lat = p == null ? $"{L.T("lbl.ping")} {rtt}" : $"{rtt} + {(buf >= 0 ? buf.ToString() : "?")} {L.T("ms")}";
                long lost = p == null ? 0 : p.IsSpeaker ? s.RemoteLost : (s.Receiver?.Jitter.Lost ?? 0);

                string[] cols = { s.DeviceName, s.Remote.Address.ToString(), mode, codec, p == null ? "" : $"{kbps:0}", lat, lost.ToString() };
                ListViewItem it;
                if (i < _lv.Items.Count) it = _lv.Items[i];
                else { it = new ListViewItem(new string[cols.Length]); _lv.Items.Add(it); }
                for (int c = 0; c < cols.Length; c++)
                    if (it.SubItems[c].Text != cols[c]) it.SubItems[c].Text = cols[c];
            }
        }
        finally { _lv.EndUpdate(); }
        foreach (var id in _rate.Keys.Where(k => sessions.All(s => s.Id != k)).ToList()) _rate.Remove(id);
    }
}
