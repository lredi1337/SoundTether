# Рисует собственную иконку SoundTether и сохраняет pc/SoundTether.Server/app.ico (PNG внутри ICO).
# Запуск: powershell -ExecutionPolicy Bypass -File tools\make-icon.ps1
Add-Type -AssemblyName System.Drawing
$ErrorActionPreference = 'Stop'

function New-AppBitmap([int]$size) {
    $bmp = New-Object System.Drawing.Bitmap $size, $size
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = 'AntiAlias'
    $g.Clear([System.Drawing.Color]::Transparent)
    $s = [single]$size
    $rad = $s * 0.24; $d = $rad * 2
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $r = New-Object System.Drawing.RectangleF 0.5, 0.5, ($s - 1), ($s - 1)
    $p.AddArc($r.X, $r.Y, $d, $d, 180, 90)
    $p.AddArc($r.Right - $d, $r.Y, $d, $d, 270, 90)
    $p.AddArc($r.Right - $d, $r.Bottom - $d, $d, $d, 0, 90)
    $p.AddArc($r.X, $r.Bottom - $d, $d, $d, 90, 90)
    $p.CloseFigure()
    $br = New-Object System.Drawing.Drawing2D.LinearGradientBrush ((New-Object System.Drawing.RectangleF 0, 0, $s, $s)),
        ([System.Drawing.Color]::FromArgb(239, 83, 80)), ([System.Drawing.Color]::FromArgb(183, 28, 28)), 45.0
    $g.FillPath($br, $p)
    # Логотип «Связь»: провод между двумя устройствами с плавной звуковой волной. Сетка 100×100.
    $k = $s / 100.0
    $white = [System.Drawing.Brushes]::White
    $rd = 7.5 * $k
    $g.FillEllipse($white, (20 * $k - $rd), (50 * $k - $rd), (2 * $rd), (2 * $rd))
    $g.FillEllipse($white, (80 * $k - $rd), (50 * $k - $rd), (2 * $rd), (2 * $rd))
    $pen = New-Object System.Drawing.Pen ([System.Drawing.Color]::White), ([Math]::Max(1.5, 6.5 * $k))
    $pen.StartCap = 'Round'; $pen.EndCap = 'Round'; $pen.LineJoin = 'Round'
    $w = New-Object System.Drawing.Drawing2D.GraphicsPath
    $w.AddLine(20*$k, 50*$k, 31*$k, 50*$k)
    $w.AddBezier(31*$k, 50*$k, 37*$k, 50*$k, 37*$k, 36*$k, 43*$k, 36*$k)
    $w.AddBezier(43*$k, 36*$k, 50*$k, 36*$k, 50*$k, 64*$k, 57*$k, 64*$k)
    $w.AddBezier(57*$k, 64*$k, 63*$k, 64*$k, 63*$k, 50*$k, 69*$k, 50*$k)
    $w.AddLine(69*$k, 50*$k, 80*$k, 50*$k)
    $g.DrawPath($pen, $w)
    $g.Dispose()
    return $bmp
}

$sizes = 16, 24, 32, 48, 64, 128, 256
$pngs = foreach ($sz in $sizes) {
    $b = New-AppBitmap $sz
    $ms = New-Object System.IO.MemoryStream
    $b.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
    $b.Dispose()
    , $ms.ToArray()
}

$out = Join-Path $PSScriptRoot '..\pc\SoundTether.Server\app.ico'
$fs = [System.IO.File]::Create($out)
$w = New-Object System.IO.BinaryWriter $fs
$w.Write([uint16]0); $w.Write([uint16]1); $w.Write([uint16]$sizes.Count)
$offset = 6 + 16 * $sizes.Count
for ($i = 0; $i -lt $sizes.Count; $i++) {
    $sz = $sizes[$i]; $len = $pngs[$i].Length
    $w.Write([byte]($(if ($sz -ge 256) { 0 } else { $sz })))
    $w.Write([byte]($(if ($sz -ge 256) { 0 } else { $sz })))
    $w.Write([byte]0); $w.Write([byte]0)
    $w.Write([uint16]1); $w.Write([uint16]32)
    $w.Write([uint32]$len); $w.Write([uint32]$offset)
    $offset += $len
}
foreach ($png in $pngs) { $w.Write($png) }
$w.Close()
Write-Host "Saved $out"
