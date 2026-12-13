'use strict';
// The winter calendar and Points shop, on the launcher side. Same file and rules as the agent's Winter.java:
// ~/.orbit/winter.properties, points = 100 + minutes played (earned) + 50 per event day - spent.
// The agent counts minutes and days; the launcher only reads, and buys (bought + spent), and the agent re-reads
// the file when it changes on disk.
const fs = require('fs');
const os = require('os');
const path = require('path');

const FILE = path.join(os.homedir(), '.orbit', 'winter.properties');
const DAY_MIN = 15, DAY_BONUS = 50, START = 100, SEASON_DAYS = 27;
// [cape id, days needed (0 = Christmas Day special), price (0 = not for sale)]: same order as Winter.CAL
const CAL = [
  ['pack-xmas-snowflake', 3, 300], ['pack-xmas-candycane', 6, 400], ['pack-xmas-ornament', 9, 500],
  ['pack-xmas-wreath', 12, 600], ['pack-xmas-gingerbread', 15, 700], ['pack-xmas-village', 18, 800],
  ['pack-xmas-sleigh', 21, 900], ['pack-xmas-tree', 24, 1000], ['pack-xmas-northstar', 0, 0],
  ['pack-xmas-newyear', 27, 0], ['jobapp', 27, 0]];
const IDS = new Set(CAL.map(r => r[0]));

function read() {
  const p = {};
  try { for (const l of fs.readFileSync(FILE, 'utf8').split(/\r?\n/)) { const i = l.indexOf('='); if (i > 0 && !l.startsWith('#')) p[l.slice(0, i).trim()] = l.slice(i + 1).trim(); } } catch {}
  return p;
}
function write(p) {
  fs.mkdirSync(path.dirname(FILE), { recursive: true });
  const tmp = FILE + '.tmp';
  fs.writeFileSync(tmp, Object.keys(p).sort().map(k => `${k}=${p[k]}`).join('\n') + '\n');
  fs.renameSync(tmp, FILE);
}
const list = (p, k) => (p[k] || '').split(',').map(s => s.trim()).filter(Boolean);
const num = (p, k) => +p[k] || 0;
const localDate = (d = new Date()) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const inSeason = (d = new Date()) => d.getMonth() === 11 || (d.getMonth() === 0 && d.getDate() === 1);

function compute(p) {
  const days = list(p, 'days'), bought = new Set(list(p, 'bought'));
  const points = START + num(p, 'earned') + DAY_BONUS * days.length - num(p, 'spent');
  const christmas = days.some(d => d.endsWith('-12-25'));
  const today = localDate();
  const todayMin = p.today === today ? num(p, 'todayMin') : 0;
  const rewards = CAL.map(([id, need, price]) => {
    const earned = id === 'pack-xmas-northstar' ? christmas : days.length >= need;
    return { id, need, price, earned, bought: bought.has(id), owned: earned || bought.has(id), special: id === 'pack-xmas-northstar' };
  });
  const next = rewards.filter(r => r.need > days.length).sort((a, b) => a.need - b.need)[0] || null;
  return { points, days: days.length, playedDays: days, seasonDays: SEASON_DAYS, dayMinutes: DAY_MIN, dayBonus: DAY_BONUS,
    today, todayMinutes: todayMin, todayCounted: days.includes(today), inSeason: inSeason(), rewards, next: next && next.id,
    tryhard: days.length >= SEASON_DAYS };
}

function state() { return compute(read()); }

function buy(id) {
  const p = read();
  const row = CAL.find(r => r[0] === id);
  if (!row) throw new Error('Not a winter cape.');
  if (!row[2]) throw new Error('This one can only be earned by playing.');
  const s = compute(p), r = s.rewards.find(x => x.id === id);
  if (r.owned) throw new Error('You already own it.');
  if (s.points < row[2]) throw new Error(`Not enough points: it costs ${row[2]}, you have ${s.points}.`);
  const b = list(p, 'bought'); b.push(id);
  p.bought = b.join(',');
  p.spent = String(num(p, 'spent') + row[2]);
  const after = compute(p);
  p.owned = after.rewards.filter(x => x.owned).map(x => x.id).join(',');   // what the Skins page unlocks
  write(p);
  return after;
}

module.exports = { state, buy, CAL, IDS, compute };

if (require.main === module) {   // self-check: node src/winter.js
  const assert = require('assert');
  const s = compute({ days: '2026-12-03,2026-12-04,2026-12-05,2026-12-06,2026-12-07,2026-12-25', earned: '600', spent: '400', bought: 'pack-xmas-ornament' });
  assert.strictEqual(s.points, 100 + 600 + 300 - 400);
  assert(!s.tryhard && !s.rewards.find(r => r.id === 'jobapp').owned);
  assert(s.rewards.find(r => r.id === 'pack-xmas-candycane').owned);
  assert(s.rewards.find(r => r.id === 'pack-xmas-ornament').owned);
  assert(s.rewards.find(r => r.id === 'pack-xmas-northstar').owned);
  assert(!s.rewards.find(r => r.id === 'pack-xmas-wreath').owned);
  assert.strictEqual(s.next, 'pack-xmas-ornament');   // next by days (day 9), even though it was bought
  console.log('winter ok');
}
