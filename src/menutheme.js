'use strict';
// Colours the menu widgets to match the chosen panorama: buttons, sliders, text boxes and the
// list-screen separators take the background's own colour, so Cherry Grove gets pink buttons,
// Snowy Peaks ice blue, Nether red. Every shade is set by luminance so white button text reads
// as well as on vanilla's grey. Output is plain RGBA PNGs plus nine-slice .mcmeta files.
const zlib = require('zlib');

const SPRITES = 'assets/minecraft/textures/gui/sprites/widget/';
const GUI = 'assets/minecraft/textures/gui/';

// ---------------------------------------------------------------- colour helpers (0..1)
function toHsl(r, g, b) {
  r /= 255; g /= 255; b /= 255;
  const max = Math.max(r, g, b), min = Math.min(r, g, b), l = (max + min) / 2;
  if (max === min) return [0, 0, l];
  const d = max - min, s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
  const h = max === r ? (g - b) / d + (g < b ? 6 : 0) : max === g ? (b - r) / d + 2 : (r - g) / d + 4;
  return [h / 6, s, l];
}
function toRgb(h, s, l) {
  if (!s) return [l * 255, l * 255, l * 255].map(Math.round);
  const q = l < 0.5 ? l * (1 + s) : l + s - l * s, p = 2 * l - q;
  const f = t => { t = (t + 1) % 1; return t < 1 / 6 ? p + (q - p) * 6 * t : t < 1 / 2 ? q : t < 2 / 3 ? p + (q - p) * (2 / 3 - t) * 6 : p; };
  return [f(h + 1 / 3), f(h), f(h - 1 / 3)].map(v => Math.round(v * 255));
}

/**
 * How much a colour says about the biome. Every Minecraft scene has daylight sky, dirt, wood and
 * sand, so those count for little; cherry pink, End purple, Nether red and reef or sculk cyan are
 * what make a world recognisable, so they count for more. Green stays neutral.
 */
function signature(h, chroma, l) {
  const deg = h * 360;
  if (deg >= 195 && deg <= 225 && l > 0.5) return 0.3;     // daylight sky
  if (deg >= 18 && deg <= 55 && chroma < 0.45) return 0.4; // dirt, wood, sand, stone
  if (deg >= 270 && deg <= 345) return 2.6;                // pink, magenta, purple
  if (deg > 345 || deg < 12) return 1.6;                   // red
  if (deg >= 160 && deg <= 195) return 1.4;                // cyan, teal
  return 1;
}

/**
 * Finds the scene's accent: the most characteristic vivid hue, favouring the four side faces
 * (the view you actually see) over the sky above and the ground below. Vividness is chroma
 * (max - min), which unlike HSL saturation does not rate pale sand as vivid.
 * Faces are Electron nativeImages.
 */
function accent(faces) {
  const BINS = 36, bins = Array.from({ length: BINS }, () => ({ w: 0, r: 0, g: 0, b: 0 }));
  faces.forEach((im, i) => {
    const faceW = i < 4 ? 1 : i === 4 ? 0.35 : 0.6;
    const bm = im.resize({ width: 64, height: 64 }).toBitmap();   // BGRA
    for (let p = 0; p < bm.length; p += 4) {
      const b = bm[p], g = bm[p + 1], r = bm[p + 2];
      const [h, , l] = toHsl(r, g, b);
      const chroma = (Math.max(r, g, b) - Math.min(r, g, b)) / 255;
      if (chroma < 0.08) continue;
      const w = faceW * chroma * chroma * signature(h, chroma, l);
      const bin = bins[Math.floor(h * BINS) % BINS];
      bin.w += w; bin.r += r * w; bin.g += g * w; bin.b += b * w;
    }
  });
  // Best bin together with its neighbours, so a hue split across a bin edge still wins.
  let best = 0, score = -1;
  for (let i = 0; i < BINS; i++) {
    const s = bins[i].w + 0.5 * (bins[(i + 1) % BINS].w + bins[(i + BINS - 1) % BINS].w);
    if (s > score) { score = s; best = i; }
  }
  const pick = [bins[(best + BINS - 1) % BINS], bins[best], bins[(best + 1) % BINS]];
  const W = pick.reduce((a, x) => a + x.w, 0);
  if (!W) return { h: 0.58, s: 0.35 };   // grey scene: cool neutral
  const [h, s] = toHsl(...['r', 'g', 'b'].map(k => pick.reduce((a, x) => a + x[k], 0) / W));
  return { h, s: Math.min(0.85, Math.max(0.45, s)) };
}

// ---------------------------------------------------------------- tiny RGBA canvas + PNG
function canvas(w, h) {
  const px = Buffer.alloc(w * h * 4);
  const set = (x, y, [r, g, b], a) => { const i = (y * w + x) * 4; px[i] = r; px[i + 1] = g; px[i + 2] = b; px[i + 3] = a; };
  return { w, h, px, set };
}
function png({ w, h, px }) {
  const stride = w * 4 + 1, raw = Buffer.alloc(stride * h);
  for (let y = 0; y < h; y++) px.copy(raw, y * stride + 1, y * w * 4, (y + 1) * w * 4);
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type, 'ascii'), data]);
    const len = Buffer.alloc(4), crc = Buffer.alloc(4);
    len.writeUInt32BE(data.length); crc.writeUInt32BE(zlib.crc32(body) >>> 0);
    return Buffer.concat([len, body, crc]);
  };
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;   // 8-bit RGBA
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr),
    chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

/**
 * A framed panel: 1px ring with clipped corners, a lighter top inner row, a darker bottom inner
 * row, and a fill that runs from fill[0] at the top to fill[1] at the bottom. Each part is
 * [rgb, alpha]; fill is a pair of them.
 */
function panel(w, h, { ring, top, fill, bottom, shine = 0 }) {
  const c = canvas(w, h);
  const [f0, f1] = Array.isArray(fill[0][0]) ? fill : [fill, fill];
  const blend = (a, b, t) => [0, 1, 2].map(k => Math.round(a[k] + (b[k] - a[k]) * t));
  for (let y = 0; y < h; y++) {
    const t = h > 4 ? (y - 2) / (h - 5) : 0;
    const mix = blend(f0[0], f1[0], t);
    const mixA = Math.round(f0[1] + (f1[1] - f0[1]) * t);
    for (let x = 0; x < w; x++) {
      const edgeX = x === 0 || x === w - 1, edgeY = y === 0 || y === h - 1;
      if (edgeX && edgeY) continue;                        // rounded corner: outer pixel cut
      // Pixels next to a corner are half-covered, which reads as a 2px radius.
      const nearCorner = (x <= 1 || x >= w - 2) && (y <= 1 || y >= h - 2);
      let rgb, a;
      if (edgeX || edgeY) { rgb = ring[0]; a = ring[1]; }
      else if (y === 1) { rgb = top[0]; a = top[1]; }
      else if (y === h - 2) { rgb = bottom[0]; a = bottom[1]; }
      else { rgb = mix; a = mixA; }
      // Soft glass shine: the upper part of the face fades toward white.
      if (shine && !(edgeX || edgeY) && y >= 2 && y < h / 2) rgb = blend(rgb, [255, 255, 255], shine * (1 - (y - 2) / (h / 2 - 2)));
      if (nearCorner && (edgeX || edgeY)) a = Math.round(a * 0.55);
      c.set(x, y, rgb, a);
    }
  }
  return c;
}

// Relative luminance (WCAG) of an sRGB colour, 0..1.
function luminance([r, g, b]) {
  const lin = v => { v /= 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; };
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}
/**
 * The colour of hue h and saturation s whose luminance is Y. Shades are chosen by luminance, not
 * HSL lightness, so a green and a pink button come out equally dark and white text reads the
 * same on both. Vanilla's grey button face (#6f6f6f) is Y 0.16.
 */
function shade(h, s, Y) {
  let lo = 0, hi = 1;
  for (let i = 0; i < 20; i++) { const mid = (lo + hi) / 2; if (luminance(toRgb(h, s, mid)) < Y) lo = mid; else hi = mid; }
  return toRgb(h, s, (lo + hi) / 2);
}
const nine = (width, height, border) => Buffer.from(JSON.stringify({ gui: { scaling: { type: 'nine_slice', width, height, border } } }));

/**
 * Returns the resource-pack entries ({name, data}) and the accent as #rrggbb. `fixed` is an
 * optional hand-picked [hue degrees, saturation]; otherwise the accent is detected.
 */
function entries(faces, fixed) {
  const found = fixed ? null : accent(faces);
  const h = fixed ? fixed[0] / 360 : found.h, s = fixed ? fixed[1] : found.s;
  // Solid biome-coloured buttons: face shades picked by luminance (see shade()), a darker
  // outline of the same hue, a light bevel on top and a shadow row at the bottom, like vanilla.
  const Y = (y, sat = s) => shade(h, Math.min(1, sat), y);
  const out = [];
  const add = (name, img, meta) => { out.push({ name, data: png(img) }); if (meta) out.push({ name: name + '.mcmeta', data: meta }); };

  // Faces are slightly see-through (alpha ~220) so the panorama glows through the colour.
  const face = s * 0.85;
  const btn = nine(200, 20, 2);
  add(SPRITES + 'button.png', panel(200, 20, {
    ring: [Y(0.02, face), 235], top: [Y(0.34, face), 235], fill: [[Y(0.19, face), 222], [Y(0.11, face), 228]], bottom: [Y(0.06, face), 240], shine: 0.1 }), btn);
  add(SPRITES + 'button_highlighted.png', panel(200, 20, {
    ring: [Y(0.9, s * 0.25), 255], top: [Y(0.5, face), 245], fill: [[Y(0.28, face), 235], [Y(0.16, face), 238]], bottom: [Y(0.09, face), 245], shine: 0.14 }), btn);
  add(SPRITES + 'button_disabled.png', panel(200, 20, {
    ring: [Y(0.008, 0.2), 220], top: [Y(0.07, 0.18), 225], fill: [[Y(0.05, 0.18), 215], [Y(0.035, 0.18), 215]], bottom: [Y(0.02, 0.15), 225] }), btn);

  add(SPRITES + 'slider.png', panel(200, 20, {
    ring: [Y(0.012), 255], top: [Y(0.05), 250], fill: [[Y(0.035), 245], [Y(0.05), 245]], bottom: [Y(0.09), 250] }), btn);
  add(SPRITES + 'slider_highlighted.png', panel(200, 20, {
    ring: [Y(0.6, s * 0.4), 255], top: [Y(0.06), 250], fill: [[Y(0.045), 245], [Y(0.065), 245]], bottom: [Y(0.11), 250] }), btn);
  const handle = nine(8, 20, 2);
  add(SPRITES + 'slider_handle.png', panel(8, 20, {
    ring: [Y(0.012), 255], top: [Y(0.62), 255], fill: [[Y(0.38), 255], [Y(0.24), 255]], bottom: [Y(0.14), 255] }), handle);
  add(SPRITES + 'slider_handle_highlighted.png', panel(8, 20, {
    ring: [Y(0.85, s * 0.35), 255], top: [Y(0.75), 255], fill: [[Y(0.5), 255], [Y(0.33), 255]], bottom: [Y(0.2), 255] }), handle);

  const field = nine(200, 20, 1);
  add(SPRITES + 'text_field.png', panel(200, 20, {
    ring: [Y(0.16), 255], top: [Y(0.012, s * 0.6), 240], fill: [Y(0.012, s * 0.6), 240], bottom: [Y(0.012, s * 0.6), 240] }), field);
  add(SPRITES + 'text_field_highlighted.png', panel(200, 20, {
    ring: [Y(0.6, s * 0.5), 255], top: [Y(0.016, s * 0.6), 245], fill: [Y(0.016, s * 0.6), 245], bottom: [Y(0.016, s * 0.6), 245] }), field);

  // World list / server list screens: biome-coloured separators and a tinted list backdrop.
  const line = (first, second) => {
    const c = canvas(32, 2);
    for (let x = 0; x < 32; x++) { c.set(x, 0, first[0], first[1]); c.set(x, 1, second[0], second[1]); }
    return c;
  };
  add(GUI + 'header_separator.png', line([Y(0.3), 230], [[0, 0, 0], 120]));
  add(GUI + 'footer_separator.png', line([[0, 0, 0], 120], [Y(0.3), 230]));
  const tint = (y, a) => { const c = canvas(16, 16); for (let j = 0; j < 16; j++) for (let x = 0; x < 16; x++) c.set(x, j, Y(y, s * 0.7), a); return c; };
  add(GUI + 'menu_list_background.png', tint(0.02, 160));
  add(GUI + 'menu_background.png', tint(0.025, 170));

  // Label colours for the agent: a pale tint of the biome colour, pure white on hover.
  const hex = rgb => rgb.map(v => v.toString(16).padStart(2, '0')).join('');
  return { entries: out, color: '#' + hex(Y(0.21)), label: hex(Y(0.72, Math.min(1, s * 1.1))), hover: 'ffffff' };
}

module.exports = { entries, accent, png };
