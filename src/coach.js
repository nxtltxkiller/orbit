'use strict';
// Orbit Coach: reads the fights the game records (instance/fights/*.jsonl, one line per tick, from agent/Fight.java)
// and works out what you most need to work on: aim, hit timing, crits, sprint hits, jump resets, strafing, spacing
// and trading. Each skill gets a score against a target a good 1.21 player hits, a tip, and tutorial videos.
// Only uses your own recorded fights; nothing leaves the PC.
const fs = require('fs');
const path = require('path');
const P = require('./paths');

const DIR = path.join(P.INSTANCE, 'fights');
const yt = q => 'https://www.youtube.com/results?search_query=' + encodeURIComponent(q);

// higher = better unless `low` (then lower is better). target = where a solid player sits.
const SKILLS = [
  { id: 'aim', name: 'Aim tracking', unit: '%', target: 55, low: false,
    what: 'Time your crosshair is on them when they are in reach.',
    tip: 'Keep your crosshair on their chest, not their head: it is the biggest part of the hitbox. Lower your sensitivity a little and track with your arm, and practise on a strafing target (Orbit\'s AI bot in your practice world is perfect for this).',
    videos: [['Minecraft PvP aim tracking tutorial', 'minecraft pvp aim tracking tutorial'], ['Best sensitivity for Minecraft PvP', 'best sensitivity minecraft pvp 1.21']] },
  { id: 'timing', name: 'Hit timing', unit: '%', target: 80, low: false,
    what: 'Hits thrown with the cooldown at least 90% charged.',
    tip: 'In 1.21 a half-charged hit does almost nothing. Click once per cooldown: sword about every 0.6 s, axe every 1 s. Watch Orbit\'s swing ring and only click when it is full.',
    videos: [['1.21 PvP cooldown and hit timing', 'minecraft 1.21 pvp cooldown timing tutorial'], ['Stop spam clicking in 1.9+ PvP', 'minecraft 1.9 pvp stop spam clicking']] },
  { id: 'accuracy', name: 'Click accuracy', unit: '%', target: 45, low: false,
    what: 'Clicks in range that actually landed a hit.',
    tip: 'Every whiffed click resets nothing but your rhythm. Wait for them to step into reach, then click: fewer, cleaner clicks win trades.',
    videos: [['Minecraft PvP spacing and reach', 'minecraft pvp spacing reach tutorial 1.21']] },
  { id: 'crits', name: 'Crits', unit: '%', target: 35, low: false,
    what: 'Hits that were critical (falling, not sprinting, fully charged).',
    tip: 'Jump, and hit on the way down with a full cooldown: +50% damage. Crit when they are slowed or after you have taken their knockback; don\'t crit-jump into a fresh sprint hit.',
    videos: [['How to crit in Minecraft 1.21 PvP', 'how to crit minecraft 1.21 pvp tutorial'], ['Crit chaining / crit tapping', 'minecraft crit tapping tutorial']] },
  { id: 'sprint', name: 'Sprint hits (W-tap)', unit: '%', target: 30, low: false,
    what: 'Hits landed while sprinting, which deal the extra knockback.',
    tip: 'A sprint hit knocks them back further and wins the next exchange. Release W (or tap S) right after each hit and press it again, so every hit is a fresh sprint hit.',
    videos: [['W-tapping tutorial 1.21', 'minecraft w tap tutorial 1.21'], ['S-tapping explained', 'minecraft s tap pvp tutorial']] },
  { id: 'jr', name: 'Jump resets', unit: '%', target: 50, low: false,
    what: 'Times you jumped within one tick of getting hit on the ground.',
    tip: 'Jump the instant you get hit: it cancels much of the knockback, so you stay in range to hit back. Watch for the red hurt flash and press space with it; Orbit\'s Jump Resets HUD shows early/late.',
    videos: [['Jump reset tutorial', 'minecraft jump reset tutorial'], ['How to reduce knockback', 'minecraft reduce knockback pvp tutorial']] },
  { id: 'strafe', name: 'Strafing', unit: '%', target: 40, low: false,
    what: 'Close-range time spent moving sideways (A or D).',
    tip: 'Standing still or walking straight in makes you easy to track. Strafe left and right in close range, and switch direction when they commit to a side.',
    videos: [['Minecraft PvP strafing tutorial', 'minecraft pvp strafing tutorial'], ['Movement tips for 1.21 PvP', 'minecraft 1.21 pvp movement tips']] },
  { id: 'spacing', name: 'Spacing', unit: ' blocks', target: 2.7, low: false, decimals: 2,
    what: 'Your average distance when you land a hit (3 is max reach).',
    tip: 'Hitting from far out (2.7 to 3 blocks) means you hit them before they reach you. If this is low, you are walking into their hits: back off a step, then step in with a sprint hit.',
    videos: [['Spacing and range control in PvP', 'minecraft pvp spacing range control']] },
  { id: 'trade', name: 'Trading', unit: 'x', target: 1.2, low: false, decimals: 2,
    what: 'Hits you landed for every hit you took.',
    tip: 'Under 1 means they out-hit you. Most of it comes from the skills above: full-charged sprint hits first, jump resets on the hits you take, then crits when they are stunned.',
    videos: [['How to win trades in Minecraft PvP', 'minecraft pvp how to win trades combos']] },
];

/** Reads one fight file into { header, ticks, result }. */
function readFight(file) {
  const lines = fs.readFileSync(file, 'utf8').split('\n').filter(Boolean);
  const out = { header: {}, ticks: [], result: '', file: path.basename(file) };
  for (const l of lines) {
    let o;
    try { o = JSON.parse(l); } catch { continue; }
    if (o.v) out.header = o; else if (o.result) out.result = o.result; else if (o.t !== undefined) out.ticks.push(o);
  }
  return out;
}

/** Skill numbers from a list of fights. */
function measure(fights) {
  let inReach = 0, onTarget = 0, hits = 0, charged = 0, crits = 0, sprintHits = 0, clicks = 0, taken = 0;
  let groundHurts = 0, resets = 0, close = 0, strafing = 0, reachSum = 0;
  for (const f of fights) {
    const T = f.ticks;
    for (let i = 0; i < T.length; i++) {
      const t = T[i];
      if (t.d <= 3.2) { inReach++; if (t.on) onTarget++; clicks += t.lc || 0; }
      if (t.d <= 4) { close++; if ((t.k & 2) || (t.k & 8)) strafing++; }
      if (t.atk !== undefined) {
        hits++; reachSum += t.d;
        if (t.atk >= 0.9) charged++;
        if (t.atk >= 0.9 && !t.g && t.vy < 0 && !t.sp) crits++;
        if (t.sp) sprintHits++;
      }
      if (t.hurt) {
        taken++;
        if (i > 0 && T[i - 1].g) {   // hit while on the ground: did the jump come within one tick?
          groundHurts++;
          const jumpAt = j => j >= 0 && j < T.length && (T[j].k & 16) && !(j > 0 && (T[j - 1].k & 16));
          if (jumpAt(i - 1) || jumpAt(i) || jumpAt(i + 1)) resets++;
        }
      }
    }
  }
  const pct = (a, b) => (b ? Math.round(a * 1000 / b) / 10 : null);
  return {
    aim: pct(onTarget, inReach), timing: pct(charged, hits), accuracy: pct(hits, clicks), crits: pct(crits, charged),
    sprint: pct(sprintHits, hits), jr: pct(resets, groundHurts), strafe: pct(strafing, close),
    spacing: hits ? Math.round(reachSum / hits * 100) / 100 : null, trade: taken ? Math.round(hits / taken * 100) / 100 : (hits ? hits : null),
    samples: { fights: fights.length, hits, taken, groundHurts, seconds: Math.round(fights.reduce((s, f) => s + f.ticks.length, 0) / 20) },
  };
}

/** The coach's report: skills scored and ranked, the 3 weakest first. */
function report(fights) {
  const m = measure(fights);
  const skills = SKILLS.map(s => {
    const v = m[s.id];
    const score = v === null ? null : Math.max(0, Math.min(1.25, s.low ? s.target / Math.max(v, 1e-6) : v / s.target));
    return { id: s.id, name: s.name, value: v, unit: s.unit, target: s.target, decimals: s.decimals || 0, score, what: s.what, tip: s.tip,
      videos: s.videos.map(([title, q]) => ({ title, url: yt(q) })) };
  });
  const rated = skills.filter(s => s.score !== null).sort((a, b) => a.score - b.score);
  const wins = fights.filter(f => f.result === 'won').length, losses = fights.filter(f => f.result === 'lost').length;
  return {
    skills, focus: rated.filter(s => s.score < 1).slice(0, 3).map(s => s.id), strengths: rated.filter(s => s.score >= 1).reverse().slice(0, 3).map(s => s.id),
    wins, losses, samples: m.samples,
    recent: fights.slice(0, 8).map(f => ({ opp: f.header.opp || '?', where: f.header.where || '', result: f.result || 'ended', at: f.header.start || 0, seconds: Math.round(f.ticks.length / 20) })),
  };
}

/** The last `limit` real fights (at least 5 s), newest first. */
function load(limit = 40) {
  let files = [];
  try { files = fs.readdirSync(DIR).filter(f => f.endsWith('.jsonl')).sort().reverse(); } catch { return []; }
  const out = [];
  for (const f of files) {
    if (out.length >= limit) break;
    try { const x = readFight(path.join(DIR, f)); if (x.ticks.length >= 100) out.push(x); } catch {}
  }
  return out;
}

module.exports = { report: () => report(load()), measure, SKILLS, DIR };

if (require.main === module) {   // self-check: node src/coach.js
  const assert = require('assert');
  // A made-up fight: 200 ticks in reach, crosshair on half the time, 10 full sprint hits, 4 crits, 6 hits taken on the ground with 3 jump resets.
  const ticks = [];
  for (let t = 0; t < 200; t++) {
    const x = { t, d: 2.8, on: t % 2, lc: t % 10 === 0 ? 2 : 0, k: t % 4 === 0 ? 2 : 1, g: 1, vy: 0, sp: 0 };
    if (t % 20 === 0) Object.assign(x, { atk: 1, sp: 1 });
    if (t % 50 === 5) Object.assign(x, { atk: 1, sp: 0, g: 0, vy: -0.3 });
    if (t % 33 === 10) { x.hurt = 1; if ((t / 33 | 0) % 2 === 0) { x.k |= 16; } }
    ticks.push(x);
  }
  const m = measure([{ ticks, result: 'won', header: {} }]);
  assert.equal(m.aim, 50); assert.equal(m.timing, 100); assert.equal(m.crits, 28.6); assert.equal(m.jr, 50); assert.equal(m.trade, 2.33);
  const r = report([{ ticks, result: 'won', header: {} }]);
  assert.ok(r.focus.length >= 1 && !r.focus.includes('timing'), 'full charged hits are not a weakness');
  console.log('ok', JSON.stringify(m));
}
