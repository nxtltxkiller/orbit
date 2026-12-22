'use strict';
// Orbit capes: Orbit's own capes, drawn for every player who uses Orbit, with no server. The cape
// rides inside the player's skin, in pixels Minecraft never draws (the 8x8 corner at 0,0 of the
// head texture), and Orbit's in-game agent reads it back from every skin the game downloads.
// Players without Orbit just see the normal skin. Rare capes carry an Ed25519 signature from the
// Orbit owner's key over the player's UUID, so they can't be claimed or copied to another account.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

// The order is part of the skin marker (a cape is stored as its index): only ever append.
// It must match CAPES in agent/src/orbit/agent/Capes.java.
const CATALOG = [
  { id: 'orbit', name: 'Orbit', rare: false, frames: 12 },
  { id: 'frost', name: 'Frost', rare: false, frames: 12 },
  { id: 'ember', name: 'Ember', rare: false, frames: 12 },
  { id: 'void', name: 'Void', rare: false, frames: 12 },
  { id: 'founder', name: 'Founder', rare: true, frames: 12 },
  { id: 'glacier', name: 'Glacier', rare: true, frames: 12 },
  { id: 'aurora', name: 'Aurora', rare: true, frames: 12 },
  // Drawn by scripts/capes (1280x640). They move through <id>.live.jpg, which only the native launcher and the game read; here they stand still.
  { id: 'lightning', name: 'Lightning', rare: true, frames: 12 },
  { id: 'trapper', name: 'Trapper', rare: true, frames: 12 },
  { id: 'inferno', name: 'Inferno', rare: true, frames: 12 },
  { id: 'nebula', name: 'Nebula', rare: true, frames: 12 },
  { id: 'cyber', name: 'Cyber', rare: true, frames: 12 },
  { id: 'bloodmoon', name: 'Blood Moon', rare: true, frames: 12 },
  { id: 'sakura', name: 'Sakura', rare: true, frames: 12 },
  { id: 'dragon', name: 'Dragon Eye', rare: true, frames: 12 },
  { id: 'jobapp', name: 'Job Cape', rare: false, frames: 12 },   // keep order: only append
  { id: 'serpent', name: 'Serpent Blade', rare: true, frames: 12 },   // the meme cape: scripts/make-jobapp.py
];
// The cape pack (scripts/make-cape-pack.js): appended in pack.txt order, the same order the game uses. Free, animated.
try {
  const pack = require('fs').readFileSync(require('path').join(__dirname, '..', 'assets', 'capes', 'pack.txt'), 'utf8');
  for (const line of pack.split(String.fromCharCode(10))) {
    const [id, frames, ...words] = line.trim().split(/\s+/);
    if (!id) continue;
    const name = words.length ? words.join(' ') : id.replace(/^pack-/, '').split('-').map(w => w[0].toUpperCase() + w.slice(1)).join(' ');
    CATALOG.push({ id, name, rare: id === 'pack-centurion-gold' || id === 'pack-ceo-gold', frames: +frames || 0, pack: true });   // Centurion (100 h) and CEO (staff): giftable codes
  }
} catch (e) { console.log('[capes] no cape pack:', e.message); }
// The shoulder bunny's looks, in marker order: only ever append. Must match VARIANTS in Pets.java.
const PET_VARIANTS = [
  { id: 'snow', name: 'Snow' }, { id: 'storm', name: 'Storm' }, { id: 'trapper', name: 'Trapper' }, { id: 'midnight', name: 'Midnight' },
  { id: 'skin', name: 'My skin', fromSkin: true },   // dressed in the wearer's own skin (built in game and in the preview)
  { id: 'chick', name: 'Baby chicken', duck: true },   // the new yellow chick: Orbit's own box model (CHICK in scene.js / Pets.java)
];
const BUNNY = 'bunny', BUNNY_CODE = 200;   // codes for the bunny start with this byte instead of a cape index
const PUBLIC_KEY = crypto.createPublicKey({
  key: Buffer.from('MCowBQYDK2VwAyEAOGacD3fcCUNiqyjeKubmV6OBWH25Z4c36zVxAJGqt34=', 'base64'), format: 'der', type: 'spki',
});
const DIR = path.join(__dirname, '..', 'assets', 'capes');
const PET_DIR = path.join(__dirname, '..', 'assets', 'pets');

const message = (uuid, id) => Buffer.from(id === BUNNY
  ? `orbit-pet:${String(uuid).replace(/-/g, '').toLowerCase()}:bunny`
  : `orbit-cape:${String(uuid).replace(/-/g, '').toLowerCase()}:${id}`);
function verify(uuid, id, sig) {
  try { return crypto.verify(null, message(uuid, id), PUBLIC_KEY, Buffer.from(sig)); } catch { return false; }
}

// ---------------------------------------------------------------- owner side (the PC holding the signing key)
const OWNER_DIR = path.join(require('os').homedir(), '.orbit-owner');
const OWNER_KEY = path.join(OWNER_DIR, 'cape-signing-key.pem');
const GRANTS = path.join(OWNER_DIR, 'granted.json');
/** The owner's private key, or null on every other PC. */
function ownerKey() {
  try { return crypto.createPrivateKey(fs.readFileSync(OWNER_KEY)); } catch { return null; }
}
/** Signs a rare cape for one account and returns its code. */
function makeCode(key, uuid, id) {
  const idx = id === BUNNY ? BUNNY_CODE : CATALOG.findIndex(c => c.id === id && c.rare);
  if (idx < 0) throw new Error('Pick a rare cape or the bunny.');
  return 'ORBIT-' + Buffer.concat([Buffer.from([idx]), crypto.sign(null, message(uuid, id), key)]).toString('base64url');
}
/** Codes the owner has made: [{ name, uuid, cape, code, at }], newest first. */
function grants() {
  try { return JSON.parse(fs.readFileSync(GRANTS, 'utf8')); } catch { return []; }
}
function recordGrant(g) {
  const list = [g, ...grants().filter(x => !(x.uuid === g.uuid && x.cape === g.cape))];
  fs.writeFileSync(GRANTS, JSON.stringify(list, null, 2));
  return list;
}

/** An owner-issued code: "ORBIT-" + base64url(cape index byte + 64-byte signature). */
function decodeCode(code) {
  const b = Buffer.from(String(code || '').trim().replace(/^ORBIT-/i, ''), 'base64url');
  if (b.length !== 65 || (!CATALOG[b[0]] && b[0] !== BUNNY_CODE)) throw new Error("That isn't an Orbit cape code.");
  return { id: b[0] === BUNNY_CODE ? BUNNY : CATALOG[b[0]].id, sig: b.subarray(1) };
}

// Marker: 'ORB', version 1, cape index, flags (1 = signed), 64-byte signature: 70 bytes, three per
// pixel (R, G, B), row by row through the corner's first 24 pixels. The pixels are opaque so no
// image tool or upload step drops their colour.
const MAGIC = Buffer.from('ORB');
function marker(id, sig) {
  const idx = CATALOG.findIndex(c => c.id === id);
  if (idx < 0) throw new Error('Unknown cape.');
  const m = Buffer.alloc(72);
  MAGIC.copy(m, 0);
  m[3] = 1; m[4] = idx; m[5] = sig ? 1 : 0;
  if (sig) Buffer.from(sig).copy(m, 6);
  return m;
}

// Pet block, right after the cape marker (pixels 24-47): 'PET', version 1, pet 1 (bunny), look, 64-byte signature.
function petMarker(variant, sig, seat) {
  const v = PET_VARIANTS.findIndex(p => p.id === variant);
  if (v < 0) throw new Error('Unknown bunny look.');
  const m = Buffer.alloc(72);
  Buffer.from('PET').copy(m, 0);
  m[3] = 1; m[4] = 1; m[5] = v;
  Buffer.from(sig).copy(m, 6);
  m[70] = seat === 'head' ? 1 : 0;   // where it sits: 0 shoulder, 1 on the head
  return m;
}

/** The skin PNG with its cape marker replaced (id null = no Orbit cape) and its bunny (pet: { variant, sig } or null). */
function stamp(png, id, sig, pet) {
  const { nativeImage } = require('electron');   // loaded here so owner scripts can use this file from plain Node
  const img = nativeImage.createFromBuffer(png);
  const { width, height } = img.getSize();
  if (width !== 64) throw new Error('Unexpected skin size.');
  const bmp = Buffer.from(img.toBitmap());   // BGRA
  for (let y = 0; y < 8; y++) bmp.fill(0, y * width * 4, (y * width + 8) * 4);
  if (id) {
    const m = marker(id, sig);
    for (let i = 0; i < 24; i++) {
      const o = ((i >> 3) * width + (i & 7)) * 4;
      bmp[o + 2] = m[i * 3]; bmp[o + 1] = m[i * 3 + 1]; bmp[o] = m[i * 3 + 2]; bmp[o + 3] = 255;
    }
  }
  if (pet) {
    const m = petMarker(pet.variant, pet.sig, pet.seat);
    for (let i = 0; i < 24; i++) {
      const o = (((i + 24) >> 3) * width + ((i + 24) & 7)) * 4;
      bmp[o + 2] = m[i * 3]; bmp[o + 1] = m[i * 3 + 1]; bmp[o] = m[i * 3 + 2]; bmp[o + 3] = 255;
    }
  }
  return nativeImage.createFromBitmap(bmp, { width, height }).toPNG();
}

/** The Orbit cape stamped into a skin PNG, or null. */
function read(png) {
  const { nativeImage } = require('electron');   // loaded here so owner scripts can use this file from plain Node
  const img = nativeImage.createFromBuffer(png);
  const { width } = img.getSize();
  const bmp = img.toBitmap(), m = Buffer.alloc(72);
  for (let i = 0; i < 24; i++) {
    const o = ((i >> 3) * width + (i & 7)) * 4;
    m[i * 3] = bmp[o + 2]; m[i * 3 + 1] = bmp[o + 1]; m[i * 3 + 2] = bmp[o];
  }
  if (!m.subarray(0, 3).equals(MAGIC) || m[3] !== 1 || !CATALOG[m[4]]) return null;
  return { id: CATALOG[m[4]].id, sig: m[5] ? m.subarray(6, 70) : null };
}

/** The catalogue for one account: which rare capes its codes unlock. codes: { capeId: base64 sig }. */
// Electron loads the page from disk (file: links); the Edge-hosted launcher serves the app folder over http.
const fileUrl = f => (process.versions.electron ? require('url').pathToFileURL(f).href : '/' + path.relative(path.join(__dirname, '..'), f).split(path.sep).join('/'));
// Winter calendar capes: earned by days played or bought with points in game (the agent writes ~/.orbit/winter.properties).
function winterOwned() {
  try { const m = fs.readFileSync(path.join(require('os').homedir(), '.orbit', 'winter.properties'), 'utf8').match(/^owned=(.*)$/m); return new Set(m ? m[1].split(',').filter(Boolean) : []); } catch { return new Set(); }
}
function list(uuid, codes = {}) {
  const winter = winterOwned();
  return CATALOG.map(c => ({
    ...c,
    unlocked: (!require('./winter').IDS.has(c.id) || winter.has(c.id)) && (!c.rare || (!!uuid && !!codes[c.id] && verify(uuid, c.id, Buffer.from(codes[c.id], 'base64')))),
    data: c.pack ? fileUrl(path.join(DIR, c.id + '.jpg')) : 'data:image/jpeg;base64,' + fs.readFileSync(path.join(DIR, c.id + '.jpg')).toString('base64'),   // pack: a file link keeps the list light
    frameUrls: c.frames && fs.existsSync(path.join(DIR, `${c.id}_0.png`)) ? Array.from({ length: c.frames }, (_, i) => fileUrl(path.join(DIR, `${c.id}_${i}.png`))) : null,
    glowUrl: fs.existsSync(path.join(DIR, `${c.id}_glow.png`)) ? fileUrl(path.join(DIR, `${c.id}_glow.png`)) : null,
    glowFrameUrls: c.frames && !c.pack && fs.existsSync(path.join(DIR, `${c.id}_0_glow.png`)) ? Array.from({ length: c.frames }, (_, i) => fileUrl(path.join(DIR, `${c.id}_${i}_glow.png`))) : null,
  }));
}
/** The bunny for one account: unlocked or not, and its looks with texture URLs for the 3D preview. */
function pets(uuid, codes = {}) {
  return {
    unlocked: !!uuid && !!codes[BUNNY] && verify(uuid, BUNNY, Buffer.from(codes[BUNNY], 'base64')),
    variants: PET_VARIANTS.map(v => ({ ...v, data: v.fromSkin ? null : 'data:image/png;base64,' + fs.readFileSync(path.join(PET_DIR, `bunny_${v.id}.png`)).toString('base64') })),
  };
}

module.exports = { CATALOG, PET_VARIANTS, BUNNY, pets, verify, decodeCode, stamp, read, list, message, ownerKey, makeCode, grants, recordGrant };
