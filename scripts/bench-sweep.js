'use strict';
// What: A/B every performance knob we can turn (GC, JVM, Sodium, ImmediatelyFast, MoreCulling, Gnetum)
//   with the real game: each variant is launched into the same world with -Dorbit.bench=true and scored
//   by its "bench fps" lines (avg, 10th percentile). Variants run in rounds (A B C … A B C …) so drift
//   in the PC's state hits every variant alike. Configs are restored after each run.
//   node scripts/bench-sweep.js [rounds=2] [world="ACTUAL REDSTONE PRAC NO BS"] [only=name,name]
// Why: "make the mods the best they can be" means measuring each setting, not guessing.
// Output: a table, and scripts/bench-sweep.json with every sample.
const fs = require('fs');
const path = require('path');
const { spawnSync } = require('child_process');
const P = require('../src/paths');

const rounds = +process.argv[2] || 2;
const world = process.argv[3] || 'ACTUAL REDSTONE PRAC NO BS';
const only = (process.argv[4] || '').split(',').filter(Boolean);
const CFG = path.join(P.INSTANCE, 'config');

const json = (file, patch) => ({ file, edit: s => JSON.stringify(Object.assign(JSON.parse(s), patch), null, 2) });
const deep = (file, sec, patch) => ({ file, edit: s => { const o = JSON.parse(s); o[sec] = Object.assign(o[sec] || {}, patch); return JSON.stringify(o, null, 2); } });
const toml = (file, key, val) => ({ file, edit: s => s.replace(new RegExp(`^${key}\\s*=.*$`, 'm'), `${key} = ${val}`) });

const VARIANTS = [
  { name: 'baseline' },
  { name: 'gc-g1x', env: { ORBIT_TEST_GC: 'g1x' } },
  { name: 'gc-shenandoah', env: { ORBIT_TEST_GC: 'shenandoah' } },
  { name: 'heap-fixed', env: { ORBIT_TEST_FIXED_HEAP: '1' } },
  { name: 'jvm-nostringdedup', jvm: '-XX:-UseStringDeduplication' },
  { name: 'sodium-renderahead3', files: [deep('sodium-options.json', 'advanced', { cpu_render_ahead_limit: 3 })] },
  { name: 'sodium-builders4', files: [deep('sodium-options.json', 'performance', { chunk_builder_threads: 4 })] },
  { name: 'sodium-quadsplit-off', files: [deep('sodium-options.json', 'performance', { quad_splitting_mode: 'OFF' })] },
  { name: 'sodium-nosort', files: [deep('sodium-options.json', 'debug', { terrain_sorting_enabled: false })] },
  { name: 'ifast-experimental', files: [json('immediatelyfast.json', { experimental_disable_resource_pack_conflict_handling: true, experimental_sign_text_buffering: true })] },
  { name: 'moreculling-leaves4', files: [toml('moreculling.toml', 'leavesCullingAmount', 4)] },
  { name: 'renderer-vulkan', renderer: 'vulkan' },
  { name: 'entity-dist-0.5', files: [{ file: '../options.txt', edit: s => s.replace(/^entityDistanceScaling:[\d.]+/m, 'entityDistanceScaling:0.5') }] },
  { name: 'hud-live', jvm: '-Dorbit.hud.live=true' },   // Orbit HUD drawn every frame instead of in Gnetum's cached layer
  { name: 'no-iris', mods: [/^iris-fabric-.*\.jar$/] },   // shaders are off: is Iris's pipeline wrapping still costing frames?
  // the OneClient extras that ship switched on: does any cost frames?
  { name: 'no-bundle-on', mods: [/^structure_layout_optimizer-.*\.jar$/, /^ResourcefulConfig-.*\.jar$/, /^idontwannascrollagain-.*\.jar$/, /^Hold-That-Chunk-V2-.*\.jar$/] },
  { name: 'rd32-sim8', files: [{ file: '../options.txt', edit: s => s.replace(/^renderDistance:\d+/m, 'renderDistance:32').replace(/^simulationDistance:\d+/m, 'simulationDistance:8') }] },
  { name: 'rd16-sim8', files: [{ file: '../options.txt', edit: s => s.replace(/^renderDistance:\d+/m, 'renderDistance:16').replace(/^simulationDistance:\d+/m, 'simulationDistance:8') }] },
  { name: 'rd12-sim6', files: [{ file: '../options.txt', edit: s => s.replace(/^renderDistance:\d+/m, 'renderDistance:12').replace(/^simulationDistance:\d+/m, 'simulationDistance:6') }] },
  { name: 'sodium-fog-on', files: [deep('sodium-options.json', 'performance', { use_fog_occlusion: true })] },
  { name: 'motionblur-off', files: [{ file: 'orbit/hud.properties', edit: s => s.replace(/^motionblur\.on=true$/m, 'motionblur.on=false') }] },
  { name: 'renderahead1', files: [deep('sodium-options.json', 'advanced', { cpu_render_ahead_limit: 1 })] },
  { name: 'renderahead2', files: [deep('sodium-options.json', 'advanced', { cpu_render_ahead_limit: 2 })] },
  { name: 'renderahead5', files: [deep('sodium-options.json', 'advanced', { cpu_render_ahead_limit: 5 })] },
  { name: 'gnetum-hud30', files: [{ file: 'gnetum.json', edit: s => { const o = JSON.parse(s); o.maxFps = 30; return JSON.stringify(o, null, 2); } }] },
].filter(v => !only.length || only.includes(v.name) || v.name === 'baseline');

function bench(v) {
  // never launch over his game (Get-Process: CIM/tasklist came back empty while it ran, 2026-12-08)
  if (/\d/.test(spawnSync('powershell.exe', ['-NoProfile', '-Command', 'Get-Process javaw -ErrorAction SilentlyContinue | ForEach-Object { $_.Id }'], { encoding: 'utf8' }).stdout || '')) { console.error('Minecraft is running; close it first'); process.exit(2); }
  const backups = (v.files || []).map(f => { const p = path.join(CFG, f.file); const old = fs.existsSync(p) ? fs.readFileSync(p, 'utf8') : null; return { p, old }; });
  const MODS = path.join(P.INSTANCE, 'mods');
  const off = (v.mods || []).flatMap(re => fs.readdirSync(MODS).filter(f => re.test(f)));
  try {
    for (const f of off) fs.renameSync(path.join(MODS, f), path.join(MODS, f + '.bench-off'));
    for (const [i, f] of (v.files || []).entries()) if (backups[i].old != null) fs.writeFileSync(backups[i].p, f.edit(backups[i].old));
    const env = { ...process.env, ORBIT_TEST_UNCAPPED: '1', ORBIT_TEST_RAM: '4096', ORBIT_TEST_FIXED_HEAP: '0', ORBIT_TEST_HOLD: '45', ...(v.env || {}),
      ORBIT_TEST_JVM: ['-Dorbit.bench=true', v.jvm || ''].join(' ').trim() };
    const r = spawnSync(process.execPath, [path.join(__dirname, 'test-launch.js'), v.renderer || 'opengl', '160', world], { env, encoding: 'utf8', timeout: 240000, maxBuffer: 64 << 20 });
    const fps = [...String(r.stdout).matchAll(/bench fps (\d+)/g)].map(m => +m[1]).slice(5);   // first 5 s: world still settling
    return fps;
  } finally {
    for (const b of backups) if (b.old != null) fs.writeFileSync(b.p, b.old);
    for (const f of off) if (fs.existsSync(path.join(MODS, f + '.bench-off'))) fs.renameSync(path.join(MODS, f + '.bench-off'), path.join(MODS, f));
  }
}

const stats = a => { const s = [...a].sort((x, y) => x - y); return { n: s.length, avg: s.length ? Math.round(s.reduce((x, y) => x + y, 0) / s.length) : 0, p10: s[Math.floor(s.length * 0.1)] || 0 }; };
const all = Object.fromEntries(VARIANTS.map(v => [v.name, []]));
for (let r = 0; r < rounds; r++) for (const v of VARIANTS) {
  const fps = bench(v);
  all[v.name].push(...fps);
  console.log(`round ${r + 1} ${v.name.padEnd(22)} ${JSON.stringify(stats(fps))}`);
}
fs.writeFileSync(path.join(__dirname, 'bench-sweep.json'), JSON.stringify(all));
const base = stats(all.baseline);
console.log('\nvariant                 avg    p10   vs baseline');
for (const v of VARIANTS) { const s = stats(all[v.name]); console.log(`${v.name.padEnd(22)} ${String(s.avg).padStart(5)} ${String(s.p10).padStart(6)}   ${v.name === 'baseline' ? '' : ((s.avg / base.avg - 1) * 100).toFixed(1) + '% avg, ' + ((s.p10 / base.p10 - 1) * 100).toFixed(1) + '% p10'}`); }
