'use strict';
// Java 25 for every Orbit PC. The installer ships Java 21, but Java 25 + G1 measured 1727 avg FPS vs
// Java 21 + ZGC's 702 in the same world (2026-12-05). If no Java 25 is installed, Orbit fetches Eclipse
// Temurin 25 (JRE) from Adoptium once, checks its SHA-256 against Adoptium's own listing, and unpacks
// it to ~/.orbit/runtime/jre25. game.findJava() picks it up from then on; until then Java 21 is used.
const fs = require('fs');
const path = require('path');
const { execFile } = require('child_process');
const P = require('./paths');

const DIR = path.join(P.DATA, 'runtime');
const HOME = path.join(DIR, 'jre25');
const API = 'https://api.adoptium.net/v3/assets/latest/25/hotspot?os=windows&architecture=x64&image_type=jre&vendor=eclipse';

const javaw = () => path.join(HOME, 'bin', 'javaw.exe');
const ready = () => process.platform === 'win32' && fs.existsSync(javaw());

let busy = null;
function ensure(log = () => {}) {
  if (process.platform !== 'win32' || ready()) return Promise.resolve(ready());
  return busy || (busy = fetchJre(log).catch(e => { log('Java 25 download failed: ' + e.message); return false; }).finally(() => { busy = null; }));
}

async function fetchJre(log) {
  const list = await (await fetch(API, { headers: { 'User-Agent': 'Orbit' }, signal: AbortSignal.timeout(15000) })).json();
  const pkg = list && list[0] && list[0].binary && list[0].binary.package;
  if (!pkg || !/^https:\/\/github\.com\/adoptium\//.test(pkg.link) || !/^[0-9a-f]{64}$/.test(pkg.checksum)) throw new Error('unexpected Adoptium listing');
  log(`Downloading Java 25 (${Math.round(pkg.size / 1048576)} MB) for more FPS…`);
  const res = await fetch(pkg.link, { headers: { 'User-Agent': 'Orbit' }, signal: AbortSignal.timeout(600000) });
  if (!res.ok) throw new Error('HTTP ' + res.status);
  const buf = Buffer.from(await res.arrayBuffer());
  const sha = require('crypto').createHash('sha256').update(buf).digest('hex');
  if (sha !== pkg.checksum) throw new Error('checksum mismatch');
  fs.mkdirSync(DIR, { recursive: true });
  const zip = path.join(DIR, 'jre25.zip'), tmp = path.join(DIR, 'unpack');
  fs.writeFileSync(zip, buf);
  fs.rmSync(tmp, { recursive: true, force: true }); fs.mkdirSync(tmp);
  await new Promise((ok, no) => execFile(path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'tar.exe'), ['-xf', zip, '-C', tmp], e => e ? no(e) : ok()));
  const top = fs.readdirSync(tmp).find(d => fs.existsSync(path.join(tmp, d, 'bin', 'javaw.exe')));
  if (!top) throw new Error('no javaw.exe in the archive');
  fs.rmSync(HOME, { recursive: true, force: true });
  fs.renameSync(path.join(tmp, top), HOME);
  fs.rmSync(tmp, { recursive: true, force: true }); fs.rmSync(zip, { force: true });
  log('Java 25 ready: it is used from the next launch.');
  return true;
}

module.exports = { ensure, ready, javaw, HOME };
