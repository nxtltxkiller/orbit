'use strict';
// Orbit Ranked, launcher side. The game (agent/Ranked.java) rates your 1v1 rounds and keeps ~/.orbit/ranked.json;
// every Orbit player also posts "<uuid> sr <SR> <name>" on the relay. This reads both for the Ranked page:
// your SR, tier and matches, and the tier list of Orbit players heard in the last 12 hours (the relay's memory).
const fs = require('fs');
const os = require('os');
const path = require('path');
const relay = require('./relay');

const FILE = path.join(os.homedir(), '.orbit', 'ranked.json');
const TOPIC = relay.TOPIC;
const TIERS = ['LT5', 'HT5', 'LT4', 'HT4', 'LT3', 'HT3', 'LT2', 'HT2', 'LT1', 'HT1'];
const tierIndex = sr => (sr < 1000 ? -1 : Math.min(9, Math.floor((sr - 1000) / 100)));   // same ladder as Ranked.java
const tierOf = sr => (tierIndex(sr) < 0 ? 'Unranked' : TIERS[tierIndex(sr)]);
const KIT_NAMES = { sword: 'Sword', axe: 'Axe', uhc: 'UHC', pot: 'Pot', nethpot: 'NethPot', smp: 'SMP', crystal: 'Crystal', mace: 'Mace' };

function mine() {
  const fresh = { sr: 800, wins: 0, losses: 0, matches: [] };   // season 2: everyone starts Unranked (Ranked.java resets the file too)
  try { const j = JSON.parse(fs.readFileSync(FILE, 'utf8')); return j.season === 2 ? j : fresh; } catch { return fresh; }
}

/** Newest SR per player from relay lines (ntfy JSON, one message per line). */
function parseBoard(text, store, save) {
  const by = new Map();
  for (const m of relay.messages(text, store, save)) {   // signature-checked payloads (relay.js)
    const x = /^([0-9a-f]{32}) sr2 (\d{1,5}) ([A-Za-z0-9_]{1,16})(?: ([a-z]+:\d{1,5}(?:,[a-z]+:\d{1,5})*))?$/.exec(m.message || '');
    if (!x) continue;
    const key = x[1];
    const prev = by.get(key);
    // their best kit, if they sent kit ratings
    let best = null;
    for (const part of (x[4] || '').split(',').filter(Boolean)) { const [k, v] = part.split(':'); if (!best || +v > best.sr) best = { kit: KIT_NAMES[k] || k, sr: +v, tier: tierOf(+v) }; }
    if (!prev || prev.at <= m.time) by.set(key, { uuid: x[1], name: x[3], sr: +x[2], tier: tierOf(+x[2]), best, at: m.time });
  }
  // then one row per name (the same player on a cracked and a Microsoft account): the newest wins
  const byName = new Map();
  for (const p of by.values()) { const k = p.name.toLowerCase(), q = byName.get(k); if (!q || q.at <= p.at) byName.set(k, p); }
  return [...byName.values()].sort((a, b) => b.sr - a.sr);
}

async function state(me) {
  const s = mine();
  let board = [], offline = false;
  try {
    const r = await fetch(`https://ntfy.sh/${TOPIC}/json?since=12h&poll=1`, { headers: { 'User-Agent': 'Orbit' }, signal: AbortSignal.timeout(8000) });
    board = parseBoard(await r.text());
  } catch { offline = true; }
  if (me && me.name && !board.some(p => p.name.toLowerCase() === me.name.toLowerCase())) {
    board.push({ uuid: (me.uuid || '').replace(/-/g, ''), name: me.name, sr: s.sr, tier: tierOf(s.sr), at: 0 });
    board.sort((a, b) => b.sr - a.sr);
  }
  const kits = (s.kits || []).filter(k => k.w + k.l > 0).map(k => ({ kit: KIT_NAMES[k.k] || k.k, sr: k.sr, tier: tierOf(k.sr), w: k.w, l: k.l })).sort((a, b) => b.sr - a.sr);
  let playMin = 0; try { playMin = +JSON.parse(fs.readFileSync(path.join(path.dirname(FILE), 'playtime.json'), 'utf8')).minutes || 0; } catch {}
  return { playMin, sr: s.sr, tier: tierOf(s.sr), wins: s.wins || 0, losses: s.losses || 0, matches: (s.matches || []).slice(-60).reverse(), board, offline, tiers: TIERS, kits };
}

module.exports = { state, parseBoard, tierOf };

if (require.main === module) {   // self-check: node src/ranked.js
  const assert = require('assert');
  assert.equal(tierOf(1000), 'LT5'); assert.equal(tierOf(1150), 'HT5'); assert.equal(tierOf(1950), 'HT1'); assert.equal(tierOf(800), 'Unranked');
  const b = parseBoard([
    JSON.stringify({ event: 'message', time: 1, message: 'a'.repeat(32) + ' sr2 1100 Old' }),
    JSON.stringify({ event: 'message', time: 2, message: 'a'.repeat(32) + ' sr2 1260 Alice' }),
    JSON.stringify({ event: 'message', time: 3, message: 'b'.repeat(32) + ' sr2 1500 Bob' }),
    JSON.stringify({ event: 'message', time: 4, message: 'b'.repeat(32) + ' cos 1,1,0,0,0' }),
    JSON.stringify({ event: 'message', time: 5, message: 'c'.repeat(32) + ' sr2 1300 bob' }),          // Bob's other account: newest wins
    JSON.stringify({ event: 'message', time: 6, message: 'd'.repeat(32) + ' sr 1900 OldSeason' }),'junk'].join('\n'), new Map(), false);
  assert.deepEqual(b.map(p => [p.name, p.sr, p.tier]), [['bob', 1300, 'HT4'], ['Alice', 1260, 'LT4']]);   // one Bob, no old-season row
  console.log('ok');
}
