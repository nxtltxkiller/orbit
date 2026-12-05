'use strict';
// Game booster: finds background apps using RAM, CPU or GPU before a launch, and closes only the
// ones the player ticks. Windows itself, security software, drivers, audio, Orbit, the game and the
// shells/assistants running it are never offered. Closing is polite first (like clicking X), then
// forced for apps that ignore it (tray apps have no window to close).
const { execFile } = require('child_process');
const os = require('os');

// Never offered: the OS, security, drivers and hardware helpers, input/audio, and our own stack.
const PROTECTED = new Set([
  'system', 'idle', 'registry', 'smss', 'csrss', 'wininit', 'winlogon', 'services', 'lsass', 'lsaiso', 'svchost', 'dwm', 'explorer',
  'fontdrvhost', 'sihost', 'ctfmon', 'runtimebroker', 'searchhost', 'searchindexer', 'startmenuexperiencehost', 'shellexperiencehost',
  'textinputhost', 'conhost', 'dllhost', 'audiodg', 'spoolsv', 'taskhostw', 'taskmgr', 'wmiprvse', 'sgrmbroker', 'wudfhost',
  'memcompression', 'secure system', 'securityhealthservice', 'securityhealthsystray', 'msmpeng', 'nissrv', 'mpdefendercoreservice',
  'smartscreen', 'microsoftsecurityapp', 'applicationframehost', 'systemsettings', 'lockapp', 'useroobebroker', 'backgroundtaskhost', 'widgets', 'phoneexperiencehost',
  'crossdeviceservice', 'unsecapp', 'dashost', 'wlanext', 'igfxem', 'rtkaudiouniversalservice', 'rtkauduservice64', 'nvcontainer',
  'amdrsserv', 'amdrssrcext', 'atieclxx', 'atiesrxx', 'amdfendrsr', 'amdfendr', 'amdow', 'radeonsoftware', 'cncmd',
  'orbit', 'javaw', 'java', 'electron', 'node', 'claude', 'powershell', 'pwsh', 'cmd', 'windowsterminal', 'openconsole',
]);
// Anti-cheat and the Riot Client (sign-in + Vanguard) are never offered: closing them stops games starting.
const isProtected = n => PROTECTED.has(n) || /^(norton|ns|nll|symantec|gen|avast|avg|mcafee|bitdefender|kaspersky|eset|malwarebytes)/i.test(n)
  || /^(riot ?client|riotclient|vgc|vgtray|vgk|easyanticheat|eacservice|beservice|battleye|bedaisy|ace-|sgua|crossfire)/i.test(n);
// The launcher the game you're starting goes through is never offered either (Steam games need Steam, Epic games need Epic).
const VIA = { Steam: /^steam/i, Epic: /^(epicgameslauncher|epiconlineservices|eosoverlay)/i, 'Microsoft Store': /^(gamingservices|xboxpcapp)/i };

// Known to eat resources and useless while you play: pre-ticked.
const RECOMMENDED = new Map(Object.entries({
  ollama: 'Local AI models: can hold gigabytes of RAM and VRAM.', 'ollama app': 'Local AI models: can hold gigabytes of RAM and VRAM.',
  overwolf: 'Injects an overlay into games; caused freezes on this setup.', owbrowser: 'Overwolf overlay.',
  'lunar client': 'Its Overwolf host injects into every Minecraft, Orbit\'s included.',
  rainmeter: 'Desktop widgets redrawing all the time.', lgosc: 'Monitor helper that hooks the mouse.', onscreencontrol: 'Monitor helper that hooks the mouse.',
  onedrive: 'Syncs files in the background (disk and network).', teams: 'Heavy chat app.', 'ms-teams': 'Heavy chat app.',
  epicgameslauncher: 'Game launcher, idle but heavy.', steamwebhelper: 'Steam\'s built-in browser.', gamebar: 'Xbox Game Bar.',
  robloxplayerbeta: 'Another game.', robloxcrashhandler: 'Roblox helper.', oscapplicationmanager: 'LG OnScreen Control: hooks the mouse.',
  eosoverlayrenderer: 'Epic overlay: hooks into games.', 'eosoverlayrenderer-win64-shipping': 'Epic overlay: hooks into games.', epiconlineservicesuserhelper: 'Epic background helper.', adobe: 'Adobe background services.', creative_cloud: 'Adobe background services.',
}));
// Shown but left unticked: you probably want these.
const KEEP_BY_DEFAULT = /^(discord|brave|chrome|msedge|firefox|opera|spotify|obs64|playitd|playit|steam|medal|clutch)/i;
// Mouse/keyboard/headset software: closing it can reset DPI, polling rate or lighting. Unticked, with a note.
const PERIPHERAL = /^(razer|rzsynapse|lghub|logi|steelseries|corsair|icue|wooting|glorious|vxe|atk|mchose|pulsar|lamzu|zowie|endgame|finalmouse|hyperx|ngenuity|jabra|roccat|swarm|armourycrate)/i;

const ps = script => new Promise(resolve => {
  execFile('powershell', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', script], { windowsHide: true, timeout: 30000, maxBuffer: 8 << 20 },
    (err, out) => resolve(err ? '' : String(out)));
});

/** Background apps worth closing: [{ name, title, ramMb, cpu, gpu, count, why, recommended }]. */
async function scan(via) {
  if (os.platform() !== 'win32') return [];
  // CPU over 1.5 s from process times; GPU from the GPU Engine counters; RAM = private working set.
  const out = await ps(`
    $me = (Get-Process -Id $PID).SessionId
    $a = @{}; Get-Process | Where-Object { $_.SessionId -eq $me } | ForEach-Object { $a[$_.Id] = $_.TotalProcessorTime.TotalMilliseconds }
    Start-Sleep -Milliseconds 1500
    $gpu = @{}
    try { (Get-Counter '\\GPU Engine(*)\\Utilization Percentage' -ErrorAction Stop).CounterSamples | ForEach-Object { if ($_.InstanceName -match 'pid_(\\d+)_') { $gpu[[int]$matches[1]] += $_.CookedValue } } } catch {}
    $cores = [Environment]::ProcessorCount
    Get-Process | Where-Object { $_.SessionId -eq $me } | ForEach-Object {
      $cpu = if ($a.ContainsKey($_.Id)) { ($_.TotalProcessorTime.TotalMilliseconds - $a[$_.Id]) / 15 / $cores } else { 0 }
      [pscustomobject]@{ n = $_.ProcessName; t = $_.MainWindowTitle; w = [bool]$_.MainWindowHandle.ToInt64(); d = $_.Description; r = [math]::Round($_.WorkingSet64 / 1MB); c = [math]::Round($cpu, 1); g = [math]::Round([double]$gpu[$_.Id], 1) }
    } | ConvertTo-Json -Compress`);
  let rows = [];
  try { rows = JSON.parse(out || '[]'); } catch { return []; }
  const groups = new Map();
  for (const r of [].concat(rows)) {
    const key = String(r.n || '').toLowerCase();
    if (!key || isProtected(key) || (VIA[via] && VIA[via].test(key))) continue;
    const g = groups.get(key) || { name: r.n, title: '', ramMb: 0, cpu: 0, gpu: 0, count: 0, window: false };
    g.ramMb += r.r || 0; g.cpu += r.c || 0; g.gpu += r.g || 0; g.count++; g.window = g.window || !!r.w;
    if (!g.title) g.title = r.d || r.t || '';
    groups.set(key, g);
  }
  // Everything that uses something is listed. Ticked for you: known junk, and hidden background apps
  // with real RAM/CPU/GPU use. Left unticked: things you likely want, and peripheral software.
  const list = [];
  for (const [key, g] of groups) {
    const known = RECOMMENDED.get(key) || [...RECOMMENDED].find(([k]) => key.startsWith(k))?.[1];
    if (!known && g.ramMb < 25 && g.cpu < 0.3 && g.gpu < 0.3) continue;
    const peripheral = PERIPHERAL.test(key), keep = KEEP_BY_DEFAULT.test(key);
    const hiddenHeavy = !g.window && (g.ramMb >= 150 || g.cpu >= 2 || g.gpu >= 2);
    list.push({ ...g, cpu: +g.cpu.toFixed(1), gpu: +g.gpu.toFixed(1),
      why: peripheral ? 'Mouse/keyboard software: closing it can reset your DPI, polling rate or lighting.' : known || (g.window ? 'Open app.' : 'Runs in the background.'),
      recommended: !peripheral && !keep && (!!known || hiddenHeavy) });
  }
  const cost = x => x.ramMb + x.cpu * 50 + x.gpu * 50;
  return list.sort((a, b) => (b.recommended - a.recommended) || cost(b) - cost(a)).slice(0, 30);
}

/** Closes the named apps: politely, then by force after 3 s. Returns how much RAM came back. */
async function close(names, before) {
  const safe = names.filter(n => typeof n === 'string' && /^[\w .()+-]+$/.test(n) && !isProtected(n.toLowerCase()));
  if (!safe.length) return { closed: [], freedMb: 0 };
  const list = safe.map(n => `'${n.replace(/'/g, "''")}'`).join(',');
  await ps(`foreach ($n in @(${list})) { Get-Process -Name $n -ErrorAction SilentlyContinue | ForEach-Object { [void]$_.CloseMainWindow() } }
    Start-Sleep -Seconds 3
    foreach ($n in @(${list})) { Get-Process -Name $n -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue }`);
  const freedMb = (before || []).filter(b => safe.includes(b.name)).reduce((a, b) => a + b.ramMb, 0);
  return { closed: safe, freedMb };
}

module.exports = { scan, close };
