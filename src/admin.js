'use strict';
const relay = require('./relay');
// Owner-only Admin page (shown only on the PC holding ~/.orbit-owner/cape-signing-key.pem):
//  - staff roles ("inwardo -> CEO"): signed with the owner key and published as staff.txt on the orbit-releases
//    "staff" release (a pre-release, so the auto-updater's "latest" never points at it). The game verifies the
//    signature (agent Staff.java) and shows the role in the tab list and name tags.
//  - real downloads: GitHub's download counts for every release.
//  - Orbit players seen in the last 12 h on the relay (their SR broadcasts).
//  - demo users: made-up rows generated here on request, marked DEMO, never saved, sent or counted anywhere.
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { execFile } = require('child_process');
const REPO = 'nxtltxkiller/orbit-releases';
const STAFF_FILE = path.join(os.homedir(), '.orbit-owner', 'staff.json');
const NAME = /^[A-Za-z0-9_]{1,16}$/, ROLE = /^[A-Za-z0-9 +&.-]{1,16}$/, UUID = /^[0-9a-f]{32}$/;

/** A premium account's UUID (32 hex) from Mojang; throws for a name with no Mojang account. */
async function mojangUuid(name) {
  const r = await fetch(`https://api.mojang.com/users/profiles/minecraft/${encodeURIComponent(name)}`, { headers: { 'User-Agent': 'Orbit' }, signal: AbortSignal.timeout(8000) });
  const id = r.ok ? String((await r.json()).id || '').toLowerCase() : '';
  if (!UUID.test(id)) throw new Error(`${name} has no Minecraft account (roles go by account UUID).`);
  return id;
}

function staffList() { try { return JSON.parse(fs.readFileSync(STAFF_FILE, 'utf8')); } catch { return []; } }
function saveStaff(list) { fs.writeFileSync(STAFF_FILE, JSON.stringify(list, null, 2)); }

/**
 * The signed file the game reads: "uuid<TAB>name<TAB>role" lines (roles go by Mojang UUID), plus the old
 * "name<TAB>role" lines that only older Orbits read, then "sig<TAB>base64" over everything before it.
 */
function signedText(list, key) {
  const body = ['# Orbit staff roles, signed by the Orbit owner',
    ...list.filter(s => UUID.test(s.uuid || '')).map(s => `${s.uuid}\t${s.name}\t${s.role}`),
    ...list.map(s => `${s.name}\t${s.role}`)].join('\n');
  return body + '\nsig\t' + crypto.sign(null, Buffer.from(body, 'utf8'), key).toString('base64') + '\n';
}

function gh(args) {
  return new Promise((res, rej) => execFile('gh', args, { timeout: 60000, windowsHide: true }, (e, out, err) => (e ? rej(new Error(String(err || e.message).trim())) : res(out))));
}
/** Saves the list and publishes it (creating the "staff" pre-release the first time). */
async function setStaff(list, key) {
  list = list.map(s => ({ name: String(s.name).trim(), role: String(s.role).trim() })).filter(s => NAME.test(s.name) && ROLE.test(s.role));
  const had = new Map(staffList().map(s => [String(s.name).toLowerCase(), s.uuid]));
  for (const s of list) s.uuid = UUID.test(had.get(s.name.toLowerCase()) || '') ? had.get(s.name.toLowerCase()) : await mojangUuid(s.name);
  saveStaff(list);
  const file = path.join(os.tmpdir(), 'staff.txt');
  fs.writeFileSync(file, signedText(list, key));
  try { await gh(['release', 'view', 'staff', '--repo', REPO]); }
  catch { await gh(['release', 'create', 'staff', '--repo', REPO, '--prerelease', '--latest=false', '--title', 'Orbit staff', '--notes', 'Signed staff roles shown in game. Managed from the Orbit Admin page.']); }
  await gh(['release', 'upload', 'staff', file, '--clobber', '--repo', REPO]);
  // and as staff.txt in the repo: the game reads it through api.github.com, which every network reaches
  // (the release-asset host timed out from Java on the owner's ISP)
  let sha = '';
  try { sha = JSON.parse(await gh(['api', `repos/${REPO}/contents/staff.txt`])).sha || ''; } catch {}
  const put = ['api', '-X', 'PUT', `repos/${REPO}/contents/staff.txt`, '-f', 'message=Update Orbit staff roles', '-f', 'content=' + fs.readFileSync(file).toString('base64')];
  if (sha) put.push('-f', 'sha=' + sha);
  await gh(put);
  return list;
}

/** Download counts per release: the installer and the auto-update zip. */
async function downloads() {
  const r = await fetch(`https://api.github.com/repos/${REPO}/releases?per_page=100`, { headers: { 'User-Agent': 'Orbit', Accept: 'application/vnd.github+json' }, signal: AbortSignal.timeout(10000) });
  if (!r.ok) throw new Error('GitHub said ' + r.status);
  const rel = (await r.json()).filter(x => x.tag_name !== 'staff');
  const rows = rel.map(x => {
    const n = name => (x.assets.find(a => a.name === name) || {}).download_count || 0;
    return { tag: x.tag_name, at: x.published_at, installs: n('Orbit-Setup.exe'), updates: n('app.zip') };
  });
  return { rows, installs: rows.reduce((a, b) => a + b.installs, 0), updates: rows.reduce((a, b) => a + b.updates, 0) };
}

// ---- demo users: deterministic made-up rows, only ever built on this PC for the owner to look at
// Name pieces mixed in many styles (Word+Word, word_word, xWordx, WordNN, lowercase, ...) so no two look alike.
const A = ['Shadow', 'Frost', 'Blaze', 'Void', 'Night', 'Crystal', 'Storm', 'Ember', 'Toxic', 'Lunar', 'Nova', 'Iron', 'Ghost', 'Pixel', 'Neon', 'Rogue', 'Turbo', 'Venom', 'Arctic', 'Solar',
  'Silent', 'Lazy', 'Crimson', 'Sneaky', 'Salty', 'Cosmic', 'Feral', 'Mellow', 'Rusty', 'Wild', 'Dark', 'Swift', 'Hollow', 'Sour', 'Rapid', 'Quiet', 'Grim', 'Lucky', 'Tiny', 'Big'];
const B = ['Wolf', 'Slayer', 'Ninja', 'Tap', 'Clutch', 'Sniper', 'King', 'Fox', 'Reaper', 'Strafe', 'Crit', 'Combo', 'Hawk', 'Bolt', 'Rush', 'Trap', 'Pearl', 'Totem', 'Blade', 'Byte',
  'Panda', 'Otter', 'Duck', 'Pickle', 'Noodle', 'Bean', 'Toast', 'Frog', 'Mango', 'Raven', 'Viper', 'Moth', 'Badger', 'Cobra', 'Lynx', 'Comet', 'Golem', 'Yeti', 'Owl', 'Shark'];
const SOLO = ['vxpe', 'Kaizen', 'Tsukio', 'zyphr', 'Lumen', 'Orrin', 'Kyzo', 'Jexx', 'Nyrox', 'Vexa', 'Zenkai', 'Rizo', 'Kiraz', 'Myst', 'Sorrow', 'Aster', 'Crux', 'Fenn', 'Ilex', 'Juno'];
const TIERS = ['LT5', 'HT5', 'LT4', 'HT4', 'LT3', 'HT3', 'LT2', 'HT2', 'LT1', 'HT1'];
function demoUsers(n = 1000) {
  let s = 1234567;
  const rnd = () => (s = (Math.imul(s, 1664525) + 1013904223) >>> 0) / 4294967296;
  const pick = a => a[Math.floor(rnd() * a.length)];
  const styles = [
    () => pick(A) + pick(B),
    () => pick(A) + pick(B) + Math.floor(rnd() * 999),
    () => (pick(A) + '_' + pick(B)).toLowerCase(),
    () => 'x' + pick(A) + pick(B) + 'x',
    () => pick(SOLO) + (rnd() < 0.5 ? '' : Math.floor(rnd() * 99)),
    () => pick(B).toLowerCase() + pick(['_', '', '.']).replace('.', '') + pick(['pvp', 'mc', 'yt', 'tv', 'gg', 'ez']),
    () => 'Its' + pick(A) + pick(B),
    () => pick(A) + pick(SOLO),
    () => pick(SOLO).toLowerCase() + '_' + (2000 + Math.floor(rnd() * 12)),
  ];
  const used = new Set(), out = [];
  while (out.length < n) {
    const name = pick(styles)().slice(0, 16);
    if (!/^[A-Za-z0-9_]{3,16}$/.test(name) || used.has(name.toLowerCase())) continue;   // every name unique
    used.add(name.toLowerCase());
    const sr = Math.round(900 + Math.pow(rnd(), 1.8) * 1200);
    out.push({ demo: true, name, sr, tier: sr < 1000 ? 'Unranked' : TIERS[Math.min(9, Math.floor((sr - 1000) / 100))] });   // same ladder as Ranked
  }
  return out;
}

/** The published staff list (staff.txt on the releases), for the read-only Admin page. */
async function publicStaff() {
  try {
    const r = await fetch(`https://github.com/${REPO}/releases/download/staff/staff.txt`, { headers: { 'User-Agent': 'Orbit' }, signal: AbortSignal.timeout(8000) });
    return (await r.text()).split(String.fromCharCode(10)).map(l => l.split(String.fromCharCode(9))).filter(p => p.length === 3 && UUID.test(p[0]) && NAME.test(p[1])).map(([uuid, name, role]) => ({ uuid, name, role: role.trim() }));
  } catch { return []; }
}

/** Everyone's playtime from the relay (owner's Admin page only): newest per player, most hours first. */
async function playtimes() {
  const r = await fetch(`https://ntfy.sh/${relay.TOPIC}/json?since=12h&poll=1`, { headers: { 'User-Agent': 'Orbit' }, signal: AbortSignal.timeout(10000) });
  const by = new Map();
  for (const m of relay.messages(await r.text())) {   // signature-checked payloads (relay.js)
    const x = /^([0-9a-f]{32}) pt (\d{1,7}) ([A-Za-z0-9_]{1,16})$/.exec(m.message || '');
    if (x) { const k = x[3].toLowerCase(), p = by.get(k); if (!p || p.at <= m.time) by.set(k, { name: x[3], minutes: +x[2], at: m.time }); }
  }
  return [...by.values()].sort((a, b) => b.minutes - a.minutes);
}

module.exports = { playtimes, publicStaff, staffList, setStaff, signedText, downloads, demoUsers, NAME, ROLE };

if (require.main === module) {   // self-check: node src/admin.js
  const assert = require('assert');
  const { privateKey, publicKey } = crypto.generateKeyPairSync('ed25519');
  const t = signedText([{ name: 'inwardo', role: 'CEO' }], privateKey);
  const at = t.lastIndexOf('\nsig\t');
  assert.ok(crypto.verify(null, Buffer.from(t.slice(0, at), 'utf8'), publicKey, Buffer.from(t.slice(at + 5).trim(), 'base64')));
  assert.ok(t.includes('inwardo\tCEO'));
  const d = demoUsers(1000);
  assert.equal(d.length, 1000); assert.ok(d.every(u => u.demo === true));
  assert.equal(new Set(d.map(u => u.name.toLowerCase())).size, 1000);   // all unique
  assert.deepEqual(demoUsers(5), demoUsers(5));   // stable
  console.log('admin self-check ok');
}
