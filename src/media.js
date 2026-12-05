// Music control in game (Spotify or any player that shows in Windows' media flyout), no login needed.
// While the game runs, a hidden Windows PowerShell reads the system media session (SMTC) twice a second and writes
// <DATA>/media.json; the agent's Now Playing module reads it and its keys write a command to <DATA>/media-cmd
// (toggle / next / prev), which this loop runs and deletes. Passed as -EncodedCommand: no script file for Smart App Control.
const { spawn } = require('child_process');
const path = require('path');

const PS = (out, cmd, parent) => `
$ErrorActionPreference = 'SilentlyContinue'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation\`1' })[0]
function Await($op, [Type]$t) { $task = $asTask.MakeGenericMethod($t).Invoke($null, @($op)); $null = $task.Wait(3000); $task.Result }
$M = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager,Windows.Media.Control,ContentType=WindowsRuntime]
$P = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties,Windows.Media.Control,ContentType=WindowsRuntime]
$mgr = Await ($M::RequestAsync()) $M
$out = '${out.replace(/'/g, "''")}'; $cmdFile = '${cmd.replace(/'/g, "''")}'
while (Get-Process -Id ${parent}) {   # ends with the launcher, even if it crashed
  $s = @($mgr.GetSessions()) | Where-Object { $_.SourceAppUserModelId -match 'Spotify' } | Select-Object -First 1
  if (-not $s) { $s = $mgr.GetCurrentSession() }
  if (Test-Path -LiteralPath $cmdFile) {
    $c = (Get-Content -LiteralPath $cmdFile -Raw).Trim(); Remove-Item -LiteralPath $cmdFile -Force
    if ($s) { switch ($c) { 'toggle' { $null = Await ($s.TryTogglePlayPauseAsync()) ([bool]) } 'next' { $null = Await ($s.TrySkipNextAsync()) ([bool]) } 'prev' { $null = Await ($s.TrySkipPreviousAsync()) ([bool]) } } }
  }
  $j = '{}'
  if ($s) {
    $props = Await ($s.TryGetMediaPropertiesAsync()) $P;   # not $p: PowerShell names ignore case, $p would overwrite the $P type $t = $s.GetTimelineProperties(); $st = [int]$s.GetPlaybackInfo().PlaybackStatus
    $pos = $t.Position.TotalSeconds
    if ($st -eq 4 -and $t.LastUpdatedTime.Year -gt 2000) { $pos += ([DateTimeOffset]::Now - $t.LastUpdatedTime).TotalSeconds }
    $j = (@{ title = [string]$props.Title; artist = [string]$props.Artist; app = [string]$s.SourceAppUserModelId; pos = [math]::Round($pos, 1); len = [math]::Round($t.EndTime.TotalSeconds, 1); playing = ($st -eq 4); at = [DateTimeOffset]::Now.ToUnixTimeMilliseconds() } | ConvertTo-Json -Compress)
  }
  [IO.File]::WriteAllText($out, $j)   # every loop: the fresh 'at' stamp tells the game the loop is alive
  Start-Sleep -Milliseconds 500
}`;

let proc = null;
function start(dataDir) {
  if (proc || process.platform !== 'win32') return;
  const script = PS(path.join(dataDir, 'media.json'), path.join(dataDir, 'media-cmd'), process.pid);
  proc = spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', Buffer.from(script, 'utf16le').toString('base64')],
    { windowsHide: true, stdio: 'ignore' });
  proc.on('exit', () => { proc = null; });
  proc.on('error', () => { proc = null; });
}
function stop() { if (proc) { try { proc.kill(); } catch {} proc = null; } }
module.exports = { start, stop };

if (require.main === module) {   // node src/media.js <dir>: run the loop for a manual check
  start(process.argv[2] || '.');
  setTimeout(() => { stop(); process.exit(0); }, 6000);
}
