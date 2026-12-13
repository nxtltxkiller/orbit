# Screenshot one page of a native Orbit build without taking focus.
# powershell -File tools\shoot.ps1 -Exe <orbit.exe> -Page <id> -Out <png> [-Wait 4] [-Env "KEY=VAL;KEY2=VAL"]
param([string]$Exe, [string]$Page, [string]$Out, [int]$Wait = 4, [string]$Env = "")
$env:ORBIT_NO_FOCUS = '1'; $env:ORBIT_OFFSCREEN = '1'; $env:ORBIT_PAGE = $Page
foreach ($kv in ($Env -split ';' | Where-Object { $_ })) { $k, $v = $kv -split '=', 2; Set-Item "env:$k" $v }
$p = Start-Process $Exe -PassThru
Start-Sleep $Wait
& (Join-Path $PSScriptRoot 'shot.ps1') -ProcId $p.Id -Out $Out
Stop-Process -Id $p.Id -Force
