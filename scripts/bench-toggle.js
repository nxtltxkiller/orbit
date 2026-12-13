'use strict';
// What: summarise in-run A/B logs (bench-suite with ORBIT_BENCH_JVM=-Dorbit.bench.toggle=...): per run, the median of
//   the "toggle on" windows vs the "toggle off" windows, then the median of those paired deltas over runs.
//   node scripts/bench-toggle.js <scenario> <since-ms>   (reads bench/logs/<scenario>-*-<ms>.log newer than since-ms)
const fs = require('fs'), path = require('path');
const [sc, since] = [process.argv[2], +process.argv[3] || 0];
const dir = path.join(__dirname, '..', 'bench', 'logs');
const med = a => { const v = [...a].sort((x, y) => x - y), m = v.length >> 1; return v.length ? (v.length % 2 ? v[m] : (v[m - 1] + v[m]) / 2) : NaN; };
const rows = [];
for (const f of fs.readdirSync(dir)) {
  const m = new RegExp(`^${sc}-[AB]-(\\d+)\\.log$`).exec(f);
  if (!m || +m[1] < since) continue;
  const w = { on: { avg: [], low1: [], low01: [], p99: [] }, off: { avg: [], low1: [], low01: [], p99: [] } };
  const lines = fs.readFileSync(path.join(dir, f), 'utf8').split(/\r?\n/).filter(l => /\[Orbit\] perf \d+s avg/.test(l)).slice(1);   // first window: loading
  for (const l of lines) {
    const t = / \| toggle (on|off)/.exec(l); if (!t) continue;
    const g = k => +new RegExp(` ${k} ([\\d.]+)`).exec(l)[1];
    for (const k of ['avg', 'low1', 'low01', 'p99']) w[t[1]][k].push(g(k));
  }
  if (!w.on.avg.length || !w.off.avg.length) continue;
  rows.push(Object.fromEntries(['avg', 'low1', 'low01', 'p99'].map(k => [k, [med(w.on[k]), med(w.off[k])]])));
}
console.log(`${rows.length} runs`);
for (const k of ['avg', 'low1', 'low01', 'p99']) {
  const d = rows.map(r => (r[k][0] / r[k][1] - 1) * 100);
  console.log(`${k.padEnd(6)} on ${med(rows.map(r => r[k][0])).toFixed(2).padStart(8)}  off ${med(rows.map(r => r[k][1])).toFixed(2).padStart(8)}  paired delta median ${med(d).toFixed(1)}%  (per run: ${d.map(x => x.toFixed(1)).join(', ')})`);
}
