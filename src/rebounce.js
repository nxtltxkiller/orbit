'use strict';
// LiquidRebounce: the booster page's live side. Measuring (ping, DNS speed, public IP, games) runs freely;
// anything that changes the PC (DNS servers, renewing the connection, WARP, game priority) only runs when
// the player clicks it. Tweaks themselves stay in nitro.js (one engine, one undo file).
const fs = require('fs');
const os = require('os');
const path = require('path');
const net = require('net');
const dns = require('dns');
const { execFile } = require('child_process');
const nitro = require('./nitro');

const CONF = path.join(os.homedir(), '.orbit', 'rebounce.json');
const WARP = path.join(process.env.ProgramFiles || 'C:\\Program Files', 'Cloudflare', 'Cloudflare WARP', 'warp-cli.exe');
const PS = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'WindowsPowerShell', 'v1.0', 'powershell.exe');
const q = s => "'" + String(s).replace(/'/g, "''") + "'";
let conf = { autoPriority: false };
try { Object.assign(conf, JSON.parse(fs.readFileSync(CONF, 'utf8'))); } catch {}
const saveConf = () => { try { fs.mkdirSync(path.dirname(CONF), { recursive: true }); fs.writeFileSync(CONF, JSON.stringify(conf)); } catch {} };

const run = (exe, args, timeout = 20000) => new Promise(r => execFile(exe, args, { windowsHide: true, timeout, maxBuffer: 16 << 20 },
  (e, out, err) => r({ code: e ? (typeof e.code === 'number' ? e.code : 1) : 0, out: String(out || ''), err: String(err || '') })));
const psOut = async script => (await run(PS, ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', script])).out.trim();

// Processes that mean a game is running (Auto priority raises these to High).
const GAME_EXE = new Set(['javaw.exe', 'minecraft.windows.exe', 'robloxplayerbeta.exe', 'valorant-win64-shipping.exe', 'cs2.exe',
  'fortniteclient-win64-shipping.exe', 'r5apex.exe', 'r5apex_dx12.exe', 'leagueoflegends.exe', 'overwatch.exe', 'gta5.exe', 'gta5_enhanced.exe',
  'rocketleague.exe', 'eldenring.exe', 'cod.exe', 'destiny2.exe', 'rainbowsix.exe', 'dota2.exe', 'marvel-win64-shipping.exe', 'deadlock.exe',
  'thefinals.exe', 'tslgame.exe', 'genshinimpact.exe', 'starrail.exe']);

// ---------- ping: TCP connect time (works without admin, and through the same path a game uses) ----------
function connectMs(ip, port, timeout = 2000) {
  return new Promise(res => {
    const t0 = process.hrtime.bigint(), s = net.connect({ host: ip, port });
    let done = false;
    const end = v => { if (!done) { done = true; s.destroy(); res(v); } };
    s.setTimeout(timeout, () => end(null));
    s.once('connect', () => end(Number(process.hrtime.bigint() - t0) / 1e6));
    s.once('error', () => end(null));
  });
}
const lookup = host => (net.isIP(host) ? Promise.resolve(host) : dns.promises.lookup(host, { family: 4 }).then(r => r.address));
async function latency(targets, samples = 8) {
  const out = [];
  for (const t of (targets || []).slice(0, 8)) {
    const host = String(t.host || '').trim(), port = Math.max(1, Math.min(65535, +t.port || 443));
    if (!/^[\w.-]+$/.test(host)) { out.push({ ...t, error: 'bad address' }); continue; }
    let ip; try { ip = await lookup(host); } catch { out.push({ ...t, error: 'name not found' }); continue; }
    const ms = [];
    for (let i = 0; i < samples; i++) { ms.push(await connectMs(ip, port)); await new Promise(r => setTimeout(r, 120)); }
    const ok = ms.filter(v => v != null);
    const jitter = ok.length > 1 ? ok.slice(1).reduce((a, v, i) => a + Math.abs(v - ok[i]), 0) / (ok.length - 1) : 0;
    out.push({ ...t, ip, samples: ms.map(v => (v == null ? null : Math.round(v * 10) / 10)),
      min: ok.length ? Math.round(Math.min(...ok)) : null, avg: ok.length ? Math.round(ok.reduce((a, b) => a + b, 0) / ok.length) : null,
      jitter: Math.round(jitter * 10) / 10, loss: Math.round(((ms.length - ok.length) / ms.length) * 100) });
  }
  return out;
}

// ---------- DNS: which server answers fastest from here, and switching to it ----------
const DNS = [['Cloudflare', '1.1.1.1', '1.0.0.1'], ['Google', '8.8.8.8', '8.8.4.4'], ['Quad9', '9.9.9.9', '149.112.112.112'],
  ['AdGuard (blocks ads)', '94.140.14.14', '94.140.15.15'], ['OpenDNS', '208.67.222.222', '208.67.220.220']];
const NAMES = ['mc.hypixel.net', 'discord.com', 'api.minecraftservices.com', 'store.steampowered.com', 'youtube.com', 'riotgames.com'];
const ADAPTER = '(Get-NetRoute -DestinationPrefix 0.0.0.0/0 | Sort-Object RouteMetric, InterfaceMetric | Select-Object -First 1).InterfaceIndex';
async function currentDns() {
  const r = await psOut(`$i = ${ADAPTER}; $a = Get-NetAdapter -InterfaceIndex $i; $s = (Get-DnsClientServerAddress -AddressFamily IPv4 -InterfaceIndex $i).ServerAddresses -join ','; "$i|$($a.Name)|$s"`);
  const [ifIndex, name, servers] = r.split('|');
  return { ifIndex: +ifIndex || null, adapter: name || '', servers: (servers || '').split(',').filter(Boolean) };
}
async function timeServer(ip) {
  const r = new dns.promises.Resolver({ timeout: 1500, tries: 1 });
  r.setServers([ip]);
  const times = [];
  for (const n of NAMES) { const t0 = process.hrtime.bigint(); try { await r.resolve4(n); times.push(Number(process.hrtime.bigint() - t0) / 1e6); } catch { times.push(null); } }
  const ok = times.filter(v => v != null).sort((a, b) => a - b);
  return ok.length < NAMES.length / 2 ? null : Math.round(ok[Math.floor(ok.length / 2)]);
}
async function dnsBench() {
  const cur = await currentDns();
  const rows = [];
  for (const [name, a, b] of DNS) rows.push({ name, servers: [a, b], ms: await timeServer(a), current: cur.servers.includes(a) });
  if (cur.servers[0] && !DNS.some(d => d.slice(1).includes(cur.servers[0]))) rows.push({ name: 'Your current DNS', servers: cur.servers, ms: await timeServer(cur.servers[0]), current: true });
  return { current: cur, rows: rows.sort((x, y) => (x.ms ?? 1e9) - (y.ms ?? 1e9)) };
}
// Switch the active adapter's DNS (elevated). The first switch remembers what was there so it can be put back.
async function dnsSet(servers) {
  const prev = path.join(nitro.STATE, 'orbit-dns-prev.json'), done = path.join(nitro.STATE, 'orbit-dns.done');
  fs.mkdirSync(nitro.STATE, { recursive: true });
  const list = Array.isArray(servers) ? servers.filter(s => net.isIPv4(s)).slice(0, 2) : null;
  const script = `$i = ${ADAPTER}; $g = (Get-NetAdapter -InterfaceIndex $i).InterfaceGuid
$ns = (Get-ItemProperty -LiteralPath "HKLM:\\SYSTEM\\CurrentControlSet\\Services\\Tcpip\\Parameters\\Interfaces\\$g" -ErrorAction SilentlyContinue).NameServer
if (-not (Test-Path -LiteralPath ${q(prev)})) { @{ ifIndex = $i; static = "$ns" } | ConvertTo-Json | Set-Content -LiteralPath ${q(prev)} }
${list ? `Set-DnsClientServerAddress -InterfaceIndex $i -ServerAddresses @(${list.map(q).join(',')})` : `$p = Get-Content -LiteralPath ${q(prev)} -Raw | ConvertFrom-Json
if ($p.static) { Set-DnsClientServerAddress -InterfaceIndex $p.ifIndex -ServerAddresses ($p.static -split '[, ]+' | Where-Object { $_ }) } else { Set-DnsClientServerAddress -InterfaceIndex $p.ifIndex -ResetServerAddresses }
Remove-Item -LiteralPath ${q(prev)}`}
Clear-DnsClientCache
Set-Content -LiteralPath ${q(done)} -Value ok`;
  await nitro.elevated(['-Command', script], done);
  return currentDns();
}
const dnsFlush = async () => (await run('ipconfig', ['/flushdns'])).code === 0;
const dnsCanRestore = () => fs.existsSync(path.join(nitro.STATE, 'orbit-dns-prev.json'));

// ---------- IP: what the internet sees, and routes that actually change it ----------
async function ipInfo() {
  try {
    const t = await (await fetch('https://1.1.1.1/cdn-cgi/trace', { signal: AbortSignal.timeout(6000) })).text();
    const kv = Object.fromEntries(t.trim().split('\n').map(l => l.split('=')));
    return { ip: kv.ip, country: kv.loc, colo: kv.colo, warp: kv.warp === 'on' || kv.warp === 'plus' };
  } catch { return { ip: null }; }
}
async function warpStatus() {
  if (!fs.existsSync(WARP)) return { installed: false };
  const r = await run(WARP, ['--accept-tos', 'status'], 8000);
  return { installed: true, connected: /Status update:\s*Connected/i.test(r.out), text: r.out.trim().split('\n')[0] || '' };
}
async function warp(on) {
  if (!fs.existsSync(WARP)) throw new Error('Cloudflare WARP is not installed.');
  if (on) {
    let r = await run(WARP, ['--accept-tos', 'connect'], 15000);
    if (/registration/i.test(r.out + r.err)) { await run(WARP, ['--accept-tos', 'registration', 'new'], 20000); r = await run(WARP, ['--accept-tos', 'connect'], 15000); }
  } else await run(WARP, ['--accept-tos', 'disconnect'], 15000);
  for (let i = 0; i < 12; i++) { await new Promise(r => setTimeout(r, 700)); const s = await warpStatus(); if (s.connected === on) break; }
  return { warp: await warpStatus(), ip: await ipInfo() };
}
// Drops and re-requests the connection (elevated). Gives a new local address; a new public one only if the ISP hands it out.
async function renew() {
  const done = path.join(nitro.STATE, 'orbit-renew.done');
  await nitro.elevated(['-Command', `ipconfig /release | Out-Null; ipconfig /renew | Out-Null; Clear-DnsClientCache; Set-Content -LiteralPath ${q(done)} -Value ok`], done);
  await new Promise(r => setTimeout(r, 2500));
  return ipInfo();
}

// ---------- games: installed + running, launch, and High priority while they run ----------
function steamGames() {
  const roots = [path.join(process.env['ProgramFiles(x86)'] || 'C:\\Program Files (x86)', 'Steam')];
  let vdf = ''; try { vdf = fs.readFileSync(path.join(roots[0], 'steamapps', 'libraryfolders.vdf'), 'utf8'); } catch { return []; }
  for (const m of vdf.matchAll(/"path"\s+"([^"]+)"/g)) roots.push(m[1].replace(/\\\\/g, '\\'));
  const out = [], seen = new Set();
  for (const lib of new Set(roots)) {
    let files = []; try { files = fs.readdirSync(path.join(lib, 'steamapps')).filter(f => /^appmanifest_\d+\.acf$/.test(f)); } catch { continue; }
    for (const f of files) {
      let t = ''; try { t = fs.readFileSync(path.join(lib, 'steamapps', f), 'utf8'); } catch { continue; }
      const id = (/"appid"\s+"(\d+)"/.exec(t) || [])[1], name = (/"name"\s+"([^"]+)"/.exec(t) || [])[1];
      if (!id || !name || seen.has(id) || /redistributable|proton|steamvr|steam linux|dedicated server|sdk|wallpaper engine|soundpad/i.test(name)) continue;
      seen.add(id);
      out.push({ store: 'Steam', name, launch: `steam://rungameid/${id}` });
    }
  }
  return out;
}
function epicGames() {
  const dir = path.join(process.env.ProgramData || 'C:\\ProgramData', 'Epic', 'EpicGamesLauncher', 'Data', 'Manifests');
  let files = []; try { files = fs.readdirSync(dir).filter(f => f.endsWith('.item')); } catch { return []; }
  const out = [];
  for (const f of files) {
    try {
      const j = JSON.parse(fs.readFileSync(path.join(dir, f), 'utf8'));
      if (!j.DisplayName || /unreal engine|launcher|plugin|quixel|bridge|\bfab\b/i.test(j.DisplayName) || (j.AppCategories || []).some(c => /plugin|engine/i.test(c))) continue;
      out.push({ store: 'Epic', name: j.DisplayName, exe: path.basename(j.LaunchExecutable || '').toLowerCase(),
        launch: `com.epicgames.launcher://apps/${encodeURIComponent(`${j.CatalogNamespace}:${j.CatalogItemId}:${j.AppName}`)}?action=launch&silent=true` });
    } catch {}
  }
  return out;
}
async function processes() {
  const r = await run('tasklist', ['/fo', 'csv', '/nh'], 10000);
  return r.out.split('\n').map(l => { const c = l.trim().replace(/^"|"$/g, '').split('","'); return { name: (c[0] || '').toLowerCase(), pid: +c[1] }; }).filter(p => p.name && p.pid);
}
async function games() {
  const list = [...steamGames(), ...epicGames()];
  for (const g of list) if (g.exe) GAME_EXE.add(g.exe);
  const procs = await processes();
  const running = [...new Set(procs.filter(p => GAME_EXE.has(p.name)).map(p => p.name))];
  const roblox = fs.existsSync(path.join(process.env.LOCALAPPDATA || '', 'Roblox', 'Versions'));
  if (roblox) list.push({ store: 'Roblox', name: 'Roblox', launch: '' });
  return { installed: list.sort((a, b) => a.name.localeCompare(b.name)), running, autoPriority: conf.autoPriority };
}
const boosted = new Set();
async function priorityTick() {
  if (!conf.autoPriority) return;
  for (const p of await processes()) {
    if (!GAME_EXE.has(p.name) || boosted.has(p.pid)) continue;
    try { os.setPriority(p.pid, os.constants.priority.PRIORITY_HIGH); boosted.add(p.pid); } catch {}
  }
}
setInterval(priorityTick, 10000).unref();
function setAutoPriority(on) { conf.autoPriority = !!on; saveConf(); if (on) priorityTick(); return conf.autoPriority; }

// ---------- dashboard ----------
function cpuPercent() {
  const a = os.cpus();
  return new Promise(r => setTimeout(() => {
    const b = os.cpus(); let idle = 0, total = 0;
    b.forEach((c, i) => { for (const k in c.times) total += c.times[k] - a[i].times[k]; idle += c.times.idle - a[i].times.idle; });
    r(total ? Math.round((1 - idle / total) * 100) : 0);
  }, 400));
}
async function status() {
  const [ping, cpu, w] = await Promise.all([connectMs('1.1.1.1', 443), cpuPercent(), warpStatus()]);
  const build = +String(os.release()).split('.')[2] || 0;
  return { online: ping != null, ping: ping == null ? null : Math.round(ping), cpu, ramUsed: os.totalmem() - os.freemem(), ramTotal: os.totalmem(),
    os: { build, name: build >= 22000 ? 'Windows 11' : 'Windows 10', supported: build >= 19041 }, warp: w, autoPriority: conf.autoPriority, dnsRestore: dnsCanRestore() };
}

module.exports = { status, latency, dnsBench, dnsSet, dnsFlush, ipInfo, warp, warpStatus, renew, games, setAutoPriority };
