'use strict';
// Orbit Chat: friends, direct messages, groups and the signalling for voice calls, end-to-end encrypted, with no
// Orbit server. Every Orbit has its own X25519 key (in ~/.orbit/chat.json). You add a friend with their friend code
// (their name, UUID and public key); after that, everything you send them is sealed with a key only the two of you
// can work out (X25519 + HKDF + AES-256-GCM) and posted to their inbox topic on the public relay (ntfy.sh). The
// relay sees only scrambled bytes and random-looking topic names. Groups share a random key handed out in sealed
// invites. Voice and screen share run browser-to-browser (WebRTC, in the window); this file only carries the offers.
const fs = require('fs');
const path = require('path');
const os = require('os');
const crypto = require('crypto');
const https = require('https');
const zlib = require('zlib');

const FILE = path.join(os.homedir(), '.orbit', 'chat.json');
const RELAY = 'ntfy.sh';
const MAX_HISTORY = 400;   // messages kept per conversation

let state = null, emit = () => {}, me = { name: 'Player', uuid: '' }, streams = new Map();

// ------------------------------------------------------------------ storage
function load() {
  if (state) return state;
  try { state = JSON.parse(fs.readFileSync(FILE, 'utf8')); } catch { state = {}; }
  if (!state.key) {   // your identity: written to disk at once, it must never be lost
    const { publicKey, privateKey } = crypto.generateKeyPairSync('x25519');
    state.key = { pub: publicKey.export({ type: 'spki', format: 'der' }).toString('base64'), priv: privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64') };
    fs.mkdirSync(path.dirname(FILE), { recursive: true });
    fs.writeFileSync(FILE, JSON.stringify(state));
  }
  state.friends = state.friends || {};   // pub -> { name, uuid, pub, added, pending? }
  state.groups = state.groups || {};     // id -> { id, name, key, members: [pub], owner }
  state.chats = state.chats || {};       // conversation id -> [ { id, from, text, at } ]
  state.since = state.since || {};       // topic -> last relay message id (so nothing is shown twice)
  state.requests = state.requests || {}; // pub -> { name, uuid, pub, at } (people who added you)
  save();
  return state;
}
let saveTimer = null;
function save() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => {
    try { fs.mkdirSync(path.dirname(FILE), { recursive: true }); fs.writeFileSync(FILE + '.tmp', JSON.stringify(state)); fs.renameSync(FILE + '.tmp', FILE); } catch (e) { console.log('[chat] save failed', e.message); }
  }, 150);
}

// ------------------------------------------------------------------ crypto
const pubKey = b64 => crypto.createPublicKey({ key: Buffer.from(b64, 'base64'), format: 'der', type: 'spki' });
const privKey = () => crypto.createPrivateKey({ key: Buffer.from(load().key.priv, 'base64'), format: 'der', type: 'pkcs8' });
const hash = (s, n = 24) => crypto.createHash('sha256').update(s).digest('hex').slice(0, n);
const keyCache = new Map();
function pairKey(theirPub) {   // the key only you and this friend can compute
  if (!keyCache.has(theirPub)) {
    const shared = crypto.diffieHellman({ privateKey: privKey(), publicKey: pubKey(theirPub) });
    keyCache.set(theirPub, Buffer.from(crypto.hkdfSync('sha256', shared, Buffer.alloc(0), Buffer.from('orbit-chat-v1'), 32)));
  }
  return keyCache.get(theirPub);
}
function seal(key, obj) {
  const iv = crypto.randomBytes(12), c = crypto.createCipheriv('aes-256-gcm', key, iv);
  const body = Buffer.concat([c.update(zlib.deflateRawSync(Buffer.from(JSON.stringify(obj)))), c.final()]);
  return Buffer.concat([iv, c.getAuthTag(), body]).toString('base64');
}
function open(key, b64) {
  const b = Buffer.from(b64, 'base64'), d = crypto.createDecipheriv('aes-256-gcm', key, b.subarray(0, 12));
  d.setAuthTag(b.subarray(12, 28));
  return JSON.parse(zlib.inflateRawSync(Buffer.concat([d.update(b.subarray(28)), d.final()])).toString());
}
const inboxOf = pub => 'orbit-in-' + hash('inbox:' + pub);
const groupTopic = g => 'orbit-g-' + hash('group:' + g.key);

// ------------------------------------------------------------------ friend codes
/** Your friend code: share it, and whoever pastes it into Orbit can message you. */
function myCode() {
  const s = load();
  return 'ORBIT-FRIEND-' + Buffer.from(JSON.stringify({ n: me.name, u: me.uuid, k: s.key.pub })).toString('base64url');
}
function decodeCode(code) {
  const m = /ORBIT-FRIEND-([A-Za-z0-9_-]+)/.exec(String(code || ''));
  if (!m) throw new Error("That isn't an Orbit friend code.");
  const j = JSON.parse(Buffer.from(m[1], 'base64url').toString());
  if (!j.k || !j.n) throw new Error("That friend code is damaged.");
  pubKey(j.k);   // throws if it isn't a real key
  return { name: String(j.n).slice(0, 32), uuid: String(j.u || ''), pub: j.k };
}

// ------------------------------------------------------------------ relay
function post(topic, text) {
  return new Promise((resolve, reject) => {
    const req = https.request({ host: RELAY, path: '/' + topic, method: 'POST', headers: { 'User-Agent': 'Orbit', 'Content-Type': 'text/plain' }, timeout: 15000 }, res => {
      res.resume();
      res.on('end', () => (res.statusCode < 300 ? resolve() : reject(new Error('relay said ' + res.statusCode))));
    });
    req.on('error', reject);
    req.on('timeout', () => req.destroy(new Error('relay timed out')));
    req.end(text);
  });
}
function listen(topic, onEnvelope) {
  if (streams.has(topic)) return;
  let stopped = false, wait = 2000, req = null;
  const connect = () => {
    if (stopped) return;
    let once = false; const again = () => { if (!once) { once = true; retry(); } };   // a cut connection gives 'close' only
    const since = load().since[topic] || '12h';
    req = https.get({ host: RELAY, path: `/${topic}/json?since=${encodeURIComponent(since)}`, headers: { 'User-Agent': 'Orbit' } }, res => {
      wait = 2000;
      let buf = '';
      res.setEncoding('utf8');
      res.on('data', chunk => {
        buf += chunk;
        let i;
        while ((i = buf.indexOf('\n')) >= 0) {
          const line = buf.slice(0, i); buf = buf.slice(i + 1);
          let m; try { m = JSON.parse(line); } catch { continue; }
          if (m.event !== 'message') continue;
          load().since[topic] = m.id; save();
          try { onEnvelope(m.message, m.time); } catch (e) { /* not for us, or damaged: skip */ }
        }
      });
      res.on('close', again); res.on('error', () => {});
    });
    req.on('error', again);
  };
  const retry = () => { if (!stopped) setTimeout(connect, wait); wait = Math.min(wait * 2, 60000); };
  streams.set(topic, { stop: () => { stopped = true; if (req) req.destroy(); } });
  connect();
}

// ------------------------------------------------------------------ sending
function envelopeTo(friendPub, obj) {   // sealed for one friend, posted to their inbox
  const s = load(), c = seal(pairKey(friendPub), obj), topic = inboxOf(friendPub);
  if (c.length < 3400) return post(topic, JSON.stringify({ f: s.key.pub, c }));
  // The relay takes 4096 bytes a message: a big one (a call with video) goes in numbered parts.
  const id = msgId(), n = Math.ceil(c.length / 3400);
  return Promise.all(Array.from({ length: n }, (_, i) => post(topic, JSON.stringify({ f: s.key.pub, id, i, n, p: c.slice(i * 3400, (i + 1) * 3400) }))));
}
const parts = new Map();   // id -> { got: [], n, at }
function assemble(env) {
  const slot = parts.get(env.id) || { got: [], n: env.n, at: Date.now() };
  slot.got[env.i] = env.p;
  parts.set(env.id, slot);
  for (const [k, v] of parts) if (Date.now() - v.at > 120000) parts.delete(k);
  if (slot.got.filter(x => x !== undefined).length < slot.n) return null;
  parts.delete(env.id);
  return slot.got.join('');
}
function remember(conv, msg) {
  const s = load(), list = s.chats[conv] = s.chats[conv] || [];
  if (list.some(m => m.id === msg.id)) return false;
  list.push(msg);
  if (list.length > MAX_HISTORY) list.splice(0, list.length - MAX_HISTORY);
  save();
  return true;
}
const msgId = () => crypto.randomBytes(8).toString('hex');

/** Adds a friend from their code and says hello (they see a friend request with your name). */
async function addFriend(code) {
  const f = decodeCode(code), s = load();
  if (f.pub === s.key.pub) throw new Error("That's your own code.");
  s.friends[f.pub] = { ...f, added: Date.now() };
  delete s.requests[f.pub];
  save();
  await envelopeTo(f.pub, { t: 'hello', name: me.name, uuid: me.uuid });
  return publicState();
}
function acceptRequest(pub) {
  const s = load(), r = s.requests[pub];
  if (!r) throw new Error('That request is gone.');
  s.friends[pub] = { name: r.name, uuid: r.uuid, pub, added: Date.now() };
  delete s.requests[pub];
  save();
  envelopeTo(pub, { t: 'hello', name: me.name, uuid: me.uuid }).catch(() => {});
  return publicState();
}
function removeFriend(pub) { const s = load(); delete s.friends[pub]; delete s.requests[pub]; save(); return publicState(); }

/** conv: 'dm:<pub>' or 'g:<id>'. */
async function send(conv, text) {
  text = String(text || '').slice(0, 2000);
  if (!text.trim()) return null;
  const s = load(), msg = { id: msgId(), from: s.key.pub, name: me.name, text, at: Date.now() };
  if (conv.startsWith('dm:')) await envelopeTo(conv.slice(3), { t: 'msg', ...msg });
  else {
    const g = s.groups[conv.slice(2)];
    if (!g) throw new Error('No such group.');
    await post(groupTopic(g), JSON.stringify({ f: s.key.pub, c: seal(Buffer.from(g.key, 'base64'), { t: 'msg', ...msg }) }));
  }
  remember(conv, msg);
  return msg;
}

/** Creates a group with these friends and sends each of them a sealed invite. */
async function createGroup(name, memberPubs) {
  const s = load(), g = { id: msgId(), name: String(name || 'Group').slice(0, 40), key: crypto.randomBytes(32).toString('base64'), members: [s.key.pub, ...memberPubs], owner: s.key.pub };
  s.groups[g.id] = g;
  save();
  listen(groupTopic(g), (text, time) => onGroup(g.id, text, time));
  await Promise.all(memberPubs.map(p => envelopeTo(p, { t: 'ginvite', group: g, from: me.name })));
  return publicState();
}
async function inviteToGroup(id, pub) {
  const s = load(), g = s.groups[id];
  if (!g) throw new Error('No such group.');
  if (!g.members.includes(pub)) g.members.push(pub);
  save();
  await envelopeTo(pub, { t: 'ginvite', group: g, from: me.name });
  return publicState();
}
function leaveGroup(id) { const s = load(); delete s.groups[id]; save(); return publicState(); }

/** Voice/screen signalling: a sealed offer/answer/hangup to one friend, tagged with the call's room. */
function signal(toPub, data) { return envelopeTo(toPub, { t: 'rtc', ...data }); }

// ------------------------------------------------------------------ receiving
// ------------------------------------------------------------------ support: questions and ideas to the Orbit owner
// Sealed for the owner's chat key only (nobody else can read them). The owner replies the same way.
const OWNER_PUB = 'MCowBQYDK2VuAyEAEagAeWWn5Uq/gwEvKboHw1vyAzwtN4oVyLyJp5MgKVU=';
function supportState() {
  const s = load();
  return { owner: s.key.pub === OWNER_PUB, inbox: Object.values(s.support || {}).sort((a, b) => b.at - a.at), mine: Object.values(s.mine || {}).sort((a, b) => b.at - a.at) };
}
async function supportSend(kind, text) {
  const s = load();
  text = String(text || '').trim().slice(0, 1500);
  if (!text) throw new Error('Write something first.');
  const t = { id: msgId(), kind: ['question', 'idea', 'bug'].includes(kind) ? kind : 'question', text, at: Date.now(), replies: [] };
  await envelopeTo(OWNER_PUB, { t: 'support', id: t.id, kind: t.kind, text, name: me.name, uuid: me.uuid, at: t.at });
  s.mine = s.mine || {}; s.mine[t.id] = t; save();
  return supportState();
}
async function supportReply(id, text) {
  const s = load(), t = (s.support || {})[id];
  if (!t) throw new Error('That message is gone.');
  text = String(text || '').trim().slice(0, 1500);
  if (!text) throw new Error('Write a reply first.');
  await envelopeTo(t.from, { t: 'supportReply', ticket: id, text, at: Date.now() });
  t.replies.push({ text, at: Date.now(), me: true }); save();
  return supportState();
}

function onInbox(text, time) {
  const env = JSON.parse(text), s = load();
  if (env.p !== undefined && env.id) { const whole = assemble(env); if (!whole) return; env.c = whole; }
  if (!env.f || !env.c) return;
  const obj = open(pairKey(env.f), env.c);   // throws if it wasn't meant for us
  const friend = s.friends[env.f];
  if (obj.t === 'hello') {
    if (friend) { friend.name = obj.name || friend.name; save(); emit('chat:state', publicState()); return; }
    s.requests[env.f] = { name: String(obj.name || 'Someone').slice(0, 32), uuid: obj.uuid || '', pub: env.f, at: time * 1000 };
    save();
    emit('chat:state', publicState());
    emit('chat:notify', { kind: 'request', name: obj.name });
    return;
  }
  if (obj.t === 'support' && s.key.pub === OWNER_PUB) {   // a player asking the owner something (anyone may)
    s.support = s.support || {};
    const id = String(obj.id || msgId());
    s.support[id] = { id, from: env.f, name: String(obj.name || 'Player').slice(0, 32), uuid: String(obj.uuid || ''), kind: String(obj.kind || 'question'), text: String(obj.text || '').slice(0, 1500), at: obj.at || time * 1000, replies: (s.support[id] || {}).replies || [] };
    save(); emit('chat:support', supportState()); emit('chat:notify', { kind: 'support', name: s.support[id].name });
    return;
  }
  if (obj.t === 'supportReply' && env.f === OWNER_PUB) {   // the owner answered you
    const t = (s.mine || {})[obj.ticket];
    if (t) { t.replies.push({ text: String(obj.text || ''), at: obj.at || time * 1000 }); save(); emit('chat:support', supportState()); emit('chat:notify', { kind: 'supportReply' }); }
    return;
  }
  if (!friend) return;   // strangers can only say hello
  if (obj.t === 'msg') {
    const msg = { id: obj.id, from: env.f, name: friend.name, text: String(obj.text || ''), at: obj.at || time * 1000 };
    if (remember('dm:' + env.f, msg)) emit('chat:message', { conv: 'dm:' + env.f, msg });
  } else if (obj.t === 'ginvite' && obj.group && obj.group.id && obj.group.key) {
    const g = obj.group;
    if (!s.groups[g.id]) { s.groups[g.id] = g; save(); listen(groupTopic(g), (t2, tm) => onGroup(g.id, t2, tm)); }
    else { s.groups[g.id].members = g.members; save(); }
    emit('chat:state', publicState());
    emit('chat:notify', { kind: 'group', name: obj.from, group: g.name });
  } else if (obj.t === 'rtc') {
    if (Date.now() / 1000 - time > 60) return;   // an old call: ignore
    emit('chat:rtc', { from: env.f, name: friend.name, ...obj });
  }
}
function onGroup(id, text, time) {
  const env = JSON.parse(text), s = load(), g = s.groups[id];
  if (!g || !env.c) return;
  const obj = open(Buffer.from(g.key, 'base64'), env.c);
  if (obj.t !== 'msg') return;
  if (env.f === s.key.pub) return;   // our own, already shown
  const name = (s.friends[env.f] && s.friends[env.f].name) || obj.name || 'Someone';
  const msg = { id: obj.id, from: env.f, name, text: String(obj.text || ''), at: obj.at || time * 1000 };
  if (remember('g:' + id, msg)) emit('chat:message', { conv: 'g:' + id, msg });
}

// ------------------------------------------------------------------ public
function publicState() {
  const s = load();
  return {
    me: { name: me.name, uuid: me.uuid, pub: s.key.pub, code: myCode() },
    friends: Object.values(s.friends).map(f => ({ name: f.name, uuid: f.uuid, pub: f.pub })),
    requests: Object.values(s.requests),
    groups: Object.values(s.groups).map(g => ({ id: g.id, name: g.name, members: g.members.map(p => (p === s.key.pub ? { pub: p, name: me.name } : { pub: p, name: (s.friends[p] || {}).name || 'Member' })) })),
  };
}
function history(conv) { return (load().chats[conv] || []).slice(-200); }

/** Starts listening: your inbox and every group. emitter(channel, data) reaches the window. */
function start(identity, emitter) {
  me = { name: identity.name || 'Player', uuid: identity.uuid || '' };
  emit = emitter;
  const s = load();
  listen(inboxOf(s.key.pub), onInbox);
  for (const g of Object.values(s.groups)) listen(groupTopic(g), (t, tm) => onGroup(g.id, t, tm));
}

module.exports = { supportState, supportSend, supportReply, start, publicState, history, addFriend, acceptRequest, removeFriend, send, createGroup, inviteToGroup, leaveGroup, signal, decodeCode, _seal: seal, _open: open, _pairKey: pairKey };
