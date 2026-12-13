'use strict';
// Modrinth browser: search, install (with required dependencies) and remove,
// for Fabric 1.21.11. Every download is checked against Modrinth's SHA-512.
const { net } = require('electron');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const P = require('./paths');
const { readModInfo } = require('./modinfo');

const API = 'https://api.modrinth.com/v2';
const UA = 'Orbit/1.0 (personal Minecraft launcher)';
const TYPES = {
  mod: { dir: 'mods', loaders: ['fabric'] },
  resourcepack: { dir: 'resourcepacks', loaders: ['minecraft'] },
  shader: { dir: 'shaderpacks', loaders: ['iris', 'optifine'] },
};

async function call(url, body) {
  const res = await net.fetch(url, {
    method: body ? 'POST' : 'GET',
    headers: { 'User-Agent': UA, Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!res.ok) throw new Error(`Modrinth answered HTTP ${res.status}`);
  return res.json();
}

async function search({ query = '', type = 'mod', sort = 'relevance', offset = 0 } = {}) {
  const facets = [[`project_type:${type}`], [`versions:${P.MC_VERSION}`]];
  if (type === 'mod') facets.push(['categories:fabric']);
  const q = new URLSearchParams({ query, facets: JSON.stringify(facets), index: sort, offset: String(offset), limit: '30' });
  const d = await call(`${API}/search?${q}`);
  return {
    total: d.total_hits,
    hits: d.hits.map(h => ({
      id: h.project_id, slug: h.slug, title: h.title, author: h.author, description: h.description,
      downloads: h.downloads, icon: h.icon_url || null, categories: (h.display_categories || h.categories || []).slice(0, 4),
      type: h.project_type,
    })),
  };
}

// ---- which Modrinth projects are already on disk (matched by file hash, so imported Lunar mods count too)
const hashCache = new Map();
function sha1(file) {
  const st = fs.statSync(file);
  const key = `${file}|${st.size}|${st.mtimeMs}`;
  if (!hashCache.has(key)) hashCache.set(key, crypto.createHash('sha1').update(fs.readFileSync(file)).digest('hex'));
  return hashCache.get(key);
}

async function installed() {
  const files = [];
  for (const [type, t] of Object.entries(TYPES)) {
    const dir = path.join(P.INSTANCE, t.dir);
    let names = [];
    try { names = fs.readdirSync(dir); } catch { continue; }
    for (const n of names) if (/\.(jar|zip)(\.disabled)?$/i.test(n)) files.push({ type, file: path.join(dir, n), hash: sha1(path.join(dir, n)) });
  }
  if (!files.length) return {};
  const found = await call(`${API}/version_files`, { hashes: files.map(f => f.hash), algorithm: 'sha1' });
  const map = {};
  for (const f of files) {
    const v = found[f.hash];
    if (v) map[v.project_id] = { file: f.file, type: f.type, versionId: v.id };
  }
  return map;
}

// Versions held back on purpose. Entity Culling 1.11+ dropped versionless/access/Cullable, which ClientProjectiles
// still calls, so the game crashes on joining a world (2026-12-05). Lift the pin once ClientProjectiles is updated.
const PINS = { entityculling: '1.10.5', NNAgCjsB: '1.10.5' };

/** Fails closed: no sha512 from Modrinth means no install. */
const hashOk = (buf, sha512) => /^[0-9a-f]{128}$/i.test(sha512 || '') && crypto.createHash('sha512').update(buf).digest('hex') === sha512.toLowerCase();
/** Written beside the target then renamed over it, so a crash never leaves half a jar in mods/. */
function writeAtomic(dest, buf) {
  const tmp = `${dest}.${process.pid}.part`;
  try { fs.writeFileSync(tmp, buf); fs.renameSync(tmp, dest); } catch (e) { fs.rmSync(tmp, { force: true }); throw e; }
}

async function install(projectId, type, have, depth = 0) {
  const t = TYPES[type] || TYPES.mod;
  const q = new URLSearchParams({ loaders: JSON.stringify(t.loaders), game_versions: JSON.stringify([P.MC_VERSION]) });
  const versions = await call(`${API}/project/${encodeURIComponent(projectId)}/version?${q}`);
  if (!versions.length) throw new Error(`No ${type === 'mod' ? 'Fabric ' : ''}${P.MC_VERSION} version of this on Modrinth.`);
  const pin = PINS[projectId];
  const v = (pin && versions.find(x => x.version_number === pin)) || versions.find(x => x.version_type === 'release') || versions[0];
  const f = v.files.find(x => x.primary) || v.files[0];
  if (!f || /[\\/]|\.\./.test(f.filename)) throw new Error('Modrinth returned an unusable file name.');

  const res = await net.fetch(f.url, { headers: { 'User-Agent': UA } });
  if (!res.ok) throw new Error(`Download failed (HTTP ${res.status}).`);
  const buf = Buffer.from(await res.arrayBuffer());
  if (!hashOk(buf, f.hashes?.sha512)) throw new Error(`${f.filename} failed its hash check; nothing was installed.`);
  const dir = path.join(P.INSTANCE, t.dir);
  fs.mkdirSync(dir, { recursive: true });
  const dest = path.join(dir, f.filename);
  writeAtomic(dest, buf);
  // The same mod id under another file (Lunar's copies often differ from Modrinth's, so the hash
  // lookup misses them): Fabric refuses duplicates. A dependency that is already there is kept and
  // the download dropped; a mod the player asked for replaces the old copy, which is moved to
  // mods-replaced next to the instance rather than deleted.
  if (type === 'mod') {
    const id = readModInfo(dest)?.id;
    const others = !id ? [] : fs.readdirSync(dir).filter(n => path.join(dir, n) !== dest && /\.jar(\.disabled)?$/i.test(n) && readModInfo(path.join(dir, n))?.id === id);
    if (others.length && depth > 0) { fs.unlinkSync(dest); have[projectId] = { file: null, type, versionId: v.id }; return []; }
    if (others.length) {
      const keep = path.join(P.DATA, 'mods-replaced');
      fs.mkdirSync(keep, { recursive: true });
      for (const n of others) fs.renameSync(path.join(dir, n), path.join(keep, n));
    }
  }
  const old = have[projectId];
  if (old && old.file !== dest && fs.existsSync(old.file)) fs.unlinkSync(old.file); // replaced an older version
  have[projectId] = { file: dest, type, versionId: v.id };

  const done = [{ projectId, file: f.filename, version: v.version_number }];
  if (type === 'mod' && depth < 4) {
    for (const dep of v.dependencies || []) {
      if (dep.dependency_type === 'required' && dep.project_id && !have[dep.project_id]) {
        done.push(...await install(dep.project_id, 'mod', have, depth + 1));
      }
    }
  }
  return done;
}

function remove(projectId, have) {
  const e = have[projectId];
  if (!e) throw new Error('Not installed.');
  if (fs.existsSync(e.file)) fs.unlinkSync(e.file);
  delete have[projectId];
}

module.exports = { search, installed, install, remove, hashOk, writeAtomic };
