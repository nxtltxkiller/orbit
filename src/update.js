'use strict';
// Auto-update: on start, read latest.json from the newest GitHub release. If it names a higher version,
// download app.zip (Orbit's resources\app only, a few MB), check its SHA-256, and unpack it beside the
// running copy as resources\app.new. The swap happens when Orbit quits, so nothing changes under a
// running launcher or game; if the swap fails (a file in use), the old copy is put back and it retries
// on the next quit. Mods, settings and the login live in ~/.orbit and are never touched.
const { app, net } = require('electron');
const fs = require('fs');
const path = require('path');
const os = require('os');
const crypto = require('crypto');
const { execFile } = require('child_process');
const { cmpVer } = require('./game');

// Every update must carry an Ed25519 signature (latest.json "sig", base64) over "version\nsha256" from the owner's update key
// (~/.orbit-owner/update-signing-key.pem; scripts/release.ps1 signs). Unsigned or mis-signed updates are refused, so a
// changed feed, a hijacked release or a swapped app.zip can't run code here. Same key and message as native/src/update.rs.
const UPDATE_PUB = crypto.createPublicKey({ key: Buffer.concat([Buffer.from('302a300506032b6570032100', 'hex'), Buffer.from('r3IEu3ob4OeSpqTeHYjpPGqCbRSaopiTvOkwZkKP7Ig=', 'base64')]), format: 'der', type: 'spki' });
function signedOk(latest) {
  try {
    return /^[0-9a-f]{64}$/.test(latest.sha256) && typeof latest.sig === 'string'
      && crypto.verify(null, Buffer.from(`${latest.version}\n${latest.sha256}`), UPDATE_PUB, Buffer.from(latest.sig, 'base64'));
  } catch { return false; }
}
const FEED = process.env.ORBIT_UPDATE_FEED || 'https://github.com/nxtltxkiller/orbit-releases/releases/latest/download/latest.json';
const APP = app.getAppPath();            // ...\resources\app
const NEW = APP + '.new', OLD = APP + '.old';
const installed = () => path.basename(APP) === 'app'; // not when run from the source folder

// Private releases: with an update key (a read-only GitHub token for orbit-releases, kept only in
// ~/.orbit/update-key on this PC), the release files are fetched through GitHub's API instead of the public links.
const REPO = 'nxtltxkiller/orbit-releases';
const KEY_FILE = path.join(os.homedir(), '.orbit', 'update-key');
const readKey = () => { try { return fs.readFileSync(KEY_FILE, 'utf8').trim(); } catch { return ''; } };
function setKey(k) {
  k = String(k || '').trim();
  if (k && !/^(github_pat_|ghp_)[A-Za-z0-9_]{20,}$/.test(k)) throw new Error('That does not look like a GitHub key (github_pat_... or ghp_...).');
  fs.mkdirSync(path.dirname(KEY_FILE), { recursive: true });
  if (k) fs.writeFileSync(KEY_FILE, k); else fs.rmSync(KEY_FILE, { force: true });
  return !!k;
}
// The key only ever goes to GitHub over https; URLs come from API answers, so each is checked before the key is
// attached. Redirects (assets -> release-assets.githubusercontent.com) are cross-origin, where Chromium drops it.
const KEY_HOSTS = new Set(['api.github.com', 'github.com', 'objects.githubusercontent.com']);
function keyedOk(url) { try { const u = new URL(url); return u.protocol === 'https:' && KEY_HOSTS.has(u.hostname); } catch { return false; } }
function fetchWith(url, headers) {
  if (headers.Authorization && !keyedOk(url)) throw new Error('Update URL is not on GitHub; the update key was not sent.');
  return net.fetch(url, { headers, cache: 'no-store' });
}
async function fetchRelease(key) {   // { latest, zipUrl, headers }
  if (!key) {
    const res = await net.fetch(FEED, { cache: 'no-store' });
    if (!res.ok) throw new Error(res.status === 404 ? 'Updates are private: paste the update key in Settings.' : 'GitHub said ' + res.status);
    const latest = await res.json();
    return { latest, zipUrl: latest.url, headers: {} };
  }
  const h = { Authorization: 'Bearer ' + key, 'User-Agent': 'Orbit', 'X-GitHub-Api-Version': '2022-11-28' };
  const r = await fetchWith(`https://api.github.com/repos/${REPO}/releases/latest`, { ...h, Accept: 'application/vnd.github+json' });
  if (r.status === 401 || r.status === 404) throw new Error('The update key does not work (expired, or no access to Orbit releases).');
  if (!r.ok) throw new Error('GitHub said ' + r.status);
  const rel = await r.json();
  const asset = n => rel.assets.find(a => a.name === n);
  if (!asset('latest.json') || !asset('app.zip')) throw new Error('The newest release has no update files.');
  const dl = { ...h, Accept: 'application/octet-stream' };
  const latest = await (await fetchWith(asset('latest.json').url, dl)).json();
  return { latest, zipUrl: asset('app.zip').url, headers: dl };
}

let checking = null;   // the startup check and the button share one run
function check(say, manual) { return checking || (checking = checkOnce(say, manual).finally(() => { checking = null; })); }
async function checkOnce(say, manual) {
  if (!installed()) { if (manual) say('Updates only work in the installed Orbit.'); return; }
  fs.rmSync(OLD, { recursive: true, force: true });
  const { latest, zipUrl, headers } = await fetchRelease(readKey());
  if (cmpVer(latest.version, app.getVersion()) <= 0) { if (manual) say(`Orbit ${app.getVersion()} is the newest.`); return; }
  if (!signedOk(latest)) throw new Error(`Orbit ${latest.version} is not signed by the Orbit owner: not installed.`);
  if (readVersion(NEW) === latest.version) return say(`Orbit ${latest.version} is ready: it installs when you close Orbit.`);
  if (manual) say(`Downloading Orbit ${latest.version}...`);

  const zip = await (await fetchWith(zipUrl, headers)).arrayBuffer();
  const buf = Buffer.from(zip);
  if (crypto.createHash('sha256').update(buf).digest('hex') !== latest.sha256) throw new Error('update download was corrupted');
  const tmp = path.join(os.tmpdir(), `orbit-${latest.version}.zip`);
  fs.writeFileSync(tmp, buf);
  fs.rmSync(NEW, { recursive: true, force: true });
  fs.mkdirSync(NEW);
  try {
  await new Promise((ok, fail) => execFile(path.join(process.env.SystemRoot, 'System32', 'tar.exe'),['-xf', tmp, '-C', NEW], { windowsHide: true }, e => (e ? fail(e) : ok())));
  fs.rmSync(tmp, { force: true });
  if (readVersion(NEW) !== latest.version) throw new Error('update package has the wrong version');
  } catch (e) { fs.rmSync(NEW, { recursive: true, force: true }); throw e; }   // apply() installs whatever is there
  say(`Orbit ${latest.version} downloaded: it installs when you close Orbit.`);
}

function readVersion(dir) {
  try { return JSON.parse(fs.readFileSync(path.join(dir, 'package.json'), 'utf8')).version; } catch { return null; }
}

// Runs in a detached copy of Orbit.exe as plain Node after Orbit quits: retries the folder swap each second
// for 30 s (Windows won't rename the folder while Orbit still has files open in it), rolling back on failure.
const SWAP = `const fs=require('fs'),[A,N,O]=process.argv.slice(-3);let n=0;(function t(){
try{fs.rmSync(O,{recursive:true,force:true});fs.renameSync(A,O);try{fs.renameSync(N,A)}catch{fs.renameSync(O,A)}}
catch{if(++n<30)setTimeout(t,1000)}})()`;

/** Called on quit: hands app.new to a detached swapper, since this process still holds the app folder. */
function apply() {
  if (!installed() || !fs.existsSync(NEW)) return;
  try {
    require('child_process').spawn(process.execPath, ['-e', SWAP, APP, NEW, OLD],
      { detached: true, stdio: 'ignore', windowsHide: true, env: { ...process.env, ELECTRON_RUN_AS_NODE: '1' } }).unref();
  } catch {}
}

module.exports = { check, apply, setKey, hasKey: () => !!readKey(), keyedOk, signedOk };
