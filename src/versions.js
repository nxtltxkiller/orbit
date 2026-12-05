'use strict';
// Modpack version: which Minecraft version and Fabric loader the one Orbit instance runs.
// - Loader: 'auto' (newest stable, checked on every Play) or a pinned version. Mods never change with the loader.
// - Game version: switching parks the current mods in ~/.orbit/modsets/<old version>/ and fills mods/ for the new
//   version: from its own parked set if you played it before, else the same mods fetched from Modrinth for the new
//   version (hash lookup, SHA-512 checked). Mods Modrinth has no build for stay parked and are listed.
// The Orbit agent (HUD, cosmetics) is built for AGENT_MC only; game.js leaves it out on other versions.
// electron's net (system proxy/certs) in the app; plain fetch under node (scripts/test-launch.js)
let net; try { net = require('electron').net; } catch {} if (!net) net = { fetch };
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const P = require('./paths');

const META = 'https://meta.fabricmc.net/v2/versions';
const API = 'https://api.modrinth.com/v2';
const UA = 'Orbit/1.0 (personal Minecraft launcher)';
const MODS = path.join(P.INSTANCE, 'mods');
const SETS = path.join(P.DATA, 'modsets');

async function getJson(url, body) {
  const res = await net.fetch(url, {
    method: body ? 'POST' : 'GET', signal: AbortSignal.timeout(8000),
    headers: { 'User-Agent': UA, Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!res.ok) throw new Error(`${new URL(url).host} answered HTTP ${res.status}`);
  return res.json();
}

/** Stable Minecraft releases Fabric supports, newest first. */
async function gameVersions() {
  return (await getJson(`${META}/game`)).filter(v => v.stable).map(v => v.version);
}
/** Fabric loaders for this Minecraft version, newest first: [{ version, stable }]. */
async function loaders(mc = P.MC_VERSION) {
  return (await getJson(`${META}/loader/${mc}`)).map(l => ({ version: l.loader.version, stable: l.loader.stable }));
}
/** The newest stable loader, or null when offline (the caller then keeps the newest one on disk). */
async function latestLoader(mc = P.MC_VERSION) {
  try { const l = await loaders(mc); return (l.find(x => x.stable) || l[0] || {}).version || null; } catch { return null; }
}

const jars = dir => { try { return fs.readdirSync(dir).filter(n => /\.jar(\.disabled)?$/i.test(n)); } catch { return []; } };
const sha1 = f => crypto.createHash('sha1').update(fs.readFileSync(f)).digest('hex');
function moveAll(from, to) {
  fs.mkdirSync(to, { recursive: true });
  for (const n of jars(from)) fs.renameSync(path.join(from, n), path.join(to, n));
}

/**
 * Switches the instance's mods from Minecraft `from` to `to`. say(text) reports progress.
 * Returns { restored, updated, missing: [file names left in the old set] }.
 */
async function switchGame(from, to, say = () => {}) {
  if (from === to) return { restored: 0, updated: 0, missing: [] };
  const oldSet = path.join(SETS, from), newSet = path.join(SETS, to);
  moveAll(MODS, oldSet);   // park the current mods (never deleted)
  fs.mkdirSync(MODS, { recursive: true });
  if (jars(newSet).length) {   // played this version before: its own mods come back as they were
    const n = jars(newSet).length;
    moveAll(newSet, MODS);
    return { restored: n, updated: 0, missing: [] };
  }
  say(`Finding your mods for ${to}`);
  const files = jars(oldSet).map(n => ({ n, hash: sha1(path.join(oldSet, n)), off: /\.disabled$/i.test(n) }));
  let found = {};
  try { found = await getJson(`${API}/version_files/update`, { hashes: files.map(f => f.hash), algorithm: 'sha1', loaders: ['fabric'], game_versions: [to] }); }
  catch (e) { moveAll(oldSet, MODS); throw new Error('Could not reach Modrinth, nothing changed: ' + e.message); }
  const missing = [];
  let updated = 0, i = 0;
  for (const f of files) {
    say(`Downloading mods for ${to} ${++i}/${files.length}`);
    const v = found[f.hash];
    const file = v && (v.files.find(x => x.primary) || v.files[0]);
    if (!file || !(v.game_versions || []).includes(to) || /[\\/]|\.\./.test(file.filename)) { missing.push(f.n); continue; }
    try {
      const res = await net.fetch(file.url, { headers: { 'User-Agent': UA } });
      if (!res.ok) throw new Error('HTTP ' + res.status);
      const buf = Buffer.from(await res.arrayBuffer());
      if (file.hashes?.sha512 && crypto.createHash('sha512').update(buf).digest('hex') !== file.hashes.sha512) throw new Error('hash check failed');
      fs.writeFileSync(path.join(MODS, file.filename + (f.off ? '.disabled' : '')), buf);   // a switched-off mod stays off
      updated++;
    } catch { missing.push(f.n); }
  }
  return { restored: 0, updated, missing };
}

module.exports = { gameVersions, loaders, latestLoader, switchGame, AGENT_MC: '1.21.11' };
