'use strict';
// After Minecraft crashes: read the crash report, the JVM crash dump (hs_err) and the game log, and name the mod
// (or the driver / memory) behind it, in words a player can act on. Mods are found from the stack: a frame's
// package is matched to the jar that holds it, and mixin handler names carry their mod id ("$abc000$sodium$...").
const fs = require('fs');
const path = require('path');
const { readModInfo, entryNames, readEntry } = require('./modinfo');

// Frames that are never a mod's fault on their own (the game, Java, the loader, Mixin itself).
const CORE = /^(net\.minecraft|com\.mojang|java\.|javax\.|jdk\.|sun\.|org\.lwjgl|net\.fabricmc\.loader|org\.spongepowered|com\.llamalad7|it\.unimi|com\.google|org\.apache|io\.netty|org\.slf4j|kotlin\.|knot\/\/net\.minecraft)/;

/** The newest file in dir whose name matches re and was written after `since` (ms), or null. */
function newest(dir, re, since) {
  try {
    return fs.readdirSync(dir).filter(n => re.test(n)).map(n => path.join(dir, n))
      .map(f => ({ f, t: fs.statSync(f).mtimeMs })).filter(x => x.t >= since - 2000)
      .sort((a, b) => b.t - a.t)[0]?.f || null;
  } catch { return null; }
}

/** Package -> mod index for the enabled jars in modsDir (central directories only: fast). */
function modIndex(modsDir) {
  const byPkg = new Map(), byId = new Map(), byMixin = new Map();
  let files = [];
  try { files = fs.readdirSync(modsDir).filter(n => /\.jar$/i.test(n)); } catch {}
  for (const n of files) {
    const file = path.join(modsDir, n), info = readModInfo(file);
    const mod = { id: info?.id || n, name: info?.name || n, file: n };
    byId.set(mod.id, mod);
    for (const p of info?.provides || []) if (!byId.has(p)) byId.set(p, mod);
    try {   // its mixin configs ("sodium.mixins.json"): Mixin errors name the config, not the mod
      const j = JSON.parse(readEntry(file, 'fabric.mod.json').toString('utf8'));
      for (const m of [].concat(j.mixins || [])) { const c = typeof m === 'string' ? m : m && m.config; if (c) byMixin.set(c, mod); }
    } catch {}
    let names = [];
    try { names = entryNames(file); } catch {}
    for (const e of names) {
      if (!e.endsWith('.class') || e.startsWith('META-INF/')) continue;
      const pkg = e.slice(0, e.lastIndexOf('/')).replace(/\//g, '.');
      if (pkg && !byPkg.has(pkg)) byPkg.set(pkg, mod);
    }
  }
  return { byPkg, byId, byMixin };
}

/** The mod owning a class name, by its package or the nearest parent package. */
function modOfClass(cls, idx) {
  let pkg = cls.slice(0, cls.lastIndexOf('.'));
  while (pkg) {
    const m = idx.byPkg.get(pkg);
    if (m) return m;
    pkg = pkg.includes('.') ? pkg.slice(0, pkg.lastIndexOf('.')) : '';
  }
  return null;
}

/** Mods named by a stack trace, most likely first: mixin handlers and mod frames, counted, the top frames weighted. */
function blameStack(text, idx) {
  const score = new Map();
  const add = (m, w) => { if (m) score.set(m, (score.get(m) || 0) + w); };
  if (/(?:Error|Exception): [^\n]*\borbit[./]agent\b/.test(text)) add(ORBIT, 100);   // e.g. NoClassDefFoundError: orbit/agent/HudEditor
  const frames = [...text.matchAll(/^\s*at (?:[\w.-]+\/\/)?([\w.$]+)\.([\w$<>]+)\(/gm)];
  frames.slice(0, 40).forEach(([, cls, method], i) => {
    const w = i < 8 ? 3 : 1;
    for (const h of method.matchAll(/\$[a-z]{3}\d{3}\$([a-z0-9_-]+)\$/g)) add(idx.byId.get(h[1]), w);   // mixin handler: $zcm000$architectury$...
    if (/^(orbit\.|net\.minecraft\.Orbit)/.test(cls)) add(ORBIT, w);
    else if (!CORE.test(cls)) add(modOfClass(cls, idx), w);
  });
  return [...score.entries()].sort((a, b) => b[1] - a[1]).map(e => e[0]);
}
const ORBIT = { id: 'orbit', name: 'Orbit itself', file: null };

/** First "Exception/Error: message" line of a trace, trimmed. */
const headline = t => (/^(?:Caused by: )?([\w.$]+(?:Exception|Error)(?::[^\r\n]*)?)\r?$/m.exec(t || '') || [])[1]?.slice(0, 200) || '';

/**
 * { title, cause, mods: [{id, name, file}], fix, startup } or null when nothing points anywhere.
 * opts: { exitCode, log (text), gameDir, modsDir, since (ms), joined (bool) }
 */
function diagnose({ exitCode, log = '', gameDir, modsDir, since = 0, joined = false }) {
  const read = f => { try { return f ? fs.readFileSync(f, 'utf8') : ''; } catch { return ''; } };
  const report = read(newest(path.join(gameDir, 'crash-reports'), /^crash-.*\.txt$/, since));
  const hserr = read(newest(path.join(gameDir, 'logs'), /^hs_err_.*\.log$/, since));
  const startup = !joined;
  let idx = null;
  const index = () => (idx ||= modIndex(modsDir));
  const out = (title, cause, mods, fix) => ({ title, cause, mods: mods.filter(Boolean).filter(m => m.file || m === ORBIT).slice(0, 3), fix, startup });

  // 1. Fabric refused the mod set: it names the mods and what they need.
  const res = /(?:Incompatible mods? (?:set|found)|Mod resolution (?:encountered|failed))[^\n]*\n((?:.*\n){1,30})/i.exec(log);
  if (res) {
    const lines = res[1].split('\n').filter(l => /^\s*-\s*(Mod|Replace|Remove|Install)/i.test(l.replace(/^\[.*?\]:?\s*/, ''))).slice(0, 4).map(l => l.replace(/^.*?-\s*/, ''));
    // the mod that "requires" / "is incompatible" is the one to blame, not the dependency the solution lines name first
    const ids = [...res[1].matchAll(/^.*\(([a-z0-9_-]+)\)[^\n]*\b(?:requires|is incompatible|breaks)\b.*$/gim), ...res[1].matchAll(/\(([a-z0-9_-]+)\)/g)].map(m => index().byId.get(m[1]));
    return out('Mods don\'t fit together', lines.join('\n') || 'Fabric found mods that need something missing or clash with each other.', ids, 'Turn off the mod named first, or update it in Mods.');
  }
  // 2. Out of memory.
  if (/OutOfMemoryError|insufficient memory for the Java Runtime/.test(log + report + hserr)) {
    return out('Ran out of memory', /Java heap space/.test(log + report) ? 'Minecraft used all the RAM Orbit gives it.' : 'Windows had no free memory left for Java.', [],
      /Java heap space/.test(log + report) ? 'Raise RAM in Settings (or turn off heavy mods).' : 'Close other programs, or lower RAM in Settings so Windows keeps some.');
  }
  // 3. Native crash: the graphics driver or a mod's native code.
  if (hserr) {
    const frame = (/# Problematic frame:\s*\n#\s*(.+)/.exec(hserr) || [])[1] || '';
    if (/\[(atio6axx|amdvlk64|atig6pxx|amdxx64|nvoglv64|nvwgf2umx|ig\w+icd64|igxelpicd64)\.dll/i.test(frame)) {
      const amd = /atio|amd|atig/i.test(frame);
      return out('Graphics driver crashed', `The ${amd ? 'AMD' : /nv/i.test(frame) ? 'NVIDIA' : 'Intel'} driver crashed inside ${frame.match(/\[([^+\]]+)/)[1]}.`, blameStack(hserr, index()),
        'Update the graphics driver. If it keeps happening, switch the renderer (OpenGL / Vulkan) in Settings.');
    }
    const j = /^j\s+([\w.$]+)\./m.exec(hserr.replace(/\//g, '.'));
    const m = j && !CORE.test(j[1]) ? modOfClass(j[1], index()) : null;
    if (m) return out('A mod crashed Java', `Native crash in ${m.name} (${frame.trim().slice(0, 120)}).`, [m], `Turn off ${m.name}.`);
  }
  // 4. Mixin failures name their mod.
  const mx = /Mixin apply for mod ([\w-]+) failed|from mod ([\w-]+)\][^\n]*(?:failed|InvalidInjection)|Critical injection failure[^\n]*?([\w-]+)\.mixins\.json/i.exec(log + '\n' + report);
  if (mx) {
    const m = index().byId.get(mx[1] || mx[2] || mx[3]);
    if (m) return out('A mod failed to load', `${m.name} could not patch Minecraft (a Mixin failed). It is probably built for another version.`, [m], `Turn off or update ${m.name}.`);
  }
  // 5. Fabric names the mod whose entrypoint threw ("... for entrypoint 'client' provided by 'sodium'").
  const ep = /entrypoint '[\w:-]+' provided by '([\w-]+)'/.exec(log + '\n' + report);
  const epMod = ep && index().byId.get(ep[1]);
  if (epMod) return out(`${epMod.name} crashed`, `${headline(report || log) || 'It threw an error while starting.'}\nIt failed while starting up.`, [epMod], `Turn off or update ${epMod.name}.`);
  // 6. A Java crash report or exception: blame by stack.
  // No crash report: the LAST exception in the log is the one that ended the game (earlier ones are usually harmless:
  // a sign-in 401, a missing sound). Network and sign-in errors never close the game, so they are skipped.
  const benign = /authlib|InvalidCredentials|UnknownHost|SocketTimeout|ConnectException|SSLHandshake|Status: 40[13]/;
  const starts = [...log.matchAll(/(?:^|\n)((?:Exception in thread|[\w.$]+(?:Exception|Error)(?::|\r?\n))[^\n]*)/g)].filter(m => !benign.test(m[1]));
  const last = starts.length ? starts[starts.length - 1] : null;
  const trace = report || (last ? log.slice(last.index, last.index + 8000) : '');
  if (trace) {
    const cfg = [...trace.slice(0, 4000).matchAll(/([\w.-]+\.json)/g)].map(m => index().byMixin.get(m[1])).find(Boolean);   // a Mixin config named in the fatal error
    if (cfg) return out(`${cfg.name} failed to load`, `${headline(trace) || 'A Mixin error.'}\n${cfg.name} could not patch Minecraft. It is probably built for another version.`, [cfg], `Turn off or update ${cfg.name}.`);
    const mods = blameStack(trace, index());
    const what = headline(trace);
    if (mods[0] === ORBIT) return out('Orbit crashed', `${what}\nThe crash is in Orbit's own code.`, [ORBIT], 'Send the crash report to the Orbit owner (Console tab > Copy).');
    if (mods.length) return out(`${mods[0].name} crashed`, what || `The crash happened inside ${mods[0].name}.`, mods, `Turn off ${mods[0].name}${mods[1] ? ` (or ${mods[1].name})` : ''}.`);
    if (what) return out('Minecraft crashed', what, [], startup ? 'No mod is named in the crash. "Find the bad mod" tests your mods for you.' : 'No mod is named in the crash.');
  }
  // 7. Known exit codes.
  const u = exitCode >>> 0;
  if (u === 0xC0000409 || u === 0xCFFFFFFF || u === 0xC0000005) {
    return out('Minecraft crashed (native)', `Exit code 0x${u.toString(16).toUpperCase()}: crashed in native code, usually the graphics driver or a mod that renders.`, [],
      startup ? 'Update the graphics driver, or "Find the bad mod".' : 'Update the graphics driver; if it repeats, switch renderer in Settings.');
  }
  return null;
}

/**
 * Halves the suspects until one is left. trial(offIds) turns those off (plus whatever then can't load), starts the
 * game, and resolves { outcome: 'ok' | 'crash', off: Set of every id that was really off }.
 * Resolves { result: 'nocrash' | 'found' | 'many' | 'notmod', id?, left? }.
 */
async function findBad(start, trial, onRound = () => {}) {
  if ((await trial([])).outcome !== 'crash') return { result: 'nocrash' };
  let suspects = start;
  for (let round = 1; suspects.length > 1 && round <= 16; round++) {
    // Turning a library off also turns off what needs it, which can sweep every suspect back in: then try the other half.
    const mid = Math.ceil(suspects.length / 2);
    let next = suspects;
    for (const half of [suspects.slice(0, mid), suspects.slice(mid)]) {
      onRound(round, suspects.length);
      const { outcome, off } = await trial(half);
      next = outcome === 'crash' ? suspects.filter(id => !off.has(id)) : suspects.filter(id => off.has(id));
      if (next.length < suspects.length) break;
    }
    if (next.length === suspects.length) break;   // neither half narrowed it down
    suspects = next;
  }
  // Confirm: with just that one off, it must start (otherwise the crash is not a mod's).
  if (suspects.length === 1 && (await trial(suspects)).outcome === 'ok') return { result: 'found', id: suspects[0] };
  if (suspects.length === 1) return { result: 'notmod', left: [] };
  return { result: suspects.length ? 'many' : 'notmod', left: suspects.slice(0, 5) };
}

module.exports = { diagnose, blameStack, modIndex, modOfClass, findBad, ORBIT };

if (require.main === module) {   // self-check: node src/crash.js
  const assert = require('assert');
  const idx = { byPkg: new Map([['me.jellysquid.mods.sodium.client', { id: 'sodium', name: 'Sodium', file: 's.jar' }]]), byId: new Map([['architectury', { id: 'architectury', name: 'Architectury', file: 'a.jar' }]]) };
  assert.strictEqual(modOfClass('me.jellysquid.mods.sodium.client.render.X', idx).id, 'sodium');
  const t = 'java.lang.IllegalStateException: boom\n\tat knot//net.minecraft.class_757.wrapOperation$zcm000$architectury$wrapRenderScreen(class_757.java:1)\n\tat me.jellysquid.mods.sodium.client.render.X.y(X.java:1)\n';
  assert.deepStrictEqual(blameStack(t, idx).map(m => m.id), ['architectury', 'sodium']);
  assert.strictEqual(blameStack('\tat knot//net.minecraft.OrbitPauseScreen.method_1(Unknown Source)\n', idx)[0], ORBIT);
  assert.strictEqual(headline(t), 'java.lang.IllegalStateException: boom');
  const os = require('os'), dir = fs.mkdtempSync(path.join(os.tmpdir(), 'orbit-crash-'));   // the sign-in 401 earlier in the log is not the crash
  const d = diagnose({ exitCode: 1, gameDir: dir, modsDir: dir, log: 'x\ncom.mojang.authlib.exceptions.InvalidCredentialsException: Status: 401\n\tat a.b(c)\nlater\njava.lang.IllegalStateException: real one\n\tat q.r(s)\n' });
  assert.ok(d && /real one/.test(d.cause), JSON.stringify(d));
  fs.rmSync(dir, { recursive: true, force: true });
  // bisect: 'bad' crashes; 'lib' is needed by 'bad' and 'x' (turning lib off turns them off too)
  const deps = { bad: ['lib'], x: ['lib'] }, ids = ['a', 'lib', 'b', 'x', 'c', 'bad', 'd', 'e', 'f'];
  const sim = async offIds => {
    const off = new Set(offIds);
    for (const [m, ds] of Object.entries(deps)) if (ds.some(d => off.has(d))) off.add(m);
    return { outcome: off.has('bad') ? 'ok' : 'crash', off };
  };
  findBad(ids, sim).then(r => {
    assert.deepStrictEqual(r, { result: 'found', id: 'bad' });
    return findBad(ids, async o => ({ outcome: 'crash', off: new Set(o) }));
  }).then(r => {
    assert.strictEqual(r.result, 'notmod');
    return findBad(ids, async o => ({ outcome: 'ok', off: new Set(o) }));
  }).then(r => { assert.strictEqual(r.result, 'nocrash'); console.log('crash ok'); });
}
