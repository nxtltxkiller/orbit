'use strict';
// Reads and edits the Orbit instance's options.txt (Minecraft's own video settings).
// Only safe while the game is closed: Minecraft rewrites the file when it exits.
const fs = require('fs');
const path = require('path');
const P = require('./paths');

const FILE = path.join(P.INSTANCE, 'options.txt');

// Values are written exactly as Minecraft 1.21.11 stores them (strings quoted).
const PRESETS = {
  // For weak PCs and laptops: the least the game can draw while still being fair in PvP.
  lowend: {
    renderDistance: 4, simulationDistance: 5, maxFps: 260, enableVsync: false,
    particles: 2, renderClouds: '"false"', entityShadows: false, biomeBlendRadius: 0,
    mipmapLevels: 0, entityDistanceScaling: 0.5, ao: false, chunkSectionFadeInTime: 0.0,
    cutoutLeaves: false, improvedTransparency: false, vignette: false, weatherRadius: 0,
    menuBackgroundBlurriness: 0, textureFiltering: 0, prioritizeChunkUpdates: 0, graphicsPreset: '"custom"',
  },
  competitive: {
    renderDistance: 6, simulationDistance: 5, maxFps: 260, enableVsync: false,
    particles: 2, renderClouds: '"false"', entityShadows: false, biomeBlendRadius: 0,
    mipmapLevels: 0, entityDistanceScaling: 0.5, ao: false, chunkSectionFadeInTime: 0.0,
    cutoutLeaves: false, improvedTransparency: false, vignette: false, weatherRadius: 3,
    menuBackgroundBlurriness: 0, textureFiltering: 0, prioritizeChunkUpdates: 0, graphicsPreset: '"custom"',
  },
  balanced: {
    renderDistance: 10, simulationDistance: 6, maxFps: 260, enableVsync: false,
    particles: 1, renderClouds: '"fast"', entityShadows: false, biomeBlendRadius: 1,
    mipmapLevels: 2, entityDistanceScaling: 1.0, ao: true, chunkSectionFadeInTime: 0.75,
    cutoutLeaves: true, improvedTransparency: false, vignette: true, weatherRadius: 5,
    menuBackgroundBlurriness: 2, graphicsPreset: '"custom"',
  },
  quality: {
    renderDistance: 16, simulationDistance: 8, maxFps: 260, enableVsync: false,
    particles: 0, renderClouds: '"true"', cloudRange: 64, entityShadows: true, biomeBlendRadius: 2,
    mipmapLevels: 4, entityDistanceScaling: 1.0, ao: true, chunkSectionFadeInTime: 0.75,
    cutoutLeaves: true, vignette: true, weatherRadius: 10, menuBackgroundBlurriness: 5, graphicsPreset: '"custom"',
  },
};

// The keys the settings page shows, with how to present them.
const KEYS = ['guiScale', 'renderDistance', 'simulationDistance', 'maxFps', 'enableVsync', 'fullscreen', 'particles', 'renderClouds',
  'entityShadows', 'biomeBlendRadius', 'mipmapLevels', 'entityDistanceScaling', 'ao', 'chunkSectionFadeInTime',
  'cutoutLeaves', 'vignette', 'fovEffectScale', 'screenEffectScale', 'inactivityFpsLimit'];

function parse(raw) {
  if (raw === 'true' || raw === 'false') return raw === 'true';
  if (/^-?\d+(\.\d+)?$/.test(raw)) return Number(raw);
  return raw.replace(/^"|"$/g, '');
}

function read() {
  const out = {};
  let text = '';
  try { text = fs.readFileSync(FILE, 'utf8'); } catch { return out; }
  for (const line of text.split(/\r?\n/)) {
    const i = line.indexOf(':');
    if (i > 0 && KEYS.includes(line.slice(0, i))) out[line.slice(0, i)] = parse(line.slice(i + 1));
  }
  return out;
}

function format(key, value) {
  if (typeof value === 'string' && !/^".*"$/.test(value)) return `"${value}"`;
  return String(value);
}

function write(patch) {
  const lines = fs.existsSync(FILE) ? fs.readFileSync(FILE, 'utf8').split(/\r?\n/) : [];
  const done = new Set();
  const out = lines.map(line => {
    const i = line.indexOf(':');
    const key = i > 0 ? line.slice(0, i) : null;
    if (key && key in patch) { done.add(key); return `${key}:${format(key, patch[key])}`; }
    return line;
  });
  while (out.length && out[out.length - 1] === '') out.pop();
  for (const [k, v] of Object.entries(patch)) if (!done.has(k)) out.push(`${k}:${format(k, v)}`);
  fs.writeFileSync(FILE, out.join('\n') + '\n');
  return read();
}

function applyPreset(name) {
  if (!PRESETS[name]) throw new Error('Unknown preset ' + name);
  return write(PRESETS[name]);
}

module.exports = { read, write, applyPreset, PRESETS: Object.keys(PRESETS) };
