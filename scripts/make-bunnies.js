'use strict';
// Draws the Orbit shoulder bunny textures (Minecraft's 64x32 rabbit layout at 8x = 512x256) into assets/pets.
// Run: node scripts/make-bunnies.js [out-dir]. Variant order must match VARIANTS in Pets.java / PET_VARIANTS in src/capes.js.
const fs = require('fs');
const path = require('path');
const { png } = require('../src/menutheme');

const S = 8, W = 64 * S, H = 32 * S;
const hex = h => [parseInt(h.slice(1, 3), 16), parseInt(h.slice(3, 5), 16), parseInt(h.slice(5, 7), 16)];
const clamp = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x));
const mixc = (a, b, t) => a.map((v, i) => v + (b[i] - v) * t);
function hash(x, y, s) { let h = (Math.imul(x, 374761393) + Math.imul(y, 668265263) + Math.imul(s, 982451653)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296; }

// Rabbit boxes: [u, v, w, h, d] in texture pixels (from RabbitEntityModel.getTexturedModelData).
const BOX = {
  body: [0, 0, 6, 5, 10], head: [32, 0, 5, 4, 5], rightEar: [52, 0, 2, 5, 1], leftEar: [58, 0, 2, 5, 1], nose: [32, 9, 1, 1, 1],
  tail: [52, 6, 3, 3, 2], leftHaunch: [30, 15, 2, 4, 5], rightHaunch: [16, 15, 2, 4, 5], leftFoot: [26, 24, 2, 1, 7], rightFoot: [8, 24, 2, 1, 7],
  leftFront: [8, 15, 2, 7, 2], rightFront: [0, 15, 2, 7, 2],
};
// Faces of a box in Minecraft's unwrap: name -> [x, y, w, h].
function faces([u, v, w, h, d]) {
  return { top: [u + d, v, w, d], bottom: [u + d + w, v, w, d], east: [u, v + d, d, h], front: [u + d, v + d, w, h], west: [u + d + w, v + d, d, h], back: [u + 2 * d + w, v + d, w, h] };
}

const LOOKS = {
  snow: { fur: '#F4F5F8', shade: '#C9CEDB', belly: '#FFFFFF', paw: '#E9DCE0', ear: '#FFB7C8', eye: '#3A2230', nose: '#FF8FA8' },
  storm: { fur: '#F7F8FB', shade: '#B9C2D6', belly: '#FFFFFF', paw: '#DDE3EE', ear: '#BFE9FF', eye: '#5FE1FF', nose: '#FFB3C4', bolt: '#FFC93D', glowEye: true },
  trapper: { fur: '#5DAE48', shade: '#3C7E2E', belly: '#8ED46F', paw: '#3B1F5C', ear: '#9FE07F', eye: '#0A0A0A', nose: '#2A1A10', tuft: '#E8B322', smiley: true },
  midnight: { fur: '#1B1C22', shade: '#0B0B0F', belly: '#2C2E38', paw: '#26262E', ear: '#FF4A60', eye: '#FF2742', nose: '#FF4A60', glowEye: true },
};

function draw(name, L) {
  const px = Buffer.alloc(W * H * 4);
  const set = (x, y, c, a = 255) => { const i = (y * W + x) * 4; px[i] = clamp(c[0], 0, 255); px[i + 1] = clamp(c[1], 0, 255); px[i + 2] = clamp(c[2], 0, 255); px[i + 3] = a; };
  // Paint one face: fn(fx, fy) with fx, fy in 0..1 across the face; fur noise and soft shading added.
  const paint = (rect, fn, light = 1) => {
    const [x0, y0, w, h] = rect;
    for (let y = y0 * S; y < (y0 + h) * S; y++) for (let x = x0 * S; x < (x0 + w) * S; x++) {
      const fx = (x / S - x0) / w, fy = (y / S - y0) / h;
      let c = fn(fx, fy, x, y);
      const fur = 0.92 + 0.12 * hash(x, Math.floor(y / 2), name.length) + 0.06 * hash(Math.floor(x / 3), Math.floor(y / 3), 7);
      const edge = 1 - 0.18 * Math.pow(Math.max(Math.abs(fx - 0.5), Math.abs(fy - 0.5)) * 2, 4);
      c = c.map(v => v * fur * edge * light);
      set(x, y, c);
    }
  };
  const fur = hex(L.fur), shade = hex(L.shade), belly = hex(L.belly), paw = hex(L.paw);
  const furGrad = (k = 0) => (fx, fy) => mixc(fur, shade, clamp(fy * 0.55 + k));
  for (const [part, box] of Object.entries(BOX)) {
    const F = faces(box);
    const isLeg = /Front|Foot|Haunch/.test(part);
    for (const [face, rect] of Object.entries(F)) {
      let fn = furGrad(face === 'bottom' ? 0.35 : face === 'top' ? -0.15 : 0);
      if (part === 'body' && face === 'bottom') fn = () => belly;
      if (isLeg && (L.paw !== L.fur) && (part.includes('Front') || part.includes('Foot'))) fn = (fx, fy) => mixc(paw, mixc(paw, [0, 0, 0], 0.3), fy * 0.4);
      if (part === 'tail') fn = (fx, fy) => mixc(belly, [255, 255, 255], 0.4 - Math.hypot(fx - 0.5, fy - 0.5) * 0.4);
      if (part === 'nose') fn = () => hex(L.nose);
      paint(rect, fn, face === 'top' ? 1.06 : face === 'bottom' ? 0.86 : 1);
    }
  }
  // Inner ears.
  for (const ear of ['rightEar', 'leftEar']) {
    const [x0, y0, w, h] = faces(BOX[ear]).front;
    paint([x0, y0, w, h], (fx, fy) => (fx > 0.2 && fx < 0.8 && fy > 0.12 && fy < 0.92 ? mixc(hex(L.ear), [255, 255, 255], 0.15 * (1 - fy)) : furGrad()(fx, fy)));
  }
  // Face: big eyes with a highlight, cheeks, a tiny mouth.
  const [hx, hy, hw, hh] = faces(BOX.head).front;
  paint([hx, hy, hw, hh], (fx, fy) => {
    let c = mixc(fur, shade, fy * 0.35);
    for (const ex of [0.22, 0.78]) {
      const d = Math.hypot((fx - ex) * 1.25, fy - 0.42);
      if (d < 0.17) {
        c = hex(L.eye);
        if (L.glowEye) c = mixc(hex(L.eye), [255, 255, 255], clamp(0.35 - d * 2));
        if (Math.hypot(fx - ex + 0.05, fy - 0.36) < 0.05) c = [255, 255, 255];
      } else if (L.glowEye && d < 0.24) c = mixc(c, hex(L.eye), 0.35);
    }
    if (Math.hypot((fx - 0.5) * 1.6, fy - 0.78) < 0.09) c = hex(L.nose);
    for (const cx of [0.16, 0.84]) if (Math.hypot(fx - cx, fy - 0.72) < 0.1) c = mixc(c, [255, 140, 170], 0.35);
    return c;
  });
  // Storm: gold lightning down both sides of the body and across the back.
  if (L.bolt) {
    const zig = (fx, fy) => Math.abs(fy - (0.5 + 0.32 * (((fx * 3) % 1) < 0.5 ? ((fx * 3) % 1) * 2 - 0.5 : 1.5 - ((fx * 3) % 1) * 2))) < 0.09;
    for (const face of ['east', 'west', 'top']) {
      const r = faces(BOX.body)[face];
      paint(r, (fx, fy) => (face === 'top' ? zig(fy, fx) : zig(fx, fy)) ? mixc(hex(L.bolt), [255, 255, 255], 0.2) : furGrad()(fx, fy));
    }
  }
  // Trapper: a blonde tuft on the head, and his green smiley on the back.
  if (L.tuft) paint(faces(BOX.head).top, (fx, fy) => (Math.hypot(fx - 0.5, fy - 0.45) < 0.38 ? mixc(hex(L.tuft), [255, 240, 170], hash(Math.floor(fx * 40), Math.floor(fy * 12), 3) * 0.5) : furGrad(-0.15)(fx, fy)));
  if (L.smiley) {
    paint(faces(BOX.body).top, (fx, fy) => {
      const x = (fx - 0.5) * 1.0, y = (fy - 0.4) * 0.6;   // the back face is 6 wide, 10 long
      const r = Math.hypot(x, y * 1.67);
      let c = furGrad(-0.15)(fx, fy);
      if (Math.hypot(x + 0.17, y + 0.05) < 0.06 || Math.hypot(x - 0.17, y + 0.05) < 0.06) c = [10, 10, 10];
      if (Math.abs(r - 0.26) < 0.035 && y > 0.04) c = [10, 10, 10];
      return c;
    });
  }
  return png({ w: W, h: H, px });
}

const out = process.argv[2] || path.join(__dirname, '..', 'assets', 'pets');
fs.mkdirSync(out, { recursive: true });
for (const [name, L] of Object.entries(LOOKS)) fs.writeFileSync(path.join(out, `bunny_${name}.png`), draw(name, L));

// ---- the new baby chicken (64x32 canvas, boxes as CHICK in Pets.java): yellow cube, black eyes that wrap the
// front corners, brown beak, orange-yellow wings, brown legs.
function drawChick() {
  const px = Buffer.alloc(W * H * 4);
  const set = (x, y, c) => { const i = (y * W + x) * 4; px[i] = clamp(c[0], 0, 255); px[i + 1] = clamp(c[1], 0, 255); px[i + 2] = clamp(c[2], 0, 255); px[i + 3] = 255; };
  // faces in strip order: side (touching the front on its right), front, side (touching on its left), back; top, bottom
  const boxFaces = (u, v, w, h, d) => ({ sideA: [u, v + d, d, h], front: [u + d, v + d, w, h], sideB: [u + d + w, v + d, d, h], back: [u + 2 * d + w, v + d, w, h], top: [u + d, v, w, d], bottom: [u + d + w, v, w, d] });
  const paint = (r, fn) => { for (let y = Math.floor(r[1] * S); y < Math.ceil((r[1] + r[3]) * S); y++) for (let x = Math.floor(r[0] * S); x < Math.ceil((r[0] + r[2]) * S); x++) set(x, y, fn((x / S - r[0]) / r[2], (y / S - r[1]) / r[3])); };
  const Y = hex('#FFD21F'), Yd = hex('#E0A800'), Yl = hex('#FFE04A'), black = [16, 14, 10];
  const B = boxFaces(0, 0, 4, 4, 4);
  paint(B.top, () => Yl); paint(B.bottom, () => Yd); paint(B.back, (fx, fy) => mixc(Y, Yd, fy * 0.5));
  const eye = fy => fy > 0.3 && fy < 0.62;
  paint(B.front, (fx, fy) => ((fx < 0.25 || fx > 0.75) && eye(fy) ? black : fy > 0.75 ? Yd : mixc(Y, Yd, fy * 0.3)));
  paint(B.sideA, (fx, fy) => (fx > 0.75 && eye(fy) ? black : fy > 0.75 ? Yd : mixc(Y, Yd, 0.25 + fy * 0.3)));
  paint(B.sideB, (fx, fy) => (fx < 0.25 && eye(fy) ? black : fy > 0.75 ? Yd : mixc(Y, Yd, 0.25 + fy * 0.3)));
  for (const [f, r] of Object.entries(boxFaces(0, 8, 2, 1, 1))) paint(r, () => (f === 'top' ? hex('#9A6A3A') : hex('#7A4E26')));          // beak
  for (const r of Object.values(boxFaces(8, 8, 0.5, 2, 0.5))) paint(r, () => hex('#A8743C'));                                             // legs
  for (const r of Object.values(boxFaces(12, 8, 1.5, 0.3, 1.7))) paint(r, () => hex('#9A6A3A'));                                          // feet
  for (const [f, r] of Object.entries(boxFaces(16, 0, 0.5, 2, 2.5))) paint(r, (fx, fy) => mixc(hex('#FFB81C'), hex('#E89A00'), f === 'front' || f === 'back' ? 0.5 : fy * 0.6));   // wings
  return png({ w: W, h: H, px });
}
fs.writeFileSync(path.join(out, 'bunny_chick.png'), drawChick());
console.log('drew the chick');
