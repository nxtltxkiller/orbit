'use strict';
const api = window.orbit;
const $ = id => document.getElementById(id);
const S = { settings: {}, account: null, mods: [], icons: {}, running: false, baseline: null, mode: 'online', totalRamMb: 16384 };

// ------------------------------------------------------------------ helpers
function h(tag, attrs = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k === 'class') e.className = v;
    else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (k === 'style') e.setAttribute('style', v);
    else if (v !== false && v != null) e.setAttribute(k, v === true ? '' : v);
  }
  for (const kid of kids.flat()) if (kid != null && kid !== false) e.append(kid.nodeType ? kid : document.createTextNode(kid));
  return e;
}
function toast(message, kind = 'info') {
  const t = h('div', { class: `toast ${kind}` }, message);
  $('toasts').append(t);
  setTimeout(() => t.remove(), kind === 'error' ? 9000 : 4500);
}
function modal(title, text, buttons) {
  return new Promise(resolve => {
    $('modalTitle').textContent = title;
    $('modalText').textContent = text;
    const box = $('modalButtons');
    box.replaceChildren(...buttons.map(b => h('button', { class: `btn ${b.kind || ''}`, onclick: () => { $('modal').classList.add('hidden'); resolve(b.value); } }, b.label)));
    $('modal').classList.remove('hidden');
  });
}
async function guard(fn) {
  try { return await fn(); } catch (e) {
    let msg = String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
    // a wrong PC clock makes every HTTPS certificate look expired or not yet valid
    if (/ERR_CERT_DATE_INVALID|CERT_HAS_EXPIRED|CERT_NOT_YET_VALID/.test(msg)) msg = "Your PC's date or time is wrong, so secure downloads fail. Windows Settings > Time & language > Date & time: turn on \"Set time automatically\", press Sync now, then Play again.";
    if (/^(TypeError: )?(fetch failed|Failed to fetch)$/.test(msg)) msg = "Couldn't connect. Check your internet and try again.";
    toast(msg, 'error');
  }
}
const gb = mb => (mb / 1024).toFixed(1) + ' GB';
const fill = el => el.style.setProperty('--fill', ((el.value - el.min) / (el.max - el.min) * 100) + '%');

// ------------------------------------------------------------------ navigation
$('navMoreBtn').addEventListener('click', e => { e.stopPropagation(); const o = $('navMore').classList.toggle('open'); $('navMoreBtn').setAttribute('aria-expanded', o); });
document.addEventListener('click', e => {
  if (!e.target.closest('#navMore')) $('navMore').classList.remove('open');
  if (!e.target.closest('#acctWrap')) { $('acctWrap').classList.remove('open'); $('acctChip').setAttribute('aria-expanded', 'false'); }
});
$('acctChip').addEventListener('click', () => { const o = $('acctWrap').classList.toggle('open'); $('acctChip').setAttribute('aria-expanded', o); });
document.querySelectorAll('.tab[data-tab]').forEach(t => t.addEventListener('click', () => {
  document.querySelectorAll('.tab[data-tab]').forEach(x => x.classList.toggle('active', x === t));
  $('navMoreBtn').classList.toggle('active', !!t.closest('#navMoreMenu'));
  $('navMore').classList.remove('open');
  document.body.dataset.tab = t.dataset.tab;
  document.querySelectorAll('.page').forEach(p => p.classList.toggle('active', p.id === 'page-' + t.dataset.tab));
  if (t.dataset.tab === 'history') renderHistory();
  if (t.dataset.tab === 'console') $('log').scrollTop = $('log').scrollHeight;
  document.dispatchEvent(new CustomEvent('orbit:tab', { detail: t.dataset.tab }));
}));
document.querySelectorAll('#subtabs button').forEach(b => b.addEventListener('click', () => {
  document.querySelectorAll('#subtabs button').forEach(x => x.classList.toggle('active', x === b));
  document.querySelectorAll('.sub').forEach(s => s.classList.toggle('active', s.id === 'sub-' + b.dataset.sub));
  if (b.dataset.sub === 'video') renderVideo();
}));
document.querySelectorAll('[data-win]').forEach(b => b.addEventListener('click', () => api.window(b.dataset.win)));
$('clipsTab').addEventListener('click', async () => { toast('Opening your clips…'); const e = await api.clips(); if (e) toast(e, 'warn'); });
document.querySelectorAll('[data-open]').forEach(b => b.addEventListener('click', () => api.open(b.dataset.open)));

// ------------------------------------------------------------------ account
let shownSkin = '';
function renderAccount() {
  const a = S.account;
  const offline = S.mode === 'offline' || !a;
  const name = offline ? (S.settings.offlineName || 'Player') : a.name;
  const skin = offline || !a.skinUrl ? 'steve.png' : a.skinUrl;
  const slim = !offline && !!a.slim;

  $('nametag').textContent = name;
  $('chipName').textContent = name;
  $('chipFace').style.backgroundImage = `url("${skin}"), url("${skin}")`;
  const mk = skin + slim + (window.orbitModelKey || '');   // home.js adds the worn cape + pet
  if (shownSkin !== mk) { shownSkin = mk; window.orbitModel = OrbitScene.player($('stage'), skin, slim, { ...(window.orbitModelOpts || {}), fling: true }); }

  const action = a
    ? h('button', { class: 'btn small', onclick: () => guard(async () => { S.account = await api.logout(); S.mode = 'offline'; renderAccount(); toast('Signed out.'); }) }, 'Sign out')
    : h('button', { class: 'btn small primary', onclick: login }, 'Sign in');
  $('accountCard').replaceChildren(
    h('div', { class: 'acct-top' },
      h('div', {}, h('div', { class: 'acct-name' }, name), h('div', { class: 'acct-sub' }, offline ? 'Singleplayer + cracked servers' : 'Microsoft · every server')),
      action),
    h('div', { class: 'mode-toggle' },
      h('button', { class: !offline ? 'on' : '', onclick: () => { if (!a) return login(); S.mode = 'online'; renderAccount(); } }, 'Microsoft'),
      h('button', { class: offline ? 'on' : '', onclick: () => { S.mode = 'offline'; renderAccount(); } }, 'Cracked')));
  $('playSub').textContent = S.running ? 'Minecraft is running' : `${offline ? 'Cracked' : 'Microsoft'} · ${S.settings.renderer === 'vulkan' ? 'Vulkan' : 'OpenGL'}`;
}
async function login() {
  await guard(async () => {
    const acc = await api.login();
    if (acc) { S.account = acc; S.mode = 'online'; renderAccount(); toast(`Signed in as ${acc.name}`, 'good'); }
  });
}

// ------------------------------------------------------------------ renderer + ram
function renderRenderer() {
  document.querySelectorAll('#rendererSeg button').forEach(b => b.classList.toggle('on', b.dataset.r === S.settings.renderer));
  $('rendererHint').textContent = S.settings.renderer === 'vulkan'
    ? 'VulkanMod renders through Vulkan. Sodium, Sodium Extra, MoreCulling and ImmediatelyFast switch off automatically.'
    : 'Classic OpenGL with Sodium. The most compatible with every mod you have.';
}
document.querySelectorAll('#rendererSeg button').forEach(b => b.addEventListener('click', () => guard(async () => {
  if (S.running) throw new Error('Close Minecraft before switching renderer.');
  S.settings = await api.set({ renderer: b.dataset.r });
  renderRenderer();
  renderAccount();
  await loadMods();
})));

function setupRam() {
  const r = $('ram');
  r.max = Math.max(4096, Math.min(10240, S.totalRamMb - 4096));
  r.value = S.settings.ramMb;
  const show = () => {
    $('ramVal').textContent = gb(+r.value);
    fill(r);
    const left = S.totalRamMb - r.value;
    $('ramHint').textContent = left < 7000
      ? `Only ${gb(left)} left for ${/Linux/.test(navigator.userAgent) ? "Linux" : "Windows"}, Discord and the rest: expect paging hitches.`
      : `${gb(left)} stays free for Windows and your other apps.`;
  };
  r.oninput = () => { show(); freeNow(); };
  r.onchange = () => guard(async () => { S.settings = await api.set({ ramMb: +r.value }); renderTune(); });
  show();
  // what's free right now, every few seconds (red when Minecraft's share is more than that)
  const freeNow = async () => {
    if (!api.mem) return;
    const m = await api.mem().catch(() => null);
    if (!m) return;
    const freeMb = m.free / 1048576, el = $('ramFree');
    el.textContent = `Free right now: ${gb(freeMb)} of ${gb(m.total / 1048576)}`;
    el.classList.toggle('bad', +r.value > freeMb);
    if (+r.value > freeMb) el.textContent += ` - close some apps, or lower Memory`;
  };
  freeNow();
  setInterval(freeNow, 3000);
}

// ------------------------------------------------------------------ stutter meter
function renderSpark() {
  const base = S.baseline?.perMin || 72;
  const runs = (S.settings.history || []).filter(r => r.playMin > 0).slice(0, 11).reverse();
  const top = Math.max(base, ...runs.map(r => r.perMin), 1);
  let n = 0;
  const bar = (v, cls, label) => {
    const i = h('i');
    i.style.height = `calc(${Math.max(8, Math.sqrt(v / top) * 100)}% * .72)`;   // sqrt scale so small sessions still read as bars (values are printed)
    const b = h('div', { class: 'bar ' + cls }, h('b', {}, String(v)), i, h('span', {}, label));
    b.style.setProperty('--bi', n++);
    return b;
  };
  const day = t => new Date(t).toLocaleDateString([], { day: 'numeric', month: 'short' });
  $('spark').replaceChildren(bar(base, 'lunar', 'Lunar'), ...runs.map(r => bar(r.perMin, r.perMin <= 3 ? 'good' : 'bad', day(r.at))));
  const avg = runs.length ? runs.reduce((a, r) => a + (+r.perMin || 0), 0) / runs.length : null;   // real ratio from his own sessions
  $('spark').dataset.callout = avg == null ? '' : avg < 0.05 ? 'No freezes at all on Orbit' : `${Math.round(base / avg)}× fewer freezes than Lunar (avg ${avg.toFixed(1)}/min)`;
}
function renderMeter(stats) {
  const card = $('meterCard');
  const last = stats || (S.settings.history || [])[0];
  const base = S.baseline?.perMin || 72;
  renderSpark();
  $('statWorst').textContent = last && last.playMin ? `${last.worstMs} ms` : '--';
  $('statHitch').textContent = last && last.playMin ? String(last.hitchesPerMin) : '--';
  card.classList.remove('good', 'bad');
  if (!last) {
    $('meterBig').textContent = '--';
    $('meterState').textContent = '';
    $('meterHint').textContent = `Lunar with Overwolf measured ${base}/min on this PC. Play a session to compare.`;
    return;
  }
  $('meterBig').textContent = last.playMin ? last.perMin : '0';
  $('meterState').textContent = stats ? 'LIVE' : 'LAST SESSION';
  card.classList.add(last.perMin <= 3 ? 'good' : 'bad');
  $('meterHint').textContent = last.playMin
    ? (last.overwolf ? 'Overwolf was injected into that session' : '')   // the cards above already show worst freeze and hitches
    : 'Counting starts when you join a world or server.';
}

// ------------------------------------------------------------------ play
function setRunning(running, text) {
  S.running = running;
  const b = $('playBtn');
  b.classList.toggle('running', running);
  document.body.classList.toggle('game-on', running);
  if (!setRunning.hooked) { setRunning.hooked = true; addEventListener('blur', () => document.body.classList.add('win-blur')); addEventListener('focus', () => document.body.classList.remove('win-blur')); if (!document.hasFocus()) document.body.classList.add('win-blur'); }   // the launcher sits still while you play: no idle animation steals GPU time
  b.classList.remove('busy');
  $('playText').textContent = running ? 'RUNNING' : 'PLAY';
  if (text) $('playSub').textContent = text;
  else renderAccount();
}
$('playBtn').addEventListener('click', () => guard(async () => {
  if (S.running) {
    const kill = await modal('Minecraft is running', 'Force-close it? Unsaved singleplayer progress since the last autosave is lost.', [
      { label: 'Keep playing', value: false }, { label: 'Force close', value: true, kind: 'danger' }]);
    if (kill) await api.kill();
    return;
  }
  await startGame(false, window.orbitHomeTarget || '');   // home.js: the server picked on the launch card ('' = main menu)
}));
/**
 * Game booster: before a launch, list background apps using RAM/CPU/GPU and close the ones the
 * player keeps ticked. Known junk comes pre-ticked; browsers, Discord, the playit tunnel and
 * mouse/keyboard software are shown unticked. Resolves when it is time to launch (false = cancel).
 */
async function boostBeforePlay(game = 'Minecraft', via = '') {
  if (S.settings.boostAsk === false) return true;
  if (game === 'Minecraft') $('playText').textContent = 'CHECKING APPS';
  const list = await api.boostScan(via).catch(() => []);
  if (!list.length) return true;
  const boxes = list.map(x => { const c = h('input', { type: 'checkbox' }); c.checked = x.recommended; c.dataset.name = x.name; return c; });
  const total = () => list.filter((x, i) => boxes[i].checked).reduce((a, x) => a + x.ramMb, 0);
  const sum = h('span', { class: 'num' });
  const upd = () => { sum.textContent = `${boxes.filter(b => b.checked).length} selected · about ${(total() / 1024).toFixed(1)} GB RAM back`; };
  boxes.forEach(b => b.addEventListener('change', upd)); upd();
  $('boostList').replaceChildren(...list.map((x, i) => h('label', { class: 'boost-row' + (x.recommended ? ' rec' : '') }, boxes[i],
    h('span', { class: 'boost-name' }, h('b', {}, x.title || x.name), h('small', {}, x.why)),
    h('span', { class: 'boost-use num' }, `${x.ramMb} MB`, x.cpu >= 0.5 ? ` · ${x.cpu}% CPU` : '', x.gpu >= 0.5 ? ` · ${x.gpu}% GPU` : ''))));
  $('boostSum').replaceChildren(sum);
  $('boostText').textContent = `These are using RAM, CPU or GPU that ${game} could have. Ticked ones are safe to close; unticked ones you probably use. Unsaved work in closed apps is lost.`;
  const ask = $('boostAskAgain'); ask.checked = true;
  $('boostModal').classList.remove('hidden');
  const choice = await new Promise(resolve => {
    $('boostGo').onclick = () => resolve('close');
    $('boostSkip').onclick = () => resolve('skip');
    $('boostCancel').onclick = () => resolve('cancel');
  });
  $('boostModal').classList.add('hidden');
  if (!ask.checked) { S.settings = await api.set({ boostAsk: false }); toast('Orbit will not ask again. Turn it back on in Tune > Launcher.'); }
  if (choice === 'cancel') return false;
  const names = boxes.filter(b => b.checked).map(b => b.dataset.name);
  if (choice === 'close' && names.length) {
    if (game === 'Minecraft') $('playText').textContent = 'CLOSING APPS';
    const r = await api.boostClose(names);
    toast(`Closed ${r.closed.length} app${r.closed.length === 1 ? '' : 's'}: about ${(r.freedMb / 1024).toFixed(1)} GB RAM freed for ${game}.`, 'good');
  }
  return true;
}

// NTx's pack or clean: asked once before the first launch (and from Settings > Start fresh). The owner's PC never asks.
async function askPack(force) {
  if (!force && (S.settings.packChoice || S.settings.ownerPc)) return true;
  const c = await modal('How do you want to start?',
    "Orbit came with NTx's setup: his mods, resource packs and settings.\n\nKeep all of it, keep just his mods, or start clean with Orbit's performance mods (Sodium, Lithium, FerriteCore, ImmediatelyFast, Entity Culling).\n\nNothing is deleted: anything removed goes to a backup folder in .orbit.",
    [...(force ? [{ label: 'Cancel', value: null }] : []), { label: 'Start clean', value: 'clean' }, { label: 'His mods only', value: 'mods' }, { label: 'His mods + settings', value: 'all', kind: 'primary' }]);
  if (!c) return false;
  const res = await api.choosePack({ mods: c === 'clean' ? 'clean' : 'owner', keepSettings: c === 'all' });
  S.settings = res.settings;
  toast(c === 'clean' ? 'Clean start: Orbit installs its performance mods when you press Play.' : c === 'mods' ? "Kept NTx's mods, your own settings from now on." : "Kept NTx's mods and settings.");
  return true;
}

function packLabel() {
  const c = S.settings.packChoice;
  return S.settings.ownerPc ? 'Owner PC: this is the pack.' : !c ? 'Not chosen yet (asked at first Play).' : c.mods === 'clean' ? 'Clean Orbit.' : c.keepSettings ? "NTx's mods + settings." : "NTx's mods, your settings.";
}
if ($('startFresh')) {
  $('startFresh').addEventListener('click', () => guard(async () => { if (S.running) throw new Error('Close Minecraft first.'); if (await askPack(true)) $('packMsg').textContent = packLabel(); }));
  setTimeout(() => { if (S.settings) $('packMsg').textContent = packLabel(); }, 1500);
}

async function startGame(skipLunarCheck, server = '', bot) {
  if (S.running) { toast('Minecraft is already running.', 'error'); return; }
  if (!skipLunarCheck && !await askPack(false)) return;
  if (bot === undefined) {
    bot = await modal('Load the AI bot?', "Load bot: press F8 in game to switch him on.\nNo bot: he isn't loaded this session and F8 does nothing.",
      [{ label: 'No bot', value: false }, { label: 'Load bot', value: true, kind: 'primary' }]);
  }
  const offline = S.mode === 'offline' || !S.account;
  $('playBtn').classList.add('busy');
  $('playText').textContent = 'LAUNCHING';
  if (!skipLunarCheck && !await boostBeforePlay().catch(() => true)) { setRunning(false); return; }
  $('playText').textContent = 'LAUNCHING';
  try {
    const res = await api.launch({ offline, skipLunarCheck, server, bot });
    if (res && res.needsLunarClosed) {
      setRunning(false);
      const choice = await modal('Lunar Client is still open',
        "Lunar's Overwolf host injects its overlay into every Minecraft on this PC, Orbit's included. That overlay is what caused the input freezes.\n\nClose Lunar first?",
        [{ label: 'Cancel', value: 'cancel' }, { label: 'Play anyway', value: 'anyway' }, { label: 'Close Lunar & Play', value: 'close', kind: 'primary' }]);
      if (choice === 'close') { await api.closeLunar(); checkLunar(); return startGame(true, server, bot); }
      if (choice === 'anyway') return startGame(true, server, bot);
    }
  } catch (e) {
    setRunning(false);
    throw e;
  }
}

async function checkLunar() {
  const on = await api.lunarRunning();
  $('lunarBanner').classList.toggle('hidden', !on);
}
$('lunarCloseBtn').addEventListener('click', () => guard(async () => { await api.closeLunar(); await checkLunar(); toast('Lunar Client closed.', 'good'); }));

// ------------------------------------------------------------------ mods
async function loadMods() {
  S.mods = await api.mods();
  renderMods();
  if (!Object.keys(S.icons).length) api.modIcons().then(icons => { S.icons = icons; renderMods(); });
}
// Server-safety label (mod-warnings.js): green SAFE, amber CHECK SERVER, red BAN RISK; hover says why.
function safetyBadge(m) {
  const s = modSafety(m.id, m.name);
  if (!s) return null;
  const t = { ok: 'SAFE', check: 'CHECK SERVER', risk: 'BAN RISK' }[s.level];
  return h('span', { class: 'safety ' + s.level, title: s.why }, t);
}
function renderMods() {
  const q = $('modSearch').value.trim().toLowerCase();
  const on = S.mods.filter(m => m.enabled).length;
  $('modCount').textContent = on;
  const lvl = l => S.mods.filter(m => m.enabled && (modSafety(m.id, m.name) || {}).level === l).length, risk = lvl('risk'), check = lvl('check');
  $('modsSummary').textContent = `${on} on · ${S.mods.length - on} off · ${S.settings.renderer === 'vulkan' ? 'Vulkan' : 'OpenGL'} profile` +
    (risk ? ` · ${risk} ban risk` : '') + (check ? ` · ${check} to check per server` : '');
  $('modsNote').textContent = 'Toggles are remembered per renderer. Mods that clash with the current renderer are switched off for you and marked; you can still force them on.';
  $('modGrid').replaceChildren(...S.mods.filter(m => !q || (m.name + ' ' + m.id).toLowerCase().includes(q)).map(m => {
    const icon = h('div', { class: 'mod-icon' });
    if (S.icons[m.id]) icon.style.backgroundImage = `url("${S.icons[m.id]}")`;
    else icon.textContent = (m.name || '?')[0].toUpperCase();
    const input = h('input', { type: 'checkbox' });
    input.checked = m.enabled;
    input.addEventListener('change', () => guard(async () => {
      if (input.checked && !await confirmRiskyMod(m.name, m.id)) { input.checked = false; return m.enabled; }
      S.mods = await api.toggleMod(m.id, input.checked); renderMods();
    }).then(r => { if (r === undefined) input.checked = m.enabled; }));
    return h('div', { class: 'mod' + (m.enabled ? '' : ' off'), title: m.description || '' },
      icon,
      h('div', { class: 'mod-text' },
        h('div', { class: 'mod-name' }, m.name, m.clash ? h('span', { class: 'badge', title: m.clash }, 'AUTO-OFF: CLASH') : m.blocked ? h('span', { class: 'badge' }, S.settings.renderer === 'vulkan' ? 'CLASHES WITH VULKAN' : 'VULKAN ONLY') : null, m.tag ? h('span', { class: 'badge', title: m.tag }, m.tag.toUpperCase()) : null),
        h('div', { class: 'mod-meta' }, safetyBadge(m), `${m.id} · ${m.version}`)),
      h('label', { class: 'toggle' }, input, h('span')));
  }));
}
$('modSearch').addEventListener('input', renderMods);
$('openModsBtn').addEventListener('click', () => api.open('mods'));
$('reimportBtn').addEventListener('click', () => guard(async () => {
  const ok = await modal('Re-import from Lunar', "Replaces Orbit's mods with the current jars from your Lunar profile and copies config\\, options.txt and servers.dat from .minecraft again.", [
    { label: 'Cancel', value: false }, { label: 'Re-import', value: true, kind: 'primary' }]);
  if (!ok) return;
  const res = await api.reimport();
  S.mods = res.mods; S.icons = {};
  await loadMods();
  toast(`Imported ${res.mods.length} mods.` + (res.skipped.length ? ` Skipped duplicates: ${res.skipped.join(', ')}` : ''), 'good');
}));

// ------------------------------------------------------------------ modrinth
document.querySelectorAll('#modTabs button').forEach(b => b.addEventListener('click', () => {
  document.querySelectorAll('#modTabs button').forEach(x => x.classList.toggle('active', x === b));
  document.querySelectorAll('.mtab').forEach(t => t.classList.toggle('active', t.id === 'mtab-' + b.dataset.mtab));
  if (b.dataset.mtab === 'browse' && !MR.started) mrSearch(true);
}));

const MR = { type: 'mod', hits: [], total: 0, installed: null, busy: new Set(), started: false, seq: 0 };
const fmtNum = n => (n >= 1e6 ? (n / 1e6).toFixed(1) + 'M' : n >= 1e3 ? Math.round(n / 1e3) + 'K' : String(n));

async function mrSearch(reset) {
  const seq = ++MR.seq;
  MR.started = true;
  if (reset) { MR.hits = []; renderMr(true); }
  if (!MR.installed) api.mrInstalled().then(m => { MR.installed = m; renderMr(); }).catch(() => { MR.installed = {}; renderMr(); });
  const res = await guard(() => api.mrSearch({ query: $('mrQuery').value.trim(), type: MR.type, sort: $('mrSort').value, offset: MR.hits.length }));
  if (!res || seq !== MR.seq) return;
  MR.total = res.total;
  MR.hits.push(...res.hits);
  renderMr();
}
function renderMr(loading) {
  const grid = $('mrGrid');
  if (!MR.hits.length) {
    grid.replaceChildren(h('div', { class: 'mr-empty' }, loading ? 'Searching Modrinth...' : 'Nothing built for Fabric 1.21.11 matches that.'));
    $('mrMore').classList.add('hidden');
    return;
  }
  grid.replaceChildren(...MR.hits.map(mrCard));
  $('mrMore').classList.toggle('hidden', MR.hits.length >= MR.total);
}
function mrCard(p) {
  const icon = h('div', { class: 'mr-icon' });
  if (p.icon) icon.style.backgroundImage = `url("${p.icon}")`; else icon.textContent = p.title[0];
  const have = MR.installed && MR.installed[p.id];
  const busy = MR.busy.has(p.id);
  const action = have
    ? [h('span', { class: 'mr-installed' }, 'Installed'), h('button', { class: 'btn small', onclick: () => mrRemove(p) }, 'Remove')]
    : [h('button', { class: 'btn small primary', disabled: busy || !MR.installed, onclick: () => mrInstall(p) }, busy ? 'Installing' : 'Install')];
  return h('div', { class: 'mr-card' }, icon,
    h('div', {}, h('div', { class: 'mr-title' }, p.title), h('div', { class: 'mr-by' }, `by ${p.author}`)),
    h('div', { class: 'mr-desc' }, p.description),
    h('div', { class: 'mr-foot' }, h('div', { class: 'mr-stats' }, h('b', {}, fmtNum(p.downloads)), ` downloads · ${p.categories.join(', ')}`), ...action));
}
/** Asks before installing or enabling a mod on Orbit's known-problem list; true = go ahead. */
async function confirmRiskyMod(name, ...keys) {
  const why = modWarning(...keys, name);
  if (!why) return true;
  return modal(`${name} can make your game worse`, why, [
    { label: 'Cancel', value: false }, { label: 'Use it anyway', value: true, kind: 'danger' }]);
}

async function mrInstall(p) {
  if (!await confirmRiskyMod(p.title, p.slug, p.id)) return;
  MR.busy.add(p.id); renderMr();
  const res = await guard(() => api.mrInstall(p.id, p.type));
  MR.busy.delete(p.id);
  if (res) {
    MR.installed = res.installed;
    toast(`Installed ${res.done.map(d => d.file).join(', ')}`, 'good');
    if (p.type === 'mod') { S.icons = {}; await loadMods(); }
  }
  renderMr();
  renderTrend();
}
async function mrRemove(p) {
  const shared = p.type !== 'mod' ? ' Packs and shaders live in .minecraft, so Lunar loses it too.' : '';
  const ok = await modal(`Remove ${p.title}?`, `Deletes the file from Orbit's game folder.${shared}`, [
    { label: 'Cancel', value: false }, { label: 'Remove', value: true, kind: 'danger' }]);
  if (!ok) return;
  const res = await guard(() => api.mrRemove(p.id));
  if (res) { MR.installed = res; if (p.type === 'mod') await loadMods(); renderMr(); renderTrend(); }
}
let mrTimer;
$('mrQuery').addEventListener('input', () => { clearTimeout(mrTimer); mrTimer = setTimeout(() => mrSearch(true), 350); });
$('mrSort').addEventListener('change', () => mrSearch(true));
$('mrMore').addEventListener('click', () => mrSearch(false));
document.querySelectorAll('#mrTypes button').forEach(b => b.addEventListener('click', () => {
  document.querySelectorAll('#mrTypes button').forEach(x => x.classList.toggle('active', x === b));
  MR.type = b.dataset.type;
  mrSearch(true);
}));

// ------------------------------------------------------------------ settings: presets + switches
function renderPerf() {
  renderTune();
  document.querySelectorAll('.preset').forEach(p => p.classList.toggle('on', p.dataset.preset === S.settings.fpsPreset));
  $('highPriority').checked = !!S.settings.highPriority;
  $('zgc').checked = S.settings.gc === 'zgc';
  $('fsr').checked = !!S.settings.fsr;
  $('fsrMod').checked = !!S.settings.fsrMod;
  $('fsrRow').style.display = /linux/i.test(navigator.userAgent) ? '' : 'none';   // Linux-only (gamescope); CSS display beat the hidden attribute
  $('autoStatus').textContent = S.settings.fpsPreset === 'auto' && S.settings.autoAnswers
    ? `Active: ${S.settings.autoAnswers.renderDistance} chunks render, ${S.settings.autoAnswers.simulationDistance} simulation, tuned for ${S.settings.autoAnswers.priority === 'fps' ? 'ULTRA FPS' : S.settings.autoAnswers.priority}`
    : '';
}
document.querySelectorAll('.preset').forEach(p => p.addEventListener('click', () => guard(async () => {
  await api.preset(p.dataset.preset);
  S.settings.fpsPreset = p.dataset.preset;
  renderPerf();
  toast(`${p.querySelector('.p-name').textContent} preset applied.`, 'good');
})));
$('highPriority').addEventListener('change', e => guard(async () => { S.settings = await api.set({ highPriority: e.target.checked }); }));
$('zgc').addEventListener('change', e => guard(async () => { S.settings = await api.set({ gc: e.target.checked ? 'zgc' : 'g1' }); }));
$('fsrMod').addEventListener('change', e => guard(async () => { S.settings = await api.set({ fsrMod: e.target.checked }); toast(e.target.checked ? 'FSR installs when you press Play. Its settings are in game.' : 'FSR turns off at the next Play.'); }));
$('fsr').addEventListener('change', e => guard(async () => { S.settings = await api.set({ fsr: e.target.checked }); }));

// ------------------------------------------------------------------ settings: video (Lunar-style, straight into options.txt)
const VIDEO = [
  { key: 'guiScale', label: 'GUI scale', type: 'select', num: true, options: [[0, 'Auto (largest)'], [1, '1 (tiny)'], [2, '2 (small)'], [3, '3 (medium)'], [4, '4 (large)']], hint: 'Size of menus, buttons, text and the hotbar. Your resource packs scale with it.' },
  { key: 'renderDistance', label: 'Render distance', type: 'range', min: 2, max: 32, step: 1, fmt: v => `${v} chunks`, hint: 'The biggest FPS cost there is.' },
  { key: 'simulationDistance', label: 'Simulation distance', type: 'range', min: 5, max: 32, step: 1, fmt: v => `${v} chunks`, hint: 'How far mobs and redstone tick (singleplayer).' },
  { key: 'maxFps', label: 'Max FPS', type: 'range', min: 30, max: 260, step: 10, fmt: v => (v >= 260 ? 'Unlimited' : v), hint: 'Unlimited = lowest input lag.' },
  { key: 'entityDistanceScaling', label: 'Entity distance', type: 'range', min: 0.5, max: 5, step: 0.25, fmt: v => `${Math.round(v * 100)}%` },
  { key: 'biomeBlendRadius', label: 'Biome blend', type: 'range', min: 0, max: 7, step: 1, fmt: v => (v ? `${v * 2 + 1}x${v * 2 + 1}` : 'Off'), hint: 'Off is noticeably faster when chunks load.' },
  { key: 'mipmapLevels', label: 'Mipmap levels', type: 'range', min: 0, max: 4, step: 1, fmt: v => (v ? v : 'Off') },
  { key: 'particles', label: 'Particles', type: 'select', num: true, options: [[0, 'All'], [1, 'Decreased'], [2, 'Minimal']] },
  { key: 'renderClouds', label: 'Clouds', type: 'select', options: [['false', 'Off'], ['fast', 'Fast'], ['true', 'Fancy']] },
  { key: 'chunkSectionFadeInTime', label: 'Chunk fade-in', type: 'select', num: true, options: [[0, 'Off (instant)'], [0.75, 'On']] },
  { key: 'enableVsync', label: 'VSync', type: 'bool', hint: 'Off = lower input lag (tearing possible).' },
  { key: 'fullscreen', label: 'Fullscreen', type: 'bool', hint: 'Exclusive fullscreen paces frames best.' },
  { key: 'ao', label: 'Smooth lighting', type: 'bool' },
  { key: 'entityShadows', label: 'Entity shadows', type: 'bool' },
  { key: 'cutoutLeaves', label: 'Fancy leaves', type: 'bool' },
  { key: 'vignette', label: 'Vignette', type: 'bool' },
  { key: 'fovEffectScale', label: 'FOV effects', type: 'range', min: 0, max: 1, step: 0.05, fmt: v => `${Math.round(v * 100)}%`, hint: '0% = sprinting and speed never zoom your view.' },
  { key: 'screenEffectScale', label: 'Distortion effects', type: 'range', min: 0, max: 1, step: 0.05, fmt: v => `${Math.round(v * 100)}%` },
];
async function renderVideo() {
  const opts = await api.options();
  $('videoGrid').replaceChildren(...VIDEO.filter(v => v.key in opts).map(v => {
    const val = opts[v.key];
    const out = h('span', { class: 'vi-val' });
    let input;
    const save = value => guard(async () => { await api.setOptions({ [v.key]: value }); S.settings.fpsPreset = ''; renderPerf(); });
    if (v.type === 'range') {
      input = h('input', { type: 'range', min: v.min, max: v.max, step: v.step });
      input.value = val;
      const show = () => { out.textContent = v.fmt(+input.value); fill(input); };
      input.addEventListener('input', show);
      input.addEventListener('change', () => save(+input.value));
      show();
    } else if (v.type === 'select') {
      input = h('select', {}, ...v.options.map(([ov, label]) => h('option', { value: ov }, label)));
      input.value = String(val);
      input.addEventListener('change', () => save(v.num ? +input.value : input.value));
    } else {
      const box = h('input', { type: 'checkbox' });
      box.checked = !!val;
      box.addEventListener('change', () => save(box.checked));
      input = h('label', { class: 'toggle' }, box, h('span'));
    }
    const head = h('div', { class: 'vi-head' }, v.label, v.type === 'range' ? out : v.type === 'bool' ? input : null);
    return h('div', { class: 'video-item' }, head, v.type === 'bool' ? null : input, v.hint ? h('small', {}, v.hint) : null);
  }));
}

// ------------------------------------------------------------------ settings: launcher fields
function bindField(id, key, transform = v => v) {
  const el = $(id);
  if (el.type === 'checkbox') {
    el.checked = !!S.settings[key];
    el.addEventListener('change', () => guard(async () => { S.settings = await api.set({ [key]: el.checked }); }));
  } else {
    el.value = S.settings[key] || '';
    let t;
    el.addEventListener('input', () => { clearTimeout(t); t = setTimeout(() => guard(async () => { S.settings = await api.set({ [key]: transform(el.value) }); renderAccount(); }), 500); });
  }
}

// ------------------------------------------------------------------ auto-optimize wizard
const W = { step: 0, answers: {}, info: null };
const WSTEPS = [
  {
    title: 'Render distance', text: 'How far do you want to see? Everything else gets tuned around this.',
    body: () => slider('renderDistance', 2, 32, v => `${v}<small> chunks</small>`, v => (v <= 8 ? 'PvP sweet spot: huge FPS headroom.' : v <= 12 ? 'Balanced: still very high FPS on your 7900 XT.' : 'Far: costs FPS and RAM, and Orbit sizes RAM up to match.')),
  },
  {
    title: 'Simulation distance', text: 'How far mobs, crops and redstone keep ticking (singleplayer and your own server). Servers decide this for themselves.',
    body: () => slider('simulationDistance', 5, 32, v => `${v}<small> chunks</small>`, v => (v <= 6 ? 'Lightest on the CPU.' : 'More ticking = more CPU work per frame.')),
  },
  {
    title: 'What do you play most?', text: 'PvP gets the lowest input lag; survival gets the steadiest frame pacing.',
    body: () => choices('play', [['pvp', 'PvP', 'Duels, practice servers. Uncapped FPS, 1 frame render-ahead, no FOV zoom.'], ['both', 'Both', 'PvP plus survival and building.'], ['survival', 'Survival / building', 'Smoothest pacing: FPS capped at 2x your monitor.']]),
  },
  {
    title: 'What matters more?', text: '',
    body: () => choices('priority', [['fps', 'ULTRA FPS', 'Everything that costs frames goes: clouds, shadows, smooth lighting, mipmaps, particles, animations.'], ['balanced', 'Balanced', 'High FPS but keeps smooth lighting and fast clouds.'], ['looks', 'Looks', 'Keeps the eye candy; still tunes memory, GC and chunk building.']]),
  },
  {
    title: 'Heavy extras', text: 'Sound Physics Remastered raycasts every sound on the main game thread, which is a classic source of hitches in fights.',
    body: () => choices('trimMods', [[true, 'Turn it off', 'Recommended for PvP. You can switch it back on under Mods.'], [false, 'Keep it', 'Keep the realistic reverb.']]),
  },
];
function slider(key, min, max, fmt, note) {
  const big = h('div', { class: 'wiz-big' });
  const hint = h('div', { class: 'hint' });
  const r = h('input', { type: 'range', min, max, step: 1 });
  r.value = W.answers[key];
  const show = () => { W.answers[key] = +r.value; big.innerHTML = fmt(+r.value); hint.textContent = note(+r.value); fill(r); };
  r.addEventListener('input', show);
  show();
  return [big, r, h('div', { class: 'wiz-scale' }, h('span', {}, String(min)), h('span', {}, String(max))), hint];
}
function choices(key, list) {
  const wrap = h('div', { class: 'choices' });
  const draw = () => wrap.replaceChildren(...list.map(([v, title, desc]) => h('button', {
    class: 'choice' + (W.answers[key] === v ? ' on' : ''), onclick: () => { W.answers[key] = v; draw(); },
  }, h('b', {}, title), h('span', {}, desc))));
  draw();
  return [wrap];
}
function renderWizard() {
  const n = WSTEPS.length;
  const done = W.step >= n;
  $('wizBar').replaceChildren(...Array.from({ length: n + 1 }, (_, i) => h('i', { class: i <= W.step || W.result ? 'on' : '' })));
  $('wizBack').style.visibility = W.step > 0 && !W.result ? 'visible' : 'hidden';
  if (W.result) {
    $('wizStep').textContent = 'DONE';
    $('wizTitle').textContent = 'Optimized';
    $('wizText').textContent = 'Applied to the Orbit game folder. Hit PLAY and the stutter meter will show the difference.';
    $('wizBody').replaceChildren(h('ul', { class: 'changes' }, ...W.result.map(c => h('li', {}, c))));
    $('wizNext').textContent = 'Done';
    return;
  }
  if (done) {
    const a = W.answers;
    $('wizStep').textContent = 'READY';
    $('wizTitle').textContent = 'Apply ultra optimization?';
    $('wizText').textContent = `Detected: ${gb(W.info.totalRamMb)} RAM, ${W.info.refreshHz} Hz monitor, ${W.info.cpu}.`;
    $('wizBody').replaceChildren(h('ul', { class: 'changes' },
      h('li', {}, `Render ${a.renderDistance} / simulation ${a.simulationDistance} chunks`),
      h('li', {}, `Tuned for ${a.play === 'pvp' ? 'PvP' : a.play === 'both' ? 'PvP + survival' : 'survival'}, ${a.priority === 'fps' ? 'ULTRA FPS' : a.priority}`),
      h('li', {}, 'Video settings, Sodium + VulkanMod internals, RAM, garbage collector and CPU priority')));
    $('wizNext').textContent = 'Optimize';
    return;
  }
  const s = WSTEPS[W.step];
  $('wizStep').textContent = `QUESTION ${W.step + 1} OF ${n}`;
  $('wizTitle').textContent = s.title;
  $('wizText').textContent = s.text;
  $('wizBody').replaceChildren(...s.body());
  $('wizNext').textContent = 'Next';
}
$('autoBtn').addEventListener('click', () => guard(async () => {
  if (S.running) throw new Error('Close Minecraft first: it overwrites its settings when it exits.');
  W.info = await api.optimizeInfo();
  const prev = W.info.answers || {};
  W.answers = {
    renderDistance: prev.renderDistance || W.info.current.renderDistance || 8,
    simulationDistance: prev.simulationDistance || W.info.current.simulationDistance || 5,
    play: prev.play || 'pvp',
    priority: prev.priority || 'fps',
    trimMods: prev.trimMods ?? true,
  };
  W.step = 0; W.result = null;
  renderWizard();
  $('wizard').classList.remove('hidden');
}));
$('wizBack').addEventListener('click', () => { if (W.step > 0) { W.step--; renderWizard(); } });
$('wizNext').addEventListener('click', () => guard(async () => {
  if (W.result) { $('wizard').classList.add('hidden'); return; }
  if (W.step < WSTEPS.length) { W.step++; renderWizard(); return; }
  $('wizNext').textContent = 'Optimizing';
  const res = await api.optimize(W.answers);
  S.settings = res.settings;
  W.result = res.changes;
  renderWizard();
  renderPerf(); setupRam(); loadMods();
}));
$('wizard').addEventListener('click', e => { if (e.target.id === 'wizard' && !W.result) $('wizard').classList.add('hidden'); });

// ------------------------------------------------------------------ history
function renderHistory() {
  const base = S.baseline;
  const rows = (S.settings.history || []).map(r => h('div', { class: 'hist' },
    h('div', {}, h('div', { class: 'h-when' }, new Date(r.at).toLocaleString([], { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })), h('div', { class: 'h-lbl' }, `${r.playMin} min in-game`)),
    h('div', {}, h('span', { class: `pill ${r.renderer === 'vulkan' ? 'vk' : 'gl'}` }, r.renderer === 'vulkan' ? 'VULKAN' : 'OPENGL')),
    stat(r.perMin, 'freezes / min'), stat(`${r.worstMs} ms`, 'worst freeze'), stat(r.hitchesPerMin, 'frame hitches / min'),
    stat(r.overwolf ? 'YES' : 'no', 'Overwolf inside')));
  const baseRow = base && h('div', { class: 'hist baseline' },
    h('div', {}, h('div', { class: 'h-when' }, 'Before Orbit'), h('div', { class: 'h-lbl' }, base.note)),
    h('div', {}, h('span', { class: 'pill lunar' }, 'LUNAR')),
    stat(base.perMin, 'freezes / min'), stat('up to 2693 ms', 'worst freeze'), stat('-', ''), stat('YES', 'Overwolf inside'));
  $('historyList').replaceChildren(...(rows.length ? rows : [h('div', { class: 'empty' }, 'No Orbit sessions yet. Play one and it shows up here.')]), baseRow || '');
}
function stat(v, label) { return h('div', {}, h('div', { class: 'h-num' }, String(v)), h('div', { class: 'h-lbl' }, label)); }

// ------------------------------------------------------------------ console
function appendLog(lines) {
  const log = $('log');
  const atBottom = log.scrollTop + log.clientHeight >= log.scrollHeight - 30;
  const frag = document.createDocumentFragment();
  for (const line of lines) {
    const cls = /Pause - pollEvents|\[Orbit\] Hitch/.test(line) ? 'p' : /^\[Orbit\]|\[STDOUT\]: \[Orbit\]/.test(line) ? 'o' : /ERROR|FATAL|Exception/.test(line) ? 'e' : /WARN/.test(line) ? 'w' : '';
    frag.append(h('div', cls ? { class: cls } : {}, line));
  }
  log.append(frag);
  while (log.childElementCount > 3000) log.firstChild.remove();
  if (atBottom) log.scrollTop = log.scrollHeight;
}
$('clearLogBtn').addEventListener('click', () => $('log').replaceChildren());

// ------------------------------------------------------------------ play page: scrolling sections
// (scrolling itself, parallax and reveals live in scroll-fx.js)
$('miniPlay').addEventListener('click', () => $('playBtn').click());
$('tuneGo').addEventListener('click', () => $('autoBtn').click());

function renderTune() {
  const s = S.settings;
  const a = s.autoAnswers;
  const headline = s.fpsPreset === 'auto' && a ? `Auto-Optimized for ${a.priority === 'fps' ? 'ultra FPS' : a.priority}`
    : s.fpsPreset ? `${s.fpsPreset[0].toUpperCase()}${s.fpsPreset.slice(1)} preset` : 'Not optimized yet';
  $('tuneSummary').replaceChildren(h('b', {}, headline), h('br'),
    `${s.renderer === 'vulkan' ? 'Vulkan' : 'OpenGL'} · ${gb(s.ramMb)} RAM · ${s.gc === 'zgc' ? 'ZGC' : 'G1'} · ${s.highPriority ? 'High' : 'Normal'} CPU priority` +
    (a ? ` · ${a.renderDistance}/${a.simulationDistance} chunks` : ''));
}

const noCodes = s => String(s || '').replace(/§./g, '').trim();
async function loadServers() {
  const list = (await guard(() => api.servers())) || [];
  $('serverGrid').replaceChildren(...(list.length ? list.map(sv => {
    const icon = h('div', { class: 'server-icon' });
    if (sv.icon) icon.style.backgroundImage = `url("${sv.icon}")`; else icon.textContent = (noCodes(sv.name) || '?')[0];
    return h('div', { class: 'server' }, icon,
      h('div', { class: 'server-text' }, h('div', { class: 'server-name' }, noCodes(sv.name) || sv.ip), h('div', { class: 'server-ip' }, sv.ip)),
      h('button', { class: 'btn small primary', onclick: () => guard(() => startGame(false, sv.ip)) }, 'Join'));
  }) : [h('div', { class: 'empty' }, 'Your multiplayer list is empty.')]));
}

// ---- menu worlds: in-game title/multiplayer backgrounds (and this launcher's own world)
const BG = { state: null, busy: new Set() };
async function loadWorlds() {
  BG.state = await guard(() => api.bgList());
  if (!BG.state) return;
  renderWorlds();
  if (BG.state.current) applyHeroWorld();
}
function renderWorlds() {
  const s = BG.state;
  $('bgShuffle').checked = !!s.shuffle;
  $('worldGrid').replaceChildren(...s.list.map(w => {
    const img = h('div', { class: 'world-img' });
    img.style.backgroundImage = `url("${w.preview}")`;
    const busy = BG.busy.has(w.id), cur = s.current === w.id;
    return h('div', { class: 'world' + (w.selected ? ' selected' : '') + (cur ? ' current' : '') },
      img,
      cur ? h('span', { class: 'world-badge' }, 'Now showing') : null,
      h('div', { class: 'world-info' }, h('div', { class: 'world-name' }, w.name),
        h('div', { class: 'world-meta' }, `${w.source} · ${w.installed ? 'downloaded' : w.mb + ' MB'}`)),
      h('div', { class: 'world-actions' },
        h('button', { class: 'btn small' + (w.selected ? '' : ' primary'), disabled: busy, onclick: () => bgToggle(w, !w.selected) },
          busy ? 'Downloading...' : w.selected ? 'Remove' : 'Add'),
        cur ? null : h('button', { class: 'btn small', disabled: busy, onclick: () => bgUse(w) }, 'Show now')));
  }));
}
async function bgToggle(w, on) {
  BG.busy.add(w.id); renderWorlds();
  const prev = BG.state.current;
  const r = await guard(() => api.bgToggle(w.id, on));
  BG.busy.delete(w.id);
  if (r) { BG.state = r; if (r.current !== prev) applyHeroWorld(); }
  renderWorlds();
}
async function bgUse(w) {
  BG.busy.add(w.id); renderWorlds();
  const r = await guard(() => api.bgUse(w.id));
  BG.busy.delete(w.id);
  if (r) { BG.state = r; applyHeroWorld(); toast(`${w.name} is now your menu background.`, 'good'); }
  renderWorlds();
}
async function applyHeroWorld() {
  const faces = BG.state && BG.state.current ? await api.bgFaces(BG.state.current).catch(() => null) : null;
  OrbitScene.panorama($('pano'), faces);
}
$('bgShuffle').addEventListener('change', e => guard(async () => { BG.state = await api.bgShuffle(e.target.checked); }));

let TREND = [];
async function loadTrending() {
  const res = await guard(() => api.mrSearch({ type: 'mod', sort: 'downloads' }));
  if (!res) return;
  if (!MR.installed) MR.installed = await api.mrInstalled().catch(() => ({}));
  TREND = res.hits.filter(p => !MR.installed[p.id]).slice(0, 6);
  renderTrend();
}
function renderTrend() {
  if (TREND.length) $('trendGrid').replaceChildren(...TREND.map(mrCard));
}

// ------------------------------------------------------------------ events from the main process
api.on('game:log', appendLog);
api.on('game:stats', renderMeter);
api.on('toast', t => toast(t.message, t.kind));
api.on('game:state', s => {
  if (s.state === 'idle') setRunning(false);
  else if (s.state === 'running') setRunning(true, 'Minecraft is running');
  else { $('playBtn').classList.add('busy'); $('playText').textContent = 'LAUNCHING'; $('playSub').textContent = s.text || ''; }
});
// What crashed (src/crash.js) and the one-click fixes: switch the blamed mod off, or let Orbit find it.
async function crashPopup(c) {
  const mod = c.mods.find(m => m.file);
  const buttons = [
    ...(mod ? [{ label: `Turn off ${mod.name}`, value: 'off', kind: 'primary' }] : []),
    ...(c.canBisect && !c.mods.length ? [{ label: 'Find the bad mod', value: 'bisect', kind: 'primary' }] : []),
    { label: 'Close', value: 0 },
  ];
  const pick = await modal(c.title, `${c.cause}\n\n${c.fix}`, buttons);
  if (pick === 'off') await guard(async () => { await api.crashDisable(mod.id); toast(`${mod.name} is off. Press Play to try again.`); });
  if (pick === 'bisect') {
    if (await modal('Find the bad mod', 'Orbit starts Minecraft several times with half your mods off each time, until one mod is left. Minecraft opens and closes by itself; takes a few minutes. Your mod switches come back at the end.', [{ label: 'Start', value: 1, kind: 'primary' }, { label: 'Cancel', value: 0 }]) !== 1) return;
    const r = await guard(() => api.crashBisect());
    if (!r) return;
    if (r.result === 'found') {
      if (await modal('Found it', `${r.name} makes Minecraft crash. Everything else is fine.`, [{ label: `Turn off ${r.name}`, value: 1, kind: 'primary' }, { label: 'Keep it', value: 0 }]) === 1)
        await guard(async () => { await api.crashDisable(r.id); toast(`${r.name} is off. Press Play.`); });
    } else {
      await modal('No single mod', r.result === 'nocrash' ? "Minecraft started fine this time, so there was nothing to find." :
        r.result === 'notmod' ? 'It crashes even with the tested mods off: not a mod. Update the graphics driver or switch renderer in Settings.' :
        `It narrowed it down to: ${(r.left || []).join(', ')}. Try turning those off one by one.`, [{ label: 'OK', value: 0 }]);
    }
  }
}
api.on('game:ended', async r => {
  setRunning(false);
  S.settings.history = [r, ...(S.settings.history || [])].slice(0, 20);
  renderMeter(null);
  if (r.crash) {
    await crashPopup(r.crash);
  } else if (r.exitCode && r.playMin < 0.2) {
    await modal('Minecraft crashed', `Exit code ${r.exitCode}.\n\n${(r.errors || []).slice(-5).join('\n') || 'See the Console tab.'}`, [{ label: 'Close', value: 0 }]);
  } else if (r.playMin > 0) {
    const base = S.baseline?.perMin || 72;
    await modal('Session report',
      `${r.playMin} min in-game on ${r.renderer === 'vulkan' ? 'Vulkan' : 'OpenGL'}.\n\n` +
      `Input freezes: ${r.freezes} (${r.perMin}/min). Lunar was ${base}/min.\n` +
      `Worst freeze: ${r.worstMs} ms. Frame hitches: ${r.hitches}.` +
      (r.freezeCause ? `\n\nFreezes mostly inside: ${r.freezeCause.where} (${r.freezeCause.count}x)` : '') +
      (r.hitchCause ? `\nFPS drops mostly inside: ${r.hitchCause.where} (${r.hitchCause.count}x)` : '') +
      (r.overwolf ? '\n\nOverwolf was injected: close Lunar Client completely next time.' : ''),
      [{ label: 'Nice', value: 0, kind: 'primary' }]);
  }
});

// ------------------------------------------------------------------ modpack version (Minecraft + Fabric loader)
async function initVersions() {
  const mc = $('mcVersion'), ld = $('loaderVersion');
  const fill = async () => {
    const v = await api.versionInfo();
    const opt = (value, label, sel) => h('option', { value, ...(sel ? { selected: '' } : {}) }, label);
    const games = v.games.includes(v.game) ? v.games : [v.game, ...v.games];
    mc.replaceChildren(...games.map(g => opt(g, 'Minecraft ' + g + (g === v.agentMc ? ' (Orbit HUD)' : ''), g === v.game)));
    const lds = v.loaders.length ? v.loaders : (v.installed ? [{ version: v.installed, stable: true }] : []);
    ld.replaceChildren(opt('auto', 'Loader: Auto (newest)' + (v.installed && v.loader === 'auto' ? ' · ' + v.installed : ''), v.loader === 'auto'),
      ...lds.map(l => opt(l.version, 'Loader ' + l.version + (l.stable ? '' : ' (beta)'), v.loader === l.version)));
    $('versionTag').textContent = `FABRIC ${v.game} · LOADER ${v.loader === 'auto' ? (v.installed || 'AUTO') : v.loader}`.toUpperCase();
    $('verMsg').textContent = v.games.length ? '' : 'Offline: version list unavailable.';
  };
  const change = patch => guard(async () => {
    mc.disabled = ld.disabled = true; $('verMsg').textContent = 'Working…';
    try { const msg = await api.versionSet(patch); if (msg) toast(msg); await fill(); }
    finally { mc.disabled = ld.disabled = false; if ($('verMsg').textContent === 'Working…') $('verMsg').textContent = ''; }
  });
  mc.addEventListener('change', () => change({ gameVersion: mc.value }));
  ld.addEventListener('change', () => change({ loaderVersion: ld.value }));
  guard(fill);
}

// ------------------------------------------------------------------ boot
(async () => {
  OrbitScene.panorama($('pano'));
  const d = await api.init();
  Object.assign(S, { settings: d.settings, account: d.account, baseline: d.baseline, totalRamMb: d.totalRamMb });
  S.mode = d.account ? 'online' : 'offline';
  $('versionTag').textContent = (d.version || 'fabric 1.21.11').replace(/^fabric-loader-([\d.]+)-(.+)$/, 'FABRIC $2 · LOADER $1').toUpperCase();
  $('javaHint').textContent = d.javaPath ? `Detected: ${d.javaPath}` : 'No Java 21 found: set a path here.';
  bindField('javaPath', 'javaPath');
  initVersions();
  bindField('extraJvmArgs', 'extraJvmArgs');
  bindField('offlineName', 'offlineName', v => v.replace(/[^A-Za-z0-9_]/g, '').slice(0, 16));
  bindField('stutterMeter', 'stutterMeter');
  bindField('hideWhilePlaying', 'hideWhilePlaying');
  bindField('menuFont', 'menuFont');
  $('boostAsk').checked = S.settings.boostAsk !== false;
  $('boostAsk').addEventListener('change', e => guard(async () => { S.settings = await api.set({ boostAsk: e.target.checked }); }));
  document.body.classList.toggle('reduce-motion', !!S.settings.reduceMotion);
  $('reduceMotion').checked = !!S.settings.reduceMotion;
  $('reduceMotion').addEventListener('change', e => guard(async () => {
    S.settings = await api.set({ reduceMotion: e.target.checked });
    document.body.classList.toggle('reduce-motion', e.target.checked);
  }));
  renderAccount();
  renderRenderer();
  setupRam();
  renderPerf();
  renderMeter(d.stats);
  if (d.log.length) appendLog(d.log);
  setRunning(d.running);
  $('lunarBanner').classList.toggle('hidden', !d.lunarRunning);
  setInterval(checkLunar, 6000);
  renderTune();
  loadWorlds();
  loadServers();
  await guard(loadMods);
  loadTrending();
  initPc();
})();

// ------------------------------------------------------------------ this PC (asks first, undoable)
function renderPc(st) {
  const items = st.items || [];
  $('pcList').replaceChildren(...(items.length ? items.map(i => h('div', { class: 'pc-item' + (i.done ? ' done' : '') },
    h('span', { class: 'pc-dot' }),
    h('div', {}, h('b', {}, i.title), h('small', {}, i.why)),
    h('span', { class: 'pc-state' }, i.done ? (st.changed || []).includes(i.id) ? 'Set by Orbit' : 'Already set' : 'Not set'))) : [h('p', { class: 'note' }, 'Nothing to change on this PC.')]));
  $('pcApplyBtn').disabled = !items.some(i => !i.done);
  $('pcUndoBtn').classList.toggle('hidden', !(st.changed || []).length);
}
async function initPc() {
  const st = await guard(() => api.pcStatus());
  if (!st) return;
  renderPc(st);
  const todo = st.items.filter(i => !i.done);
  if (st.asked || !todo.length) return;
  // First run: ask once, with every change listed and switchable.
  $('pcModalText').textContent = `Orbit found ${todo.length} Windows setting${todo.length > 1 ? 's' : ''} that cost FPS. Pick what to change; you can undo it any time in Tune > FPS Boost.`;
  const boxes = todo.map(i => { const c = h('input', { type: 'checkbox' }); c.checked = true; c.dataset.id = i.id; return c; });
  $('pcChoices').replaceChildren(...todo.map((i, n) => h('label', { class: 'switch-row compact pc-choice' }, boxes[n], h('span', { class: 'switch' }), h('span', {}, i.title, h('small', {}, i.why)))));
  $('pcModal').classList.remove('hidden');
  $('pcOk').onclick = () => guard(async () => {
    $('pcModal').classList.add('hidden');
    await pcApply(boxes.filter(b => b.checked).map(b => b.dataset.id));
  });
  $('pcLater').onclick = () => { $('pcModal').classList.add('hidden'); guard(() => api.pcDismiss()); };
}
async function pcApply(ids) {
  if (!ids.length) { await api.pcDismiss(); return; }
  const r = await api.pcApply(ids);
  renderPc(r);
  if (r.errors && r.errors.length) toast(r.errors.join(' · '), 'error');
  else toast('This PC is tuned for Minecraft. Undo it any time in Tune > FPS Boost.', 'good');
}
$('pcApplyBtn').addEventListener('click', () => guard(async () => {
  const st = await api.pcStatus();
  const todo = st.items.filter(i => !i.done);
  if (!todo.length) return;
  if (await modal('Optimize this PC?', `Orbit will change: ${todo.map(i => i.title).join(', ')}. You can undo it here any time.`, [{ label: 'Cancel', value: false }, { label: 'Optimize', value: true, kind: 'primary' }])) await pcApply(todo.map(i => i.id));
}));
$('pcUndoBtn').addEventListener('click', () => guard(async () => { renderPc(await api.pcUndo()); toast("Orbit's Windows changes are undone."); }));

// The footer shows the version that's actually installed (it used to say 1.0 forever).
if (window.orbit && window.orbit.appVersion) window.orbit.appVersion().then(v => { const el = document.getElementById('appVersion'); if (el && v) el.textContent = 'ORBIT ' + v; }).catch(() => {});
