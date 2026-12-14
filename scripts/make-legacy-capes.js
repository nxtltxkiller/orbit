'use strict';
// Redraws Orbit's 15 original capes (orbit .. aurora from make-capes.js, lightning .. dragon from make-hd-capes.js) in the
// sleek style of the cape pack: muted colourways, one strong motif, flat layered shapes, no bloom, no glow layer, a plain
// dark border. Each is a 12-frame loop (<id>_0..11.png at 12x, 768x384) plus a still <id>.png at 16x (1024x512), exactly
// how make-cape-pack.js renders its hd motifs. Old <id>_glow / <id>_N_glow files are deleted.
// Ids are fixed (players' skins store them by index): never rename or reorder.
// Run: node scripts/make-legacy-capes.js        ONLY=frost,ember node scripts/make-legacy-capes.js
const fs = require('fs');
const path = require('path');
const { renderFace, draw, hex, mixc, clamp, smooth, fbm, vnoise, hash, rng, distLine, bolt } = require('./make-hd-capes');
const { moon, rot, T2, loopOff, G, mulc } = require('./make-cape-pack');

const H = hex;
const S = Math.sin, C = Math.cos;
const ell = (u, v, cx, cy, rx, ry, a = 0) => { const [x, y] = rot(u, v, cx, cy, -a); return Math.hypot((x - cx) / rx, (y - cy) / ry); };   // <1 inside a rotated ellipse
const twinkle = (c, u, v, f, n, seed, box, col, keep = () => true) => {   // small four-point stars, gently twinkling
  for (let i = 0; i < n; i++) {
    const sx = box[0] + hash(i, 1, seed) * (box[2] - box[0]), sy = box[1] + hash(i, 2, seed) * (box[3] - box[1]);
    const tw = 0.55 + 0.45 * S((f + hash(i, 3, seed)) * T2), big = hash(i, 4, seed) > 0.8 ? 1.6 : 1;
    if (Math.abs(u - sx) + Math.abs(v - sy) < (0.05 + 0.05 * tw) * big && keep(sx, sy)) c = mixc(c, col, 0.45 + 0.45 * tw);
  }
  return c;
};
// motes that fade in, drift a little and fade out (each on its own phase): the loop is seamless and nothing streaks
const motes = (c, u, v, f, n, seed, box, drift, size, col, amt = 0.85) => {
  for (let i = 0; i < n; i++) {
    const life = (f + hash(i, 1, seed)) % 1, x = box[0] + hash(i, 2, seed) * (box[2] - box[0]) + drift[0] * life + 0.15 * S(life * T2 + i);
    const y = box[1] + hash(i, 3, seed) * (box[3] - box[1]) + drift[1] * life, r = size * (0.6 + 0.4 * hash(i, 4, seed));
    const d = Math.hypot(u - x, v - y);
    if (d < r) c = mixc(c, col, amt * S(Math.PI * life) * clamp((r - d) / (r * 0.35)));
  }
  return c;
};

// ---------------------------------------------------------------- Orbit: the brand mark, an ivory planet and its ring
function orbitArt(u, v, f) {
  let c = mixc(H('#08090A'), H('#191A1D'), clamp(1 - Math.hypot(u - 5, v - 7.4) / 8.5));
  c = twinkle(c, u, v, f, 26, 11, [0.6, 0.6, 9.4, 15.4], H('#E9E6DE'), (x, y) => Math.hypot(x - 5, y - 7.6) > 3.4);
  const cx = 5, cy = 7.6, R = 2.75, tilt = -0.42, A = 4.45, B = 1.3, ivory = H('#E9E5DB'), ringC = H('#C9C6BE'), ink = H('#0B0C0E');
  const [x, y] = rot(u, v, cx, cy, -tilt);   // ring frame
  const rr = Math.hypot((x - cx) / A, (y - cy) / B), dRing = Math.abs(rr - 1) * Math.min(A, B) / Math.max(0.35, Math.hypot((x - cx) / A * B / A, (y - cy) / B));
  const onRing = dRing < 0.15, gapRing = dRing < 0.3, front = y > cy;
  const d = Math.hypot(u - cx, v - cy);
  if (onRing && !front) c = ringC;
  if (d < R) {   // the planet: soft-lit ivory, faint bands drifting
    const px = (u - cx) / R, py = (v - cy) / R, z = Math.sqrt(Math.max(0, 1 - px * px - py * py));
    const lit = clamp(0.25 + 0.75 * (-px * 0.5 - py * 0.55 + z * 0.62));
    let k = mixc(mixc(H('#3A3935'), H('#8E897F'), clamp(lit * 2)), ivory, smooth(0.42, 0.56, lit));   // two-tone: a soft terminator, not a gradient
    k = mixc(k, mixc(k, H('#BDB6A6'), 0.5), clamp(S((py * 5 + fbm(px * 2 + f * 0.6, py * 2, 3) * 0.8) * 2.2)) * 0.18 * z);
    k = mixc(k, H('#6E6A62'), smooth(0.05, 0.2, px * 0.62 + py * 0.62) * 0.7);   // the night side, lower right
    if (d > R - 0.1 && -px - py > 0.2) k = mixc(k, [255, 253, 248], 0.5);   // crisp lit limb
    c = k;
  }
  if (front && gapRing && !onRing && d < R + 0.05) c = ink;   // the dark gap where the ring crosses the planet (as in the logo)
  if (onRing && front) c = mixc(ringC, [255, 253, 248], clamp(0.25 - (y - cy) * 0.2));
  const ang = Math.atan2((y - cy) / B, (x - cx) / A), ga = f * T2 - 1.2;   // a soft light running round the ring once a loop
  if (onRing && (front || d >= R)) c = mixc(c, [255, 255, 252], 0.55 * Math.exp(-Math.pow(Math.atan2(S(ang - ga), C(ang - ga)) * 2.2, 2)));
  const [sx, sy] = rot(cx + A * C(-0.62), cy + B * S(-0.62), cx, cy, tilt), sd = Math.hypot(u - sx, v - sy);   // the moon on the ring (upper right)
  if (sd < 0.62) c = ink;
  if (sd < 0.46) c = mixc(H('#6A6760'), ivory, clamp(0.95 - Math.hypot(u - sx + 0.18, v - sy + 0.18) * 1.6));
  return c;
}

// ---------------------------------------------------------------- Frost: one crystal snowflake, slowly turning light
function frostArt(u, v, f) {
  let c = mixc(H('#0E141B'), H('#1E2A36'), clamp(1 - Math.hypot(u - 5, v - 7.6) / 9));
  const rime = fbm(u * 1.3, v * 1.3, 21);   // frost creeping in from the corners
  c = mixc(c, H('#5D7385'), clamp((rime - 0.35) * 2.2) * clamp((Math.min(Math.hypot(u, v), Math.hypot(10 - u, v), Math.hypot(u, 16 - v), Math.hypot(10 - u, 16 - v)) - 3.2) / -2.2) * 0.55);
  c = motes(c, u, v, f, 14, 22, [0.6, 0.4, 9.4, 13.5], [0.3, 1.6], 0.09, H('#DCE5EE'), 0.7);
  const cx = 5, cy = 8.0, a0 = 0.05 * S(f * T2);
  let a = Math.atan2(v - cy, u - cx) - a0 - Math.PI / 2;
  const r = Math.hypot(u - cx, v - cy) / 1.13;
  a = ((a % (Math.PI / 3)) + Math.PI / 3) % (Math.PI / 3);
  const side = a < Math.PI / 6 ? 1 : -1;
  if (a > Math.PI / 6) a = Math.PI / 3 - a;
  const x = r * C(a), y = r * S(a);   // folded: one half-arm along +x
  let d = 9, facet = 0;
  const seg = (ax, ay, bx, by, w0, w1) => { const dx = bx - ax, dy = by - ay, t = clamp(((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy)), dd = Math.hypot(x - ax - dx * t, y - ay - dy * t) - (w0 + (w1 - w0) * t); if (dd < d) { d = dd; facet = (x - ax) * dy - (y - ay) * dx; } };
  seg(0, 0, 3.75, 0, 0.2, 0.03);                        // the arm
  for (const [bx, L, w] of [[1.25, 1.15, 0.13], [2.15, 0.95, 0.11], [2.9, 0.55, 0.08]]) seg(bx, 0, bx + L * 0.5, L * 0.866, w, 0.035);   // its branches
  seg(3.75, 0, 3.95, 0, 0.05, 0.0);
  const hexd = Math.hypot(u - cx, v - cy) / 1.13 * C(((Math.atan2(v - cy, u - cx) - a0) % (Math.PI / 3) + Math.PI / 3) % (Math.PI / 3) - Math.PI / 6);   // the centre plate
  if (hexd < 0.95) { d = Math.min(d, hexd - 0.95); }
  if (d < 0.06) c = mixc(c, H('#0B1016'), 0.55);   // a thin dark keyline so it reads on any background
  if (d < 0) {
    const lit = side * (y > 0.02 ? 1 : 0) > 0 ? 1 : 0.5;   // two facets per arm: one catches the light
    c = mixc(H('#7F95A8'), H('#EEF3F7'), lit * 0.75 + 0.15);
    if (d > -0.035) c = mixc(c, H('#F7FAFC'), 0.6);
    if (hexd < 0.95) { c = hexd < 0.82 ? mixc(H('#1A2632'), H('#2A3A4A'), 0.5) : H('#E4EBF1'); if (hexd < 0.3) c = H('#E4EBF1'); }
    const glint = Math.exp(-Math.pow(r - (0.4 + f * 4.4), 2) * 6) * S(Math.PI * f);   // light running out along the arms
    if (hexd >= 0.95) c = mixc(c, [255, 255, 255], glint * 0.45);
  }
  return c;
}

// ---------------------------------------------------------------- Ember: a heraldic flame over smouldering logs
function emberArt(u, v, f) {
  let c = mixc(H('#0B0807'), H('#1F120D'), clamp(v / 16));
  c = mixc(c, H('#24160F'), Math.exp(-Math.pow((u - 5) / 3, 2) - Math.pow((v - 9) / 5, 2)) * 0.55);   // warm air behind
  c = motes(c, u, v, f, 7, 31, [3.6, 1.6, 6.4, 3.4], [0.3, -1.4], 0.08, H('#D9B48A'), 0.9);   // a few embers lifting off the tip
  const flame = (ox, base, tip, wmax, ph, amp) => {   // a teardrop tongue that sways from its base
    const t = (base - v) / (base - tip);
    if (t < 0 || t > 1) return 9;
    const sway = amp * t * t * S(t * 3.2 - f * T2 + ph), w = wmax * Math.pow(S(Math.PI * Math.pow(t, 0.62)), 0.85) * (1 - t * 0.15);
    return Math.abs(u - ox - sway) - w;
  };
  const tongues = [[2.75, 12.3, 7.2, 0.9, 1.7, 0.35], [7.25, 12.3, 6.8, 0.95, 4.1, 0.35], [5, 12.4, 2.4, 2.15, 0, 0.5]];
  const layers = [[0, H('#5A3222')], [0.35, H('#8E5E3E')], [1.1, H('#E2D2B6')]];
  for (const [ox, base, tip, w, ph, amp] of tongues) for (const [inset, col] of layers) {
    const k = inset / 2.15 * w, d = flame(ox, base - k * 0.25, tip + k * 1.9 * (w / 2.15) + inset * 0.9, Math.max(0.05, w - k), ph + inset * 0.6, amp * (1 - inset * 0.3));
    if (d < 0) c = col;
  }
  // logs: two crossed charred logs with glowing seams
  for (const [ang, len] of [[0.32, 3.4], [-0.32, 3.4]]) {
    const [x, y] = rot(u, v, 5, 12.8, -ang);
    if (Math.abs(x - 5) < len * 0.85 && Math.abs(y - 12.8) < 0.3) {
      c = mixc(H('#1A110D'), H('#3A2820'), clamp(0.6 - (y - 12.8) * 1.2));
      const seam = Math.abs(S(x * 3.1 + hash(Math.floor(x * 1.4), ang > 0 ? 1 : 2, 33) * 3));
      if (seam < 0.1 && Math.abs(y - 12.8) < 0.2) c = mixc(H('#7A3820'), H('#D08A50'), 0.5 + 0.5 * S(f * T2 + x * 2));
      if (Math.abs(Math.abs(x - 5) - len * 0.85) < 0.18) c = mixc(H('#5A4034'), H('#8A6A58'), 0.5);   // cut ends
    }
  }
  if (v > 13.6) c = mixc(c, H('#0A0706'), clamp((v - 13.6) / 0.8));   // ground
  return c;
}

// ---------------------------------------------------------------- Void: a total eclipse, a cold corona turning slowly
function voidArt(u, v, f) {
  let c = mixc(H('#050506'), H('#101014'), clamp(1 - Math.hypot(u - 5, v - 7.2) / 9));
  c = twinkle(c, u, v, f, 22, 41, [0.6, 0.6, 9.4, 15.4], H('#C9CDD6'), (x, y) => Math.hypot(x - 5, y - 7.2) > 4.6);
  const cx = 5, cy = 7.2, R = 2.35, d = Math.hypot(u - cx, v - cy), a = Math.atan2(v - cy, u - cx);
  const [ox, oy] = loopOff(f, 0.35);
  const streak = fbm(C(a) * 1.6 + ox, S(a) * 1.6 + oy, 43);   // corona streamers
  const lean = 0.7 + 0.3 * clamp(-(C(a) + S(a)) * 0.7 + 0.5);   // the corona is wider on the upper left
  if (d > R) c = mixc(c, H('#8E95A3'), Math.exp(-(d - R) * (1.5 - streak * 0.9) / lean) * 0.55 * (0.5 + 0.6 * streak) * lean);
    if (d <= R) c = H('#030304');
  const lw = 0.04 + 0.14 * clamp(-(C(a) + S(a)) * 0.75);   // the limb, a crescent thicker on the upper left
  if (d > R - 0.02 && d < R + lw) c = mixc(H('#C9CED8'), [255, 255, 255], 0.3 * clamp(1 - (d - R) / lw) + 0.1);
  const bead = a - (f * T2 - 2.2), bd = Math.atan2(S(bead), C(bead));   // Baily's bead sliding round the limb
  if (Math.abs(d - R) < 0.11) c = mixc(c, [255, 255, 255], Math.exp(-bd * bd * 30) * 0.85);
  return c;
}

// ---------------------------------------------------------------- Founder: a gold crown in a laurel wreath, black velvet
function founderArt(u, v, f) {
  let c = mixc(H('#080706'), H('#17140F'), clamp(0.7 - Math.hypot(u - 5, v - 7.6) / 9 + S(u * 1.9 + v * 0.25) * 0.06));
  if (Math.abs(((u + 0.3) % 1.4) - 0.7) < 0.025) c = mixc(c, G[0], 0.45);   // fine gold pinstripes
  const gold = lit => mixc(G[0], mixc(G[2], G[3], 0.35), clamp(lit));
  const glint = t => Math.exp(-Math.pow((u * 0.7 + v * 0.5) - (f * 30 - 6), 2) * 0.5) * 0.5;
  const cx = 5, cy = 8.6, R = 3.35;
  let wreath = null;
  for (const sg of [-1, 1]) for (let k = 0; k < 9; k++) {   // laurel: leaves along an arc up each side
    const t = k / 8, ang = Math.PI / 2 + sg * (0.45 + t * 2.1), lx = cx + C(ang) * R, ly = cy + S(ang) * R * 1.05;
    for (const io of [-1, 1]) {
      const la = ang + sg * Math.PI / 2 + io * 0.55 * sg, len = 0.62 - t * 0.12;
      const mx = lx + C(ang) * io * 0.32, my = ly + S(ang) * io * 0.32;
      const e = ell(u, v, mx + C(la) * len * 0.1, my + S(la) * len * 0.1, len, 0.16, la);
      if (e < 1) wreath = gold(0.8 - e * 0.35 + (io > 0 ? -0.2 : 0.1) - (v - cy) * 0.04);
      if (e < 1 && Math.abs((rot(u, v, mx, my, -la)[1] - my)) < 0.025) wreath = gold(0.3);   // the leaf's midrib
    }
  }
  const stem = Math.abs(Math.hypot(u - cx, (v - cy) / 1.05) - R);
  if (stem < 0.06 && v > cy - 2.6) wreath = wreath || gold(0.45);
  if (Math.abs(u - cx) < 0.9 && Math.abs(v - (cy + R * 1.05 + 0.1)) < 0.13) wreath = gold(0.55);   // the tie at the bottom
  if (wreath) c = mixc(wreath, [255, 250, 232], glint());
  // the crown, drawn at 1.3x
  { const K = 1.3; u = cx + (u - cx) / K; v = 7.6 + (v - 8.3) / K; }
  const by = 8.9, top = 6.0, x = u - cx, ax = Math.abs(x);
  let crown = null;
  if (ax < 1.75 && v > by - 0.55 && v < by + 0.25) crown = gold(0.75 - (v - by + 0.55) * 0.5);   // band
  if (ax < 1.75 && Math.abs(v - (by - 0.15)) < 0.05) crown = gold(0.25);
  if (v < by - 0.5 && v > top - 0.6) {   // three points, the middle one tallest, valleys curving between
    const peak = [[0, top - 0.4], [1.45, top + 0.35]];
    for (const [px, py] of peak) {
      const t = (by - 0.5 - v) / (by - 0.5 - py);
      if (t > 0 && t < 1 && Math.abs(ax - px) < 0.62 * (1 - t) + 0.08) crown = gold(0.85 - t * 0.2 - (ax - px) * (x > 0 ? 0.25 : -0.25) * 0.5);
    }
  }
  for (const [px, py, r] of [[0, top - 0.55, 0.26], [1.45, top + 0.2, 0.22]]) for (const sg of [-1, 1]) {
    const dd = Math.hypot(u - cx - sg * px, v - py);
    if (dd < r * 0.8) crown = gold(1.0 - Math.hypot(u - cx - sg * px + r * 0.3, v - py + r * 0.3) / r * 0.8);   // gold finials
  }
  for (const gx of [-1.1, 0, 1.1]) { const dd = Math.hypot((u - cx - gx) / 1.2, v - (by - 0.17)); if (dd < 0.2) crown = gx === 0 ? mixc(H('#2A0E10'), H('#7A3A3C'), clamp(1 - dd * 4)) : mixc(H('#0C0C0E'), H('#4A4A50'), clamp(1 - dd * 4)); }
  if (crown) c = mixc(crown, [255, 250, 232], glint());
  return c;
}

// ---------------------------------------------------------------- Glacier Crown: a crown of ice spires over a glacier
function glacierArt(u, v, f) {
  let c = mixc(H('#0B1117'), H('#1D2B37'), clamp(v / 14));
    c = twinkle(c, u, v, f, 18, 51, [0.6, 0.6, 9.4, 5.5], H('#E3EBF2'));
  c = motes(c, u, v, f, 10, 52, [0.6, 0.8, 9.4, 11], [0.2, 1.4], 0.08, H('#DCE5EE'), 0.6);
  const ridge = 13.6 - 0.9 * Math.max(0, 1 - Math.abs(u - 2.2) / 2.6) - 0.6 * Math.max(0, 1 - Math.abs(u - 7.9) / 2.3) + 0.05 * S(u * 7);   // glacier peaks
  if (v > ridge) { c = mixc(H('#5B6F80'), H('#2A3846'), clamp((v - ridge) / 3)); if (v < ridge + 0.25 && (u < 2.2 || (u > 5.2 && u < 7.9))) c = mixc(H('#C9D6E1'), c, (v - ridge) / 0.25); }
  const glint = Math.exp(-Math.pow(u - (f * 16 - 3), 2) * 0.9);   // a light crossing the facets
  const ice = (lit, k) => mixc(mixc(H('#5D7A93'), H('#EAF1F6'), clamp(lit)), [255, 255, 255], glint * 0.45 * k);
  const cx = 5, baseOf = x => 10.3 + 0.09 * (x - cx) * (x - cx);
  for (let k = -3; k <= 3; k++) {   // seven faceted spires, tallest in the middle
    const sx = cx + k * 0.92, base = baseOf(sx), h = 5.0 - Math.abs(k) * 0.9 - (Math.abs(k) === 3 ? 0.4 : 0), w = 0.36 - Math.abs(k) * 0.025, tipL = 1.0;
    const top = base - h;
    if (v < top || v > base) continue;
    const t = v - top, half = t < tipL ? w * t / tipL : w, dx = u - sx;
    if (Math.abs(dx) < half + 0.05) {
      c = H('#0D141B');
      if (Math.abs(dx) < half) c = dx < 0 ? ice(0.95 - t * 0.06, 1) : ice(0.42 - t * 0.04, 0.6);
      if (dx < 0 && Math.abs(dx + half) < 0.04) c = H('#F4F8FB');   // a crisp lit edge
      if (Math.abs(dx) < 0.03 && t > 0.05) c = ice(1.1, 1);   // the ridge catching light
    }
  }
  const by = baseOf(u);   // the band: a row of faceted gems
  if (Math.abs(u - cx) < 3.4 && v > by - 0.2 && v < by + 0.85) {
    const x = u - cx, cell = Math.round(x / 0.68), gx = x - cell * 0.68, gy = v - by - 0.32;
    c = ice(0.55 - gy * 0.5, 0.8);
    if (Math.abs(gx) + Math.abs(gy) * 1.1 < 0.26) c = Math.abs(gx) < 0.02 || Math.abs(gy) < 0.02 ? ice(1.1, 1) : ice(gx < 0 === gy < 0 ? 0.95 : 0.35, 1);
    if (Math.abs(v - by + 0.2) < 0.05 || Math.abs(v - by - 0.85) < 0.05) c = H('#0D141B');
  }
  return c;
}

// ---------------------------------------------------------------- Aurora: a ribbon of light over two ranges and a still lake
function auroraArt(u, v, f) {
  let c = mixc(H('#05080A'), H('#0E161B'), clamp(v / 12));
  c = twinkle(c, u, v, f, 20, 61, [0.5, 0.5, 9.5, 10], H('#DCE6E2'));
  const lake = 14.5, vv = v > lake ? 2 * lake - v + 0.07 * S(v * 10 + f * T2) : v;   // reflections under the lake line
  const [ox, oy] = loopOff(f, 0.5);
  let glow = c, a = 0;
  for (const [k, y0, slope, amp, ht, col, col2, k2] of [[1, 5.2, -0.05, 0.4, 2.6, H('#5E8A7E'), H('#4A4466'), 0.45], [0, 8.4, 0.06, 0.55, 5.2, H('#7FA595'), H('#5A5274'), 0.95]]) {
    const edge = y0 + u * slope + amp * S(u * 1.3 + k * 2.4 + 0.3 * S(f * T2 + k)) + 0.25 * S(u * 3.1 + k + 0.4 * S(f * T2)) + 0.35 * fbm(u * 0.5 + ox * 0.3, k * 5 + oy * 0.3, 62);   // the curtain's lower hem, a slow S
    const up = edge - vv;
    if (up < -0.35) continue;
    const rays = 0.4 + 0.6 * vnoise(u * 3.4 + ox * 1.4 + k * 9, oy + k, 63 + k), fold = 0.75 + 0.25 * S(u * 2.1 + vv * 0.2 + f * T2 + k);
    const I = (smooth(-0.35, 0.05, up) + smooth(-2.4, -0.1, up) * 0.25) * Math.exp(-Math.max(0, up) / (ht * (0.5 + rays * 0.7))) * rays * fold * k2;
    const hem = Math.exp(-Math.pow(up / 0.18, 2)) * 0.35 * k2;   // the bright hem
    glow = mixc(glow, mixc(col, col2, clamp(up / ht)), clamp(I * 1.25));
    glow = mixc(glow, H('#D4E2DA'), hem * rays);
    a = Math.max(a, I);
  }
  c = mixc(c, glow, v > lake ? 0.4 : 1);
  const far = 13.9 - 1.2 * Math.max(0, 1 - Math.abs(u - 2.8) / 3.0) - 0.8 * Math.max(0, 1 - Math.abs(u - 7.9) / 2.4) + 0.04 * S(u * 11);
  const near = 14.1 - 0.4 * Math.max(0, 1 - Math.abs(u - 6.2) / 3.5) + 0.05 * S(u * 2.3);
  const pine = (tx, h) => { const t = (v - (lake - h)) / h; return t > 0 && t <= 1 && Math.abs(u - tx) < t * 0.34 * (0.72 + 0.28 * Math.abs(S(t * 16))); };
  if (v > far && v <= lake) c = mixc(H('#16222A'), H('#2A3E44'), clamp((far + 0.6 - v) / 0.6) * 0.8);   // the far range, its crest catching the aurora
  let land = v > near && v <= lake;
  for (const [tx, h] of [[0.6, 1.6], [1.2, 1.1], [9.1, 1.8], [9.6, 1.2], [4.6, 0.7]]) land = land || pine(tx, h);
  if (land) c = H('#06090B');
  if (v > lake) c = mixc(c, H('#05080A'), clamp((v - lake) / 3) * 0.5);
  return c;
}

// ---------------------------------------------------------------- Lightning: one clean bolt out of a storm
const LIGHTNING = (() => {
  const r = rng(91), main = bolt([4.6, 3.0], [5.7, 13.4], 4.4, 7, r);
  return { main, forks: [bolt(main[40], [2.3, 8.9], 2.2, 5, r), bolt(main[78], [8.1, 10.9], 1.8, 5, r), bolt(main[22], [7.3, 5.6], 1.4, 4, r)] };
})();
function lightningArt(u, v, f) {
  const fl = [1, 0.62, 0.48, 0.42, 0.4, 0.38, 0.38, 0.4, 0.42, 0.45, 0.5, 0.56][Math.floor(f * 12) % 12];   // one flash, then it settles   // a flicker that eases out and builds back
  let c = mixc(H('#080A0E'), H('#141A22'), clamp(v / 15));
  const [ox, oy] = loopOff(f, 0.4), cl = fbm(u * 0.42 + ox, v * 0.75 + oy, 71), band = smooth(5.2, 1.2, v);
  c = mixc(c, mixc(H('#1F2632'), H('#7D8A9E'), fl * 0.55), smooth(0.3, 0.62, cl) * band);   // storm clouds, lit from inside
  c = mixc(c, H('#A4B0C2'), smooth(0.62, 0.82, cl) * band * 0.35 * fl);
  const rx = u * 1.2 + v * 0.3 - f * 3, rc = Math.floor(rx * 2.5);   // faint slanting rain
  if (Math.abs(((rx * 2.5) % 1) - 0.5) < 0.03 && hash(rc, Math.floor(v * 0.7 + f * 12), 72) > 0.6 && v > 3) c = mixc(c, H('#3A4656'), 0.5);
  const d = distLine(u, v, LIGHTNING.main), tmain = clamp((v - 3) / 10.4);
  let df = 9;
  LIGHTNING.forks.slice(0, 2).forEach(b => { df = Math.min(df, distLine(u, v, b)); });
  c = mixc(c, H('#6F7D93'), (smooth(0.5, 0, d) * 0.35 + smooth(0.3, 0, df) * 0.2) * fl);   // a soft edge, not a bloom
  const core = smooth(0.24 - tmain * 0.18, 0.13 - tmain * 0.11, d), fcore = smooth(0.075, 0.025, df);
  c = mixc(c, mixc(H('#C9D3E0'), H('#F6F8FB'), fl), clamp(Math.max(core, fcore * 0.9)));
  const hill = 13.2 + 0.5 * S(u * 0.8 + 0.6) + 0.18 * S(u * 2.6);   // hills, lit at the strike
  if (v > hill) c = mixc(H('#07090C'), H('#1C2430'), Math.exp(-Math.hypot(u - 5.7, v - hill) * 1.2) * fl);
  return c;
}

// ---------------------------------------------------------------- Trapper: an orb web, a spider dropping on its thread
function trapperArt(u, v, f) {
  let c = mixc(H('#09090A'), H('#1A1B18'), clamp(1 - Math.hypot(u - 5, v - 6) / 9));
  const cx = 5, cy = 5.4, r = Math.hypot(u - cx, v - cy), a = Math.atan2(v - cy, u - cx), N = 14, sect = T2 / N;
  const am = ((a % sect) + sect) % sect - sect / 2;   // angle from the middle of this sector
  const sway = 0.04 * S(f * T2);
  let web = Math.abs(S(a - Math.round(a / sect) * sect)) * r < 0.035 && r > 0.25 ? 1 : 0;   // spokes
  const flat = r * C(am) / C(sect / 2), sag = 0.12 * C(am / (sect / 2) * Math.PI / 2);   // spiral rings, straight between spokes, sagging a little
  const ring = (flat + sag) / 0.72 + sway;
  if (r > 0.9 && r < 11 && Math.abs(ring - Math.round(ring)) * 0.72 < 0.03) web = 1;
  if (r < 0.9 && Math.abs(r - 0.6) < 0.03) web = 1;
  if (web) c = mixc(c, H('#CFD1C8'), 0.6 * (0.3 + 0.7 * clamp((4.2 - r) / 2.4)));
  for (let i = 0; i < 16; i++) {   // dew drops on the threads, catching the light in turn
    const k = Math.floor(hash(i, 1, 81) * N), rr = (2 + Math.floor(hash(i, 2, 81) * 8)) * 0.72, da = k * sect, dx = cx + C(da) * rr, dy = cy + S(da) * rr;
    const dd = Math.hypot(u - dx, v - dy), tw = Math.pow(0.5 + 0.5 * S((f + hash(i, 3, 81)) * T2), 3);
    if (dd < 0.11) c = mixc(H('#8C9088'), H('#F2F3EE'), 0.4 + 0.6 * tw);
  }
  // the spider on its silk, bobbing gently
  const sy = 9.6 + 0.35 * S(f * T2), ink = H('#0B0B0C'), K = 2.1;
  c = mixc(c, H('#3A3C34'), clamp(1 - Math.hypot(u - cx, v - 10.0) / 4.2) * 0.7);   // a pale wash behind, so the spider reads as a silhouette
  if (Math.abs(u - cx) < 0.03 && v > cy && v < sy - 0.5) c = mixc(c, H('#DADBD3'), 0.75);
  u = cx + (u - cx) / K; v = sy + (v - sy) / K;   // the spider is drawn at 1.75x
  let body = false;
  for (const sg of [-1, 1]) for (let k = 0; k < 4; k++) {   // legs: two segments, knees up
    const ay = sy - 0.15 + k * 0.17, kx = cx + sg * (0.95 + k * 0.12), ky = ay - 0.75 + k * 0.42 - (k > 1 ? 0.2 : 0), ex = cx + sg * (1.45 + (k === 0 || k === 3 ? 0.1 : 0.35)), ey = ay + (k - 1.5) * 0.85 + 0.35 + 0.06 * S(f * T2 + k);
    if (distLine(u, v, [[cx + sg * 0.2, ay], [kx, ky], [ex, ey]]) < 0.075 - (v > ky ? 0.015 : 0)) body = true;
  }
  const ceph = ell(u, v, cx, sy - 0.05, 0.42, 0.38), abd = ell(u, v, cx, sy + 0.95, 0.7, 0.85);
  if (body || ceph < 1 || abd < 1) c = ink;
  if (abd < 1) {   // a glossy abdomen with the toned-down smiley as its marking
    c = mixc(H('#0C0C0D'), H('#2E302C'), clamp(0.7 - Math.hypot(u - cx + 0.25, v - sy - 0.6) * 0.9));
    const mx = u - cx, my = v - sy - 0.95;
    if (Math.hypot(mx + 0.22, my + 0.15) < 0.075 || Math.hypot(mx - 0.22, my + 0.15) < 0.075 || (Math.abs(Math.hypot(mx, my + 0.05) - 0.33) < 0.045 && my > 0.04)) c = H('#6C7262');
    if (Math.hypot(u - cx + 0.3, v - sy - 0.55) < 0.09) c = mixc(c, H('#E4E6DC'), 0.55);
  }
  if (ceph < 1 && v < sy - 0.12 && Math.abs(Math.abs(u - cx) - 0.12) < 0.05 && Math.abs(v - sy + 0.24) < 0.05) c = H('#8E9482');   // eyes
  return c;
}

// ---------------------------------------------------------------- Inferno: a ring of fire, its flames climbing
function infernoArt(u, v, f) {
  let c = mixc(H('#070505'), H('#1A0C0A'), clamp(v / 15));
  const [ox, oy] = loopOff(f, 0.45);
  c = mixc(c, H('#130A09'), clamp((fbm(u * 0.4 + ox, v * 0.5 + oy, 91) - 0.45) * 2) * smooth(6, 1, v) * 0.8);   // smoke
  const cx = 5, cy = 8.4, R = 2.55, d = Math.hypot(u - cx, v - cy);
    if (d < R) c = mixc(H('#0A0606'), H('#24100D'), clamp(1 - d / R) * 0.7);   // the dark heart of the ring
  c = motes(c, u, v, f, 16, 92, [2, 1.5, 8, 6.5], [0.2, -1.6], 0.075, H('#D8A070'), 0.8);
  // flames: sample a point pulled down along the rise, so every tongue bends upward
  const N = 13, layers = [[1.0, H('#4A1612')], [0.68, H('#6A2016')], [0.4, H('#7E2E20')], [0.2, H('#A04A2C')], [0.08, H('#C99A7A')]];
  for (const [k, col] of layers) {
    const r = d, a0 = Math.atan2(v - cy, u - cx), toUp = Math.atan2(S(-Math.PI / 2 - a0), C(-Math.PI / 2 - a0));
    const a = a0 - Math.sign(toUp) * Math.min(Math.abs(toUp), Math.max(0, r - R) * 0.32);   // tongues curl toward the sky
    const cell = (a / T2 * N + N + 0.15 * S(f * T2)) % N, id = Math.floor(cell), t = cell - id;
    const up = clamp(-S(a + 0.45) * 0.7 + 0.3), L = (0.45 + 2.6 * up * up * (0.4 + 0.9 * hash(id, 3, 95)) + 0.9 * hash(id, 1, 95)) * (0.82 + 0.18 * S(f * T2 + id * 2.1));
    const tt = clamp((t - 0.5) / (0.5 + 0.3 * (hash(id, 2, 95) - 0.5)) * 0.5 + 0.5), tip = L * k * Math.pow(1 - Math.abs(2 * tt - 1), 0.8);   // lopsided tongues
    if (r > R - 0.3 * k && r < R + tip) c = col;
    if (Math.abs(r - R) < 0.2 * k + 0.02) c = col;   // the ring itself
  }
  return c;
}

// ---------------------------------------------------------------- Nebula: a spiral galaxy in a soft nebula
function nebulaArt(u, v, f) {
  let c = mixc(H('#06070B'), H('#0E1018'), clamp(1 - Math.hypot(u - 5, v - 8) / 9));
  const [ox, oy] = loopOff(f, 0.5);
  const wx = fbm(u * 0.3 + 4, v * 0.3, 101), n = fbm(u * 0.32 + wx * 1.4 + ox * 0.4, v * 0.26 + oy * 0.4, 102), dust = fbm(u * 0.8 + 9, v * 0.7, 103);
  c = mixc(c, H('#2E2A40'), smooth(0.45, 0.8, n) * 0.5);
  c = mixc(c, H('#2E4A54'), 0.6 * smooth(0.58, 0.85, fbm(u * 0.45 - 3 + ox * 0.3, v * 0.35 + 5, 104)) * 0.6);
  c = mixc(c, H('#07080C'), smooth(0.55, 0.72, dust) * smooth(0.4, 0.7, n) * 0.6);   // dark dust lanes
  c = twinkle(c, u, v, f, 10, 105, [0.5, 0.5, 9.5, 15.5], H('#E4E7EE'));
  const cx = 5, cy = 7.8, [x, y] = rot(u, v, cx, cy, 0.85), gx = (x - cx) / 2.0, gy = (y - cy) / 0.56 / 2.0, r = Math.hypot(gx, gy), a = Math.atan2(gy, gx);
  if (r < 4.2) {
    const spin = a - Math.log(r + 0.25) * 2.4 + f * 0.0, arm = Math.pow(0.5 + 0.5 * C(2 * spin), 3);
    const fall = Math.exp(-r * 0.75), clump = 0.75 + 0.5 * vnoise(r * 3.5, spin * 2, 106);
    c = mixc(c, mixc(H('#7C85A8'), H('#D9DCE6'), fall), clamp(arm * clump * (1 - r / 4.2) * 0.9 + fall * 0.55));
    c = mixc(c, H('#F2EFE8'), clamp(1 - r / 0.75) * (0.85 + 0.15 * S(f * T2)));   // bright core
    if (arm < 0.12 && r > 0.8 && r < 3.6) c = mixc(c, H('#0A0B10'), 0.25);
  }
  return c;
}

// ---------------------------------------------------------------- Cyber: a processor with traces running out, pulses on them
const CIRCUIT = (() => {
  const paths = [], cx = 5, cy = 7.6, hw = 2.1;
  for (const k of [-1.5, -0.5, 0.5, 1.5]) for (const sg of [-1, 1]) {   // sides
    const y0 = cy + k * 0.8, x0 = cx + sg * (hw + 0.25), x1 = x0 + sg * (0.3 + Math.abs(k) * 0.1), y1 = y0 + k * 0.7, x2 = cx + sg * (2.9 + hash(k * 4 + 9, sg + 2, 112) * 1.8);
    paths.push([[x0, y0], [x1, y0], [x1 + sg * Math.abs(y1 - y0), y1], [x2, y1]]);
  }
  for (const k of [-1.5, -0.5, 0.5, 1.5]) for (const sg of [-1, 1]) {   // top and bottom
    const x0 = cx + k * 0.8, y0 = cy + sg * (hw + 0.25), y1 = y0 + sg * (0.5 + (2 - Math.abs(k)) * 0.3), x1 = x0 + k * 0.55, y2 = cy + sg * (3.4 + hash(k * 4 + 3, sg + 5, 113) * 3.0);
    paths.push([[x0, y0], [x0, y1], [x1, y1 + sg * Math.abs(x1 - x0)], [x1, y2]]);
  }
  const lens = paths.map(p => p.slice(1).reduce((s, q, i) => s + Math.hypot(q[0] - p[i][0], q[1] - p[i][1]), 0));
  return { paths, lens, cx, cy, hw };
})();
const along = (p, len, t) => { let s = t * len; for (let i = 1; i < p.length; i++) { const l = Math.hypot(p[i][0] - p[i - 1][0], p[i][1] - p[i - 1][1]); if (s <= l) return [p[i - 1][0] + (p[i][0] - p[i - 1][0]) * s / l, p[i - 1][1] + (p[i][1] - p[i - 1][1]) * s / l]; s -= l; } return p[p.length - 1]; };
function cyberArt(u, v, f) {
  let c = mixc(H('#07090C'), H('#121821'), clamp(1 - Math.hypot(u - 5, v - 7.6) / 9));
  if (Math.abs(((u + 0.25) % 0.5) - 0.25) < 0.012 || Math.abs(((v + 0.25) % 0.5) - 0.25) < 0.012) c = mixc(c, H('#1A222C'), 0.6);   // a faint grid
  const { paths, lens, cx, cy, hw } = CIRCUIT;
  paths.forEach((p, i) => {
    const d = distLine(u, v, p);
    if (d < 0.07) c = H('#2C3843');
    const pad = Math.hypot(u - p[p.length - 1][0], v - p[p.length - 1][1]); if (pad < 0.2) c = pad < 0.1 && i % 2 ? H('#121820') : H('#5A6B7A');   // pads where the traces end
    const end = p[p.length - 1], pd = Math.hypot(u - p[1][0] * 0 - end[0], v - end[1]);
        if (i % 2 === 0) {   // pulses running out from the chip
      const t = (f + hash(i, 1, 111)) % 1, [px, py] = along(p, lens[i], t), pd2 = Math.hypot(u - px, v - py);
      if (d < 0.08 && pd2 < 0.42) c = mixc(c, H('#DDE4EA'), (1 - pd2 / 0.42) * S(Math.PI * t) * 0.8);
    }
  });
  const x = Math.abs(u - cx), y = Math.abs(v - cy), box = Math.max(x, y);
  if (box < hw + 0.28 && Math.min(x, y) < hw - 0.1 && box > hw && (true) && (x < hw ? Math.abs(((u - cx) / 0.7) - Math.round((u - cx) / 0.7)) < 0.18 && Math.abs(u - cx) < 1.5 : Math.abs(((v - cy) / 0.7) - Math.round((v - cy) / 0.7)) < 0.18 && Math.abs(v - cy) < 1.5)) c = H('#8C98A4');   // pins
  if (box < hw) {   // the package: dark, a bevelled rim, the Orbit mark etched on the die
    c = mixc(H('#0E1217'), H('#1C232C'), clamp(0.6 - (v - cy) * 0.15 - (u - cx) * 0.1));
    if (box > hw - 0.12) c = mixc(H('#3A4858'), H('#8EA0B4'), clamp(0.6 - (v - cy + u - cx) * 0.2));
    const rr = Math.hypot(u - cx, v - cy) / 1.35, [ex, ey] = rot(u, v, cx, cy, 0.42), er = Math.hypot((ex - cx) / 1.1 / 1.35, (ey - cy) / 0.32 / 1.35);
    const pulse = 0.55 + 0.25 * S(f * T2);
    if (Math.abs(rr - 0.55) < 0.05 || (Math.abs(er - 1) < 0.12 && rr > 0.6)) c = mixc(H('#9AA6B0'), H('#EEF1F3'), pulse);
    if (Math.abs(x - y) < 0.02 && box > hw - 0.45 && box < hw - 0.2) c = H('#3A4858');
    if (Math.hypot(u - cx + hw - 0.35, v - cy + hw - 0.35) < 0.09) c = H('#5F7A94');   // pin-1 dot
  }
  return c;
}

// ---------------------------------------------------------------- Blood Moon: a dark red moon over a castle on a crag
function bloodmoonArt(u, v, f) {
  let c = mixc(H('#080607'), H('#1F1011'), smooth(1, 13, v));
  c = twinkle(c, u, v, f, 16, 121, [0.5, 0.5, 9.5, 6], H('#D8C8C2'), (x, y) => Math.hypot(x - 5.2, y - 5.4) > 3.3);
  const mx = 5.2, my = 5.4, R = 2.9, md = Math.hypot(u - mx, v - my);
  c = mixc(c, H('#4A1C1C'), Math.exp(-Math.max(0, md - R) * 1.2) * 0.45);
  if (md < R) {
    const x = (u - mx) / R, y = (v - my) / R, z = Math.sqrt(Math.max(0, 1 - x * x - y * y)), lit = clamp(0.2 + 0.8 * (-x * 0.45 - y * 0.5 + z * 0.65));
    let m = mixc(H('#1A0B0C'), H('#7E3B37'), lit);
    m = mixc(m, mixc(H('#1A0B0C'), H('#4E2224'), lit), clamp((fbm(u * 0.8 + 3, v * 0.8, 122) - 0.47) * 3) * 0.65);   // maria
    for (const [ox, oy, cr] of [[-0.3, -0.3, 0.19], [0.35, 0.1, 0.15], [-0.05, 0.45, 0.12], [0.22, -0.5, 0.09]]) {
      const dc = Math.hypot(x - ox, y - oy) / cr;
      if (dc < 1) m = mixc(m, H('#160909'), dc < 0.8 ? 0.5 : 0.2);
      if (dc > 0.8 && dc < 1.08 && (x - ox) + (y - oy) > 0) m = mixc(m, H('#C99A8E'), 0.35);
    }
    c = m;
  }
  const [ox, oy] = loopOff(f, 0.5), cl = fbm((u + ox) * 0.22, v * 2.6 + oy * 0.2, 123);   // thin streaks of cloud across the moon
  
  for (const [bx, by, sc, ph] of [[2.2, 2.6, 0.32, 0], [7.9, 3.4, 0.26, 0.37], [3.4, 8.9, 0.22, 0.7]]) {   // bats circling
    const x = bx + 0.55 * C(f * T2 + ph * T2), y = by + 0.22 * S(f * T2 + ph * T2), dx = (u - x) / sc, dy = (v - y) / sc, flap = S(f * T2 * 3 + ph * 9);
    if (Math.abs(dx) < 1 && Math.abs(dy - Math.abs(dx) * 0.45 * flap + Math.abs(S(dx * 6)) * 0.12 * (1 - Math.abs(dx))) < 0.11 + 0.07 * (1 - Math.abs(dx))) c = H('#070505');
  }
  const ink = H('#090606');
  const u0 = u, v0 = v; u = 6.4 + (u - 5.2) / 1.1; v = 12.4 + (v - 13.6) / 1.1;   // the castle and its crag at 1.1x, centred low under the moon
  const crag = 12.4 - 1.8 * Math.max(0, 1 - Math.abs(u - 6.4) / 2.6) + 0.12 * S(u * 4.3);
  let solid = v > crag;
  const kb = crag => v > crag;
  const tower = (tx, w, top, roof) => (Math.abs(u - tx) < w && v > top) || (v > top - roof && v <= top && Math.abs(u - tx) < w * 1.25 * (v - (top - roof)) / roof);
  const base = 10.6;
  solid = solid || (u > 4.9 && u < 8.0 && v > base - 0.9) || tower(5.3, 0.36, base - 2.2, 1.0) || tower(6.4, 0.46, base - 3.4, 1.4) || tower(7.6, 0.32, base - 1.9, 0.8);
  if (u > 4.9 && u < 8.0 && v > base - 1.15 && v <= base - 0.9 && Math.floor((u - 4.9) * 4) % 2 === 0) solid = true;   // battlements
  const win = (Math.abs(u - 6.4) < 0.07 && Math.abs(v - (base - 2.4)) < 0.16) || (Math.abs(u - 5.3) < 0.06 && Math.abs(v - (base - 1.4)) < 0.12) || (Math.abs(u - 7.6) < 0.06 && Math.abs(v - (base - 1.2)) < 0.12);
  if (solid) c = win ? mixc(H('#8A6440'), H('#B08A5E'), 0.3 + 0.2 * S(f * T2 * 2)) : ink;
  u = u0; v = v0;
  if (!solid && v > 12.2) { const hill = 13.4 + 0.4 * S(u * 1.1); if (v > hill) c = ink; }
  const mist = fbm((u - ox * 2) * 0.5, v * 1.4, 124) * smooth(10.5, 12.8, v);
  c = mixc(c, H('#4A2424'), clamp((mist - 0.35) * 1.4) * 0.25);
  c = mixc(c, H('#3A2224'), Math.exp(-Math.pow((v - 13.3) / 0.45, 2)) * 0.25 * (0.7 + 0.3 * fbm(u * 0.6 + ox, 3, 125)));   // a thin fog band at the castle's foot
  return c;
}

// ---------------------------------------------------------------- Sakura: a blossom branch across a pale moon
const SAKURA = (() => {
  const r = rng(131), branch = [[-0.3, 3.2], [1.6, 3.9], [3.4, 4.3], [5.2, 5.4], [6.6, 5.9], [8.2, 6.0], [9.6, 6.9]];
  const twigs = [[[3.4, 4.3], [4.1, 3.1], [4.9, 2.2]], [[5.2, 5.4], [5.5, 6.9]], [[6.6, 5.9], [7.6, 4.6], [8.4, 4.0]], [[8.2, 6.0], [8.9, 6.4]], [[2.6, 4.1], [3.3, 4.9]]];
  const blooms = [[2.3, 3.5, 0.5], [4.1, 3.1, 0.62], [4.9, 2.2, 0.42], [5.5, 6.9, 0.55], [6.9, 5.2, 0.66], [8.4, 4.0, 0.48], [8.9, 6.4, 0.52], [3.3, 4.9, 0.4]].map(([x, y, s], i) => [x, y, s * [1.5, 1.2, 0.75, 1.0, 1.55, 0.8, 1.1, 0.7][i], r() * T2]);
  return { branch, twigs, blooms };
})();
function sakuraArt(u, v, f) {
  let c = mixc(H('#0C0A10'), H('#22151C'), clamp(v / 15));
  const mc = moon([H('#0F0B0C'), H('#4A2830'), H('#A1707C'), H('#EEDDE0')], u, v, 5.4, 7.0, 3.2, 0.7);
  c = mixc(c, H('#3E2A33'), Math.exp(-Math.max(0, Math.hypot(u - 5.4, v - 7.0) - 3.2) * 1.2) * 0.45);
  v -= 2.4;   // the branch and its flowers sit across the moon
  if (mc) c = mixc(mixc(mc, H('#BCAEB2'), 0.45), H('#2A2026'), 0.12);
  const [ox, oy] = loopOff(f, 0.4), cl = fbm((u + ox) * 0.4, v * 1.6 + oy * 0.3, 132);   // a wisp across the moon
  if (v > 6.4 - 2.4 && v < 8.8 - 2.4) c = mixc(c, H('#2A1C24'), clamp((cl - 0.56) * 4) * 0.55);
  const { branch, twigs, blooms } = SAKURA, ink = H('#0E0A0C');
  const dB = distLine(u, v, branch), w = 0.24 - clamp(u / 10) * 0.12;
  const dT = Math.min(...twigs.map(t => distLine(u, v, t)));
  if (dB < w || dT < 0.075) c = mixc(ink, H('#4A3438'), clamp(0.45 - (dB < w ? dB / w : 0.6) * 0.45));
  for (const [bx, by, s, rotA] of blooms) {   // five-petal flowers, swaying a touch
    const x = bx + 0.05 * S(f * T2 + by), y = by + 0.03 * C(f * T2 + bx), dd = Math.hypot(u - x, v - y);
    if (dd > s) continue;
    const an = Math.atan2(v - y, u - x) + rotA, pet = s * (0.62 + 0.38 * Math.pow(Math.abs(C(an * 2.5)), 0.6)) - (Math.abs(S(an * 2.5)) < 0.12 && dd > s * 0.8 ? 0.06 : 0);
    if (dd < pet) {
      c = mixc(H('#A88088'), H('#F1E4E4'), clamp(1.1 - dd / pet * 0.75 - (v - y) * 0.4));
      if (dd < pet && dd > pet - 0.03) c = mixc(c, H('#8E5A66'), 0.5);
      if (dd < s * 0.2) c = mixc(H('#5E3038'), H('#9A6A70'), 0.4);
      for (let k = 0; k < 5; k++) { const sa = k * T2 / 5 - rotA + 0.6, sx = x + C(sa) * s * 0.3, sy = y + S(sa) * s * 0.3; if (Math.hypot(u - sx, v - sy) < 0.045) c = H('#E7C9A0'); }
    }
  }
  for (let i = 0; i < 12; i++) {   // petals drifting down, each fading in and out
    const life = (f + hash(i, 1, 133)) % 1, px = hash(i, 2, 133) * 9 + life * 2.4, py = 4 + hash(i, 3, 133) * 7 + life * 7.5;
    const [x, y] = rot(u, v, px, py, -(life * T2 * (i % 2 ? 1 : -1) + i)), e = Math.pow((x - px) / 0.17, 2) + Math.pow((y - py) / 0.09, 2);
    if (e < 1) c = mixc(c, mixc(H('#C8A2A8'), H('#F1E4E4'), 1 - e), S(Math.PI * life) * 0.95);
  }
  return c;
}

// ---------------------------------------------------------------- Dragon Eye: a brass slit-pupil eye set in dark scales
function dragonArt(u, v, f) {
  const sy = v * 1.55, sx = u * 1.55, row = Math.floor(sy);
  let c = H('#0E0B0B');
  for (const r of [row + 1, row]) {   // overlapping scales, lower rows over upper ones
    const off = (r % 2) * 0.5, col = Math.round(sx - off), cxs = col + off, d = Math.hypot(sx - cxs, sy - r + 0.05);
    if (d < 0.64) {
      const sh = hash(col, r, 141);
      c = mixc(H('#2C1E1C'), H('#120D0D'), clamp(d * 1.3 + (sy - r + 0.6) * 0.3));
      c = mixc(c, H('#5A463C'), clamp(1 - Math.abs(d - 0.48) * 8) * (0.45 + 0.3 * sh) * clamp(0.7 - (sy - r)));   // lit scale edge
      if (d > 0.58) c = H('#0A0707');
      break;
    }
  }
  c = mixc(c, H('#060505'), clamp((Math.hypot((u - 5) / 5, (v - 7.6) / 8) - 0.3) * 1.5) * 0.85);
  [u, v] = rot(u, v, 5, 7.6, 0.14);   // the eye tilts, outer corner up
  const cx = 5, cy = 7.6, W = 4.25, Hh = 2.15;
  const lid = (x) => Hh * Math.pow(Math.max(0, 1 - Math.pow((x - cx) / W, 2)), 0.85);   // almond: top and bottom lid curves
  const x = u - cx, topY = cy - lid(u) * 1.0 - 0.15 * (1 - Math.abs(x) / W) * (x < 0 ? 1 : 0.3), botY = cy + lid(u) * 0.82;
  const inEye = Math.abs(x) < W && v > topY && v < botY;
  if (Math.abs(x) < W + 0.3 && v > topY - 0.32 && v < botY + 0.22 && !inEye) {   // heavy lids with a rim
    const near = Math.min(Math.abs(v - topY), Math.abs(v - botY));
    if (near < 0.32 || Math.abs(x) > W - 0.2) c = mixc(H('#1C1414'), H('#4E3A30'), clamp(0.7 - near * 2.5) * (v < cy ? 1 : 0.6));
  }
  if (Math.abs(x) < 2.6 && v < topY - 0.3 && v > topY - 1.1 && Math.abs(v - (topY - 0.6 - 0.15 * S(x * 2))) < 0.09) c = mixc(c, H('#4E3A30'), 0.6);   // brow ridge
  for (const [k, dy] of [[1.0, -0.55], [0.82, 0.45]]) if (Math.abs(x) < W * 0.85 && Math.abs(v - (cy + (k === 1.0 ? -lid(u) : lid(u) * 0.82) * 1.0 + dy)) < 0.05) c = H('#0A0707');   // creases above and below
  if (inEye) {
    const ir = 1.95, d = Math.hypot(u - cx, v - cy), a = Math.atan2(v - cy, u - cx);
    c = mixc(H('#2A1E14'), H('#5A4630'), clamp(0.6 - (v - cy) * 0.2));   // the eye's dark sclera
    if (d < ir) {
      const fib = 0.5 + 0.5 * S(a * 34 + fbm(d * 3, a * 4, 142) * 6), [ox, oy] = loopOff(f, 0.25);
      let k = mixc(H('#A8844A'), H('#5A3C18'), clamp(d / ir * 0.9 + (v - cy) * 0.12));
      k = mixc(k, H('#D8C090'), fib * clamp(1 - d / ir) * 0.22 + clamp(fbm(u * 2 + ox, v * 2 + oy, 143) - 0.55) * 0.35);
      k = mixc(k, H('#3A2410'), clamp((d - ir * 0.82) / (ir * 0.18)));   // dark limbal ring
      c = k;
      const pw = (0.24 + 0.08 * S(f * T2)) * Math.pow(Math.max(0, 1 - Math.pow((v - cy) / (ir * 1.02), 2)), 0.6);   // the slit, breathing
      if (Math.abs(u - cx) < pw) c = H('#080606');
      if (Math.abs(u - cx) < pw + 0.05 && Math.abs(u - cx) >= pw) c = mixc(c, H('#2A1A0E'), 0.6);
    }
    if (ell(u, v, cx - 0.8, cy - 0.85, 0.34, 0.19, -0.4) < 1) c = mixc(c, H('#F4EEE2'), 0.9);   // catchlight
    c = mixc(c, H('#0A0707'), clamp((v - (topY + 0.45)) / -0.45) * 0.6);   // the lid's shadow on the eye
  }
  return c;
}

const LEGACY = {
  orbit: { art: orbitArt, inner: '#0B0C0E' }, frost: { art: frostArt, inner: '#0E141B' }, ember: { art: emberArt, inner: '#0F0B09' },
  void: { art: voidArt, inner: '#08080A' }, founder: { art: founderArt, inner: '#0E0D0A' }, glacier: { art: glacierArt, inner: '#0B1117' },
  aurora: { art: auroraArt, inner: '#06090B' }, lightning: { art: lightningArt, inner: '#0A0D12' }, trapper: { art: trapperArt, inner: '#0B0C09' },
  inferno: { art: infernoArt, inner: '#0F0B09' }, nebula: { art: nebulaArt, inner: '#0A0A10' }, cyber: { art: cyberArt, inner: '#0A0D12' },
  bloodmoon: { art: bloodmoonArt, inner: '#0E0B0C' }, sakura: { art: sakuraArt, inner: '#0F0B0C' }, dragon: { art: dragonArt, inner: '#0E0B0B' },
};

if (require.main === module) {
  const out = path.join(__dirname, '..', 'assets', 'capes'), N = 12, STILL = 16, STEP = 12;   // as make-cape-pack.js renders hd motifs
  const ONLY = process.env.ONLY ? new Set(process.env.ONLY.split(',')) : null;
  for (const [id, m] of Object.entries(LEGACY)) {
    if (ONLY && !ONLY.has(id)) continue;
    const cape = { inner: m.inner, trim: ['#202026', '#0A0A0D'], shadow: m.inner, art: m.art };   // the pack's clean dark border, no glow
    for (const old of fs.readdirSync(out)) if (old.startsWith(id + '_') || old === id + '.png') fs.unlinkSync(path.join(out, old));   // drops stale glow layers too
    fs.writeFileSync(path.join(out, id + '.png'), draw(cape, STILL, 0, false, renderFace(cape, STILL, 0)));
    for (let i = 0; i < N; i++) fs.writeFileSync(path.join(out, `${id}_${i}.png`), draw(cape, STEP, i / N, false, renderFace(cape, STEP, i / N)));
    console.log('drew', id);
  }
}
module.exports = { LEGACY };
