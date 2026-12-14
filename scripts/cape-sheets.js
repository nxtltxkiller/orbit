'use strict';
// Build step (scripts/build-agent.ps1): packs each animated cape's frames (<id>_0.png .. <id>_N.png, and the
// <id>_<i>_glow.png glow frames) into one sprite sheet, frames stacked top to bottom: <id>.sheet.png and
// <id>.glow-sheet.png. The game reads the frame count from the sheet's shape (height / (width / 2)) and cuts the
// frames itself (Capes.java), so the jar holds ~2 files per cape instead of ~26.
// Run: node scripts/cape-sheets.js <capes dir>   (rewrites the dir in place: only ever run it on the build copy)
const fs = require('fs');
const path = require('path');
const zlib = require('zlib');
const { png } = require('../src/menutheme');

/** 8-bit RGB / RGBA, non-interlaced PNG -> { w, h, px: RGBA Buffer }. */
function decode(buf) {
  let p = 8, w = 0, h = 0, type = 0;
  const idat = [];
  while (p < buf.length) {
    const len = buf.readUInt32BE(p), kind = buf.toString('latin1', p + 4, p + 8), data = buf.subarray(p + 8, p + 8 + len);
    if (kind === 'IHDR') {
      w = data.readUInt32BE(0); h = data.readUInt32BE(4); type = data[9];
      if (data[8] !== 8 || data[12] !== 0 || (type !== 6 && type !== 2)) throw new Error('unsupported PNG (need 8-bit RGB/RGBA, not interlaced)');
    } else if (kind === 'IDAT') idat.push(data);
    else if (kind === 'IEND') break;
    p += 12 + len;
  }
  const bpp = type === 6 ? 4 : 3, stride = w * bpp, raw = zlib.inflateSync(Buffer.concat(idat)), out = Buffer.alloc(w * h * 4);
  let prev = Buffer.alloc(stride);
  for (let y = 0; y < h; y++) {
    const f = raw[y * (stride + 1)], line = Buffer.from(raw.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1)));
    for (let i = 0; i < stride; i++) {
      const a = i >= bpp ? line[i - bpp] : 0, b = prev[i], c = i >= bpp ? prev[i - bpp] : 0;
      let add = 0;
      if (f === 1) add = a; else if (f === 2) add = b; else if (f === 3) add = (a + b) >> 1;
      else if (f === 4) { const q = a + b - c, pa = Math.abs(q - a), pb = Math.abs(q - b), pc = Math.abs(q - c); add = pa <= pb && pa <= pc ? a : pb <= pc ? b : c; }
      line[i] = (line[i] + add) & 255;
    }
    for (let x = 0; x < w; x++) {
      const o = (y * w + x) * 4;
      out[o] = line[x * bpp]; out[o + 1] = line[x * bpp + 1]; out[o + 2] = line[x * bpp + 2]; out[o + 3] = bpp === 4 ? line[x * bpp + 3] : 255;
    }
    prev = line;
  }
  return { w, h, px: out };
}

/** Stacks the frames into one image; every frame must be the same size. */
function stack(frames) {
  const { w, h } = frames[0];
  if (frames.some(f => f.w !== w || f.h !== h)) throw new Error('frames differ in size');
  return { w, h: h * frames.length, px: Buffer.concat(frames.map(f => f.px)) };
}

function run(dir) {
  const names = new Set(fs.readdirSync(dir));
  let sheets = 0;
  for (const n of names) {
    const m = /^(.+)_0(_glow)?\.png$/.exec(n);
    if (!m) continue;
    const [, id, glow = ''] = m, files = [];
    for (let i = 0; names.has(`${id}_${i}${glow}.png`); i++) files.push(path.join(dir, `${id}_${i}${glow}.png`));
    if (files.length < 2) continue;
    fs.writeFileSync(path.join(dir, `${id}.${glow ? 'glow-' : ''}sheet.png`), png(stack(files.map(f => decode(fs.readFileSync(f))))));
    for (const f of files) fs.unlinkSync(f);
    sheets++;
  }
  return sheets;
}

module.exports = { decode, stack, run };

if (require.main === module) {
  if (process.argv[2] === '--selftest') {
    const assert = require('assert');
    const a = { w: 2, h: 1, px: Buffer.from([1, 2, 3, 255, 4, 5, 6, 128]) }, b = { w: 2, h: 1, px: Buffer.from([7, 8, 9, 255, 10, 11, 12, 0]) };
    const back = decode(png(stack([a, b])));
    assert.deepStrictEqual([back.w, back.h], [2, 2]);
    assert.deepStrictEqual([...back.px], [...a.px, ...b.px]);
    console.log('sheets ok');
  } else {
    if (!process.argv[2]) throw new Error('usage: node scripts/cape-sheets.js <capes dir>');
    console.log(run(process.argv[2]) + ' cape sheets');
  }
}
