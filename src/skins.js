'use strict';
// Skins: Orbit's wardrobe (PNGs in <data>\skins plus the built-in ones in assets\skins) and the
// Minecraft services calls that put a skin or cape on the player's account. Tokens are passed in by
// main.js and only ever go to api.minecraftservices.com.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { net, shell } = require('electron');
const P = require('./paths');

const DIR = path.join(P.DATA, 'skins');
const INDEX = path.join(DIR, 'skins.json');
const BUILTIN_DIR = path.join(__dirname, '..', 'assets', 'skins');
const BUILTIN = [
  { id: 'frost-knight', name: 'Frost Knight', slim: false, file: 'frost-knight.png' },
];
const API = 'https://api.minecraftservices.com';
const MAX_BYTES = 256 * 1024;

// ---------------------------------------------------------------- wardrobe on disk
// skins.json: { entries: [{ id, name, slim, file, hash, added, source }], known: { hash: textureUrl } }.
// "known" remembers which Mojang texture URL each image became, so Orbit can tell which one is worn.
// It is keyed by content, so a redrawn built-in skin never shows as worn when the old drawing is.
function readIndex() {
  try {
    const j = JSON.parse(fs.readFileSync(INDEX, 'utf8'));
    return { entries: Array.isArray(j.entries) ? j.entries : [], known: j.known || {} };
  } catch { return { entries: [], known: {} }; }
}
function writeIndex(ix) {
  fs.mkdirSync(DIR, { recursive: true });
  fs.writeFileSync(INDEX, JSON.stringify(ix, null, 2));
}

const dataUrl = buf => 'data:image/png;base64,' + buf.toString('base64');
const hashOf = buf => crypto.createHash('sha1').update(buf).digest('hex').slice(0, 12);
const cleanName = s => String(s || '').replace(/[\u0000-\u001f<>]/g, '').trim().slice(0, 32) || 'Skin';

/** Width and height from a PNG's header, or null if it is not a PNG. */
function pngSize(buf) {
  if (!Buffer.isBuffer(buf) || buf.length < 33 || buf.readUInt32BE(0) !== 0x89504e47 || buf.toString('ascii', 12, 16) !== 'IHDR') return null;
  return { w: buf.readUInt32BE(16), h: buf.readUInt32BE(20) };
}
function checkSkin(buf) {
  const s = pngSize(buf);
  if (!s) throw new Error('That file is not a PNG image.');
  if (s.w !== 64 || (s.h !== 64 && s.h !== 32)) throw new Error(`Minecraft skins are 64 × 64 pixels; this image is ${s.w} × ${s.h}.`);
  if (buf.length > MAX_BYTES) throw new Error('That skin file is too large to be a Minecraft skin.');
}

function entries() {
  const ix = readIndex();
  const out = [];
  for (const b of BUILTIN) {
    const p = path.join(BUILTIN_DIR, b.file);
    if (fs.existsSync(p)) out.push({ ...b, builtin: true, source: 'orbit', path: p, hash: hashOf(fs.readFileSync(p)) });
  }
  for (const e of ix.entries) out.push({ ...e, builtin: false, path: path.join(DIR, e.file) });
  return { ix, list: out.filter(e => fs.existsSync(e.path)) };
}
function find(id) {
  const e = entries().list.find(x => x.id === id);
  if (!e) throw new Error('That skin is no longer in your wardrobe.');
  return e;
}
const pub = (e, ix, png) => ({
  id: e.id, name: e.name, slim: !!e.slim, builtin: !!e.builtin, source: e.source || 'file', added: e.added || 0,
  url: ix.known[e.hash] || null, data: dataUrl(png || fs.readFileSync(e.path)),
});

function list() {
  const { ix, list: all } = entries();
  return all.map(e => pub(e, ix));
}

/** Adds a PNG to the wardrobe (or finds the identical one already there). */
function add({ name, png, slim, source = 'file', url = null }) {
  checkSkin(png);
  const { ix, list: all } = entries();
  const hash = hashOf(png);
  let e = all.find(x => x.hash === hash);
  const duplicate = !!e;
  if (!e) {
    e = { id: 'u-' + hash, name: cleanName(name), slim: !!slim, file: `u-${hash}.png`, hash, added: Date.now(), source };
    fs.mkdirSync(DIR, { recursive: true });
    fs.writeFileSync(path.join(DIR, e.file), png);
    ix.entries.push(e);
  }
  if (url) ix.known[hash] = url;
  writeIndex(ix);
  return { entry: pub(e, ix, png), duplicate };
}

function update(id, patch = {}) {
  const ix = readIndex();
  const e = ix.entries.find(x => x.id === id);
  if (!e) throw new Error("Orbit's own skins can't be renamed.");
  if ('name' in patch) e.name = cleanName(patch.name);
  if ('slim' in patch) e.slim = !!patch.slim;
  writeIndex(ix);
  return pub({ ...e, path: path.join(DIR, e.file) }, ix);
}

/** Moves a wardrobe skin to the Recycle Bin (never deletes it outright). */
async function remove(id) {
  const ix = readIndex();
  const e = ix.entries.find(x => x.id === id);
  if (!e) throw new Error("Orbit's own skins can't be removed.");
  const file = path.join(DIR, e.file);
  if (fs.existsSync(file)) await shell.trashItem(file);
  ix.entries = ix.entries.filter(x => x !== e);
  writeIndex(ix);
  return list();
}

// ---------------------------------------------------------------- Minecraft services
const https = u => (u ? String(u).replace(/^http:/, 'https:') : null);

function mcError(status, d) {
  if (status === 401) return 'Your Microsoft sign-in has expired. Sign out, then sign in again.';
  if (status === 429) return 'Minecraft only allows a few skin changes at a time. Wait a minute, then try again.';
  const msg = d && (d.errorMessage || d.error);
  return msg ? `Minecraft said: ${msg}` : `Minecraft's servers answered HTTP ${status}.`;
}
async function mc(pathname, { method = 'GET', token, json, body, type } = {}) {
  const headers = { Authorization: `Bearer ${token}`, Accept: 'application/json' };
  if (json) { headers['Content-Type'] = 'application/json'; body = JSON.stringify(json); }
  else if (type) headers['Content-Type'] = type;
  const res = await net.fetch(API + pathname, { method, headers, body });
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch {}
  if (!res.ok) throw new Error(mcError(res.status, data));
  return data;
}

/** A multipart/form-data body. fields: [{ name, value }] or [{ name, filename, type, data: Buffer }]. */
function multipart(fields) {
  const boundary = '----OrbitSkin' + crypto.randomBytes(12).toString('hex');
  const parts = [];
  for (const f of fields) {
    let head = `--${boundary}\r\nContent-Disposition: form-data; name="${f.name}"`;
    if (f.filename) head += `; filename="${f.filename}"\r\nContent-Type: ${f.type}`;
    parts.push(Buffer.from(head + '\r\n\r\n'), f.filename ? f.data : Buffer.from(String(f.value)), Buffer.from('\r\n'));
  }
  parts.push(Buffer.from(`--${boundary}--\r\n`));
  return { body: Buffer.concat(parts), type: `multipart/form-data; boundary=${boundary}` };
}

function shape(d) {
  const skin = (d.skins || []).find(s => s.state === 'ACTIVE') || (d.skins || [])[0];
  return {
    id: d.id, name: d.name, skinUrl: https(skin && skin.url), slim: !!skin && skin.variant === 'SLIM',
    capes: (d.capes || []).map(c => ({ id: c.id, alias: c.alias || 'Cape', url: https(c.url), active: c.state === 'ACTIVE' })),
  };
}
const profile = async token => shape(await mc('/minecraft/profile', { token }));

/** Skin and cape images come only from Mojang's texture server. */
async function download(url) {
  const u = new URL(https(url));
  if (u.protocol !== 'https:' || u.hostname !== 'textures.minecraft.net') throw new Error('Unexpected texture address.');
  const res = await net.fetch(u.href);
  if (!res.ok) throw new Error(`Could not download the texture (HTTP ${res.status}).`);
  const buf = Buffer.from(await res.arrayBuffer());
  if (buf.length > MAX_BYTES || !pngSize(buf)) throw new Error('The texture was not a valid PNG.');
  return buf;
}

/**
 * The account's skin and capes. The skin it wears right now is copied into the wardrobe the first
 * time Orbit sees it, so switching to another skin never loses it.
 */
async function account(token) {
  const p = await profile(token);
  let currentId = null;
  if (p.skinUrl) {
    const { ix, list: all } = entries();
    currentId = (all.find(e => ix.known[e.hash] === p.skinUrl) || {}).id || null;
    if (!currentId) {
      const png = await download(p.skinUrl);
      currentId = add({ name: `${p.name}'s skin`, png, slim: p.slim, source: 'account', url: p.skinUrl }).entry.id;
    }
  }
  const capes = await Promise.all(p.capes.map(async c => ({ ...c, data: c.url ? await download(c.url).then(dataUrl).catch(() => null) : null })));
  return { profile: { ...p, capes: undefined }, currentId, capes };
}

/** Uploads a wardrobe skin to the account with the skin's own arm model. transform edits the PNG first. */
async function apply(token, id, transform = png => png) {
  const e = find(id);
  const png = transform(fs.readFileSync(e.path));
  checkSkin(png);
  const form = multipart([
    { name: 'variant', value: e.slim ? 'slim' : 'classic' },
    { name: 'file', filename: 'skin.png', type: 'image/png', data: png },
  ]);
  const d = await mc('/minecraft/profile/skins', { method: 'POST', token, body: form.body, type: form.type });
  const p = d && d.id ? shape(d) : await profile(token);
  if (p.skinUrl) { const ix = readIndex(); ix.known[e.hash] = p.skinUrl; writeIndex(ix); }
  return p;
}

/** Shows one of the account's capes, or hides the cape (capeId null). */
async function setCape(token, capeId) {
  const d = capeId
    ? await mc('/minecraft/profile/capes/active', { method: 'PUT', token, json: { capeId } })
    : await mc('/minecraft/profile/capes/active', { method: 'DELETE', token });
  return d && d.id ? shape(d) : profile(token);
}

/** A player's account: { id (UUID without dashes), name } from their name. */
async function lookupPlayer(name) {
  if (!/^[A-Za-z0-9_]{1,16}$/.test(name)) throw new Error('Minecraft names are 1 to 16 letters, digits or underscores.');
  const r = await net.fetch(`https://api.mojang.com/users/profiles/minecraft/${name}`);
  if (r.status === 404 || r.status === 204) throw new Error(`No Minecraft account is called ${name}.`);
  if (!r.ok) throw new Error(`Mojang answered HTTP ${r.status}. Try again in a minute.`);
  return r.json();
}

/** Copies any player's current skin into the wardrobe (skins are public). */
async function fromName(name) {
  const who = await lookupPlayer(name);
  const s = await net.fetch(`https://sessionserver.mojang.com/session/minecraft/profile/${who.id}`);
  if (!s.ok) throw new Error(`Mojang answered HTTP ${s.status}. Try again in a minute.`);
  const prop = ((await s.json()).properties || []).find(x => x.name === 'textures');
  const tex = prop ? JSON.parse(Buffer.from(prop.value, 'base64').toString('utf8')).textures || {} : {};
  if (!tex.SKIN || !tex.SKIN.url) throw new Error(`${who.name} wears one of Minecraft's default skins.`);
  const png = await download(tex.SKIN.url);
  const slim = !!(tex.SKIN.metadata && tex.SKIN.metadata.model === 'slim');
  return add({ name: who.name, png, slim, source: 'player', url: https(tex.SKIN.url) });
}

module.exports = { DIR, list, add, update, remove, account, apply, setCape, fromName, lookupPlayer, multipart, pngSize };
