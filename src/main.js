'use strict';
require('./netretry');   // retries dropped connections and makes "fetch failed" readable, for every fetch below
const { app, BrowserWindow, ipcMain, safeStorage, shell, dialog, screen } = require('electron');
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { spawn, execFile } = require('child_process');
const P = require('./paths');
const game = require('./game');
const inst = require('./instance');
const auth = require('./auth');
const gameOptions = require('./options');
const optimizer = require('./optimizer');
const modrinth = require('./modrinth');
const instances = require('./instances');
const servers = require('./servers');
const panoramas = require('./panoramas');
const hud = require('./hud');
const pctweaks = require('./pctweaks');
const booster = require('./booster');
const skins = require('./skins');
const capes = require('./capes');
const chat = require('./chat');
const party = require('./party');
const ranked = require('./ranked');
const admin = require('./admin');
const nitro = require('./nitro');
const rebounce = require('./rebounce');
const games = require('./games');
const coach = require('./coach');
const ai = require('./ai');
const installer = require('./install');
const updater = require('./update');
const winter = require('./winter');

// First start after Orbit's data moved from Roaming to Local: copy it over (before Chromium opens
// its profile, which holds the key that decrypts the saved sign-in), then re-link shared folders.
try {
  if (require('./migrate').migrateData()) inst.ensureShared();
} catch (e) { console.error('Orbit data migration failed:', e); }

// Keep Chromium's caches out of the game folder.
app.setPath('userData', path.join(P.DATA, 'electron'));
if (!app.requestSingleInstanceLock()) app.quit();

const SETTINGS_FILE = path.join(P.DATA, 'settings.json');
const ACCOUNT_FILE = path.join(P.DATA, 'account.bin');
const DEFAULTS = {
  renderer: 'opengl',
  ramMb: process.platform === 'linux' ? 8192 : 4096,   // Linux leaves far more RAM free than Windows
  javaPath: '',
  extraJvmArgs: '',
  stutterMeter: true,
  hideWhilePlaying: true,
  reduceMotion: false,
  highPriority: true,
  gc: 'g1',
  fixedHeap: false,
  fpsPreset: '',
  fsrMod: false,   // FSR Reloaded (Modrinth): AMD FSR 1-4 upscaling + FSR 3 frame generation, installed when switched on
  fsr: false,   // Linux only: run Minecraft in gamescope with FSR upscaling (off: adds a little input delay)
  autoAnswers: null,
  menuBackgrounds: [],
  bgShuffle: true,
  bgCurrent: '',
  menuFont: true,
  pcTweaksAsked: false,
  boostAsk: true,
  pcTweaks: {},
  capeCodes: {},   // rare Orbit capes this account unlocked: { capeId: base64 signature }
  orbitCape: '',   // the Orbit cape stamped into the skin Orbit last uploaded
  pet: { on: false, variant: 'skin' },   // the shoulder bunny Orbit stamps into the skin (needs capeCodes.bunny)
  orbitPet: '',    // the bunny look in the skin Orbit last uploaded ('' = none)
  offlineName: '',
  overrides: {},
  friends: [],   // [{ name, uuid }]: shown first on the Play page, online when the Orbit relay heard them recently
  clientId: '',
  history: [],
  playtime: null,   // { totalMin, sessions, longestMin, firstAt, days: { 'YYYY-MM-DD': minutes } } for the home Playtime card
  gameVersion: '1.21.11',   // the modpack's Minecraft version (versions.js parks and fetches mods per version)
  loaderVersion: 'auto',    // Fabric loader: 'auto' = newest stable, updated on Play; or a pinned version
};
// What Lunar measured on this PC before Orbit existed (2026-09-25/26 logs), for the comparison card.
const LUNAR_BASELINE = { perMin: 72, note: 'Lunar + Overwolf, 25-26 Sep' };

let settings = loadSettings();
// A "Find the bad mod" run that never finished (Orbit closed mid-test): put the player's mod switches back.
if (settings.bisectSaved) { settings.overrides = settings.bisectSaved; delete settings.bisectSaved; saveSettings(); }
function applyVersion() { P.MC_VERSION = settings.gameVersion || '1.21.11'; P.LOADER_VERSION = settings.loaderVersion === 'auto' ? '' : String(settings.loaderVersion || ''); }
applyVersion();
let win = null;
let gameProc = null;
let session = null;
const logLines = [];
let pendingLog = [];

function loadSettings() {
  let s; try { s = { ...DEFAULTS, ...JSON.parse(fs.readFileSync(SETTINGS_FILE, 'utf8')) }; } catch { s = { ...DEFAULTS }; try { fs.copyFileSync(SETTINGS_FILE, SETTINGS_FILE + '.bad'); } catch {} }   // damaged: kept aside
  // ZGC halved average FPS in the 2026-12 benches (340 vs 697 on Java 21, 478 vs 769 on 25); G1 everywhere.
  if (s.gc === 'zgc') s.gc = 'g1';
  return s;
}
function saveSettings() {
  fs.mkdirSync(P.DATA, { recursive: true });
  fs.writeFileSync(SETTINGS_FILE + '.tmp', JSON.stringify(settings, null, 2));
  fs.renameSync(SETTINGS_FILE + '.tmp', SETTINGS_FILE);   // whole or not at all
  writeCapeCodes();
}
// For the Wardrobe's Capes tab in game: which rare capes this account unlocked (signatures; the agent verifies them).
function writeCapeCodes() {
  try {
    const dir = path.join(P.INSTANCE, 'config', 'orbit');
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(path.join(dir, 'capes.properties'), '# Written by Orbit: capes this account unlocked (cape=signature)\n' +
      Object.entries(settings.capeCodes || {}).map(([k, v]) => `${k}=${v}`).join('\n') + '\n');
  } catch (e) { console.log('[capes]', e.message); }
}

// The Microsoft refresh token is encrypted with Windows DPAPI via safeStorage. On Linux safeStorage
// needs a running keyring (KWallet/libsecret), which an auto-login desktop never unlocks; without one,
// Electron's own fallback key is used and the file is readable by this user only (0600), as other
// Linux launchers do.
function ensureStorage() {
  if (process.platform === 'linux' && !safeStorage.isEncryptionAvailable()) safeStorage.setUsePlainTextEncryption(true);
}
function loadAccount() {
  ensureStorage();
  try { return JSON.parse(safeStorage.decryptString(fs.readFileSync(ACCOUNT_FILE))); } catch { return null; }
}
function saveAccount(account) {
  fs.mkdirSync(P.DATA, { recursive: true });
  ensureStorage();
  if (account) fs.writeFileSync(ACCOUNT_FILE, safeStorage.encryptString(JSON.stringify(account)), { mode: 0o600 });
  else fs.rmSync(ACCOUNT_FILE, { force: true });
}
function publicAccount(a = loadAccount()) {
  return a ? { name: a.profile.name, uuid: a.profile.id, skinUrl: a.profile.skinUrl, slim: !!a.profile.slim } : null;
}
// Accounts saved before skin variants were tracked get their profile re-read once.
async function refreshProfile() {
  const a = loadAccount();
  if (!a || 'slim' in a.profile || !a.mc || a.mc.expiresAt < Date.now()) return;
  try { a.profile = await auth.minecraftProfile(a.mc.token); saveAccount(a); } catch {}
}

function send(channel, data) {
  if (win && !win.isDestroyed()) win.webContents.send(channel, data);
}
function toast(message, kind = 'info') { send('toast', { message, kind }); }

function run(file, args) {
  return new Promise(resolve => execFile(file, args, { windowsHide: true }, (err, out) => resolve(err ? '' : String(out))));
}
async function lunarRunning() {
  if (process.platform !== 'win32') return false; // no Lunar on Linux
  return /Lunar Client\.exe/i.test(await run('tasklist', ['/FI', 'IMAGENAME eq Lunar Client.exe', '/FO', 'CSV', '/NH']));
}
async function overwolfInside(pid) {
  if (process.platform !== 'win32') return false; // Overwolf is Windows-only
  return new RegExp(`"${pid}"`).test(await run('tasklist', ['/M', 'owe-client-x64.dll', '/FI', `PID eq ${pid}`, '/FO', 'CSV', '/NH']));
}

function createWindow() {
  win = new BrowserWindow({
    width: 1200,
    height: 740,
    minWidth: 1000,
    minHeight: 640,
    frame: false,
    show: false,
    backgroundColor: '#07060d',
    title: 'Orbit',
    icon: path.join(__dirname, '..', 'ui', 'orbit.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true },
  });
  win.loadFile(path.join(__dirname, '..', 'ui', 'index.html'));
  win.once('ready-to-show', () => win.show());
  // The launcher is one page: never navigate away (dropping a file onto a window opens it by default).
  win.webContents.on('will-navigate', e => e.preventDefault());
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  // UI errors land in Orbit's own stdout, so a broken page is visible when run from a terminal.
  win.webContents.on('console-message', (e) => { if (e.level === 'warning' || e.level === 'error') console.log(`[ui:${e.level}] ${e.message} (${e.sourceId}:${e.lineNumber})`); });
  win.on('closed', () => { win = null; });
}

app.on('second-instance', () => {
  if (!win) createWindow();
  else { if (win.isMinimized()) win.restore(); win.focus(); }
});
app.on('window-all-closed', () => { if (!gameProc) app.quit(); });
app.whenReady().then(() => {
  createWindow();
  win.webContents.once('did-finish-load', () => updater.check(m => toast(m)).catch(e => console.log('[update]', e.message)));
  // ORBIT_AUTOPLAY=1 (set by whoever starts Orbit, e.g. after an install): press Play once the window is up
  if (process.env.ORBIT_AUTOPLAY === '1') win.webContents.once('did-finish-load', () => setTimeout(() => launch({}).catch(e => console.log('[autoplay]', e.message)), 2500));
  // ORBIT_CAPTURE=<folder> (test only): screenshot each main tab into that folder, then quit
  if (process.env.ORBIT_CAPTURE) win.webContents.once('did-finish-load', async () => {
    const dir = process.env.ORBIT_CAPTURE, wait = ms => new Promise(r => setTimeout(r, ms));
    await wait(3500);
    for (const t of (process.env.ORBIT_CAPTURE_TABS || 'games,play,mods,skins,ranked,history,settings,support').split(',')) {
      try { await win.webContents.executeJavaScript(`document.querySelector('.tab[data-tab="${t}"]')?.click()`); await wait(+process.env.ORBIT_CAPTURE_WAIT || 1500); fs.writeFileSync(path.join(dir, t + '.png'), (await win.webContents.capturePage()).toPNG()); } catch (e) { console.log('[capture]', t, e.message); }
    }
    app.quit();
  });
  // Java 25 gives about twice the FPS of the bundled Java 21: fetch it in the background if this PC has none.
  setTimeout(() => { try { if (!settings.javaPath && game.javaMajor(game.findJava()) < 25) require('./runtime').ensure(m => toast(m)); } catch {} }, 8000);
  // Screen share: Electron asks the app what to share; offer the whole primary screen (with its audio where Windows allows).
  startChat();
  require('./clips').start(rankedMe().name);   // Orbit Clips: the replay buffer + studio helper
});

// ---------------------------------------------------------------- chat (src/chat.js)
function startChat() {   // the encrypted relay engine, used only by the Support page now (Chat was removed)
  const a = loadAccount();
  chat.start({ name: a ? a.profile.name : (settings.offlineName || 'Player'), uuid: a ? a.profile.id : '' }, (channel, data) => {
    if (channel === 'chat:support' && win && !win.isDestroyed()) win.webContents.send(channel, data);
  });
}
ipcMain.handle('support:state', () => chat.supportState());
ipcMain.handle('support:send', (_e, kind, text) => chat.supportSend(String(kind), String(text)));
ipcMain.handle('support:reply', (_e, id, text) => chat.supportReply(String(id), String(text)));
// party voice: signalling only (src/party.js); the voice itself is WebRTC in the window
ipcMain.handle('party:create', () => party.join('', d => send('party:msg', d)));
ipcMain.handle('party:join', (_e, code) => party.join(String(code || ''), d => send('party:msg', d)));
ipcMain.handle('party:leave', () => party.leave());
ipcMain.handle('party:send', (_e, msg) => party.send(msg));
ipcMain.handle('party:state', (_e, snap) => party.state(snap));   // roster for the game's party.json
ipcMain.handle('sys:mem', () => ({ free: os.freemem(), total: os.totalmem() }));   // the Play page's live free-RAM line
function rankedMe() { const a = loadAccount(); return a ? { name: a.profile.name, uuid: a.profile.id } : { name: settings.offlineName || '', uuid: '' }; }
ipcMain.handle('ranked:state', () => ranked.state(rankedMe()));
ipcMain.handle('ranked:me', () => rankedMe());
// Friends: a name is looked up on Mojang (exact name and UUID); status comes from the Orbit relay board (ranked.state).
ipcMain.handle('friends:list', () => settings.friends || []);
ipcMain.handle('friends:add', async (_e, name) => {
  name = String(name || '').trim();
  if (!/^[A-Za-z0-9_]{2,16}$/.test(name)) throw new Error('That is not a Minecraft name.');
  const list = settings.friends || (settings.friends = []);
  if (list.some(f => f.name.toLowerCase() === name.toLowerCase())) throw new Error(name + ' is already your friend.');
  if (list.length >= 100) throw new Error('100 friends is the limit.');
  const r = await fetch('https://api.mojang.com/users/profiles/minecraft/' + encodeURIComponent(name)).catch(() => null);
  if (!r || r.status === 404 || r.status === 204) throw new Error(r ? `No Minecraft account is called ${name}.` : "Couldn't reach Mojang. Check your internet.");
  if (!r.ok) throw new Error('Mojang said ' + r.status);
  const p = await r.json();
  list.push({ name: p.name, uuid: String(p.id).replace(/-/g, '') });
  saveSettings();
  return list;
});
ipcMain.handle('friends:remove', (_e, uuid) => { settings.friends = (settings.friends || []).filter(f => f.uuid !== uuid); saveSettings(); return settings.friends; });
ipcMain.handle('coach:report', () => coach.report());
// Tutorial links from the coach: only YouTube, opened in the user's browser.
ipcMain.handle('coach:open', (_e, url) => { if (/^https:\/\/www\.youtube\.com\/results\?search_query=/.test(String(url))) shell.openExternal(String(url)); });
app.on('will-quit', () => { require('./clips').stop(); party.leave(); try { require('./media').stop(); } catch {} updater.apply(); });
// Nitro page: Windows tweaks + network fix (each run asks for admin when needed)
ipcMain.handle('nitro:list', () => nitro.list());
ipcMain.handle('nitro:run', (_e, action, ids) => nitro.run(String(action), Array.isArray(ids) ? ids.map(String) : []));
ipcMain.handle('nitro:network', (_e, undo) => nitro.network(!!undo));
// LiquidRebounce page: live checks run freely; DNS / renew / WARP / priority only on the player's click
ipcMain.handle('rb:status', () => rebounce.status());
ipcMain.handle('rb:latency', (_e, targets) => rebounce.latency(Array.isArray(targets) ? targets : []));
ipcMain.handle('rb:dns', () => rebounce.dnsBench());
ipcMain.handle('rb:dnsSet', (_e, servers) => rebounce.dnsSet(Array.isArray(servers) ? servers.map(String) : null));
ipcMain.handle('rb:dnsFlush', () => rebounce.dnsFlush());
ipcMain.handle('rb:ip', () => rebounce.ipInfo());
ipcMain.handle('rb:warp', (_e, on) => rebounce.warp(!!on));
ipcMain.handle('rb:renew', () => rebounce.renew());
ipcMain.handle('rb:games', () => rebounce.games());
ipcMain.handle('rb:priority', (_e, on) => rebounce.setAutoPriority(!!on));
ipcMain.handle('rb:launch', (_e, url) => { if (/^(steam:\/\/rungameid\/\d+|com\.epicgames\.launcher:\/\/apps\/[\w%.-]+\?action=launch&silent=true)$/.test(String(url))) shell.openExternal(String(url)); });
ipcMain.handle('rb:openWarp', () => shell.openExternal('https://one.one.one.one/'));
// Game hub (Orbit's start screen): launch installed games, install missing ones from official sources
ipcMain.handle('games:list', () => games.list());
ipcMain.handle('games:meta', (_e, id) => games.meta(String(id)));
ipcMain.handle('games:launch', async (e, id) => {
  const r = await games.launch(String(id), p => { if (!e.sender.isDestroyed()) e.sender.send('games:progress', { id: String(id), ...p }); });
  if (settings.highPriority && ['launching', 'direct', 'running'].includes(r)) games.prioritize(String(id));   // same switch as Minecraft's
  return r;
});
// Update button + private update key (Settings)
ipcMain.handle('update:now', async () => { let last = ''; await updater.check(m => { last = m; toast(m); }, true); return last; });
ipcMain.handle('update:key', (_e, k) => updater.setKey(k));
ipcMain.handle('update:hasKey', () => updater.hasKey());

// ---------------------------------------------------------------- game session

// Playtime: kept apart from history (which only holds the last 20 runs). Seeded once from that history.
function dayKey(t) { const d = new Date(t); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`; }
function playtime() {
  if (!settings.playtime) {
    const p = { totalMin: 0, sessions: 0, longestMin: 0, firstAt: 0, days: {} };
    for (const r of settings.history || []) if (r.playMin > 0) bump(p, r.at || Date.now(), r.playMin);
    settings.playtime = p;
  }
  return settings.playtime;
}
function bump(p, at, min) {
  p.totalMin = +(p.totalMin + min).toFixed(1); p.sessions++; p.longestMin = Math.max(p.longestMin, min);
  if (!p.firstAt || at < p.firstAt) p.firstAt = at;
  const k = dayKey(at); p.days[k] = +((p.days[k] || 0) + min).toFixed(1);
  const keys = Object.keys(p.days).sort(); while (keys.length > 120) delete p.days[keys.shift()];   // ~4 months of days
}
function addPlaytime(at, min) { bump(playtime(), at, min); }

function summarize(s) {
  const end = s.endedAt || Date.now();
  const playMin = s.joinedAt ? Math.max(0.1, (end - s.joinedAt) / 60000) : 0;
  const sum = s.pauses.reduce((a, b) => a + b, 0);
  return {
    at: s.startedAt,
    renderer: s.renderer,
    playMin: +playMin.toFixed(1),
    freezes: s.pauses.length,
    perMin: playMin ? +(s.pauses.length / playMin).toFixed(1) : 0,
    worstMs: s.pauses.length ? Math.max(...s.pauses) : 0,
    frozenSec: +(sum / 1000).toFixed(1),
    hitches: s.hitches.length,
    hitchesPerMin: playMin ? +(s.hitches.length / playMin).toFixed(1) : 0,
    overwolf: s.overwolf,
    exitCode: s.exitCode ?? null,
    freezeCause: topCause(s.freezeCauses),
    hitchCause: topCause(s.hitchCauses),
    dips: s.dips || 0,
    dipCause: topCause(s.dipCauses),
    missingMods: s.missingMods || [],
  };
}

// Fabric lists every top-level mod as "\t- id version" right after "Loading N mods:". Compare that
// with what Orbit enabled: if the game skipped any (it happened on 2026-09-27, taking Ixeris out
// and bringing the freezes back), say so while there is still time to restart.
function checkLoadedMods(s) {
  if (s.modsChecked || !s.expectedMods) return;
  s.modsChecked = true;
  const missing = s.expectedMods.filter(id => !s.loadedMods.has(id));
  s.missingMods = missing;
  if (!missing.length) { pendingLog.push(`[Orbit] all ${s.expectedMods.length} enabled mods loaded`); return; }
  pendingLog.push(`[Orbit] WARNING: these enabled mods did not load: ${missing.join(', ')}`);
  toast(`${missing.length} mod${missing.length > 1 ? 's' : ''} did not load (${missing.slice(0, 4).join(', ')}${missing.length > 4 ? '...' : ''}). Close Minecraft and press Play again.`, 'error');
}
function topCause(map = {}) {
  const e = Object.entries(map).sort((a, b) => b[1] - a[1])[0];
  return e ? { where: e[0], count: e[1] } : null;
}

function onGameLine(line) {
  if (session.token) line = line.split(session.token).join('<token>');
  if (session.logFile) session.logFile.write(line + '\n');
  session.tail.push(line);
  if (session.tail.length > 1500) session.tail.splice(0, 500);
  if (bisect && gameProc && !bisect.menuTimer && /Sound engine started/.test(line)) {   // got to the menu: give it a few seconds to crash, then it passed
    const proc = gameProc;
    bisect.menuTimer = setTimeout(() => { if (proc && gameProc === proc) { bisect.passed = true; session.killed = true; proc.kill(); } }, 12000);
  }
  // Fabric refusing the mod set opens its own error window and waits: count it as a crash and close it.
  // ponytail: that can wrongly clear a round's suspects; applyRenderer already turns dependents off, so it is rare.
  if (bisect && /Incompatible mods? (set|found)|Mod resolution failed/i.test(line) && gameProc) { session.killed = true; gameProc.kill(); }
  logLines.push(line);
  if (logLines.length > 3000) logLines.splice(0, logLines.length - 3000);
  pendingLog.push(line);

  let m;
  if (/Loading \d+ mods:/.test(line)) session.listingMods = true;
  else if (session.listingMods) {
    // Top-level "\t- id version" and nested "\t   |-- id version" (a library bundled inside another mod).
    if ((m = /^\t(?:- |.*?-- )([a-z0-9_.-]+) /i.exec(line))) session.loadedMods.add(m[1]);
    else if (!/^\t/.test(line)) { session.listingMods = false; checkLoadedMods(session); }
  }
  // A failed resource reload (VulkanMod crashing on a server/world pack) drops every pack and can
  // leave the particle textures as random GPU memory: explosions turn into blocks of noise.
  if (/Caught error loading resourcepacks/.test(line) && !session.reloadWarned) {
    session.reloadWarned = true;
    toast('Resource packs failed to reload (a VulkanMod bug). Restart Minecraft to get your packs and normal explosions back.', 'error');
  }
  if ((m = /\[Orbit\] FPS dips - (\d+) frames/.exec(line)) && session.joinedAt) {
    session.dips += +m[1];
    const at = / @ (.+?) \(\d+\/\d+\)$/.exec(line);
    if (at) session.dipCauses[at[1]] = (session.dipCauses[at[1]] || 0) + +m[1];
  }
  if (!session.joinedAt && /Connecting to .+, \d+|Starting integrated minecraft server/.test(line)) session.joinedAt = Date.now();
  if ((m = /Pause - pollEvents - (\d+)ms/.exec(line)) && session.joinedAt) session.pauses.push(+m[1]);
  if ((m = /\[Orbit\] Hitch - (\d+)ms/.exec(line)) && session.joinedAt) session.hitches.push(+m[1]);
  // The meter appends " @ <code> (n/m)": what the game was running during that freeze or hitch.
  if (session.joinedAt && (m = / @ (.+?) \(\d+\/\d+\)$/.exec(line))) {
    const bucket = /Pause - pollEvents/.test(line) ? session.freezeCauses : session.hitchCauses;
    bucket[m[1]] = (bucket[m[1]] || 0) + 1;
  }
  if (/ERROR|FATAL|Exception/.test(line)) session.errors.push(line.slice(0, 400));
  if (session.errors.length > 40) session.errors.shift();
}

function pipeLines(stream) {
  let buf = '';
  stream.setEncoding('utf8');
  stream.on('data', d => {
    buf += d;
    let i;
    while ((i = buf.indexOf('\n')) >= 0) {
      onGameLine(buf.slice(0, i).replace(/\r$/, ''));
      buf = buf.slice(i + 1);
    }
  });
}

setInterval(() => {
  if (pendingLog.length) { send('game:log', pendingLog); pendingLog = []; }
  if (session && gameProc) send('game:stats', summarize(session));
}, 500);

// The first-run performance set when there are no Lunar mods to import (each is skipped if Modrinth
// has no build for this Minecraft version). VulkanMod or Sodium is switched on by the renderer setting.
const STARTER_MODS = ['sodium', 'lithium', 'ferrite-core', 'immediatelyfast', 'entityculling', 'vulkanmod'];
async function starterMods() {
  const have = await modrinth.installed().catch(() => ({}));
  for (const slug of STARTER_MODS) {
    send('game:state', { state: 'preparing', text: 'Installing ' + slug });
    try { await modrinth.install(slug, 'mod', have); } catch (e) { pendingLog.push('[Orbit] starter mod ' + slug + ': ' + e.message); }
  }
}

// OneClient-style extras: fetched from Modrinth's CDN on each PC (SHA-512 checked by modrinth.install, never
// re-hosted, so ARR mods stay legal), with their required libraries. Most go in switched off (instance.js
// DEFAULT_OFF). Each is tried until it installs once; a mod the player later deletes is not brought back.
// Left out (owner's call, 2026-12-05): every Polyfrost/OneConfig mod (Orbit builds its own) and Hypixel/SkyBlock-only
// mods. Not on Modrinth for Fabric 1.21.11: Fast Surface (26.x), Model Gap Fix (<=1.21.8).
const BUNDLE_MODS = {
  DOUdJVEm: 'Controlify', zV5r3pPn: '3D Skin Layers', kYuIpRLv: 'Wavey Capes', '9hBcHk2a': 'LootBeams',
  L4u8Yt14: 'Hold That Chunk V2', uUn9PlWe: 'Clean F3', Si9Uim4y: 'Detail Armor Bar Reconstructed', yBW8D80W: 'LambDynamicLights',
  ayPU0OHc: 'Structure Layout Optimizer', CaQ3SZNi: 'Better Night Vision', JuksLGBQ: 'OptiGUI', Awrz1UIA: 'IDONTWANNASCROLLAGAIN',
};
async function bundleMods() {
  const done = new Set(settings.bundleDone || []);
  const todo = Object.keys(BUNDLE_MODS).filter(id => !done.has(id));
  if (!todo.length) return;
  const have = await modrinth.installed().catch(() => null);
  if (!have) return;   // offline: next launch
  for (const id of todo) {
    send('game:state', { state: 'preparing', text: 'Installing ' + BUNDLE_MODS[id] });
    // Not skipped when already on disk: a run that failed halfway left the mod without its libraries.
    try { await modrinth.install(id, 'mod', have); done.add(id); }
    catch (e) { pendingLog.push(`[Orbit] ${BUNDLE_MODS[id]}: ${e.message}`); if (/^No Fabric/.test(e.message)) done.add(id); }
  }
  settings.bundleDone = [...done];
  saveSettings();
}

let launching = false;   // gameProc is only set once Java starts, minutes later on a first run
const gameBusy = () => !!gameProc || launching;
async function launch(opts) {
  if (launching) throw new Error('Minecraft is already starting.');
  launching = true;
  try { return await launchInner(opts); } finally { launching = false; }
}
async function launchInner({ offline = false, skipLunarCheck = false, server = '', bot = true, instance = '', fromBisect = false } = {}) {
  if (gameProc) throw new Error('Minecraft is already running.');
  if (bisect && !fromBisect) throw new Error('Orbit is still finding the bad mod. Wait for it to finish.');
  if (!skipLunarCheck && await lunarRunning()) return { needsLunarClosed: true };

  // Another instance (modpack, speedrun, custom): its own folder and version, none of Orbit's own setup below.
  const alt = instance ? instances.get(instance) : null;
  if (instance && !alt) throw new Error('That instance no longer exists.');
  let expectedMods = [];
  if (alt) {
    send('game:state', { state: 'preparing', text: 'Preparing ' + alt.name });
    await instances.ensureGame(alt, text => send('game:state', { state: 'preparing', text }));
    instances.update(alt.id, { lastPlayed: Date.now() });
  } else {
  send('game:state', { state: 'preparing', text: 'Preparing mods' });
  if (!settings.needStarter && !inst.isImported() && fs.existsSync(P.LUNAR_MODS)) inst.importFromLunar(m => pendingLog.push('[Orbit] ' + m));
  // Without Lunar or the official launcher (Linux), Orbit downloads Minecraft + Fabric itself, and on
  // the very first run a starter performance set from Modrinth.
  const fresh = await installer.ensure(text => send('game:state', { state: 'preparing', text }));
  if ((fresh || settings.needStarter) && !inst.isImported()) await starterMods();   // first run, or the player chose Clean
  if (settings.needStarter) { settings.needStarter = false; saveSettings(); }
  await bundleMods();
  // First launch on this PC: read the hardware and auto-tune for it (low-end mode on weak PCs). Never
  // overrides a player who already ran Auto-Optimize themselves.
  if (!settings.autoTuned) {
    settings.autoTuned = true;
    if (!settings.autoAnswers) try {
      send('game:state', { state: 'preparing', text: 'Tuning for this PC' });
      const hw = await require('./hwprofile').profile();
      const answers = require('./hwprofile').ANSWERS[hw.tier];
      const plan = optimizer.plan(answers, { totalRamMb: hw.ramMb, refreshHz: await monitorRefresh() });
      optimizer.apply(plan);
      Object.assign(settings, plan.launcher, { fpsPreset: 'auto', autoAnswers: answers, pcTier: hw.tier });
      for (const id of plan.disableMods) for (const r of ['opengl', 'vulkan']) settings.overrides[`${r}:${id}`] = false;
      pendingLog.push(`[Orbit] Auto-tuned for a ${hw.tier}-end PC (${hw.gpu ? hw.gpu.name : 'unknown GPU'}, ${hw.threads} threads, ${Math.round(hw.ramMb / 1024)} GB)`);
    } catch (e) { pendingLog.push('[Orbit] Auto-tune skipped: ' + e.message); }
    saveSettings();
  }
  if (inst.unboost(m => pendingLog.push('[Orbit] ' + m))) {
    send('game:state', { state: 'preparing', text: 'Installing VulkanMod' });
    try { await modrinth.install('vulkanmod', 'mod', await modrinth.installed().catch(() => ({}))); } catch (e) { pendingLog.push('[Orbit] VulkanMod: ' + e.message); }
  }
  // Orbit's own resource packs (assets/packs, e.g. Orbit PvP 8x) land in the game's resourcepacks folder; the player
  // turns them on in Options > Resource Packs. Re-copied when Orbit ships a newer build of the pack.
  try {
    const src = path.join(__dirname, '..', 'assets', 'packs'), dst = path.join(P.INSTANCE, 'resourcepacks');
    if (fs.existsSync(src)) for (const f of fs.readdirSync(src)) {
      if (!f.endsWith('.zip')) continue;
      const to = path.join(dst, f);
      if (!fs.existsSync(to) || fs.statSync(to).size !== fs.statSync(path.join(src, f)).size) { fs.mkdirSync(dst, { recursive: true }); fs.copyFileSync(path.join(src, f), to); }
    }
  } catch (e) { pendingLog.push('[Orbit] packs: ' + e.message); }
  // FSR upscaling + frame generation: the switch installs FSR Reloaded from Modrinth once, then turns it on or off
  try {
    const fsrReq = path.join(P.DATA, 'fsr-request');   // the in-game FSR button asked for it (Right Shift panel)
    if (fs.existsSync(fsrReq)) { settings.fsrMod = true; fs.rmSync(fsrReq, { force: true }); saveSettings(); }
    const fsrJar = () => fs.readdirSync(inst.MODS).find(f => /^fsr-reloaded.*\.jar(\.disabled)?$/i.test(f));
    if (settings.fsrMod && !fsrJar()) {
      send('game:state', { state: 'preparing', text: 'Installing FSR' });
      await modrinth.install('fsr-reloaded', 'mod', await modrinth.installed().catch(() => ({})));
    }
    const jar = fsrJar();
    if (jar) {
      const info = require('./modinfo').readModInfo(path.join(inst.MODS, jar));
      if (info && info.id) for (const r of ['opengl', 'vulkan']) settings.overrides[`${r}:${info.id}`] = !!settings.fsrMod;
      saveSettings();
    }
  } catch (e) { pendingLog.push('[Orbit] FSR: ' + e.message); toast('FSR could not be set up: ' + e.message); }
  // Mods the chosen loader / Minecraft can't run are held aside (Fabric would refuse to start), and come back once they fit.
  try {
    const loader = game.findFabricVersion().split('-')[2];
    const r = require('./modcheck').sync(inst.MODS, path.join(P.DATA, 'mods-held', P.MC_VERSION), loader, P.MC_VERSION);
    for (const h of r.held) pendingLog.push(`[Orbit] held aside ${h.file}: ${h.why}`);
    if (r.held.length) toast(`${r.held.length} mod${r.held.length > 1 ? 's' : ''} set aside for loader ${loader} (${r.held.slice(0, 3).map(h => h.file.replace(/\.jar$/i, '')).join(', ')}${r.held.length > 3 ? '…' : ''}). They come back when you pick a loader they support.`);
    if (r.back.length) toast(`${r.back.length} mod${r.back.length > 1 ? 's' : ''} back in your pack: the loader supports them again.`);
  } catch (e) { pendingLog.push('[Orbit] mod check: ' + e.message); }
  const modList = inst.applyRenderer(settings.renderer, settings.overrides);
  const clashes = modList.filter(x => x.clash);
  if (clashes.length) {
    for (const m of clashes) pendingLog.push(`[Orbit] turned off ${m.name}: ${m.clash}`);
    toast(`Turned off ${clashes.map(m => m.name).join(', ')} so Minecraft can start (see Mods).`);
  }
  expectedMods = modList.filter(x => x.enabled).map(x => x.id);
  }

  let account;
  if (offline) {
    const name = (settings.offlineName || 'Player').replace(/[^A-Za-z0-9_]/g, '').slice(0, 16) || 'Player';
    account = { name, uuid: game.offlineUuid(name), token: '0', type: 'legacy', xuid: '0' };
  } else {
    const saved = loadAccount();
    if (!saved) throw new Error('Sign in with Microsoft first (or use Offline).');
    send('game:state', { state: 'preparing', text: 'Signing in' });
    const fresh = await auth.ensureFresh(saved);
    saveAccount(fresh);
    account = { name: fresh.profile.name, uuid: fresh.profile.id, token: fresh.mc.token, type: 'msa', xuid: fresh.xuid };
  }
  if (!settings.clientId) { settings.clientId = crypto.randomUUID(); saveSettings(); }
  if (!settings.hw) await scanHw().catch(e => console.log('[Orbit] hw scan:', e.message));   // once; hw:rescan redoes it

  if (!alt) {
  // Lunar-style menu background: pick this launch's world and write the small pack for it.
  try { panoramas.writeEffects(); } catch (e) { console.log('[Orbit] effects pack:', e.message); }
  const bg = panoramas.choose(settings.menuBackgrounds, settings.bgShuffle, settings.bgCurrent);
  if (bg && panoramas.writePack(bg, { menuFont: settings.menuFont })) { settings.bgCurrent = bg; saveSettings(); }
  writeCapeCodes();
  }

  // A server address makes Minecraft skip the menus and join it directly (vanilla quick play).
  const L = alt ? game.buildLaunch(account, { ...settings, mc: alt.mc, loaderVersion: alt.loaderVersion, gameDir: alt.dir, agent: false, jvmArgs: [] }) : game.buildLaunch(account, {
    ...settings, quickPlayServer: /^[\w.\-:\[\]]+$/.test(server) ? server : '',
    jvmArgs: [...(bot ? ai.jvmArgs() : ['-Dorbit.ai.off=true']), ...(settings.fpsPreset === 'lowend' ? ['-Dorbit.lite=true'] : [])],   // Low-end preset: Lite mode in game   // the AI pilot (F8) finds its brain there; "No bot" leaves it out
  });
  pendingLog.push(`[Orbit] ${L.java}`, `[Orbit] ${game.redact(L.args, account.token).join(' ')}`);
  send('game:state', { state: 'starting', text: 'Starting Minecraft' });

  // FSR (Linux): gamescope renders the game at half width and height and upscales it to the screen
  // with AMD FSR 1 (Performance). Helps GPU-heavy scenes (shaders, huge render distance), costs a
  // little input delay, so it is off unless switched on.
  let cmd = L.java, args = L.args;
  if (settings.fsr && process.platform === 'linux' && fs.existsSync('/usr/bin/gamescope')) {
    const d = screen.getPrimaryDisplay(), W = Math.round(d.size.width * d.scaleFactor), H = Math.round(d.size.height * d.scaleFactor);
    args = ['-W', W, '-H', H, '-w', Math.round(W / 2), '-h', Math.round(H / 2), '-r', await monitorRefresh(),
      '-F', 'fsr', '-f', '--force-grab-cursor', '--', L.java, ...L.args].map(String);
    cmd = '/usr/bin/gamescope';
    pendingLog.push(`[Orbit] FSR Performance: ${Math.round(W / 2)}x${Math.round(H / 2)} upscaled to ${W}x${H}`);
  }
  const proc = spawn(cmd, args, { cwd: L.cwd, windowsHide: true });
  gameProc = proc;
  try { require('./media').start(P.DATA); } catch {}   // Now Playing / music keys in game
  session = {
    pid: proc.pid, token: account.token.length > 8 ? account.token : null, renderer: settings.renderer,
    startedAt: Date.now(), joinedAt: null, pauses: [], hitches: [], errors: [], overwolf: false,
    freezeCauses: {}, hitchCauses: {}, dips: 0, dipCauses: {},
    expectedMods, loadedMods: new Set(), listingMods: false, modsChecked: false,
    tail: [], killed: false, gameDir: alt ? alt.dir : P.INSTANCE,
  };
  // Orbit's own copy of the game output (token-redacted): Minecraft's latest.log is not always written.
  const logDir = path.join(P.DATA, 'logs');
  fs.mkdirSync(logDir, { recursive: true });
  const cur = path.join(logDir, 'game-latest.log');
  try { if (fs.existsSync(cur)) fs.renameSync(cur, path.join(logDir, 'game-previous.log')); } catch {}
  session.logFile = fs.createWriteStream(cur, { flags: 'w' });
  pipeLines(proc.stdout);
  pipeLines(proc.stderr);
  if (settings.highPriority) {
    try { os.setPriority(proc.pid, os.constants.priority.PRIORITY_HIGH); } catch {}
  }

  // Lunar's Overwolf host injects into ANY Minecraft it sees, so verify ours stayed clean.
  setTimeout(async () => {
    if (gameProc === proc && await overwolfInside(proc.pid)) {
      session.overwolf = true;
      toast('Overwolf got injected into the game. Close Lunar Client completely and relaunch.', 'error');
    }
  }, 20000);

  proc.on('error', err => {
    try { require('./media').stop(); } catch {}
    pendingLog.push('[Orbit] failed to start java: ' + err.message);
    if (bisect && gameProc === proc) { gameProc = null; bisect.fail(new Error('Java failed to start: ' + err.message)); }   // no 'exit' follows a failed spawn
    else if (gameProc === proc) {
      gameProc = null;
      if (session.logFile) { session.logFile.end(); session.logFile = null; }
      toast('Java could not start: ' + err.message, 'error');
      send('game:state', { state: 'idle' });
    }
  });
  proc.on('exit', code => {
    try { require('./media').stop(); } catch {}
    session.endedAt = Date.now();
    session.exitCode = code;
    if (session.logFile) { session.logFile.end(); session.logFile = null; }
    gameProc = null;
    if (bisect) { clearTimeout(bisect.menuTimer); const b = bisect; b.menuTimer = null; b.done(b.passed || (!code && !session.killed) ? 'ok' : 'crash'); b.passed = false; return; }
    const report = { ...summarize(session), errors: code ? session.errors.slice(-12) : [] };
    if (code && !session.killed) {
      try {
        report.crash = require('./crash').diagnose({ exitCode: code, log: session.tail.join('\n'), gameDir: session.gameDir, modsDir: path.join(session.gameDir, 'mods'), since: session.startedAt, joined: !!session.joinedAt });
        if (report.crash && session.gameDir !== P.INSTANCE) report.crash.mods = report.crash.mods.filter(m => !m.file);   // other instances: no Turn off (their mods aren't Orbit's switches)
        if (report.crash) report.crash.canBisect = session.gameDir === P.INSTANCE && !session.joinedAt;
      } catch (e) { pendingLog.push('[Orbit] crash check: ' + e.message); }
    }
    if (report.playMin > 0 || code) {
      settings.history = [report, ...settings.history].slice(0, 20);
      if (report.playMin > 0) addPlaytime(report.at || Date.now(), report.playMin);
      saveSettings();
    }
    if (!win) createWindow();
    const deliver = () => { send('game:ended', report); send('game:state', { state: 'idle' }); };
    if (win.webContents.isLoading()) win.webContents.once('did-finish-load', deliver); else deliver();
  });

  send('game:state', { state: 'running', text: 'Playing', pid: proc.pid });
  if (settings.hideWhilePlaying && !bisect) setTimeout(() => { if (gameProc === proc && win) { if (require('./party').active()) win.minimize(); else win.close(); } }, 4000);   // a party's voice lives in this window
  return { started: true };
}

// ---------------------------------------------------------------- IPC

ipcMain.on('window', (_e, action) => {
  if (!win) return;
  if (action === 'minimize') win.minimize();
  if (action === 'close') win.close();
});

// NTx's pack or clean (src/pack.js). The owner's own PC never asks: it is his pack.
const OWNER_PC = fs.existsSync(path.join(require('os').homedir(), '.orbit-owner', 'cape-signing-key.pem'));
ipcMain.handle('pack:choose', (_e, choice) => {
  if (gameBusy()) throw new Error('Close Minecraft first.');
  if (!['owner', 'clean'].includes(choice && choice.mods)) throw new Error('Unknown choice');
  const msg = require('./pack').choose(choice, settings, DEFAULTS);
  saveSettings();
  pendingLog.push('[Orbit] start choice: ' + choice.mods + (choice.keepSettings ? ' + settings' : '') + '. ' + msg);
  return { settings: { ...settings, clientId: undefined }, message: msg };
});
ipcMain.handle('init', async () => (await refreshProfile(), {
  settings: { ...settings, clientId: undefined, ownerPc: OWNER_PC },
  account: publicAccount(),
  imported: inst.isImported(),
  lunarRunning: await lunarRunning(),
  running: !!gameProc,
  stats: session && gameProc ? summarize(session) : null,
  log: logLines.slice(-800),
  baseline: LUNAR_BASELINE,
  javaPath: (() => { try { return settings.javaPath || game.findJava(); } catch { return ''; } })(),
  version: (() => { try { return game.findFabricVersion(); } catch { return ''; } })(),
  totalRamMb: Math.round(require('os').totalmem() / 1048576),
}));

ipcMain.handle('settings:set', (_e, patch) => {
  const allowed = ['renderer', 'ramMb', 'javaPath', 'extraJvmArgs', 'stutterMeter', 'hideWhilePlaying', 'offlineName', 'highPriority', 'gc', 'reduceMotion', 'menuFont', 'boostAsk', 'fsr', 'fsrMod'];
  for (const k of allowed) if (k in patch) settings[k] = patch[k];
  settings.javaPath = String(settings.javaPath || '').trim().replace(/^"|"$/g, '');   // Explorer's Copy as path adds quotes
  saveSettings();
  return { ...settings, clientId: undefined };
});

// Modpack version: Minecraft + Fabric loader. Same instance, saves and settings; mods follow the game version.
ipcMain.handle('version:info', async () => {
  const v = require('./versions');
  const [games, loaders] = await Promise.all([v.gameVersions().catch(() => []), v.loaders().catch(() => [])]);
  let installed = ''; try { installed = game.findFabricVersion().split('-')[2]; } catch {}
  return { game: P.MC_VERSION, loader: settings.loaderVersion, installed, agentMc: v.AGENT_MC, games: games.slice(0, 40), loaders: loaders.slice(0, 40) };
});
ipcMain.handle('version:set', async (_e, patch = {}) => {
  if (gameBusy()) throw new Error('Close Minecraft first.');
  let msg = '';
  if (patch.loaderVersion !== undefined) {
    const lv = String(patch.loaderVersion);
    if (lv !== 'auto' && !/^\d+\.\d+\.\d+([.+-][\w.]+)?$/.test(lv)) throw new Error('Not a loader version: ' + lv);
    settings.loaderVersion = lv;
    msg = lv === 'auto' ? 'Fabric loader: always the newest (updates when you press Play).' : 'Fabric loader pinned to ' + lv + '. Installed at next Play.';
  }
  if (patch.gameVersion && patch.gameVersion !== P.MC_VERSION) {
    const to = String(patch.gameVersion);
    if (!/^\d+\.\d+(\.\d+)?$/.test(to)) throw new Error('Not a Minecraft version: ' + to);
    launching = true;   // no Play on half a mods folder
    let r; try { r = await require('./versions').switchGame(P.MC_VERSION, to, t => toast(t)); } finally { launching = false; }
    settings.gameVersion = to;
    settings.loaderVersion = 'auto';   // a pinned loader belongs to the old version
    msg = `Minecraft ${to}: ` + (r.restored ? `your ${r.restored} mods for it are back.` : `${r.updated} mods updated` + (r.missing.length ? `, ${r.missing.length} have no ${to} build yet (kept in .orbit/modsets): ${r.missing.slice(0, 6).join(', ')}${r.missing.length > 6 ? '…' : ''}` : '.'));
    if (to !== require('./versions').AGENT_MC) msg += ` Orbit's in-game HUD and cosmetics only run on ${require('./versions').AGENT_MC}.`;
  }
  saveSettings(); applyVersion();
  return msg;
});

ipcMain.handle('options:get', () => gameOptions.read());

ipcMain.handle('options:set', (_e, patch) => {
  if (gameBusy()) throw new Error('Close Minecraft first: it overwrites these settings when it exits.');
  settings.fpsPreset = '';
  saveSettings();
  return gameOptions.write(patch);
});

ipcMain.handle('options:preset', (_e, name) => {
  if (gameBusy()) throw new Error('Close Minecraft first: it overwrites these settings when it exits.');
  const result = gameOptions.applyPreset(name);
  settings.fpsPreset = name;
  saveSettings();
  return result;
});

let refreshHz = null;
async function monitorRefresh() {
  if (refreshHz) return refreshHz;
  if (process.platform !== 'win32') return (refreshHz = Math.round(screen.getPrimaryDisplay().displayFrequency) || 60);
  const out = await run('powershell', ['-NoProfile', '-Command',
    '(Get-CimInstance Win32_VideoController | Where-Object CurrentRefreshRate | Sort-Object CurrentRefreshRate -Descending | Select-Object -First 1).CurrentRefreshRate']);
  refreshHz = parseInt(out, 10) || 60;
  return refreshHz;
}

ipcMain.handle('optimize:info', async () => ({
  totalRamMb: Math.round(os.totalmem() / 1048576),
  refreshHz: await monitorRefresh(),
  threads: os.cpus().length,
  cpu: os.cpus()[0]?.model?.trim() || '',
  current: gameOptions.read(),
  answers: settings.autoAnswers,
}));

ipcMain.handle('optimize:apply', async (_e, answers) => {
  if (gameBusy()) throw new Error('Close Minecraft first: it overwrites these settings when it exits.');
  if (!settings.needStarter && !inst.isImported() && fs.existsSync(P.LUNAR_MODS)) inst.importFromLunar(m => pendingLog.push('[Orbit] ' + m));
  const plan = optimizer.plan(answers, { totalRamMb: Math.round(os.totalmem() / 1048576), refreshHz: await monitorRefresh() });
  optimizer.apply(plan);
  Object.assign(settings, plan.launcher, { fpsPreset: 'auto', autoAnswers: answers });
  for (const id of plan.disableMods) for (const r of ['opengl', 'vulkan']) settings.overrides[`${r}:${id}`] = false;
  saveSettings();
  inst.applyRenderer(settings.renderer, settings.overrides);
  return { changes: plan.changes, settings: { ...settings, clientId: undefined }, options: gameOptions.read() };
});

ipcMain.handle('servers:list', () => servers.list());
ipcMain.handle('servers:ping', (_e, ips) => servers.pingAll(ips));
ipcMain.handle('pc:report', () => require('./hwprofile').report());
async function scanHw() {
  const p = await require('./hwprofile').profile();
  settings.hw = { tier: p.tier, threads: p.threads, gpu: p.gpu ? p.gpu.name : '', at: Date.now() };
  saveSettings();
  return settings.hw;
}
ipcMain.handle('hw:rescan', () => scanHw());
// PC optimizer: asks first, per-user settings only, every change remembered for Undo.
const javawPath = () => settings.javaPath || game.findJava();
ipcMain.handle('pc:status', async () => ({ items: await pctweaks.status(javawPath()), asked: settings.pcTweaksAsked, changed: Object.keys(settings.pcTweaks || {}) }));
ipcMain.handle('pc:apply', async (_e, ids) => {
  const { saved, errors } = await pctweaks.apply(Array.isArray(ids) ? ids : [], javawPath());
  settings.pcTweaks = { ...saved, ...(settings.pcTweaks || {}) };   // keep the oldest "before" values
  settings.pcTweaksAsked = true;
  saveSettings();
  return { items: await pctweaks.status(javawPath()), errors, changed: Object.keys(settings.pcTweaks) };
});
ipcMain.handle('pc:undo', async () => {
  await pctweaks.undo(settings.pcTweaks, javawPath());
  settings.pcTweaks = {};
  saveSettings();
  return { items: await pctweaks.status(javawPath()), changed: [] };
});
// Booster: scan before a launch, close only what the player ticked.
let boostScan = [];
ipcMain.handle('boost:scan', async (_e, via) => (boostScan = await booster.scan(String(via || ''))));
ipcMain.handle('boost:close', async (_e, names) => booster.close(Array.isArray(names) ? names : [], boostScan));
ipcMain.handle('pc:dismiss', () => { settings.pcTweaksAsked = true; saveSettings(); });

// HUD editor: layout in config/orbit/hud.properties (the running game re-reads it live).
ipcMain.handle('hud:get', () => ({ layout: hud.read(), screen: hud.screenInfo(), textures: hud.textures(), lunar: hud.lunarProfiles() }));
ipcMain.handle('hud:set', (_e, layout) => hud.write(layout));
ipcMain.handle('hud:reset', () => hud.write(hud.defaults()));
ipcMain.handle('hud:lunar', (_e, profile) => { const r = hud.importLunar(profile); return { layout: hud.write(r.layout), found: r.found }; });

const bgState = () => ({ list: panoramas.list(settings.menuBackgrounds), current: settings.bgCurrent, shuffle: settings.bgShuffle });
ipcMain.handle('bg:list', () => bgState());
ipcMain.handle('bg:toggle', async (_e, id, on) => {
  if (on) {
    await panoramas.download(id);
    if (!settings.menuBackgrounds.includes(id)) settings.menuBackgrounds.push(id);
    if (!settings.bgCurrent || !panoramas.isInstalled(settings.bgCurrent)) settings.bgCurrent = id;
  } else {
    settings.menuBackgrounds = settings.menuBackgrounds.filter(x => x !== id);
    if (settings.bgCurrent === id) settings.bgCurrent = settings.menuBackgrounds[0] || '';
  }
  if (settings.bgCurrent && !gameProc) panoramas.writePack(settings.bgCurrent, { menuFont: settings.menuFont });
  saveSettings();
  return bgState();
});
ipcMain.handle('bg:use', async (_e, id) => {
  await panoramas.download(id);
  if (!settings.menuBackgrounds.includes(id)) settings.menuBackgrounds.push(id);
  settings.bgCurrent = id;
  if (!gameProc) panoramas.writePack(id, { menuFont: settings.menuFont });
  saveSettings();
  return bgState();
});
ipcMain.handle('bg:shuffle', (_e, on) => { settings.bgShuffle = !!on; saveSettings(); return bgState(); });
ipcMain.handle('bg:faces', (_e, id) => panoramas.faces(id || settings.bgCurrent));

let mrHave = null;
const mrIds = () => Object.fromEntries(Object.entries(mrHave || {}).map(([id, e]) => [id, e.type]));
ipcMain.handle('mr:search', (_e, q) => modrinth.search(q));
ipcMain.handle('mr:installed', async () => { mrHave = await modrinth.installed(); return mrIds(); });
ipcMain.handle('mr:install', async (_e, id, type) => {
  if (gameBusy()) throw new Error('Close Minecraft before installing.');
  if (!mrHave) mrHave = await modrinth.installed();
  const done = await modrinth.install(id, type, mrHave);
  inst.applyRenderer(settings.renderer, settings.overrides);
  return { done, installed: mrIds() };
});
ipcMain.handle('mr:remove', async (_e, id) => {
  if (gameBusy()) throw new Error('Close Minecraft before removing.');
  mrHave = await modrinth.installed();   // fresh: switching a mod off renames its file
  modrinth.remove(id, mrHave);
  return mrIds();
});

ipcMain.handle('mods:list', () => inst.applyRenderer(settings.renderer, settings.overrides));

// ---- instances: modpacks (Modrinth), speedrun (the community's legal mods) and custom ones, each in its own folder
let instBusy = false;
const instJob = fn => async (...a) => {
  if (instBusy) throw new Error('Another install is still running.');
  instBusy = true;
  try { return await fn(...a, text => send('inst:progress', { text })); } finally { instBusy = false; send('inst:progress', { text: '' }); }
};
// links from the Speedrun guide: only these sites, opened in the user's browser
const LINK_HOSTS = ['www.speedrun.com', 'speedrun.com', 'mcsrranked.com', 'www.mcsrranked.com', 'github.com', 'modrinth.com', 'www.youtube.com', 'discord.gg'];
ipcMain.handle('open:url', (_e, url) => { try { const u = new URL(String(url)); if (u.protocol === 'https:' && LINK_HOSTS.includes(u.hostname)) shell.openExternal(u.href); } catch {} });
ipcMain.handle('inst:list', () => instances.list());
ipcMain.handle('inst:packs', (_e, q) => instances.searchPacks(q || {}));
ipcMain.handle('inst:installPack', instJob((_e, id, say) => instances.installPack(String(id), say)));
ipcMain.handle('inst:speedrunPreview', (_e, o) => instances.speedrunPreview(o || {}));
ipcMain.handle('inst:createSpeedrun', instJob((_e, o, say) => instances.createSpeedrun(o || {}, say)));
ipcMain.handle('inst:create', (_e, o) => instances.create({ name: String(o.name || 'My instance'), mc: String(o.mc || P.MC_VERSION), kind: 'custom' }));
ipcMain.handle('inst:remove', (_e, id) => { if (gameBusy()) throw new Error('Close Minecraft first.'); instances.remove(String(id)); return instances.list(); });
ipcMain.handle('inst:open', (_e, id) => { const i = instances.get(String(id)); if (i) shell.openPath(i.dir); });
ipcMain.handle('inst:versions', async () => (await require('./versions').gameVersions()).filter(v => v.stable !== false).map(v => v.version || v).slice(0, 40));

ipcMain.handle('mods:icons', () => {
  const icons = {};
  for (const m of inst.applyRenderer(settings.renderer, settings.overrides)) icons[m.id] = inst.modIcon(m.file, m.iconPath);
  return icons;
});

ipcMain.handle('mods:toggle', (_e, id, on) => {
  if (gameBusy()) throw new Error('Close Minecraft before changing mods.');
  settings.overrides[`${settings.renderer}:${id}`] = !!on;
  saveSettings();
  return inst.applyRenderer(settings.renderer, settings.overrides);
});

ipcMain.handle('import', () => {
  if (gameBusy()) throw new Error('Close Minecraft before re-importing.');
  const res = inst.importFromLunar(m => pendingLog.push('[Orbit] ' + m));
  return { ...res, mods: inst.applyRenderer(settings.renderer, settings.overrides) };
});

ipcMain.handle('auth:login', async () => {
  const account = await auth.login(win);
  saveAccount(account);
  return publicAccount(account);
});

ipcMain.handle('auth:logout', () => { saveAccount(null); return null; });

ipcMain.handle('lunar:status', () => lunarRunning());
ipcMain.handle('lunar:close', async () => {
  if (process.platform === 'win32') await run('taskkill', ['/IM', 'Lunar Client.exe', '/T', '/F']);
  return lunarRunning();
});

ipcMain.handle('game:launch', async (_e, opts) => {
  try {
    return await launch(opts);
  } catch (err) {
    if (!gameBusy()) send('game:state', { state: 'idle' });
    throw err;
  }
});

// Skins: the wardrobe is local; wearing a skin or cape goes to the Microsoft account.
async function freshAccount() {
  const saved = loadAccount();
  if (!saved) throw new Error('Sign in with Microsoft to change your skin.');
  const fresh = await auth.ensureFresh(saved);
  saveAccount(fresh);
  return fresh;
}
function storeProfile(a, p) {
  a.profile = { id: p.id, name: p.name, skinUrl: p.skinUrl, slim: p.slim };
  saveAccount(a);
  return publicAccount(a);
}
ipcMain.handle('skins:list', () => skins.list());
ipcMain.handle('skins:account', async () => {
  if (!loadAccount()) return null;
  const a = await freshAccount();
  const r = await skins.account(a.mc.token);
  return { ...r, account: storeProfile(a, r.profile) };
});
ipcMain.handle('skins:add', (_e, x) => skins.add({
  name: x && x.name, slim: !!(x && x.slim), source: 'file',
  png: Buffer.from(String(x && x.data || '').replace(/^data:image\/png;base64,/, ''), 'base64'),
}));
ipcMain.handle('skins:update', (_e, id, patch) => skins.update(id, patch));
ipcMain.handle('skins:remove', (_e, id) => skins.remove(id));
ipcMain.handle('skins:fromName', (_e, name) => skins.fromName(String(name || '').trim()));
// The Orbit cape travels inside the skin, so wearing a skin also (re)writes or clears its cape.
ipcMain.handle('skins:apply', async (_e, id, capeId) => {
  const a = await freshAccount();
  let sig = null;
  if (capeId) {
    const c = capes.CATALOG.find(x => x.id === capeId);
    if (!c) throw new Error('Unknown cape.');
    if (c.rare) {
      sig = settings.capeCodes[capeId] ? Buffer.from(settings.capeCodes[capeId], 'base64') : null;
      if (!sig || !capes.verify(a.profile.id, capeId, sig)) throw new Error(`${c.name} is locked on this account. Redeem a code first.`);
    }
  }
  let pet = null;
  const petSig = settings.capeCodes[capes.BUNNY] ? Buffer.from(settings.capeCodes[capes.BUNNY], 'base64') : null;
  if (settings.pet && settings.pet.on && petSig && capes.verify(a.profile.id, capes.BUNNY, petSig)) pet = { variant: settings.pet.variant, sig: petSig, seat: settings.pet.seat || 'shoulder' };
  const p = await skins.apply(a.mc.token, id, png => capes.stamp(png, capeId || null, sig, pet));
  settings.orbitCape = capeId || '';
  settings.orbitPet = pet ? pet.variant + (pet.seat === 'head' ? '@head' : '') : '';   // look and seat: changing either needs a new Wear it
  saveSettings();
  return { account: storeProfile(a, p), profile: p, orbitCape: settings.orbitCape, orbitPet: settings.orbitPet };
});
const capeState = () => {
  const uuid = loadAccount()?.profile?.id;
  return { capes: capes.list(uuid, settings.capeCodes), worn: settings.orbitCape,
    pet: { ...capes.pets(uuid, settings.capeCodes), ...(settings.pet || { on: false, variant: 'skin' }), worn: settings.orbitPet || '' } };
};
// The bunny choice is saved here and goes into the skin at the next Wear it, like Orbit capes.
ipcMain.handle('pets:set', (_e, on, variant, seat) => {
  if (variant && !capes.PET_VARIANTS.some(v => v.id === variant)) throw new Error('Unknown bunny look.');
  settings.pet = { on: !!on, variant: variant || (settings.pet && settings.pet.variant) || 'skin',
    seat: seat === 'head' || seat === 'shoulder' ? seat : (settings.pet && settings.pet.seat) || 'shoulder' };
  saveSettings();
  return capeState();
});
ipcMain.handle('capes:list', () => capeState());
// Winter calendar + Points shop: the state plus each cape's name and picture from the cape list.
const winterState = s => {
  const all = capes.list(loadAccount()?.profile?.id, settings.capeCodes);
  return { ...s, rewards: s.rewards.map(r => { const c = all.find(x => x.id === r.id) || {}; return { ...r, name: c.name || r.id, data: c.data, frameUrls: c.frameUrls }; }) };
};
ipcMain.handle('winter:state', () => winterState(winter.state()));
ipcMain.handle('winter:buy', (_e, id) => winterState(winter.buy(String(id))));
ipcMain.handle('app:version', () => app.getVersion());   // the footer shows the real version
// Owner tools: only on the PC holding the Orbit signing key, which never leaves this process.
const needOwner = () => { const k = capes.ownerKey(); if (!k) throw new Error('Owner tools only work on the PC with the Orbit signing key.'); return k; };
ipcMain.handle('owner:status', () => (capes.ownerKey() ? { owner: true, grants: capes.grants() } : { owner: false }));
ipcMain.handle('owner:grant', async (_e, who, capeIds) => {
  const key = needOwner();
  const player = await skins.lookupPlayer(String(who || '').trim());
  const ids = (Array.isArray(capeIds) ? capeIds : [capeIds]).map(String).filter(Boolean);
  if (!ids.length) throw new Error('Tick at least one cape.');
  const codes = [];
  let grants = [];
  for (const id of ids) {
    const code = capes.makeCode(key, player.id, id);
    codes.push(code);
    grants = capes.recordGrant({ name: player.name, uuid: player.id, cape: id, code, at: Date.now() });
  }
  // one paste unlocks them all (redeem takes several codes at once)
  return { code: codes.join('\n'), codes, name: player.name, grants };
});
// Admin page (owner only): staff roles, real downloads, players seen, private demo users
// inwardo gets a read-only Admin page (no staff tools); his player list says it includes demo users
const DEMO_VIEWERS = ['inwardo'];
const adminViewer = () => DEMO_VIEWERS.includes(String(rankedMe().name || '').toLowerCase());
const needViewer = () => { if (!capes.ownerKey() && !adminViewer()) throw new Error('Admin is only for the Orbit owner.'); };
ipcMain.handle('admin:who', () => ({ owner: !!capes.ownerKey(), viewer: adminViewer() }));
ipcMain.handle('admin:staff', () => { if (capes.ownerKey()) return admin.staffList(); needViewer(); return admin.publicStaff(); });
ipcMain.handle('admin:setStaff', (_e, list) => admin.setStaff(Array.isArray(list) ? list : [], needOwner()));
ipcMain.handle('admin:downloads', () => { needViewer(); return admin.downloads(); });
ipcMain.handle('admin:players', async () => { needViewer(); return (await ranked.state(rankedMe())).board; });
// demo users for the Ranked page's "All (incl. demo)" tab: only on the owner's PC and inwardo's account
ipcMain.handle('admin:demo', () => { needViewer(); return admin.demoUsers(1000); });
ipcMain.handle('admin:playtime', () => { needOwner(); return admin.playtimes(); });   // owner only (not staff viewers)
ipcMain.handle('stats:playtime', () => { const p = playtime(); saveSettings(); return { ...p, today: dayKey(Date.now()) }; });
ipcMain.handle('owner:unlockMine', () => {
  const key = needOwner(), a = loadAccount();
  if (!a) throw new Error('Sign in with Microsoft first.');
  for (const id of [...capes.CATALOG.filter(x => x.rare).map(c => c.id), capes.BUNNY]) {
    const code = capes.makeCode(key, a.profile.id, id);
    settings.capeCodes = { ...settings.capeCodes, [id]: capes.decodeCode(code).sig.toString('base64') };
    capes.recordGrant({ name: a.profile.name, uuid: a.profile.id, cape: id, code, at: Date.now() });
  }
  saveSettings();
  return { ...capeState(), grants: capes.grants() };
});
ipcMain.handle('capes:redeem', (_e, code) => {
  const a = loadAccount();
  if (!a) throw new Error('Sign in with Microsoft first: cape codes belong to one account.');
  // one code, or several pasted together (a gift of many capes): each is checked on its own
  const codes = String(code || '').split(/\s+/).filter(c => c.startsWith('ORBIT-'));
  if (!codes.length) throw new Error('That is not an Orbit cape code.');
  const ids = [];
  for (const c of codes) {
    const { id, sig } = capes.decodeCode(c);
    if (!capes.verify(a.profile.id, id, sig)) throw new Error('A code there was made for a different account.');
    settings.capeCodes = { ...settings.capeCodes, [id]: sig.toString('base64') };
    ids.push(id);
  }
  saveSettings();
  return { id: ids[0], ids, ...capeState() };
});
ipcMain.handle('skins:cape', async (_e, capeId) => {
  const a = await freshAccount();
  const p = await skins.setCape(a.mc.token, capeId || null);
  return { account: storeProfile(a, p), capes: p.capes };
});

ipcMain.handle('game:kill', () => {
  if (bisect) bisect.fail(new Error('Stopped finding the bad mod.'));   // a forced close would count as a crash and mislead the search
  if (gameProc) { session.killed = true; gameProc.kill(); }
});

// Crash popup: switch the blamed mod off (same switch as the Mods page).
ipcMain.handle('crash:disable', (_e, id) => {
  if (gameBusy()) throw new Error('Close Minecraft first.');
  if (typeof id !== 'string' || !id || id === 'orbit') throw new Error('Unknown mod');
  settings.overrides[`${settings.renderer}:${id}`] = false;
  saveSettings();
  inst.applyRenderer(settings.renderer, settings.overrides);
  return true;
});

// "Find the bad mod": a crash before the menu with no mod named. Turns half the suspects off, starts Minecraft
// (offline, no bot) and watches: reaching the menu and surviving 12 s is a pass. Each round halves the suspects,
// so 100 mods take about 7 starts. applyRenderer also turns off mods that need a switched-off one, so the round
// counts everything that was really off. The player's switches are restored at the end (and at the next start if
// Orbit closes mid-run).
let bisect = null;
async function trial(offIds) {
  settings.overrides = { ...settings.bisectSaved };
  for (const id of offIds) settings.overrides[`${settings.renderer}:${id}`] = false;
  const off = new Set(inst.applyRenderer(settings.renderer, settings.overrides).filter(m => !m.enabled).map(m => m.id));
  bisect.menuTimer = null; bisect.passed = false;
  if (bisect.stopped) throw bisect.stopped;
  const outcome = await new Promise((resolve, reject) => {
    bisect.done = resolve;
    bisect.fail = e => { bisect.stopped = e; reject(e); };
    // a start that hangs (no menu in 4 min) counts as a crash
    bisect.hang = setTimeout(() => { if (gameProc) { session.killed = true; gameProc.kill(); } }, 240000);
    launch({ offline: true, skipLunarCheck: true, bot: false, fromBisect: true }).then(r => { if (!r || !r.started) reject(new Error('Minecraft did not start')); }, reject);
  }).finally(() => clearTimeout(bisect.hang));
  return { outcome, off };
}
ipcMain.handle('crash:bisect', async () => {
  if (gameProc || bisect) throw new Error('Close Minecraft first.');
  const start = inst.applyRenderer(settings.renderer, settings.overrides).filter(m => m.enabled).map(m => m.id);
  bisect = { done() {}, fail(e) { bisect.stopped = e; } };
  settings.bisectSaved = { ...settings.overrides };
  saveSettings();
  const say = text => send('game:state', { state: 'preparing', text });
  try {
    say('Finding the bad mod: checking it still crashes');
    const r = await require('./crash').findBad(start, async offIds => {
      const t = await trial(offIds);
      pendingLog.push(`[Orbit] bad-mod test: ${t.off.size} off -> ${t.outcome}`);
      return t;
    }, (round, left) => {
      say(`Finding the bad mod: test ${round}, ${left} mods left`);
      toast(`Finding the bad mod: test ${round} (${left} mods left). Minecraft will open and close by itself.`);
    });
    if (r.result === 'found') r.name = (inst.applyRenderer(settings.renderer, settings.bisectSaved).find(m => m.id === r.id) || { name: r.id }).name;
    return r;
  } finally {
    settings.overrides = settings.bisectSaved;
    delete settings.bisectSaved;
    saveSettings();
    try { inst.applyRenderer(settings.renderer, settings.overrides); } catch {}
    bisect = null;
    send('game:state', { state: 'idle' });
  }
});

// Orbit AI: the trainer learns from the fights the pilot plays (F8 in a singleplayer world); videos.
ipcMain.handle('ai:status', () => ({ ...ai.status(settings.aiPython), gameRunning: !!gameProc }));
ipcMain.handle('ai:start', () => { ai.startTrainer(settings.aiPython, l => pendingLog.push(l)); return { started: true }; });
ipcMain.handle('ai:stop', () => ai.stopTrainer());
ipcMain.handle('ai:addLinks', (_e, text) => ai.addLinks(text, settings.aiPython));
ipcMain.handle('ai:addVideos', async () => {
  const r = await dialog.showOpenDialog(win, { title: 'Feed Orbit AI videos', properties: ['openFile', 'multiSelections'],
    filters: [{ name: 'Videos', extensions: ['mp4', 'mkv', 'mov', 'webm', 'avi'] }] });
  return r.canceled ? ai.videos() : ai.addVideos(r.filePaths);
});

ipcMain.handle('clips:open', () => require('./clips').open());
ipcMain.handle('open', (_e, what) => {
  const targets = {
    instance: P.INSTANCE,
    mods: inst.MODS,
    logs: path.join(P.INSTANCE, 'logs'),
    crash: path.join(P.INSTANCE, 'crash-reports'),
    skins: skins.DIR,
  };
  if (targets[what]) { fs.mkdirSync(targets[what], { recursive: true }); shell.openPath(targets[what]); }
});
