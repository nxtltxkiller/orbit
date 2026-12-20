'use strict';
// Orbit Party: the signalling for party voice chat, over the public relay (ntfy.sh), with no Orbit server.
// Everyone in a party shares one invite code (ORB-XXXXX-XXXXX, 50 random bits). The relay topic is a hash of
// the code and every message is sealed with AES-256-GCM under a key derived from the code (HKDF), so the relay
// sees only scrambled bytes on a random-looking topic: no names, no SDP. Voice itself is WebRTC in the window
// (DTLS-SRTP, browser to browser); this file only carries hello/offer/answer/ice/state/leave/play messages.
const crypto = require('crypto');
const https = require('https');
const fs = require('fs');
const path = require('path');
const { _seal: seal, _open: open } = require('./chat');   // AES-256-GCM over deflated JSON

const RELAY = 'ntfy.sh';
const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';   // Crockford base32: no I, L, O, U
const MAX_BYTES = 3900;   // the relay turns anything over 4096 bytes into an attachment

/** A fresh invite code: 10 symbols of 5 bits = 50 random bits. */
function newCode() {
  const b = crypto.randomBytes(10);
  const s = Array.from(b, x => ALPHABET[x & 31]).join('');
  return `ORB-${s.slice(0, 5)}-${s.slice(5)}`;
}
/** Accepts what people paste ("orb-7kq2x-m4pzt", "7KQ2XM4PZT", with spaces) and returns ORB-XXXXX-XXXXX. */
function normalize(code) {
  let s = String(code || '').toUpperCase().replace(/[^0-9A-Z]/g, '');
  if (s.startsWith('ORB') && s.length === 13) s = s.slice(3);
  s = s.replace(/O/g, '0').replace(/[IL]/g, '1');
  if (s.length !== 10 || [...s].some(c => !ALPHABET.includes(c))) throw new Error("That isn't a party code. It looks like ORB-7KQ2X-M4PZT.");
  return `ORB-${s.slice(0, 5)}-${s.slice(5)}`;
}
const topicOf = code => 'orbit-party-' + crypto.createHash('sha256').update(code).digest('hex').slice(0, 24);
const keyOf = code => Buffer.from(crypto.hkdfSync('sha256', Buffer.from(code), Buffer.alloc(0), Buffer.from('orbit-party-v1'), 32));

let cur = null;   // { code, topic, key, stop() }

function post(topic, body) {
  return new Promise((resolve, reject) => {
    const req = https.request({ host: RELAY, path: '/' + topic, method: 'POST', headers: { 'User-Agent': 'Orbit', 'Content-Type': 'text/plain' }, timeout: 15000 }, res => {
      res.resume();
      res.on('end', () => (res.statusCode < 300 ? resolve() : reject(new Error('relay said ' + res.statusCode))));
    });
    req.on('error', reject);
    req.on('timeout', () => req.destroy(new Error('relay timed out')));
    req.end(body);
  });
}

// The relay's JSON stream: one JSON object per line. Reconnects with backoff; a stream that goes quiet past
// two keep-alives (the relay sends one every ~45 s) is treated as dead.
function listen(topic, key, emit) {
  let stopped = false, wait = 1000, req = null, idle = null;
  const kick = () => { clearTimeout(idle); idle = setTimeout(() => req && req.destroy(new Error('stalled')), 100000); };
  const retry = () => {
    clearTimeout(idle);
    if (stopped) return;
    emit({ t: 'relay', up: false });
    setTimeout(connect, wait);
    wait = Math.min(wait * 2, 30000);
  };
  const connect = () => {
    if (stopped) return;
    let once = false; const again = () => { if (!once) { once = true; retry(); } };   // a cut connection gives 'close' only
    req = https.get({ host: RELAY, path: `/${topic}/json`, headers: { 'User-Agent': 'Orbit' } }, res => {
      if (res.statusCode !== 200) { res.resume(); res.on('close', again); res.on('error', () => {}); return; }
      let buf = '';
      res.setEncoding('utf8');
      kick();
      res.on('data', chunk => {
        kick();
        buf += chunk;
        let i;
        while ((i = buf.indexOf('\n')) >= 0) {
          const line = buf.slice(0, i); buf = buf.slice(i + 1);
          let m; try { m = JSON.parse(line); } catch { continue; }
          if (m.event === 'open') { wait = 1000; emit({ t: 'relay', up: true }); continue; }
          if (m.event !== 'message') continue;
          let obj; try { obj = open(key, m.message); } catch { continue; }   // not sealed with this party's key: skip
          if (!obj || typeof obj !== 'object' || typeof obj.t !== 'string' || obj.t === 'relay') continue;
          if (Math.abs(Date.now() - (obj.at || 0)) > 120000) continue;   // stale or replayed
          emit(obj);
        }
      });
      res.on('close', again);
      res.on('error', () => {});
    });
    req.on('error', again);
  };
  connect();
  return () => { stopped = true; clearTimeout(idle); if (req) req.destroy(); };
}

/** Joins (or, with no code, creates) a party. emit(obj) gets every decrypted message plus { t: 'relay', up }. */
function join(code, emit) {
  leave();
  code = code ? normalize(code) : newCode();
  const topic = topicOf(code), key = keyOf(code);
  cur = { code, topic, key, stop: listen(topic, key, emit) };
  return { code };
}
function leave() {
  if (cur) { cur.stop(); cur = null; clearTimeout(writeTimer); writeTimer = null; writeFile({ v: 1, members: [] }); }
  return null;
}

// ------------------------------------------------------------------ party.json for the game
// The in-game agent draws the party on Minecraft's title and multiplayer screens from
// <instance>/config/orbit/party.json. The window sends the roster whenever membership, leader, mute or
// speaking changes; it is written atomically, at most ~4 times a second.
const SKIN_RE = /^https:\/\/textures\.minecraft\.net\/texture\/[0-9a-f]{16,96}$/i;
const cleanMember = m => ({
  id: String(m && m.id || '').replace(/[^0-9a-f]/g, '').slice(0, 16),
  name: String(m && m.name || '').replace(/[^\w .-]/g, '').slice(0, 16) || 'Player',
  uuid: /^[0-9a-f]{32}$|^[0-9a-f-]{36}$/i.test(m && m.uuid || '') ? m.uuid : '',
  skin: SKIN_RE.test(m && m.skin || '') ? m.skin : '',
  slim: !!(m && m.slim), leader: !!(m && m.leader), me: !!(m && m.me), muted: !!(m && m.muted), speaking: !!(m && m.speaking),
});
const partyFile = () => path.join(require('./paths').INSTANCE, 'config', 'orbit', 'party.json');
let pending = null, lastWrite = 0, writeTimer = null;
function writeFile(obj) {
  try {
    const f = partyFile();
    fs.mkdirSync(path.dirname(f), { recursive: true });
    fs.writeFileSync(f + '.tmp', JSON.stringify(obj));
    fs.renameSync(f + '.tmp', f);
  } catch (e) { console.log('[party] party.json write failed:', e.message); }
}
function state(snap) {
  if (!cur) return false;
  const members = (snap && Array.isArray(snap.members) ? snap.members : []).slice(0, 5).map(cleanMember);
  pending = { v: 1, updated: Date.now(), code: cur.code, members };
  if (!writeTimer) writeTimer = setTimeout(() => { writeTimer = null; lastWrite = Date.now(); if (cur) writeFile(pending); }, Math.max(0, 250 - (Date.now() - lastWrite)));
  return true;
}

/** Seals one message for the party and posts it. msg: { t, f, to?, ... } from the window. */
async function send(msg) {
  if (!cur) throw new Error('Not in a party.');
  if (!msg || typeof msg !== 'object' || typeof msg.t !== 'string') throw new Error('Bad party message.');
  const body = seal(cur.key, { ...msg, at: Date.now() });
  if (body.length > MAX_BYTES) throw new Error('Party message too big (' + body.length + ' bytes).');
  await post(cur.topic, body);
  return true;
}

module.exports = { active: () => !!cur, join, leave, send, state, newCode, normalize, topicOf, keyOf };

// ------------------------------------------------------------------ self-check: node src/party.js
if (require.main === module) {
  const assert = require('assert');
  const c = newCode();
  assert.match(c, /^ORB-[0-9A-HJKMNP-TV-Z]{5}-[0-9A-HJKMNP-TV-Z]{5}$/);
  assert.notStrictEqual(newCode(), c);
  assert.strictEqual(normalize(' orb 7kq2x-m4pzt '), 'ORB-7KQ2X-M4PZT');
  assert.strictEqual(normalize('7KQ2XM4PZT'), 'ORB-7KQ2X-M4PZT');
  assert.strictEqual(normalize('ORB-7KQ2X-M4PZO'), 'ORB-7KQ2X-M4PZ0');
  assert.throws(() => normalize('ORB-123'));
  assert.throws(() => normalize('ORB-UUUUU-UUUUU'));
  const expect = 'orbit-party-' + crypto.createHash('sha256').update('ORB-7KQ2X-M4PZT').digest('hex').slice(0, 24);
  assert.strictEqual(topicOf('ORB-7KQ2X-M4PZT'), expect);
  assert.strictEqual(topicOf('ORB-7KQ2X-M4PZT').length, 'orbit-party-'.length + 24);
  assert.notStrictEqual(topicOf('ORB-7KQ2X-M4PZT'), topicOf('ORB-7KQ2X-M4PZV'));
  const k = keyOf('ORB-7KQ2X-M4PZT');
  assert.strictEqual(k.length, 32);
  const msg = { t: 'hello', f: 'abc', name: 'NTx', at: Date.now() };
  const sealed = seal(k, msg);
  assert.deepStrictEqual(open(k, sealed), msg);
  assert.ok(!sealed.includes('NTx'));
  const b = Buffer.from(sealed, 'base64'); b[b.length - 1] ^= 1;   // flip one bit of the ciphertext
  assert.throws(() => open(k, b.toString('base64')));
  const t = Buffer.from(sealed, 'base64'); t[14] ^= 1;   // flip one bit of the auth tag
  assert.throws(() => open(k, t.toString('base64')));
  assert.throws(() => open(keyOf('ORB-7KQ2X-M4PZV'), sealed));   // another party's key
  const cm = cleanMember({ id: 'abc', name: 'Ev<il>"', skin: 'javascript:x', uuid: 'zz', slim: 1, leader: 0, muted: 'yes' });
  assert.deepStrictEqual(cm, { id: 'abc', name: 'Evil', uuid: '', skin: '', slim: true, leader: false, me: false, muted: true, speaking: false });
  assert.strictEqual(cleanMember({ skin: 'https://textures.minecraft.net/texture/0123456789abcdef0123' }).skin, 'https://textures.minecraft.net/texture/0123456789abcdef0123');
  assert.strictEqual(state({ members: [] }), false);   // not in a party: nothing written
  console.log('party self-check ok');
}
