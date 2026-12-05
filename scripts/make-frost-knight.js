'use strict';
// Draws the "Frost Knight" skin (64x64, classic arms), PvP sweat style: black zip hoodie with the hood up, dark joggers, white
// sneakers, icy eyes, fluffy white hair and a gold crown. Clean flat shading,
// light from the top left, and the outer layer used for depth (hair, crown, hood, strings, cuffs,
// shoes). Writes the skin plus a front/back preview. Run: node scripts/make-frost-knight.js <out-dir>
const fs = require('fs');
const path = require('path');
const zlib = require('zlib');

// ---------------------------------------------------------------- palette (one letter per colour)
const PAL = {
  A: '#343946', B: '#2A2E39', C: '#20232C', D: '#171A21', E: '#0E1015',   // black hoodie, light to shadow
  i: '#9CF5FF', j: '#3FD6F2', k: '#1C8FC4',                               // ice accent
  P: '#2B3244', Q: '#1D2332', R: '#141925', S: '#0B0E15',                 // joggers and gloves
  s: '#F2D0B5', t: '#DDB08F', u: '#BC8B6A',                               // skin
  H: '#FFFFFF', I: '#E4EBF2', J: '#C3CFDC', K: '#95A6B9',                 // white hair
  e: '#E8FFFF', f: '#6EE7FF',                                             // eyes
  Y: '#FFF1A6', y: '#FFD35C', o: '#E3A33A', O: '#B06F24',                 // crown gold
  z: '#8FE6FF', Z: '#2E8FE0',                                             // crown sapphire
};

const W = 64, H = 64;
const px = Buffer.alloc(W * H * 4);   // RGBA, transparent by default
function set(x, y, hex) {
  const i = (y * W + x) * 4;
  px[i] = parseInt(hex.slice(1, 3), 16); px[i + 1] = parseInt(hex.slice(3, 5), 16); px[i + 2] = parseInt(hex.slice(5, 7), 16); px[i + 3] = 255;
}
const mirror = rows => rows.map(r => [...r].reverse().join(''));
const blank = (w, n) => Array(n).fill('.'.repeat(w));
const pad = (rows, w, n) => [...rows, ...blank(w, n - rows.length)];

// Paints a box whose texture starts at (ox, oy), sized w x h x d, from { top, bottom, right, front, left, back } maps.
// right: the player's right side (left edge = back); left: the player's left side (left edge = front).
function box(ox, oy, w, h, d, faces) {
  const rects = {
    top: [ox + d, oy, w, d], bottom: [ox + d + w, oy, w, d],
    right: [ox, oy + d, d, h], front: [ox + d, oy + d, w, h],
    left: [ox + d + w, oy + d, d, h], back: [ox + 2 * d + w, oy + d, w, h],
  };
  for (const [name, rows] of Object.entries(faces)) {
    if (!rows) continue;
    const [x0, y0, fw, fh] = rects[name];
    if (rows.length !== fh || rows.some(r => r.length !== fw)) throw new Error(`box ${ox},${oy} ${name}: map must be ${fw}x${fh}`);
    rows.forEach((row, v) => [...row].forEach((ch, u) => {
      if (ch === '.') return;
      if (!PAL[ch]) throw new Error(`unknown colour '${ch}' in box ${ox},${oy} ${name}`);
      set(x0 + u, y0 + v, PAL[ch]);
    }));
  }
}
// Limb maps come as { front, back, outer, inner }; the outer side is the right face on the right
// limb and the left face (mirrored) on the left limb.
const limb = (a, rightSide) => ({ top: a.top, bottom: a.bottom, front: a.front, back: a.back,
  right: rightSide ? a.outer : a.inner && mirror(a.inner), left: rightSide ? a.inner : a.outer && mirror(a.outer) });

// ---------------------------------------------------------------- head: white hair under the hood, icy eyes
const HEAD_SIDE = ['HHIHHHIH', 'IHHIHIHI', 'JIHJIHss', 'KJIKJsss', 'KJJKstts', 'KJJKtsss', 'KJKJttss', 'KKJKuttt'];
box(0, 0, 8, 8, 8, {
  top: ['HHIHHIHH', 'IHHIHHIH', 'HIHJHIHI', 'IHIHHIHH', 'HHIHIHJH', 'IHJHHIHI', 'HIHHIHHI', 'IHHIHHIH'],
  bottom: ['uttttttu', ...Array(6).fill('tttttttt'), 'uttttttu'],
  front: ['HHIHHIHH', 'IHJIIJHI', 'uttttttu', 'uefuufeu', 'tsssssst', 'tsssssst', 'tsssssst', 'uttttttu'],
  right: HEAD_SIDE,
  left: mirror(HEAD_SIDE),
  back: ['HHIHHIHH', 'IHHIHHIH', 'HIHJHIHI', 'IJHIJHJI', 'JIJKJIJJ', 'JJKJJKJJ', 'KJKJKJKJ', 'KKJKKJKK'],
});
// Hat layer: the hood, up, framing the face, with the crown worn over it.
const CROWN = ['YAAYYAAY', 'yoyyoyoO'];
const HOOD_SIDE = [...CROWN, 'CBBAAAAA', 'CBBAAAAA', 'CBAAAAAB', 'CBAAAAAB', 'CCBAAABB', 'DCCBBBCC'];
box(32, 0, 8, 8, 8, {
  top: ['YyyoOyyY', 'yBAAAABo', 'oBAAAABO', 'yBAAAABo', 'yBAAAABo', 'oBAAAABO', 'yBAAAABo', 'YoyyyyoY'],
  front: ['YAAYYAAY', 'yoyzZyoO', 'CBAAAABC', 'B......B', 'B......B', 'B......B', 'C......C', 'C......C'],
  right: HOOD_SIDE,
  left: mirror(HOOD_SIDE).map(r => r.replace(/A/g, 'B')),
  back: [...CROWN, 'CBAAAABC', 'CBAAAABC', 'CBAAAABC', 'CCBAABCC', 'DCCBBCCD', 'EDDCCDDE'],
});

// ---------------------------------------------------------------- body: black zip hoodie
const BODY_SIDE = ['CBBA', 'CBBA', 'CBAA', 'CBAA', 'CBAA', 'CBAA', 'CBAA', 'CBAA', 'CBBA', 'CCBB', 'CCBB', 'EDDD'];
const BODY_SIDE_DARK = ['DCCB', 'DCCB', 'DCBB', 'DCBB', 'DCBB', 'DCBB', 'DCBB', 'DCBB', 'DCCB', 'DDCC', 'DDCC', 'EEDD'];
box(16, 16, 8, 12, 4, {
  top: ['CBBBBBBC', 'BAAAAAAB', 'BAAAAAAB', 'CBBBBBBC'],
  bottom: Array(4).fill('EDDDDDDE'),
  front: ['DCBAABCD', 'CBAAKABC', 'BAAAIAAB', 'BAAAKAAC', 'BAAAKAAC', 'BAAAKAAC', 'BAAAKAAC', 'BAAAKAAC',
    'BCDDKDCC', 'BDCCKCDC', 'CDCCKCDD', 'EDDDDDDE'],
  right: BODY_SIDE,
  left: mirror(BODY_SIDE_DARK),
  back: ['DCBBBBCD', 'CBBAABBC', 'CBAAAABC', 'CBAAAABC', 'CBAAAABC', 'CBAAAABC', 'CBAAAABC', 'CBAAAABC',
    'CBBAABBC', 'CBBBBBBC', 'CCBBBBCC', 'EDDDDDDE'],
});
// Jacket layer: the collar, dangling strings, the waistband.
box(16, 32, 8, 12, 4, {
  top: ['DCBBBBCD', 'CB....BC', 'CB....BC', 'DC....CD'],
  front: pad(['DC....CD', '.A....A.', '.A....A.', '.B....B.', ...blank(8, 7), 'EDDDDDDE'], 8, 12),
  back: pad(['DCBBBBCD', '.DCCCCD.', ...blank(8, 9), 'EDDDDDDE'], 8, 12),
  right: pad(['DC..', ...blank(4, 10), 'EDDD'], 4, 12),
  left: pad(['..CD', ...blank(4, 10), 'DDDE'], 4, 12),
});

// ---------------------------------------------------------------- arms: sleeves with an ice stripe and cuff, black gloves
const ARM = {
  top: ['BAAB', 'BAAB', 'BBBB', 'CBBC'],
  bottom: ['SRRS', 'RQQR', 'RQQR', 'SRRS'],
  front: ['BAAB', 'BAAC', 'BAAC', 'BAAC', 'BAAC', 'CBBC', 'BAAC', 'BAAC', 'jjjk', 'DCCD', 'RQQS', 'QRQS'],
  outer: ['BAjB', 'BAjC', 'BAjC', 'BAjC', 'BAjC', 'CBjC', 'BAjC', 'BAjC', 'jjjk', 'DCCD', 'RQQS', 'QRQS'],
  back: ['CBBC', 'CBBC', 'CBBD', 'CBBD', 'CBBD', 'DCCD', 'CBBD', 'CBBD', 'jkkk', 'DDDE', 'SRRS', 'RSRS'],
  inner: ['DCCD', 'DCCD', 'DCCD', 'DCCD', 'DCCD', 'DDDD', 'DCCD', 'DCCD', 'kkkk', 'EDDE', 'SRRS', 'RSRS'],
};
const CUFF = {
  front: pad([...blank(4, 8), 'jjjk', 'DCCD'], 4, 12), outer: pad([...blank(4, 8), 'jjjk', 'DCCD'], 4, 12),
  back: pad([...blank(4, 8), 'jkkk', 'DDDE'], 4, 12), inner: pad([...blank(4, 8), 'kkkk', 'EDDE'], 4, 12),
};
box(40, 16, 4, 12, 4, limb(ARM, true));
box(32, 48, 4, 12, 4, limb(ARM, false));
box(40, 32, 4, 12, 4, limb(CUFF, true));
box(48, 48, 4, 12, 4, limb(CUFF, false));

// ---------------------------------------------------------------- legs: dark joggers with a white stripe, white sneakers
const LEG = {
  top: ['QPPQ', 'QPPQ', 'QPPQ', 'QPPQ'],
  bottom: ['kkkk', 'kjjk', 'kjjk', 'kkkk'],
  front: ['QPPQ', 'QPPR', 'QPPR', 'QPPR', 'RQQR', 'QPPR', 'QPPR', 'QPPR', 'RQQS', 'IHHJ', 'IHjJ', 'jjjk'],
  outer: ['QPIR', 'QPIR', 'QPIR', 'QPIR', 'RQIR', 'QPIR', 'QPIR', 'QPIR', 'RQJS', 'IHHI', 'HjjI', 'kjjj'],
  back: ['RQQR', 'RQQR', 'RQQR', 'RQQR', 'SRRS', 'RQQR', 'RQQR', 'RQQR', 'SRRS', 'JIIJ', 'KJJK', 'kjjk'],
  inner: ['RQQS', 'RQQS', 'RQQS', 'RQQS', 'SRRS', 'RQQS', 'RQQS', 'RQQS', 'SRRS', 'JIIK', 'JJJK', 'kjjk'],
};
const SHOES = {
  front: pad([...blank(4, 8), 'RQQS', 'IHHJ', 'IHjJ', 'jjjk'], 4, 12), outer: pad([...blank(4, 8), 'RQJS', 'IHHI', 'HjjI', 'kjjj'], 4, 12),
  back: pad([...blank(4, 8), 'SRRS', 'JIIJ', 'KJJK', 'kjjk'], 4, 12), inner: pad([...blank(4, 8), 'SRRS', 'JIIK', 'JJJK', 'kjjk'], 4, 12),
};
box(0, 16, 4, 12, 4, limb(LEG, true));
box(16, 48, 4, 12, 4, limb(LEG, false));
box(0, 32, 4, 12, 4, limb(SHOES, true));
box(0, 48, 4, 12, 4, limb(SHOES, false));

// ---------------------------------------------------------------- PNG output
function png(w, h, buf) {
  const stride = w * 4 + 1, raw = Buffer.alloc(stride * h);
  for (let y = 0; y < h; y++) buf.copy(raw, y * stride + 1, y * w * 4, (y + 1) * w * 4);
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type, 'ascii'), data]);
    const len = Buffer.alloc(4), crc = Buffer.alloc(4);
    len.writeUInt32BE(data.length); crc.writeUInt32BE(zlib.crc32(body) >>> 0);
    return Buffer.concat([len, body, crc]);
  };
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

// Front and back views (base + overlay), scaled up, for a quick look.
function preview(scale) {
  const PW = 16 * 2 + 4, PH = 32, out = Buffer.alloc(PW * scale * PH * scale * 4);
  const put = (x, y, sx, sy) => {
    const i = (sy * W + sx) * 4; if (!px[i + 3]) return;
    for (let dy = 0; dy < scale; dy++) for (let dx = 0; dx < scale; dx++) px.copy(out, ((y * scale + dy) * PW * scale + x * scale + dx) * 4, i, i + 4);
  };
  const blit = (dx, dy, sx, sy, w, h) => { for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) put(dx + x, dy + y, sx + x, sy + y); };
  const view = (ox, back) => {
    const f = back
      ? { head: [24, 8], hat: [56, 8], body: [32, 20], jacket: [32, 36], rArm: [52, 20], rSleeve: [52, 36], lArm: [44, 52], lSleeve: [60, 52], rLeg: [12, 20], rPants: [12, 36], lLeg: [28, 52], lPants: [12, 52] }
      : { head: [8, 8], hat: [40, 8], body: [20, 20], jacket: [20, 36], rArm: [44, 20], rSleeve: [44, 36], lArm: [36, 52], lSleeve: [52, 52], rLeg: [4, 20], rPants: [4, 36], lLeg: [20, 52], lPants: [4, 52] };
    const [ra, la, rl, ll] = back ? [[12, 8], [0, 8], [8, 20], [4, 20]] : [[0, 8], [12, 8], [4, 20], [8, 20]];
    blit(ox + 4, 0, ...f.head, 8, 8); blit(ox + 4, 0, ...f.hat, 8, 8);
    blit(ox + 4, 8, ...f.body, 8, 12); blit(ox + 4, 8, ...f.jacket, 8, 12);
    blit(ox + ra[0], ra[1], ...f.rArm, 4, 12); blit(ox + ra[0], ra[1], ...f.rSleeve, 4, 12);
    blit(ox + la[0], la[1], ...f.lArm, 4, 12); blit(ox + la[0], la[1], ...f.lSleeve, 4, 12);
    blit(ox + rl[0], rl[1], ...f.rLeg, 4, 12); blit(ox + rl[0], rl[1], ...f.rPants, 4, 12);
    blit(ox + ll[0], ll[1], ...f.lLeg, 4, 12); blit(ox + ll[0], ll[1], ...f.lPants, 4, 12);
  };
  view(0, false); view(20, true);
  return png(PW * scale, PH * scale, out);
}

const outDir = process.argv[2] || '.';
fs.mkdirSync(outDir, { recursive: true });
fs.writeFileSync(path.join(outDir, 'frost-knight.png'), png(W, H, px));
fs.writeFileSync(path.join(outDir, 'frost-knight-preview.png'), preview(12));
console.log('wrote', path.join(outDir, 'frost-knight.png'));
