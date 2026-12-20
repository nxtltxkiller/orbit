'use strict';
// Orbit's HUD layout: stored as config/orbit/hud.properties in the game folder, where Orbit's
// agent (agent/src/orbit/agent/Hud.java) reads it and draws the HUD. The agent re-reads the file
// twice a second, so saving here updates a running game.
//
// Positions follow Lunar's model: an anchor (topLeft ... bottomRight, plus bottomCenterLeft/Right
// beside the hotbar), an x/y offset in GUI pixels, and a scale. That makes importing a Lunar
// profile (settings/game/<profile>/mods.json) a direct copy.
const fs = require('fs');
const path = require('path');
const P = require('./paths');
const { readEntry } = require('./modinfo');

const FILE = path.join(P.INSTANCE, 'config', 'orbit', 'hud.properties');
const LUNAR = path.join(process.env.USERPROFILE || '', '.lunarclient', 'settings', 'game');

// Module ids, their defaults, and the Lunar mod each one imports from.
const BASE = { color: 'ffffff', bg: '6f000000', outline: 'ffffffff', shadow: true, scale: 1 };
const DEFAULTS = {
  keystrokes: { on: true, anchor: 'topRight', x: -4, y: 24, bg: '66000000', pressedBg: 'ccffffff', pressedColor: '000000', mouse: true, space: true, cps: true },
  cps: { on: true, anchor: 'topRight', x: -4, y: 4, right: true, brackets: false },
  fps: { on: true, anchor: 'topLeft', x: 4, y: 4, brackets: false },
  ping: { on: true, anchor: 'topLeft', x: 4, y: 22, brackets: false },
  coords: { on: false, anchor: 'topLeft', x: 4, y: 40, facing: true },
  armor: { on: true, anchor: 'bottomRight', x: -4, y: -4, bg: '00000000', outline: '00000000', durability: 'right', hand: true },
  totems: { on: true, anchor: 'bottomCenterRight', x: 4, y: -3, bg: '00000000', outline: '00000000', showZero: true },
  day: { on: false, anchor: 'topLeft', x: 4, y: 90, brackets: false },
  speed: { on: false, anchor: 'bottomCenterLeft', x: -4, y: -3, brackets: false },
  clock: { on: false, anchor: 'topCenter', x: 0, y: 4, h24: true, brackets: false },
  effects: { on: true, anchor: 'middleLeft', x: 4, y: 0 },
};
const LUNAR_IDS = { KEYSTROKES: 'keystrokes', CPS: 'cps', FPS: 'fps', PING: 'ping', COORDINATES: 'coords', ARMORSTATUS: 'armor',
  TOTEM_COUNTER: 'totems', DAY_COUNTER: 'day', MOMENTUM: 'speed', CLOCK: 'clock' };

function defaults() {
  return { enabled: true, modules: Object.fromEntries(Object.entries(DEFAULTS).map(([id, d]) => [id, { ...BASE, ...d }])) };
}

function read() {
  const layout = defaults();
  let text;
  try { text = fs.readFileSync(FILE, 'utf8'); } catch { return layout; }
  for (const line of text.split(/\r?\n/)) {
    const m = /^([\w]+)\.([\w]+)=(.*)$/.exec(line.trim());
    if (!m) continue;
    const [, id, key, raw] = m;
    const value = raw === 'true' ? true : raw === 'false' ? false : /^-?\d+(\.\d+)?$/.test(raw) && !['color', 'bg', 'outline', 'pressedBg', 'pressedColor'].includes(key) ? Number(raw) : raw;
    if (id === 'hud') { if (key === 'enabled') layout.enabled = value !== false; }
    else if (layout.modules[id]) layout.modules[id][key] = value;
  }
  return layout;
}

function write(layout) {
  const lines = ['# Orbit HUD layout. Edit it in Orbit > HUD; the game picks up changes within half a second.', `hud.enabled=${layout.enabled !== false}`];
  // The game keeps much more in this file (cosmetics, keys, waypoints, other modules and options): all of it stays.
  const mine = new Set();
  for (const [id, mod] of Object.entries(layout.modules || {})) if (DEFAULTS[id]) for (const k of Object.keys(mod)) mine.add(id + '.' + k);
  try { for (const l of fs.readFileSync(FILE, 'utf8').split(/\r?\n/)) { const m = /^([^=#]+)=/.exec(l); if (m && m[1] !== 'hud.enabled' && !mine.has(m[1])) lines.push(l); } } catch (e) { if (e.code !== 'ENOENT') throw e; }
  for (const [id, mod] of Object.entries(layout.modules || {})) {
    if (!DEFAULTS[id]) continue;
    for (const [k, v] of Object.entries(mod)) {
      if (!/^\w+$/.test(k) || v === null || v === undefined || typeof v === 'object') continue;
      lines.push(`${id}.${k}=${typeof v === 'number' ? +v.toFixed(2) : String(v).replace(/[\r\n]/g, '')}`);
    }
  }
  fs.mkdirSync(path.dirname(FILE), { recursive: true });
  fs.writeFileSync(FILE, lines.join('\n') + '\n');
  return read();
}

function lunarProfiles() {
  try {
    return fs.readdirSync(LUNAR, { withFileTypes: true })
      .filter(d => d.isDirectory() && fs.existsSync(path.join(LUNAR, d.name, 'mods.json'))).map(d => d.name);
  } catch { return []; }
}

/** The layout from a Lunar profile's mods.json: which modules are on, where, and how big. */
function importLunar(profile = 'Default') {
  if (!lunarProfiles().includes(profile)) throw new Error(`No Lunar profile named "${profile}".`);
  const mods = JSON.parse(fs.readFileSync(path.join(LUNAR, profile, 'mods.json'), 'utf8'));
  const layout = defaults();
  const found = [];
  for (const [lunarId, id] of Object.entries(LUNAR_IDS)) {
    const m = mods[lunarId], mod = layout.modules[id];
    if (!m) { mod.on = false; continue; }
    mod.on = m.enabled === true;
    if (typeof m.position === 'string') mod.anchor = m.position;
    if (typeof m.x === 'number') mod.x = m.x;
    if (typeof m.y === 'number') mod.y = m.y;
    const o = m.options || {};
    if (typeof o.scale === 'number') mod.scale = o.scale;
    if (id === 'armor' && (o.durabilityPosition === 'left' || o.durabilityPosition === 'right')) mod.durability = o.durabilityPosition;
    if (mod.on) found.push(id);
  }
  return { layout, found };
}

// Real Minecraft textures for the editor's preview, straight from the 1.21.11 client jar.
const TEX = {
  font: 'textures/font/ascii.png', hotbar: 'textures/gui/sprites/hud/hotbar.png', selection: 'textures/gui/sprites/hud/hotbar_selection.png',
  crosshair: 'textures/gui/sprites/hud/crosshair.png', heart: 'textures/gui/sprites/hud/heart/full.png', heartBg: 'textures/gui/sprites/hud/heart/container.png',
  food: 'textures/gui/sprites/hud/food_full.png', xp: 'textures/gui/sprites/hud/experience_bar_background.png',
  helmet: 'textures/item/diamond_helmet.png', chestplate: 'textures/item/diamond_chestplate.png', leggings: 'textures/item/diamond_leggings.png',
  boots: 'textures/item/diamond_boots.png', sword: 'textures/item/diamond_sword.png', totem: 'textures/item/totem_of_undying.png',
  pearl: 'textures/item/ender_pearl.png', gapple: 'textures/item/golden_apple.png',
  // Combat page art and potion icons.
  crystal: 'textures/item/end_crystal.png', mace: 'textures/item/mace.png', windCharge: 'textures/item/wind_charge.png',
  crossbow: 'textures/item/crossbow_arrow.png', netheriteSword: 'textures/item/netherite_sword.png', anchor: 'textures/block/respawn_anchor_side4.png',
  anchorTop: 'textures/block/respawn_anchor_top.png', obsidian: 'textures/block/obsidian.png', shield: 'textures/entity/shield_base_nopattern.png',
  splash: 'textures/item/splash_potion.png', fxStrength: 'textures/mob_effect/strength.png', fxSpeed: 'textures/mob_effect/speed.png',
  fxFire: 'textures/mob_effect/fire_resistance.png', fxRegen: 'textures/mob_effect/regeneration.png', fxResistance: 'textures/mob_effect/resistance.png',
  fxAbsorption: 'textures/mob_effect/absorption.png',
};
let texCache = null;
function textures() {
  if (texCache) return texCache;
  const jar = path.join(P.MC, 'versions', P.MC_VERSION, `${P.MC_VERSION}.jar`);
  texCache = {};
  for (const [k, p] of Object.entries(TEX)) {
    const b = readEntry(jar, 'assets/minecraft/' + p);
    if (b) texCache[k] = 'data:image/png;base64,' + b.toString('base64');
  }
  return texCache;
}

/** The game's GUI size in GUI pixels: the screen divided by the GUI scale (Auto = largest that fits). */
function screenInfo() {
  let w = 1920, h = 1080;
  try {
    const { screen } = require('electron');
    const d = screen.getPrimaryDisplay();
    w = Math.round(d.size.width * d.scaleFactor); h = Math.round(d.size.height * d.scaleFactor);
  } catch {}
  let gs = 0;
  try { gs = +(/^guiScale:(\d+)/m.exec(fs.readFileSync(path.join(P.INSTANCE, 'options.txt'), 'utf8')) || [])[1] || 0; } catch {}
  const auto = Math.max(1, Math.min(Math.floor(w / 320), Math.floor(h / 240)));
  const scale = gs ? Math.min(gs, auto) : auto;
  return { width: w, height: h, guiScale: scale, W: Math.floor(w / scale), H: Math.floor(h / scale) };
}

module.exports = { read, write, defaults, importLunar, lunarProfiles, textures, screenInfo, DEFAULTS };
