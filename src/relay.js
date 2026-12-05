'use strict';
// Signed relay messages, launcher side (the agent's Relay.java writes them). A message ends in " ~<spki> <sig>"
// (base64url Ed25519); the first key heard for a player's UUID is pinned in ~/.orbit/relay-pins, shared with the
// game. Unsigned messages (older Orbits) count only for UUIDs never seen signed.
// ponytail: trust on first use; a forger who posts for a UUID before its owner ever does holds the pin.
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');

const TOPIC = 'orbit-fx-9d11c15fe764aad5fce5bff5';   // the public relay topic (ntfy.sh); messages on it are signed
const PINS = path.join(os.homedir(), '.orbit', 'relay-pins');
let pins = null;
function load() {
  if (pins) return pins;
  pins = new Map();
  try { for (const l of fs.readFileSync(PINS, 'utf8').split('\n')) { const [u, k] = l.trim().split(' '); if (u && k && !pins.has(u)) pins.set(u, k); } } catch {}
  return pins;
}

/** The payload if the message may be trusted, else null. pinned: the message speaks for the UUID it starts with. */
function open(message, pinned = true, store = load(), save = true) {
  const at = message.lastIndexOf(' ~');
  const payload = at < 0 ? message : message.slice(0, at), uuid = payload.slice(0, 32);
  if (at < 0) return pinned && store.has(uuid) ? null : payload;
  const ks = message.slice(at + 2).split(' ');
  if (ks.length !== 2) return null;
  try {
    const key = crypto.createPublicKey({ key: Buffer.from(ks[0], 'base64url'), format: 'der', type: 'spki' });
    if (!crypto.verify(null, Buffer.from(payload, 'utf8'), key, Buffer.from(ks[1], 'base64url'))) return null;
  } catch { return null; }
  if (!pinned) return payload;
  const had = store.get(uuid);
  if (had && had !== ks[0]) return null;
  if (!had) {
    store.set(uuid, ks[0]);
    if (save) try { fs.mkdirSync(path.dirname(PINS), { recursive: true }); fs.appendFileSync(PINS, `${uuid} ${ks[0]}\n`); } catch {}
  }
  return payload;
}

/** Relay lines (ntfy JSON) oldest first, with each message replaced by its trusted payload; untrusted ones dropped. */
function messages(text, store, save) {
  const out = [];
  for (const line of text.split('\n')) {
    let m; try { m = JSON.parse(line); } catch { continue; }
    if (m.event !== 'message' || typeof m.message !== 'string') continue;
    const word = m.message.slice(33).split(' ')[0];
    const p = open(m.message, !/^kfx|^killfx$/.test(word), store, save);
    if (p != null) out.push({ ...m, message: p });
  }
  return out.sort((a, b) => a.time - b.time);
}

module.exports = { open, messages, TOPIC };

if (require.main === module) {   // self-check: node src/relay.js (touches no files)
  const assert = require('assert');
  const { privateKey, publicKey } = crypto.generateKeyPairSync('ed25519');
  const sign = (p, k = privateKey, pub = publicKey) => `${p} ~${pub.export({ type: 'spki', format: 'der' }).toString('base64url')} ${crypto.sign(null, Buffer.from(p), k).toString('base64url')}`;
  const store = new Map(), u = 'a'.repeat(32);
  assert.equal(open(sign(u + ' dab'), true, store, false), u + ' dab');
  assert.equal(open(sign(u + ' dab').replace(' dab', ' slap'), true, store, false), null);   // tampered
  const other = crypto.generateKeyPairSync('ed25519');
  assert.equal(open(sign(u + ' dab', other.privateKey, other.publicKey), true, store, false), null);   // another key for a pinned player
  assert.equal(open(u + ' dab', true, store, false), null);   // unsigned for a pinned player
  assert.equal(open('b'.repeat(32) + ' dab', true, store, false), 'b'.repeat(32) + ' dab');   // old Orbit, never seen signed
  assert.equal(open(sign(u + ' kfxb', other.privateKey, other.publicKey), false, store, false), u + ' kfxb');   // kill fx names the victim
  console.log('relay self-check ok');
}
