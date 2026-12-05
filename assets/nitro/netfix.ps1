# Orbit netfix: lower ping and fewer lag spikes on this PC's Wi-Fi. Run as admin (right-click > Run with PowerShell
# as administrator, or from an admin terminal: powershell -ExecutionPolicy Bypass -File netfix.ps1).
# Every change is recorded first in netfix-backup.json; netfix-undo.ps1 puts it all back.
# What it changes (all normal Windows settings, nothing hidden):
#   1. DNS on Wi-Fi -> 1.1.1.1 + 9.9.9.9 (your router's DNS took 1 s for some lookups and can't find your playit server)
#   2. Wi-Fi card: Roaming Aggressiveness -> Lowest (stops it scanning for other routers mid-game = lag spikes),
#      Packet Coalescing -> Off, MIMO Power Save -> No SMPS (stay awake), wake-on-LAN extras left alone
#   3. Wi-Fi power saving in the power plan -> Maximum Performance
#   4. Delivery Optimization (Windows Update uploading to other PCs) -> off
#   5. Flush the DNS cache
param([switch]$NoPause)   # Orbit runs it with -NoPause (no "press a key")
$ErrorActionPreference = 'Continue'
if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host 'Run this as administrator (right-click > Run as administrator).' -ForegroundColor Red; if (-not $NoPause) { pause }; exit 1
}
$here = Join-Path $env:USERPROFILE '.nitro'; New-Item -ItemType Directory -Force -Path $here | Out-Null
$nic = 'Wi-Fi'
function Ping-Report($label) {
    Write-Host "`n== $label ==" -ForegroundColor Cyan
    foreach ($h in '192.168.29.1', '1.1.1.1', '8.8.8.8') {
        $t = (Test-Connection $h -Count 20 -ErrorAction SilentlyContinue).ResponseTime
        if (-not $t) { Write-Host "$h  no reply"; continue }
        $avg = ($t | Measure-Object -Average).Average; $j = ($t | ForEach-Object { [math]::Abs($_ - $avg) } | Measure-Object -Average).Average
        Write-Host ("{0,-14} avg {1,5:N1} ms   max {2,4} ms   jitter {3:N1} ms   {4}/20 replies" -f $h, $avg, ($t | Measure-Object -Maximum).Maximum, $j, $t.Count)
    }
    $s = [Diagnostics.Stopwatch]::StartNew(); $ok = [bool](Resolve-DnsName 'nicely-vis.tun.ply.gg' -DnsOnly -ErrorAction SilentlyContinue); $s.Stop()
    Write-Host ("your server name lookup: {0} in {1} ms" -f ($(if ($ok) { 'found' } else { 'NOT FOUND' })), $s.ElapsedMilliseconds)
}
Ping-Report 'Before'

# ---- back up everything we touch
$adv = @{}
foreach ($p in 'Roaming Aggressiveness', 'Packet Coalescing', 'MIMO Power Save Mode') {
    $cur = Get-NetAdapterAdvancedProperty -Name $nic -DisplayName $p -ErrorAction SilentlyContinue
    if ($cur) { $adv[$p] = $cur.DisplayValue }
}
$doKey = 'HKLM:\SOFTWARE\Policies\Microsoft\Windows\DeliveryOptimization'
$backup = [ordered]@{
    dns = @((Get-DnsClientServerAddress -InterfaceAlias $nic -AddressFamily IPv4).ServerAddresses)
    adapter = $adv
    deliveryOptimization = (Get-ItemProperty $doKey -Name DODownloadMode -ErrorAction SilentlyContinue).DODownloadMode
    scheme = ((powercfg /getactivescheme) -replace '.*GUID: (\S+).*', '$1')
}
if (-not (Test-Path "$here\netfix-backup.json")) { $backup | ConvertTo-Json -Depth 4 | Set-Content "$here\netfix-backup.json" -Encoding UTF8 }
Write-Host "`nBacked up old settings to netfix-backup.json" -ForegroundColor DarkGray

# ---- 1. DNS
Set-DnsClientServerAddress -InterfaceAlias $nic -ServerAddresses '1.1.1.1', '9.9.9.9'
Write-Host 'DNS -> 1.1.1.1 + 9.9.9.9' -ForegroundColor Green

# ---- 2. Wi-Fi card (only values the card actually offers)
function Set-Adv($name, [string[]]$want) {
    $p = Get-NetAdapterAdvancedProperty -Name $nic -DisplayName $name -ErrorAction SilentlyContinue
    if (-not $p) { Write-Host "$name : not on this card, skipped"; return }
    $pick = $p.ValidDisplayValues | Where-Object { $v = $_; $want | Where-Object { $v -like $_ } } | Select-Object -First 1
    if (-not $pick) { Write-Host "$name : no matching value, left at $($p.DisplayValue)"; return }
    Set-NetAdapterAdvancedProperty -Name $nic -DisplayName $name -DisplayValue $pick -NoRestart
    Write-Host "$name -> $pick" -ForegroundColor Green
}
Set-Adv 'Roaming Aggressiveness' @('1.*Lowest*', '*Lowest*')
Set-Adv 'Packet Coalescing' @('Disabled')
Set-Adv 'MIMO Power Save Mode' @('No SMPS')

# ---- 3. Wi-Fi power saving: Maximum Performance (plugged in and on battery)
$sub = '19cbb8fa-5279-450e-9fac-8a3d5fedd0c1'; $set = '12bbebe6-58d6-4636-95bb-3217ef867c1a'
powercfg /setacvalueindex SCHEME_CURRENT $sub $set 0 | Out-Null
powercfg /setdcvalueindex SCHEME_CURRENT $sub $set 0 | Out-Null
powercfg /setactive SCHEME_CURRENT | Out-Null
Write-Host 'Wi-Fi power saving -> Maximum Performance' -ForegroundColor Green

# ---- 4. Delivery Optimization off (no uploading updates to other PCs)
New-Item $doKey -Force | Out-Null
Set-ItemProperty $doKey -Name DODownloadMode -Type DWord -Value 0
Write-Host 'Delivery Optimization (update sharing) -> off' -ForegroundColor Green

# ---- 5. restart the Wi-Fi card so the card settings apply, flush DNS
Write-Host 'Restarting Wi-Fi (a few seconds offline)...'
Restart-NetAdapter -Name $nic
$deadline = (Get-Date).AddSeconds(40)
while ((Get-Date) -lt $deadline -and -not (Test-Connection 1.1.1.1 -Count 1 -Quiet)) { Start-Sleep 2 }
Clear-DnsClientCache
Ping-Report 'After'
Write-Host "`nDone. To put everything back: run netfix-undo.ps1 as admin." -ForegroundColor Cyan
Write-Host 'Biggest remaining win: a LAN cable. Wi-Fi always adds a few ms and the odd spike.' -ForegroundColor Yellow
if (-not $NoPause) { pause }