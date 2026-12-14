'use strict';
// Orbit's cape pack: ~125 themed capes (trapper, PvP, builder, grinder, miner and style capes), each motif in
// five bright colourways, drawn with the HD renderer (cloth weave, sheen, bloom, premium grade) at 8x (512x256)
// so the game stays light. Writes assets/capes/pack-<motif>-<palette>.png and assets/capes/pack.txt (the ids, in
// order: the game appends them to its cape list, so only ever add to the end).
// Run: node scripts/make-cape-pack.js
const fs = require('fs');
const path = require('path');
const { CAPES: HD, renderFace, draw, hex, mixc, lerp, clamp, smooth, fbm, hash, rng, distLine } = require('./make-hd-capes');

// Bright colourways: dark base, mid, bright accent, near-white highlight. Blacks are deep, whites are white.
// Sleek colourways: muted, premium tones (no neon). dark base, mid, accent, light highlight.
const PALETTES = {
  crimson: ['#0E0B0C', '#4E1A1F', '#9C3B43', '#E6D7D4'],   // oxblood
  ocean:   ['#0A0D12', '#1C3044', '#557591', '#D7E0E8'],   // steel navy
  emerald: ['#0A0D0B', '#1B3528', '#567F66', '#DAE4DC'],   // forest
  royal:   ['#0D0B10', '#33263F', '#776491', '#E0DAE6'],   // plum
  gold:    ['#0E0D0A', '#4F4020', '#A88B52', '#ECE4CF'],   // brushed brass
  ice:     ['#0B0D0F', '#36434E', '#93A7B8', '#F0F3F6'],   // frost
  sunset:  ['#0F0B09', '#4E2A1C', '#A8653F', '#EEDFD2'],   // terracotta
  toxic:   ['#0B0C09', '#353A1E', '#7F8A4E', '#E3E6D3'],   // olive
  rose:    ['#0F0B0C', '#4A2830', '#A1707C', '#EEDDE0'],   // dusty rose
  shadow:  ['#0A0A0B', '#28282C', '#86868C', '#ECECEE'],   // graphite
};
const P = name => PALETTES[name].map(hex);
const shape = (d, w) => clamp(1 - d / w);            // 1 inside a line of half-width w, fading out
const sdCircle = (u, v, cx, cy, r) => Math.hypot(u - cx, v - cy) - r;
const rot = (u, v, cx, cy, a) => { const c = Math.cos(a), s = Math.sin(a), x = u - cx, y = v - cy; return [cx + x * c - y * s, cy + x * s + y * c]; };
const T2 = Math.PI * 2;
const loopOff = (f, r = 0.6) => [Math.cos(f * T2) * r, Math.sin(f * T2) * r];   // circular offset: noise moves and loops seamlessly
const bg = (p, u, v, k = 1, f = 0) => {
  const rad = clamp(1 - Math.hypot((u - 5) / 6, (v - 7) / 9));
  let c = mixc(p[0], mixc(p[0], p[1], 0.55), rad * rad * (0.75 + 0.25 * fbm(u * 0.4, v * 0.4, 3) * k));
  const lat = Math.min(Math.abs(((u + v) * 0.9) % 2 - 1), Math.abs(((u - v) * 0.9) % 2 - 1));   // a faint diamond lattice
  c = mixc(c, p[1], shape(lat, 0.05) * 0.12 * rad);
  for (let i = 0; i < (CLEAN ? 0 : 9); i++) {   // sparkle dust drifting up
    const dx = 0.5 + hash(i, 7, 5) * 9, dy = ((15.5 - hash(i, 8, 5) * 15 - f * 16) % 16 + 16) % 16;
    c = mixc(c, p[3], shape(Math.hypot(u - dx, v - dy), 0.16) * 0.8);
  }
  return c;
};

// ---- shared bits for the money / gambling capes
const G = ['#3E3018', '#8C7240', '#C6A86A', '#EFE6CF'].map(hex);   // matte gold, whatever the palette
const sdRBox = (x, y, hw, hh, rr) => { const qx = Math.abs(x) - hw + rr, qy = Math.abs(y) - hh + rr; return Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - rr; };
const GLYPHS = { '7': ['11111', '00001', '00010', '00100', '01000', '01000', '01000'], 'A': ['01110', '10001', '10001', '11111', '10001', '10001', '10001'] };
const glyph = (ch, u, v, cx, cy, sz) => { const g = GLYPHS[ch], col = Math.floor((u - cx) / sz + 2.5), row = Math.floor((v - cy) / sz + 3.5); return row >= 0 && row < 7 && col >= 0 && col < 5 && g[row][col] === '1'; };
// a smooth "$": two open arcs and a bar, as a distance (negative inside the stroke)
const sdDollar = (u, v, cx, cy, sz) => {
  const x = (u - cx) / sz, y = (v - cy) / sz, w = 0.17;
  const arc = (ox, oy, cut) => cut(Math.atan2(y - oy, x - ox)) ? 9 : Math.abs(Math.hypot(x - ox, y - oy) - 0.5) - w;
  const top = arc(0, -0.5, a => a > -0.7 && a < 1.5708), bot = arc(0, 0.5, a => a > 2.44 || a < -1.5708);
  const bar = Math.max(Math.abs(x) - 0.07, Math.abs(y) - 1.3);
  return Math.min(top, bot, bar) * sz;
};
// a spade: an upside-down heart curve and a flared stem
const inSpade = (u, v, cx, cy, sz) => { const x = (u - cx) / sz * 1.15, y = (v - cy) / sz * 1.15, q = x * x + y * y - 1;
  return q * q * q - x * x * y * y * y <= 0 || (y > 0.55 && y < 1.55 && Math.abs(x) < (y - 0.55) * 0.55 + 0.1); };
// a gold coin seen spinning: rim, face shading, embossed $
const coin = (c, u, v, cx, cy, rr, sq) => {
  sq = Math.max(0.14, sq);
  const x = (u - cx) / sq, d = Math.hypot(x, v - cy) - rr;
  if (d > 0) return mixc(c, G[0], shape(d, 0.12) * 0.5);
  let k = mixc(G[1], G[2], clamp(0.55 - (v - cy) / rr * 0.45 - x / rr * 0.15));
  if (d > -rr * 0.2) k = mixc(G[0], G[2], clamp(0.35 - (v - cy) / rr * 0.4));     // the rim
  else if (sq > 0.45 && sdDollar(cx + x, v, cx, cy, rr * 0.55) < 0) k = mixc(G[0], G[1], 0.45);
  if (Math.hypot(x + rr * 0.35, v - cy + rr * 0.4) < rr * 0.22) k = mixc(k, G[3], 0.7);   // a glint
  return mixc(k, G[0], (1 - sq) * 0.35);
};

// the crack network for Ruin: rays walking out from the heart, some branching (fixed seed, so every frame matches)
const RUIN_SEGS = (() => {
  const R = rng(4242), segs = [];
  const walk = (x, y, a, n, s0, dp, a0 = a) => {
    for (let k = 0; k < n; k++) {
      const len = 0.45 + R() * 0.5; a += (R() - 0.5) * 1.3 + (a0 - a) * 0.35;   // jagged, but keeps heading outwards
      const nx = x + Math.cos(a) * len, ny = y + Math.sin(a) * len;
      segs.push([x, y, nx, ny, s0, dp]); s0 += len; x = nx; y = ny;
      if (!dp && R() < 0.3) walk(x, y, a + (R() < 0.5 ? 0.8 : -0.8), 3 + Math.floor(R() * 4), s0, 1);
      if (x < -0.5 || x > 10.5 || y < -0.5 || y > 16.5) break;
    }
  };
  for (let i = 0; i < 7; i++) { const a = i * T2 / 7 + 0.3 + (R() - 0.5) * 0.5; walk(5 + Math.cos(a) * 1.1, 7.9 + Math.sin(a) * 1.1, a, 18, 1.1, 0); }
  return segs;
})();

const isWarm = p => !(p[2][2] > p[2][0] && p[2][2] >= p[2][1]);   // accent not blue/purple/grey
const isGold = p => p[2][0] > 200 && p[2][1] > 150 && p[2][2] < 120;
const isGreen = p => p[2][1] > p[2][0] && p[2][1] > p[2][2];
// A shaded moon: lit from the upper left, darker maria, a few craters with bright rims; pale, tinted by the palette.
const moon = (p, u, v, cx, cy, R, cream = isWarm(p) ? 0.85 : 0.45) => {
  const x = (u - cx) / R, y = (v - cy) / R, d2 = x * x + y * y;
  if (d2 >= 1) return null;
  const z = Math.sqrt(1 - d2), lit = clamp(0.18 + 0.82 * (-x * 0.5 - y * 0.45 + z * 0.65));
  const pale = mixc(p[3], [246, 240, 228], cream), dark = mixc(mixc(p[1], p[0], 0.45), [70, 70, 84], isWarm(p) ? 0.5 : 0);
  let c = mixc(dark, pale, lit * 0.92);
  c = mixc(c, mixc(dark, pale, lit * 0.6), clamp((fbm(u * 0.8 + 3, v * 0.8, 77) - 0.48) * 3) * 0.6);   // maria
  for (const [ox, oy, cr] of [[-0.32, -0.28, 0.2], [0.36, 0.08, 0.15], [-0.05, 0.46, 0.12], [0.22, -0.52, 0.09], [-0.55, 0.2, 0.08]]) {
    const dc = Math.hypot(x - ox, y - oy) / cr;
    if (dc < 1) c = mixc(c, dark, dc < 0.8 ? 0.45 : 0.2);
    if (dc > 0.8 && dc < 1.08 && (x - ox) + (y - oy) > 0) c = mixc(c, [255, 252, 244], 0.55);   // hard lit rim on the far side
  }
  const rim = Math.sqrt(d2) > 0.92 && (x + y) < -0.2;
  return rim ? mixc(c, [255, 252, 244], 0.6) : mixc(c, dark, clamp((Math.sqrt(d2) - 0.9) * 8) * 0.4);   // bright lit limb, shaded far limb
};

// The Blades: Orbit's hand-made Serpent Blade (make-hd-capes.js) in each colourway. The same glossy black snake
// sliding round a steel sword (12-frame loop, tongue flicking), on a dark backdrop with a glow in the palette colour,
// gems and eyes in the accent colour. Rendered at 2x the other pack capes so the detail holds.
const mulc = (a, k) => [a[0] * k, a[1] * k, a[2] * k];
function serpentBlade(p, u, v, f) {
  const S = HD.serpent;
  let c = bg(p, u, v, 1, f);
  c = mixc(c, p[1], Math.exp(-Math.pow((u - 5) / 1.4, 2)) * smooth(15.5, 11, v) * smooth(1.5, 4, v) * (0.35 + 0.1 * Math.sin(f * T2)));   // glow behind the blade
  const bwAt = vv => (0.82 - (vv - 3.4) * 0.012) * (1 - smooth(12.2, 14.9, vv));   // a broad blade, tapering to a long point
  if (Math.abs(u - 0.3 - 5) < bwAt(v - 0.25) + 0.02 && v - 0.25 > 3.4 && v - 0.25 < 14.9) c = mulc(c, 0.55);   // drop shadow
  const steel = lit => mixc(hex('#2C3037'), hex('#F2F5FA'), clamp(lit));
  const mono = Math.abs(p[2][0] - p[2][2]) < 24 && Math.abs(p[2][0] - p[2][1]) < 24;   // the black & white colourway: silver fittings
  const gold = lit => mono ? mixc(hex('#3A3D44'), hex('#FFFFFF'), clamp(lit)) : mixc(G[0], mixc(G[2], G[3], 0.4), clamp(lit));
  const bw = bwAt(v);
  let drew = null;
  if (v > 3.4 && v < 14.9 && Math.abs(u - 5) < bw) {
    const x = (u - 5) / Math.max(0.01, bw);
    drew = steel(0.8 - x * 0.5 - Math.abs(x) * 0.1);                           // two lit/shaded faces
    if (Math.abs(x) > 0.62 && Math.abs(x) <= 0.9) drew = steel(x < 0 ? 0.98 : 0.38);   // the bevelled cutting edges
    if (Math.abs(x) > 0.9) drew = mixc(hex('#1E2025'), p[2], 0.3);              // a dark rim catching the glow
    if (Math.abs(x) < 0.2 && v > 4 && v < 12.4) {                               // the fuller: a dark channel with glowing runes
      drew = mixc(hex('#15171B'), p[1], 0.25);
      const rv = (v - 4) * 2.1, cell = Math.floor(rv), fy = rv - cell, fx = x / 0.27, h = hash(cell, 3, 41);
      const rune = (h < 0.33 ? Math.abs(fx) < 0.22 : h < 0.66 ? Math.abs(fx - (fy - 0.5)) < 0.22 : Math.abs(fy - 0.5) < 0.12 || Math.abs(fx) < 0.18) && fy > 0.15 && fy < 0.85;
      const pulse = 0.35 + 0.65 * Math.exp(-Math.pow(((v - 4) / 8.4) - f, 2) * 12);   // energy running down the runes
      if (rune) drew = mixc(mixc(p[2], p[3], 0.45 + 0.45 * pulse), [255, 255, 255], 0.2 * pulse);
      else drew = mixc(drew, p[2], 0.25 * pulse);
    }
    const shine = Math.exp(-Math.pow(((v - 3.4) / 11.5) - f, 2) * 60);          // a glint running down the blade each loop
    if (x < -0.25 && x > -0.9) drew = mixc(drew, [255, 255, 255], shine * 0.75);
  }
  // the winged crossguard: gold, sweeping up at the tips, with a gem in its boss
  const gx = (u - 5) / 3.2, gyc = 3.15 - 0.55 * gx * gx * gx * gx - 0.15 * gx * gx, gth = 0.34 * (1 - 0.55 * Math.abs(gx));
  if (Math.abs(gx) < 1 && Math.abs(v - gyc) < gth) drew = gold(0.85 - (v - gyc + gth) / (2 * gth) * 0.75 + 0.1 * Math.cos(gx * 9));
  if (Math.abs(gx) < 1 && Math.abs(Math.abs(v - gyc) - gth) < 0.05) drew = mono ? hex('#16171B') : mixc(G[0], [20, 14, 4], 0.5);   // its engraved outline
  if (Math.hypot(u - 5, v - 3.15) < 0.62) drew = gold(0.9 - Math.hypot(u - 4.8, v - 2.95) * 0.9);         // the boss
  if (Math.hypot(u - 5, v - 3.15) < 0.4) { const g = Math.hypot(u - 4.88, v - 3.03); drew = mixc(mixc(p[1], p[0], 0.2), p[3], clamp(1 - g * 2.6)); if (g < 0.09) drew = [255, 255, 255]; }   // the gem
  // grip: dark leather wrap with gold rings, a gold claw pommel holding a gem
  if (v > 0.95 && v < 2.75 && Math.abs(u - 5) < 0.3) {
    drew = ((v * 6 + (u - 5) * 3) % 1 < 0.5) ? (mono ? hex('#101012') : hex('#2A1C14')) : (mono ? hex('#3A3A40') : hex('#5A3A26'));
    if ([1.25, 1.85, 2.45].some(ry => Math.abs(v - ry) < 0.08)) drew = gold(0.9 - Math.abs(u - 4.9) * 1.5);
  }
  if (v > 0.25 && v < 1.0 && Math.abs(u - 5) < 0.62 - (1 - v) * 0.4 && Math.abs(u - 5) > 0.2) drew = gold(0.8 - (v - 0.25));   // claws
  if (Math.hypot(u - 5, v - 0.62) < 0.34) { const g = Math.hypot(u - 4.9, v - 0.52); drew = mixc(mixc(p[1], p[0], 0.2), p[3], clamp(1 - g * 3)); if (g < 0.07) drew = [255, 255, 255]; }
  const sn = S.snake(v, f);
  let snakeC = null, front = false;
  if (sn) {
    const d = Math.abs(u - sn.x) / Math.sqrt(1 + sn.slope * sn.slope);
    if (d < sn.th) {
      const across = d / sn.th, shade = 0.55 + 0.45 * sn.z;
      snakeC = mixc(hex('#0C0C10'), hex('#4A4C58'), clamp(shade * (1 - across * 0.7)));   // glossy black
      snakeC = mulc(snakeC, Math.sin(v * 22 + Math.sign(u - sn.x) * across * 6) > 0.55 ? 0.82 : 1);
      if (across < 0.22 && sn.z > 0) snakeC = mixc(snakeC, mixc(hex('#E8ECF8'), p[3], 0.4), 0.45);   // highlight down the scales
      if (across > 0.7 && across <= 0.88) snakeC = mixc(snakeC, p[2], 0.55);   // rim light in the palette colour
      if (across > 0.88) snakeC = hex('#050507');
      front = sn.z > 0;
    }
  }
  const hx = (u - 6.0) / 0.62, hy = (v - 4.05) / 0.36;
  if (hx * hx + hy * hy < 1 || (u > 5.1 && u < 6 && Math.abs(v - 4.25) < 0.22)) { snakeC = mixc(hex('#101014'), hex('#5A5C68'), clamp(0.6 - hy * 0.3)); front = true; }
  if (Math.hypot(u - 6.05, v - 3.95) < 0.12) snakeC = mixc(p[2], p[3], 0.3);   // eye in the accent colour
  const flick = [0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 1, 0][Math.floor(f * 12) % 12];
  if (flick && u > 6.55 && u < 7.35 && Math.abs(v - 4.12 - (u > 7.0 ? (u - 7.0) * (Math.floor(u * 9) % 2 ? 0.5 : -0.5) : 0)) < 0.045) { snakeC = hex('#E0303A'); front = true; }
  if (snakeC && !front) c = snakeC;
  if (drew) c = drew;
  if (snakeC && front) c = snakeC;
  return c;
}

// Centurion (100 h of playtime): a black-and-gold pocket-watch face, roman ticks, hands sweeping round, gears turning
// behind a glass shine. CEO (Orbit staff only): black silk with gold pinstripes, a crown and "CEO" in gold.
const ROMAN = { 'I': ['1', '1', '1', '1', '1'], 'V': ['101', '101', '101', '101', '010'], 'X': ['101', '101', '010', '101', '101'] };
function centurion(p, u, v, f) {
  let c = mixc(hex('#07070A'), hex('#1A1612'), clamp(1 - Math.hypot(u - 5, v - 7.6) / 7));
  const d = Math.hypot(u - 5, v - 7.6), a = Math.atan2(v - 7.6, u - 5);
  for (const [gx, gy, R, sp] of [[2.2, 13.6, 1.6, 1], [7.9, 13.9, 1.3, -1.3], [7.6, 2.0, 1.1, 1.6]]) {   // gears behind
    const gd = Math.hypot(u - gx, v - gy), ga = Math.atan2(v - gy, u - gx);
    if (gd < R + (Math.sin(ga * 10 + sp * f * T2) > 0.3 ? 0.28 : 0) && gd > R * 0.45) c = mixc(G[0], G[1], 0.25 + 0.3 * Math.sin(ga * 2));
  }
  if (d < 3.95 && d > 3.55) c = mixc(G[0], G[3], clamp(0.8 - (v - 4) / 8));           // gold bezel
  if (d < 3.65 && d > 3.58) c = hex('#2A2016');
  if (d < 3.55) {                                                                       // the dial
    c = mixc(hex('#F4EEDC'), hex('#CFC4A6'), clamp(d / 3.6 + (v - 7.6) * 0.04));
    for (let h = 0; h < 12; h++) {                                                     // hour ticks
      const ta = h * T2 / 12 - Math.PI / 2, tx = 5 + Math.cos(ta) * 3.05, ty = 7.6 + Math.sin(ta) * 3.05;
      if (Math.hypot(u - tx, v - ty) < (h % 3 === 0 ? 0.26 : 0.14)) c = hex('#1A1612');
    }
    if (Math.abs(d - 2.55) < 0.03) c = mixc(c, hex('#8A7A5A'), 0.6);                  // minute ring
    const hand = (ang, len, w) => { const hx = Math.cos(ang), hy = Math.sin(ang), t = clamp(((u - 5) * hx + (v - 7.6) * hy) / len); return Math.hypot(u - 5 - hx * len * t, v - 7.6 - hy * len * t) < w * (1 - t * 0.5); };
    const mA = f * T2 - Math.PI / 2, hA = f * T2 / 12 - Math.PI / 2 + 1.1, sA = f * T2 * 4 - Math.PI / 2;
    if (hand(hA, 1.7, 0.2)) c = hex('#14110C');
    if (hand(mA, 2.6, 0.14)) c = hex('#14110C');
    if (hand(sA, 2.9, 0.05)) c = hex('#C81E28');
    if (d < 0.26) c = mixc(G[1], G[3], 0.5);
    if (Math.abs(v - 9.9) < 0.42 && Math.abs(u - 5) < 0.9) {                           // "C" (100 in roman) under the hands
      const cx = (u - 5) / 0.42, cy = (v - 9.9) / 0.42;
      if (Math.abs(Math.hypot(cx, cy) - 0.75) < 0.22 && cx < 0.35) c = mixc(G[0], G[1], 0.4);
    }
    const shine = Math.exp(-Math.pow((u - v * 0.6) - (f * 12 - 6), 2) * 0.4) * clamp(1 - d / 3.6);   // glass glint
    c = mixc(c, [255, 255, 255], shine * 0.35);
  }
  if (Math.abs(u - 5) < 0.5 && v > 2.7 && v < 3.75) c = mixc(G[0], G[3], 0.7 - (v - 2.7) * 0.4);   // crown stem
  if (Math.hypot(u - 5, v - 2.55) < 0.5 && Math.abs(Math.hypot(u - 5, v - 2.55) - 0.36) < 0.12) c = mixc(G[1], G[3], 0.4);   // bow ring
  return c;
}
function ceo(p, u, v, f) {
  let c = mixc(hex('#060608'), hex('#16161C'), clamp(0.6 - Math.abs(u - 5) / 9 + Math.sin(u * 2.2 + v * 0.3) * 0.08));   // silk folds
  if (Math.abs(((u + 0.25) % 1.25) - 0.62) < 0.035) c = mixc(c, G[1], 0.35);                                           // gold pinstripes
  const cy = 4.6, cx = Math.abs(u - 5);                                                                                  // the crown
  const crown = (v > cy - 0.2 && v < cy + 1.1 && cx < 2.5) && (v > cy + 0.5 || [0, 1.25, 2.3].some(px => Math.abs(cx - px) < 0.42 - (cy + 0.5 - v) * 0.5));
  if (crown) c = mixc(G[0], G[3], clamp(0.95 - (v - cy + 0.4) * 0.45 + 0.1 * Math.sin(u * 6)));
  if (Math.abs(v - (cy + 0.82)) < 0.08 && cx < 2.5) c = G[0];
  for (const [px, col] of [[0, '#E0102A'], [1.25, '#2A8BFF'], [2.3, '#3CFF8A']]) for (const sg of [-1, 1]) if (Math.hypot(u - 5 - sg * px, v - (cy + 0.55)) < 0.2) c = mixc(hex(col), [255, 255, 255], 0.25);
  const L = { C: ['111', '100', '100', '100', '111'], E: ['111', '100', '110', '100', '111'], O: ['111', '101', '101', '101', '111'] };
  'CEO'.split('').forEach((ch, i) => {                                                                                   // "CEO" in gold
    const ox = 2.35 + i * 2.05, oy = 7.4, col = Math.floor((u - ox) / 0.55), row = Math.floor((v - oy) / 0.55);
    if (row >= 0 && row < 5 && col >= 0 && col < 3 && L[ch][row][col] === '1') c = mixc(G[1], G[3], clamp(0.75 - row * 0.12 + Math.exp(-Math.pow((u + v * 0.4) - (f * 16 - 3), 2) * 0.5) * 0.4));
  });
  if (Math.abs(v - 11.4) < 0.05 && cx < 2.8) c = mixc(G[0], G[2], 0.6);                                              // gold rule
  for (let i = 0; i < 8; i++) {                                                                                          // sparkles
    const sx = 1 + hash(i, 2, 77) * 8, sy = 1 + hash(i, 3, 77) * 14, tw = Math.max(0, Math.sin((f + hash(i, 4, 77)) * T2));
    if (Math.abs(u - sx) + Math.abs(v - sy) * 1.4 < 0.28 * tw) c = mixc(c, [255, 246, 200], tw);
  }
  return c;
}

// ---------------- new HD capes (2x detail, 12 frames), built to the 9+ bar
// Orbit Planet: a glossy banded planet lit from the upper left, a tilted ring passing behind and in front of it,
// two moons orbiting, a soft nebula and twinkling stars.
function orbitPlanet(p, u, v, f) {
  let c = mixc(mixc(p[0], [0, 0, 0], 0.55), mixc(p[0], p[1], 0.35), clamp(1 - Math.hypot(u - 5, v - 7) / 9));
  c = mixc(c, p[1], clamp((fbm(u * 0.35 + 9, v * 0.3 - f * 0.4, 51) - 0.52) * 2) * 0.35);   // nebula
  for (let i = 0; i < 26; i++) {   // stars
    const sx = 0.4 + hash(i, 1, 51) * 9.2, sy = 0.4 + hash(i, 2, 51) * 15.2, tw = 0.5 + 0.5 * Math.sin((f + hash(i, 3, 51)) * T2);
    if (Math.abs(u - sx) + Math.abs(v - sy) < 0.07 + 0.11 * tw) c = mixc(c, [255, 255, 255], 0.5 + 0.5 * tw);
  }
  const cx = 5, cy = 8.0, R = 3.3, tilt = -0.32;
  c = mixc(c, mixc(p[1], p[2], 0.4), clamp((fbm(u * 0.5 + f * 0.8, v * 0.9, 53) - 0.45) * 2) * Math.exp(-Math.pow((v - 12.6) / 1.6, 2)) * 0.55);   // a nebula band below
  const ring = (uu, vv) => { const [x, y] = rot(uu, vv, cx, cy, tilt); return Math.hypot((x - cx) / 4.9, (y - cy) / 1.25); };
  const rr = ring(u, v), inRing = rr > 0.72 && rr < 1.0 && Math.abs(rr - 0.86) > 0.025;
  const ringCol = () => mixc(mixc(p[2], p[3], 0.4), [255, 255, 255], 0.25 * Math.sin(rr * 40) + 0.15);
  const [, ry] = rot(u, v, cx, cy, tilt);
  if (inRing && ry < cy) c = mixc(c, ringCol(), 0.85);   // the back half of the ring
  const d = Math.hypot(u - cx, v - cy);
  if (d < R) {   // the planet
    const x = (u - cx) / R, y = (v - cy) / R, z = Math.sqrt(Math.max(0, 1 - x * x - y * y));
    const lit = clamp(0.15 + 0.85 * (-x * 0.55 - y * 0.5 + z * 0.6));
    const band = Math.sin((y * 6 + fbm(x * 2 + f * 0.6, y * 3, 52) * 1.6) * 3);   // cloud bands, slowly drifting
    let k = mixc(mixc(p[1], p[0], 0.4), mixc(p[2], p[3], 0.35), 0.5 + 0.35 * band);
    k = mixc(mixc(p[0], [0, 0, 0], 0.6), k, lit);
    k = mixc(k, [255, 255, 255], clamp(1 - Math.hypot(x + 0.42, y + 0.45) / 0.45) * 0.45 * clamp(z * 2));   // a soft highlight, not a disc
    if (d > R - 0.12 && -x - y > 0) k = mixc(k, p[3], 0.6);   // lit rim
    c = k;
  }
  if (d >= R && d < R + 0.5) c = mixc(c, p[2], (1 - (d - R) / 0.5) * 0.4);   // atmosphere glow
  if (inRing && ry >= cy) c = mixc(c, ringCol(), 0.9);   // the front half
  if (inRing && ry >= cy && d < R + 0.05 && Math.abs(rr - 0.72) < 0.03) c = mixc(c, [0, 0, 0], 0.4);
  for (const [orb, size, sp, ph] of [[4.2, 0.55, 1, 0], [4.9, 0.38, -1, 0.5]]) {   // moons
    const a = (f * sp + ph) * T2, mx = cx + Math.cos(a) * orb, my = cy + Math.sin(a) * orb * 0.35 - 0.2, front = Math.sin(a) > 0;
    if (!front && d < R) continue;
    const md = Math.hypot(u - mx, v - my);
    if (md < size) { const ml = clamp(0.95 - Math.hypot(u - mx + size * 0.35, v - my + size * 0.35) / size); c = mixc(mixc(p[0], [0, 0, 0], 0.4), mixc(p[2], [240, 240, 250], 0.5), ml); }   // shaded, palette-tinted moons
  }
  return c;
}
// Phoenix: a fire bird rising, wings swept up in a V, a long flame tail, embers streaming up.
function phoenix(p, u, v, f) {
  let c = mixc(mixc(p[0], [0, 0, 0], 0.6), mixc(p[0], p[1], 0.4), clamp(v / 16));
  c = mixc(c, p[1], Math.exp(-Math.pow((u - 5) / 2.6, 2) - Math.pow((v - 7) / 4.5, 2)) * 0.45);   // the glow behind it
  const beat = Math.sin(f * T2) * 0.35;
  const fire = (heat) => heat > 0.75 ? mixc(p[3], [255, 255, 240], (heat - 0.75) * 3) : heat > 0.4 ? mixc(p[2], p[3], (heat - 0.4) / 0.35) : mixc(p[1], p[2], heat / 0.4);
  let heat = 0;
  for (const sg of [-1, 1]) {   // wings: feathered fans sweeping up and out
    for (let k = 0; k < 7; k++) {
      const a = -1.95 + sg * (0.35 + k * 0.17) * 1 + sg * beat * 0.4, len = 3.1 + k * 0.45 - Math.abs(k - 3) * 0.1;
      const ax = 5 + sg * 0.5, ay = 6.4, bx = ax + Math.cos(a + (sg < 0 ? Math.PI : 0) * 0) * 0, by = ay;
      const dirx = Math.cos(-Math.PI / 2 + sg * (0.55 + k * 0.17 + beat * 0.3)), diry = Math.sin(-Math.PI / 2 + sg * (0.55 + k * 0.17 + beat * 0.3));
      const t = clamp(((u - ax) * dirx + (v - ay) * diry) / len), px = ax + dirx * len * t, py = ay + diry * len * t;
      const w = (0.24 + 0.36 * Math.sin(Math.PI * Math.min(1, t * 1.15))) * (1 - t * 0.35), dd = Math.hypot(u - px, v - py);   // leaf-shaped feather
      if (dd < w) heat = Math.max(heat, Math.min(0.78, (1 - t) * 0.45 + 0.3 * (1 - dd / w) + 0.08 * Math.sin(f * T2 * 2 + k)));
      if (dd < w && Math.abs(dd - w * 0.55) < 0.05) heat = Math.max(0.1, heat - 0.25);   // the feather's vane line
    }
  }
  for (const sg of [-1, 1]) for (let k = 0; k < 6; k++) {   // the inner tier: shorter covert feathers over the base of the wing
    const dirx = Math.cos(-Math.PI / 2 + sg * (0.75 + k * 0.17 + beat * 0.3)), diry = Math.sin(-Math.PI / 2 + sg * (0.75 + k * 0.17 + beat * 0.3)), len = 1.6 + k * 0.18;
    const ax = 5 + sg * 0.5, ay = 6.6, t = clamp(((u - ax) * dirx + (v - ay) * diry) / len), dd = Math.hypot(u - ax - dirx * len * t, v - ay - diry * len * t), w = 0.3 * Math.sin(Math.PI * Math.min(1, t * 1.1)) + 0.12;
    if (dd < w) heat = Math.max(heat, 0.5 + 0.12 * (1 - dd / w) - t * 0.1);
    if (dd < w && dd > w * 0.82) heat = Math.min(heat, 0.32);   // a dark edge so the tier reads
  }
  if (Math.hypot((u - 5) / 0.85, (v - 7.3) / 1.45) < 1) heat = Math.max(heat, 0.6 - Math.abs(u - 5) * 0.25 + (7.3 - v) * 0.04);   // broad chest
  if (Math.hypot((u - 5.1) / 0.62, (v - 5.3) / 0.42) < 1 || Math.hypot(u - 4.95, v - 5.75) < 0.38) heat = Math.max(heat, 0.64 - Math.hypot(u - 4.9, v - 5.15) * 0.2);   // a slender raptor head on a neck
  for (let k = 0; k < 3; k++) { const ang = -2.0 - k * 0.35 + Math.sin(f * T2 + k) * 0.08, L = 0.9 - k * 0.15, bx = 4.85, by = 4.85, dx = Math.cos(ang), dy = Math.sin(ang), t = clamp(((u - bx) * dx + (v - by) * dy) / L); if (Math.hypot(u - bx - dx * L * t, v - by - dy * L * t) < 0.16 * (1 - t)) heat = Math.max(heat, 0.6 + 0.15 * (1 - t)); }   // flame crest: swept-back plumes
  { const bx = u - 5.62, hook = bx > 0.42 ? (bx - 0.42) * 0.9 : 0; if (bx > 0 && bx < 0.62 && v > 5.18 + bx * 0.05 && v < 5.42 - bx * 0.28 + hook) { heat = -1; c = mixc(p[3], [235, 228, 210], 0.5); } }   // a pale hooked beak
  for (let k = -2; k <= 2; k++) {   // the tail: three streams of flame curling down
    const t0 = (v - 8.4) / 6.4;
    if (t0 < 0 || t0 > 1) continue;
    const tx = 5 + k * 0.55 * t0 * 2 + Math.sin(t0 * 6 + f * T2 + k) * 0.35 * t0;
    const w = 0.42 * (1 - t0 * 0.85);
    if (Math.abs(u - tx) < w) heat = Math.max(heat, Math.min(0.72, (1 - t0) * 0.62 + 0.16 * (1 - Math.abs(u - tx) / w)));
  }
  if (heat > 0.08) c = mixc(c, fire(Math.min(0.82, heat)), clamp(heat * 1.4));
  if (Math.hypot(u - 5.2, v - 5.15) < 0.13) c = mixc(G[2], [255, 255, 255], 0.3);
  if (Math.hypot(u - 5.22, v - 5.15) < 0.06) c = [20, 10, 10];   // eye
  for (let i = 0; i < 16; i++) {   // embers
    const ex = 5 + (hash(i, 1, 61) - 0.5) * 8, ey = 16 - ((hash(i, 2, 61) + f) % 1) * 16, sz = 0.06 + hash(i, 3, 61) * 0.08;
    if (Math.hypot(u - ex, v - ey) < sz) c = mixc(c, p[3], 0.9);
  }
  return c;
}
// Oni: a red demon mask with curved horns, gold-ringed glowing eyes, fangs, on black silk with falling petals.
function oni(p, u, v, f) {
  let c = mixc(hex('#050507'), hex('#15151B'), clamp(0.5 + Math.sin(u * 1.8 + v * 0.4) * 0.25));   // silk folds
  if (Math.abs(((u * 0.7 + v * 0.35) % 1.4) - 0.7) < 0.02) c = mixc(c, p[1], 0.18);   // woven pattern
  const fx = (u - 5) / 2.5, fy = (v - 7.6) / 3.2, face = fx * fx + fy * fy * (fy > 0 ? 1.15 : 1);
  for (const sg of [-1, 1]) {   // horns curving up and out
    for (let t = 0; t <= 1; t += 0.04) {
      const hx = 5 + sg * (1.3 + t * 1.3 + t * t * 0.4), hy = 5.0 - t * 2.6 + t * t * 0.6, w = 0.42 * (1 - t * 0.85);
      if (Math.hypot(u - hx, v - hy) < w) c = mixc(hex('#E8DCC0'), hex('#8A7A5A'), clamp(t * 0.8 + (u - hx) * sg * 0.6 + 0.2));
    }
  }
  if (face < 1) {
    const lit = clamp(0.75 - fx * 0.35 - fy * 0.3 - face * 0.25);
    c = mixc(mixc(p[0], [0, 0, 0], 0.3), mixc(p[1], p[2], 0.35), lit);   // lacquered mask
    if (face > 0.88) c = mixc(G[0], G[2], 0.5);   // gold rim
    if (Math.abs(fx) < 0.08 && fy < -0.2) c = mixc(c, [0, 0, 0], 0.3);   // brow ridge
    for (const sg of [-1, 1]) {   // angry brows
      const bx = (u - 5) * sg;
      if (bx > 0.25 && bx < 1.75 && Math.abs(v - (6.6 - (bx - 0.25) * 0.42)) < 0.16) c = hex('#14080A');   // angry: inner ends low
      const ed = Math.hypot((u - 5 - sg * 0.95) / 0.55, (v - 6.95 - ((u - 5) * sg - 0.95) * 0.25) / 0.34);   // eyes, slanted
      if (ed < 1) { const glow = 0.7 + 0.3 * Math.sin(f * T2 * 2); c = mixc(G[1], [255, 250, 220], clamp(glow - ed * 0.5)); if (ed < 0.3) c = [20, 10, 10]; }
      else if (ed < 1.25) c = mixc(c, G[0], 0.8);
    }
    if (Math.abs(u - 5) < 1.5 && Math.abs(v - 9.3) < 0.28) c = hex('#14080A');   // mouth
    for (const sg of [-1, 1]) if (Math.abs(u - 5 - sg * 0.85) < 0.18 - (v - 9.1) * 0.12 && v > 9.1 && v < 9.95) c = hex('#F2EEE4');   // fangs
    for (const x of [4.4, 5, 5.6]) if (Math.abs(u - x) < 0.12 && v > 9.05 && v < 9.35) c = hex('#F2EEE4');   // teeth
  }
  for (let i = 0; i < 14; i++) {   // petals
    const px = ((hash(i, 1, 71) * 12 + f * 10 * (1 + (i % 2) * 0.4)) % 12) - 1, py = ((hash(i, 2, 71) * 17 + f * 17) % 17) - 0.5;
    const [x, y] = rot(u, v, px, py, f * T2 + i), e = Math.pow((x - px) / 0.24, 2) + Math.pow((y - py) / 0.13, 2);
    if (e < 1) c = mixc(hex('#FF9AC8'), [255, 230, 240], 1 - e);
  }
  return c;
}

// Pixel-art renderer (PIXEL=1): the art sampled once per pixel on a P x P grid per cape unit (40x64 on the face),
// every colour snapped to a small palette (the colourway + black, white, gold), no bloom / sheen / grade, and a plain
// 1-unit dark border. Crisp like hand-made store capes instead of glowy renders.
function pixelFace(cape, S, f, P = 4) {
  const W = 10 * S, H = 16 * S, base = new Float32Array(W * H * 3), glow = new Float32Array(W * H * 3), p = cape.p;
  const pal = [mixc(p[0], [0, 0, 0], 0.55), p[0], mixc(p[0], p[1], 0.5), p[1], mixc(p[1], p[2], 0.5), p[2], p[3], [250, 250, 252], [16, 16, 20], G[0], G[1], G[2]];
  const snap = c => { let best = pal[0], bd = 1e9; for (const q of pal) { const d = (c[0] - q[0]) ** 2 * 0.3 + (c[1] - q[1]) ** 2 * 0.59 + (c[2] - q[2]) ** 2 * 0.11; if (d < bd) { bd = d; best = q; } } return best; };
  const cells = new Map();
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    const cx = Math.floor(x * P / S), cy = Math.floor(y * P / S), key = cy * 1000 + cx;
    let c = cells.get(key);
    if (!c) {
      const u = (cx + 0.5) / P, v = (cy + 0.5) / P, e = Math.min(u, v, 10 - u, 16 - v);
      c = e < 1 / P ? mixc(p[0], [0, 0, 0], 0.7) : snap(cape.art(u, v, f));   // 1-pixel dark border
      cells.set(key, c);
    }
    const i = (y * W + x) * 3; base[i] = c[0]; base[i + 1] = c[1]; base[i + 2] = c[2];
  }
  return { W, H, base, glow };
}
const PIXEL = !!process.env.PIXEL, CLEAN = process.env.CLEAN !== '0';   // clean is the default now   // CLEAN=1: no bloom, no sparkle dust, a plain dark border

// Moon Wolf: a huge moon, a wolf howling on a rock, a pine ridge and drifting mist. Flat silhouettes, sleek palette.
function moonWolf(p, u, v, f) {
  let c = mixc(mixc(p[0], [0, 0, 0], 0.45), mixc(p[0], p[1], 0.5), clamp(v / 15));
  const md = Math.hypot(u - 5.4, v - 5.2);
  c = mixc(c, mixc(p[2], p[3], 0.5), Math.exp(-Math.max(0, md - 3.2) * 1.1) * 0.3);
  const mc = moon(p, u, v, 5.4, 5.2, 3.2); if (mc) c = mc;
  const ink = mixc(p[0], [0, 0, 0], 0.7);
  const ridge = 12.0 + 0.5 * Math.sin(u * 1.3) + 0.3 * Math.sin(u * 3.1);   // pines
  const tree = (tx, base, hgt) => Math.abs(u - tx) < (v - (base - hgt)) * 0.32 && v < base && v > base - hgt;
  if (v > ridge || tree(0.9, 12.3, 3.2) || tree(1.9, 12.5, 2.2) || tree(8.8, 12.4, 3.4) || tree(9.6, 12.6, 2.4)) c = mixc(ink, p[1], 0.15);
  if (v > 11.4 + 0.6 * Math.abs(u - 4.5) / 2.5 && Math.abs(u - 4.5) < 2.5) c = ink;   // the rock
  // the wolf, sitting, head thrown back to howl (made from simple shapes so it reads at cape size)
  const W = (cx, cy, rx, ry, a) => { const [x, y] = rot(u, v, cx, cy, -a); return Math.pow((x - cx) / rx, 2) + Math.pow((y - cy) / ry, 2) < 1; };
  let wolf = W(4.4, 10.3, 0.95, 1.3, 0.25) || W(4.9, 9.0, 0.45, 0.9, -0.5) || W(5.25, 8.1, 0.42, 0.3, -0.9) || W(5.7, 7.65, 0.42, 0.16, -1.05)   // body, neck, head, snout
    || W(3.6, 11.3, 0.8, 0.28, 0) || W(4.75, 11.35, 0.25, 0.55, 0.1) || W(3.15, 10.9, 0.22, 0.75, 0.9);   // haunch, front leg, tail
  if (Math.abs(u - 5.05) < 0.14 - (7.95 - v) * 0.2 && v < 7.95 && v > 7.45) wolf = true;   // ear
  if (wolf) c = ink;
  if (wolf && Math.hypot(u - 5.7 + 0.1, v - 7.62) < 0.05) c = mixc(p[2], p[3], 0.5);   // a glint of eye
  const mist = fbm((u - f * 5) * 0.4, v * 1.2, 81);   // drifting mist over the ridge
  if (v > 11 && v < 14.5) c = mixc(c, mixc(p[2], p[3], 0.4), clamp((mist - 0.55) * 3) * 0.35 * Math.sin(Math.PI * (v - 11) / 3.5));
  for (let i = 0; i < 18; i++) { const sx = hash(i, 1, 82) * 10, sy = hash(i, 2, 82) * 9, tw = 0.5 + 0.5 * Math.sin((f + hash(i, 3, 82)) * T2); if (Math.abs(u - sx) + Math.abs(v - sy) < 0.05 + 0.07 * tw && Math.hypot(u - 5.4, v - 5.2) > 3.4) c = mixc(c, p[3], 0.7 * tw); }
  return c;
}

// Reaper: a hooded figure in a tattered robe, a void under the hood with two cold eyes, a steel scythe across it,
// ground mist curling at the hem. Sleek: near-black robe, a single accent colour for the eyes and the blade's edge.
// Reaper: the Grim Reaper figurine from scripts/models/reaper_pet.py, rendered in Blender as 12 frames (scythe
// rocking, hem swaying; scripts/models/reaper_cape/f<i>.bin, 160x256 RGBA = 16 px per cape unit), standing in front of
// a big pale moon on a night sky in the colourway, with mist curling round the hem. Regenerate the frames with
//   ORBIT_CAPE=reaper_pet blender -b --factory-startup --python scripts/models/boxmodel.py -- reaper_pet
// then copy shots/reaper_pet_cape/*.bin here.
const REAPER_FRAMES = Array.from({ length: 12 }, (_, i) => fs.readFileSync(path.join(__dirname, 'models', 'reaper_cape', `f${i}.bin`)));
function reaper(p, u, v, f) {
  let c = mixc(mixc(p[0], p[1], 0.28), mixc(p[0], p[1], 0.52), clamp(1 - v / 16));   // a dark colourway tone, not black: the cape never reads as a hole
  const md = Math.hypot(u - 5.6, v - 5.4) * 3.0 / 3.5;   // a bigger moon (r 3.5)   // moon low and right: the blade arcs clear across its face
  if (md < 3.0) {   // a flat, hard-edged moon: no halo, two crater dents, a darker rim
    c = mixc(mixc(p[3], p[2], 0.3), p[1], 0.38);   // dimmed so the steel blade reads against it
    { const g = (c[0] + c[1] + c[2]) / 3; c = mixc(c, [g, g, g], 0.3); }   // and a little desaturated, so no colourway's moon shouts
    if (Math.hypot(u - 4.4, v - 4.5) < 0.65 || Math.hypot(u - 6.9, v - 6.6) < 0.85) c = mixc(mixc(p[3], p[2], 0.46), p[1], 0.38);
    if (md > 2.8) c = mixc(c, p[1], 0.55);
  }
  const fr = REAPER_FRAMES[Math.floor(((f % 1) + 1) % 1 * 12) % 12];
  const fu = 5 + (u - 5) / 0.97, fv = 16 - (15.5 - v) / 0.97;   // the figure near full size: skull and moon are what survive at game size
  if (fu >= 0 && fu < 10 && fv >= 0 && fv < 16) {
    const px = Math.floor(fu * 16), py = Math.floor(fv * 16), i = (py * 160 + px) * 4, a = fr[i + 3] / 255;
    if (a === 0) {   // a dark outline round the figure, so it separates from the moon in every colourway
      let near = 0;
      for (const [dx, dy] of [[1, 0], [-1, 0], [0, 1], [0, -1], [2, 0], [-2, 0], [0, 2], [0, -2]]) {
        const x = px + dx, y = py + dy;
        if (x >= 0 && x < 160 && y >= 0 && y < 256 && fr[(y * 160 + x) * 4 + 3] > 128) near = 1;
      }
      if (near) c = mixc(c, [6, 6, 8], 0.75);
    }
    if (a > 0) {
      let fig = [fr[i], fr[i + 1], fr[i + 2]];
      if (fig[0] > 36 && fig[0] > fig[1] * 1.6 && fig[0] > fig[2] * 1.4) {   // the crimson cord and the red eyes take the colourway's accent
        const sat = Math.max(...p[2]) - Math.min(...p[2]), lum = fig[0] / 255;
        const acc = sat < 40 ? [120, 175, 255] : mixc(p[2], [255, 255, 255], 0.25);   // grey colourways get an ice-blue glare, never white
        fig = acc.map(x => Math.min(255, x * (0.55 + lum * 0.9)));
      }
      if (fv > 10.5) fig = mixc(fig, [0, 0, 0], [0.18, 0.36, 0.54, 0.7][Math.min(3, Math.floor((fv - 10.5) / 1.4))]);   // the lower robe steps down into the dark
      if (fu > 3.4 && fu < 6.6 && fv > 6.6 && fv < 7.05) fig = mixc(fig, [0, 0, 0], 0.55);   // hood shadow over the skull top
      c = mixc(c, fig, a);
    }
  }
  const edge = Math.min(u, 10 - u, v, 16 - v);
  if (edge < 0.6) c = mixc(c, [0, 0, 0], (0.6 - edge) / 0.6 * 0.45);   // a dark margin so the silhouette reads on a moving cape
  const mist = fbm((u + f * 4) * 0.45, v * 1.2, 91);
  if (v > 13.2) c = mixc(c, mixc(p[1], [150, 155, 165], 0.3), clamp((mist - 0.5) * 2.2) * clamp((v - 13.2) / 2) * 0.35);
  return c;
}
// Tide: one great curling wave, foam fingers on its crest, deep water layers, spray, a pale moon.
function tide(p, u, v, f) {
  let c = mixc(mixc(p[0], [0, 0, 0], 0.4), mixc(p[0], p[1], 0.45), clamp(v / 9));
  const mc = moon(p, u, v, 7.6, 2.6, 1.0); if (mc) c = mc;
  const deep = mixc(p[1], p[0], 0.45), mid = p[1], lightW = mixc(p[2], p[3], 0.25), foam = mixc(p[3], [250, 250, 252], 0.6);
  // sea: layered bands below the horizon, gently moving
  if (v > 11.2) { const b = Math.sin(v * 4.5 + Math.sin(u * 1.6 + f * T2) * 0.9); c = mixc(deep, mid, 0.3 + 0.2 * b); if (b > 0.97) c = mixc(mid, lightW, 0.6); }
  // the wave: its face slopes from the crest (upper left) down to the sea on the right; the lip curls over to the left
  const crestX = 3.4 + Math.sin(f * T2) * 0.12, crestY = 4.6, surf = uu => crestY + Math.max(0, uu - crestX) * 0.95 + Math.sin(uu * 2.3 + f * T2) * 0.12;
  if (u >= crestX - 0.1 && v > surf(u) && v < 11.4) {
    const depth = clamp((v - surf(u)) / 4 + (u - crestX) / 12);
    c = mixc(lightW, deep, depth);
    if (Math.abs(Math.sin((u * 0.8 + v * 0.45) * 2.6 - f * T2)) > 0.94) c = mixc(c, lightW, 0.35);   // flow lines down the face
  }
  // the curl: a thick lip arcing over a dark hollow, opening to the lower left
  const cx = crestX - 0.15, cy = crestY + 1.55, rr = Math.hypot(u - cx, v - cy), aa = Math.atan2(v - cy, u - cx);
  const inLip = rr > 0.95 && rr < 1.6 && (aa < -0.2 || aa > 2.4);
  if (inLip) c = mixc(lightW, mid, clamp((rr - 0.95) / 0.65));
  if (rr <= 0.95 && u < crestX + 0.6) c = mixc(deep, [0, 0, 0], 0.45);   // the hollow
  // foam: a ragged band along the crest and the lip edge (one shape, not beads)
  const ragged = 0.16 + 0.1 * fbm(u * 3 + f * 2, v * 3, 94);
  if (u >= crestX && Math.abs(v - surf(u)) < ragged) c = mixc(foam, lightW, Math.abs(v - surf(u)) / ragged * 0.5);
  if (Math.abs(rr - 1.6) < ragged && (aa < -0.2 || aa > 2.4)) c = mixc(foam, lightW, Math.abs(rr - 1.6) / ragged * 0.5);
  if (rr < 1.62 && aa > 2.0 && aa < 2.5 && Math.abs(rr - 1.25) < 0.4) c = mixc(foam, lightW, 0.3);   // foam spilling off the lip
  for (let i = 0; i < 26; i++) {   // spray drifting off the crest
    const life = (f + hash(i, 1, 93)) % 1, sx = 2 + hash(i, 2, 93) * 5 - life * 1.5, sy = crestY - 0.4 - life * 1.8 + hash(i, 3, 93) * 0.8;
    if (Math.hypot(u - sx, v - sy) < 0.07 * (1 - life) + 0.03) c = mixc(c, foam, 0.9 * (1 - life * 0.6));
  }
  return c;
}

// Motifs: art(p, u, v) on the 10x16 face (u right, v down) -> rgb, and glow(p, u, v) -> 0..1 (what shines).
const MOTIFS = {
  // ---------------- trapper
  web: { cat: 'trapper', art(p, u, v, f = 0) {
    const cx = 5, cy = 2.2, a = Math.atan2(v - cy, u - cx), r = Math.hypot(u - cx, v - cy);
    const spoke = Math.abs(Math.sin(a * 6)) * r, ring = Math.abs(((r * 1.15) % 1.6) - 0.8);
    const line = Math.max(shape(spoke, 0.16), shape(ring, 0.07) * (r > 0.6 ? 1 : 0));
    let c = mixc(bg(this.p, u, v, 1, f), p[3], line * 0.95);
    for (let i = 0; i < 6; i++) { const aa = i * 1.047 + 0.3, rr = ((f + i * 0.17) % 1) * 9; const d = Math.hypot(u - (cx + Math.cos(aa) * rr), v - (cy + Math.abs(Math.sin(aa)) * rr)); c = mixc(c, [255, 255, 255], shape(d, 0.35) * Math.sin(Math.PI * ((f + i * 0.17) % 1))); }
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.55) * 1.6 },
  chains: { cat: 'trapper', art(p, u, v, f = 0) {
    let best = 0;
    for (let col = 0; col < 2; col++) for (let k = -3; k < 10; k++) {
      const cx = 3 + col * 4, cy = k * 1.9 + (col ? 0.95 : 0) + f * 3.8, even = (k + col) % 2 === 0;
      const dx = (u - cx) / (even ? 0.75 : 0.3), dy = (v - cy) / 1.05, d = Math.abs(Math.hypot(dx, dy) - 1);
      best = Math.max(best, shape(d, 0.28));
    }
    return mixc(bg(this.p, u, v, 1, f), mixc(p[2], p[3], 0.5 + 0.5 * Math.sin(v * 1.4)), best); }, glow: () => 0 },
  spider: { cat: 'trapper', art(p, u, v, f = 0) {
    v -= Math.sin(f * T2) * 0.5;
    const body = Math.min(sdCircle(u, v, 5, 8.6, 1.4), sdCircle(u, v, 5, 6.6, 0.9));
    let legs = 9;
    for (let s of [-1, 1]) for (let i = 0; i < 4; i++) {
      const a0 = -0.9 + i * 0.6, kx = 5 + s * 1.1, ky = 7.8, ex = 5 + s * (3.8 - Math.abs(i - 1.5) * 0.3), ey = ky + Math.sin(a0) * 4.2;
      legs = Math.min(legs, distLine(u, v, [[kx, ky], [kx + s * 1.8, ky + Math.sin(a0) * 2.6 - 1], [ex, ey]]));
    }
    const fill = Math.max(shape(body, 0.12) * (body < 0 ? 1 : 0.5), shape(legs, 0.2));
    const eyes = Math.min(sdCircle(u, v, 4.6, 6.4, 0.18), sdCircle(u, v, 5.4, 6.4, 0.18));
    const thread = shape(Math.abs(u - 5), 0.05) * (v < 6 ? 1 : 0);
    let c = mixc(bg(this.p, u, v, 1, f), mixc(p[0], p[1], 0.35), Math.max(fill, body < 0 ? 1 : 0));
    c = mixc(c, p[3], thread * 0.8);
    return mixc(c, p[2], eyes < 0 ? 1 : 0); }, glow: (p, u, v) => (Math.min(sdCircle(u, v, 4.6, 6.4, 0.18), sdCircle(u, v, 5.4, 6.4, 0.18)) < 0 ? 1 : 0) },
  beartrap: { cat: 'trapper', art(p, u, v, f = 0) {
    const ring = Math.abs(sdCircle(u, v, 5, 8, 3.4)), teeth = (v < 8 ? 1 : -1);
    const tooth = Math.abs(((Math.atan2(v - 8, u - 5) + Math.PI) / (Math.PI * 2) * 14) % 1 - 0.5) * 2;
    const r = Math.hypot(u - 5, v - 8), inTooth = r < 3.4 && r > 3.4 - (1.2 - tooth * 1.2) ? 1 : 0;
    const metal = mixc(p[2], p[3], 0.4 + 0.3 * Math.sin(u * 2 + v));
    let c = mixc(bg(this.p, u, v, 1, f), metal, Math.max(shape(ring, 0.3), inTooth));
    return mixc(c, p[1], shape(Math.abs(sdCircle(u, v, 5, 8, 0.6)), 0.25) * teeth * 0.6); }, glow: () => 0 },
  // ---------------- PvP
  // The Blade: a proper sword like Serpent Blade (ridge, bevels, guard, wrapped grip, pommel) in coloured metal,
  // runes pulsing up it, an energy serpent coiling round it (behind and in front of the blade), embers rising.
  swords: { cat: 'pvp', name: 'Blade', hd: true, art(p, u, v, f = 0) { return serpentBlade(p, u, v, f); },
    glow: (p, u, v) => (Math.hypot(u - 6.05, v - 3.95) < 0.14 || Math.hypot(u - 5, v - 3.15) < 0.4 || Math.hypot(u - 5, v - 0.62) < 0.34 ? 1 : 0) },
  centurion: { cat: 'reward', name: 'Centurion', hd: true, art(p, u, v, f = 0) { return centurion(p, u, v, f); }, glow: (p, u, v, c) => (c[0] > 200 && c[2] < 120 ? 0.6 : 0) },
  ceo: { cat: 'staff', name: 'CEO', hd: true, art(p, u, v, f = 0) { return ceo(p, u, v, f); }, glow: (p, u, v, c) => (c[0] > 200 && c[1] > 150 && c[2] < 130 ? 0.8 : 0) },
  planet: { cat: 'style', name: 'Orbit Planet', hd: true, art(p, u, v, f = 0) { return orbitPlanet(p, u, v, f); }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.8) },
  phoenix: { cat: 'style', name: 'Phoenix', hd: true, art(p, u, v, f = 0) { return phoenix(p, u, v, f); }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.55) * 1.2 },
  oni: { cat: 'style', name: 'Oni', hd: true, art(p, u, v, f = 0) { return oni(p, u, v, f); }, glow: (p, u, v, c) => (c[0] > 220 && c[1] > 180 && c[2] < 150 ? 0.8 : 0) },
  wolfmoon: { cat: 'style', name: 'Moon Wolf', hd: true, art(p, u, v, f = 0) { return moonWolf(p, u, v, f); }, glow: () => 0 },
  reaper: { cat: 'style', name: 'Reaper', hd: true, art(p, u, v, f = 0) { return reaper(p, u, v, f); }, glow: () => 0 },
  tide: { cat: 'style', name: 'Tide', hd: true, art(p, u, v, f = 0) { return tide(p, u, v, f); }, glow: () => 0 },
  skull: { cat: 'pvp', art(p, u, v, f = 0) {
    const head = Math.min(sdCircle(u, v, 5, 6.8, 3), Math.max(Math.abs(u - 5) - 1.9, Math.abs(v - 9.9) - 1.3));
    const eyes = Math.min(sdCircle(u, v, 3.8, 7, 0.85), sdCircle(u, v, 6.2, 7, 0.85)), nose = Math.max(Math.abs(u - 5) - 0.3, Math.abs(v - 8.6) - 0.45);
    const teeth = Math.abs(v - 10.4) < 0.5 && Math.abs(((u - 5) * 2.2) % 1) < 0.18 && Math.abs(u - 5) < 1.6;
    let c = mixc(bg(this.p, u, v, 1, f), p[3], head < 0 ? 1 : 0);
    if (head < 0 && (eyes < 0 || nose < 0 || teeth)) c = eyes < 0 ? mixc(p[0], p[2], 0.45 + 0.55 * Math.abs(Math.sin(f * T2 * 2))) : p[0];
    return c; }, glow: (p, u, v) => (Math.min(sdCircle(u, v, 3.8, 7, 0.85), sdCircle(u, v, 6.2, 7, 0.85)) < 0 ? 1 : 0) },
  crystal: { cat: 'pvp', art(p, u, v, f = 0) {
    const [x, y] = rot(u, v, 5, 8, Math.PI / 4 + f * Math.PI / 2), cube = Math.max(Math.abs(x - 5), Math.abs(y - 8)) - 2.2;
    const core = Math.max(Math.abs(x - 5), Math.abs(y - 8)) - 1.1, halo = Math.exp(-Math.hypot(u - 5, v - 8) * 0.55);
    let c = mixc(bg(this.p, u, v, 1, f), p[2], halo * 0.6);
    c = mixc(c, p[1], shape(Math.abs(cube), 0.18));
    return mixc(c, p[3], core < 0 ? 0.9 : 0); }, glow: (p, u, v) => Math.exp(-Math.hypot(u - 5, v - 8) * 0.7) },
  pearl: { cat: 'pvp', art(p, u, v, f = 0) {
    const d = sdCircle(u, v, 5, 8, 2.8), r = Math.hypot(u - 5, v - 8);
    let c = mixc(bg(this.p, u, v, 1, f), p[1], d < 0 ? 1 : 0);
    if (d < 0) { c = mixc(c, p[2], clamp(1 - r / 2.8) * 0.8); c = mixc(c, p[3], shape(sdCircle(u, v, 4, 7, 0.5), 0.4)); }
    for (let i = 0; i < 18; i++) { const a = i * 2.4 + f * T2, rr = 3.6 + (i % 4) * 0.8; c = mixc(c, p[2], shape(sdCircle(u, v, 5 + Math.cos(a) * rr, 8 + Math.sin(a) * rr * 1.4, 0.12), 0.12) * 0.9); }
    return c; }, glow: (p, u, v) => clamp(1 - Math.hypot(u - 5, v - 8) / 3) * 0.8 },
  totem: { cat: 'pvp', art(p, u, v, f = 0) {
    v -= Math.sin(f * T2) * 0.45;
    const body = Math.max(Math.abs(u - 5) - 2, Math.abs(v - 8) - 4), wings = Math.max(Math.abs(Math.abs(u - 5) - 3.2) - 1, Math.abs(v - 7) - 1.6);
    const eyes = Math.min(Math.max(Math.abs(u - 4.1) - 0.35, Math.abs(v - 6.2) - 0.35), Math.max(Math.abs(u - 5.9) - 0.35, Math.abs(v - 6.2) - 0.35));
    let c = bg(this.p, u, v, 1, f);
    if (Math.min(body, wings) < 0) c = mixc(p[2], p[3], 0.25 + 0.25 * Math.sin(v * 2));
    if (Math.abs(v - 9.2) < 0.45 && body < 0) c = p[1];
    if (eyes < 0) c = p[0];
    return c; }, glow: () => 0 },
  shield: { cat: 'pvp', art(p, u, v, f = 0) {
    const w = 3.6 * clamp(1 - Math.max(0, v - 9) / 5.5), d = Math.max(Math.abs(u - 5) - w, Math.max(2.5 - v, v - 14.3));
    const cross = Math.min(Math.abs(u - 5) - 0.45, Math.abs(v - 7.5) - 0.45);
    let c = mixc(bg(this.p, u, v, 1, f), mixc(p[1], p[2], 0.3), d < 0 ? 1 : 0);
    c = mixc(c, p[3], shape(Math.abs(d), 0.22));
    if (d < 0 && cross < 0) c = p[3];
    return c; }, glow: () => 0 },
  // ---------------- builder
  bricks: { cat: 'builder', art(p, u, v, f = 0) {
    const row = Math.floor(v / 1.2), off = row % 2 ? 1.2 : 0, bx = ((u + off) % 2.4), by = v % 1.2;
    const mortar = Math.min(bx, 2.4 - bx, by, 1.2 - by) < 0.12;
    const tone = hash(Math.floor((u + off) / 2.4), row, 7);
    return mortar ? p[3] : mixc(p[1], p[2], tone * 0.7); }, glow: () => 0 },
  blueprint: { cat: 'builder', art(p, u, v, f = 0) {
    const grid = Math.min(Math.abs(u % 1 - 0.5), Math.abs(v % 1 - 0.5)), fine = grid > 0.46 ? 0.35 : 0;
    const house = Math.min(distLine(u, v, [[2, 11], [2, 7], [5, 4], [8, 7], [8, 11], [2, 11]]), distLine(u, v, [[4, 11], [4, 8.5], [6, 8.5], [6, 11]]));
    let c = mixc(p[0], p[1], 0.55);
    c = mixc(c, p[2], fine);
    c = mixc(c, p[3], shape(house, 0.13));
    return mixc(c, p[2], Math.exp(-Math.pow(v - f * 18 + 1, 2) * 3) * 0.7); }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.6) * 2 },
  hammer: { cat: 'builder', art(p, u, v, f = 0) {
    const [x, y] = rot(u, v, 5, 8, 0.5 + Math.sin(f * T2) * 0.28);
    const head = Math.max(Math.abs(x - 5) - 2.6, Math.abs(y - 4.6) - 1.1), handle = Math.max(Math.abs(x - 5) - 0.4, Math.abs(y - 9.5) - 4);
    let c = bg(this.p, u, v, 1, f);
    if (handle < 0) c = mixc(p[1], p[0], 0.3);
    if (head < 0) c = mixc(p[2], p[3], 0.3 + 0.3 * clamp(-head));
    return c; }, glow: () => 0 },
  // ---------------- grinder
  xp: { cat: 'grinder', art(p, u, v, f = 0) {
    let c = bg(this.p, u, v, 1, f);
    for (let i = 0; i < 16; i++) { const cx = 1 + hash(i, 1, 3) * 8, cy = ((1 + hash(i, 2, 3) * 14 - f * 16) % 16 + 16) % 16, r = 0.35 + hash(i, 3, 3) * 0.6;
      const d = sdCircle(u, v, cx, cy, r); c = mixc(c, mixc(p[2], p[3], clamp(-d / r)), d < 0 ? 1 : shape(d, 0.5) * 0.4); }
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.45) * 1.6 },
  gears: { cat: 'grinder', art(p, u, v, f = 0) {
    let c = bg(this.p, u, v, 1, f);
    for (const [cx, cy, R, sp] of [[3.6, 5, 2.2, 1], [6.6, 9.4, 2.6, -1], [3.4, 13, 1.6, 1]]) {
      const a = Math.atan2(v - cy, u - cx), r = Math.hypot(u - cx, v - cy), tooth = Math.sin(a * 10 + sp * f * T2) > 0.2 ? 0.5 : 0;
      if (r < R + tooth && r > R * 0.38) c = mixc(p[1], p[2], 0.4 + 0.3 * Math.sin(a * 2));
    }
    return c; }, glow: () => 0 },
  emeralds: { cat: 'grinder', art(p, u, v, f = 0) {
    let c = bg(this.p, u, v, 1, f);
    for (let i = 0; i < 7; i++) { const cx = 2 + hash(i, 4, 8) * 6, cy = 2 + i * 2, [x, y] = rot(u, v, cx, cy, 0.4);
      const d = Math.abs(x - cx) * 1.6 + Math.abs(y - cy) - 1.1; if (d < 0) c = mixc(p[2], p[3], clamp(-d * 1.3 * (0.6 + 0.6 * Math.abs(Math.sin((f + i * 0.13) * T2))))); }
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.5) * 1.4 },
  // ---------------- money & gambling
  // Jackpot: a gold-trimmed slot machine, chasing bulbs, three reels spinning onto 7-7-7, coins pouring out.
  jackpot: { cat: 'money', art(p, u, v, f = 0) {
    let c = mixc(bg(this.p, u, v, 1, f), [0, 0, 0], 0.45);
    { const cy = 2.35, cx = Math.abs(u - 4.8);   // the crown on the cabinet
      const crown = v > cy - 0.2 && v < 3.2 && cx < 2.2 && (v > 2.7 || [0, 1.1, 2.0].some(px => Math.abs(cx - px) < 0.32 - (2.7 - v) * 0.35));
      if (crown) c = mixc(G[0], G[3], clamp(0.9 - (v - 1.8) * 0.5));
      for (const px of [0, 1.1, 2.0]) for (const sg of [-1, 1]) if (Math.hypot(u - 4.8 - sg * px, v - (cy - 0.45)) < 0.2) c = hex('#E0102A'); }
    const bd = sdRBox(u - 4.8, v - 7.6, 3.9, 4.5, 0.9);
    if (bd < 0) {
      c = mixc(mixc(p[0], p[1], 0.75), p[2], clamp(0.15 + (1 - (v - 3.1) / 9) * 0.45 + Math.exp(-Math.pow(u - 2, 2) * 1.5) * 0.3));
      if (bd > -0.36) c = mixc([90, 92, 104], [245, 247, 252], clamp(0.85 - (v - 3) / 9 + (bd > -0.12 ? -0.35 : 0)));   // chrome trim, bevelled
      const bulb = (bx, by, k) => { if (Math.hypot(u - bx, v - by) < 0.2) c = (k + Math.floor(f * 8)) % 2 ? mixc(G[0], G[1], 0.4) : mixc(G[2], [255, 255, 255], 0.6); };
      for (let k = 0; k < 9; k++) bulb(1.6 + k * 0.8, 3.48, k);
      if (Math.abs(u - 4.8) < 2.9 && Math.abs(v - 4.65) < 0.5) c = mixc(G[1], G[3], 0.4 + 0.6 * Math.exp(-Math.pow(((u - 1.9) / 5.8) - f, 2) * 40));   // marquee light chase
      if (Math.abs(u - 4.8) < 2.9 && Math.abs(v - 7.7) < 1.75) {   // the reel window
        const rk = Math.floor((u - 1.9) / 1.94), rx = 1.9 + rk * 1.94 + 0.97;
        if (Math.abs(u - rx) < 0.84) {
          const fr = Math.round(f * 8) % 8, off = fr < 5 ? fr * (rk + 1) * 2.2 : 0, t = v - 7.7 + off + 1.1,   // spin in whole symbols, then land on 7-7-7
                 sym = ((Math.floor(t / 2.2) % 3) + 3) % 3, ly = ((t % 2.2) + 2.2) % 2.2 - 1.1;
          c = mixc(mixc(p[3], [255, 255, 255], 0.5), mixc(p[1], p[0], 0.4), Math.pow((v - 7.7) / 1.75, 2) * 0.75);
          if (sym === 0 && glyph('7', u, ly + 7.7, rx, 7.7, 0.33)) c = mixc(hex('#E0102A'), G[2], clamp((ly + 0.9) / 2.5) * 0.3);
          if (sym === 1 && sdDollar(u, ly + 7.7, rx, 7.7, 0.75) < 0) c = G[1];
          if (sym === 2 && Math.abs(u - rx) * 1.3 + Math.abs(ly) < 0.75) c = mixc(p[2], p[3], clamp(0.6 - ly));
        } else c = mixc(G[0], G[1], 0.5);   // dividers
        if (Math.abs(v - 7.7) < 0.05) c = mixc(c, p[2], 0.6);   // payline
      }
      if (Math.abs(u - 4.8) < 2.2 && Math.abs(v - 11.1) < 0.45) c = mixc(p[0], [0, 0, 0], 0.5);   // payout tray
    }
    const pull = Math.max(0, Math.sin(f * T2)) * 1.2;
    if (Math.abs(u - 9.3) < 0.12 && v > 4.3 + pull && v < 8) c = mixc(G[0], G[3], clamp(1 - (u - 9.2) * 4));   // lever
    if (Math.hypot(u - 9.3, v - 4.1 - pull) < 0.42) c = mixc(p[1], p[3], clamp(0.9 - Math.hypot(u - 9.15, v - 3.95 - pull) * 2));
    for (let i = 0; i < 3; i++) c = coin(c, u, v, 3.6 + i * 1.2, 13.4 + Math.max(0, Math.sin((f + i * 0.21) * T2)) * -0.8, 0.62, 0.35 + 0.65 * Math.abs(Math.cos((f + i * 0.3) * T2)));   // a few coins bouncing out
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.55) * 1.8 },
  // High Roller: two glossy translucent dice tumbling and bouncing, a glow under each.
  dice: { cat: 'money', art(p, u, v, f = 0) {
    let c = bg(this.p, u, v, 1, f);
    const DICE = [[3.7, 5.4, 1, 0.2, 5], [6.3, 10.6, -1, 0.9, 4]];
    for (const [cx, cy0, sg, a0, pips] of DICE) {
      const bounce = Math.abs(Math.sin((f + a0) * T2)) * 0.9, cy = cy0 - bounce;
      c = mixc(c, p[2], Math.exp(-Math.pow((u - cx) / 1.8, 2) - Math.pow((v - cy0 - 2.1) / 0.45, 2)) * (0.8 - bounce * 0.5));   // glow on the floor
      const [x, y] = rot(u, v, cx, cy, -(a0 + sg * f * Math.PI / 2)), lx = x - cx, ly = y - cy, d = sdRBox(lx, ly, 1.55, 1.55, 0.45);
      if (d > 0) { c = mixc(c, p[2], shape(d, 0.25) * 0.5); continue; }
      c = mixc(mixc(p[1], p[0], 0.25), p[2], clamp(0.35 + (-ly - lx) * 0.2 + clamp(-d / 0.5) * 0.3));
      if (d > -0.14) c = mixc(c, p[3], 0.6);                                    // bright edge
      if (Math.hypot(lx + 0.75, ly + 0.8) < 0.45 && d < -0.2) c = mixc(c, [255, 255, 255], 0.55);   // specular
      const at = pips === 5 ? [[0, 0], [-0.8, -0.8], [0.8, 0.8], [-0.8, 0.8], [0.8, -0.8]] : [[-0.75, -0.75], [0.75, 0.75], [-0.75, 0.75], [0.75, -0.75]];
      for (const [px, py] of at) { const pd = Math.hypot(lx - px, ly - py); if (pd < 0.3) c = mixc(p[3], [255, 255, 255], clamp(0.8 - pd * 2)); }
    }
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.5) * 1.6 },
  // Ace of Spades: a fan of gold-edged cards swaying, the ace up front with a holo shimmer.
  cards: { cat: 'money', art(p, u, v, f = 0) {
    let c = bg(this.p, u, v, 1, f);
    const sway = Math.sin(f * T2) * 0.06, px = 5, py = 13.4;
    for (const [ang, front] of [[-0.62, 0], [-0.31, 0], [0.31, 0], [0.62, 0], [0, 1]]) {
      const [x, y] = rot(u, v, px, py, -(ang * (1 + sway * 3) + sway)), lx = x - px, ly = y - (py - 4.4), d = sdRBox(lx, ly, 2, 2.9, 0.35);
      if (d > 0) { if (d < 0.2) c = mixc(c, [0, 0, 0], 0.35); continue; }
      if (!front) {   // card backs: palette lattice in a gold frame
        c = mixc(mixc(p[1], p[0], 0.3), p[2], shape(Math.min(Math.abs(((lx + ly) * 1.4) % 1), Math.abs(((lx - ly) * 1.4) % 1)), 0.12) * 0.5);
        if (d > -0.3) c = mixc(G[1], G[2], 0.5);
        continue;
      }
      c = mixc([255, 255, 255], p[3], 0.25);
      if (d > -0.16) c = mixc(G[0], G[2], clamp(0.6 - ly * 0.15));
      if (inSpade(lx + 5, ly + 7, 5, 6.85, 1.15)) c = mixc(mixc(p[0], p[1], 0.6), p[2], clamp(0.3 - ly * 0.35));
      if (glyph('A', lx, ly, -1.38, -2.15, 0.15) || glyph('A', -lx, -ly, -1.38, -2.15, 0.15)) c = mixc(p[1], p[0], 0.3);
      const holo = Math.exp(-Math.pow((lx * 0.6 + ly * 0.4) - (f * 9 - 4.5), 2) * 1.5);   // holographic shimmer
      c = mixc(c, mixc(p[2], [255, 255, 255], 0.4), holo * 0.45);
    }
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.62) * 1.5 },
  // Casino Chips: a big chip flipping in the light over two stacks, small chips falling.
  chips: { cat: 'money', art(p, u, v, f = 0) {
    let c = bg(this.p, u, v, 1, f);
    const COLS = [p[1], G[1], mixc(p[3], [255, 255, 255], 0.4)];
    const chipFace = (lx, ly, rr, base) => {   // local coords, unsquashed
      const rd = Math.hypot(lx, ly) / rr, a = Math.atan2(ly, lx);
      let k = mixc(base, p[0], 0.15 + 0.25 * clamp(ly / rr));
      if (rd > 0.74 && ((a + 7) % (T2 / 8)) < T2 / 16) k = mixc([255, 255, 255], p[3], 0.3);   // edge spots
      if (Math.abs(rd - 0.66) < 0.035) k = mixc(p[3], [255, 255, 255], 0.5);
      if (rd < 0.58) { k = mixc(base, [255, 255, 255], 0.12); if (sdDollar(lx, ly, 0, 0, rr * 0.42) < 0) k = mixc(G[1], G[3], clamp(0.6 - ly / rr)); }
      return k;
    };
    { const bob = Math.sin(f * T2) * 0.15, sx = (u - 2.6) / 0.7, sy2 = v - 11.6 - bob, Rb = 1.9;   // a white chip lying behind, lower left
      if (Math.hypot(sx, sy2 - 0.35) < Rb && Math.hypot(sx, sy2) >= Rb) c = mixc([150, 150, 160], [255, 255, 255], Math.cos(Math.atan2(sy2, sx) * 16) > 0.4 ? 0.8 : 0);
      if (Math.hypot(sx, sy2) < Rb) c = chipFace(sx, sy2, Rb, [236, 236, 242]); }
    const sq = Math.max(0.12, Math.abs(Math.cos(f * T2))), lx = (u - 5) / sq, ly = v - 7.6, R = 3.1;   // the hero chip
    const th = 0.45;   // its edge thickness, seen below the face
    if (Math.hypot(lx, ly - th) < R && Math.hypot(lx, ly) >= R) c = mixc(mixc(p[1], p[0], 0.55), [255, 255, 255], Math.cos(Math.atan2(ly, lx) * 16) > 0.4 ? 0.45 : 0);
    if (Math.hypot(lx, ly) < R) {
      c = mixc(chipFace(lx, ly, R, p[1]), p[0], (1 - sq) * 0.45);
      const dd = sdDollar(lx, ly, 0, 0, R * 0.42);
      if (dd >= 0 && dd < 0.12 && Math.hypot(lx, ly) < R * 0.58) c = mixc(G[0], p[0], 0.4);   // emboss shadow
      if (dd < 0 && dd > -0.07) c = mixc(c, G[3], 0.5);                                       // emboss highlight
      if (Math.hypot(lx + 1.1, ly + 1.2) < 0.55) c = mixc(c, [255, 255, 255], 0.3);
    }
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.58) * 1.6 },
  // Money Rain: bills fluttering down past a big glowing gold "$".
  cash: { cat: 'money', art(p, u, v, f = 0) {
    let c = bg(this.p, u, v, 1, f);
    const bill = (i, front) => {
      const cx = 0.6 + hash(i, 1, 4) * 8.8, cy = ((hash(i, 2, 4) * 19 + f * 19) % 19) - 1.5, a = hash(i, 3, 4) * 3 + Math.sin((f * 2 + hash(i, 4, 4)) * T2) * 0.5;
      const sq = Math.max(0.2, Math.abs(Math.cos((f + hash(i, 5, 4)) * T2)));
      const [x, y] = rot(u, v, cx, cy, -a), lx = x - cx, ly = (y - cy) / sq;
      if (Math.abs(lx) > 1.25 || Math.abs(ly) > 0.6) return;
      let k = mixc(hex('#1E7A3A'), hex('#7CE89A'), clamp(0.45 - ly * 0.4));   // money green
      if (Math.abs(Math.abs(lx) - 1.05) < 0.07 || Math.abs(Math.abs(ly) - 0.45) < 0.06) k = hex('#D8FFE0');
      if (Math.hypot(lx / 1.3, ly) < 0.3) k = hex('#0E4A22');
      if (sdDollar(lx, ly, 0, 0, 0.32) < 0) k = hex('#D8FFE0');
      c = mixc(k, p[0], (1 - sq) * 0.45 + (front ? 0 : 0.35));
    };
    for (let i = 0; i < 9; i++) bill(i, false);
    const d = sdDollar(u, v, 5, 7.6, 3.4);
    c = mixc(c, p[2], shape(Math.max(0, d), 0.9) * 0.55 * (0.8 + 0.2 * Math.sin(f * T2)));   // glow round the $
    if (d < 0) c = mixc(G[1], G[3], clamp(0.65 - (v - 7.6) * 0.18 + Math.exp(-Math.pow((u + v * 0.5) - (f * 16 - 2), 2) * 0.5) * 0.6));
    if (d < 0 && d > -0.14) c = mixc(G[0], G[1], 0.4);
    for (let i = 9; i < 14; i++) bill(i, true);
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.6) * 1.6 },
  // Ruin: white stone shattered from a heart at its centre, the cracks glowing yellow, a pulse running out along them.
  ruin: { cat: 'money', art(p, u, v, f = 0) {
    let c = mixc([244, 244, 246], [214, 214, 220], clamp(fbm(u * 0.35, v * 0.35, 61) - 0.35));
    c = mixc(c, [186, 186, 196], shape(Math.abs(fbm(u * 1.2, v * 0.8, 62) - 0.5), 0.015) * 0.5);   // faint veining
    let best = 9, along = 0, depth = 0;
    for (const [ax, ay, bx, by, s0, dp] of RUIN_SEGS) {
      const dx = bx - ax, dy = by - ay, t = clamp(((u - ax) * dx + (v - ay) * dy) / (dx * dx + dy * dy)), d = Math.hypot(u - ax - dx * t, v - ay - dy * t);
      if (d < best) { best = d; along = s0 + t * Math.hypot(dx, dy); depth = dp; }
    }
    const w = (depth ? 0.05 : 0.1) * clamp(1.2 - along / 10, 0.4, 1);
    const pulse = 0.5 + 0.5 * Math.sin(along * 1.3 - f * T2);
    if (best < w + 0.07) c = mixc(c, [52, 52, 60], clamp(1 - (best - w) / 0.07) * 0.9);   // dark broken lip
    if (best < w) c = mixc(G[1], mixc(p[2], [255, 255, 230], 0.5), clamp(0.3 + 0.7 * pulse - best / w * 0.4));
    c = mixc(c, p[2], Math.exp(-best * 4) * 0.25 * pulse);   // the glow bleeding into the stone
    const hx = (u - 5) / 1.15, hy = -(v - 7.9) / 1.15 + 0.25, q = hx * hx + hy * hy - 1, h = q * q * q - hx * hx * hy * hy * hy;   // the heart
    if (h <= 0) { c = mixc(G[1], mixc(G[3], [255, 255, 255], 0.5), clamp(0.2 + hy * 0.35 + 0.3 * Math.sin(f * T2)));
      if (Math.abs(hx * 1.15 - Math.sin(hy * 5) * 0.12) < 0.06) c = [52, 52, 60]; }   // cracked through
    else if (h < 0.05) c = [52, 52, 60];   // thin dark outline
    return c; }, glow: (p, u, v, c) => clamp((c[1] - c[2]) / 255 * 2 - 0.15) },
  // Carbon: real 2x2 twill carbon-fibre weave, each tow catching the light, an accent pinstripe down the edges.
  carbon: { cat: 'style', art(p, u, v, f = 0) {
    const cs = 0.25, i = Math.floor(u / cs), j = Math.floor(v / cs), fu = u / cs - i, fv = v / cs - j;
    const horiz = (((i + j) % 4) + 4) % 4 < 2, across = horiz ? fv : fu, along = horiz ? fu : fv;
    const tow = Math.sin(Math.PI * across) * (0.75 + 0.25 * Math.sin(Math.PI * along));
    const sheen = 0.5 + 0.5 * Math.sin((u * 0.35 + v * 0.22) * 2 + (horiz ? 0 : 1.6) - f * T2);   // light rolling across the weave
    const dark = mixc([16, 16, 19], p[0], 0.35), lite = mixc([92, 92, 104], p[1], 0.18);
    let c = mixc(dark, lite, clamp(tow * (0.35 + 0.65 * sheen * (horiz ? 1 : 0.6))));
    c = mixc(c, [10, 10, 12], shape(Math.min(across, 1 - across), 0.12) * 0.6);   // gaps between tows
    if (Math.abs(Math.min(u, 10 - u) - 0.75) < 0.07) c = mixc(p[2], p[3], 0.3);   // accent pinstripes
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.6) * 1.2 },
  // ---------------- code rain (every colour)
  coderain: { cat: 'style', art(p, u, v, f = 0) {
    let c = mixc(p[0], [0, 0, 0], 0.55);
    const col = Math.floor(u / 0.77), row = Math.floor(v / 1.1), gx = Math.floor((u - col * 0.77 - 0.1) / 0.19), gy = Math.floor((v - row * 1.1 - 0.12) / 0.17);
    if (gx < 0 || gx > 2 || gy < 0 || gy > 4) return c;
    const seed = hash(col, row, 3) > 0.78 ? Math.floor(f * 8) : 0;   // some glyphs keep changing
    if (hash(col * 31 + gx, row * 17 + gy, 11 + seed) < 0.56) return c;
    const k = 1 + Math.floor(hash(col, 9, 1) * 2), head = ((hash(col, 8, 1) + f * k) % 1) * 22 - 3, d = head - (row * 1.1 + 0.5);
    let b = 0;
    if (d >= 0 && d < 14) b = Math.exp(-d / 4);
    c = b < 0.08 ? mixc(p[0], p[1], 0.5) : mixc(mixc(p[0], p[1], 0.7), p[2], b);
    if (d >= 0 && d < 1.1) c = mixc(p[3], [255, 255, 255], 0.5);   // the bright head of each drop
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.4) * 1.4 },
  // ---------------- illustrated capes (flat art, store style)
  // Glitch King: the kanji for "king" in brush strokes, split into colour fringes, slices jumping on the glitch frames.
  glitchking: { cat: 'art', art(p, u, v, f = 0) {
    let c = mixc(p[0], [0, 0, 0], 0.7);
    if (Math.floor(v * 4) % 2 === 0) c = mixc(c, p[1], 0.05);   // scanlines
    const band = Math.floor(v * 2.2), fr = Math.floor(f * 8), jit = hash(band, fr, 3) > 0.72 ? (hash(band, fr, 4) - 0.5) * 1.4 : 0;
    const king = x => {   // 1 on the strokes of the kanji
      const st = (y, a, b, w) => Math.abs(v - y) < w * (0.85 + 0.15 * Math.sin(x * 3)) && x > a && x < b;
      return st(4.3, 2.5, 7.5, 0.4) || st(7.9, 3, 7, 0.36) || st(11.7, 1.9, 8.1, 0.45) || (Math.abs(x - 5) < 0.4 && v > 4 && v < 12);
    };
    const x = u - jit, mid = king(x), l = king(x + 0.3), rr = king(x - 0.3);
    const fringeB = p[2][2] > 200 && p[2][0] < 120 ? hex('#FF3CC8') : hex('#22E8FF');
    if (l && !mid) c = p[2];
    if (rr && !mid) c = fringeB;
    if (mid) c = mixc(p[3], [255, 255, 255], 0.6);
    if (jit && hash(Math.floor(u * 3), band, fr) > 0.85) c = mixc(c, p[2], 0.5);   // broken pixels on glitch frames
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.55) * 1.2 },
  // Torii Moon: a huge moon, thin clouds drifting across it, a gate in silhouette, petals falling.
  toriimoon: { cat: 'art', art(p, u, v, f = 0) {
    let c = mixc(mixc(mixc(p[0], [6, 8, 26], isWarm(p) ? 0.85 : 0.55), [0, 0, 0], isWarm(p) ? 0.6 : 0.5), mixc(mixc(p[0], p[1], 0.5), p[2], clamp((v - 9) / 7) * 0.35), clamp(v / 14));   // night-blue to a glowing horizon
    const md = Math.hypot(u - 5, v - 5.2);
    c = mixc(c, mixc(p[2], [246, 240, 228], 0.5), Math.exp(-Math.max(0, md - 2.7) * 1.3) * (0.5 + 0.1 * Math.sin(f * T2)));   // halo, breathing
    const mc = moon(p, u, v, 5, 5.2, 2.7); if (mc) c = mc;
    const [ox] = loopOff(f, 0), cl = fbm((u - f * 10) * 0.35, v * 1.6, 5);   // cloud wisps
    if (v > 3 && v < 8.5 && Math.abs(((v * 2.2 + cl * 1.5) % 1) - 0.5) < 0.07) c = mixc(c, mixc(p[0], p[1], 0.3), clamp((cl - 0.5) * 5) * 0.6);   // thin wisps
    const ink = mixc(p[0], [0, 0, 0], 0.75);
    const gate = (uu, vv) => { const tp = 8.65 - 0.3 * Math.pow((uu - 5) / 3.9, 4); return (vv > tp && vv < 9.2 && Math.abs(uu - 5) < 3.9) || (vv > 9.85 && vv < 10.25 && Math.abs(uu - 5) < 3.2) ||
        (Math.abs(Math.abs(uu - 5) - 2.35) < 0.3 + (vv - 9) * 0.02 && vv > 9 && vv < 16) || (Math.abs(uu - 5) < 0.22 && vv > 9 && vv < 9.9); };
    const top = 8.65 - 0.3 * Math.pow((u - 5) / 3.9, 4);
    if ((v > top && v < 9.2 && Math.abs(u - 5) < 3.9) || (v > 9.85 && v < 10.25 && Math.abs(u - 5) < 3.2) ||
        (Math.abs(Math.abs(u - 5) - 2.35) < 0.3 + (v - 9) * 0.02 && v > 9 && v < 16) || (Math.abs(u - 5) < 0.22 && v > 9 && v < 9.9)) c = gate(u - 0.14, v - 0.1) ? ink : mixc(ink, p[2], 0.55);   // rim light from the moon
    const ry = 10.75 + 0.3 * Math.sin(Math.PI * clamp((u - 2.65) / 4.7));   // the sacred rope sagging between the posts, paper streamers below
    if (Math.abs(u - 5) < 2.1 && Math.abs(v - ry) < 0.13) c = ((u * 3 + v) % 1 < 0.5) ? hex('#C9A46A') : hex('#8A6A3A');
    for (const sx of [3.6, 5, 6.4]) if (Math.abs(u - sx) < 0.16 && v > ry + 0.1 && v < ry + 0.95 && (Math.floor((v - ry) * 4) % 2 === 0 ? u < sx + 0.02 : u > sx - 0.02)) c = hex('#F4F1E8');
    if (v > 14.6 + 0.6 * fbm(u * 0.5, 3, 8)) c = ink;   // the hill
    for (let i = 0; i < 12; i++) {   // petals
      const px = ((hash(i, 1, 7) * 12 + f * 12 * (1 + (i % 2))) % 12) - 1, py = ((hash(i, 2, 7) * 17 + f * 17) % 17) - 0.5;
      const [x, y] = rot(u, v, px, py, f * T2 * (i % 2 ? 1 : -1) + i), e = Math.pow((x - px) / 0.26, 2) + Math.pow((y - py) / 0.14, 2);
      if (e < 1) c = mixc(p[2], p[3], 0.4 + 0.4 * (1 - e));
    }
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.8) * 1.2 },
  // Kintsugi: white marble broken and mended with glowing metal veins, a ring at the heart where they meet.
  kintsugi: { cat: 'art', art(p, u, v, f = 0) {
    const vein = Math.abs(fbm(u * 0.5, v * 0.5, 31) - 0.5), grey = Math.abs(fbm(u * 1.4 + 3, v * 0.9, 32) - 0.5);
    let c = mixc([246, 246, 250], [150, 150, 162], shape(grey, 0.02) * 0.35);   // marble with soft grey veining
    c = mixc(c, [205, 205, 214], clamp(fbm(u * 0.3, v * 0.3, 33) - 0.45));
    const dc = Math.hypot(u - 5, v - 8), pulse = 0.55 + 0.45 * Math.sin(dc * 1.4 - f * T2);
    const crack = Math.max(shape(vein, 0.011 + 0.012 * clamp(1 - dc / 6)), shape(Math.abs(fbm(u * 0.9 + 7, v * 0.8, 35) - 0.5), 0.007)), ray = Math.abs(Math.sin(Math.atan2(v - 8, u - 5) * 3.5 + fbm(u, v, 34) * 2));
    const cr = Math.max(crack, shape(ray, 0.035) * clamp(1 - dc / 4));
    if (cr > 0.3) c = mixc(mixc(p[1], p[2], 0.4 + 0.6 * pulse), p[3], (cr - 0.3) * pulse * 0.6);
    else if (cr > 0.02) c = mixc(c, mixc(p[1], [70, 70, 80], 0.5), cr * 1.6);
    c = mixc(c, p[2], Math.exp(-dc * 0.9) * 0.35 * pulse);   // warm light from the heart   // dark lip of the crack
    if (Math.abs(dc - 1.25) < 0.16) c = mixc(p[2], p[3], 0.3 + 0.4 * pulse);   // the ring
    const oa = f * T2, dot = Math.hypot(u - 5 - Math.cos(oa) * 1.25, v - 8 - Math.sin(oa) * 1.25);
    if (dot < 0.32) c = mixc(p[3], [255, 255, 255], 0.6);
    return c; }, glow: (p, u, v, c) => { const k = clamp(1 - Math.abs(c[0] - c[2]) / 255); return k > 0.9 ? 0 : clamp((c[0] + c[1] + c[2]) / 765 - 0.35) * 1.2; } },
  // Celestial: a tarot card of the night sky, ornate frame, full moon, hanging charms, scalloped clouds.
  celestial: { cat: 'art', art(p, u, v, f = 0) {
    let c = mixc(mixc(p[0], p[1], 0.35), mixc(p[0], [0, 0, 0], 0.4), clamp(Math.abs(v - 8) / 9));
    c = mixc(c, p[2], clamp((fbm(u * 0.5, v * 0.4 - f * 0.6, 43) - 0.55) * 2.2) * 0.3);   // a faint nebula drifting
    const ink = mixc(mixc(p[3], [255, 255, 255], 0.3), G[2], 0.45);
    for (let i = 0; i < 22; i++) {   // twinkling stars
      const sx = 1 + hash(i, 1, 9) * 8, sy = 1.2 + hash(i, 2, 9) * 11, tw = 0.5 + 0.5 * Math.sin((f + hash(i, 3, 9)) * T2);
      const d = Math.abs(u - sx) + Math.abs(v - sy) * 1.0; if (d < 0.14 + 0.12 * tw) c = mixc(c, ink, 0.6 + 0.4 * tw);
    }
    const ex = Math.min(u, 10 - u), ey = Math.min(v, 16 - v), e = Math.min(ex, ey);   // the frame
    if (Math.abs(e - 0.55) < 0.07 || Math.abs(e - 0.85) < 0.05) c = ink;
    if (Math.abs(ex - 0.7) + Math.abs(ey - 0.7) < 0.42 && ex < 1.2 && ey < 1.2) c = ink;   // corner diamonds
    const md = Math.hypot(u - 5, v - 4.3);
    c = mixc(c, p[2], Math.exp(-Math.max(0, md - 1.7) * 1.4) * (0.35 + 0.25 * Math.sin(f * T2)));   // the moon's glow pulses
    const mc = moon(p, u, v, 5, 4.3, 1.7); if (mc) c = mc;
    for (const [sx, k] of [[2.2, 1], [7.8, -1]]) { const d1 = Math.hypot(u - sx, v - 4.3), d2 = Math.hypot(u - sx - 0.3 * k, v - 4.2); if (d1 < 0.6 && d2 > 0.5) c = ink; }   // crescents
    if (Math.abs(u - 5) < 0.05 && v > 6 && v < 10.4) c = ink;   // the charm chain
    for (const [cy, rr] of [[6.6, 0.32], [7.8, 0.45], [9.1, 0.32], [10.5, 0.22]]) if (Math.abs(u - 5) + Math.abs(v - cy) * 0.8 < rr) c = mixc(ink, p[2], 0.3);
    const sc = 13.3 - 0.35 * Math.abs(Math.sin((u + f * 2.5) * 1.6));   // scalloped clouds
    if (v > sc && e > 0.85) { c = mixc(p[1], ink, clamp(0.55 - (v - sc) * 0.15)); if (v - sc < 0.12) c = ink;
      if (Math.abs(Math.hypot(((u + f * 2.5) % 1.96) - 0.98, v - 14.6) - 0.5) < 0.05) c = ink; }   // swirls
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.9) * 1.0 },
  // Cloud Kitty: a black cat sitting in a soft sky, tail swaying, blinking, little hearts floating up.
  kitty: { cat: 'art', art(p, u, v, f = 0) {
    let c = mixc(mixc(p[2], p[3], 0.55), mixc(p[3], [255, 255, 255], 0.6), clamp(v / 14));
    const cl = fbm((u + f * 10) * 0.3, v * 0.55, 51);   // clouds drifting
    c = mixc(c, [255, 255, 255], clamp((cl - 0.5) * 5) * clamp(1 - v / 10) * 0.9);
    for (let i = 0; i < 5; i++) {   // hearts rising
      const hx = 1.5 + hash(i, 1, 5) * 7, hy = 15 - ((hash(i, 2, 5) + f) % 1) * 13, x = (u - hx) / 0.42, y = -(v - hy) / 0.42 + 0.2, q = x * x + y * y - 1;
      if (q * q * q - x * x * y * y * y <= 0) c = mixc(p[1], p[2], 0.3);
    }
    const ink = mixc(p[0], [0, 0, 0], 0.8);
    let cat = Math.pow((u - 5) / 1.65, 2) + Math.pow((v - 13.4) / 2, 2) < 1 || Math.hypot(u - 5, v - 10.5) < 1.2 || v > 15.2 && Math.abs(u - 5) < 1.8;
    for (const sx of [-1, 1]) { const ex = u - (5 + sx * 0.72), ey = v - 9.6; if (ey < 0.1 && ey > -0.95 && Math.abs(ex + sx * 0.12) < (ey + 0.95) * 0.5) cat = true; }   // ears
    const sway = Math.sin(f * T2) * 0.5;
    for (let t = 0; t <= 1; t += 0.05) { const tx = 6.3 + 1.7 * t + sway * t * t, ty = 15 - 3 * t * t; if (Math.hypot(u - tx, v - ty) < 0.26 + 0.04 * (1 - t)) cat = true; }   // tail
    if (cat) {
      c = ink;
      const blink = Math.abs(f - 0.5) < 0.06;
      for (const sx of [-1, 1]) { const ex = (u - (5 + sx * 0.45)) / 0.28, ey = (v - 10.45) / (blink ? 0.05 : 0.22); if (ex * ex + ey * ey < 1) c = hex('#FFE14A'); }
    }
    return c; }, glow: () => 0 },
  // ---------------- miner
  ores: { cat: 'miner', art(p, u, v, f = 0) {
    const stone = mixc([40, 40, 46], [92, 92, 100], fbm(u * 0.9, v * 0.9, 11));
    const vein = fbm(u * 0.7 + 30, v * 0.7, 21), spot = hash(Math.floor(u * 3), Math.floor(v * 3), 5);
    if (vein > 0.58 && spot > 0.35) return mixc(p[2], p[3], spot - 0.35);
    return stone; }, glow: (p, u, v, c) => clamp(Math.max(c[0], c[1], c[2]) / 255 - 0.6) * 2 },
  pickaxe: { cat: 'miner', art(p, u, v, f = 0) {
    const [x, y] = rot(u, v, 5, 8, -0.6);
    const head = distLine(x, y, [[1.6, 5.4], [3.5, 3.8], [5, 3.4], [6.5, 3.8], [8.4, 5.4]]), handle = Math.max(Math.abs(x - 5) - 0.38, Math.abs(y - 8.6) - 5);
    let c = bg(this.p, u, v, 1, f);
    if (handle < 0) c = mixc([110, 70, 30], [160, 110, 50], 0.5);
    return mixc(c, mixc(p[2], p[3], 0.4), shape(head, 0.5)); }, glow: () => 0 },
  // ---------------- styles
  galaxy: { cat: 'style', art(p, u, v, f = 0) {
    const [ox, oy] = loopOff(f, 0.8), n = fbm(u * 0.5 + ox, v * 0.5 + oy, 31), swirl = fbm(u * 0.3 + Math.sin(v * 0.4) - ox * 0.5, v * 0.3 + oy * 0.5, 41);
    let c = mixc(p[0], p[1], clamp(n * swirl * 2.2 - 0.35));
    c = mixc(c, p[2], clamp(swirl * 1.8 - 1.0));
    if (hash(Math.floor(u * 6), Math.floor(v * 6), 9) > 0.975) c = p[3];
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.5) * 1.5 },
  camo: { cat: 'style', art(p, u, v, f = 0) {
    const [ox, oy] = loopOff(f, 0.35), n = fbm(u * 0.45 + ox, v * 0.45 + oy, 51), m = fbm(u * 0.45 + 9 - ox, v * 0.45, 61);
    return n > 0.58 ? p[2] : m > 0.55 ? p[1] : n < 0.38 ? p[0] : mixc(p[0], p[1], 0.5); }, glow: () => 0 },
  waves: { cat: 'style', art(p, u, v, f = 0) {
    const w = Math.sin(u * 1.4 + v * 0.3 - f * T2) * 0.6 + v * 1.1 + f * 1.6, band = (w % 1.6) / 1.6;
    return mixc(mixc(p[0], p[1], v / 16), p[2], smooth(0.7, 0.95, band) * (1 - smooth(0.95, 1, band))); }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.45) },
  flames: { cat: 'style', art(p, u, v, f = 0) {
    const [ox, oy] = loopOff(f, 1.2), n = fbm(u * 0.8 + ox, v * 0.5 + 3 + oy, 71), h = clamp((16 - v) / 16 * 1.4 - n * 0.9 + 0.1);
    return h > 0.62 ? p[0] : mixc(p[3], mixc(p[2], p[1], clamp(h * 2)), clamp(h * 1.6)); }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.35) * 1.4 },
  hex: { cat: 'style', art(p, u, v, f = 0) {
    const s = 1.2, q = (u * 0.577 - v / 3) / s * 2, r = v / 3 * 2 / s;
    const x = q, z = r, y = -x - z;
    let rx = Math.round(x), ry = Math.round(y), rz = Math.round(z);
    const dx = Math.abs(rx - x), dy = Math.abs(ry - y), dz = Math.abs(rz - z);
    const edge = Math.max(dx, dy, dz) > 0.42;
    const pulse = 0.5 + 0.5 * Math.sin(Math.hypot(u - 5, v - 8) * 0.9 - f * T2);
    return edge ? mixc(p[1], p[2], 0.4 + 0.6 * pulse) : mixc(p[0], p[1], hash(rx, rz, 3) * 0.8 * (0.7 + 0.3 * pulse)); }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.45) * 1.5 },
  circuit: { cat: 'style', art(p, u, v, f = 0) {
    const cx = Math.floor(u), cy = Math.floor(v), fx = u - cx, fy = v - cy, hsh = hash(cx, cy, 13);
    const lineH = hsh > 0.5 && Math.abs(fy - 0.5) < 0.07, lineV = hsh < 0.6 && Math.abs(fx - 0.5) < 0.07;
    const pad = Math.hypot(fx - 0.5, fy - 0.5) < 0.18 && hsh > 0.8;
    const flow = 0.45 + 0.55 * Math.max(0, Math.sin((u + v) * 0.9 - f * T2 * 2));
    return pad ? p[3] : lineH || lineV ? mixc(p[1], p[2], flow) : mixc(p[0], p[1], 0.25); }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.4) * 1.8 },
  aurora: { cat: 'style', art(p, u, v, f = 0) {
    let c = p[0];
    for (let k = 0; k < 3; k++) { const y = 4 + k * 3 + Math.sin(u * 0.8 + k * 2 + f * T2) * 1.2 + fbm(u * 0.4, k, 81) * 1.5, d = Math.abs(v - y);
      c = mixc(c, k % 2 ? p[2] : p[1], Math.exp(-d * d * 0.8) * 0.9); }
    if (hash(Math.floor(u * 5), Math.floor(v * 5), 4) > 0.985) c = p[3];
    return c; }, glow: (p, u, v, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.4) * 1.4 },
};

// which colourways each motif comes in (five each, picked to suit it)
const WAYS = {
  web: ['shadow', 'royal', 'toxic', 'crimson', 'ice'], chains: ['shadow', 'gold', 'crimson', 'ocean', 'royal'],
  spider: ['crimson', 'toxic', 'royal', 'shadow', 'sunset'], beartrap: ['shadow', 'crimson', 'gold', 'ice', 'toxic'],
  swords: ['crimson', 'ice', 'gold', 'royal', 'emerald', 'shadow'], centurion: ['gold'], ceo: ['gold'], planet: ['royal', 'ocean', 'crimson', 'emerald', 'gold'], oni: ['crimson', 'royal', 'ocean', 'shadow', 'emerald'], wolfmoon: ['ocean', 'royal', 'shadow', 'crimson', 'emerald'], reaper: ['shadow', 'crimson', 'emerald', 'royal', 'ice'], tide: ['ocean', 'ice', 'emerald', 'royal', 'shadow'], skull: ['crimson', 'shadow', 'toxic', 'royal', 'ice'],
  crystal: ['rose', 'royal', 'ocean', 'crimson', 'emerald'], pearl: ['emerald', 'royal', 'ocean', 'rose', 'shadow'],
  totem: ['gold', 'emerald', 'crimson', 'ice', 'royal'], shield: ['crimson', 'ocean', 'gold', 'shadow', 'emerald'],
  bricks: ['crimson', 'sunset', 'shadow', 'ice', 'emerald'], blueprint: ['ocean', 'ice', 'royal', 'emerald', 'shadow'],
  hammer: ['gold', 'shadow', 'crimson', 'ocean', 'emerald'], xp: ['toxic', 'emerald', 'gold', 'ocean', 'royal'],
gears: ['gold', 'shadow', 'ocean', 'crimson', 'emerald'],
  emeralds: ['emerald', 'ocean', 'royal', 'rose', 'gold'], ores: ['ice', 'emerald', 'gold', 'crimson', 'ocean'],
  pickaxe: ['ice', 'gold', 'emerald', 'royal', 'crimson'], galaxy: ['royal', 'ocean', 'rose', 'crimson', 'emerald'],
  camo: ['emerald', 'shadow', 'sunset', 'ocean', 'rose'], waves: ['ocean', 'sunset', 'royal', 'emerald', 'rose'],
  flames: ['sunset', 'ocean', 'toxic', 'royal', 'crimson'], hex: ['ocean', 'crimson', 'toxic', 'royal', 'gold'],
  circuit: ['toxic', 'ocean', 'crimson', 'royal', 'gold'], aurora: ['emerald', 'royal', 'ocean', 'rose', 'sunset'],
  jackpot: ['gold', 'crimson', 'royal', 'emerald', 'ocean'], dice: ['crimson', 'royal', 'gold', 'ice', 'emerald'],
  cards: ['crimson', 'shadow', 'royal', 'gold', 'emerald'], chips: ['crimson', 'gold', 'royal', 'emerald', 'ocean'],
  cash: ['emerald', 'gold', 'shadow', 'royal', 'crimson'], ruin: ['gold', 'crimson', 'ocean', 'emerald', 'royal'],
  carbon: ['shadow', 'crimson', 'ocean', 'gold', 'emerald', 'royal', 'toxic', 'rose'],
  coderain: ['crimson', 'emerald', 'ocean', 'royal', 'gold', 'ice', 'sunset', 'toxic', 'rose', 'shadow'],
  glitchking: ['shadow', 'crimson', 'royal', 'ocean', 'toxic'], toriimoon: ['crimson', 'ocean', 'royal', 'rose', 'gold'],
  kintsugi: ['gold', 'ice', 'rose', 'emerald', 'royal'], celestial: ['ocean', 'royal', 'crimson', 'emerald', 'shadow'],
  kitty: ['rose', 'ocean', 'sunset', 'royal', 'emerald'],
};

// shared with scripts/make-legacy-capes.js (requiring this file draws nothing)
module.exports = { PALETTES, P, bg, moon, shape, sdCircle, rot, T2, loopOff, G, mulc, sdRBox, isWarm, orbitPlanet, moonWolf, tide };
if (require.main === module) {
const out = path.join(__dirname, '..', 'assets', 'capes');
const FRAMES = 8;   // a seamless loop, 8 frames at 6x (384x192)
const ids = [];
const NAMES = {"web": "Spider Web", "chains": "Chains", "spider": "Spider", "beartrap": "Bear Trap", "skull": "Skull", "crystal": "End Crystal", "pearl": "Ender Pearl", "totem": "Totem", "shield": "Shield", "bricks": "Bricks", "blueprint": "Blueprint", "hammer": "Hammer", "xp": "XP Orbs", "jackpot": "Jackpot", "dice": "High Roller", "cards": "Ace of Spades", "chips": "Casino Chips", "cash": "Money Rain", "centurion": "Centurion", "planet": "Orbit Planet", "phoenix": "Phoenix", "oni": "Oni", "wolfmoon": "Moon Wolf", "reaper": "Reaper", "tide": "Tide", "ceo": "CEO", "ruin": "Ruin", "carbon": "Carbon", "coderain": "Code Rain", "glitchking": "Glitch King", "toriimoon": "Torii Moon", "kintsugi": "Kintsugi", "celestial": "Celestial", "kitty": "Cloud Kitty", "gears": "Gears", "emeralds": "Emeralds", "ores": "Ore Vein", "pickaxe": "Pickaxe", "galaxy": "Galaxy", "camo": "Camo", "waves": "Waves", "flames": "Inferno", "hex": "Hex Grid", "circuit": "Circuit", "aurora": "Aurora", "swords": "Blade"};
const cap = w => w[0].toUpperCase() + w.slice(1);
// ONLY=swords,toriimoon,... limits the run (and pack.txt) to those motifs: the rest are left out of the pack.
const ONLY = process.env.ONLY ? new Set(process.env.ONLY.split(',')) : null;
for (const [motif, m] of Object.entries(MOTIFS)) for (const pal of (WAYS[motif] || [])) {   // no colourways = retired (Phoenix)
  if (ONLY && !ONLY.has(motif)) continue;
  const p = P(pal), id = `pack-${motif}-${pal}`;
  const cape = { inner: PALETTES[pal][0], trim: CLEAN ? ['#202026', '#0A0A0D'] : [PALETTES[pal][2], PALETTES[pal][0]], shadow: PALETTES[pal][0], p,
    art(u, v, f) {
      const c = m.art.call({ p }, p, u, v, f);
      // a premium light sweep crossing the cape once per loop
      const band = (u * 0.55 + v * 0.45) - (f * 22 - 5), sweep = m.hd ? 0 : Math.exp(-band * band * 0.6) * 0.15;
      return c.map(x => x + (255 - x) * sweep);
    },
    glow(u, v, f, c) { return CLEAN ? 0 : (m.glow ? m.glow(p, u, v, c) : 0) * (0.7 + 0.3 * Math.sin(f * T2)); } };
  const n = m.hd ? 12 : FRAMES, still = m.hd ? 16 : 8, step = m.hd ? 12 : 6;   // hd motifs: twice the detail, 12 frames
  for (const old of fs.readdirSync(out)) if (old.startsWith(id + '_')) fs.unlinkSync(path.join(out, old));
  const face = PIXEL ? pixelFace(cape, still, 0) : renderFace(cape, still, 0);
  fs.writeFileSync(path.join(out, id + '.png'), draw(cape, still, 0, false, face));   // the still (Wardrobe picture, Lite mode)
  for (let i = 0; i < n; i++) {
    const fr = PIXEL ? pixelFace(cape, step, i / n) : renderFace(cape, step, i / n);
    fs.writeFileSync(path.join(out, `${id}_${i}.png`), draw(cape, step, i / n, false, fr));
  }
  ids.push(id + ' ' + n + ' ' + (m.cat === 'reward' || m.cat === 'staff' ? NAMES[motif] : cap(pal) + ' ' + NAMES[motif]));   // id, frames, display name
}
fs.writeFileSync(path.join(out, 'pack.txt'), ids.join('\n') + '\n');
console.log(ids.length + ' capes');
}
