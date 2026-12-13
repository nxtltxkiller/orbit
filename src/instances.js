'use strict';
// Extra game instances next to Orbit's own (which stays ~/.orbit/instance): each one is a folder under
// ~/.orbit/instances/<id> with its own Minecraft version, Fabric loader, mods, configs and worlds.
// Made from a Modrinth modpack (.mrpack), from the speedrunning community's legal-mods list, or empty.
// Orbit's agent never loads into these (modpacks bring their own setup; speedrun runs must stay legal).
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const P = require('./paths');
const installer = new Proxy({}, { get: (_, k) => require('./install')[k] });   // lazy: needs Electron's net, so the offline self-check never loads it
const { zipEntries } = require('./modinfo');

const DIR = path.join(P.DATA, 'instances');
const API = 'https://api.modrinth.com/v2';
// The Minecraft Java speedrunning community's verified legal mods (used by MultiMC/Prism speedrun setups).
const MCSR = 'https://raw.githubusercontent.com/tildejustin/mcsr-meta/schema-7/mods.json';
const OS = process.platform === 'win32' ? 'windows' : process.platform === 'darwin' ? 'osx' : 'linux';

const slug = s => String(s).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '').slice(0, 40) || 'instance';
const readJson = f => { try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch { return null; } };
const metaFile = id => path.join(DIR, id, 'orbit-instance.json');
/** A path inside dir, or null when a pack tries to write outside it (zip slip / "..", absolute paths). */
function inside(dir, rel) {
  const to = path.resolve(dir, rel);
  return to.startsWith(path.resolve(dir) + path.sep) ? to : null;
}

function list() {
  let ids = [];
  try { ids = fs.readdirSync(DIR); } catch {}
  return ids.map(id => {
    const m = readJson(metaFile(id));
    if (!m) return null;
    let mods = 0;
    try { mods = fs.readdirSync(path.join(DIR, id, 'mods')).filter(f => /\.jar$/i.test(f)).length; } catch {}
    return { ...m, id, mods, dir: path.join(DIR, id) };
  }).filter(Boolean).sort((a, b) => (b.lastPlayed || b.created || 0) - (a.lastPlayed || a.created || 0));
}
function get(id) { const m = readJson(metaFile(id)); return m ? { ...m, id, dir: path.join(DIR, id) } : null; }

function create({ name, mc, loaderVersion = '', kind = 'custom', source = null, icon = null, notes = '' }) {
  let id = slug(name), n = 2;
  while (fs.existsSync(path.join(DIR, id))) id = slug(name) + '-' + n++;
  fs.mkdirSync(path.join(DIR, id, 'mods'), { recursive: true });
  const m = { name: String(name).slice(0, 60), mc, loader: 'fabric', loaderVersion, kind, source, icon, notes, created: Date.now() };
  fs.writeFileSync(metaFile(id), JSON.stringify(m, null, 2));
  return { ...m, id, dir: path.join(DIR, id) };
}
function update(id, patch) {
  const m = readJson(metaFile(id));
  if (!m) return null;
  Object.assign(m, patch);
  fs.writeFileSync(metaFile(id), JSON.stringify(m, null, 2));
  return m;
}
/** Moves the folder to ~/.orbit/instances-trash (worlds survive a mis-click); the UI asks first. */
function remove(id) {
  const from = path.join(DIR, id);
  if (!readJson(metaFile(id))) throw new Error('No such instance.');
  const trash = path.join(P.DATA, 'instances-trash');
  fs.mkdirSync(trash, { recursive: true });
  fs.renameSync(from, path.join(trash, `${id}-${Date.now()}`));
}

/** Minecraft + Fabric for this instance's version (the shared .minecraft holds every version side by side). */
async function ensureGame(inst, say) {
  // ponytail: install.js reads the version from paths.js, so it is swapped for the download; launches are one at a time
  const keep = [P.MC_VERSION, P.LOADER_VERSION];
  P.MC_VERSION = inst.mc; P.LOADER_VERSION = inst.loaderVersion || '';
  try { await installer.ensure(say, true); }
  finally { [P.MC_VERSION, P.LOADER_VERSION] = keep; }
}

// ---------------------------------------------------------------- Modrinth modpacks
async function searchPacks({ query = '', offset = 0, sort = 'relevance' } = {}) {
  const facets = JSON.stringify([['project_type:modpack'], ['categories:fabric']]);
  const q = new URLSearchParams({ query, facets, index: sort, offset: String(offset), limit: '24' });
  const d = await installer.getJson(`${API}/search?${q}`);
  return {
    total: d.total_hits,
    hits: d.hits.map(h => ({ id: h.project_id, slug: h.slug, title: h.title, author: h.author, description: h.description,
      downloads: h.downloads, icon: h.icon_url || null, versions: (h.versions || []).slice(-1), categories: (h.display_categories || []).slice(0, 3) })),
  };
}

async function download(url, { sha1, size } = {}) {
  const res = await installer.get(url, { headers: { 'User-Agent': 'Orbit/1.0 (personal Minecraft launcher)' } });
  if (!res.ok) throw new Error(`Download failed (HTTP ${res.status})`);
  const buf = Buffer.from(await res.arrayBuffer());
  if (sha1 && crypto.createHash('sha1').update(buf).digest('hex') !== sha1) throw new Error('Checksum mismatch: ' + url.split('/').pop());
  if (size && buf.length !== size) throw new Error('Wrong size: ' + url.split('/').pop());
  return buf;
}

/** Installs the newest Fabric release of a Modrinth modpack as a new instance. */
async function installPack(projectId, say = () => {}) {
  say('Reading the modpack');
  const [project, versions] = await Promise.all([
    installer.getJson(`${API}/project/${encodeURIComponent(projectId)}`),
    installer.getJson(`${API}/project/${encodeURIComponent(projectId)}/version?loaders=${encodeURIComponent('["fabric"]')}`),
  ]);
  const v = versions.find(x => x.version_type === 'release') || versions[0];
  if (!v) throw new Error('This modpack has no Fabric version.');
  const file = v.files.find(f => f.primary && f.filename.endsWith('.mrpack')) || v.files.find(f => f.filename.endsWith('.mrpack'));
  if (!file) throw new Error('This modpack has no .mrpack file.');
  say('Downloading ' + project.title);
  const pack = await download(file.url, { sha1: file.hashes.sha1, size: file.size });
  let index = null;
  zipEntries(pack, (name, data) => { if (name === 'modrinth.index.json') { index = JSON.parse(data().toString('utf8')); return true; } });
  if (!index) throw new Error('Not a Modrinth modpack (no modrinth.index.json).');
  const mc = index.dependencies && index.dependencies.minecraft, loaderVersion = index.dependencies && index.dependencies['fabric-loader'];
  if (!mc || !loaderVersion) throw new Error('Orbit runs Fabric modpacks only (this one needs ' + Object.keys(index.dependencies || {}).join(', ') + ').');
  const inst = create({ name: project.title, mc, loaderVersion, kind: 'modpack', icon: project.icon_url || null,
    source: { type: 'modrinth', project: project.id, slug: project.slug, version: v.id, versionName: v.version_number }, notes: project.description || '' });
  try {
    const files = index.files.filter(f => !(f.env && f.env.client === 'unsupported'));
    let done = 0;
    const jobs = files.map(f => async () => {
      const to = inside(inst.dir, f.path);
      if (!to) throw new Error('Unsafe path in modpack: ' + f.path);
      const host = (f.downloads || []).find(u => /^https:\/\//.test(u));
      if (!host) throw new Error('No download for ' + f.path);
      const buf = await download(host, { sha1: f.hashes && f.hashes.sha1, size: f.fileSize });
      fs.mkdirSync(path.dirname(to), { recursive: true });
      fs.writeFileSync(to, buf);
      say(`Downloading mods ${++done}/${files.length}`);
    });
    for (let i = 0; i < jobs.length; i += 6) await Promise.all(jobs.slice(i, i + 6).map(j => j()));
    say('Copying configs');
    zipEntries(pack, (name, data) => {
      const m = /^(client-)?overrides\/(.+)$/.exec(name);
      if (!m || name.endsWith('/')) return;
      const to = inside(inst.dir, m[2]);
      if (!to) return;
      fs.mkdirSync(path.dirname(to), { recursive: true });
      fs.writeFileSync(to, data());
    });
  } catch (e) { try { remove(inst.id); } catch {} throw e; }
  return get(inst.id);
}

// ---------------------------------------------------------------- speedrunning
let mcsrCache = null;
async function mcsrMods() {
  if (!mcsrCache || Date.now() - mcsrCache.at > 3600_000) mcsrCache = { at: Date.now(), data: await installer.getJson(MCSR) };
  return mcsrCache.data.mods;
}
/** The legal mods for a version and category (rsg = random seed, ssg = set seed), recommended ones only. */
function pickSpeedrun(mods, mc, category) {
  const ok = new Map();
  for (const m of mods) {
    const v = m.versions.find(x => x.target_version.includes(mc));
    if (!v) continue;
    const traits = [...(m.traits || []), ...(v.traits || [])];
    if (m.obsolete || v.obsolete || m.recommended === false || v.recommended === false) continue;
    if (traits.includes('mac-only') && OS !== 'osx') continue;
    if (traits.includes(category === 'rsg' ? 'ssg-only' : 'rsg-only')) continue;
    if (traits.includes('accessibility')) continue;
    ok.set(m.modid, { id: m.modid, name: m.name, description: m.description, version: v.version, url: v.url, sha1: v.sha1, size: v.size,
      deps: v.dependencies || [], incompat: [...(m.incompatibilities || []), ...(v.incompatibilities || [])] });
  }
  for (const m of [...ok.values()]) if (m.incompat.some(i => ok.has(i))) ok.delete(m.id);   // one of a clashing pair
  for (const m of ok.values()) for (const d of m.deps) if (!ok.has(d)) {   // a needed library that wasn't picked on its own
    const lib = mods.find(x => x.modid === d), v = lib && lib.versions.find(x => x.target_version.includes(mc));
    if (v) ok.set(d, { id: d, name: lib.name, description: lib.description, version: v.version, url: v.url, sha1: v.sha1, size: v.size, deps: [], incompat: [] });
  }
  return [...ok.values()].sort((a, b) => a.name.localeCompare(b.name));
}
async function speedrunPreview({ mc = '1.16.1', category = 'rsg' } = {}) {
  return pickSpeedrun(await mcsrMods(), mc, category).map(({ id, name, description, version }) => ({ id, name, description, version }));
}
async function createSpeedrun({ mc = '1.16.1', category = 'rsg' } = {}, say = () => {}) {
  say('Reading the legal mods list');
  const mods = pickSpeedrun(await mcsrMods(), mc, category);
  if (!mods.length) throw new Error('No legal speedrun mods listed for ' + mc + '.');
  const inst = create({ name: `Speedrun ${mc} ${category.toUpperCase()}`, mc, kind: 'speedrun', source: { type: 'mcsr', category },
    notes: 'Legal mods from the Minecraft speedrunning community. Timer: SpeedRunIGT. Reset: Atum (default key F6).' });
  try {
    let done = 0;
    await Promise.all(mods.map(async m => {
      const buf = await download(m.url, { sha1: m.sha1, size: m.size });
      fs.writeFileSync(path.join(inst.dir, 'mods', decodeURIComponent(m.url.split('/').pop())), buf);
      say(`Downloading speedrun mods ${++done}/${mods.length}`);
    }));
  } catch (e) { try { remove(inst.id); } catch {} throw e; }
  return get(inst.id);
}

module.exports = { DIR, list, get, create, update, remove, ensureGame, searchPacks, installPack, speedrunPreview, createSpeedrun, pickSpeedrun, inside };

if (require.main === module) {   // node src/instances.js: offline self-check of the picking and path guard
  const assert = require('assert');
  const mods = [
    { modid: 'speedrunapi', name: 'SpeedrunAPI', versions: [{ target_version: ['1.16.1'], version: '1', url: 'u/a.jar' }] },
    { modid: 'atum', name: 'Atum', versions: [{ target_version: ['1.16.1'], version: '2', url: 'u/b.jar', dependencies: ['speedrunapi'] }] },
    { modid: 'setspawn', name: 'SetSpawn', traits: ['ssg-only'], versions: [{ target_version: ['1.16.1'], url: 'u/c.jar' }] },
    { modid: 'old', name: 'Old', versions: [{ target_version: ['1.16.1'], obsolete: true, url: 'u/d.jar' }] },
    { modid: 'wp', name: 'WP', incompatibilities: ['ssgx'], versions: [{ target_version: ['1.16.1'], url: 'u/e.jar' }] },
    { modid: 'other', name: 'Other', versions: [{ target_version: ['1.8.9'], url: 'u/f.jar' }] },
  ];
  assert.deepEqual(pickSpeedrun(mods, '1.16.1', 'rsg').map(m => m.id), ['atum', 'speedrunapi', 'wp']);
  assert.deepEqual(pickSpeedrun(mods, '1.16.1', 'ssg').map(m => m.id), ['atum', 'setspawn', 'speedrunapi', 'wp']);
  assert.equal(inside('C:/x', '../y'), null); assert.equal(inside('C:/x', 'C:/z'), null); assert.ok(inside('C:/x', 'mods/a.jar'));
  console.log('instances self-check ok');
}
