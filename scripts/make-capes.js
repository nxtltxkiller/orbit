'use strict';
// Draws Orbit's capes (64x32, Minecraft's cape layout, elytra included) into assets/capes.
// Run: node scripts/make-capes.js [out-dir]. The ids and order must match src/capes.js and the agent.
const fs = require('fs');
const path = require('path');
const { png } = require('../src/menutheme');

const hex = h => [parseInt(h.slice(1, 3), 16), parseInt(h.slice(3, 5), 16), parseInt(h.slice(5, 7), 16)];
const mix = (a, b, t) => hex(a).map((v, i) => Math.round(v + (hex(b)[i] - v) * t));
const dim = (rgb, k) => rgb.map(v => Math.round(v * k));
function hash(x, y) {
  let h = (Math.imul(x, 374761393) + Math.imul(y, 668265263)) | 0;
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  return ((h ^ (h >>> 16)) >>> 0) / 4294967296;
}
const E = '..........';

// Each cape: a background gradient (top, bottom), optional stars, a trim (light, dark), and art on
// the 10x16 outer face ('.' = background) coloured from pal, or fx(u, v) for computed art.
const CAPES = {
  orbit: { bg: ['#0B1426', '#1B3160'], stars: ['#FFFFFF', 0.07], trim: ['#5EE08F', '#1F8A45'],
    pal: { a: '#C8FFD9', b: '#3FCF6D', c: '#1F8A45', r: '#9FF0BD' },
    art: [E, E, E, E, E, '....ab....', '.r.abbc...', '..rabbcc..', '...bbccr..', '....cc..r.', E, E, E, E, E, E] },
  frost: { bg: ['#FFFFFF', '#BFD9EE'], trim: ['#9CF5FF', '#1C8FC4'],
    pal: { b: '#7FA6D1', B: '#3E6399', c: '#3FD6F2' },
    art: [E, E, E, '....bb....', '..b.BB.b..', '...bBBb...', '.bBBccBBb.', '.bBBccBBb.', '...bBBb...', '..b.BB.b..', '....bb....', E, E, E, '.c.c..c.c.', E] },
  ember: { bg: ['#140405', '#3A0A06'], stars: ['#FF8A2A', 0.05], trim: ['#FF8A2A', '#8E1B10'],
    pal: { y: '#FFE08A', o: '#FF8A2A', R: '#D2381C', r: '#8E1B10' },
    art: [E, E, E, E, E, E, E, E, E, '....y.....', '...yo..y..', '..yoo.yoy.', '.yoRoyoRo.', '.oRRooRRo.', '.RRrRRrRR.', E] },
  void: { bg: ['#050508', '#0C0C14'], stars: ['#AEB6C4', 0.035], trim: ['#C9D2DE', '#4B5263'],
    pal: { w: '#E8ECF2' },
    art: [E, E, '....ww....', '...w......', '..ww......', '..ww......', '...w......', '....ww....', E, E, E, E, E, E, E, E] },
  founder: { bg: ['#0B0B0E', '#17171D'], trim: ['#FFD35C', '#B06F24'],
    pal: { Y: '#FFF1A6', y: '#FFD35C', o: '#E3A33A', O: '#B06F24', s: '#6FE8FF' },
    art: [E, E, E, E, '..Y.YY.Y..', '..yYyyYy..', '..yyyyyy..', '..osyyso..', '..OOOOOO..', E, E, '....oo....', '...oYyo...', '....oO....', E, E] },
  glacier: { bg: ['#0E1A33', '#1D2E55'], stars: ['#8FF4FF', 0.05], trim: ['#FFD35C', '#B06F24'],
    pal: { W: '#FFFFFF', I: '#D7EEFC', i: '#A8CBEA', c: '#3FD6F2', C: '#1B97CF' },
    art: [E, E, '....WI....', '...WIic...', '..WIIicc..', '.WIIIiccC.', '.IIIiiccC.', '.iIIiicCC.', '..iIiccC..', '...iccC...', '....cC....', E, E, E, E, E] },
  aurora: { bg: ['#070D1C', '#0E1A33'], stars: ['#FFFFFF', 0.06], trim: ['#5CF2A0', '#1F8A6B'],
    fx: (u, v) => {
      const a = Math.abs(v - (5 + 1.6 * Math.sin(u * 0.8))), b = Math.abs(v - (9.5 + 1.4 * Math.sin(u * 0.7 + 2)));
      return a < 0.8 ? '#7DFFC0' : a < 1.6 ? '#2FB88A' : b < 0.8 ? '#6FE8FF' : b < 1.6 ? '#2E8FE0' : null;
    } },
};

function draw(id, c) {
  const w = 64, h = 32, px = Buffer.alloc(w * h * 4);
  const set = (x, y, rgb) => { const i = (y * w + x) * 4; px[i] = rgb[0]; px[i + 1] = rgb[1]; px[i + 2] = rgb[2]; px[i + 3] = 255; };
  // The outer face as a 10x16 grid, reused for the inner face and the elytra.
  const face = [];
  for (let v = 0; v < 16; v++) {
    face.push([]);
    for (let u = 0; u < 10; u++) {
      let rgb = mix(c.bg[0], c.bg[1], v / 15);
      const r = hash(u + id.length * 31, v);
      if (c.stars && r < c.stars[1]) rgb = hex(c.stars[0]);
      const ch = c.art && c.art[v][u];
      if (ch && ch !== '.') rgb = hex(c.pal[ch]);
      const f = c.fx && c.fx(u, v);
      if (f) rgb = hex(f);
      if (u === 0 || v === 0) rgb = hex(c.trim[0]);
      if (u === 9 || v === 15) rgb = hex(c.trim[1]);
      face[v].push(rgb);
    }
  }
  const dark = hex(c.trim[1]);
  for (let v = 0; v < 16; v++) for (let u = 0; u < 10; u++) {
    set(1 + u, 1 + v, face[v][u]);                                  // outer face
    set(12 + u, 1 + v, u === 0 || u === 9 || v === 15 ? dark : dim(mix(c.bg[0], c.bg[1], v / 15), 0.55));   // inner face
  }
  for (let u = 0; u < 10; u++) { set(1 + u, 0, dark); set(11 + u, 0, dark); }   // top and bottom edges
  for (let v = 0; v < 16; v++) { set(0, 1 + v, dark); set(11, 1 + v, dark); }   // side edges
  // Elytra (22,0)-(45,21): both wing faces carry the cape art, stretched to 20 rows; edges in trim.
  for (let y = 0; y < 22; y++) for (let x = 22; x < 46; x++) {
    const onFace = y >= 2 && ((x >= 24 && x < 34) || (x >= 36 && x < 46));
    set(x, y, onFace ? face[Math.min(15, Math.floor((y - 2) * 16 / 20))][(x - (x >= 36 ? 36 : 24))] : dark);
  }
  return png({ w, h, px });
}

const out = process.argv[2] || path.join(__dirname, '..', 'assets', 'capes');
fs.mkdirSync(out, { recursive: true });
for (const [id, c] of Object.entries(CAPES)) fs.writeFileSync(path.join(out, id + '.png'), draw(id, c));
console.log('wrote', Object.keys(CAPES).length, 'capes to', out);
