# Puts back everything netfix.ps1 changed, from netfix-backup.json. Run as admin.
param([switch]$NoPause)   # Orbit runs it with -NoPause (no "press a key")
if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host 'Run this as administrator.' -ForegroundColor Red; if (-not $NoPause) { pause }; exit 1
}
$here = Join-Path $env:USERPROFILE '.nitro'; New-Item -ItemType Directory -Force -Path $here | Out-Null
$f = "$here\netfix-backup.json"
if (-not (Test-Path $f)) { Write-Host 'No netfix-backup.json here: nothing to undo.'; if (-not $NoPause) { pause }; exit 1 }
$b = Get-Content $f -Raw | ConvertFrom-Json
$nic = 'Wi-Fi'
if ($b.dns -and $b.dns.Count -gt 0 -and $b.dns[0] -ne '192.168.29.1') { Set-DnsClientServerAddress -InterfaceAlias $nic -ServerAddresses $b.dns }
else { Set-DnsClientServerAddress -InterfaceAlias $nic -ResetServerAddresses }   # it was the router's (automatic)
Write-Host 'DNS restored'
foreach ($p in $b.adapter.PSObject.Properties) {
    Set-NetAdapterAdvancedProperty -Name $nic -DisplayName $p.Name -DisplayValue $p.Value -NoRestart -ErrorAction SilentlyContinue
    Write-Host "$($p.Name) -> $($p.Value)"
}
$doKey = 'HKLM:\SOFTWARE\Policies\Microsoft\Windows\DeliveryOptimization'
if ($null -eq $b.deliveryOptimization) { Remove-ItemProperty $doKey -Name DODownloadMode -ErrorAction SilentlyContinue } else { Set-ItemProperty $doKey -Name DODownloadMode -Type DWord -Value $b.deliveryOptimization }
Write-Host 'Delivery Optimization restored'
$sub = '19cbb8fa-5279-450e-9fac-8a3d5fedd0c1'; $set = '12bbebe6-58d6-4636-95bb-3217ef867c1a'
powercfg /setacvalueindex SCHEME_CURRENT $sub $set 0 | Out-Null   # Windows default when plugged in
powercfg /setdcvalueindex SCHEME_CURRENT $sub $set 2 | Out-Null   # Windows default on battery (medium saving)
powercfg /setactive SCHEME_CURRENT | Out-Null
Write-Host 'Wi-Fi power saving restored'
Restart-NetAdapter -Name $nic
Clear-DnsClientCache
Remove-Item $f
Write-Host 'All back to how it was.' -ForegroundColor Cyan
if (-not $NoPause) { pause }