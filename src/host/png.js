'use strict';
// The bit of Electron's nativeImage Orbit uses (decode, BGRA bitmap, resize, encode), in plain Node for the
// Edge-hosted launcher. 8-bit and 16-bit PNGs of every colour type; no interlaced (Adam7) PNGs.
const zlib = require('zlib');
const fs = require('fs');

const SIG = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
const CRC = (() => { const t = new Int32Array(256); for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c; } return t; })();
function crc(buf) { let c = -1; for (const b of buf) c = CRC[(c ^ b) & 255] ^ (c >>> 8); return (c ^ -1) >>> 0; }

/** PNG bytes -> { width, height, rgba }. */
function decode(png) {
  if (!Buffer.isBuffer(png) || png.length < 8 || !png.subarray(0, 8).equals(SIG)) throw new Error('Not a PNG.');
  let w = 0, h = 0, depth = 0, type = 0, interlace = 0, pal = null, trns = null;
  const idat = [];
  for (let o = 8; o + 8 <= png.length;) {
    const len = png.readUInt32BE(o), kind = png.toString('latin1', o + 4, o + 8), d = png.subarray(o + 8, o + 8 + len);
    if (kind === 'IHDR') { w = d.readUInt32BE(0); h = d.readUInt32BE(4); depth = d[8]; type = d[9]; interlace = d[12]; }
    else if (kind === 'PLTE') pal = d;
    else if (kind === 'tRNS') trns = d;
    else if (kind === 'IDAT') idat.push(d);
    else if (kind === 'IEND') break;
    o += 12 + len;
  }
  if (!w || !h || interlace) throw new Error('Unsupported PNG.');
  const ch = { 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 }[type];
  const bpp = Math.max(1, (ch * depth) >> 3), stride = (w * ch * depth + 7) >> 3;
  const raw = zlib.inflateSync(Buffer.concat(idat));
  const px = Buffer.alloc(stride * h);
  let prev = Buffer.alloc(stride);
  for (let y = 0; y < h; y++) {
    const f = raw[y * (stride + 1)], line = raw.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1)), out = px.subarray(y * stride, (y + 1) * stride);
    for (let i = 0; i < stride; i++) {
      const a = i >= bpp ? out[i - bpp] : 0, b = prev[i], c = i >= bpp ? prev[i - bpp] : 0;
      let v = line[i];
      if (f === 1) v += a; else if (f === 2) v += b; else if (f === 3) v += (a + b) >> 1;
      else if (f === 4) { const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c); v += pa <= pb && pa <= pc ? a : pb <= pc ? b : c; }
      out[i] = v;
    }
    prev = out;
  }
  const rgba = Buffer.alloc(w * h * 4);
  const sample = (y, i) => {   // channel sample i of row y, scaled to 8 bits
    const row = y * stride;
    if (depth === 8) return px[row + i];
    if (depth === 16) return px[row + i * 2];
    const bits = i * depth, v = (px[row + (bits >> 3)] >> (8 - depth - (bits & 7))) & ((1 << depth) - 1);
    return type === 3 ? v : Math.round(v * 255 / ((1 << depth) - 1));
  };
  const raw16 = (y, i) => (depth === 16 ? px.readUInt16BE(y * stride + i * 2) : sample(y, i));
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const o = (y * w + x) * 4, s = x * ch;
    if (type === 3) { const k = sample(y, x); rgba[o] = pal[k * 3]; rgba[o + 1] = pal[k * 3 + 1]; rgba[o + 2] = pal[k * 3 + 2]; rgba[o + 3] = trns && k < trns.length ? trns[k] : 255; }
    else if (type === 0 || type === 4) { const g = sample(y, s); rgba[o] = rgba[o + 1] = rgba[o + 2] = g; rgba[o + 3] = type === 4 ? sample(y, s + 1) : trns && raw16(y, s) === trns.readUInt16BE(0) ? 0 : 255; }
    else {
      rgba[o] = sample(y, s); rgba[o + 1] = sample(y, s + 1); rgba[o + 2] = sample(y, s + 2);
      rgba[o + 3] = type === 6 ? sample(y, s + 3) : trns && raw16(y, s) === trns.readUInt16BE(0) && raw16(y, s + 1) === trns.readUInt16BE(2) && raw16(y, s + 2) === trns.readUInt16BE(4) ? 0 : 255;
    }
  }
  return { width: w, height: h, rgba };
}

function chunk(kind, data) {
  const b = Buffer.alloc(12 + data.length);
  b.writeUInt32BE(data.length, 0); b.write(kind, 4, 'latin1'); data.copy(b, 8);
  b.writeUInt32BE(crc(b.subarray(4, 8 + data.length)), 8 + data.length);
  return b;
}
/** RGBA -> PNG bytes (filter "up" on every row: small enough, simple). */
function encode(width, height, rgba) {
  const stride = width * 4, raw = Buffer.alloc((stride + 1) * height);
  for (let y = 0; y < height; y++) {
    raw[y * (stride + 1)] = 2;
    for (let i = 0; i < stride; i++) raw[y * (stride + 1) + 1 + i] = rgba[y * stride + i] - (y ? rgba[(y - 1) * stride + i] : 0);
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0); ihdr.writeUInt32BE(height, 4); ihdr[8] = 8; ihdr[9] = 6;
  return Buffer.concat([SIG, chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

/** Area-average when shrinking, bilinear when growing, with premultiplied alpha so edges stay clean. */
function resize(src, sw, sh, dw, dh) {
  const out = Buffer.alloc(dw * dh * 4);
  const sx = sw / dw, sy = sh / dh;
  for (let y = 0; y < dh; y++) for (let x = 0; x < dw; x++) {
    let r = 0, g = 0, b = 0, a = 0, n = 0;
    if (sx >= 1 && sy >= 1) {
      const x0 = x * sx, x1 = x0 + sx, y0 = y * sy, y1 = y0 + sy;
      for (let yy = Math.floor(y0); yy < Math.ceil(y1); yy++) {
        const wy = Math.min(y1, yy + 1) - Math.max(y0, yy);
        for (let xx = Math.floor(x0); xx < Math.ceil(x1); xx++) {
          const wgt = wy * (Math.min(x1, xx + 1) - Math.max(x0, xx)), o = (Math.min(sh - 1, yy) * sw + Math.min(sw - 1, xx)) * 4, al = src[o + 3] * wgt;
          r += src[o] * al; g += src[o + 1] * al; b += src[o + 2] * al; a += al; n += wgt;
        }
      }
    } else {
      const fx = Math.max(0, Math.min(sw - 1, (x + 0.5) * sx - 0.5)), fy = Math.max(0, Math.min(sh - 1, (y + 0.5) * sy - 0.5));
      const x0 = Math.floor(fx), y0 = Math.floor(fy), x1 = Math.min(sw - 1, x0 + 1), y1 = Math.min(sh - 1, y0 + 1), tx = fx - x0, ty = fy - y0;
      for (const [xx, yy, wgt] of [[x0, y0, (1 - tx) * (1 - ty)], [x1, y0, tx * (1 - ty)], [x0, y1, (1 - tx) * ty], [x1, y1, tx * ty]]) {
        const o = (yy * sw + xx) * 4, al = src[o + 3] * wgt;
        r += src[o] * al; g += src[o + 1] * al; b += src[o + 2] * al; a += al; n += wgt;
      }
    }
    const o = (y * dw + x) * 4;
    if (a > 0) { out[o] = Math.round(r / a); out[o + 1] = Math.round(g / a); out[o + 2] = Math.round(b / a); }
    out[o + 3] = Math.round(a / n);
  }
  return out;
}

class Image {
  constructor(width = 0, height = 0, rgba = Buffer.alloc(0)) { this.w = width; this.h = height; this.rgba = rgba; }
  isEmpty() { return !this.w; }
  getSize() { return { width: this.w, height: this.h }; }
  toBitmap() { const b = Buffer.from(this.rgba); for (let i = 0; i < b.length; i += 4) { const t = b[i]; b[i] = b[i + 2]; b[i + 2] = t; } return b; }   // BGRA, like Electron
  getBitmap() { return this.toBitmap(); }
  toPNG() { return encode(this.w, this.h, this.rgba); }
  toDataURL() { return 'data:image/png;base64,' + this.toPNG().toString('base64'); }
  resize({ width, height }) {
    const dw = Math.max(1, Math.round(width || (height * this.w) / this.h)), dh = Math.max(1, Math.round(height || (width * this.h) / this.w));
    return new Image(dw, dh, resize(this.rgba, this.w, this.h, dw, dh));
  }
}
const nativeImage = {
  createEmpty: () => new Image(),
  createFromBuffer: buf => { try { const d = decode(buf); return new Image(d.width, d.height, d.rgba); } catch { return new Image(); } },
  createFromPath: file => { try { return nativeImage.createFromBuffer(fs.readFileSync(file)); } catch { return new Image(); } },
  createFromBitmap: (bgra, { width, height }) => { const img = new Image(width, height, Buffer.from(bgra)); img.rgba = img.toBitmap(); return img; },   // swap back to RGBA
};

module.exports = { nativeImage, decode, encode };

if (require.main === module) {   // self-check: node src/host/png.js
  const assert = require('assert');
  const rgba = Buffer.alloc(4 * 4 * 4); for (let i = 0; i < 16; i++) rgba.set([i * 16, 255 - i * 16, 7, i % 2 ? 255 : 128], i * 4);
  const back = decode(encode(4, 4, rgba));
  assert.deepEqual([back.width, back.height], [4, 4]); assert.ok(back.rgba.equals(rgba));
  const img = nativeImage.createFromBitmap(new Image(4, 4, rgba).toBitmap(), { width: 4, height: 4 });
  assert.ok(img.rgba.equals(rgba));
  const half = img.resize({ width: 2, height: 2 }); assert.deepEqual(half.getSize(), { width: 2, height: 2 });
  assert.equal(img.resize({ width: 8, height: 8 }).getSize().width, 8);
  const ui = require('path').join(__dirname, '..', '..', 'ui', 'orbit.png');
  if (fs.existsSync(ui)) { const im = nativeImage.createFromPath(ui); assert.ok(!im.isEmpty()); assert.ok(decode(im.resize({ width: 64, height: 64 }).toPNG()).width === 64); }
  console.log('png self-check ok');
}
