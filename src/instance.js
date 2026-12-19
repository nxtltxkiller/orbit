'use strict';
// The Orbit game folder: mods copied from Lunar, settings copied from
// .minecraft, and the big folders (worlds, packs, screenshots) shared with
// .minecraft through junctions so nothing is duplicated.
const fs = require('fs');
const path = require('path');
const P = require('./paths');
const { readModInfo, readIcon, readEntry, usesOpenGL } = require('./modinfo');
const { cmpVer } = require('./game');

const MODS = path.join(P.INSTANCE, 'mods');
const SHARED_DIRS = ['saves', 'resourcepacks', 'shaderpacks', 'screenshots', 'schematics'];
const COPIED_FILES = ['options.txt', 'servers.dat'];

// VulkanMod replaces the OpenGL renderer; these either refuse to load next to
// it (Sodium declares vulkanmod in "breaks") or hook OpenGL rendering directly.
// Xaero's minimap/world map (any xaero* id) crash at startup next to VulkanMod (mixin into GameRenderer).
// Essential draws its menus with raw OpenGL calls (glGetIntegerv): under VulkanMod that is a native crash (0xC0000409)
// the moment its pause menu opens (two hs_err logs, 2026-11-20/21).
const OFF_IN_VULKAN = new Set(['sodium', 'sodium-extra', 'moreculling', 'immediatelyfast', 'iris', 'reeses-sodium-options',
  'exordium', 'nvidium', 'betterblockentities', 'distanthorizons', 'voxy', 'essential-container', 'essential']);
const offInVulkan = id => OFF_IN_VULKAN.has(id) || /^xaero/.test(id);
const OFF_IN_OPENGL = new Set(['vulkanmod']);

// Fabric version predicates ("*", ">=1.2", "<0.5 >0.3", "~1.2", "^1.2", "1.2.x", or an array = any of).
// ponytail: no pre-release ordering (1.0-beta == 1.0); Fabric's own check is the final word at launch.
function satisfies(version, pred) {
  if (Array.isArray(pred)) return pred.some(p => satisfies(version, p));
  const v = String(version).split('+')[0];
  return String(pred).trim().split(/\s+/).every(p => {
    const [, op = '', want] = p.match(/^(>=|<=|>|<|=|~|\^)?(.*)$/);
    if (want === '*' || want === '') return true;
    const w = want.split('+')[0].replace(/(\.[x*])+$/i, '');
    const c = cmpVer(v, w);
    const nums = w.split('.').map(Number);
    const bump = i => nums.slice(0, i).map((n, k) => (k === i - 1 ? n + 1 : n)).join('.');
    switch (op) {
      case '>=': return c >= 0; case '<=': return c <= 0; case '>': return c > 0; case '<': return c < 0;
      case '~': return c >= 0 && cmpVer(v, bump(Math.min(2, nums.length))) < 0;
      case '^': return c >= 0 && cmpVer(v, bump(1)) < 0;
      default: return /[x*]$/i.test(want) ? cmpVer(v.split('.').slice(0, nums.length).join('.'), w) === 0 : c === 0;
    }
  });
}

function copyDir(src, dst) {
  if (!fs.existsSync(src)) return;
  fs.mkdirSync(dst, { recursive: true });
  for (const e of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, e.name), d = path.join(dst, e.name);
    if (e.isDirectory()) copyDir(s, d);
    else fs.copyFileSync(s, d);
  }
}

function linkShared(name, log) {
  const target = path.join(P.MC, name);
  const link = path.join(P.INSTANCE, name);
  fs.mkdirSync(target, { recursive: true });
  let st = null;
  try { st = fs.lstatSync(link); } catch {}
  if (st && st.isSymbolicLink()) return;
  if (st) {
    // A real folder is here (the game made it before import). Only replace it if empty.
    if (fs.readdirSync(link).length) { log(`kept existing ${name}\\ (not empty)`); return; }
    fs.rmdirSync(link);
  }
  fs.symlinkSync(target, link, 'junction');
}

/** Re-creates any missing shared-folder links (after a data move, say). Real folders are kept. */
function ensureShared(log = () => {}) {
  if (!fs.existsSync(P.INSTANCE)) return;
  for (const name of SHARED_DIRS) linkShared(name, log);
}

/** Copies Lunar's mods (newest jar per mod id) and .minecraft's settings into the instance. */
function importFromLunar(log = () => {}) {
  if (!fs.existsSync(P.LUNAR_MODS)) throw new Error(`Lunar mods folder not found: ${P.LUNAR_MODS}`);
  fs.mkdirSync(MODS, { recursive: true });

  const best = new Map();
  const skipped = [];
  for (const f of fs.readdirSync(P.LUNAR_MODS)) {
    const full = path.join(P.LUNAR_MODS, f);
    // Disabled jars stay out, except VulkanMod, which Orbit switches on per renderer.
    if (!f.endsWith('.jar') && !/^vulkanmod.*\.jar\.disabled$/i.test(f)) continue;
    const info = readModInfo(full);
    if (!info || !info.id) continue;
    const prev = best.get(info.id);
    if (!prev || cmpVer(info.version, prev.version) > 0) {
      if (prev) skipped.push(`${prev.file} (older ${info.id})`);
      best.set(info.id, { ...info, file: f, full });
    } else {
      skipped.push(`${f} (older ${info.id})`);
    }
  }

  for (const f of fs.readdirSync(MODS)) if (/\.jar(\.disabled)?$/i.test(f)) fs.unlinkSync(path.join(MODS, f));
  for (const m of best.values()) fs.copyFileSync(m.full, path.join(MODS, m.file.replace(/\.disabled$/i, '')));
  log(`imported ${best.size} mods` + (skipped.length ? `, skipped duplicates: ${skipped.join(', ')}` : ''));

  copyDir(path.join(P.MC, 'config'), path.join(P.INSTANCE, 'config'));
  for (const f of COPIED_FILES) {
    const src = path.join(P.MC, f);
    if (fs.existsSync(src)) fs.copyFileSync(src, path.join(P.INSTANCE, f));
  }
  log('copied config\\, options.txt, servers.dat');

  for (const d of SHARED_DIRS) linkShared(d, log);
  log(`shared with .minecraft: ${SHARED_DIRS.join(', ')}`);
  return { mods: best.size, skipped };
}

function isImported() {
  return fs.existsSync(MODS) && fs.readdirSync(MODS).some(f => /\.jar(\.disabled)?$/i.test(f));
}

/**
 * Enables/disables jars for the chosen renderer. overrides = { "vulkan:modid": false, ... }
 * lets the user flip any mod per renderer. Returns the mod list for the UI.
 */
// Mods Orbit deletes on every launch, for every player (owner's call, 2026-11-22): Quick Flick automates aim
// (ban risk), Marlow Crystal Optimizer duplicates ClientSideCrystals.
const REMOVED = new Set(['quick_flick', 'marlowcrystal']);
// The OneClient-style extras main.js fetches from Modrinth (BUNDLE_MODS) go in switched off: each renders or ticks,
// and the target is 2000+ FPS. The player turns them on in Mods. (Value = tag shown in Mods; none yet.)
const DEFAULT_OFF = new Map(['controlify', 'skinlayers3d', 'waveycapes', 'lootbeams', 'cleanf3', 'detailabreconst',
  'lambdynlights', 'betternightvision', 'optigui'].map(id => [id, '']));
// Libraries those pull in: loaded only while an enabled mod needs them, unless the player set them by hand.
const AUTO_LIBS = new Set(['resourcefulconfig']);
const needs = (m, lib) => (m.depends || []).some(d => d === lib.id || (lib.provides || []).includes(d));
function applyRenderer(renderer, overrides = {}) {
  const list = [];
  if (!fs.existsSync(MODS)) return list;
  // Gnetum caches only the HUD elements it knew at startup; Orbit's agent registers its HUD later, so "unknown" elements
  // must be cached too, or Orbit's HUD redraws every frame (bench 2026-12-06: ~1680 -> ~1900 FPS, 58 redraws/s).
  try {
    const g = path.join(P.INSTANCE, 'config', 'gnetum.json'), j = JSON.parse(fs.readFileSync(g, 'utf8'));
    if (j.map && ((j.map._unknown_ || {}).enabled || {}).value !== 'ON') { j.map._unknown_ = { enabled: { value: 'ON' } }; fs.writeFileSync(g, JSON.stringify(j, null, 2)); }
  } catch {}
  // Sodium Extra's fog hooks run a ThreadLocal lookup per chunk section, every frame, even with its fog settings off
  // (2026-12-20: 5% of the render thread; without them 1% low 445 -> 485 turning on the spot). Off until they are used.
  try {
    const opts = path.join(P.INSTANCE, 'config', 'sodium-extra-options.json'), file = path.join(P.INSTANCE, 'config', 'sodium-extra.properties');
    const fog = (JSON.parse(fs.readFileSync(opts, 'utf8')).render_settings || {}).fog_settings || {}, at = fog.atmospheric || {};
    const used = !!(fog.advanced || fog.multi_dimension_fog_control || (fog.protected_gameplay || {}).enabled_when_allowed || at.distance_chunks || (at.start_percent ?? 100) !== 100 || (at.cloud_fog_percent ?? 100) !== 100 || (at.shape_mode || 'VANILLA') !== 'VANILLA');
    const was = fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : '', rest = was.split(/\r?\n/).filter(l => !/^mixin\.fog=false$/.test(l)).join('\n').replace(/\n*$/, '\n');
    const now = used ? rest : rest + 'mixin.fog=false\n';
    if (now !== was) fs.writeFileSync(file, now);
  } catch {}
  // Iris with shaders off still wraps the whole world render: bench 2026-12-05 (redstone world) +9% avg, +11% p10 FPS
  // without it. So Iris only loads while a shader pack is switched on (or the player turned it on in Mods).
  let shadersOn = false;
  try { shadersOn = /^enableShaders\s*=\s*true/m.test(fs.readFileSync(path.join(P.INSTANCE, 'config', 'iris.properties'), 'utf8')); } catch {}
  for (const f of fs.readdirSync(MODS)) {
    if (!/\.jar(\.disabled)?$/i.test(f)) continue;
    const info = readModInfo(path.join(MODS, f)) || { id: f, name: f, version: '', description: '', iconPath: null, breaks: {} };
    if (REMOVED.has(info.id)) { try { fs.rmSync(path.join(MODS, f), { force: true }); } catch {} continue; }   // removed from Orbit for everyone
    // Vulkan: the known list, plus any mod that declares it breaks VulkanMod or calls OpenGL itself (scanned once, cached)
    const vkClash = renderer === 'vulkan' && info.id !== 'vulkanmod' && ('vulkanmod' in (info.breaks || {}) || 'vulkanmod' in (info.conflicts || {}) || usesOpenGL(path.join(MODS, f)));
    const blocked = (renderer === 'vulkan' ? offInVulkan(info.id) || vkClash : OFF_IN_OPENGL.has(info.id)) || (info.id === 'iris' && !shadersOn);
    const key = `${renderer}:${info.id}`;
    list.push({ ...info, file: f, enabled: key in overrides ? !!overrides[key] : !blocked && !DEFAULT_OFF.has(info.id), blocked, tag: DEFAULT_OFF.get(info.id) || undefined, clash: vkClash && !offInVulkan(info.id) ? 'Uses OpenGL directly: off in Vulkan' : undefined });
  }
  {   // auto libraries: on only while something enabled needs them (fixpoint: OneConfig itself needs PolyCompose)
    const libs = list.filter(m => AUTO_LIBS.has(m.id) && !m.blocked && !(`${renderer}:${m.id}` in overrides));
    for (const l of libs) l.enabled = false;
    for (let changed = true; changed;) {
      changed = false;
      for (const l of libs) if (!l.enabled && list.some(m => m.enabled && needs(m, l))) { l.enabled = true; changed = true; }
    }
  }
  resolveClashes(list);
  {   // a mod that needs a switched-off mod would stop the game starting: switch it off too
    for (let changed = true; changed;) {
      changed = false;
      const on = new Set(list.filter(m => m.enabled).flatMap(m => [m.id, ...(m.provides || [])]));
      for (const m of list) {
        const missing = m.enabled && (m.depends || []).find(d => list.some(x => (x.id === d || (x.provides || []).includes(d)) && !x.enabled) && !on.has(d));
        if (missing) { m.enabled = false; m.clash = `Needs ${missing}, which is off`; changed = true; }
      }
    }
  }
  for (const m of list) {
    const target = m.file.replace(/\.disabled$/i, '') + (m.enabled ? '' : '.disabled');
    if (m.file !== target) fs.renameSync(path.join(MODS, m.file), path.join(MODS, target));
    m.file = target;
  }
  return list.sort((a, b) => a.name.localeCompare(b.name));
}

/**
 * Turns off what would make Fabric refuse to start, even if the player switched it on: a second copy
 * of the same mod (the older one goes) and a mod another enabled mod declares in "breaks" (the broken
 * one goes, so Sodium-style core mods stay). Sets m.clash to the reason, for the badge and the log.
 */
function resolveClashes(list) {
  const on = new Map();
  for (const m of list.filter(x => x.enabled).sort((a, b) => cmpVer(b.version, a.version))) {
    if (on.has(m.id)) { m.enabled = false; m.clash = `Older copy of ${on.get(m.id).name}`; } else on.set(m.id, m);
  }
  for (const a of list) {
    if (!a.enabled) continue;
    for (const [id, pred] of Object.entries(a.breaks || {})) {
      const b = on.get(id);
      if (b && b !== a && b.enabled && satisfies(b.version, pred)) { b.enabled = false; b.clash = `Clashes with ${a.name}`; }
    }
  }
}

/**
 * Orbit Boost is retired: installs from before 2026-11-14 (setup 1.0.0) carry its one jar with 57 mods
 * nested inside. Unpack those as normal jars (minus Baritone and any mod id already present), then move
 * the Boost jar to .orbit\mods-replaced. Returns true if VulkanMod (which Boost had built in) is missing.
 */
function unboost(log = () => {}) {
  if (!fs.existsSync(MODS)) return false;
  const boosts = fs.readdirSync(MODS).filter(f => /\.jar(\.disabled)?$/i.test(f) && readModInfo(path.join(MODS, f))?.id === 'orbitboost');
  const idsNow = () => new Set(fs.readdirSync(MODS).filter(f => /\.jar(\.disabled)?$/i.test(f)).map(f => readModInfo(path.join(MODS, f))?.id));
  if (!boosts.length) return false;
  const keep = path.join(P.DATA, 'mods-replaced');
  fs.mkdirSync(keep, { recursive: true });
  for (const b of boosts) {
    const full = path.join(MODS, b);
    const meta = JSON.parse(readEntry(full, 'fabric.mod.json').toString('utf8'));
    let added = 0;
    for (const { file } of meta.jars || []) {
      const name = path.basename(file);
      if (/^baritone/i.test(name)) continue;
      const dest = path.join(MODS, name);
      if (fs.existsSync(dest)) continue;
      const have = idsNow();
      fs.writeFileSync(dest, readEntry(full, file));
      // Skip Boost's own libraries: non-mod jars (VulkanMod's lwjgl) and loose Fabric API modules
      // (fabric-api already carries them; loose copies make Fabric see duplicates).
      const id = readModInfo(dest)?.id;
      if (!id || have.has(id) || /^org_lwjgl|^fabric-(?!api$|language-kotlin$)/.test(id)) fs.unlinkSync(dest); else added++;
    }
    fs.renameSync(full, path.join(keep, b));
    log(`Orbit Boost removed: unpacked ${added} of its mods, jar moved to mods-replaced`);
  }
  return !idsNow().has('vulkanmod');
}

function modIcon(file, iconPath) {
  return readIcon(path.join(MODS, file), iconPath);
}

module.exports = { unboost, importFromLunar, isImported, applyRenderer, modIcon, ensureShared, MODS, satisfies, resolveClashes };
