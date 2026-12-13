'use strict';
// Orbit's Christmas capes, in the house style of the best pack capes (Serpent Blade, Torii Moon): a deep dark field,
// one hero object with real lighting (bevel normals, diffuse + specular, rim light, contact shadow), a few quiet
// particles. Palette: night navy, pine, brushed gold, snow, and the soft friendly red (winter only).
// Writes assets/capes/pack-xmas-<motif>.png (+ _0.._11 frames) and APPENDS new ids to assets/capes/pack.txt
// (the game stores a cape by its index, so lines are only ever added at the end; existing ones are kept).
// Run: node scripts/make-xmas-capes.js     (ONLY=tree,ornament to redo some)
const fs = require('fs');
const path = require('path');
const { renderFace, draw, hex, mixc, clamp, fbm, hash } = require('./make-hd-capes');

const T2 = Math.PI * 2;
const C = {
  ink: hex('#07090F'), night: hex('#0C1222'), navy: hex('#172238'), pine: hex('#2C5A42'), pineD: hex('#122A1E'), pineL: hex('#5E9A76'),
  gold: hex('#D9B46A'), goldD: hex('#6E5226'), goldL: hex('#FFF0C8'), snow: hex('#F2F5F8'), ice: hex('#A9C6DC'),
  red: hex('#C9625E'), redD: hex('#5E2224'), redL: hex('#F2B0A8'), cream: hex('#F1E3C8'), ginger: hex('#B6733F'), gingerD: hex('#5A3018'), choc: hex('#24150E'),
};
const sm = (a, b, x) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };
const add = (c, k, col) => c.map((x, i) => Math.min(255, x + col[i] * k));
const mul = (c, k) => c.map(x => clamp(x * k, 0, 255));
// Light from the upper left, a little in front. v grows downward, so "up" is -y.
const L = (() => { const l = [-0.5, -0.62, 0.6], n = Math.hypot(...l); return l.map(x => x / n); })();
/** Shade a surface colour with normal n: soft diffuse, specular, a cool rim on the edge away from the light. */
function lit(base, n, spec = 0.5, shin = 30, rim = 0.25) {
  const nd = Math.max(0, n[0] * L[0] + n[1] * L[1] + n[2] * L[2]);
  const h = [L[0], L[1], L[2] + 1], hn = Math.hypot(...h), sp = Math.pow(Math.max(0, (n[0] * h[0] + n[1] * h[1] + n[2] * h[2]) / hn), shin) * spec;
  const r = Math.pow(1 - Math.max(0, n[2]), 3) * rim * Math.max(0, n[0] * 0.7 + n[1] * 0.3 + 0.2);
  let c = mul(base, 0.28 + 0.9 * nd);
  c = add(c, sp, [255, 250, 240]);
  return add(c, r, [150, 180, 220]);
}
/** Normal of a bevelled shape from its signed distance (negative inside): flat top, rounded edge of width w. */
function bevel(sdf, u, v, w) {
  const e = 0.02, hgt = (a, b) => { const d = sdf(a, b); return d >= 0 ? 0 : Math.sqrt(1 - Math.pow(1 - Math.min(1, -d / w), 2)); };
  const h0 = hgt(u, v), dx = (hgt(u + e, v) - hgt(u - e, v)) / (2 * e), dy = (hgt(u, v + e) - hgt(u, v - e)) / (2 * e);
  const n = [-dx * w * 0.6, -dy * w * 0.6, 1], m = Math.hypot(...n);
  return { inside: sdf(u, v) < 0, n: n.map(x => x / m), h: h0 };
}
const sphereN = (u, v, cx, cy, r) => { const x = (u - cx) / r, y = (v - cy) / r, q = x * x + y * y; return q >= 1 ? null : [x, y, Math.sqrt(1 - q)]; };
const darkField = (u, v, glowCol = C.navy, cx = 5, cy = 7, k = 0.55) => mixc(C.ink, glowCol, Math.exp(-Math.hypot((u - cx) / 5.5, (v - cy) / 7.5) * 1.6) * k + 0.04);
const snow = (c, u, v, f, n = 16, size = 0.1, a = 0.75) => {
  for (let i = 0; i < n; i++) {
    const sp = 0.6 + hash(i, 3, 41) * 0.7, x = hash(i, 1, 41) * 10 + Math.sin(f * T2 + i) * 0.25, y = ((hash(i, 2, 41) * 17 + f * 17 * sp) % 17) - 0.5;
    const s = size * (0.5 + hash(i, 4, 41)), d = Math.hypot(u - x, v - y);
    if (d < s * 2.2) c = mixc(c, C.snow, clamp(1 - d / (s * 1.5)) * a * (0.5 + hash(i, 5, 41) * 0.5));
  }
  return c;
};
const sdBox = (u, v, cx, cy, hw, hh, r = 0) => { const qx = Math.abs(u - cx) - hw + r, qy = Math.abs(v - cy) - hh + r; return Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - r; };
const sdSeg = (u, v, ax, ay, bx, by) => { const px = u - ax, py = v - ay, dx = bx - ax, dy = by - ay, t = clamp((px * dx + py * dy) / (dx * dx + dy * dy + 1e-9)); return Math.hypot(px - dx * t, py - dy * t); };
const star5sd = (u, v, cx, cy, R, r, rot = -Math.PI / 2) => {   // signed distance-ish to a 5-point star
  let a = Math.atan2(v - cy, u - cx) - rot; const d = Math.hypot(u - cx, v - cy), seg = T2 / 10;
  a = ((a % (seg * 2)) + seg * 2) % (seg * 2); const t = Math.abs(a - seg) / seg;   // 0 at a tip, 1 between
  return d - (R * (1 - t) + r * t);
};
// A brushed gold surface for a normal: metal = dark base, bright specular, warm.
const goldAt = (n, f = 0) => lit(mixc(C.goldD, C.gold, 0.55), n, 1.1, 22, 0.15);

const MOTIFS = {
  // a lit pine on a dark field: shaded tiers with needle texture, snow on the edges, warm bulbs that glow in turn,
  // a bevelled gold star and two wrapped gifts at the foot
  tree: { name: 'Christmas Tree', art(u, v, f) {
    let c = darkField(u, v, mixc(C.navy, C.pineD, 0.4), 5, 7.5, 0.7);
    c = mixc(c, C.gold, Math.exp(-Math.hypot(u - 5, v - 2.3) * 1.3) * 0.22);
    // tiers
    for (let tier = 3; tier >= 0; tier--) {
      const top = 2.9 + tier * 2.2, bot = top + 3.3, half = 1.15 + tier * 0.72;
      if (v > top - 0.1 && v < bot) {
        const k = (v - top) / (bot - top), wv = half * k + Math.sin(u * 7 + tier) * 0.06 * k;
        const dx = (u - 5) / Math.max(0.05, wv);
        if (Math.abs(dx) < 1) {
          const nx = dx * 0.75, ny = -0.35 + k * 0.5, n = [nx, ny, Math.sqrt(Math.max(0.05, 1 - nx * nx - ny * ny * 0.4))], m = Math.hypot(...n);
          const needle = 0.85 + 0.3 * fbm(u * 6 + tier, v * 6, 7) + 0.12 * Math.sin((u - 5) * 22 + v * 9);
          c = lit(mul(mixc(C.pineD, C.pine, 0.55 + 0.45 * k), needle), n.map(x => x / m), 0.12, 12, 0.3);
          if (bot - v < 0.42 + Math.sin(u * 5) * 0.08) c = lit(C.snow, [nx * 0.5, -0.6, 0.6], 0.3, 18, 0.15);   // snow lip
          c = mul(c, 1 - 0.35 * sm(0.75, 1, Math.abs(dx)) * (bot - v < 0.42 ? 0 : 1));
        }
      }
    }
    if (Math.abs(u - 5) < 0.42 && v > 12.4 && v < 13.4) c = lit(C.gingerD, [(u - 5) * 1.6, 0, 0.8], 0.1, 10);
    // gifts
    const gifts = [[3.55, 13.3, 0.95, 0.75, C.red, C.gold], [6.45, 13.5, 0.8, 0.55, C.pine, C.redL]];
    for (const [gx, gy, hw, hh, col, rib] of gifts) {
      const b = bevel((a, bb) => sdBox(a, bb, gx, gy, hw, hh, 0.1), u, v, 0.18);
      if (b.inside) { c = lit(col, b.n, 0.35, 24); if (Math.abs(u - gx) < 0.12 || Math.abs(v - gy) < 0.1) c = lit(rib, b.n, 0.9, 30); }
    }
    for (const sx of [-1, 1]) { const d = Math.hypot((u - 3.55 - sx * 0.32) / 1.4, v - (13.3 - 0.95)); if (d < 0.26 && d > 0.1) c = lit(C.gold, [sx * 0.4, -0.5, 0.75], 0.9, 30); }
    // bulbs
    for (let i = 0; i < 18; i++) {
      const t = (i + 0.5) / 18, tier = Math.floor(t * 4), kk = (t * 4) % 1, top = 2.9 + tier * 2.2, vv = top + 1 + kk * 2.1, half = (1.15 + tier * 0.72) * ((vv - top) / 3.3);
      const uu = 5 + (i % 2 ? 1 : -1) * half * (0.25 + 0.6 * hash(i, 9, 3));
      const on = 0.35 + 0.65 * Math.pow(Math.max(0, Math.sin((f + hash(i, 4, 3)) * T2 * 2)), 2), col = [C.redL, C.goldL, hex('#CFE4F5')][i % 3];
      const s = sphereN(u, v, uu, vv, 0.2);
      if (s) c = add(lit(mul(col, 0.6 + 0.4 * on), s, 0.9, 40), on * 0.6, col);
      else c = add(c, Math.exp(-Math.hypot(u - uu, v - vv) * 5) * 0.7 * on, col);
    }
    // star
    const st = bevel((a, b) => star5sd(a, b, 5, 2.2, 1.05, 0.45), u, v, 0.26), pulse = 0.8 + 0.2 * Math.sin(f * T2);
    if (st.inside) c = add(goldAt(st.n), 0.15 * pulse, C.goldL);
    else c = add(c, Math.exp(-Math.hypot(u - 5, v - 2.3) * 2.6) * 0.35 * pulse, C.goldL);
    if (v > 14.05 + Math.sin(u * 0.8) * 0.15) c = mixc(lit(C.snow, [0, -0.7, 0.7], 0.2, 10), C.ink, sm(14.3, 16, v) * 0.55);
    return snow(c, u, v, f, 12, 0.08, 0.6); }, glow: (u, v, f, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.82) * 1.6 },

  // one glossy candy cane laid diagonally: a real cylinder with its stripes wrapping round, a sprig of pine and a bow at the neck
  candycane: { name: 'Candy Cane', art(u, v, f) {
    let c = darkField(u, v, C.navy, 5, 8, 0.7);
    const R = 0.82, hx = 6.0, hy = 3.9, hr = 1.65;   // shaft from the hook down to bottom left
    const ax = hx - hr, ay = hy, bx = 2.6, by = 14.2;
    let d = sdSeg(u, v, ax, ay, bx, by), along = 0, across = 0;
    const tx = bx - ax, ty = by - ay, tl = Math.hypot(tx, ty);
    { const t = clamp(((u - ax) * tx + (v - ay) * ty) / (tl * tl)); along = t * tl + Math.PI * hr; across = ((u - ax) * ty - (v - ay) * tx) / tl; }
    const dh = Math.abs(Math.hypot(u - hx, v - hy) - hr);   // the hook: upper half circle
    if (v < hy && dh < d) { d = dh; const ang = Math.atan2(v - hy, u - hx); along = (Math.PI + ang) * hr; across = Math.hypot(u - hx, v - hy) - hr; }
    if (d < R) {
      const x = across / R, nz = Math.sqrt(Math.max(0, 1 - x * x));
      const wrap = (along * 0.95 + Math.asin(clamp(x)) * 0.55 - f * 2.4) % 1.6, stripe = ((wrap + 1.6) % 1.6) < 0.55;
      const base = stripe ? C.red : mixc(C.snow, C.cream, 0.15);
      const nx = x * (ty / tl) * (v < hy ? 0 : 1) + (v < hy ? (u - hx) / Math.max(0.01, Math.hypot(u - hx, v - hy)) * x : 0), ny = x * (-tx / tl) * (v < hy ? 0 : 1) + (v < hy ? (v - hy) / Math.max(0.01, Math.hypot(u - hx, v - hy)) * x : 0);
      c = lit(base, [nx, ny, nz], 1.0, 50, 0.3);
      c = add(c, Math.pow(nz, 30) * 0.1, [255, 255, 255]);
    } else c = mixc(c, C.ink, clamp(1 - (d - R) / 0.5) * 0.6);   // contact shadow
    // a big satin bow tied where the hook meets the shaft
    const px = 4.05, py = 6.9;
    for (const sx of [-1, 1]) if (sdSeg(u, v, px, py + 0.3, px + sx * 0.75, py + 2.3) < 0.26 - (v - py) * 0.03) c = lit(mixc(C.pine, C.pineD, 0.2), [sx * 0.4, 0.1, 0.9], 0.6, 28);
    for (const sx of [-1, 1]) { const b = bevel((a, bb) => Math.hypot((a - px - sx * 0.95) / 1.05, (bb - py) / 0.6) - 1, u, v, 0.45); if (b.inside) { const fold = 0.85 + 0.2 * Math.sin((u - px) * 5 * sx + (v - py) * 3); c = lit(mul(C.pine, fold), b.n, 0.7, 28, 0.25); } }
    { const b = bevel((a, bb) => sdBox(a, bb, px, py, 0.3, 0.36, 0.14), u, v, 0.2); if (b.inside) c = lit(C.pineD, b.n, 0.6, 24); }
    return snow(c, u, v, f, 10, 0.07, 0.5); }, glow: () => 0 },

  // a baked gingerbread cookie on dark chocolate: domed dough with a darker baked rim, glossy piped icing, gumdrops
  gingerbread: { name: 'Gingerbread', art(u, v, f) {
    let c = darkField(u, v, hex('#2A3A52'), 5, 7.5, 0.85);
    const wave = Math.sin(f * T2) * 0.25;
    const body = (a, b) => {
      const head = Math.hypot(a - 5, b - 4.2) - 1.45;
      const torso = Math.hypot((a - 5) / 1.55, (b - 7.9) / 2.3) * 1.55 - 1.55;
      const armL = sdSeg(a, b, 3.6, 7.0, 1.8, 7.9) - 0.62, armR = sdSeg(a, b, 6.4, 7.0, 8.2, 6.6 - wave * 2) - 0.62;
      const legL = sdSeg(a, b, 4.2, 9.8, 3.2, 13.1) - 0.7, legR = sdSeg(a, b, 5.8, 9.8, 6.8, 13.1) - 0.7;
      return Math.min(head, torso, armL, armR, legL, legR);
    };
    const b = bevel(body, u, v, 0.55), d = body(u, v);
    if (d > -0.22 && d < 0 ) { const x = (d + 0.11) / 0.11; c = lit(C.snow, [b.n[0] * 0.6, b.n[1] * 0.6 - 0.2, Math.sqrt(Math.max(0, 1 - x * x)) + 0.25], 0.9, 40); }   // piped icing outline
    else if (b.inside) {
      const baked = sm(-0.5, 0, d);   // darker baked rim
      const dough = mul(mixc(C.ginger, C.gingerD, baked * 0.7), 0.9 + 0.2 * fbm(u * 5, v * 5, 9) - 0.06 * hash(Math.floor(u * 30), Math.floor(v * 30), 2));
      c = lit(dough, b.n, 0.12, 14, 0.15);
      const icing = (dd, w) => dd < w;
      const piped = (dd, w) => { if (!icing(dd, w)) return null; const x = dd / w; return lit(C.snow, [b.n[0] * 0.5, b.n[1] * 0.5 - 0.3 * (1 - x), Math.sqrt(1 - x * x) + 0.2], 0.9, 40); };
      const smile = Math.abs(Math.hypot(u - 5, v - 4.1) - 0.8); let p;
      if (v > 4.3 && (p = piped(smile, 0.1))) c = p;
      for (const sx of [-1, 1]) { const s = sphereN(u, v, 5 + sx * 0.5, 3.85, 0.19); if (s) c = lit(C.choc, s, 0.9, 40); }
      for (const [ax2, ay2, bx2, by2] of [[2.3, 7.2, 2.6, 8.6], [7.7, 6.0 - wave * 1.5, 7.5, 7.4 - wave * 1.5], [2.9, 12.3, 4.0, 12.5], [6.0, 12.5, 7.1, 12.3]]) {   // zigzag cuffs
        for (let k = 0; k < 4; k++) { const t0 = k / 4, t1 = (k + 1) / 4, o = k % 2 ? 0.18 : -0.18; if ((p = piped(sdSeg(u, v, ax2 + (bx2 - ax2) * t0 + o, ay2 + (by2 - ay2) * t0, ax2 + (bx2 - ax2) * t1 - o, ay2 + (by2 - ay2) * t1), 0.08))) c = p; }
      }
      for (const [gy, col] of [[7.3, C.red], [8.4, C.pineL], [9.5, C.red]]) { const s = sphereN(u, v, 5, gy, 0.3); if (s) c = lit(col, s, 1.0, 44, 0.3); }
    } else c = mixc(c, C.ink, clamp(1 - (d - 0.05) / 0.45) * 0.55 * (u > 5 ? 1 : 0.6));   // soft shadow under the cookie
    return c; }, glow: () => 0 },

  // a reindeer team and sleigh crossing a big winter moon, a gold trail of sparkles behind them
  sleigh: { name: 'Sleigh Ride', art(u, v, f) {
    let c = darkField(u, v, C.navy, 5.4, 5.2, 0.8);
    for (let i = 0; i < 22; i++) { const sx = hash(i, 1, 9) * 10, sy = hash(i, 2, 9) * 10; const tw = 0.5 + 0.5 * Math.sin((f + hash(i, 3, 9)) * T2); c = add(c, Math.exp(-Math.hypot(u - sx, v - sy) * 26) * (0.5 + 0.5 * tw), [230, 236, 255]); }
    const mx = 6.4, my = 4.6, mr = 1.9, s = sphereN(u, v, mx, my, mr);
    c = add(c, Math.exp(-Math.max(0, Math.hypot(u - mx, v - my) - mr) * 2.6) * 0.35, [170, 195, 230]);
    if (s) { const crater = sm(0.5, 0.62, fbm(u * 1.3 + 3, v * 1.3, 5)) * 0.18 + sm(0.62, 0.7, fbm(u * 3, v * 3, 6)) * 0.08;
      c = lit(mul(mixc(C.snow, C.ice, 0.25), 1 - crater), s, 0.05, 8, 0); c = add(c, 0.08, [255, 255, 255]); }
    const off = ((f * 14 + 5.0) % 14) - 3.5, y0 = 5.9 + Math.sin(f * T2) * 0.15, sil = hex('#05070C');
    const team = (a, b) => {
      let d = 9;
      for (let r = 0; r < 3; r++) {
        const rx = off + 4.7 - r * 1.45, ry = y0 - 0.55 + r * 0.22, gal = Math.sin(f * T2 * 6 + r * 1.3);
        d = Math.min(d, Math.hypot((a - rx) / 0.62, (b - ry) / 0.3) * 0.3 - 0.3, Math.hypot(a - rx - 0.66, b - ry + 0.36) - 0.2, sdSeg(a, b, rx + 0.45, ry - 0.1, rx + 0.62, ry - 0.36) - 0.1);
        d = Math.min(d, sdSeg(a, b, rx - 0.35, ry + 0.1, rx - 0.45 - gal * 0.25, ry + 0.7) - 0.06, sdSeg(a, b, rx + 0.35, ry + 0.1, rx + 0.45 + gal * 0.25, ry + 0.7) - 0.06);
        d = Math.min(d, sdSeg(a, b, rx + 0.62, ry - 0.5, rx + 0.45, ry - 1.0) - 0.04, sdSeg(a, b, rx + 0.5, ry - 0.8, rx + 0.85, ry - 0.95) - 0.035, sdSeg(a, b, rx + 0.74, ry - 0.5, rx + 0.95, ry - 0.9) - 0.035);
        if (r > 0) d = Math.min(d, sdSeg(a, b, rx + 0.6, ry - 0.05, rx + 0.85, ry - 0.2) - 0.02);
      }
      const sx0 = off + 0.55, sy0 = y0 + 0.35;
      d = Math.min(d, sdBox(a, b, sx0, sy0, 0.85, 0.42, 0.15), sdSeg(a, b, sx0 - 1.0, sy0 + 0.6, sx0 + 0.95, sy0 + 0.6) - 0.05, Math.abs(Math.hypot(a - sx0 - 0.98, b - sy0 + 0.28) - 0.3) - 0.05 + (a < sx0 + 0.95 ? 9 : 0),
        sdSeg(a, b, sx0 + 0.8, sy0 - 0.1, off + 1.75, y0 - 0.45) - 0.025, sdBox(a, b, sx0 - 0.35, sy0 - 0.55, 0.38, 0.2, 0.12));   // body, runner, curl, reins, sack
      return d;
    };
    const TS = 1.35, tcx = off + 2.6, tcy = y0; const td = team((u - tcx) / TS + tcx, (v - tcy) / TS + tcy) * TS;
    if (td < 0) c = sil; else if (td < 0.06 && s) c = mixc(sil, C.snow, td / 0.06);
    for (let i = 0; i < 18; i++) {
      const tx = off - 0.6 - i * 0.42, ty = y0 + 0.75 + Math.sin(i * 0.8 + f * T2) * 0.18 + i * 0.06, k = 1 - i / 18;
      c = add(c, Math.exp(-Math.hypot(u - (tcx + (tx - tcx) * 1.35), v - (tcy + (ty - tcy) * 1.35)) * (11 - 3 * Math.sin(i + f * T2 * 3))) * 1.1 * k, [255, 214, 140]);
    }
    const ridge = 13.1 + Math.sin(u * 1.1) * 0.5 + Math.sin(u * 2.7) * 0.2;
    if (v > ridge) { const n = [Math.cos(u * 1.1) * 0.4, -0.8, 0.5]; c = mixc(lit(C.snow, n.map(x => x / Math.hypot(...n)), 0.15, 10, 0.1), C.ink, sm(ridge + 0.4, 16, v) * 0.6);
      for (const hx of [2.3, 7.5]) { const hd = sdBox(u, v, hx, ridge + 0.75, 0.48, 0.45, 0.04); if (hd < 0) c = mixc(C.choc, C.gingerD, 0.3); if (sdBox(u, v, hx, ridge + 0.7, 0.13, 0.15) < 0) c = hex('#FFD487'); c = add(c, Math.exp(-Math.hypot(u - hx, v - ridge - 0.7) * 3) * 0.25, [255, 200, 120]); } }
    return c; }, glow: (u, v, f, c) => (c[0] > 230 && c[1] > 190 && c[2] < 170 ? 0.9 : 0) },

  // one big faceted ice crystal turning slowly in the dark, every arm bevelled and catching the light
  snowflake: { name: 'Snowflake', art(u, v, f) {
    let c = mixc(hex('#16263E'), C.ink, clamp(v / 16) * 0.8);
    const rot = f * T2 / 6;
    const flake = (a, b) => {
      const ang = Math.atan2(b - 7.6, a - 5) + rot, r = Math.hypot(a - 5, b - 7.6);
      const sec = ((ang % (Math.PI / 3)) + Math.PI / 3) % (Math.PI / 3) - Math.PI / 6, x = r * Math.cos(sec), y = Math.abs(r * Math.sin(sec));
      let d = Math.max(Math.abs(y) - 0.21 * (1 - x / 5), x - 3.9);
      for (const [bx, len] of [[1.25, 1.05], [2.15, 0.85], [2.95, 0.55]]) d = Math.min(d, sdSeg(x, y, bx, 0, bx + len * 0.8, len * 0.62) - 0.14);
      d = Math.min(d, Math.abs(Math.hypot(x, y) - 0.62) - 0.08, Math.abs(x - 4.0) + Math.abs(y) * 1.4 - 0.32, Math.hypot(x, y) - 0.25);
      return d;
    };
    const b = bevel(flake, u, v, 0.12);
    if (b.inside) {
      const facet = Math.sign(Math.sin((Math.atan2(v - 7.6, u - 5) + rot) * 6)) * 0.25;   // split each arm into two facets
      const n = [b.n[0] + facet * 0.3, b.n[1] - facet * 0.2, b.n[2]], m = Math.hypot(...n);
      c = lit(mixc(C.ice, C.snow, 0.35), n.map(x => x / m), 1.3, 40, 0.4);
      c = add(c, 0.25 * Math.pow(0.5 + 0.5 * Math.sin(Math.hypot(u - 5, v - 7.6) * 2.2 - f * T2), 6), [255, 255, 255]);   // a glint running out along the arms
    } else c = mixc(c, C.ink, clamp(1 - flake(u - 0.12, v - 0.18) / 0.3) * 0.0);
    return snow(c, u, v, f, 12, 0.07, 0.55); }, glow: (u, v, f, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.8) * 1.6 },

  // a glass bauble hanging in the dark: deep red lacquer with a window reflection, a gold band, a bevelled cap
  ornament: { name: 'Ornament', art(u, v, f) {
    let c = darkField(u, v, mixc(C.navy, C.redD, 0.45), 5, 9, 0.65);
    const sw = Math.sin(f * T2) * 0.06, cx = 5 + Math.sin(sw) * 3, cy = 9.2;
    if (sdSeg(u, v, 5, 0, cx, cy - 2.9) < 0.035) c = lit(C.gold, [0.5, 0, 0.8], 0.9, 20);
    const s = sphereN(u, v, cx, cy, 2.75);
    if (s) {
      let col = mixc(C.redD, C.red, 0.7);
      const band = Math.abs(s[1]) < 0.12;
      if (band) col = mixc(C.goldD, C.gold, 0.8);
      if (Math.abs(s[1]) < 0.12 && Math.abs(Math.sin(Math.atan2(s[0], s[2]) * 10)) < 0.35) col = C.goldL;
      if (Math.abs(Math.abs(s[1]) - 0.16) < 0.015) col = C.gold;
      c = lit(col, s, band ? 1.2 : 0.7, band ? 24 : 60, 0.35);
      const rx = -s[0], ry = -s[1];   // a soft window reflected in the glass
      c = add(c, Math.exp(-(Math.pow((s[0] + 0.36) / 0.2, 2) + Math.pow((s[1] + 0.4) / 0.13, 2))) * 0.85, [255, 252, 245]);   // one soft specular
      c = add(c, Math.pow(1 - s[2], 4) * 0.4 * clamp(rx + ry), [80, 130, 200]);   // cool bounce light on the shadow edge
    } else c = mixc(c, C.ink, clamp(1 - (Math.hypot(u - cx - 0.4, v - cy - 0.5) - 2.75) / 1.2) * 0.4);
    const cap = bevel((a, b) => sdBox(a, b, cx, cy - 2.8, 0.55, 0.32, 0.08), u, v, 0.12);
    if (cap.inside) { c = goldAt(cap.n); if (Math.abs(((u - cx) * 6) % 1) < 0.12) c = mul(c, 0.7); }
    if (Math.abs(Math.hypot(u - cx, v - cy - 3.35) - 0.22) < 0.05 && v < cy - 3.3) c = goldAt([0, -0.6, 0.8]);
    for (let i = 0; i < 9; i++) { const sx = hash(i, 1, 3) * 10, sy = hash(i, 2, 3) * 16, tw = 0.5 + 0.5 * Math.sin((f + hash(i, 3, 3)) * T2); c = add(c, Math.exp(-Math.hypot(u - sx, v - sy) * 18) * 0.6 * tw, C.goldL); }
    return c; }, glow: (u, v, f, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.8) * 1.4 },

  // a full pine wreath on dark wood: layered shaded needles, glossy berries, a satin bow, a gold bell swinging
  wreath: { name: 'Wreath', art(u, v, f) {
    let c = mixc(hex('#1A120D'), hex('#2E2016'), fbm(u * 0.5, v * 3, 21));   // dark stained wood planks
    c = mixc(c, C.ink, clamp(Math.hypot(u - 5, v - 7.5) / 9) * 0.6);
    const r = Math.hypot(u - 5, v - 7.4), a = Math.atan2(v - 7.4, u - 5), R0 = 1.75, R1 = 4.0;
    if (r > R0 - 0.2 && r < R1 + 0.25) {
      const edge = sm(R0 - 0.2, R0 + 0.25, r) * sm(R1 + 0.25, R1 - 0.2, r) - 0.3 * fbm(a * 6, r * 4, 27);
      if (edge > 0.05) {
        const t = (r - R0) / (R1 - R0), nr = (t - 0.5) * 1.6, n = [Math.cos(a) * nr, Math.sin(a) * nr, Math.sqrt(Math.max(0.1, 1 - nr * nr))];
        const needles = 0.75 + 0.45 * Math.abs(Math.sin(a * 46 + r * 9 + fbm(a * 3, r, 3) * 4)) * fbm(a * 10, r * 6, 5);
        c = lit(mul(mixc(C.pineD, C.pine, 0.6), needles), n, 0.15, 12, 0.3);
      }
    }
    for (let i = 0; i < 24; i++) {   // berry clusters and gold baubles
      const ba = i * T2 / 24 + hash(i, 1, 2) * 0.2, br = 2.3 + hash(i, 2, 2) * 1.2, x = 5 + Math.cos(ba) * br, y = 7.4 + Math.sin(ba) * br;
      const s = sphereN(u, v, x, y, i % 4 === 0 ? 0.26 : 0.16); if (s) c = lit(i % 4 === 0 ? C.gold : C.red, s, 1.0, 44, 0.2);
    }
    const bx = 5, by = 3.5;   // satin bow
    for (const sx of [-1, 1]) {
      const bw = bevel((aa, bb) => Math.hypot((aa - bx - sx * 0.95) / 1.0, (bb - by) / 0.62) - 1, u, v, 0.4);
      if (bw.inside) { const fold = 0.85 + 0.25 * Math.sin((u - bx) * 5 * sx + (v - by) * 3); c = lit(mul(C.red, fold), bw.n, 0.8, 30, 0.2); }
      if (sdSeg(u, v, bx + sx * 0.2, by + 0.3, bx + sx * 0.9, by + 2.4) < 0.24 - (v - by) * 0.02) c = lit(mixc(C.red, C.redD, 0.3), [sx * 0.4, 0.1, 0.9], 0.7, 28);
    }
    { const k = bevel((aa, bb) => sdBox(aa, bb, bx, by, 0.3, 0.38, 0.14), u, v, 0.2); if (k.inside) c = lit(C.redD, k.n, 0.7, 28); }
    const sw = Math.sin(f * T2) * 0.32, bellX = 5 + Math.sin(sw) * 1.9, bellY = 7.4 + Math.cos(sw) * 1.9;
    if (sdSeg(u, v, 5, 5.65, bellX, bellY - 0.4) < 0.03) c = lit(C.redD, [0, 0, 1], 0.4, 10);
    const bell = bevel((aa, bb) => { const dx = aa - bellX, dy = bb - bellY; return Math.max(Math.abs(dx) - (0.16 + (dy + 0.38) * 0.3), Math.abs(dy) - 0.38); }, u, v, 0.2);
    if (bell.inside) c = goldAt(bell.n);
    { const s = sphereN(u, v, bellX, bellY + 0.42, 0.1); if (s) c = goldAt(s); }
    return c; }, glow: () => 0 },

  // a quiet snowy village at night: shaded houses with clean snow roofs, warm windows, smoke curling up
  village: { name: 'Snowy Village', art(u, v, f) {
    let c = darkField(u, v, C.navy, 5, 4, 0.75);
    for (let i = 0; i < 20; i++) { const sx = hash(i, 5, 2) * 10, sy = hash(i, 6, 2) * 8; c = add(c, Math.exp(-Math.hypot(u - sx, v - sy) * 24) * (0.4 + 0.4 * Math.sin((f + hash(i, 7, 2)) * T2)), [230, 236, 255]); }
    { const s = sphereN(u, v, 7.4, 3.0, 0.75); c = add(c, Math.exp(-Math.max(0, Math.hypot(u - 7.4, v - 3) - 0.75) * 2.5) * 0.25, [170, 195, 230]); if (s) c = lit(mixc(C.snow, C.ice, 0.2), s, 0.05, 8, 0); }
    const houses = [[1.9, 9.9, 1.55, C.redD], [5.1, 8.6, 1.75, hex('#3A2A22')], [8.3, 10.3, 1.5, hex('#2A3446')]];
    for (const [hx, roof, hw, wall] of houses) {
      const peak = roof - hw * 0.95;
      const rd = Math.max(Math.abs(u - hx) * 0.95 - (v - peak) * 1.0, v - roof - 0.05);
      if (rd < 0) { const side = u < hx ? -0.6 : 0.5; c = lit(C.snow, [side, -0.6, 0.6], 0.25, 12, 0.2); if (roof - v < 0.12) c = mul(c, 0.8); }
      const wd = sdBox(u, v, hx, (roof + 13.9) / 2, hw * 0.82, (13.9 - roof) / 2);
      if (wd < 0 && rd >= 0) {
        c = lit(mul(wall, 0.9 + 0.15 * (Math.floor((v - roof) * 4) % 2)), [u < hx ? -0.3 : 0.3, 0, 0.95], 0.05, 8);
        for (const wx of [-0.45, 0.45]) { const w = sdBox(u, v, hx + wx * hw, roof + 1.0, 0.24, 0.3, 0.03); if (w < 0) { const fl = 0.85 + 0.15 * Math.sin((f + hx) * T2 * 3); c = mixc(hex('#FFC66E'), hex('#FFE6B0'), clamp(-w * 6)); c = mul(c, fl); if (Math.abs(u - hx - wx * hw) < 0.025 || Math.abs(v - roof - 1.0) < 0.025) c = mul(wall, 0.6); } }
        if (sdBox(u, v, hx, 13.3, 0.3, 0.6, 0.1) < 0) c = lit(mixc(C.gingerD, C.choc, 0.4), [0, 0, 1], 0.05, 8);
      }
      for (const wx of [-0.45, 0.45]) c = add(c, Math.exp(-Math.hypot(u - hx - wx * hw, v - roof - 1.0) * 2.2) * 0.12 * (wd < 0 ? 0 : 1), [255, 190, 110]);
      const chx = hx + hw * 0.45;
      if (sdBox(u, v, chx, peak + 0.15, 0.17, 0.5) < 0 && rd >= 0) c = lit(mixc(C.redD, C.choc, 0.5), [0.3, 0, 0.95], 0.05, 8);
      for (let k = 0; k < 7; k++) { const ph = ((f + k / 7) % 1), sx = chx + Math.sin(ph * 5 + hx) * 0.45 * ph, sy = peak - 0.5 - ph * 4.5; c = mixc(c, mixc(C.ice, C.navy, ph), clamp(1 - Math.hypot(u - sx, v - sy) / (0.22 + ph * 0.45)) * 0.38 * (1 - ph)); }
    }
    const sl = 13.75 + Math.sin(u * 0.9 + 1) * 0.3 + Math.sin(u * 2.3) * 0.12;
    if (v > sl) { const n = [Math.cos(u * 0.9 + 1) * 0.3, -0.85, 0.5], m = Math.hypot(...n); c = mixc(lit(C.snow, n.map(x => x / m), 0.2, 12, 0.1), C.ink, sm(sl + 0.5, 16, v) * 0.5); }
    return snow(c, u, v, f, 18, 0.08, 0.65); }, glow: (u, v, f, c) => (c[0] > 230 && c[1] > 180 && c[2] < 160 ? 0.7 : 0) },

  // Christmas Day only: a faceted gold eight-point star over a dark sky and a sleeping snowy hill, a glint turning on it
  northstar: { name: 'Christmas Star', art(u, v, f) {
    let c = mixc(hex('#141E36'), C.ink, clamp(v / 15) * 0.85);
    for (let i = 0; i < 22; i++) { const sx = hash(i, 1, 9) * 10, sy = hash(i, 2, 9) * 10, tw = 0.6 + 0.4 * Math.sin((f + hash(i, 3, 9)) * T2); c = add(c, clamp(1 - Math.hypot(u - sx, v - sy) / 0.07) * 0.6 * tw, C.snow); }
    if (Math.hypot(u - 2.5, v - 2.5) < 0.6 && Math.hypot(u - 2.74, v - 2.34) > 0.54) c = mixc(C.snow, C.ice, 0.25);   // a thin crescent moon
    const cx = 5, cy = 6.6, a0 = Math.atan2(v - cy, u - cx), r = Math.hypot(u - cx, v - cy);
    let best = null;
    for (let k = 0; k < 8; k++) {
      const ang = k * Math.PI / 4 - Math.PI / 2, long = k % 2 === 0, R = long ? (k === 4 ? 5.2 : 4.3) : 2.3, w = long ? 0.85 : 0.68;
      const dx = Math.cos(ang), dy = Math.sin(ang), x = (u - cx) * dx + (v - cy) * dy, y = (u - cx) * -dy + (v - cy) * dx;
      if (x < -0.05) continue;
      const d = Math.abs(y) - w * (1 - x / R);
      if (d < 0 && (!best || d < best.d)) best = { d, side: Math.sign(y) || 1, px: -dy, py: dx, long };
    }
    if (best) {
      // two clean facets per ray: the lit side warm gold, the far side deep gold
      const lightSide = (best.px * best.side) * -0.5 + (best.py * best.side) * -0.62 > 0;
      c = lightSide ? mixc(C.gold, C.goldL, 0.35) : mixc(C.goldD, C.gold, 0.55);
    }
    const hill = 13.6 + Math.sin(u * 0.7 + 0.6) * 0.55 + Math.sin(u * 1.9) * 0.12;
    if (v > hill) {
      c = mixc(hex('#C9D6E4'), hex('#6F8296'), clamp((v - hill) / 2.6));
      c = add(c, Math.exp(-Math.abs(u - cx) * 0.8) * 0.12 * clamp(1 - (v - hill)), [255, 230, 190]);   // the star's light on the snow
    }
    return snow(c, u, v, f, 10, 0.06, 0.45); }, glow: (u, v, f, c) => clamp((c[0] + c[1] + c[2]) / 765 - 0.78) * 1.5 },

  // play every day to New Year: gold and silver fireworks opening over a quiet city, the windows lit
  newyear: { name: 'New Year', art(u, v, f) {
    let c = mixc(C.ink, hex('#1A2440'), clamp((v - 3) / 12) * 0.7);   // the sky lightens toward the horizon so the city reads
    const bursts = [[4.2, 4.6, 3.4, 0.42, C.gold], [7.6, 8.0, 2.1, 0.75, C.snow], [2.3, 9.0, 1.35, 0.1, C.redL]];
    for (const [bx, by, R, ph, col] of bursts) {
      const t = ((f + ph) % 1), grow = 1 - Math.pow(1 - Math.min(1, t / 0.55), 3), fade = t < 0.55 ? 1 : clamp(1 - (t - 0.55) / 0.45);
      const rr = R * grow, drop = t * t * 0.6;
      if (col === C.gold && fade > 0) c = mixc(c, C.gold, clamp(1 - sdSeg(u, v, bx, by + 0.6, bx, 15) / 0.065) * 0.42 * fade * clamp(1 - (v - by) / 10));   // a faint launch trail
      if (rr > 0.35) for (let i = 0; i < 14; i++) {
        const ang = i * T2 / 14 + hash(i, 7, ph * 100) * 0.12, ex = bx + Math.cos(ang) * rr, ey = by + Math.sin(ang) * rr + drop;
        const sx = bx + Math.cos(ang) * rr * 0.3, sy = by + Math.sin(ang) * rr * 0.3 + drop * 0.5;
        const d = sdSeg(u, v, sx, sy, ex, ey), tip = Math.hypot(u - ex, v - ey);
        c = mixc(c, col, clamp(1.2 - d / 0.13) * clamp(fade * 1.3));   // the trail: a thick solid ray
        c = mixc(c, mixc(col, C.snow, 0.5), clamp(1.3 - tip / 0.2) * clamp(fade * 1.3));   // the spark at its end
      }
      if (t > 0.8) { const k = (t - 0.8) / 0.2, ry = 16 - (16 - by) * k; c = mixc(c, mixc(col, C.snow, 0.6), clamp(1.2 - sdSeg(u, v, bx, ry, bx, Math.min(16, ry + 1.4)) / 0.06) * 0.8); }   // the rocket rising to its next burst
    }
    const sky = [[0, 1.2, 3.0], [1.2, 2.3, 4.6], [2.3, 3.1, 2.4], [3.1, 4.4, 5.6], [4.4, 5.3, 3.4], [5.3, 6.9, 4.2], [6.9, 7.7, 2.7], [7.7, 8.9, 5.0], [8.9, 10, 3.2]];
    for (const [x0, x1, hgt] of sky) {
      const top = 16 - hgt;
      if (u >= x0 && u < x1 && v > top) {
        c = hex('#05070C');
        const wx = (u - x0) * 2.2, wy = (v - top - 0.5) * 1.8;
        if (wy > 0 && Math.abs(wx - Math.floor(wx) - 0.5) < 0.22 && Math.abs(wy - Math.floor(wy) - 0.5) < 0.2 && hash(Math.floor(wx / 2) + x0 * 10, Math.floor(wy / 2), 5) > 0.72)
          c = mixc(hex('#C9AE78'), hex('#9A6C3A'), hash(Math.floor(wx), Math.floor(wy) + x0, 6));
      }
    }
    return c; }, glow: (u, v, f, c) => (v < 12 ? clamp((c[0] + c[1] + c[2]) / 765 - 0.8) : 0) },
};

const out = path.join(__dirname, '..', 'assets', 'capes');
const packFile = path.join(out, 'pack.txt');
const lines = fs.readFileSync(packFile, 'utf8').split(/\r?\n/).filter(Boolean);
const ONLY = process.env.ONLY ? new Set(process.env.ONLY.split(',')) : null;
for (const [motif, m] of Object.entries(MOTIFS)) {
  if (ONLY && !ONLY.has(motif)) continue;
  const id = `pack-xmas-${motif}`, n = 12;
  const cape = { inner: '#07090F', trim: ['#202026', '#0A0A0D'], shadow: '#07090F', p: [C.ink, C.navy, C.gold, C.snow], art: m.art, glow: (u, v, f, c) => (m.glow ? m.glow(u, v, f, c) : 0) };
  for (const old of fs.readdirSync(out)) if (old.startsWith(id + '_')) fs.unlinkSync(path.join(out, old));
  fs.writeFileSync(path.join(out, id + '.png'), draw(cape, 16, 0, false, renderFace(cape, 16, 0)));
  for (let i = 0; i < n; i++) fs.writeFileSync(path.join(out, `${id}_${i}.png`), draw(cape, 12, i / n, false, renderFace(cape, 12, i / n)));
  if (!lines.some(l => l.split(/\s+/)[0] === id)) lines.push(`${id} ${n} ${m.name}`);
  console.log('made', id);
}
fs.writeFileSync(packFile, lines.join('\n') + '\n');
console.log(lines.length + ' pack capes');
