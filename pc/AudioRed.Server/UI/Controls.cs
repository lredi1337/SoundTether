using System.Drawing.Drawing2D;
using QRCoder;

namespace AudioRed.Server.UI;

/// <summary>Горизонтальный индикатор уровня, dBFS от -60 до 0.</summary>
public sealed class LevelMeter : Control
{
    float _db = -100f;

    public LevelMeter()
    {
        SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
        Height = 14;
        MinimumSize = new Size(80, 10);
    }

    public float Db
    {
        get => _db;
        set { if (Math.Abs(value - _db) > 0.2f) { _db = value; Invalidate(); } }
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        var r = ClientRectangle;
        using (var bg = new SolidBrush(Color.FromArgb(40, 40, 44))) g.FillRectangle(bg, r);
        float frac = Math.Clamp((_db + 60f) / 60f, 0f, 1f);
        int w = (int)(r.Width * frac);
        if (w > 0)
        {
            using var lg = new LinearGradientBrush(r, Color.FromArgb(46, 204, 113), Color.FromArgb(231, 76, 60), LinearGradientMode.Horizontal);
            var blend = new ColorBlend
            {
                Colors = new[] { Color.FromArgb(46, 204, 113), Color.FromArgb(46, 204, 113), Color.FromArgb(241, 196, 15), Color.FromArgb(231, 76, 60) },
                Positions = new[] { 0f, 0.6f, 0.85f, 1f },
            };
            lg.InterpolationColors = blend;
            g.FillRectangle(lg, new Rectangle(r.X, r.Y, w, r.Height));
        }
        using var pen = new Pen(Color.FromArgb(70, 70, 76));
        g.DrawRectangle(pen, 0, 0, r.Width - 1, r.Height - 1);
    }
}

/// <summary>Собственная иконка AudioRed: красный квадрат со скруглёнными углами, динамик и волны.</summary>
public static class AppIcon
{
    public static Bitmap Render(int size, bool active = true)
    {
        var bmp = new Bitmap(size, size);
        using var g = Graphics.FromImage(bmp);
        g.SmoothingMode = SmoothingMode.AntiAlias;
        g.Clear(Color.Transparent);
        float s = size;
        float rad = s * 0.22f;
        using (var path = RoundRect(new RectangleF(0.5f, 0.5f, s - 1, s - 1), rad))
        using (var br = new LinearGradientBrush(new RectangleF(0, 0, s, s),
                   active ? Color.FromArgb(239, 83, 80) : Color.FromArgb(120, 120, 120),
                   active ? Color.FromArgb(183, 28, 28) : Color.FromArgb(70, 70, 70), 45f))
            g.FillPath(br, path);

        // корпус динамика
        using var white = new SolidBrush(Color.White);
        var body = new PointF[]
        {
            new(s * 0.18f, s * 0.40f), new(s * 0.32f, s * 0.40f), new(s * 0.50f, s * 0.24f),
            new(s * 0.50f, s * 0.76f), new(s * 0.32f, s * 0.60f), new(s * 0.18f, s * 0.60f),
        };
        g.FillPolygon(white, body);
        // волны
        using var pen = new Pen(Color.White, Math.Max(1.2f, s * 0.07f)) { StartCap = LineCap.Round, EndCap = LineCap.Round };
        g.DrawArc(pen, s * 0.44f, s * 0.34f, s * 0.20f, s * 0.32f, -50, 100);
        if (size >= 20) g.DrawArc(pen, s * 0.42f, s * 0.22f, s * 0.38f, s * 0.56f, -50, 100);
        return bmp;
    }

    static GraphicsPath RoundRect(RectangleF r, float rad)
    {
        var p = new GraphicsPath();
        float d = rad * 2;
        p.AddArc(r.X, r.Y, d, d, 180, 90);
        p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
        p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
        p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
        p.CloseFigure();
        return p;
    }

    public static Icon CreateIcon(int size, bool active = true)
    {
        using var bmp = Render(size, active);
        var h = bmp.GetHicon();
        using var tmp = Icon.FromHandle(h);
        var icon = (Icon)tmp.Clone();
        DestroyIcon(h);
        return icon;
    }

    [System.Runtime.InteropServices.DllImport("user32.dll")]
    static extern bool DestroyIcon(IntPtr h);
}

/// <summary>Окно с QR-кодом для сопряжения: audiored://IP:порт.</summary>
public sealed class QrForm : Form
{
    public QrForm(IReadOnlyList<string> uris)
    {
        Text = L.T("qr.title");
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        StartPosition = FormStartPosition.CenterParent;
        BackColor = Color.White;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Padding = new Padding(12);

        var flow = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, Dock = DockStyle.Fill, WrapContents = false };
        flow.Controls.Add(new Label { Text = L.T("qr.hint"), AutoSize = true, MaximumSize = new Size(320, 0), ForeColor = Color.Black });
        var combo = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 300 };
        foreach (var u in uris) combo.Items.Add(u);
        var pic = new PictureBox { Size = new Size(300, 300), SizeMode = PictureBoxSizeMode.Zoom };
        combo.SelectedIndexChanged += (_, _) =>
        {
            pic.Image?.Dispose();
            using var gen = new QRCodeGenerator();
            using var data = gen.CreateQrCode((string)combo.SelectedItem!, QRCodeGenerator.ECCLevel.M);
            using var qr = new QRCode(data);
            pic.Image = qr.GetGraphic(8, Color.Black, Color.White, true);
        };
        if (uris.Count > 1) flow.Controls.Add(combo);
        flow.Controls.Add(pic);
        var lbl = new Label { AutoSize = true, ForeColor = Color.Black, Font = new Font(Font.FontFamily, 11, FontStyle.Bold) };
        combo.SelectedIndexChanged += (_, _) => lbl.Text = (string)combo.SelectedItem!;
        flow.Controls.Add(lbl);
        Controls.Add(flow);
        if (uris.Count > 0) combo.SelectedIndex = 0;
    }
}
