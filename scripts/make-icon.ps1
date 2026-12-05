# Draws ui\orbit.png (256 px) and ui\orbit.ico (PNG-compressed icon): flat off-white planet,
# signal-orange orbit, near-black tile. Matches the launcher palette; no gradients.
Add-Type -AssemblyName System.Drawing
$root = Split-Path $PSScriptRoot -Parent
$S = 256
$bmp = New-Object System.Drawing.Bitmap $S, $S
$g = [System.Drawing.Graphics]::FromImage($bmp)
$g.SmoothingMode = 'AntiAlias'
$g.Clear([System.Drawing.Color]::Transparent)

$ink    = [System.Drawing.Color]::FromArgb(255, 17, 19, 19)
$paper  = [System.Drawing.Color]::FromArgb(255, 235, 232, 225)
$orange = [System.Drawing.Color]::FromArgb(255, 255, 91, 31)

$tile = New-Object System.Drawing.Drawing2D.GraphicsPath
$r = 40; $x = 6; $w = $S - 12
$tile.AddArc($x, $x, $r, $r, 180, 90); $tile.AddArc($x + $w - $r, $x, $r, $r, 270, 90)
$tile.AddArc($x + $w - $r, $x + $w - $r, $r, $r, 0, 90); $tile.AddArc($x, $x + $w - $r, $r, $r, 90, 90); $tile.CloseFigure()
$g.FillPath((New-Object System.Drawing.SolidBrush $ink), $tile)

$ring = New-Object System.Drawing.Pen $orange, 13
$gap = New-Object System.Drawing.Pen $ink, 27
$g.TranslateTransform(128, 128); $g.RotateTransform(-20)
$g.DrawArc($ring, -106, -34, 212, 68, 180, 180)          # far side of the orbit, behind the planet
$g.ResetTransform()

$g.FillEllipse((New-Object System.Drawing.SolidBrush $paper), 70, 70, 116, 116)

$g.TranslateTransform(128, 128); $g.RotateTransform(-20)
$g.DrawArc($gap, -106, -34, 212, 68, 12, 156)             # dark cut so the near side reads in front
$g.DrawArc($ring, -106, -34, 212, 68, 0, 180)
$g.FillEllipse((New-Object System.Drawing.SolidBrush $orange), 88, -22, 26, 26)   # moon
$g.ResetTransform()
$g.Dispose()

$png = Join-Path $root 'ui\orbit.png'
$bmp.Save($png, [System.Drawing.Imaging.ImageFormat]::Png)
$bmp.Dispose()

$data = [IO.File]::ReadAllBytes($png)
$ms = New-Object IO.MemoryStream
$bw = New-Object IO.BinaryWriter $ms
$bw.Write([UInt16]0); $bw.Write([UInt16]1); $bw.Write([UInt16]1)
$bw.Write([byte]0); $bw.Write([byte]0); $bw.Write([byte]0); $bw.Write([byte]0)
$bw.Write([UInt16]1); $bw.Write([UInt16]32); $bw.Write([UInt32]$data.Length); $bw.Write([UInt32]22)
$bw.Write($data); $bw.Flush()
[IO.File]::WriteAllBytes((Join-Path $root 'ui\orbit.ico'), $ms.ToArray())
"icon written"
