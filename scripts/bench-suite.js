'use strict';
// What: reproducible A/B of two agent jars across scenarios (static, spin, travel, particles, entities).
//   Each run launches the real game via test-launch.js with ORBIT_AGENT_JAR=<jar> and the agent's bench
//   mode (-Dorbit.bench.scenario=...), then parses the agent's "[Orbit] perf 15s ..." window lines.
//   Order alternates every round (A,B then B,A) so PC drift hits both jars alike.
//   node scripts/bench-suite.js <jarA> <jarB> [rounds=3] [secs=90] [scenarios=...] [world="ACTUAL REDSTONE PRAC NO BS"]
//   node scripts/bench-suite.js --selftest      (parser check, launches nothing)
// Why: "is this agent build faster?" needs medians over many windows and a noise floor, not one lucky run.
// Output: a table (median per metric, A vs B, % delta, "noise" when inside A's run-to-run spread) and
//   scripts/bench-suite.json with every raw window plus the summary.
const fs = require('fs');
const path = require('path');
const { spawnSync } = require('child_process');

const NUM = '(\\d+(?:\\.\\d+)?|\\?)';
const RE = new RegExp(
  `\\[Orbit\\] perf \\d+s avg ${NUM} low1 ${NUM} low01 ${NUM} p50 ${NUM} p99 ${NUM} p999 ${NUM} worst ${NUM} ms` +
  ` \\| gc ${NUM} ms/${NUM} alloc ${NUM} MB/s heap ${NUM}/${NUM} MB cpu ${NUM}%?`);
const KEYS = ['avg', 'low1', 'low01', 'p50', 'p99', 'p999', 'worst', 'gcMs', 'gcN', 'alloc', 'heap', 'heapMax', 'cpu'];
const BOUND = ['gpu', 'render', 'tick', 'chunk', 'sync', 'orbit', 'gc'];   // '| bound gpu 48% render 30% ...' in any order
const n = s => s === undefined || s === '?' ? null : +s;
function parse(text) {
  const out = [];
  for (const line of String(text).split(/\r?\n/)) {
    const m = RE.exec(line);
    if (!m) continue;
    const row = Object.fromEntries(KEYS.map((k, i) => [k, n(m[i + 1])]));
    const b = /\| bound (.*?) \(frames/.exec(line);
    for (const k of BOUND) { const x = b && new RegExp("\\b" + k + " (\\d+(?:\\.\\d+)?)%").exec(b[1]); row[k === "gc" ? "gcPct" : k] = x ? +x[1] : null; }
    const pr = /\| present avg ([\d.]+) p50 ([\d.]+) p95 ([\d.]+) p99 ([\d.]+) ms share (\d+)%/.exec(line);
    row.presAvg = pr ? +pr[1] : null; row.presP99 = pr ? +pr[4] : null; row.presShare = pr ? +pr[5] : null;
    const p95 = / p95 ([\d.]+) \(frames/.exec(line); row.p95 = p95 ? +p95[1] : null;
    out.push(row);
  }
  return out;
}

if (process.argv[2] === '--selftest') {
  const assert = require('assert');
  const a = parse('[Orbit] perf 15s avg 1712 low1 1180 low01 640 p50 0.55 p99 0.91 p999 1.62 worst 4.1 ms | gc 12 ms/3 alloc 310 MB/s heap 1180/4608 MB cpu 31% | bound gpu 48% render 30% tick 9% gc 0.7% (frames 102720)');
  const b = parse('noise\n[Orbit] perf 15s avg 900 low1 700 low01 400 p50 1.1 p99 2.5 p999 3.0 worst 9.9 ms | gc 0 ms/0 alloc ? MB/s heap 800/4608 MB cpu ?% (frames 100)');
  assert.equal(a.length, 1); assert.equal(b.length, 1);
  assert.deepStrictEqual([a[0].avg, a[0].low1, a[0].low01, a[0].p99, a[0].p999, a[0].gcMs, a[0].alloc, a[0].heap, a[0].cpu, a[0].gpu, a[0].gcPct], [1712, 1180, 640, 0.91, 1.62, 12, 310, 1180, 31, 48, 0.7]);
  assert.deepStrictEqual([b[0].avg, b[0].alloc, b[0].cpu, b[0].gpu, b[0].heap], [900, null, null, null, 800]);
  console.log('selftest ok');
  process.exit(0);
}

const [jarA, jarB] = [process.argv[2], process.argv[3]];
if (!jarA || !jarB) { console.error('usage: node scripts/bench-suite.js <jarA> <jarB> [rounds] [secs] [scenarios] [world]'); process.exit(1); }
const rounds = +process.argv[4] || 3;
const secs = +process.argv[5] || 90;
const scenarios = (process.argv[6] || 'static,spin,travel,particles,entities').split(',').filter(Boolean);
const world = process.argv[7] || 'ACTUAL REDSTONE PRAC NO BS';
const jars = { A: path.resolve(jarA), B: path.resolve(jarB) };
for (const j of Object.values(jars)) if (!fs.existsSync(j)) { console.error('missing jar: ' + j); process.exit(1); }

// Get-Process, not tasklist/CIM: those came back empty here once while his game WAS running (2026-12-08).
// Any javaw that isn't playing the bench copy counts as his game.
const mcRunning = () => {
  const out = spawnSync('powershell.exe', ['-NoProfile', '-Command', "Get-Process javaw -ErrorAction SilentlyContinue | ForEach-Object { $_.Id }"], { encoding: 'utf8' }).stdout || '';
  return /\d/.test(out);
};

// Every run plays a fresh COPY of the world ("OrbitBench") with cheats on, so the scenarios' commands
// (tp, summon, particle) never touch the real save and every run starts from the same state.
const P = require('../src/paths');
const zlib = require('zlib');
const SAVES = path.join(P.INSTANCE, 'saves');
const BENCH_WORLD = 'OrbitBench';
function freshCopy() {
  const src = path.join(SAVES, world), dst = path.join(SAVES, BENCH_WORLD);
  if (!fs.existsSync(path.join(src, 'level.dat'))) { console.error('world not found: ' + src); process.exit(1); }
  if (path.resolve(src) === path.resolve(dst)) { console.error('pick a source world other than ' + BENCH_WORLD); process.exit(1); }
  if (fs.existsSync(dst) && !fs.existsSync(path.join(dst, MARK))) { console.error(dst + ' exists and is not a bench copy: rename it first'); process.exit(1); }
  fs.rmSync(dst, { recursive: true, force: true });
  fs.cpSync(src, dst, { recursive: true, filter: f => !/session\.lock$/.test(f) });
  fs.writeFileSync(path.join(dst, MARK), 'bench-suite copy of ' + world);
  const lvl = path.join(dst, 'level.dat');
  const raw = zlib.gunzipSync(fs.readFileSync(lvl));
  const tag = Buffer.concat([Buffer.from([1, 0, 13]), Buffer.from('allowCommands')]);   // TAG_Byte "allowCommands"
  const at = raw.indexOf(tag);
  if (at >= 0) { raw[at + tag.length] = 1; fs.writeFileSync(lvl, zlib.gzipSync(raw)); }
  else console.warn('allowCommands not found in level.dat: travel/particles/entities commands will fail');
}
const MARK = 'orbit-bench-copy.txt';
// options.txt: test-launch restores it itself, but not if it gets killed on a timeout
const OPTS = path.join(P.INSTANCE, 'options.txt');
const optsBackup = fs.existsSync(OPTS) ? fs.readFileSync(OPTS) : null;
function cleanup() {
  try { const d = path.join(SAVES, BENCH_WORLD); if (fs.existsSync(path.join(d, MARK))) fs.rmSync(d, { recursive: true, force: true }); } catch {}
  try { if (optsBackup) fs.writeFileSync(OPTS, optsBackup); } catch {}
}
process.on('exit', cleanup);
process.on('SIGINT', () => process.exit(130));

// Side B as a settings variant of the same jar (both jars may be the same file):
//   ORBIT_BENCH_B_JVM="-Dx=y"   extra JVM flags for B only
//   ORBIT_BENCH_B_FILES='[{"file":"config/gnetum.json","path":["numberOfPasses"],"value":6},{"file":"options.txt","re":"^particles:\\d","rep":"particles:1"}]'
//   (paths under the instance folder; JSON keys by path, text by regex). Restored after every B run, and on exit.
const B_FILES = JSON.parse(process.env.ORBIT_BENCH_B_FILES || '[]');
const restoreB = [];
function applyB() {
  for (const f of B_FILES) {
    const p = path.join(P.INSTANCE, f.file), old = fs.readFileSync(p, 'utf8');
    restoreB.push([p, old]);
    if (f.re) fs.writeFileSync(p, old.replace(new RegExp(f.re, 'm'), f.rep));
    else { const o = JSON.parse(old); let t = o; for (const k of f.path.slice(0, -1)) t = t[k] = t[k] || {}; t[f.path[f.path.length - 1]] = f.value; fs.writeFileSync(p, JSON.stringify(o, null, 2)); }
  }
}
function undoB() { while (restoreB.length) { const [p, old] = restoreB.pop(); try { fs.writeFileSync(p, old); } catch {} } }
process.on('exit', undoB);

function run(side, scenario) {
  if (mcRunning()) { console.error('Minecraft is running; close it first'); process.exit(2); }
  freshCopy();
  if (side === 'B') applyB();
  try { return run0(side, scenario); } finally { undoB(); }
}
function run0(side, scenario) {
  const env = { ...process.env, ORBIT_AGENT_JAR: jars[side], ORBIT_TEST_UNCAPPED: '1', ORBIT_TEST_HOLD: String(secs), ...(side === 'B' && process.env.ORBIT_BENCH_B_JAVA ? { ORBIT_TEST_JAVA: process.env.ORBIT_BENCH_B_JAVA } : {}),   // secs IN the world (test-launch counts from 'joined the game')
    ORBIT_TEST_JVM: `-Dorbit.bench=true -Dorbit.bench.window=15 -Dorbit.bench.scenario=${scenario} ${process.env.ORBIT_BENCH_JVM || ""} ${side === 'B' ? process.env.ORBIT_BENCH_B_JVM || '' : ''}` + (scenario === 'cosmetics' ? ' -Dorbit.pets.force=wolf_pvp -Dorbit.capes.force=lightning' : '') };
  const r = spawnSync(process.execPath, [path.join(__dirname, 'test-launch.js'), 'opengl', String(secs + 120), BENCH_WORLD],   // + time to start and load
    { env, encoding: 'utf8', timeout: (secs + 200) * 1000, maxBuffer: 64 << 20 });
  // timeout: test-launch is dead but its javaw may live on. Kill only a javaw playing the bench copy (never his own game).
  if (r.error && r.error.code === 'ETIMEDOUT') spawnSync('powershell.exe', ['-NoProfile', '-Command',
    `Get-CimInstance Win32_Process -Filter "Name='javaw.exe'" | Where-Object { $_.CommandLine -like '*${BENCH_WORLD}*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }`]);
  try { const d = path.join(__dirname, '..', 'bench', 'logs'); fs.mkdirSync(d, { recursive: true }); fs.writeFileSync(path.join(d, `${scenario}-${side}-${Date.now()}.log`), String(r.stdout)); } catch {}   // raw lines, for the bottleneck split and hot paths
  // "[Orbit] Agent bench fps N" (one per second) is printed by every agent build, old ones too: a common yardstick.
  const sec = [...String(r.stdout).matchAll(/Agent bench fps (\d+)/g)].map(m => +m[1]).slice(15);   // first 15 s settle
  const secAvg = sec.length ? sec.reduce((a, b) => a + b, 0) / sec.length : null;
  const sorted = [...sec].sort((a, b) => a - b), secP5 = sorted.length ? sorted[Math.floor(sorted.length * 0.05)] : null;
  const w = parse(r.stdout).slice(1);   // first window: world still settling
  if (!w.length) return secAvg == null ? [] : [{ secAvg, secP5 }];
  return w.map(x => ({ ...x, secAvg, secP5 }));
}

const med = a => { const v = a.filter(x => x != null).sort((x, y) => x - y); if (!v.length) return null; const m = v.length >> 1; return v.length % 2 ? v[m] : (v[m - 1] + v[m]) / 2; };
const METRICS = [['secAvg', 'fps/sec avg'], ['secP5', 'fps/sec p5'], ['avg', 'avg'], ['low1', 'low1'], ['low01', 'low01'], ['p95', 'p95'], ['p99', 'p99'], ['p999', 'p999'], ['gcMs', 'gc ms'], ['alloc', 'alloc MB/s'], ['heap', 'heap MB'], ['cpu', 'cpu %'], ['gpu', 'gpu-bound %'], ['presAvg', 'present ms'], ['presP99', 'present p99'], ['presShare', 'present %']];

const raw = {};   // raw[scenario][side] = [{round, windows:[...]}]
for (const s of scenarios) raw[s] = { A: [], B: [] };
for (let r = 0; r < rounds; r++) for (const s of scenarios) for (const side of (r % 2 ? ['B', 'A'] : ['A', 'B'])) {
  const w = run(side, s);
  raw[s][side].push({ round: r + 1, windows: w });
  console.log(`round ${r + 1} ${s.padEnd(10)} ${side} windows=${w.length} fps~${w.length ? Math.round(w[0].secAvg) : '-'}`);
}

const fmt = v => v == null ? '-' : (Math.abs(v) >= 100 ? v.toFixed(0) : v.toFixed(2));
const summary = {};
console.log('\nscenario   metric       A          B        delta');
for (const s of scenarios) {
  summary[s] = {};
  for (const [k, label] of METRICS) {
    const per = side => raw[s][side].map(run_ => med(run_.windows.map(w => w[k]))).filter(x => x != null);
    const pa = per('A'), pb = per('B');
    const a = med(pa), b = med(pb);
    const delta = a && b != null ? (b / a - 1) * 100 : null;
    const spread = a && pa.length ? (Math.max(...pa) - Math.min(...pa)) / a * 100 : null;
    const noise = delta != null && spread != null && Math.abs(delta) < spread;
    summary[s][k] = { A: a, B: b, deltaPct: delta, spreadPct: spread, noise };
    console.log(`${s.padEnd(10)} ${label.padEnd(10)} ${fmt(a).padStart(8)} ${fmt(b).padStart(10)}   ${delta == null ? '-' : (delta >= 0 ? '+' : '') + delta.toFixed(1) + '%'}${noise ? '  noise' : ''}`);
  }
}
fs.writeFileSync(path.join(__dirname, 'bench-suite.json'), JSON.stringify({ jars, rounds, secs, world, scenarios, raw, summary }, null, 1));
