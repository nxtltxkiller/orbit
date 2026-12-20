'use strict';
// Nitro inside Orbit: the Windows gaming tweaks from Downloads\nitro (assets/nitro/engine.ps1, one undo file in
// ~/.nitro/undo.json shared with the standalone app) plus the network fix (assets/nitro/netfix.ps1).
// Per-user tweaks run directly; machine-wide ones and the network fix run in one elevated PowerShell (a UAC prompt
// the player has to accept). Nothing runs until the player clicks Apply or Undo on the Nitro page.
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFile } = require('child_process');
const DIR = path.join(__dirname, '..', 'assets', 'nitro');
const ENGINE = path.join(DIR, 'engine.ps1');
const STATE = path.join(os.homedir(), '.nitro');
const PS = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'WindowsPowerShell', 'v1.0', 'powershell.exe');

function ps(args, timeout = 300000) {
  return new Promise((ok, fail) => execFile(PS, ['-NoProfile', '-ExecutionPolicy', 'Bypass', ...args], { windowsHide: true, timeout, maxBuffer: 32 << 20 },
    (e, out, err) => (e && !out ? fail(new Error(String(err || e.message).trim().slice(0, 400))) : ok(out))));
}
const q = s => "'" + String(s).replace(/'/g, "''") + "'";   // a PowerShell single-quoted string

/** Every tweak with its status: [{ id, group, title, why, note, gain, rec, admin, applied, ... }] */
async function list() {
  const out = await ps(['-File', ENGINE, '-Action', 'list', '-State', STATE]);
  return JSON.parse(out.slice(out.indexOf('[')));
}

/** Runs PowerShell elevated (one UAC prompt), waits, returns what the script wrote to its out file. */
async function elevated(fileArgs, outFile) {
  fs.mkdirSync(STATE, { recursive: true });
  try { fs.unlinkSync(outFile); } catch {}
  const errFile = outFile + '.log';
  try { fs.unlinkSync(errFile); } catch {}
  // the elevated copy runs a small wrapper so anything it prints (errors included) lands in errFile
  const call = fileArgs[0] === '-File' ? `& ${q(fileArgs[1])} ${fileArgs.slice(2).map(a => (/^-/.test(a) ? a : q(a))).join(' ')}` : fileArgs[1];
  const wrapper = path.join(STATE, 'orbit-elevated.ps1');
  fs.writeFileSync(wrapper, `$ErrorActionPreference = 'Continue'
try { & { ${call} } *> ${q(errFile)} } catch { $_ | Out-File -Append ${q(errFile)} }
`);
  const inner = `-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "${wrapper}"`;
  const code = await ps(['-Command', `try { $p = Start-Process -FilePath ${q(PS)} -Verb RunAs -Wait -PassThru -WindowStyle Hidden -ArgumentList ${q(inner)}; 'ok' } catch { 'declined' }`], 600000).catch(e => 'error ' + e.message);
  if (/declined/.test(code)) throw new Error('Windows admin permission was declined (or the prompt was closed), so nothing was changed.');
  if (!fs.existsSync(outFile)) {
    let why = ''; try { why = fs.readFileSync(errFile, 'utf8').split(String.fromCharCode(13)).join('').trim().split(String.fromCharCode(10)).slice(-6).join(' | '); } catch {}
    throw new Error('The admin step did not finish' + (why ? ': ' + why : '.'));
  }
  return fs.readFileSync(outFile, 'utf8').replace(/^﻿/, '');   // PowerShell 5 writes a BOM
}

/** apply | undo the given tweak ids: per-user ones directly, machine-wide ones elevated. */
async function run(action, ids) {
  if (!['apply', 'undo'].includes(action)) throw new Error('bad action');
  const all = await list(), pick = new Set(ids), res = { ok: true, errors: [], log: [] };
  const adminIds = all.filter(t => pick.has(t.id) && t.admin).map(t => t.id), userIds = all.filter(t => pick.has(t.id) && !t.admin).map(t => t.id);
  fs.mkdirSync(STATE, { recursive: true });
  const merge = r => { if (!r) return; if (r.ok === false) res.ok = false; res.errors.push(...(r.errors || [])); res.log.push(...(r.log || [])); };
  if (adminIds.length) {
    const outFile = path.join(STATE, 'orbit-admin-result.json');
    try { merge(JSON.parse(await elevated(['-File', ENGINE, '-Action', action, '-Admin', '-Ids', adminIds.join(','), '-State', STATE, '-Out', outFile], outFile))); }
    catch (e) { res.ok = false; res.errors.push(e.message); return res; }
  }
  if (userIds.length) {
    const outFile = path.join(STATE, 'orbit-user-result.json');
    try { fs.unlinkSync(outFile); } catch {}
    await ps(['-File', ENGINE, '-Action', action, '-User', '-Ids', userIds.join(','), '-State', STATE, '-Out', outFile]).catch(e => res.errors.push(e.message));
    try { merge(JSON.parse(fs.readFileSync(outFile, 'utf8').replace(/^﻿/, ''))); } catch {}
  }
  return res;
}

/** The network fix (DNS, Wi-Fi card, power saving, update sharing), or its undo. Elevated; returns its printout. */
async function network(undo) {
  fs.mkdirSync(STATE, { recursive: true });
  const done = path.join(STATE, 'orbit-network.done');
  const script = path.join(DIR, undo ? 'netfix-undo.ps1' : 'netfix.ps1');
  await elevated(['-Command', `& ${q(script)} -NoPause; Set-Content -LiteralPath ${q(done)} -Value done`], done);
  let text = ''; try { text = fs.readFileSync(done + '.log', 'utf8'); } catch {}
  return text.split(String.fromCharCode(13)).join('').split(String.fromCharCode(10)).filter(l => l.trim()).slice(-40);
}

module.exports = { list, run, network, elevated, STATE };
