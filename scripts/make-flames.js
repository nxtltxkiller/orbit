'use strict';
// Draws the flaming-hands sprite: 16 frames of a rising flame, white with alpha, stacked vertically
// (32x64 per frame -> 32x1024). The agent tints it per colour and draws it full-bright.
// Run: node scripts/make-flames.js [out-dir]
const fs = require('fs');
const path = require('path');
const { png } = require('../src/menutheme');

const FW = 32, FH = 64, FRAMES = 16;
const clamp = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x));
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };
function hash(x, y, s) { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263) + Math.imul(s | 0, 982451653)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296; }
function vnoise(x, y, s) {
  const xi = Math.floor(x), yi = Math.floor(y), xf = x - xi, yf = y - yi, u = xf * xf * (3 - 2 * xf), v = yf * yf * (3 - 2 * yf);
  const l = (a, b, t) => a + (b - a) * t;
  return l(l(hash(xi, yi, s), hash(xi + 1, yi, s), u), l(hash(xi, yi + 1, s), hash(xi + 1, yi + 1, s), u), v);
}
const fbm = (x, y, s) => vnoise(x, y, s) * 0.55 + vnoise(x * 2.1, y * 2.1, s + 7) * 0.3 + vnoise(x * 4.3, y * 4.3, s + 13) * 0.15;

const px = Buffer.alloc(FW * FH * FRAMES * 4);
for (let f = 0; f < FRAMES; f++) {
  const t = f / FRAMES;
  for (let y = 0; y < FH; y++) for (let x = 0; x < FW; x++) {
    const u = (x + 0.5) / FW - 0.5, v = 1 - (y + 0.5) / FH;          // v: 0 at the base, 1 at the top
    // noise scrolls upward and loops every 16 frames (two noise fields cross-faded)
    const n1 = fbm(u * 3 + 10, (v - t) * 3.2, 1), n2 = fbm(u * 3 + 10, (v - t + 1) * 3.2, 1);
    const n = n1 * (1 - t) + n2 * t;
    const width = 0.42 * Math.pow(1 - v, 0.65) * (0.75 + 0.5 * n);    // a teardrop that licks upward
    const sway = Math.sin(v * 5 + t * 6.283) * 0.06 * v;
    const d = Math.abs(u - sway) / Math.max(0.001, width);
    let a = smooth(1, 0.55, d) * smooth(0, 0.08, v) * smooth(1, 0.55 + 0.25 * n, v);
    a *= 0.75 + 0.45 * n;
    const core = smooth(0.6, 0.05, d) * smooth(0.75, 0.15, v);          // the hot, white middle
    const lum = clamp(0.55 + 0.45 * core);
    const i = ((f * FH + y) * FW + x) * 4;
    px[i] = px[i + 1] = px[i + 2] = Math.round(255 * lum);
    px[i + 3] = Math.round(255 * clamp(a));
  }
}
const out = process.argv[2] || path.join(__dirname, '..', 'assets', 'pets');
fs.writeFileSync(path.join(out, 'flame.png'), png({ w: FW, h: FH * FRAMES, px }));
console.log('drew flame.png');
