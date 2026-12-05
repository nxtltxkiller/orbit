'use strict';
// Menu backgrounds, Lunar-style: shader-rendered panoramas from Modrinth, shuffled per launch.
// Downloads live in %APPDATA%\Orbit\panoramas; before each launch Orbit writes one small pack,
// "Orbit Menu Background.zip", holding the six panorama faces of the chosen world, widget
// textures tinted to match it (menutheme.js), and a pack.mcmeta that 1.21.11 accepts (format 75
// with min/max, which older packs lack).
const { net, nativeImage } = require('electron');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const zlib = require('zlib');
const P = require('./paths');
const { readEntry } = require('./modinfo');
const menutheme = require('./menutheme');

const UA = 'Orbit/1.0 (personal Minecraft launcher)';
const STORE = path.join(P.DATA, 'panoramas');
const PACK = 'Orbit Menu Background.zip';
const PACK_FORMAT = 75; // resource_major of 1.21.11 (version.json in the client jar)
const FACE = i => `assets/minecraft/textures/gui/title/background/panorama_${i}.png`;
const CDN = 'https://cdn.modrinth.com/data/';

// Modrinth version ids. "Main Menu Panoramas" (noice-panoramas, CC BY-NC 4.0) and
// "Shader Panorama For 1.21.11" (shaderpanorama12111, CC BY-ND 4.0), used unmodified for personal play.
// The last column is the biome's widget colour [hue in degrees, saturation]; menutheme.js
// builds the buttons from it. A hand-picked colour beats detection here: the Cherry Grove shot
// is mostly snowy peaks with a few pink trees, and detection would call it blue.
const MMP = 'tk0q8cyJ/images/', SP = 'ARZFlF6E/images/';
const CATALOG = [
  ['fVaGxgZD', 'Mounts of Mayhem, Day', 'Shader Panorama 1.21.11', SP + '2f735468c871d75f4ec8c79163c277aeac1e6ea0', 7.5, [112, 0.55]],
  ['okChkpAt', 'Mounts of Mayhem, Night', 'Shader Panorama 1.21.11', SP + '9472cacf68b3db2aa0a334f5f0c00608aa66c728', 6.2, [228, 0.6]],
  ['4JFhYXZN', 'Cherry Grove', 'Main Menu Panoramas', MMP + '706347d2d5c07ec729914b95c491eaf013856678', 18.6, [330, 0.7]],
  ['I14gX2jJ', 'Snowy Peaks', 'Main Menu Panoramas', MMP + 'eca6e2cd384de2ff9f3ff3905ba04107638d1689', 25.3, [200, 0.55]],
  ['NAsXAt0K', 'Coral Reef', 'Main Menu Panoramas', MMP + '4c9c4f81c16e8a8b5f16658f5a19d3789ecf8768', 20.3, [178, 0.65]],
  ['HpB8ZbWD', 'Amplified Terrain', 'Main Menu Panoramas', MMP + '76b55404b8f3eacff9159bab3da0154b7b5e6f0d', 20.1, [95, 0.5]],
  ['9ICQCpU5', 'Pale Garden', 'Main Menu Panoramas', MMP + 'ccb9a7b227a96e9a2e250cb3fb50af82e9463dd1', 12.7, [150, 0.18]],
  ['YuXmN02x', 'Lush Cave', 'Main Menu Panoramas', MMP + 'c0724f119e793423f62e235cd9962ae561a4449a', 27.4, [125, 0.6]],
  ['UxhGGkIQ', 'Dripstone Cave', 'Main Menu Panoramas', MMP + '4fdf220052d9385c5d74d0086c04617222a10ddb', 20.2, [30, 0.5]],
  ['xb5aieuH', 'Ancient City', 'Main Menu Panoramas', MMP + '2efe94dccc4fbe6df53688ca9dfaf17ac670e1c1', 15.5, [186, 0.7]],
  ['2Allk8ov', 'Trial Chamber', 'Main Menu Panoramas', MMP + '43030739c38f1afdf01868c3e8a7898fa6e2df86', 15.1, [22, 0.65]],
  ['REaAsEr1', 'End City', 'Main Menu Panoramas', MMP + '51e2e68d049fb74808a475601b166eeef5b1821e', 13.8, [285, 0.6]],
  ['6J6xazCQ', 'Nether', 'Main Menu Panoramas', MMP + 'e96fc5361f70e9299dd582c561f8eedc8868caa6', 29.1, [4, 0.75]],
  ['G1VWzetF', 'Sinkhole', 'Main Menu Panoramas', MMP + 'ea6e1c5ecb24badf09134c0cddd9291f76b92267', 27.8, [90, 0.45]],
  ['3PVMmgvL', 'Snowy Mountains', 'Main Menu Panoramas', MMP + '9fd934455d56ce25260cffc174a133587111d377', 23.2, [205, 0.5]],
  ['ONbiyaGI', 'Vanilla Spawn', 'Main Menu Panoramas', MMP + '99517586376eb18c385de2ee6384ef4e48644a45', 21.6, [100, 0.55]],
].map(([id, name, source, img, mb, accent]) => ({ id, name, source, preview: `${CDN}${img}_350.webp`, mb, accent }));

const file = id => path.join(STORE, `${id}.zip`);
const isInstalled = id => fs.existsSync(file(id));

function list(selected = []) {
  return CATALOG.map(c => ({ ...c, installed: isInstalled(c.id), selected: selected.includes(c.id) }));
}

async function download(id) {
  if (!CATALOG.some(c => c.id === id)) throw new Error('Unknown background.');
  if (isInstalled(id)) return;
  const vr = await net.fetch(`https://api.modrinth.com/v2/version/${id}`, { headers: { 'User-Agent': UA } });
  if (!vr.ok) throw new Error(`Modrinth answered HTTP ${vr.status}`);
  const v = await vr.json();
  const f = v.files.find(x => x.primary) || v.files[0];
  const res = await net.fetch(f.url, { headers: { 'User-Agent': UA } });
  if (!res.ok) throw new Error(`Download failed (HTTP ${res.status}).`);
  const buf = Buffer.from(await res.arrayBuffer());
  if (crypto.createHash('sha512').update(buf).digest('hex') !== f.hashes.sha512) throw new Error('Download failed its hash check.');
  fs.mkdirSync(STORE, { recursive: true });
  const tmp = file(id) + '.part';
  fs.writeFileSync(tmp, buf);
  if (!readEntry(tmp, FACE(0))) { fs.rmSync(tmp, { force: true }); throw new Error('That pack has no panorama in it.'); }
  fs.renameSync(tmp, file(id));
}

const faceCache = new Map();
function faces(id) {
  if (!isInstalled(id)) return null;
  if (!faceCache.has(id)) {
    faceCache.set(id, [0, 1, 2, 3, 4, 5].map(i => {
      const b = readEntry(file(id), FACE(i));
      return b ? 'data:image/png;base64,' + b.toString('base64') : null;
    }));
  }
  return faceCache.get(id);
}

// Minimal zip writer (stored entries; PNGs are already compressed).
function zip(entries) {
  const parts = [], central = [];
  let offset = 0;
  const date = ((2026 - 1980) << 9) | (9 << 5) | 26;
  for (const e of entries) {
    const name = Buffer.from(e.name, 'utf8');
    const crc = zlib.crc32(e.data) >>> 0, size = e.data.length;
    const lh = Buffer.alloc(30);
    lh.writeUInt32LE(0x04034b50, 0); lh.writeUInt16LE(20, 4); lh.writeUInt16LE(0x0800, 6); lh.writeUInt16LE(0, 8);
    lh.writeUInt16LE(0, 10); lh.writeUInt16LE(date, 12); lh.writeUInt32LE(crc, 14); lh.writeUInt32LE(size, 18);
    lh.writeUInt32LE(size, 22); lh.writeUInt16LE(name.length, 26); lh.writeUInt16LE(0, 28);
    parts.push(lh, name, e.data);
    const ch = Buffer.alloc(46);
    ch.writeUInt32LE(0x02014b50, 0); ch.writeUInt16LE(20, 4); ch.writeUInt16LE(20, 6); ch.writeUInt16LE(0x0800, 8);
    ch.writeUInt16LE(0, 10); ch.writeUInt16LE(0, 12); ch.writeUInt16LE(date, 14); ch.writeUInt32LE(crc, 16);
    ch.writeUInt32LE(size, 20); ch.writeUInt32LE(size, 24); ch.writeUInt16LE(name.length, 28);
    ch.writeUInt32LE(offset, 42);
    central.push(ch, name);
    offset += 30 + name.length + size;
  }
  const cdSize = central.reduce((n, b) => n + b.length, 0);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(entries.length, 8); end.writeUInt16LE(entries.length, 10);
  end.writeUInt32LE(cdSize, 12); end.writeUInt32LE(offset, 16);
  return Buffer.concat([...parts, ...central, end]);
}

const FONT = path.join(__dirname, '..', 'assets', 'fonts', 'Poppins-SemiBold.ttf');

/**
 * The GUI scale the game will run at, used to oversample the menu font so it is sharp:
 * options.txt's guiScale, or for Auto the largest scale that keeps 320x240 GUI pixels.
 */
function guiScale() {
  let gs = 0;
  try { gs = +(/^guiScale:(\d+)/m.exec(fs.readFileSync(path.join(P.INSTANCE, 'options.txt'), 'utf8')) || [])[1] || 0; } catch {}
  if (gs) return gs;
  try {
    const { screen } = require('electron');
    const d = screen.getPrimaryDisplay(), w = d.size.width * d.scaleFactor, h = d.size.height * d.scaleFactor;
    return Math.max(1, Math.min(Math.floor(w / 320), Math.floor(h / 240)));
  } catch { return 3; }
}

/**
 * Writes the menu pack for background `id`. opts.menuFont (default on) adds Poppins as the
 * orbit:menu font. Also writes config/orbit/theme.properties, which Orbit's agent reads to
 * style button labels (font + biome-tinted colour, white on hover).
 */
function writePack(id, opts = {}) {
  const c = CATALOG.find(x => x.id === id);
  if (!c || !isInstalled(id)) return false;
  const entries = [{
    name: 'pack.mcmeta',
    data: Buffer.from(JSON.stringify({ pack: { description: `Orbit menu background: ${c.name} (${c.source}, Modrinth)`, pack_format: PACK_FORMAT, min_format: PACK_FORMAT, max_format: PACK_FORMAT } }, null, 2)),
  }];
  // 1.21.11 builds the menu background as one cube-map texture: all six faces must be the same
  // square size or the whole resource reload fails. Some packs ship 1400x1440 faces, so resize.
  const raw = [0, 1, 2, 3, 4, 5].map(i => readEntry(file(id), FACE(i)));
  if (raw.some(b => !b)) return false;
  const imgs = raw.map(b => nativeImage.createFromBuffer(b));
  const side = Math.min(2048, Math.max(...imgs.map(im => Math.max(im.getSize().width, im.getSize().height))));
  imgs.forEach((im, i) => {
    const { width, height } = im.getSize();
    const png = width === side && height === side ? raw[i] : im.resize({ width: side, height: side, quality: 'best' }).toPNG();
    entries.push({ name: FACE(i), data: png });
  });
  // Buttons, sliders and text boxes in the background's own colours.
  const theme = menutheme.entries(imgs, c.accent);
  entries.push(...theme.entries);
  entries[0].data = Buffer.from(JSON.stringify({ pack: { description: `Orbit menu: ${c.name} (${c.source}, Modrinth), widgets ${theme.color}`, pack_format: PACK_FORMAT, min_format: PACK_FORMAT, max_format: PACK_FORMAT } }, null, 2));
  const icon = readEntry(file(id), 'pack.png');
  if (icon) entries.push({ name: 'pack.png', data: nativeImage.createFromBuffer(icon).resize({ width: 128, height: 128, quality: 'best' }).toPNG() });

  // Menu font: Poppins SemiBold (SIL OFL, assets/fonts) at Minecraft's 7px cap height, rendered
  // at the GUI scale so it is crisp; anything Poppins lacks falls back to Minecraft's font.
  const useFont = opts.menuFont !== false && fs.existsSync(FONT);
  if (useFont) {
    entries.push({ name: 'assets/orbit/font/poppins-semibold.ttf', data: fs.readFileSync(FONT) });
    entries.push({ name: 'assets/orbit/font/menu.json', data: Buffer.from(JSON.stringify({ providers: [
      { type: 'ttf', file: 'orbit:poppins-semibold.ttf', size: 10, oversample: guiScale(), shift: [0, 0] },
      { type: 'reference', id: 'minecraft:include/default' },
    ] }, null, 2)) });
  }
  // The Orbit planet as one font glyph (U+E000, font orbit:icons): the agent puts it before Orbit players' names
  // on name tags and in the tab list.
  const LOGO = path.join(__dirname, '..', 'ui', 'orbit.png');
  if (fs.existsSync(LOGO)) {
    entries.push({ name: 'assets/orbit/textures/font/logo.png', data: nativeImage.createFromPath(LOGO).resize({ width: 64, height: 64, quality: 'best' }).toPNG() });
    // rank icons (assets/icons): U+E001 Owner crown, U+E002 CEO star, U+E003 other staff, U+E010-E014 HT1-5, U+E015-E019 LT1-5
    const ICONS = [['owner', 0xE001], ['ceo', 0xE002], ['staff', 0xE003], ...[1, 2, 3, 4, 5].map(n => ['ht' + n, 0xE00F + n]), ...[1, 2, 3, 4, 5].map(n => ['lt' + n, 0xE014 + n])];
    const providers = [{ type: 'bitmap', file: 'orbit:font/logo.png', ascent: 8, height: 9, chars: ['\uE000'] }];
    for (const [name, code] of ICONS) {
      const file = path.join(__dirname, '..', 'assets', 'icons', name + '.png');
      if (!fs.existsSync(file)) continue;
      entries.push({ name: `assets/orbit/textures/font/${name}.png`, data: fs.readFileSync(file) });
      providers.push({ type: 'bitmap', file: `orbit:font/${name}.png`, ascent: 7, height: 8, chars: [String.fromCharCode(code)] });
    }
    entries.push({ name: 'assets/orbit/font/icons.json', data: Buffer.from(JSON.stringify({ providers })) });
  }
  const dir = path.join(P.INSTANCE, 'resourcepacks');
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, PACK), zip(entries));
  enableInOptions();

  const cfg = path.join(P.INSTANCE, 'config', 'orbit');
  fs.mkdirSync(cfg, { recursive: true });
  fs.writeFileSync(path.join(cfg, 'theme.properties'),
    `# Written by Orbit before each launch; read by Orbit's agent to style button labels.\n` +
    `font=${useFont ? 'orbit:menu' : ''}\nlabel=${theme.label}\nhover=${theme.hover}\n`);
  return true;
}

// Puts the pack on top of the enabled resource packs in the Orbit instance's options.txt.
function enableInOptions(pack = PACK) {
  const opts = path.join(P.INSTANCE, 'options.txt');
  const entry = `file/${pack}`;
  const lines = fs.existsSync(opts) ? fs.readFileSync(opts, 'utf8').split(/\r?\n/) : [];
  let found = false;
  const out = lines.map(line => {
    for (const key of ['resourcePacks', 'incompatibleResourcePacks']) {
      if (!line.startsWith(key + ':')) continue;
      let list = [];
      try { list = JSON.parse(line.slice(key.length + 1)); } catch { list = []; }
      list = list.filter(x => x !== entry);
      if (key === 'resourcePacks') { list.push(entry); found = true; }
      return `${key}:${JSON.stringify(list)}`;
    }
    return line;
  });
  if (!found) out.splice(Math.max(0, out.length - 1), 0, `resourcePacks:${JSON.stringify(['vanilla', 'fabric', entry])}`);
  fs.writeFileSync(opts, out.join('\n'));
}

/** Picks the background for this launch: a fresh one each time when shuffling, else the chosen one. */
function choose(selected, shuffle, current) {
  const ready = selected.filter(isInstalled);
  if (!ready.length) return null;
  if (!shuffle) return ready.includes(current) ? current : ready[0];
  const pool = ready.length > 1 ? ready.filter(id => id !== current) : ready;
  return pool[Math.floor(Math.random() * pool.length)];
}

// Orbit Effects.zip: post effects the agent switches on from the Right Shift menu. orbit:motion_blur mixes each
// frame with the previous one (kept in a persistent target), Lunar-style. Written before every launch so it is
// there even with no menu background picked.
const EFFECTS = 'Orbit Effects.zip';
function writeEffects(strength = 0.6) {
  const s = Math.max(0.1, Math.min(0.9, strength));
  const quad = (inputs, output, fsh, uniforms) => ({ vertex_shader: 'minecraft:core/screenquad', fragment_shader: fsh, inputs, output, uniforms });
  const blit = [{ name: 'ColorModulate', type: 'vec4', value: [1, 1, 1, 1] }];
  const chain = {
    targets: { swap: {}, previous: { persistent: true } },
    passes: [
      quad([{ sampler_name: 'In', target: 'minecraft:main' }, { sampler_name: 'Prev', target: 'previous' }], 'swap', 'orbit:post/motion_blur',
        { MotionBlurConfig: [{ name: 'Strength', type: 'float', value: s }] }),
      quad([{ sampler_name: 'In', target: 'swap' }], 'previous', 'minecraft:post/blit', { BlitConfig: blit }),
      quad([{ sampler_name: 'In', target: 'swap' }], 'minecraft:main', 'minecraft:post/blit', { BlitConfig: blit }),
    ],
  };
  const fsh = `#version 330

uniform sampler2D InSampler;
uniform sampler2D PrevSampler;

layout(std140) uniform MotionBlurConfig {
    float Strength;
};

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec4 now = texture(InSampler, texCoord);
    vec4 before = texture(PrevSampler, texCoord);
    // the very first frame has an empty history (alpha 0): show the frame as it is
    fragColor = vec4(mix(now.rgb, before.rgb, Strength * before.a), 1.0);
}
`;
  const entries = [
    { name: 'pack.mcmeta', data: Buffer.from(JSON.stringify({ pack: { description: 'Orbit effects (motion blur)', pack_format: PACK_FORMAT, min_format: PACK_FORMAT, max_format: PACK_FORMAT } }, null, 2)) },
    { name: 'assets/orbit/post_effect/motion_blur.json', data: Buffer.from(JSON.stringify(chain, null, 2)) },
    { name: 'assets/orbit/shaders/post/motion_blur.fsh', data: Buffer.from(fsh) },
  ];
  const dir = path.join(P.INSTANCE, 'resourcepacks');
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, EFFECTS), zip(entries));
  enableInOptions(EFFECTS);
}

module.exports = { list, download, faces, writePack, writeEffects, choose, isInstalled };
