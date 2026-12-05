'use strict';
// Consent-first Windows tweaks for Minecraft. Orbit asks before changing anything, changes only
// per-user settings that need no admin rights, and records the previous values so every change can
// be undone. Nothing here runs unless the player clicks Optimize.
const { execFile } = require('child_process');
const os = require('os');

const run = (cmd, args) => new Promise(resolve => {
  execFile(cmd, args, { windowsHide: true, timeout: 15000 }, (err, stdout) => resolve({ ok: !err, out: String(stdout || '') }));
});

// reg.exe wrappers: value as a string (REG_DWORD returned as a number), or null if unset.
async function regGet(key, name) {
  const r = await run('reg', ['query', key, '/v', name]);
  if (!r.ok) return null;
  const m = new RegExp(`\\s${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\s+(REG_\\w+)\\s+(.*)`, 'i').exec(r.out);
  if (!m) return null;
  return m[1] === 'REG_DWORD' ? parseInt(m[2], 16) : m[2].trim();
}
async function regSet(key, name, type, value) {
  const r = await run('reg', ['add', key, '/v', name, '/t', type, '/d', String(value), '/f']);
  if (!r.ok) throw new Error(`Could not change ${name}.`);
}
async function regRestore(key, name, type, previous) {
  if (previous === null || previous === undefined) await run('reg', ['delete', key, '/v', name, '/f']);
  else await regSet(key, name, type, previous);
}

const HIGH_PERF = '8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c';
const ULTIMATE = 'e9a42b02-d5df-448d-aa00-03f14749eb61';
async function activeScheme() {
  const r = await run('powercfg', ['/getactivescheme']);
  const m = /([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/i.exec(r.out);
  return m ? m[1].toLowerCase() : null;
}

const GAMEBAR = 'HKCU\\Software\\Microsoft\\GameBar';
const DVR_STORE = 'HKCU\\System\\GameConfigStore';
const DVR_CAPTURE = 'HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\GameDVR';
const GPU_PREFS = 'HKCU\\Software\\Microsoft\\DirectX\\UserGpuPreferences';

/** Each tweak: whether it is already done, how to apply it (returning what to restore), how to undo. */
function tweaks(javaw) {
  return [
    {
      id: 'power', title: 'High performance power plan',
      why: 'Stops Windows lowering CPU clocks and parking cores in the middle of a fight.',
      done: async () => [HIGH_PERF, ULTIMATE].includes(await activeScheme()),
      apply: async () => { const previous = await activeScheme(); const r = await run('powercfg', ['/setactive', HIGH_PERF]); if (!r.ok) throw new Error('Windows refused the power plan change.'); return { previous }; },
      undo: async s => { if (s.previous) await run('powercfg', ['/setactive', s.previous]); },
    },
    {
      id: 'gamemode', title: 'Windows Game Mode',
      why: 'Windows puts the game first and holds back updates and background work while you play.',
      done: async () => (await regGet(GAMEBAR, 'AutoGameModeEnabled')) !== 0,
      apply: async () => { const previous = await regGet(GAMEBAR, 'AutoGameModeEnabled'); await regSet(GAMEBAR, 'AutoGameModeEnabled', 'REG_DWORD', 1); return { previous }; },
      undo: async s => regRestore(GAMEBAR, 'AutoGameModeEnabled', 'REG_DWORD', s.previous),
    },
    {
      id: 'gamedvr', title: 'Turn off background recording',
      why: 'Xbox Game Bar can record your gameplay in the background all the time, which costs FPS.',
      done: async () => (await regGet(DVR_STORE, 'GameDVR_Enabled')) === 0 && (await regGet(DVR_CAPTURE, 'AppCaptureEnabled')) === 0,
      apply: async () => {
        const previous = { store: await regGet(DVR_STORE, 'GameDVR_Enabled'), capture: await regGet(DVR_CAPTURE, 'AppCaptureEnabled') };
        await regSet(DVR_STORE, 'GameDVR_Enabled', 'REG_DWORD', 0);
        await regSet(DVR_CAPTURE, 'AppCaptureEnabled', 'REG_DWORD', 0);
        return { previous };
      },
      undo: async s => { await regRestore(DVR_STORE, 'GameDVR_Enabled', 'REG_DWORD', s.previous.store); await regRestore(DVR_CAPTURE, 'AppCaptureEnabled', 'REG_DWORD', s.previous.capture); },
    },
    {
      id: 'gpu', title: 'Run Minecraft on your fast GPU',
      why: 'Your PC has more than one graphics chip. This tells Windows to always give Java the high-performance one.',
      applies: async () => (await gpuCount()) > 1 && !!javaw,
      done: async () => /GpuPreference=2;/.test((await regGet(GPU_PREFS, javaw)) || ''),
      apply: async () => { const previous = await regGet(GPU_PREFS, javaw); await regSet(GPU_PREFS, javaw, 'REG_SZ', 'GpuPreference=2;'); return { previous }; },
      undo: async s => regRestore(GPU_PREFS, javaw, 'REG_SZ', s.previous),
    },
  ];
}

async function gpuCount() {
  const r = await run('powershell', ['-NoProfile', '-Command', '(Get-CimInstance Win32_VideoController | Measure-Object).Count']);
  return parseInt(r.out, 10) || 1;
}

/** Status of every tweak that applies to this PC: [{ id, title, why, done }]. */
async function status(javaw) {
  if (os.platform() !== 'win32') return [];
  const out = [];
  for (const t of tweaks(javaw)) {
    if (t.applies && !await t.applies()) continue;
    out.push({ id: t.id, title: t.title, why: t.why, done: await t.done() });
  }
  return out;
}

/** Applies the chosen tweaks; returns restore data to keep in settings (merged by id). */
async function apply(ids, javaw) {
  const saved = {}, errors = [];
  for (const t of tweaks(javaw)) {
    if (!ids.includes(t.id)) continue;
    try { if (!await t.done()) saved[t.id] = await t.apply(); } catch (e) { errors.push(`${t.title}: ${e.message}`); }
  }
  return { saved, errors };
}

/** Puts back every value Orbit changed. */
async function undo(savedAll, javaw) {
  for (const t of tweaks(javaw)) if (savedAll && savedAll[t.id]) { try { await t.undo(savedAll[t.id]); } catch {} }
}

module.exports = { status, apply, undo };
