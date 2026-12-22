# Installs Orbit to %LOCALAPPDATA%\Programs\Orbit and puts an "Orbit" shortcut on the desktop.
# Orbit runs on node.exe (the official, OpenJS-signed Node, copied from this PC's Node install) with its window in
# Edge's app mode (src\host), so Smart App Control lets it start; the shortcut runs it hidden through conhost.
param([switch]$Force)   # -Force: update the app files while Orbit runs (takes effect on its next start)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$dest = Join-Path $env:LOCALAPPDATA 'Programs\Orbit'

if (-not $Force -and (Get-CimInstance Win32_Process -Filter "Name='node.exe'" | Where-Object { $_.CommandLine -like '*host\start.js*' })) { throw 'Close Orbit before reinstalling (or pass -Force).' }
New-Item -ItemType Directory $dest -Force | Out-Null
$node = (Get-Command node -ErrorAction Stop).Source
if ((Get-AuthenticodeSignature $node).Status -ne 'Valid') { throw "$node is not signed: install Node from nodejs.org" }
if (-not (Test-Path "$dest\node.exe") -or (Get-Item "$dest\node.exe").VersionInfo.FileVersion -ne (Get-Item $node).VersionInfo.FileVersion) {
  try { Copy-Item $node "$dest\node.exe" -Force } catch { Write-Warning 'node.exe is in use (Orbit is running): it updates on the next install.' }
}

# Mirror each folder instead of wiping the app first: a running game keeps the agent jar open, and a
# wipe that fails half-way would leave Orbit broken.
$app = Join-Path $dest 'resources\app'
New-Item -ItemType Directory "$app\agent" -Force | Out-Null
Copy-Item "$root\package.json" $app -Force
foreach ($d in 'src', 'ui', 'assets', 'ai') {   # assets: fonts, skins, capes, the AI arena; ai: the bot's trainer
  robocopy "$root\$d" "$app\$d" /MIR /XF dev-mock.js /XD dev-tex /NFL /NDL /NJH /NJS /NP | Out-Null   # dev-mock/dev-tex: browser preview only
  if ($LASTEXITCODE -ge 8) { throw "robocopy $d failed ($LASTEXITCODE)" }
}
New-Item -ItemType Directory "$app\bin" -Force | Out-Null   # bin: the Orbit Clips helper (native Orbit's exe)
try { Copy-Item "$root\bin\orbit-clips.exe" "$app\bin\" -Force -ErrorAction Stop } catch { Write-Warning 'orbit-clips.exe is in use; it updates on the next install after Orbit closes.' }
try { Copy-Item "$root\agent\stutter-agent.jar", "$root\agent\pocket-phone.jar", "$root\agent\orbit-vulkan.jar", "$root\agent\orbit-crowd.jar" "$app\agent\" -Force -ErrorAction Stop }
catch { Write-Warning 'agent jar is in use by a running game; it updates on the next install after the game closes.' }

$lnk = Join-Path ([Environment]::GetFolderPath('Desktop')) 'Orbit.lnk'
$sh = (New-Object -ComObject WScript.Shell).CreateShortcut($lnk)
$sh.TargetPath = "$env:SystemRoot\System32\conhost.exe"
$sh.Arguments = "--headless `"$dest\node.exe`" --use-system-ca `"$app\src\host\start.js`" --hidden"
$sh.WorkingDirectory = $dest
$sh.IconLocation = "$app\ui\orbit.ico"
$sh.Description = 'Orbit Minecraft launcher'
$sh.Save()
"installed to $dest; shortcut: $lnk"
