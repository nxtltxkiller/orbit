'use strict';
// What: end-to-end check of instances without the launcher window:
//   node scripts/test-instance.js speedrun [1.16.1] [rsg]   - builds a legal speedrun instance, then launches it
//   node scripts/test-instance.js pack <modrinth-id-or-slug>  - installs a Modrinth modpack, then launches it
//   node scripts/test-instance.js run <instance-id>           - launches an existing instance
//   Downloads Minecraft + Fabric for that version if needed, starts it offline and windowed, waits for the title
//   screen ("Sound engine started" / the mods line), closes it and prints a verdict. Keeps the instance (remove it in
//   the Modpacks page). Never touches Orbit's own instance.
const { spawn } = require('child_process');
const instances = require('../src/instances');
const game = require('../src/game');

(async () => {
  const [mode, a, b] = process.argv.slice(2);
  const say = t => t && console.log('[setup]', t);
  let inst;
  if (mode === 'speedrun') inst = await instances.createSpeedrun({ mc: a || '1.16.1', category: b || 'rsg' }, say);
  else if (mode === 'pack') inst = await instances.installPack(a, say);
  else if (mode === 'run') inst = instances.get(a);
  if (!inst) throw new Error('usage: speedrun [mc] [rsg|ssg] | pack <id> | run <instance-id>');
  console.log(`[instance] ${inst.id}: Minecraft ${inst.mc}, ${inst.mods} mods in ${inst.dir}`);
  await instances.ensureGame(inst, say);
  const L = game.buildLaunch({ name: 'OrbitTest', uuid: game.offlineUuid('OrbitTest'), token: '0', type: 'legacy' },
    { mc: inst.mc, loaderVersion: inst.loaderVersion, gameDir: inst.dir, agent: false, ramMb: 3072, gc: 'g1' });
  console.log(`[launch] ${L.java} (${L.versionId})`);
  const child = spawn(L.java, L.args, { cwd: L.cwd, windowsHide: !process.env.ORBIT_TEST_SHOW });
  let verdict = 'timeout';
  const onLine = line => {
    if (/ERROR|FATAL|Exception|Incompatible|Loading \d+ mods|Sound engine started|Backend library/.test(line)) console.log('  ' + line.slice(0, 220));
    if (/Sound engine started|Created: \d+x\d+x\d+ minecraft:textures\/atlas/.test(line) && verdict === 'timeout') { verdict = 'title screen reached'; setTimeout(() => child.kill(), 4000); }
    if (/Incompatible mods found|Could not execute entrypoint|crash report/i.test(line)) { verdict = 'failed: ' + line.slice(0, 160); setTimeout(() => child.kill(), 1500); }
  };
  let buf = '';
  for (const s of [child.stdout, child.stderr]) s.on('data', d => { buf += d; let i; while ((i = buf.indexOf('\n')) >= 0) { onLine(buf.slice(0, i)); buf = buf.slice(i + 1); } });
  const timer = setTimeout(() => child.kill(), (+process.env.ORBIT_TEST_SECS || 180) * 1000);
  child.on('exit', code => { clearTimeout(timer); console.log(`[result] ${verdict}; exit code ${code}`); process.exit(verdict.startsWith('title') ? 0 : 1); });
})().catch(e => { console.error('[result] failed:', e.message); process.exit(1); });
