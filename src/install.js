'use strict';
// Installs Minecraft P.MC_VERSION and the newest stable Fabric loader into .minecraft when they are
// missing. On Windows the official launcher (or Lunar) has already done this, so it finds nothing to
// do; on Linux (Submergeble OS) there is no other launcher, so Orbit fetches the files itself from
// Mojang's and Fabric's own servers. Every download is checked against its published SHA-1.
let net; try { net = require('electron').net; } catch {}
const get = (url, init) => (net && net.fetch ? net.fetch(url, init) : fetch(url, init));   // plain Node (scripts/test-instance.js) has no Electron net
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const P = require('./paths');
const game = require('./game');

const MANIFEST = 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json';
const RESOURCES = 'https://resources.download.minecraft.net';
const FABRIC_META = 'https://meta.fabricmc.net/v2/versions/loader';
const UA = 'Orbit/1.0 (personal Minecraft launcher)';
const MIN_FABRIC = '0.19.5'; // Sodium Extra, Sword Swing Optimizer and Pitch Display need 0.19.2+

async function getJson(url) {
  const res = await get(url, { headers: { 'User-Agent': UA } });
  if (!res.ok) throw new Error(`${new URL(url).host} answered HTTP ${res.status}`);
  return res.json();
}

/** Downloads url to file unless a file of the expected size is already there. Returns true if it downloaded. */
async function fetchFile(url, file, { sha1, size } = {}) {
  try { if (fs.statSync(file).size === size || (size === undefined && fs.statSync(file).size > 0)) return false; } catch {}
  const res = await get(url, { headers: { 'User-Agent': UA } });
  if (!res.ok) throw new Error(`Download failed (HTTP ${res.status}): ${url}`);
  const buf = Buffer.from(await res.arrayBuffer());
  if (sha1 && crypto.createHash('sha1').update(buf).digest('hex') !== sha1) throw new Error(`Checksum mismatch: ${path.basename(file)}`);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file + '.part', buf);
  fs.renameSync(file + '.part', file);
  return true;
}

/** Runs jobs with a few downloads in flight at once, reporting progress. */
async function pool(jobs, width, onDone) {
  let next = 0, done = 0;
  const worker = async () => {
    while (next < jobs.length) {
      const job = jobs[next++];
      await job();
      onDone(++done, jobs.length);
    }
  };
  await Promise.all(Array.from({ length: Math.min(width, jobs.length) }, worker));
}

function mavenPath(name) {
  const [group, artifact, version, classifier] = name.split(':');
  return [...group.split('.'), artifact, version, `${artifact}-${version}${classifier ? '-' + classifier : ''}.jar`].join('/');
}

/** True when the Fabric profile, every library, the client jar and the asset index are on disk. */
function complete() {
  try {
    const v = game.loadVersion(game.findFabricVersion());
    return !game.classpath(v).missing.length && fs.existsSync(path.join(P.MC, 'assets', 'indexes', `${v.assetIndex.id}.json`));
  } catch {
    return false;
  }
}

async function installVanilla(say) {
  say('Finding Minecraft ' + P.MC_VERSION);
  const entry = (await getJson(MANIFEST)).versions.find(v => v.id === P.MC_VERSION);
  if (!entry) throw new Error(`Mojang does not list Minecraft ${P.MC_VERSION}.`);
  const dir = path.join(P.MC, 'versions', P.MC_VERSION);
  const json = await getJson(entry.url);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, `${P.MC_VERSION}.json`), JSON.stringify(json));

  const jobs = [];
  const c = json.downloads.client;
  jobs.push(() => fetchFile(c.url, path.join(dir, `${P.MC_VERSION}.jar`), c));
  for (const lib of json.libraries) {
    const a = lib.downloads?.artifact;
    if (a && game.rulesAllow(lib.rules)) jobs.push(() => fetchFile(a.url, path.join(P.MC, 'libraries', a.path), a));
    const nat = game.nativeDownload(lib);   // Minecraft before 1.19 ships LWJGL's native DLLs as separate classifier jars
    if (nat) jobs.push(() => fetchFile(nat.url, path.join(P.MC, 'libraries', nat.path), nat));
  }
  await pool(jobs, 8, (n, all) => say(`Downloading Minecraft ${n}/${all}`));

  const index = await getJson(json.assetIndex.url);
  fs.mkdirSync(path.join(P.MC, 'assets', 'indexes'), { recursive: true });
  const assets = Object.values(index.objects).map(o => () => {
    const h = o.hash.slice(0, 2) + '/' + o.hash;
    return fetchFile(`${RESOURCES}/${h}`, path.join(P.MC, 'assets', 'objects', h), { sha1: o.hash, size: o.size });
  });
  await pool(assets, 16, (n, all) => { if (n % 50 === 0 || n === all) say(`Downloading sounds and textures ${n}/${all}`); });
  fs.writeFileSync(path.join(P.MC, 'assets', 'indexes', `${json.assetIndex.id}.json`), JSON.stringify(index));   // last: its presence says the assets are all there
}

async function installFabric(say, version) {
  say('Finding Fabric ' + (version || ''));
  if (!version) {
    const loaders = await getJson(`${FABRIC_META}/${P.MC_VERSION}`);
    const pick = loaders.find(l => l.loader.stable) || loaders[0];
    if (!pick) throw new Error(`Fabric has no loader for ${P.MC_VERSION} yet.`);
    version = pick.loader.version;
  }
  const profile = await getJson(`${FABRIC_META}/${P.MC_VERSION}/${version}/profile/json`);
  const dir = path.join(P.MC, 'versions', profile.id);
  const jobs = profile.libraries.map(lib => () => {
    const rel = mavenPath(lib.name);
    const base = (lib.url || 'https://maven.fabricmc.net/').replace(/\/?$/, '/');
    return fetchFile(base + rel, path.join(P.MC, 'libraries', rel), { sha1: lib.sha1, size: lib.size });
  });
  await pool(jobs, 8, (n, all) => say(`Downloading Fabric ${n}/${all}`));
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, `${profile.id}.json`), JSON.stringify(profile));   // last: a profile without its libraries would count as installed
}

/** Makes sure Minecraft + Fabric are installed; say(text) reports progress. Fast when nothing is missing. */
async function ensure(say = () => {}, autoLoader = true) {
  // An older loader left by another launcher passes complete() but makes the mods refuse to load.
  // The loader the modpack asks for: pinned, or with 'auto' the newest stable one (one small request; offline keeps
  // the newest already installed). A new loader is just another profile: mods stay as they are.
  const has = v => fs.existsSync(path.join(P.MC, 'versions', `fabric-loader-${v}-${P.MC_VERSION}`, `fabric-loader-${v}-${P.MC_VERSION}.json`));
  let want = P.LOADER_VERSION || (autoLoader ? await require('./versions').latestLoader() : null);
  let fabricOk = false;
  try { fabricOk = want ? has(want) : game.cmpVer(game.findFabricVersion().split('-')[2], MIN_FABRIC) >= 0; } catch {}
  if (fabricOk && complete()) return false;
  const hasVanilla = fs.existsSync(path.join(P.MC, 'versions', P.MC_VERSION, `${P.MC_VERSION}.json`));
  if (!fabricOk || (hasVanilla && !complete())) { say(want ? 'Updating Fabric loader to ' + want : 'Installing Fabric'); await installFabric(say, want || undefined); }
  // Re-run the vanilla part when the profile exists but files are missing: it only fetches what's absent.
  if (!hasVanilla || !complete()) await installVanilla(say);
  if (!complete()) throw new Error('Minecraft is still missing files after the download. Check the connection and press Play again.');
  return !hasVanilla;   // "fresh" = Minecraft itself was new; a loader update alone must not re-run the starter mods
}

module.exports = { ensure, complete, getJson, fetchFile, get };
