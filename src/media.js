// Music control in game (Spotify or any player that shows in Windows' media flyout), no login needed.
// While the game runs, a hidden Windows PowerShell reads the system media session (SMTC) twice a second and writes
// <DATA>/media.json; the agent's Now Playing module reads it and its keys write a command to <DATA>/media-cmd
// (toggle / next / prev), which this loop runs and deletes. Passed as -EncodedCommand: no script file for Smart App Control.
const { spawn } = require('child_process');
const path = require('path');
const fs = require('fs');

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
  $all = @($mgr.GetSessions())   # what is playing wins (a video over a paused Spotify), then Spotify, then Windows' pick
  $s = $all | Where-Object { [int]$_.GetPlaybackInfo().PlaybackStatus -eq 4 } | Sort-Object { $_.SourceAppUserModelId -notmatch 'Spotify' } | Select-Object -First 1
  if (-not $s) { $s = $all | Where-Object { $_.SourceAppUserModelId -match 'Spotify' } | Select-Object -First 1 }
  if (-not $s) { $s = $mgr.GetCurrentSession() }
  if (Test-Path -LiteralPath $cmdFile) {
    $c = (Get-Content -LiteralPath $cmdFile -Raw).Trim(); Remove-Item -LiteralPath $cmdFile -Force
    if ($s) { switch ($c) { 'toggle' { $null = Await ($s.TryTogglePlayPauseAsync()) ([bool]) } 'next' { $null = Await ($s.TrySkipNextAsync()) ([bool]) } 'prev' { $null = Await ($s.TrySkipPreviousAsync()) ([bool]) } } }
  }
  $j = '{}'
  if ($s) {
    $props = Await ($s.TryGetMediaPropertiesAsync()) $P   # not $p: PowerShell names ignore case, $p would overwrite the $P type
    $t = $s.GetTimelineProperties(); $st = [int]$s.GetPlaybackInfo().PlaybackStatus
    $pos = $t.Position.TotalSeconds
    if ($st -eq 4 -and $t.LastUpdatedTime.Year -gt 2000) { $pos += ([DateTimeOffset]::Now - $t.LastUpdatedTime).TotalSeconds }
    $j = (@{ title = [string]$props.Title; artist = [string]$props.Artist; app = [string]$s.SourceAppUserModelId; pos = [math]::Round($pos, 1); len = [math]::Round($t.EndTime.TotalSeconds, 1); playing = ($st -eq 4); at = [DateTimeOffset]::Now.ToUnixTimeMilliseconds() } | ConvertTo-Json -Compress)
  }
  [IO.File]::WriteAllText($out, $j)   # every loop: the fresh 'at' stamp tells the game the loop is alive
  Start-Sleep -Milliseconds 500
}`;

// ---- synced lyrics: when the song changes, look it up on LRCLIB (free, open lyrics database, no key) and write
// <DATA>/lyrics.txt: the title it is for, then "<seconds><TAB><line>" rows. The agent's Music module sings along.
/** "Artist - Song (Official Video) [4K]" from a video title, the channel as the artist otherwise. */
// Edits ("slowed + reverb", "sped up", nightcore...) play the same song at another speed: their lyrics are the
// original's, stretched to this length.
const EDIT = /\b(?:slowed|reverb(?:ed)?|sped\s*up|speed\s*up|nightcore|lo-?fi|8d(?:\s*audio)?|bass\s*boosted|daycore|super\s*slowed)\b/gi;
function guess(title, artist) {
  let t = String(title || ''), a = String(artist || '').replace(/\s*-\s*Topic$|VEVO$|\s*Official$/i, '').trim();
  const edit = EDIT.test(t); EDIT.lastIndex = 0;
  t = t.replace(/[([](?:[^)\]]*?(?:official|video|audio|lyrics?|visuali[sz]er|4k|hd|hq|mv|m\/v|live|remaster(?:ed)?|slowed|reverb|sped|lofi|lo-fi)[^)\]]*)[)\]]/gi, '')
    .replace(/\s*\|.*$/, '').replace(/\s+(?:ft\.?|feat\.?)\s.*$/i, '').replace(EDIT, '').replace(/[+&]\s*$|^\s*[+&]|\s[+&]\s(?=\s|$)/g, ' ')
    .replace(/\s{2,}/g, ' ').trim().replace(/[-–—+&,]+$/, '').trim();
  const dash = /^(.+?)\s+[-–—]\s+(.+)$/.exec(t);
  if (dash) { a = dash[1].trim(); t = dash[2].trim(); }
  const parts = t.split(/\s+(?:x|X|×)\s+/).map(s => s.trim()).filter(Boolean);   // mashups: "Kalyani x Majboor"
  return { title: parts[0] || t, artist: a, edit, parts };
}
/** LRC text -> [[seconds, line]], instrumental gaps kept as empty lines. */
function parseLrc(lrc) {
  const out = [];
  for (const row of String(lrc || '').split(/\r?\n/)) {
    const tags = [...row.matchAll(/\[(\d+):(\d+(?:\.\d+)?)\]/g)];
    const text = row.replace(/\[[^\]]*\]/g, '').trim();
    for (const m of tags) out.push([+m[1] * 60 + +m[2], text]);
  }
  return out.sort((x, y) => x[0] - y[0]);
}
async function lyrics(title, artist, len) {
  const g = guess(title, artist), UA = { 'User-Agent': 'Orbit launcher (https://github.com/nxtltxkiller/orbit)' };
  const get = async u => { const r = await fetch(u, { headers: UA, signal: AbortSignal.timeout(8000) }); return r.ok ? r.json() : null; };
  let hit = null;
  if (g.artist && !g.edit && g.parts.length < 2) {   // the exact match first (needs a real artist and the original length)
    const q = new URLSearchParams({ track_name: g.title, artist_name: g.artist });
    if (len > 0) q.set('duration', String(Math.round(len)));
    hit = await get('https://lrclib.net/api/get?' + q).catch(() => null);
  }
  // then searches: with the artist, then the title alone (on YouTube the "artist" is often just the uploader)
  for (const q of [...new Set([(g.artist + ' ' + g.title).trim(), g.title, ...g.parts.slice(1)])]) {
    if (hit && hit.syncedLyrics) break;
    const list = (await get('https://lrclib.net/api/search?' + new URLSearchParams({ q })).catch(() => null) || []).filter(x => x.syncedLyrics);
    const want = g.edit ? len * 0.8 : len;   // an edit runs ~20% slower than the original (and never shorter than a snippet)
    const off = x => Math.abs((x.duration || 0) - want) + ((x.duration || 0) < 90 ? 1e6 : 0);
    hit = list.sort((x, y) => (want ? off(x) - off(y) : 0))[0] || null;
  }
  if (!hit || !hit.syncedLyrics) return [];
  const rows = parseLrc(hit.syncedLyrics), k = g.edit && g.parts.length < 2 && hit.duration > 0 && len > 0 ? len / hit.duration : 1;   // mashups are cut up: no stretch
  return k === 1 || k < 0.5 || k > 2 ? rows : rows.map(([t, line]) => [t * k, line]);   // slowed / sped up: stretch the timing
}
const { roman } = require('./roman');   // Hindi / Punjabi lyrics in Roman letters
let lyricTimer = null, lastSong = '';
function watchLyrics(dataDir) {
  const src = path.join(dataDir, 'media.json'), out = path.join(dataDir, 'lyrics.txt');
  lyricTimer = setInterval(async () => {
    let m; try { m = JSON.parse(fs.readFileSync(src, 'utf8')); } catch { return; }
    if (!m.title) return;
    const song = m.title + '\u0001' + (m.artist || '');
    if (song === lastSong) return;
    lastSong = song;
    let rows = [];
    try { rows = await lyrics(m.title, m.artist, m.len || 0); } catch {}
    if (song !== lastSong) return;   // skipped again meanwhile
    try { fs.writeFileSync(out, [m.title.replace(/\s+/g, ' '), ...rows.map(([t, s]) => t.toFixed(2) + '\t' + roman(s).replace(/\s+/g, ' '))].join('\n')); } catch {}
  }, 1000);
}

let proc = null;
function start(dataDir) {
  if (proc || process.platform !== 'win32') return;
  if (!lyricTimer) watchLyrics(dataDir);
  const script = PS(path.join(dataDir, 'media.json'), path.join(dataDir, 'media-cmd'), process.pid);
  proc = spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', Buffer.from(script, 'utf16le').toString('base64')],
    { windowsHide: true, stdio: 'ignore' });
  proc.on('exit', () => { proc = null; });
  proc.on('error', () => { proc = null; });
}
function stop() { if (proc) { try { proc.kill(); } catch {} proc = null; } clearInterval(lyricTimer); lyricTimer = null; lastSong = ''; }
module.exports = { start, stop, guess, parseLrc, lyrics };

if (require.main === module && process.argv[2] === 'check') {   // node src/media.js check: the lyric parsing, offline
  const assert = require('assert');
  const g1 = guess('Daft Punk - Get Lucky (Official Audio) ft. Pharrell', 'DaftPunkVEVO'); assert.equal(g1.title, 'Get Lucky'); assert.equal(g1.artist, 'Daft Punk'); assert.equal(g1.edit, false);
  const g2 = guess('Blinding Lights', 'The Weeknd'); assert.equal(g2.title, 'Blinding Lights'); assert.equal(g2.artist, 'The Weeknd');
  const g3 = guess('Kalyani x Majboor Slowed + Reverb', 'Anvi Holic'); assert.equal(g3.title, 'Kalyani'); assert.equal(g3.edit, true); assert.deepEqual(g3.parts, ['Kalyani', 'Majboor']);
  const g4 = guess('Tum Hi Ho (Slowed + Reverb) | Lofi', 'x'); assert.equal(g4.title, 'Tum Hi Ho'); assert.equal(g4.edit, true);
  assert.deepEqual(parseLrc('[00:01.50]Hello\n[01:02.00][00:03.00]Again\n[00:05.00]'), [[1.5, 'Hello'], [3, 'Again'], [5, ''], [62, 'Again']]);
  console.log('media self-check ok');
} else if (require.main === module) {   // node src/media.js <dir>: run the loop for a manual check
  start(process.argv[2] || '.');
  setTimeout(() => { stop(); process.exit(0); }, 6000);
}
