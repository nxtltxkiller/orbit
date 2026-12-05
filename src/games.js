'use strict';
// Game hub: every game Orbit can start, installed or not. Installed games launch through their own
// launcher (Steam, Epic, Riot, Microsoft Store...). Missing ones start installing: through the store when
// its launcher is there, otherwise Orbit downloads the launcher's OFFICIAL installer, checks its Windows
// signature (must be valid and from that company) and runs it. Nothing runs until the player clicks.
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFile } = require('child_process');
const { shell, net } = require('electron');

const PF86 = process.env['ProgramFiles(x86)'] || 'C:\\Program Files (x86)';
const PS = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'WindowsPowerShell', 'v1.0', 'powershell.exe');
const STEAM_DIR = path.join(PF86, 'Steam');
const run = (exe, args, timeout = 20000) => new Promise(r => execFile(exe, args, { windowsHide: true, timeout, maxBuffer: 16 << 20 },
  (e, out) => r({ code: e ? 1 : 0, out: String(out || '') })));

// Official launcher installers, and who must have signed them.
const INSTALLERS = {
  steam: { name: 'Steam', url: 'https://cdn.cloudflare.steamstatic.com/client/installer/SteamSetup.exe', file: 'SteamSetup.exe', signer: /Valve/i },
  epic: { name: 'Epic Games Launcher', url: 'https://launcher-public-service-prod06.ol.epicgames.com/launcher/api/installer/download/EpicGamesLauncherInstaller.msi', file: 'EpicGamesLauncherInstaller.msi', signer: /Epic Games/i },
  valorant: { name: 'VALORANT', url: 'https://valorant.secure.dyn.riotcdn.net/channels/public/x/installer/current/live.live.ap.exe', file: 'Install VALORANT.exe', signer: /Riot Games/i },
  league_of_legends: { name: 'League of Legends', url: 'https://lol.secure.dyn.riotcdn.net/channels/public/x/installer/current/live.na.exe', file: 'Install League of Legends.exe', signer: /Riot Games/i },
  roblox: { name: 'Roblox', url: 'https://www.roblox.com/download/client?os=win', file: 'RobloxPlayerInstaller.exe', signer: /Roblox/i },
};

// The catalog. steam = app id, epic = AppName (+ store slug), riot = product id, app = Start-menu name.
const CATALOG = [
  { id: 'minecraft', name: 'Minecraft', tag: 'Your Orbit', orbit: true, ms: '9NXP44L49SHJ' },
  { id: 'roblox', name: 'Roblox', tag: 'Free', app: /^Roblox$/, installer: 'roblox', ms: '9PMF91N3LZ3M' },
  { id: 'cs2', name: 'Counter-Strike 2', tag: 'Free', steam: 730, exe: 'cs2.exe' },
  { id: 'valorant', name: 'VALORANT', tag: 'Free', riot: 'valorant', app: /^VALORANT$/i, ms: '9NKCCHCFTHV2' },
  { id: 'fortnite', name: 'Fortnite', tag: 'Free', epic: 'Fortnite', slug: 'fortnite', ms: 'BT5P2X999VH2' },
  { id: 'lol', name: 'League of Legends', tag: 'Free', riot: 'league_of_legends', app: /^League of Legends$/i, ms: '9PB301R051CQ' },
  { id: 'rocketleague', name: 'Rocket League', tag: 'Free', epic: 'Sugar', slug: 'rocket-league', art: 252950 },
  { id: 'marvel', name: 'Marvel Rivals', tag: 'Free', steam: 2767030 },
  { id: 'apex', name: 'Apex Legends', tag: 'Free', steam: 1172470 },
  { id: 'ow2', name: 'Overwatch 2', tag: 'Free', steam: 2357570 },
  { id: 'thefinals', name: 'THE FINALS', tag: 'Free', steam: 2073850 },
  { id: 'deltaforce', name: 'Delta Force', tag: 'Free', steam: 2507950 },
  { id: 'dota2', name: 'Dota 2', tag: 'Free', steam: 570, exe: 'dota2.exe' },
  { id: 'pubg', name: 'PUBG: BATTLEGROUNDS', tag: 'Free', steam: 578080 },
  { id: 'warframe', name: 'Warframe', tag: 'Free', steam: 230410, exe: 'Warframe.x64.exe' },
  { id: 'genshin', name: 'Genshin Impact', tag: 'Free', epic: /genshin/i, slug: 'genshin-impact', dev: 'HoYoverse', genres: ['Open world', 'RPG', 'Action'],
    desc: 'An open-world action RPG set in Teyvat. Explore seven nations, switch between a party of four characters with elemental abilities in real-time combat, and play solo or co-op with up to three friends. Free to play, with cross-play on PC, mobile and console.' },
  { id: 'r6', name: 'Rainbow Six Siege X', tag: 'Free', steam: 359550 },
  { id: 'gtav', name: 'GTA V Enhanced', tag: 'Paid', steam: 3240220 },
];

// ---------- what's on this PC ----------
function steamLibs() {
  const libs = [STEAM_DIR];
  try { for (const m of fs.readFileSync(path.join(STEAM_DIR, 'steamapps', 'libraryfolders.vdf'), 'utf8').matchAll(/"path"\s+"([^"]+)"/g)) libs.push(m[1].replace(/\\\\/g, '\\')); } catch {}
  return [...new Set(libs)];
}
function steamInstalled() {
  const out = new Map();
  for (const lib of steamLibs()) {
    let files = []; try { files = fs.readdirSync(path.join(lib, 'steamapps')).filter(f => /^appmanifest_\d+\.acf$/.test(f)); } catch { continue; }
    for (const f of files) {
      try {
        const t = fs.readFileSync(path.join(lib, 'steamapps', f), 'utf8');
        const id = +(/"appid"\s+"(\d+)"/.exec(t) || [])[1], name = (/"name"\s+"([^"]+)"/.exec(t) || [])[1];
        if (id && name) out.set(id, name);
      } catch {}
    }
  }
  return out;
}
function epicInstalled() {
  const dir = path.join(process.env.ProgramData || 'C:\\ProgramData', 'Epic', 'EpicGamesLauncher', 'Data', 'Manifests');
  const out = [];
  try {
    for (const f of fs.readdirSync(dir).filter(x => x.endsWith('.item'))) {
      try { const j = JSON.parse(fs.readFileSync(path.join(dir, f), 'utf8')); out.push({ app: j.AppName, name: j.DisplayName, ns: j.CatalogNamespace, item: j.CatalogItemId }); } catch {}
    }
  } catch {}
  return out;
}
function riotClient() {
  try {
    const j = JSON.parse(fs.readFileSync(path.join(process.env.ProgramData || 'C:\\ProgramData', 'Riot Games', 'RiotClientInstalls.json'), 'utf8'));
    const p = j.rc_default || j.rc_live;
    return p && fs.existsSync(p) ? p : null;
  } catch { return null; }
}
const riotHas = product => fs.existsSync(path.join(process.env.ProgramData || 'C:\\ProgramData', 'Riot Games', 'Metadata', `${product}.live`, `${product}.live.product_settings.yaml`));
let startApps = null, startAt = 0;
async function getStartApps() {   // Start-menu apps (Microsoft Store games included): [{ name, id }]
  if (startApps && Date.now() - startAt < 60000) return startApps;
  const r = await run(PS, ['-NoProfile', '-Command', 'Get-StartApps | ForEach-Object { "$($_.Name)`t$($_.AppID)" }']);
  startApps = r.out.split('\n').map(l => l.trim().split('\t')).filter(x => x[1]).map(([name, id]) => ({ name, id }));
  startAt = Date.now();
  return startApps;
}
const launchers = () => ({
  steam: fs.existsSync(path.join(STEAM_DIR, 'steam.exe')),
  epic: fs.existsSync('C:\\Program Files\\Epic Games\\Launcher\\Portal\\Binaries\\Win64\\EpicGamesLauncher.exe') || fs.existsSync(path.join(PF86, 'Epic Games', 'Launcher', 'Portal', 'Binaries', 'Win64', 'EpicGamesLauncher.exe')),
  riot: !!riotClient(),
});

/** The hub list: [{ id, name, tag, installed, via, cover }] plus other installed Steam / Epic games. */
async function list() {
  // official Store posters for the non-Steam games: fetched once, then cached for a week
  await Promise.race([Promise.allSettled(CATALOG.filter(g => g.ms && !fresh(g.id)).map(g => meta(g.id))), new Promise(r => setTimeout(r, 5000))]);
  const steam = steamInstalled(), epic = epicInstalled(), apps = await getStartApps(), have = launchers();
  const out = CATALOG.map(g => {
    let installed = false, via = '';
    if (g.orbit) { installed = true; via = 'Orbit'; }
    else if (g.steam) { installed = steam.has(g.steam); via = 'Steam'; }
    else if (g.epic) { installed = epic.some(e => (g.epic instanceof RegExp ? g.epic.test(e.name) : e.app === g.epic)); via = 'Epic'; }
    else if (g.riot) { installed = riotHas(g.riot) && have.riot; via = 'Riot'; }
    if (!installed && g.app) { const a = apps.find(x => g.app.test(x.name)); if (a) { installed = true; via = /!/.test(a.id) ? 'Microsoft Store' : via || 'Installed'; } }
    if (g.id === 'roblox' && !via) via = 'Roblox';
    const art = g.steam || g.art;
    return { id: g.id, name: g.name, tag: g.tag, installed, via,
      cover: art ? `https://cdn.cloudflare.steamstatic.com/steam/apps/${art}/library_600x900.jpg` : (metaCache[g.id] && metaCache[g.id].cover) || '' };
  });
  // anything else you have on Steam or Epic shows up too
  const known = new Set(CATALOG.map(g => g.steam).filter(Boolean));
  for (const [id, name] of steam) if (!known.has(id) && !/redistributable|wallpaper engine|soundpad|proton|steamvr|sdk|server/i.test(name))
    out.push({ id: 'steam:' + id, name, tag: 'Yours', installed: true, via: 'Steam', cover: `https://cdn.cloudflare.steamstatic.com/steam/apps/${id}/library_600x900.jpg` });
  const knownEpic = CATALOG.filter(g => g.epic && !(g.epic instanceof RegExp)).map(g => g.epic);
  for (const e of epic) if (!knownEpic.includes(e.app) && !CATALOG.some(g => g.epic instanceof RegExp && g.epic.test(e.name)) && !/unreal engine|quixel|bridge|plugin|\bfab\b/i.test(e.name))
    out.push({ id: 'epic:' + e.app, name: e.name.replace(/®|™/g, ''), tag: 'Yours', installed: true, via: 'Epic', cover: '' });
  return { games: out, launchers: have };
}

// ---------- Riot: straight into the game, Riot Client kept in the background ----------
// The Riot Client still runs (it signs you in and starts Vanguard); Orbit only hides its window while the
// game starts. If the game hasn't started after a while, Riot needs you (sign-in, update), so its window comes back.
const RIOT_GAME = { valorant: 'VALORANT-Win64-Shipping', league_of_legends: 'LeagueClient' };
const RIOT_WATCH = `$ErrorActionPreference='SilentlyContinue'
Add-Type -Name U -Namespace W -MemberDefinition '[DllImport("user32.dll")] public static extern bool ShowWindow(System.IntPtr h, int c); [DllImport("user32.dll")] public static extern bool SetForegroundWindow(System.IntPtr h);'
$hidden = @{}; $t0 = Get-Date; $seen = $null
while ($true) {
  foreach ($p in Get-Process -Name 'Riot Client','RiotClientUx') { $h = $p.MainWindowHandle; if ($h -ne 0) { [W.U]::ShowWindow($h, 0) | Out-Null; $hidden[[string]$h] = $h } }
  if (Get-Process -Name $env:ORBIT_RIOT_GAME) { if (-not $seen) { $seen = Get-Date } elseif (((Get-Date) - $seen).TotalSeconds -gt 4) { 'game'; exit } }
  elseif (((Get-Date) - $t0).TotalSeconds -gt $env:ORBIT_RIOT_WAIT) { foreach ($h in $hidden.Values) { [W.U]::ShowWindow($h, 5) | Out-Null; [W.U]::SetForegroundWindow($h) | Out-Null }; 'riot'; exit }
  Start-Sleep -Milliseconds 200
}`;
async function riotLaunch(g, say) {
  const exe = RIOT_GAME[g.riot];
  if ((await run('tasklist', ['/fi', `IMAGENAME eq ${exe}.exe`, '/nh'], 10000)).out.toLowerCase().includes(exe.toLowerCase())) return 'running';
  execFile(riotClient(), [`--launch-product=${g.riot}`, '--launch-patchline=live'], { detached: true, windowsHide: true }).unref();
  say({ stage: 'riot', text: `Starting ${g.name}...` });
  const r = await new Promise(res => execFile(PS, ['-NoProfile', '-Command', RIOT_WATCH], { windowsHide: true, timeout: 90000,
    env: { ...process.env, ORBIT_RIOT_GAME: exe, ORBIT_RIOT_WAIT: process.env.ORBIT_RIOT_WAIT || '40' } }, (e, out) => res(String(out || '').trim())));
  return r.endsWith('game') ? 'direct' : 'riot';
}

// ---------- launching and installing ----------
const openUrl = u => shell.openExternal(u);
const appsFolder = id => run('explorer.exe', [`shell:AppsFolder\\${id}`]);
async function launch(id, say) {
  const g = CATALOG.find(x => x.id === id);
  if (/^steam:\d+$/.test(id)) return openUrl(`steam://rungameid/${id.slice(6)}`), 'launching';
  if (/^epic:[\w.-]+$/.test(id)) return openUrl(`com.epicgames.launcher://apps/${encodeURIComponent(id.slice(5))}?action=launch&silent=true`), 'launching';
  if (!g) throw new Error('Unknown game');
  if (g.orbit) return 'orbit';
  const { games } = await list(), me = games.find(x => x.id === id), have = launchers();
  if (me && me.installed) {
    if (g.steam) { openUrl(`steam://rungameid/${g.steam}`); return 'launching'; }
    if (g.epic) { const e = epicInstalled().find(x => (g.epic instanceof RegExp ? g.epic.test(x.name) : x.app === g.epic)); openUrl(`com.epicgames.launcher://apps/${encodeURIComponent(e ? e.app : g.epic)}?action=launch&silent=true`); return 'launching'; }
    if (g.riot && have.riot) return riotLaunch(g, say);
    const a = g.app && (await getStartApps()).find(x => g.app.test(x.name));
    if (a) { await appsFolder(a.id); return 'launching'; }
  }
  // not installed: let the store install it, or fetch the launcher first
  if (g.steam) { if (have.steam) { openUrl(`steam://install/${g.steam}`); return 'store'; } return installer('steam', say); }
  if (g.epic) { if (have.epic) { openUrl(`com.epicgames.launcher://store/p/${g.slug}`); return 'store'; } return installer('epic', say); }
  if (g.riot) {
    if (have.riot) { execFile(riotClient(), [`--launch-product=${g.riot}`, '--launch-patchline=live'], { detached: true }).unref(); return 'store'; }
    return installer(g.riot, say);
  }
  if (g.installer) return installer(g.installer, say);
  throw new Error('No way to install this one yet.');
}

// Downloads an official installer, checks its signature, runs it.
async function installer(key, say) {
  const it = INSTALLERS[key];
  const dir = path.join(os.tmpdir(), 'orbit-installers');
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, it.file);
  say({ stage: 'download', text: `Downloading the official ${it.name} installer...`, pct: 0 });
  const res = await net.fetch(it.url, { redirect: 'follow' });
  if (!res.ok) throw new Error(`${it.name} download failed (${res.status}).`);
  const total = +res.headers.get('content-length') || 0, chunks = [];
  let got = 0, last = 0;
  const reader = res.body.getReader();
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    chunks.push(Buffer.from(value)); got += value.length;
    if (Date.now() - last > 250) { last = Date.now(); say({ stage: 'download', text: `Downloading ${it.name}...`, pct: total ? Math.round((got / total) * 100) : null, got }); }
  }
  fs.writeFileSync(file, Buffer.concat(chunks));
  say({ stage: 'verify', text: 'Checking the installer\'s signature...' });
  const sig = await run(PS, ['-NoProfile', '-Command', `$s = Get-AuthenticodeSignature -LiteralPath '${file.replace(/'/g, "''")}'; "$($s.Status)|$($s.SignerCertificate.Subject)"`]);
  const [status, subject = ''] = sig.out.trim().split('|');
  if (status !== 'Valid' || !it.signer.test(subject)) {
    try { fs.unlinkSync(file); } catch {}
    throw new Error(`The ${it.name} installer failed the signature check (${status || 'unknown'}), so it was deleted and not run.`);
  }
  say({ stage: 'run', text: `Opening the ${it.name} installer. Follow its steps, then click the game again.` });
  const err = await shell.openPath(file);
  if (err) throw new Error(err);
  return 'installer';
}

// ---------- details: art, description, screenshots (Steam store / Microsoft Store), cached a week ----------
const META_FILE = path.join(os.homedir(), '.orbit', 'games-meta.json');
let metaCache = {};
try { metaCache = JSON.parse(fs.readFileSync(META_FILE, 'utf8')); } catch {}
const fresh = id => metaCache[id] && Date.now() - metaCache[id].at < 7 * 864e5;
const msImg = (u, w) => (u ? (u.startsWith('//') ? 'https:' + u : u) + `?w=${w}&q=90` : '');
const strip = h => String(h || '').replace(/<br\s*\/?>/gi, '\n').replace(/<\/(p|h\d|li)>/gi, '\n').replace(/<[^>]+>/g, '')
  .replace(/&quot;/g, '"').replace(/&amp;/g, '&').replace(/&#39;/g, "'").replace(/&nbsp;/g, ' ').replace(/\n{3,}/g, '\n\n').trim();
async function msMeta(id) {
  const r = await (await net.fetch(`https://displaycatalog.mp.microsoft.com/v7.0/products?bigIds=${id}&market=US&languages=en-US`)).json();
  const p = r.Products[0], lp = p.LocalizedProperties[0];
  const pick = k => lp.Images.filter(i => i.ImagePurpose === k).sort((a, b) => b.Width - a.Width);
  const hero = pick('SuperHeroArt')[0] || pick('TitledHeroArt')[0] || pick('Screenshot')[0];
  return { cover: msImg((pick('Poster')[0] || pick('BoxArt')[0] || {}).Uri, 600), hero: msImg(hero && hero.Uri, 1600),
    shots: pick('Screenshot').slice(0, 8).map(i => msImg(i.Uri, 900)), desc: strip(lp.ProductDescription || lp.ShortDescription).slice(0, 2500),
    dev: lp.DeveloperName || lp.PublisherName || '', genres: (p.Properties.Categories || []).filter(c => !/^(other|tools|music)$/i.test(c)).slice(0, 4) };
}
async function steamMeta(appid) {
  const r = await (await net.fetch(`https://store.steampowered.com/api/appdetails?appids=${appid}&l=english`)).json();
  const d = r[appid] && r[appid].data;
  if (!d) return null;
  return { cover: `https://cdn.cloudflare.steamstatic.com/steam/apps/${appid}/library_600x900.jpg`,
    hero: (d.screenshots && d.screenshots[0] && d.screenshots[0].path_full) || d.header_image,
    shots: (d.screenshots || []).slice(0, 8).map(s => s.path_full), short: strip(d.short_description), desc: strip(d.about_the_game).slice(0, 2500),
    dev: (d.developers || []).join(', '), genres: (d.genres || []).map(x => x.description).slice(0, 4), released: d.release_date && d.release_date.date,
    price: d.is_free ? 'Free to play' : (d.price_overview && d.price_overview.final_formatted) || '' };
}
async function meta(id) {
  if (fresh(id)) return metaCache[id];
  const g = CATALOG.find(x => x.id === id);
  let m = null;
  try {
    if (/^steam:\d+$/.test(id)) m = await steamMeta(+id.slice(6));
    else if (g && g.ms) m = await msMeta(g.ms);
    else if (g && (g.steam || g.art)) m = await steamMeta(g.steam || g.art);
  } catch {}
  if (g && g.desc) m = { ...(m || {}), desc: g.desc, dev: g.dev, genres: g.genres };
  if (!m) return metaCache[id] || null;
  metaCache[id] = { ...m, at: Date.now() };
  fs.mkdir(path.dirname(META_FILE), { recursive: true }, () => fs.writeFile(META_FILE, JSON.stringify(metaCache), () => {}));
  return metaCache[id];
}

// High CPU priority, like Minecraft gets: only for games whose anti-cheat doesn't guard the game process
// (VAC or none). Vanguard / EAC / BattlEye / Hyperion games are left alone: opening their process isn't worth a ban risk.
// ponytail: exe names are hand-listed per game; "Yours" Steam/Epic games get none until they're added to CATALOG.
function prioritize(id) {
  const g = CATALOG.find(x => x.id === id);
  if (!g || !g.exe) return false;
  const until = Date.now() + 180000;
  const tick = async () => {
    const r = await run('tasklist', ['/fi', `IMAGENAME eq ${g.exe}`, '/fo', 'csv', '/nh'], 10000);
    const pid = +((/^"[^"]+","(\d+)"/m.exec(r.out) || [])[1]);
    if (pid) { try { os.setPriority(pid, os.constants.priority.PRIORITY_HIGH); } catch {} return; }
    if (Date.now() < until) setTimeout(tick, 3000).unref();
  };
  tick();
  return true;
}

module.exports = { list, launch, meta, prioritize };
