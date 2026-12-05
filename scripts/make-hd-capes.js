'use strict';
// Draws Orbit's HD capes (Minecraft's 64x32 cape layout at 32x = 2048x1024, elytra included) into assets/capes,
// each with a <id>_glow.png (drawn full-bright in game). Animated capes get 12 frames <id>_N.png (+ _glow) at 16x.
// Run: node scripts/make-hd-capes.js [out-dir]. Ids are appended to CATALOG in src/capes.js and CAPES in Capes.java.
const fs = require('fs');
const path = require('path');
const { png } = require('../src/menutheme');

// ------------------------------------------------------------------ helpers
const clamp = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x));
const lerp = (a, b, t) => a + (b - a) * t;
const hex = h => [parseInt(h.slice(1, 3), 16), parseInt(h.slice(3, 5), 16), parseInt(h.slice(5, 7), 16)];
const mixc = (a, b, t) => [lerp(a[0], b[0], t), lerp(a[1], b[1], t), lerp(a[2], b[2], t)];
const add = (a, b, k) => [a[0] + b[0] * k, a[1] + b[1] * k, a[2] + b[2] * k];
const mul = (a, k) => [a[0] * k, a[1] * k, a[2] * k];
const smooth = (e0, e1, x) => { const t = clamp((x - e0) / (e1 - e0)); return t * t * (3 - 2 * t); };
function hash(x, y, s = 0) {
  let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263) + Math.imul(s | 0, 2147483647)) | 0;
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  return ((h ^ (h >>> 16)) >>> 0) / 4294967296;
}
function vnoise(x, y, s = 0) {
  const xi = Math.floor(x), yi = Math.floor(y), xf = x - xi, yf = y - yi;
  const u = xf * xf * (3 - 2 * xf), v = yf * yf * (3 - 2 * yf);
  return lerp(lerp(hash(xi, yi, s), hash(xi + 1, yi, s), u), lerp(hash(xi, yi + 1, s), hash(xi + 1, yi + 1, s), u), v);
}
function fbm(x, y, s = 0, oct = 5) {
  let a = 0, amp = 0.5, f = 1;
  for (let i = 0; i < oct; i++) { a += amp * vnoise(x * f, y * f, s + i * 17); f *= 2.03; amp *= 0.5; }
  return a;
}
const lum = c => 0.3 * c[0] + 0.59 * c[1] + 0.11 * c[2];
function rng(seed) { let s = seed >>> 0; return () => { s = (Math.imul(s, 1664525) + 1013904223) >>> 0; return s / 4294967296; }; }
// Distance from (x, y) to a polyline.
function distLine(x, y, pts) {
  let best = 1e9;
  for (let i = 0; i < pts.length - 1; i++) {
    const [ax, ay] = pts[i], [bx, by] = pts[i + 1], dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
    const t = l2 ? clamp(((x - ax) * dx + (y - ay) * dy) / l2) : 0;
    best = Math.min(best, Math.hypot(x - ax - dx * t, y - ay - dy * t));
  }
  return best;
}
// A jagged lightning path by midpoint displacement.
function bolt(a, b, rough, depth, r) {
  if (depth === 0) return [a, b];
  const m = [(a[0] + b[0]) / 2 + (r() - 0.5) * rough, (a[1] + b[1]) / 2 + (r() - 0.5) * rough * 0.35];
  return [...bolt(a, m, rough / 2, depth - 1, r).slice(0, -1), ...bolt(m, b, rough / 2, depth - 1, r)];
}

// ------------------------------------------------------------------ capes
// Each: art(u, v, f) on the 10x16 outer face (u right, v down, f = frame 0..1) -> rgb 0..255, plus inner
// colour, trim (or null), frames (0 = static). The shared finish adds fabric weave, sheen and vignette.
const CAPES = {
  lightning: {
    frames: 12, inner: '#0E1030', trim: ['#9FD8FF', '#2A3A8A'],
    setup() {
      const r = rng(77);
      this.main = bolt([5.1, -0.5], [5.7, 12.6], 5.2, 8, r);
      // Forks: a different set lights up on each flash.
      this.branches = [bolt(this.main[80], [2.4, 7.8], 2.4, 6, r), bolt(this.main[150], [8.3, 10.6], 2, 6, r), bolt(this.main[45], [7.6, 4.0], 1.8, 6, r),
        bolt(this.main[110], [1.6, 11.2], 2.2, 6, r), bolt(this.main[30], [2.8, 2.6], 1.6, 6, r), bolt(this.main[190], [7.9, 12.4], 1.4, 5, r)];
    },
    art(u, v, f) {
      const k = Math.floor(f * 8);
      const flash = [1, 0.55, 1, 0.82, 0.32, 1, 0.68, 0.94][k];
      // Night storm: near-black navy, heavy clouds across the top that the flashes light violet from inside.
      let c = mixc(hex('#04050C'), hex('#0E0A24'), clamp(v / 16));
      const cloud = fbm(u * 0.45 - f * 0.5, v * 0.7, 5), band = smooth(6.5, 1.5, v);
      c = mixc(c, mixc(hex('#1A1640'), hex('#5A48D8'), flash * 0.8), smooth(0.42, 0.75, cloud) * band * 0.9);
      c = add(c, hex('#7A6AFF'), smooth(0.6, 0.85, cloud) * band * 0.35 * flash);
      // rain: thin streaks slanting down, falling with the frames
      const rx = u * 1.4 + v * 0.35 - f * 2, rcol = Math.floor(rx * 3);
      if (Math.abs(((rx * 3) % 1) - 0.5) < 0.04 && hash(rcol, Math.floor(v * 0.8 + f * 10), 91) > 0.55) c = add(c, hex('#6A86FF'), 0.22);
      const d = distLine(u, v, this.main);
      let db = 1e9;
      this.branches.forEach((b, i) => { if ((k * 7 + i * 3) % 4 !== 0) db = Math.min(db, distLine(u, v, b)); });
      // electric glow: cyan close to the bolt, violet further out
      c = add(c, hex('#2AA8FF'), (Math.exp(-d * 2.2) * 0.9 + Math.exp(-db * 3.5) * 0.45) * flash);
      c = add(c, hex('#9A4CFF'), Math.exp(-d * 0.8) * 0.35 * flash);
      const core = smooth(0.13, 0.02, d) + smooth(0.07, 0.012, db) * 0.85;
      c = mixc(c, hex('#F4FCFF'), clamp(core * (0.6 + 0.4 * flash)));
      // where it strikes: a burst of light on the ground and sparks thrown up
      const strike = Math.exp(-Math.hypot(u - 5.7, (v - 13.4) * 1.6) * 1.1) * flash;
      c = add(c, hex('#5ACBFF'), strike * 0.8);
      if (v > 11 && hash(Math.floor(u * 8), Math.floor(v * 8 - f * 20), 92) > 0.985 && Math.abs(u - 5.7) < 3) c = add(c, hex('#CFF2FF'), 0.9 * flash);
      c = add(c, hex('#1E3AA8'), smooth(14, 16, v) * 0.5);   // the ground glows blue
      return c;
    },
    glow(u, v, f) {   // only the bolt shines, flickering with it
      const k = Math.floor(f * 8), flash = [1, 0.55, 1, 0.82, 0.32, 1, 0.68, 0.94][k];
      const d = distLine(u, v, this.main);
      let db = 1e9;
      this.branches.forEach((b, i) => { if ((k * 7 + i * 3) % 4 !== 0) db = Math.min(db, distLine(u, v, b)); });
      return clamp((smooth(0.2, 0.02, d) + smooth(0.1, 0.015, db) * 0.8 + Math.exp(-d * 3) * 0.15) * flash);
    },
  },
  trapper: {
    frames: 12, inner: '#0C0714', trim: ['#E9C04A', '#7A5A12'],
    glow: (u, v, f, c) => (c[1] > c[0] * 1.25 && c[1] > c[2] * 1.2 && c[1] > 110 ? 0.75 : 0) + (c[0] > 200 && c[1] > 160 && c[2] < 150 ? 0.45 : 0) + (c[2] > 200 && c[0] > 150 ? 0.5 : 0),
    setup() {
      this.web = [];
      const cx = 0.4, cy = 0.4;
      for (let i = 0; i < 9; i++) this.web.push(i * (Math.PI / 2) / 8);
      this.c = [cx, cy];
    },
    art(u, v, f = 0) {
      // Obsidian: dark purple-black cells with glassy specks.
      const cell = vnoise(u * 2.2, v * 2.2, 3), fine = fbm(u * 3, v * 3, 4);
      let c = mixc(hex('#07040C'), hex('#2B1747'), clamp(cell * 0.75 + fine * 0.35 - 0.2));
      if (hash(Math.floor(u * 9), Math.floor(v * 9), 8) > 0.965) c = mixc(c, hex('#B48CFF'), 0.55);
      // Cobweb from the top-left corner: radial threads and sagging rings.
      const dx = u - this.c[0], dy = v - this.c[1], rr = Math.hypot(dx, dy), an = Math.atan2(dy, dx);
      let web = 0;
      for (const a of this.web) web = Math.max(web, smooth(0.07, 0.0, Math.abs(Math.sin(an - a)) * rr));
      const step = 1.45, ring = rr - Math.round(rr / step) * step + Math.sin(an * 9) * 0.1;
      if (rr > 0.6 && rr < 11.5 && an > -0.05 && an < Math.PI / 2 + 0.05) web = Math.max(web, smooth(0.07, 0.0, Math.abs(ring)));
      web *= smooth(12.5, 8, rr);
      const dew = 0.65 + 0.35 * Math.sin(rr * 2.2 - f * 6.283 * 2);   // light runs down the threads
      c = mixc(c, hex('#F4F2FF'), web * 0.9 * dew);
      // Toxic green glow pooled at the bottom (his hoodie) and a gold bear trap.
      c = add(c, hex('#4CE05A'), Math.exp(-(15.6 - v) * 0.9) * (0.4 + 0.3 * Math.sin(f * 6.283)));   // the toxic glow breathes
      const tv = 12.2, tu = 5;
      const jaw = Math.abs(u - tu) < 3.6 && Math.abs(v - tv) < 1.6;
      if (jaw) {
        const x = (u - tu) / 3.6, y = (v - tv);
        const arc = Math.abs(y - (x * x * 0.9 - 0.15));
        const teeth = Math.abs(y + 0.55 - 0.42 * Math.abs(((u * 1.6) % 1) - 0.5) * 2) < 0.12 && Math.abs(x) < 0.92;
        const gold = mixc(hex('#7A5A12'), hex('#FFE48A'), clamp(0.5 - y * 0.6));
        if (arc < 0.16 || teeth) c = gold;
        if (Math.hypot(u - tu, v - tv - 0.8) < 0.45) c = mixc(hex('#E9C04A'), hex('#FFF4C2'), 0.4);
      }
      // A little green smiley above the trap, his signature.
      const sx = u - 5, sy = v - 8.6 - Math.abs(Math.sin(f * 6.283)) * 0.35, sr = Math.hypot(sx, sy * 1.05);   // the smiley bounces
      if (sr < 1.55) {
        c = mixc(hex('#3E8E2E'), hex('#6CCB4A'), clamp(0.6 - sy * 0.3));
        if (Math.hypot(sx + 0.55, sy + 0.35) < 0.2 || Math.hypot(sx - 0.55, sy + 0.35) < 0.2) c = hex('#0A0A0A');
        if (Math.abs(sr - 0.9) < 0.12 && sy > 0.15) c = hex('#0A0A0A');
        if (sr > 1.42) c = hex('#183D12');
      }
      return c;
    },
  },
  inferno: {
    frames: 12, inner: '#140403', trim: ['#FF9A3C', '#7A160B'],
    glow: (u, v, f, c) => smooth(110, 250, (c[0] + c[1]) / 2),
    art(u, v, f) {
      const t = f * 6.283;
      const n = fbm(u * 0.55 + Math.sin(t) * 0.2, v * 0.45 + f * 4, 21);
      const h = clamp((v - 2) / 14 + (n - 0.5) * 0.9);
      let c = mixc(hex('#090101'), hex('#3A0804'), clamp(v / 16));
      const fire = smooth(0.32, 0.95, h);
      c = mixc(c, hex('#B3200E'), smooth(0, 0.35, fire));
      c = mixc(c, hex('#FF7A1A'), smooth(0.3, 0.7, fire));
      c = mixc(c, hex('#FFE7A0'), smooth(0.7, 1, fire));
      // Embers drifting up.
      const ex = Math.floor(u * 3), ey = Math.floor(v * 3 + f * 24), eh = hash(ex, ey, 31);
      if (eh > 0.965) {
        const dd = Math.hypot(u * 3 - ex - 0.3 - eh * 0.4, v * 3 + f * 24 - ey - 0.5);
        c = mixc(c, hex('#FFD27A'), smooth(0.22, 0.05, dd));
      }
      return c;
    },
  },
  nebula: {
    frames: 12, inner: '#04060E', trim: ['#7FE3FF', '#1C4E7A'],
    glow: (u, v, f, c) => smooth(20, 140, lum(c)),
    art(u, v, f) {
      const t = f * 6.283;
      const a = fbm(u * 0.28 + Math.cos(t) * 0.15, v * 0.2 + Math.sin(t) * 0.12, 41);
      const b = fbm(u * 0.4 - 3, v * 0.3 + 2, 42);
      let c = mixc(hex('#02030A'), hex('#0B1B3A'), clamp(v / 16 * 0.7));
      c = add(c, hex('#18C6C9'), smooth(0.45, 0.85, a) * 0.75);
      c = add(c, hex('#FF4F9A'), smooth(0.5, 0.9, b) * 0.55);
      c = add(c, hex('#3B7BFF'), smooth(0.55, 0.95, a * b * 1.8) * 0.6);
      // Twinkling stars.
      const sx = Math.floor(u * 6), sy = Math.floor(v * 6), sh = hash(sx, sy, 43);
      if (sh > 0.972) {
        const tw = 0.5 + 0.5 * Math.sin(t * 2 + sh * 50);
        const dd = Math.hypot(u * 6 - sx - 0.5, v * 6 - sy - 0.5);
        c = add(c, [255, 255, 255], smooth(0.5, 0, dd) * (0.4 + 0.6 * tw));
      }
      return c;
    },
  },
  cyber: {
    frames: 12, inner: '#060203', trim: ['#FF2742', '#5C0A14'],
    glow: (u, v, f, c) => smooth(70, 220, c[0]),
    setup() {
      const r = rng(9);
      this.lines = [];
      for (let i = 0; i < 9; i++) {
        let x = 1 + r() * 8, y = 15.5;
        const pts = [[x, y]];
        while (y > 0.5) { y -= 1 + r() * 2.5; if (r() < 0.55) x = clamp(x + (r() < 0.5 ? -1 : 1) * (0.8 + r()), 0.6, 9.4); pts.push([x, Math.max(0.5, y)]); if (r() < 0.4) pts.push([x, Math.max(0.5, y - 0.01)]); }
        this.lines.push(pts);
      }
    },
    art(u, v, f) {
      let c = mixc(hex('#040102'), hex('#160307'), clamp(v / 16));
      const grid = (Math.abs((u * 2) % 1 - 0.5) < 0.03 || Math.abs((v * 2) % 1 - 0.5) < 0.03) ? 0.08 : 0;
      c = add(c, hex('#FF2742'), grid);
      this.lines.forEach((pts, i) => {
        const d = distLine(u, v, pts);
        c = add(c, hex('#FF2742'), Math.exp(-d * 6) * 0.5);
        if (d < 0.07) c = mixc(c, hex('#FF5C70'), 0.9);
        // A pulse travels up each trace.
        const py = 16 - ((f + i * 0.13) % 1) * 17;
        if (d < 0.25 && Math.abs(v - py) < 0.7) c = mixc(c, hex('#FFFFFF'), smooth(0.7, 0, Math.abs(v - py)) * smooth(0.25, 0, d));
        for (const p of pts) if (Math.hypot(u - p[0], v - p[1]) < 0.18) c = hex('#FF8A98');
      });
      return c;
    },
  },
  bloodmoon: {
    // A huge cratered blood moon with a pulsing corona, red clouds drifting over it, ash falling, bats flapping
    // across, and a ruined castle and dead forest in silhouette under crimson mist.
    frames: 12, inner: '#0E0304', trim: ['#C9283A', '#4A0910'],
    glow(u, v, f) {
      const md = Math.hypot(u - 5, v - 4.4), pulse = 0.85 + 0.15 * Math.sin(f * 6.283);
      const moon = smooth(2.75, 2.55, md), cloud = this.cloud(u, v, f);
      return clamp((moon * 0.95 + Math.exp(-Math.max(0, md - 2.6) * 1.1) * 0.45 * pulse) * (1 - cloud * 0.7) + this.ember(u, v, f) * 0.9);
    },
    cloud(u, v, f) {   // two layers of red cloud drifting at different speeds
      const a = fbm(u * 0.32 + f * 1.6, v * 0.55, 61), b = fbm(u * 0.5 - f * 1.0 + 7, v * 0.8 + 3, 62);
      return clamp(smooth(0.55, 0.78, a) * smooth(2, 4, v) * smooth(9.5, 6.5, v) + smooth(0.6, 0.85, b) * smooth(0.5, 1.5, v) * smooth(4, 2, v) * 0.8);
    },
    ember(u, v, f) {   // ash and embers falling slowly
      const gx = Math.floor(u * 2.2), gy = Math.floor(v * 2.2 - f * 6), h = hash(gx, gy, 63);
      if (h < 0.93) return 0;
      const cx = gx + 0.5 + Math.sin(f * 6.283 + h * 40) * 0.25, cy = gy + 0.5;
      return smooth(0.16, 0.0, Math.hypot(u * 2.2 - cx, v * 2.2 - f * 6 - cy)) * (h > 0.97 ? 1 : 0.4);
    },
    art(u, v, f) {
      // sky: black at the top, burning crimson toward the horizon
      let c = mixc(hex('#0A0103'), hex('#5A0A10'), smooth(1, 12, v));
      c = add(c, hex('#B0141C'), smooth(9, 13.5, v) * 0.45);
      // stars in the dark top
      if (v < 6 && hash(Math.floor(u * 7), Math.floor(v * 7), 64) > 0.985) c = add(c, [255, 220, 220], 0.5 * (0.5 + 0.5 * Math.sin(f * 6.283 * 2 + u * 9)));
      // the moon: corona, then a cratered disc lit from the upper left
      const mx = 5, my = 4.4, md = Math.hypot(u - mx, v - my), pulse = 0.85 + 0.15 * Math.sin(f * 6.283);
      c = add(c, hex('#FF2A1E'), Math.exp(-Math.max(0, md - 2.5) * 0.9) * 0.55 * pulse);
      if (md < 2.6) {
        const n = fbm(u * 1.6, v * 1.6, 51), big = fbm(u * 0.7 + 3, v * 0.7, 52);
        let m = mixc(hex('#FF5A3C'), hex('#8E1010'), clamp(0.35 + (u - mx) * 0.12 + (v - my) * 0.08));
        m = mixc(m, hex('#6A0A0C'), smooth(0.55, 0.7, big) * 0.6);                    // maria
        for (const [cx, cy, r] of [[4.1, 3.6, 0.42], [5.8, 5.2, 0.55], [5.6, 3.3, 0.25], [4.3, 5.4, 0.3], [6.3, 4.1, 0.2]]) {   // craters
          const d = Math.hypot(u - cx, v - cy);
          if (d < r) m = mixc(m, hex('#5E0808'), 0.45 * smooth(r, r * 0.4, d));
          else if (d < r * 1.25) m = mixc(m, hex('#FF8A6A'), 0.35 * smooth(r * 1.25, r, d) * (u < cx ? 1 : 0.3));
        }
        m = mixc(m, hex('#FFB08A'), (n - 0.45) * 0.4);
        m = mixc(m, hex('#2A0204'), smooth(1.9, 2.6, Math.hypot(u - mx + 0.7, v - my + 0.5)) * 0.65);   // shadowed limb
        c = mixc(c, m, smooth(2.6, 2.45, md));
      }
      // clouds over the moon, lit red from behind
      const cl = this.cloud(u, v, f);
      if (cl > 0) c = mixc(c, mixc(hex('#2A0306'), hex('#C0302A'), Math.exp(-md * 0.5) * 0.9), cl * 0.85);
      // bats flying across the moon, wings flapping
      for (const [sx, sy, sc, sp, ph] of [[0, 3.2, 0.55, 1, 0], [4, 6.2, 0.4, 1, 0.4], [7, 2.0, 0.32, 2, 0.7]]) {
        const x = ((sx + f * 10 * sp) % 12) - 1, y = sy + Math.sin(f * 6.283 * 2 + ph * 6) * 0.25;
        const dx = (u - x) / sc, dy = (v - y) / sc, flap = Math.sin(f * 6.283 * 6 + ph * 9);
        if (Math.abs(dx) < 1 && Math.abs(dy - Math.abs(dx) * 0.5 * flap + Math.abs(Math.sin(dx * 7)) * 0.13 * (1 - Math.abs(dx))) < 0.12 + 0.06 * (1 - Math.abs(dx))) c = hex('#060102');
      }
      // ruined castle on the hill, and dead trees
      const hill = 12.6 + Math.sin(u * 0.7 + 1) * 0.5 + Math.sin(u * 2.1) * 0.15;
      let solid = v > hill;
      const castle = (u > 5.6 && u < 8.6 && v > hill - 1.4) || (u > 6.0 && u < 6.6 && v > hill - 2.9) || (u > 7.6 && u < 8.2 && v > hill - 2.4)
        || (u > 6.9 && u < 7.3 && v > hill - 2.0);
      const merlon = (u > 5.6 && u < 8.6 && v > hill - 1.65 && v <= hill - 1.4 && Math.floor(u * 4) % 2 === 0)
        || (u > 6.0 && u < 6.6 && v > hill - 3.15 && v <= hill - 2.9 && Math.floor(u * 6) % 2 === 0);
      const win = castle && ((Math.abs(u - 6.3) < 0.07 && Math.abs(v - (hill - 2.3)) < 0.18) || (Math.abs(u - 7.9) < 0.07 && Math.abs(v - (hill - 1.9)) < 0.15));
      const tree = (x, sz) => {
        const t = hill - v;
        if (t < 0 || t > 3.6 * sz) return false;
        if (Math.abs(u - x - Math.sin(t * 1.5) * 0.1) < 0.12 * sz * (1 - t / (4 * sz))) return true;
        for (const [h0, dir, len] of [[1.4, -1, 1.2], [2.0, 1, 1.0], [2.6, -1, 0.8], [3.0, 1, 0.6]]) {
          const bt = t - h0 * sz, bx = u - x - dir * bt * 1.3;
          if (bt > 0 && bt < len * sz * 0.6 && Math.abs(bx) < 0.06 * sz) return true;
        }
        return false;
      };
      solid = solid || castle || merlon || tree(1.6, 1) || tree(3.2, 0.7) || tree(9.4, 0.85);
      if (solid) c = win ? hex('#FF6A2A') : mixc(hex('#060102'), hex('#2A0508'), smooth(hill + 2, hill, v) * 0.3);
      // crimson mist rolling along the ground
      const mist = fbm(u * 0.6 - f * 2, v * 1.5, 65) * smooth(11.5, 13.5, v) * smooth(16, 14, v);
      c = mixc(c, hex('#8A1A20'), clamp(mist * 0.75));
      c = add(c, hex('#FFB070'), this.ember(u, v, f));
      return c;
    },
  },
  serpent: {
    // A steel sword with a snake coiling down it (after his reference): the coils slide around the blade, passing
    // behind and in front of it, the head stays up by the guard and flicks its tongue. Light paper background.
    frames: 12, inner: '#D8D4CA', trim: ['#3A3A40', '#1A1A1E'], shadow: '#2A2830',
    snake(v, f) {   // centre x and depth (>0 in front of the blade) of the snake at height v
      const top = 4.1, bottom = 14.4;
      if (v < top || v > bottom) return null;
      const k = (v - top) / (bottom - top), ph = v * 1.35 - f * 6.283;
      const amp = 1.25 * (1 - 0.35 * k);
      const neck = smooth(top + 1.3, top, v);   // the body flows into the head, which rests on the guard at x 5.6
      const x = 5 + Math.sin(ph) * amp * (1 - neck) + 0.6 * neck;
      const th = (0.42 * (1 - 0.75 * k) + 0.06) * smooth(bottom, bottom - 1.2, v);   // the tail tapers to a point
      return { x, z: neck > 0.5 ? 1 : Math.cos(ph), slope: Math.cos(ph) * amp * 1.35 * (1 - neck), th, k };
    },
    glow(u, v, f) { return Math.hypot(u - 6.05, v - 3.95) < 0.12 ? 1 : 0; },   // the snake's eye
    art(u, v, f) {
      // paper: warm off-white with a soft vignette and grain
      let c = mixc(hex('#FBFAF6'), hex('#E6E2D8'), clamp(Math.hypot(u - 5, v - 8) / 9));
      c = mul(c, 0.97 + 0.04 * fbm(u * 3, v * 3, 81));
      // drop shadow of the sword on the paper
      const sx = u - 0.25, sy = v - 0.2;
      if (Math.abs(sx - 5) < 0.3 * (1 - smooth(13.2, 14.8, sy)) + 0.02 && sy > 3 && sy < 14.8) c = mul(c, 0.86);
      const steel = (x, lit) => mixc(hex('#3E4248'), hex('#E8ECF2'), clamp(lit));
      // blade: a ridge down the middle, bevelled edges, tapering to the tip
      const bw = 0.32 * (1 - smooth(12.6, 14.8, v));
      let drew = null;
      if (v > 3.2 && v < 14.8 && Math.abs(u - 5) < bw) {
        const x = (u - 5) / Math.max(0.01, bw);
        drew = steel(x, 0.75 - x * 0.45 - Math.abs(x) * 0.15);
        if (Math.abs(x) < 0.07) drew = hex('#9AA0A8');
        if (Math.abs(x) > 0.86) drew = hex('#2A2C30');
      }
      // crossguard, grip (wrapped), pommel
      if (v > 2.85 && v < 3.25 && Math.abs(u - 5) < 2.3 - Math.abs(v - 3.05) * 1.5) drew = steel(0, 0.85 - (v - 2.85) * 1.6);
      if (Math.abs(u - 5) < 2.4 && Math.abs(u - 5) > 2.05 && v > 2.9 && v < 3.4) drew = hex('#5A5E66');   // guard tips
      if (v > 1.15 && v < 2.85 && Math.abs(u - 5) < 0.24) drew = ((v * 6 + (u - 5) * 3) % 1 < 0.5) ? hex('#3A2A1E') : hex('#6A4A30');
      if (Math.hypot(u - 5, v - 0.85) < 0.36) drew = steel(0, 0.9 - Math.hypot(u - 4.85, v - 0.7) * 1.4);
      // the snake: draw the part behind the blade first, then the blade, then the part in front
      const sn = this.snake(v, f);
      let snakeC = null, front = false;
      if (sn) {
        const d = Math.abs(u - sn.x) / Math.sqrt(1 + sn.slope * sn.slope);
        if (d < sn.th) {
          const across = d / sn.th, shade = 0.55 + 0.45 * sn.z;
          snakeC = mixc(hex('#0C0C10'), hex('#4A4C58'), clamp(shade * (1 - across * 0.7)));   // glossy black
          const scale = (Math.sin(v * 22 + Math.sign(u - sn.x) * across * 6) > 0.55) ? 0.82 : 1;
          snakeC = mul(snakeC, scale);
          if (across < 0.22 && sn.z > 0) snakeC = mixc(snakeC, hex('#E8ECF8'), 0.45);   // a bright highlight down the scales
          if (across > 0.88) snakeC = hex('#050507');
          front = sn.z > 0;
        }
      }
      // head, resting on the guard, facing right; the tongue flicks on some frames
      const hx = (u - 6.0) / 0.62, hy = (v - 4.05) / 0.36;
      if (hx * hx + hy * hy < 1 || (u > 5.1 && u < 6 && Math.abs(v - 4.25) < 0.22)) { snakeC = mixc(hex('#101014'), hex('#5A5C68'), clamp(0.6 - hy * 0.3)); front = true; }
      if (Math.hypot(u - 6.05, v - 3.95) < 0.12) snakeC = hex('#FF3A2A');
      const flick = [0, 0, 1, 1, 0, 0, 0, 1, 0, 0, 1, 0][Math.floor(f * 12)];
      if (flick && u > 6.55 && u < 7.35 && Math.abs(v - 4.12 - (u > 7.0 ? (u - 7.0) * (Math.floor(u * 9) % 2 ? 0.5 : -0.5) : 0)) < 0.045) { snakeC = hex('#E0303A'); front = true; }
      if (snakeC && !front) c = snakeC;
      if (drew) c = drew;
      if (snakeC && front) c = snakeC;
      return c;
    },
  },
  sakura: {
    frames: 12, inner: '#0A0B18', trim: ['#FFB3CF', '#8A3A5E'],
    glow: (u, v, f, c) => smooth(170, 250, lum(c)) * 0.8,
    setup() {
      const r = rng(5);
      this.branch = [[-0.5, 2.4], [2.2, 3.1], [4.1, 2.4], [6.2, 3.6], [8.4, 3.2], [10.5, 4.4]];
      this.twigs = [[[2.2, 3.1], [3, 5]], [[4.1, 2.4], [4.6, 0.6]], [[6.2, 3.6], [6.8, 5.6]], [[8.4, 3.2], [9, 1.6]]];
      this.blooms = [];
      for (let i = 0; i < 26; i++) this.blooms.push([r() * 10, 1 + r() * 5, 0.35 + r() * 0.4]);
      this.petals = [];
      for (let i = 0; i < 46; i++) this.petals.push([r() * 10, 1 + r() * 15, r() * 6.28, 1 + Math.floor(r() * 2)]);   // whole loops so the animation repeats cleanly
    },
    art(u, v, f = 0) {
      let c = mixc(hex('#0D1030'), hex('#2A1838'), clamp(v / 16));
      c = add(c, hex('#FFC7DD'), Math.exp(-Math.hypot(u - 7.6, v - 11.5) * 0.6) * (0.2 + 0.1 * Math.sin(f * 6.283)));
      if (Math.hypot(u - 7.6, v - 11.5) < 1.3) c = mixc(hex('#FFF1F6'), hex('#FFD3E4'), clamp((v - 10.2) / 2.6));   // pale moon
      const d = Math.min(distLine(u, v, this.branch), ...this.twigs.map(t => distLine(u, v, t)));
      if (d < 0.22) c = mixc(hex('#2A140E'), hex('#5A2E1E'), clamp(1 - d * 4));
      for (const [bx, y, s] of this.blooms) {
        const x = bx + Math.sin(f * 6.283 + y) * 0.08;   // swaying in the wind
        const dd = Math.hypot(u - x, v - y), an = Math.atan2(v - y, u - x);
        const petal = s * (0.75 + 0.25 * Math.cos(an * 5));
        if (dd < petal) c = mixc(hex('#FF8FB8'), hex('#FFE3EE'), clamp(1 - dd / petal));
        if (dd < s * 0.22) c = hex('#FFD45C');
      }
      for (const [px0, y0, a0, k] of this.petals) {
        const y = 1 + ((y0 - 1 + f * 15 * k) % 15), x = px0 + Math.sin(f * 6.283 * 2 + y0) * 0.4, a = a0 + f * 6.283 * k;   // falling, drifting, spinning
        const dx = u - x, dy = v - y, rx = dx * Math.cos(a) + dy * Math.sin(a), ry = -dx * Math.sin(a) + dy * Math.cos(a);
        if ((rx * rx) / 0.06 + (ry * ry) / 0.02 < 1) c = hex('#FFB3CF');
      }
      return c;
    },
  },
  dragon: {
    frames: 12, inner: '#100404', trim: ['#FFD35C', '#7A4A10'],
    glow(u, v, f = 0) { const ex = (u - 5) / 3.2, ey = (v - 7.5) / 1.7, er = ex * ex + ey * ey, lid = this.lid(f); if (Math.abs(ey) > 1 - lid) return 0; return er < 1 ? 1 - er * 0.3 : smooth(1.6, 1, er) * 0.4; },
    lid(f) { const k = Math.floor(f * 12); return k === 9 ? 0.6 : k === 10 ? 1 : k === 11 ? 0.5 : 0; },   // a blink near the end of each loop
    art(u, v, f = 0) {
      // Overlapping fish scales: lower rows overlap upper ones.
      let c = hex('#2A0505');
      const sy = v * 1.7, sx = u * 1.7, row = Math.floor(sy);
      for (const r of [row + 1, row]) {
        const off = (r % 2) * 0.5, col = Math.round(sx - off), cx = col + off, d = Math.hypot(sx - cx, sy - r + 0.05);
        if (d < 0.62) {
          c = mixc(hex('#E0381F'), hex('#5E0B0B'), clamp(d * 1.5 + (sy - r + 0.6) * 0.35));
          c = add(c, hex('#FFB347'), smooth(0.1, 0, Math.abs(d - 0.5)) * 0.35);
          c = add(c, hex('#FFD38A'), Math.exp(-Math.pow((u + v * 0.6) - (f * 26 - 3), 2) * 0.6) * 0.45);   // a shimmer sweeps across the scales
          if (d > 0.56) c = hex('#240404');
          break;
        }
      }
      // A golden dragon eye.
      const ex = (u - 5) / 3.2, ey = (v - 7.5) / 1.7, er = ex * ex + ey * ey;
      if (er < 1) {
        c = mixc(hex('#FFE48A'), hex('#E08A12'), clamp(er + ey * 0.3));
        const pupil = Math.abs(u - 5) < (0.22 + 0.16 * Math.sin(f * 6.283)) * (1 - Math.abs(v - 7.5) / 1.8) * 1.4;
        if (pupil) c = hex('#120202');
        if (Math.hypot(u - 4.4, v - 6.9) < 0.3) c = hex('#FFFFFF');
      }
      if (er >= 1 && er < 1.35) c = hex('#1A0303');
      const lid = this.lid(f);
      if (er < 1.35 && Math.abs(ey) > 1 - lid) c = mixc(hex('#7A1208'), hex('#C0301C'), clamp(1 - Math.abs(ey)));   // eyelids
      return c;
    },
  },
};

// ------------------------------------------------------------------ cape layout + finish
function finish(c, u, v) {
  // Fabric weave, a soft diagonal sheen and edge vignette: reads as cloth with depth in-game.
  const weave = ((Math.floor(u * 24) + Math.floor(v * 24)) % 2 ? 0.985 : 1.015) * (0.96 + 0.08 * hash(Math.floor(u * 48), Math.floor(v * 48), 99));
  const sheen = Math.exp(-Math.pow((u * 0.9 - v * 0.55) - 1.2, 2) * 0.35) * 0.06;
  const vig = 1 - 0.32 * Math.pow(Math.max(Math.abs(u - 5) / 5, Math.abs(v - 8) / 8), 3);
  return [0, 1, 2].map(i => clamp((c[i] * weave + 255 * sheen) * vig, 0, 255));
}
function trimAt(cape, u, v) {
  if (!cape.trim) return null;
  const e = Math.min(u, v, 10 - u, 16 - v);
  if (e > 0.34) return null;
  const t = clamp(e / 0.34), light = hex(cape.trim[0]), dark = hex(cape.trim[1]);
  return mixc(dark, light, 0.35 + 0.65 * Math.sin(t * Math.PI));
}
// Renders the outer face at S px per cape pixel with 2x2 supersampling, then a bloom pass: the glow layer is
// blurred and added back, so bright parts bleed light like a premium cape. Returns { base, glow } float buffers.
function renderFace(cape, S, f) {
  const W = 10 * S, H = 16 * S, base = new Float32Array(W * H * 3), glow = new Float32Array(W * H * 3);
  const SS = [[0.25, 0.25], [0.75, 0.25], [0.25, 0.75], [0.75, 0.75]];
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    let r = 0, g = 0, b = 0, gr = 0, gg = 0, gb = 0;
    for (const [ox, oy] of SS) {
      const u = (x + ox) / S, v = (y + oy) / S;
      const t = trimAt(cape, u, v);
      if (t) { r += t[0]; g += t[1]; b += t[2]; gr += t[0] * 0.25; gg += t[1] * 0.25; gb += t[2] * 0.25; continue; }
      const c = cape.art(u, v, f), e = cape.glow ? clamp(cape.glow(u, v, f, c)) : 0, fin = finish(c, u, v);
      r += fin[0]; g += fin[1]; b += fin[2]; gr += c[0] * e; gg += c[1] * e; gb += c[2] * e;
    }
    const i = (y * W + x) * 3;
    base[i] = r / 4; base[i + 1] = g / 4; base[i + 2] = b / 4;
    glow[i] = gr / 4; glow[i + 1] = gg / 4; glow[i + 2] = gb / 4;
  }
  // Bloom: three box blurs approximate a gaussian about a third of a cape pixel wide.
  const bloom = Float32Array.from(glow), tmp = new Float32Array(bloom.length), R = Math.max(1, Math.round(S * 0.45));
  const blur = (src, dst, dx, dy, n, len, stride) => {
    for (let line = 0; line < n; line++) for (let ch = 0; ch < 3; ch++) {
      let acc = 0;
      const at = k => src[(line * stride + Math.min(len - 1, Math.max(0, k)) * dx) * 3 + ch];
      for (let k = -R; k <= R; k++) acc += at(k);
      for (let k = 0; k < len; k++) {
        dst[(line * stride + k * dx) * 3 + ch] = acc / (2 * R + 1);
        acc += at(k + R + 1) - at(k - R);
      }
    }
  };
  for (let pass = 0; pass < 3; pass++) {
    blur(bloom, tmp, 1, 0, H, W, W);   // rows
    // columns: line = x, step = W
    for (let x = 0; x < W; x++) for (let ch = 0; ch < 3; ch++) {
      let acc = 0;
      const at = k => tmp[(Math.min(H - 1, Math.max(0, k)) * W + x) * 3 + ch];
      for (let k = -R; k <= R; k++) acc += at(k);
      for (let y = 0; y < H; y++) { bloom[(y * W + x) * 3 + ch] = acc / (2 * R + 1); acc += at(y + R + 1) - at(y - R); }
    }
  }
  for (let i = 0; i < base.length; i++) { base[i] += bloom[i] * 1.15 + glow[i] * 0.15; glow[i] = glow[i] + bloom[i] * 0.9; }
  // Rim light from the top left and a soft contact shadow at the bottom: reads as a thick, lit cloth.
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    const u = x / W, v = y / H, k = 1 + 0.12 * Math.max(0, 1 - (u + v) * 1.6) - 0.18 * Math.max(0, v - 0.85) / 0.15;
    const i = (y * W + x) * 3;
    base[i] *= k; base[i + 1] *= k; base[i + 2] *= k;
  }
  // Premium grade: shadows lift into a deep indigo instead of pure black, colours get richer, a gentle S-curve.
  const lift = hexToLift(cape.shadow || '#0B0A12');
  for (let i = 0; i < base.length; i += 3) {
    let r = base[i] / 255, g = base[i + 1] / 255, b = base[i + 2] / 255;
    const L = 0.3 * r + 0.59 * g + 0.11 * b, sat = 1.38;
    r = L + (r - L) * sat; g = L + (g - L) * sat; b = L + (b - L) * sat;
    const curve = x => { x = clamp(x); const y = x * x * (3 - 2 * x) * 0.35 + x * 0.65; return y + Math.pow(y, 3) * 0.18; };   // highlights pushed up: whites read white
    const sh = Math.pow(1 - clamp(L * 2.6), 3) * 0.25;   // a whisper of tint in the deepest shadows only: blacks stay black
    base[i] = clamp(curve(r) * 1.07 * (1 - sh) + lift[0] * sh, 0, 1) * 255;
    base[i + 1] = clamp(curve(g) * 1.07 * (1 - sh) + lift[1] * sh, 0, 1) * 255;
    base[i + 2] = clamp(curve(b) * 1.07 * (1 - sh) + lift[2] * sh, 0, 1) * 255;
  }
  return { W, H, base, glow };
}
function hexToLift(h) { return hex(h).map(v => v / 255); }
function draw(cape, S, f, glowMode, face) {
  face = face || renderFace(cape, S, f);
  const w = 64 * S, h = 32 * S, px = Buffer.alloc(w * h * 4);
  // Glow images: transparent where nothing shines (Minecraft blends them, it does not add them).
  const set = (x, y, c) => { const i = (y * w + x) * 4; px[i] = clamp(c[0], 0, 255); px[i + 1] = clamp(c[1], 0, 255); px[i + 2] = clamp(c[2], 0, 255); px[i + 3] = glowMode ? clamp(Math.max(c[0], c[1], c[2]), 0, 255) : 255; };
  const buf = glowMode ? face.glow : face.base;
  const sample = (u, v) => { const x = Math.min(face.W - 1, Math.floor(u * S)), y = Math.min(face.H - 1, Math.floor(v * S)), i = (y * face.W + x) * 3; return [buf[i], buf[i + 1], buf[i + 2]]; };
  const black = [0, 0, 0], inner = glowMode ? black : hex(cape.inner), edge = glowMode ? black : cape.trim ? hex(cape.trim[1]) : mul(inner, 0.7);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const X = (x + 0.5) / S, Y = (y + 0.5) / S;
    let c = edge;
    if (X >= 1 && X < 11 && Y >= 1 && Y < 17) c = sample(X - 1, Y - 1);
    else if (X >= 12 && X < 22 && Y >= 1 && Y < 17) c = glowMode ? black : mixc(inner, mul(inner, 0.6), (Y - 1) / 16);
    else if (Y < 22 && X >= 22 && X < 46) {
      const right = X >= 36, fx = X - (right ? 36 : 24), fy = Y - 2;
      if (fy >= 0 && fx >= 0 && fx < 10) c = sample(right ? fx : 9.999 - fx, fy * 16 / 20);
    }
    set(x, y, c);
  }
  return png({ w, h, px });
}

if (require.main === module) {
const out = process.argv[2] || path.join(__dirname, '..', 'assets', 'capes');
fs.mkdirSync(out, { recursive: true });
const only = process.argv[3];
for (const [id, cape] of Object.entries(CAPES)) {
  if (only && id !== only) continue;
  if (cape.setup) cape.setup();
  const still = renderFace(cape, 32, 0);
  fs.writeFileSync(path.join(out, id + '.png'), draw(cape, 32, 0, false, still));        // 2048x1024 (face 320x512)
  fs.writeFileSync(path.join(out, id + '_glow.png'), draw(cape, 32, 0, true, still));    // what shines in the dark, full-bright in game
  for (let i = 0; i < cape.frames; i++) {
    const fr = renderFace(cape, 16, i / cape.frames);
    fs.writeFileSync(path.join(out, `${id}_${i}.png`), draw(cape, 16, i / cape.frames, false, fr));     // 1024x512 frames
    fs.writeFileSync(path.join(out, `${id}_${i}_glow.png`), draw(cape, 16, i / cape.frames, true, fr));
  }
  console.log('drew', id, cape.frames ? `(${cape.frames} frames)` : '');
}
}
module.exports = { CAPES, FRAMES: Object.fromEntries(Object.entries(CAPES).map(([k, c]) => [k, c.frames])), renderFace, draw, hex, mixc, lerp, clamp, smooth, fbm, vnoise, hash, rng, distLine, bolt };
