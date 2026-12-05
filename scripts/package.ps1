# Installs Orbit to %LOCALAPPDATA%\Programs\Orbit as Orbit.exe (a renamed Electron runtime taken from
# the Clutch project, so nothing is downloaded) and puts an "Orbit" shortcut on the desktop.
param([switch]$Force)   # -Force: update the app files while Orbit runs (takes effect on its next start)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$electron = Join-Path $env:USERPROFILE 'Downloads\clutch\node_modules\electron\dist'
$dest = Join-Path $env:LOCALAPPDATA 'Programs\Orbit'

if (-not $Force -and (Get-Process Orbit -ErrorAction SilentlyContinue)) { throw 'Close Orbit before reinstalling (or pass -Force).' }
if (-not (Test-Path "$dest\Orbit.exe")) {
  robocopy $electron $dest /E /NFL /NDL /NJH /NJS /NP | Out-Null
  if ($LASTEXITCODE -ge 8) { throw "robocopy failed ($LASTEXITCODE)" }
  Rename-Item "$dest\electron.exe" 'Orbit.exe'
  Remove-Item "$dest\resources\default_app.asar" -ErrorAction SilentlyContinue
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
try { Copy-Item "$root\agent\stutter-agent.jar" "$app\agent\" -Force -ErrorAction Stop }
catch { Write-Warning 'agent jar is in use by a running game; it updates on the next install after the game closes.' }

$lnk = Join-Path ([Environment]::GetFolderPath('Desktop')) 'Orbit.lnk'
$sh = (New-Object -ComObject WScript.Shell).CreateShortcut($lnk)
$sh.TargetPath = "$dest\Orbit.exe"
$sh.WorkingDirectory = $dest
$sh.IconLocation = "$app\ui\orbit.ico"
$sh.Description = 'Orbit Minecraft launcher'
$sh.Save()
"installed to $dest; shortcut: $lnk"
