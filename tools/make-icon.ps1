# Рисует собственную иконку AudioRed и сохраняет pc/AudioRed.Server/app.ico (PNG внутри ICO).
# Запуск: powershell -ExecutionPolicy Bypass -File tools\make-icon.ps1
Add-Type -AssemblyName System.Drawing
$ErrorActionPreference = 'Stop'

function New-AppBitmap([int]$size) {
    $bmp = New-Object System.Drawing.Bitmap $size, $size
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = 'AntiAlias'
    $g.Clear([System.Drawing.Color]::Transparent)
    $s = [single]$size
    $rad = $s * 0.22; $d = $rad * 2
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
    $white = [System.Drawing.Brushes]::White
    $pts = [System.Drawing.PointF[]]@(
        (New-Object System.Drawing.PointF ($s*0.18), ($s*0.40)), (New-Object System.Drawing.PointF ($s*0.32), ($s*0.40)),
        (New-Object System.Drawing.PointF ($s*0.50), ($s*0.24)), (New-Object System.Drawing.PointF ($s*0.50), ($s*0.76)),
        (New-Object System.Drawing.PointF ($s*0.32), ($s*0.60)), (New-Object System.Drawing.PointF ($s*0.18), ($s*0.60)))
    $g.FillPolygon($white, $pts)
    $pen = New-Object System.Drawing.Pen ([System.Drawing.Color]::White), ([Math]::Max(1.2, $s * 0.07))
    $pen.StartCap = 'Round'; $pen.EndCap = 'Round'
    $g.DrawArc($pen, $s*0.44, $s*0.34, $s*0.20, $s*0.32, -50, 100)
    if ($size -ge 20) { $g.DrawArc($pen, $s*0.42, $s*0.22, $s*0.38, $s*0.56, -50, 100) }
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

$out = Join-Path $PSScriptRoot '..\pc\AudioRed.Server\app.ico'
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
