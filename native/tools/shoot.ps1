# Screenshot one page of a native Orbit build without taking focus.
# powershell -File tools\shoot.ps1 -Exe <orbit.exe> -Page <id> -Out <png> [-Wait 4] [-Env "KEY=VAL;KEY2=VAL"]
param([string]$Exe, [string]$Page, [string]$Out, [int]$Wait = 4, [string]$Env = "")
$env:ORBIT_NO_FOCUS = '1'; $env:ORBIT_OFFSCREEN = '1'; $env:ORBIT_PAGE = $Page
foreach ($kv in ($Env -split ';' | Where-Object { $_ })) { $k, $v = $kv -split '=', 2; Set-Item "env:$k" $v }
$env:ORBIT_SHOT = $Out; $env:ORBIT_SHOT_AT = "$Wait"   # the window saves its own picture: off-screen windows are blank to other tools
Remove-Item $Out -ErrorAction SilentlyContinue
$p = Start-Process $Exe -PassThru
$p.PriorityClass = 'BelowNormal'
if (-not $p.WaitForExit(($Wait + 15) * 1000)) { Stop-Process -Id $p.Id -Force; Write-Host "no picture of $Page" }
